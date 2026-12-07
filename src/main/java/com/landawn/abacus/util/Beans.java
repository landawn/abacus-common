/*
 * Copyright (C) 2025 HaiYang Li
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

import java.lang.annotation.Annotation;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiPredicate;
import java.util.function.BinaryOperator;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Predicate;

import com.landawn.abacus.annotation.AccessFieldByMethod;
import com.landawn.abacus.annotation.DiffIgnore;
import com.landawn.abacus.annotation.Entity;
import com.landawn.abacus.annotation.Internal;
import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.annotation.NotNull;
import com.landawn.abacus.annotation.Record;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.logging.Logger;
import com.landawn.abacus.logging.LoggerFactory;
import com.landawn.abacus.parser.ParserUtil;
import com.landawn.abacus.parser.ParserUtil.BeanInfo;
import com.landawn.abacus.parser.ParserUtil.PropInfo;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.Tuple.Tuple2;
import com.landawn.abacus.util.u.Nullable;
import com.landawn.abacus.util.stream.Stream;

/**
 * A comprehensive utility class providing an extensive collection of static methods for JavaBean operations,
 * introspection, property manipulation, and object transformation. This class serves as the primary bean
 * utility facade in the Abacus library, offering performance-optimized operations for JavaBean patterns
 * with extensive support for reflection, type conversion, and object lifecycle management.
 *
 * <p>The {@code Beans} class is designed as a final utility class that provides a complete toolkit
 * for JavaBean processing including property access, bean-to-map conversion, map-to-bean conversion,
 * object cloning, merging, validation, and introspection. Its static methods coordinate internal metadata
 * access; callers must coordinate access to shared mutable beans, collections, output maps and callbacks.
 * The {@link BeanMapBuilder} returned by {@link #mapBuilder(Object)} is a single-threaded, single-use builder.
 * Metadata is cached so that repeated operations on the same class avoid re-running reflection.</p>
 *
 * <p><b>Key Features:</b>
 * <ul>
 *   <li><b>Bean Introspection:</b> Complete property discovery and analysis using reflection</li>
 *   <li><b>Property Access:</b> Dynamic getter/setter invocation with type safety</li>
 *   <li><b>Object Conversion:</b> Bean-to-Map and Map-to-Bean transformations</li>
 *   <li><b>Deep Cloning:</b> Recursive object copying via {@link #deepCopy(Object)}. Same-class copies
 *       use Kryo when it is on the classpath and preserve shared identity and cycles; otherwise an XML
 *       round-trip is used, which has a serialization depth cap and cannot restore cyclic graphs</li>
 *   <li><b>Bean Merging:</b> Intelligent object merging with customizable merge strategies</li>
 *   <li><b>Type Conversion:</b> Automatic type conversion between compatible types</li>
 *   <li><b>Performance Caching:</b> Extensive caching of reflection metadata for optimal performance</li>
 *   <li><b>Annotation Support:</b> JAXB XML-binding annotations plus {@code @Entity}, {@code @Record} and
 *       {@code @DiffIgnore}</li>
 * </ul>
 *
 * <p><b>Core Functional Categories:</b>
 * <ul>
 *   <li><b>Bean Validation:</b> {@link #isBeanClass(Class)}, {@link #isRecordClass(Class)} for type checking</li>
 *   <li><b>Property Discovery:</b> {@link #getPropNameList(Class)}, {@link #getPropNames(Object, boolean)} for introspection</li>
 *   <li><b>Property Access:</b> {@link #getPropValue(Object, String)}, {@link #setPropValue(Object, Method, Object)} with type-safe operations</li>
 *   <li><b>Object Conversion:</b> {@link #beanToMap(Object)}, {@link #mapToBean(Map, Class)} with deep and shallow conversion options</li>
 *   <li><b>Object Lifecycle:</b> {@link #newBean(Class)}, {@link #copyAs(Object, Class)}, {@link #deepCopy(Object)}, {@link #mergeInto(Object, Object)} for object management</li>
 *   <li><b>Comparison Operations:</b> {@link N#equalsByProps(Object, Object, Collection)}, {@link N#compareByProps(Object, Object, Collection)} with configurable properties</li>
 *   <li><b>Transformation:</b> {@link #randomize(Object)} for object manipulation</li>
 * </ul>
 *
 * <p><b>Design Philosophy:</b>
 * <ul>
 *   <li><b>JavaBean Conventions:</b> Getter/setter patterns and no-arg constructors, extended beyond
 *       {@link java.beans.Introspector} to also expose public mutable fields, records, and builder classes.
 *       A property is normally a getter <i>with a matching setter</i>; a setter alone is never a property, and
 *       a getter alone is one only on a class that cannot have setters (record, builder-based, immutable,
 *       {@code @Entity}, JAXB). A {@code public} non-{@code static} non-{@code final} field is a property on
 *       its own. See {@link #getPropNameList(Class)} for the exact rule</li>
 *   <li><b>Null Handling:</b> There is no single rule; each method documents its own, and the three shapes
 *       are: the conversion, copy and merge families treat a {@code null} bean or map as "nothing to do"
 *       (an empty map, {@code null}, or an unmodified target); most introspection, creation and randomization
 *       methods reject a {@code null} {@code Class}/{@code bean} argument with
 *       {@link IllegalArgumentException}; and the property accessors that take the bean itself
 *       ({@link #getPropValue(Object, String)}, {@link #getPropValueIfPresent(Object, String)},
 *       {@link #getPropNames(Object, boolean)}) likewise reject a {@code null} bean with
 *       {@link IllegalArgumentException}. A {@code null} bean passed to
 *       {@link #getPropValue(Object, Method)}, {@link #setPropValue(Object, Method, Object)} or
 *       {@link #setPropValueByGetter(Object, Method, Object)} is a {@link NullPointerException} when the
 *       method is an instance method - for {@code setPropValueByGetter} only when {@code propValue} is
 *       non-{@code null}, since a {@code null} value is a no-op. The classifiers {@code isBeanClass(null)}
 *       and {@code isRecordClass(null)} return {@code false}</li>
 *   <li><b>Performance First:</b> Extensive caching of reflection metadata to minimize runtime overhead</li>
 *   <li><b>Type Safety:</b> Generic methods with compile-time type checking and runtime validation</li>
 *   <li><b>Flexibility:</b> Support for various object patterns including builders, records, and entities</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Bean validation and introspection
 * boolean isBean = Beans.isBeanClass(User.class);                    // returns true for a standard bean class
 * List<String> properties = Beans.getPropNameList(User.class);       // returns cached property names
 * Beans.BuilderInfo builderInfo = Beans.getBuilderInfo(User.class);  // returns null if User has no builder pattern
 *
 * // Property access operations
 * User user = new User();
 * Beans.setPropValue(user, "name", "John Doe");    // user is updated with name "John Doe"
 * String name = Beans.getPropValue(user, "name");  // returns "John Doe"
 *
 * // Object creation and instantiation
 * User newUser = Beans.newBean(User.class);      // returns a new User instance
 * User copied = Beans.copyAs(user, User.class);  // returns a copy with matching properties
 * User cloned = Beans.deepCopy(user);            // returns a deep copy
 *
 * // Bean to Map conversion (various formats)
 * Map<String, Object> shallowMap = Beans.beanToMap(user);                                   // returns a map of non-null properties
 * Map<String, Object> deepMap = Beans.deepBeanToMap(user);                                  // returns nested bean properties as maps
 * Map<String, Object> selectedMap = Beans.beanToMap(user, Arrays.asList("name", "email"));  // returns selected properties only
 *
 * // Map to Bean conversion
 * Map<String, Object> userData = Map.of("name", "Jane", "age", 25, "email", "jane@example.com");
 * User userFromMap = Beans.mapToBean(userData, User.class);                     // returns a populated User
 * User userFromMapIgnoreUnknown = Beans.mapToBean(userData, true, User.class);  // treats unknown properties as ignored
 *
 * // Object merging with strategies
 * User source = new User("John", 30, "john@example.com");
 * User target = new User("Jane", 25, null);
 * Beans.mergeInto(source, target);                                       // target is updated from source
 * Beans.mergeInto(source, target, (sourceVal, targetVal) -> sourceVal);  // uses source values
 *
 * // Object comparison operations
 * User user1 = new User("John", 30);
 * User user2 = new User("John", 40);
 * boolean isEqual = N.equalsByProps(user1, user2, Arrays.asList("name"));   // returns true
 *
 * // Null-safe operations
 * Map<String, Object> nullSafeMap = Beans.beanToMap(null);  // returns empty map
 * User nullSafeUser = Beans.mapToBean(null, User.class);    // returns null
 * boolean nullClassCheck = Beans.isBeanClass(null);         // returns false
 * }</pre>
 *
 * <p><b>Key Naming:</b> the bean-to-map methods take a {@link NamingPolicy} for the map keys, defaulting to
 * {@link NamingPolicy#CAMEL_CASE}. {@code CAMEL_CASE} and {@link NamingPolicy#NO_CHANGE} both emit the bean's
 * property names <i>verbatim</i>. The converter is deliberately not re-run for {@code CAMEL_CASE}: a property
 * name is already the bean's canonical name, and re-converting would rewrite the ones whose declaring
 * <i>field</i> is not camelCase &mdash; a field {@code private String URL} yields the property {@code "URL"},
 * which would become {@code "url"}, and {@code XMLData} would become {@code "xmlData"}. It is also the
 * library-wide convention rather than a local choice: the JSON/XML layer applies the same rule, so
 * {@code beanToMap(bean, null, NamingPolicy.CAMEL_CASE, IntFunctions.ofLinkedHashMap())} produces the same keys
 * as the default {@link N#toJson(Object)} serialization of the same bean. Every other policy is applied to each
 * key.
 *
 * <p>The key is always derived from the matched property's own name, never from the spelling you passed.
 * A {@code selectPropNames} entry - and a {@code BeanMapBuilder.exclude} or {@code ignoredPropNames} entry - may
 * be any spelling the property resolver accepts (case-insensitive, underscore-stripped, or {@code get}/{@code is}/{@code has}-
 * prefixed), but the resulting key is the bean's canonical property name with the {@link NamingPolicy}
 * applied to it. So {@code beanToMap(user, List.of("getFirstName"), NamingPolicy.SNAKE_CASE, IntFunctions.ofLinkedHashMap())}
 * yields {@code first_name}, exactly as the unselected
 * {@code beanToMap(user, null, NamingPolicy.SNAKE_CASE, IntFunctions.ofLinkedHashMap())} does. A corollary is
 * that two spellings of one property collapse to a single entry:
 * {@code beanToMap(user, List.of("firstName", "first_name"))} produces one {@code firstName} entry.
 *
 * <p><b>Which property a tolerant spelling names:</b> when a spelling could name more than one property, the
 * best match wins, not the first one declared - an exact case-insensitive match beats an underscore-stripped
 * one, which beats the class-qualified form {@code SimpleClassName.prop}, which beats a
 * {@code get}/{@code set}/{@code is}/{@code has}-prefixed one. So {@code "haschildren"} names
 * {@code hasChildren}, never {@code children}. A dotted name is a nested path whenever it can be one:
 * {@code "node.name"} on a class {@code Node} with a bean-typed property {@code node} (through which
 * {@code name} resolves) reads {@code node.getName()}, not the outer {@code name}; the same holds when
 * {@code node} is a {@code Collection} whose element type is such a bean class (say {@code List<Node>}). The
 * class-qualified form is only used when the qualifier is not such a property. The single-property lookups
 * ({@link #getPropField(Class, String)}, {@link #getPropGetter(Class, String)},
 * {@link #getPropSetter(Class, String)}) do not walk nested paths, so for such a dotted name they return
 * {@code null}.
 *
 * <p><b>Read-only properties:</b> a property with no permitted field write, setter or supported getter-based
 * write is read-only (see {@link PropInfo#isReadOnlyProperty}). Examples include a computed {@code getFullName()}
 * on an {@code @Entity} class and a backing field restricted by {@code @AccessFieldByMethod} with no write accessor.
 * Supported XML-binding getter collections and immutable constructor/builder slots are not read-only.
 * The property remains available on the read side ({@code beanToMap}, {@code stream}). The write side treats it
 * as an unmatched name before anything is written: the "all properties" operations ({@code clearAllProps}, {@code randomize(bean)},
 * {@code newRandomBean(cls)}, the lenient {@code mergeInto}/{@code copyAs} overloads, the tolerant
 * {@code mapToBean}, and the {@code propFilter} overloads of {@code copy}/{@code copyAs}/{@code mergeInto}) skip it,
 * while naming it explicitly ({@code clearProps}, {@code randomize(bean, names)}, a {@code selectPropNames}
 * collection) or a strict {@code ignoreUnmatchedProperty == false} rejects it with
 * {@link IllegalArgumentException}.
 *
 * <p><b>What counts as a nested bean:</b> {@code deepBeanToMap} and {@code beanToFlatMap} decide whether to
 * recurse from the property's <b>declared</b> type, not from the runtime class of its value. A property
 * declared {@code Object} (or an interface type) is therefore emitted as-is even when it happens to hold a
 * bean, and beans inside a {@link java.util.Collection}, {@link Map} or array are never expanded. The runtime
 * class can only veto, never trigger, an expansion: a value of a bean-typed property whose own class is not a
 * bean class (see {@link #isBeanClass(Class)}, e.g. a subclass registered as a non-bean) is emitted as-is. This keeps
 * the output shape a function of the bean class rather than of the data, and keeps it invertible by
 * {@link #mapToBean(Map, Class)}: both directions ask one shared predicate, so what is written as a nested map
 * is exactly what is read back as a nested bean.
 *
 * <p><b>Bean-to-Map Conversion Options:</b>
 * <ul>
 *   <li><b>Flat Conversion:</b> {@code beanToFlatMap(bean)} - Flat map representation with dot notation</li>
 *   <li><b>Deep Conversion:</b> {@code deepBeanToMap(bean)} - Recursive nested object conversion</li>
 *   <li><b>Selected Conversion:</b> {@code beanToMap(bean, selectPropNames)} - Specific property selection</li>
 * </ul>
 *
 * <p><b>Map-to-Bean Conversion Features:</b>
 * <ul>
 *   <li><b>Type Conversion:</b> Automatic conversion between compatible types</li>
 *   <li><b>Unknown Property Handling:</b> Option to ignore or throw exceptions for unknown properties</li>
 *   <li><b>Nested Object Support:</b> Recursive conversion of nested maps to nested beans</li>
 *   <li><b>Collection Support:</b> Conversion of map collections to bean collections</li>
 * </ul>
 *
 * <p><b>Object Merging Strategies:</b>
 * <ul>
 *   <li><b>Default Merge:</b> Source values overwrite target values unless the source value is {@code null}</li>
 *   <li><b>Custom Functions:</b> User-defined merge logic with BiFunction parameters</li>
 *   <li><b>Partial Merge:</b> Merge only selected properties</li>
 * </ul>
 *
 * <p><b>Performance Characteristics:</b>
 * <ul>
 *   <li><b>Reflection Caching:</b> Extensive caching of Method, Field, and Constructor objects</li>
 *   <li><b>BeanInfo Caching:</b> Cached property metadata for repeated operations</li>
 *   <li><b>Lazy Initialization:</b> On-demand initialization of expensive reflection operations. A class is
 *       instantiated during discovery only to probe a JAXB-style {@link Collection}/{@link Map} getter, and at
 *       most once. Reading its {@code public static final String} constants does, however, run its static
 *       initializer; a failure there is swallowed rather than propagated to the caller</li>
 *   <li><b>Cache Lifetime and Bounds:</b> Derived per-class metadata is held through {@link ClassValue},
 *       allowing it to be collected with the class; explicit registrations are held permanently.
 *       The amount of derived metadata per class is bounded by the bean.
 *       Caches keyed by a <i>caller-supplied</i> property or converted name stop growing once they reach
 *       an internal cap: the name-conversion pools ({@link #toCamelCase(String)} and friends), and the
 *       per-class property-lookup caches, for both resolved and unresolved names. Passing unbounded
 *       caller-supplied names therefore costs repeated lookups, not memory. Note that type conversion itself
 *       is not cached here; it is delegated to {@link com.landawn.abacus.type.Type}</li>
 * </ul>
 *
 * <p><b>Thread Safety:</b>
 * <ul>
 *   <li><b>Shared Metadata:</b> Reflection metadata and explicit registrations are cached globally;
 *       cache updates are synchronized internally. Deriving a class's property model normally runs <i>outside</i>
 *       that lock, so unrelated classes can be introspected concurrently. Two threads may derive the same
 *       model and one then discards its copy. After repeated invalidation by concurrent registrations,
 *       discovery falls back to holding the metadata lock to ensure progress</li>
 *   <li><b>Concurrent Caching:</b> Thread-safe caching using ConcurrentHashMap</li>
 *   <li><b>Class unloading:</b> the per-class caches this class keeps are held on the class itself (via
 *       {@link ClassValue}) rather than in a {@code Map} keyed by {@code Class}, so introspecting a class
 *       does not by itself stop that class - or its {@code ClassLoader} - from being unloaded. The
 *       {@code register*} methods are the deliberate exception: a registration is a global, permanent
 *       statement about a class and is held strongly until the JVM exits.
 *       <br>This guarantee is limited to derived caches owned by this class. {@link ClassUtil} also scopes
 *       derived reflection metadata by class lifetime, but parser/type caches populated during an operation,
 *       explicit registrations and references retained by callers can still keep a class loader alive</li>
 *   <li><b>Caller-Owned State:</b> Conversion and copy methods can create new objects; merge/fill methods
 *       ({@code mergeInto}, {@code clearProps}, {@code randomize}, output-map overloads) modify the supplied target in place</li>
 *   <li><b>Caller Coordination:</b> Internal cache synchronization does not protect bean fields, getters/setters,
 *       nested mutable values or user callbacks from concurrent access. Coordinate those according to their own contracts</li>
 *   <li><b>Shared State:</b> Internal static caches are mutable but thread-safe (concurrent/synchronized access).
 *       Every read-modify-write of the property model - registration and the publication of a scan - is
 *       serialized on one private monitor; the alias scans in the {@code getProp*} lookups only read published
 *       metadata and do not take it</li>
 *   <li><b>Builder:</b> {@link BeanMapBuilder} is <i>not</i> thread-safe; configure and consume it on one thread</li>
 * </ul>
 *
 * <p><b>Annotation Support:</b>
 * <ul>
 *   <li><b>JAXB Annotations:</b> {@code @XmlRootElement}/{@code @XmlType} on the class and
 *       {@code @XmlElement}/{@code @XmlElements} on an accessor promote a getter-only {@link Collection} or
 *       {@link Map} property to a real property; see {@link #registerXmlBindingClass(Class)}</li>
 *   <li><b>Custom Annotations:</b> {@code @Entity} (including {@code javax}/{@code jakarta.persistence}),
 *       {@code @Record}, and {@code @DiffIgnore} (see {@link #getIgnoredPropNamesForDiff(Class)})</li>
 *   <li><b>No bean-validation integration:</b> this class does not read {@code javax}/{@code jakarta.validation}
 *       constraints and performs no constraint checking</li>
 * </ul>
 *
 * <p><b>Builder Pattern Support:</b>
 * <ul>
 *   <li><b>Builder Detection:</b> Automatic detection of canonical builder patterns
 *       ({@code builder}/{@code newBuilder}/{@code createBuilder} paired with {@code build}/{@code create})</li>
 *   <li><b>Builder Creation:</b> Factory methods for creating builder instances</li>
 *   <li><b>Builder Integration:</b> Seamless integration with bean conversion operations</li>
 *   <li><b>Builder Setter Overrides:</b> Individual builder setters can be adjusted via
 *       {@link #registerPropertyAccessor(String, Method)} and {@link #registerNonPropertyAccessor(Class, String)}</li>
 * </ul>
 *
 * <p><b>Error Handling Strategy:</b>
 * <ul>
 *   <li><b>Contract Validation:</b> Invalid property names, incompatible values, and unsupported
 *       bean shapes may result in documented exceptions</li>
 *   <li><b>Null Handling:</b> Null behavior is method-specific; consult the individual method contract</li>
 *   <li><b>Type Safety:</b> Runtime type validation with clear error messages</li>
 *   <li><b>Exception Wrapping:</b> Reflection exceptions wrapped in clear, actionable messages</li>
 * </ul>
 *
 * <p><b>Integration with Abacus Framework:</b>
 * <ul>
 *   <li><b>Type System:</b> Full integration with Abacus type conversion system</li>
 *   <li><b>Parser Utilities:</b> Integration with ParserUtil for advanced parsing</li>
 *   <li><b>Stream API:</b> Compatible with Abacus Stream operations</li>
 *   <li><b>Collection Utilities:</b> Integration with Maps, Iterables, and other utilities</li>
 * </ul>
 *
 * <p><b>Best Practices:</b>
 * <ul>
 *   <li>Use cached property access methods for better performance in loops</li>
 *   <li>Prefer specific property selection over full bean conversion when possible</li>
 *   <li>Use appropriate merge strategies based on your use case requirements</li>
 *   <li>Leverage builder pattern support for immutable object creation</li>
 *   <li>Use null-safe operations to build robust applications</li>
 *   <li>Cache BeanInfo objects for repeated operations on the same class</li>
 * </ul>
 *
 * <p><b>Performance Tips:</b>
 * <ul>
 *   <li>Use property name constants to keep repeated property references consistent</li>
 *   <li>Batch multiple property operations when working with the same object</li>
 *   <li>Consider using flat maps instead of deep conversion for simple use cases</li>
 *   <li>Leverage the caching mechanisms by reusing the same classes</li>
 *   <li>Use appropriate collection types for optimal conversion performance</li>
 * </ul>
 *
 * <p><b>Common Patterns:</b>
 * <ul>
 *   <li><b>Bean Validation:</b> {@code boolean isBeanType = Beans.isBeanClass(User.class);}</li>
 *   <li><b>Safe Property Access:</b> {@code Object value = Beans.getPropValue(bean, propName);}</li>
 *   <li><b>DTO Conversion:</b> {@code DTO dto = Beans.copyAs(entity, DTO.class);}</li>
 *   <li><b>Configuration Mapping:</b> {@code Config config = Beans.mapToBean(properties, Config.class);}</li>
 * </ul>
 *
 * <p><b>Related Utility Classes:</b>
 * <ul>
 *   <li><b>{@link com.landawn.abacus.parser.ParserUtil}:</b> Parser utilities and BeanInfo management</li>
 *   <li><b>{@link com.landawn.abacus.util.Maps}:</b> Map utilities for bean-map conversion</li>
 *   <li><b>{@link com.landawn.abacus.util.N}:</b> General utility class with object operations</li>
 *   <li><b>{@link com.landawn.abacus.util.CommonUtil}:</b> Base utility operations</li>
 *   <li><b>{@link com.landawn.abacus.util.Strings}:</b> String utilities for property name transformation</li>
 *   <li><b>{@link com.landawn.abacus.util.TypeReference}:</b> Type utilities for conversion operations</li>
 *   <li><b>{@link com.landawn.abacus.util.Clazz}:</b> Class utilities and reflection helpers</li>
 *   <li><b>{@link java.beans.BeanInfo}:</b> Standard Java bean introspection</li>
 * </ul>
 *
 * <p><b>Usage Examples: Complex Object Processing</b></p>
 * <pre>{@code
 * // Complex bean processing example
 * class Address {
 *     private String street;
 *     private String city;
 *     private String zipCode;
 *     public Address() {}
 *     public Address(String street, String city, String zipCode) {
 *         this.street = street;
 *         this.city = city;
 *         this.zipCode = zipCode;
 *     }
 *     public String getStreet() { return street; }
 *     public void setStreet(String street) { this.street = street; }
 *     public String getCity() { return city; }
 *     public void setCity(String city) { this.city = city; }
 *     public String getZipCode() { return zipCode; }
 *     public void setZipCode(String zipCode) { this.zipCode = zipCode; }
 * }
 *
 * @Entity
 * class User {
 *     private String name;
 *     private int age;
 *     private Address address;
 *     private List<String> roles;
 *     public String getName() { return name; }
 *     public void setName(String name) { this.name = name; }
 *     public int getAge() { return age; }
 *     public void setAge(int age) { this.age = age; }
 *     public Address getAddress() { return address; }
 *     public void setAddress(Address address) { this.address = address; }
 *     public List<String> getRoles() { return roles; }
 *     public void setRoles(List<String> roles) { this.roles = roles; }
 * }
 *
 * class UserDTO {
 *     private String name;
 *     private int age;
 *     private Address address;
 *     private List<String> roles;
 *     public String getName() { return name; }
 *     public void setName(String name) { this.name = name; }
 *     public int getAge() { return age; }
 *     public void setAge(int age) { this.age = age; }
 *     public Address getAddress() { return address; }
 *     public void setAddress(Address address) { this.address = address; }
 *     public List<String> getRoles() { return roles; }
 *     public void setRoles(List<String> roles) { this.roles = roles; }
 * }
 *
 * // Comprehensive bean operations
 * User user = new User();
 * user.setName("John Doe");
 * user.setAge(30);
 * user.setAddress(new Address("123 Main St", "Anytown", "12345"));
 * user.setRoles(Arrays.asList("admin", "user"));
 *
 * // Deep introspection
 * List<String> allProps = Beans.getPropNameList(User.class);   // allProps contains name, age, address, and roles
 *
 * // Complex conversion operations
 * Map<String, Object> deepMap = Beans.deepBeanToMap(user);                                // returns nested bean properties as maps
 * Map<String, Object> flatMap = Beans.beanToFlatMap(user, Arrays.asList("address"));      // returns flattened address properties
 * Map<String, Object> filteredMap = Beans.beanToMap(user, Arrays.asList("name", "age"));  // returns name and age only
 *
 * // Advanced copying with transformations
 * UserDTO dto = Beans.copyAs(user, UserDTO.class);                              // returns a DTO with matching properties
 * User cloned = Beans.deepCopy(user);                                           // returns a deep copy
 * User partial = Beans.copyAs(user, Arrays.asList("name", "age"), User.class);  // returns a partial copy
 *
 * // Merging with different strategies
 * User updates = new User();
 * updates.setName("Jane Doe");
 *
 * Beans.mergeInto(updates, user);   // user is updated from updates
 * Beans.mergeInto(updates, user, (source, target) ->
 *     source != null && !source.equals("") ? source : target);
 *
 * // Validation and comparison
 * boolean isValid = Beans.isBeanClass(User.class);
 * boolean isEqual = N.equalsByProps(user, cloned, Arrays.asList("name", "age"));
 * }</pre>
 *
 * <p><b>Usage Examples: Configuration Management</b></p>
 * <pre>{@code
 * // Configuration bean processing
 * class DatabaseConfig {
 *     private String host = "localhost";
 *     private int port = 5432;
 *     private String database;
 *     private String username;
 *     private String password;
 *     private boolean ssl = false;
 *     public String getHost() { return host; }
 *     public void setHost(String host) { this.host = host; }
 *     public int getPort() { return port; }
 *     public void setPort(int port) { this.port = port; }
 *     public String getDatabase() { return database; }
 *     public void setDatabase(String database) { this.database = database; }
 *     public String getUsername() { return username; }
 *     public void setUsername(String username) { this.username = username; }
 *     public String getPassword() { return password; }
 *     public void setPassword(String password) { this.password = password; }
 *     public boolean isSsl() { return ssl; }
 *     public void setSsl(boolean ssl) { this.ssl = ssl; }
 * }
 *
 * // Load configuration from multiple sources
 * // Merge configuration from multiple sources
 * Map<String, Object> envVars = N.asMap("host", "db.example.com", "username", "app");
 * Map<String, Object> properties = N.asMap("port", 5433, "database", "orders");
 * Map<String, Object> defaults = Beans.beanToMap(new DatabaseConfig());   // returns default property values
 *
 * // Merge configurations with precedence: env vars > properties > defaults
 * Map<String, Object> finalConfig = new HashMap<>(defaults);
 * finalConfig.putAll(properties);
 * finalConfig.putAll(envVars);
 *
 * // Convert to configuration bean
 * DatabaseConfig config = Beans.mapToBean(finalConfig, DatabaseConfig.class);
 *
 * // Validate configuration
 * boolean isValidBean = Beans.isBeanClass(DatabaseConfig.class);
 * List<String> requiredProps = Arrays.asList("host", "port", "database", "username");
 * boolean hasAllRequired = requiredProps.stream()
 *     .allMatch(prop -> Beans.getPropValue(config, prop) != null);
 *
 * // Generate configuration summary
 * Map<String, Object> summary = Beans.beanToMap(config, Arrays.asList("host", "port", "database", "ssl"));
 * }</pre>
 *
 * <p><b>Selection convention:</b> for methods that take a {@code selectPropNames} collection (such as
 * {@code beanToMap}, {@code deepBeanToMap}, {@code beanToFlatMap}, {@code copy}, {@code copyAs},
 * {@code mapToBean}), a {@code null} value means "not specified" and selects ALL properties, whereas an
 * empty collection is an explicit selection of NO properties. The inverse {@code ignoredPropNames} family
 * treats {@code null} and empty alike as "exclude nothing". This follows the library's null/empty
 * selection convention.</p>
 *
 * <p><b>Optional-returning accessor:</b> {@link #getPropValueIfPresent(Object, String)} returns a
 * {@link Nullable} (empty when the property is absent or a nested intermediate is {@code null}) rather than
 * throwing, and carries the {@code *IfPresent} suffix. The sibling utility classes spell the same
 * "look up a possibly-absent value without throwing" idea with different verbs: {@code *IfExists} in
 * {@link Maps} (e.g.&nbsp;{@code getIfExists}) and {@code find*} in {@link Iterables}
 * (e.g.&nbsp;{@code findFirstOrLast}); plain {@code getPropValue} returns the raw value, or
 * {@code null}/throws for an unmatched property.</p>
 *
 * <p><b>Attribution:</b>
 * This class includes code adapted from Apache Commons BeanUtils, Spring Framework, and other open
 * source projects under the Apache License 2.0. Methods from these libraries may have been modified
 * for consistency, performance optimization, and enhanced functionality within the Abacus framework.</p>
 *
 * @see com.landawn.abacus.parser.ParserUtil
 * @see com.landawn.abacus.parser.ParserUtil.BeanInfo
 * @see com.landawn.abacus.parser.ParserUtil.PropInfo
 * @see com.landawn.abacus.util.Maps
 * @see com.landawn.abacus.util.N
 * @see com.landawn.abacus.util.CommonUtil
 * @see com.landawn.abacus.util.Strings
 * @see com.landawn.abacus.util.TypeReference
 * @see com.landawn.abacus.util.Clazz
 * @see com.landawn.abacus.util.stream.Stream
 * @see com.landawn.abacus.annotation.Entity
 * @see com.landawn.abacus.annotation.Record
 * @see java.beans.BeanInfo
 * @see java.lang.reflect.Method
 * @see java.lang.reflect.Field
 */
public final class Beans {

    private Beans() {
        // utility class
    }

    private static final Logger logger = LoggerFactory.getLogger(Beans.class);

    // Nested property-path syntax and parser.
    private static final String PROP_NAME_SEPARATOR = ".";

    // Shared, stateless splitter for nested property paths (e.g. "address.city"); reused to avoid per-call allocation.
    private static final Splitter PROP_NAME_SPLITTER = Splitter.with(PROP_NAME_SEPARATOR);

    // Conventional JavaBean accessor prefixes.
    private static final String GET = "get";

    private static final String SET = "set";

    private static final String IS = "is";

    private static final String HAS = "has";

    @SuppressWarnings("deprecation")
    private static final int POOL_SIZE = InternalUtil.POOL_SIZE;

    /**
     * A per-class cache whose entries die with the class they describe.
     *
     * <p><b>Why not a {@code Map<Class<?>, V>}:</b> a {@code static} map keyed by {@code Class} is never
     * evicted, so one lookup pins the key class - and therefore its {@code ClassLoader}, and every class that
     * loader defined - for the life of the JVM. In a container that redeploys an application, a single
     * {@link Beans#isBeanClass(Class)} call on an application class was enough to leak the whole deployment.
     * {@link ClassValue} instead stores its value <i>on the class</i>, so the entry becomes unreachable
     * exactly when the class does. (A {@code WeakHashMap<Class<?>, V>} would not do: these values reference
     * their own key - a {@code Method} holds its declaring class - which keeps the weak entry alive forever.)
     * {@link Beans#kryoSupport} already uses {@code ClassValue} for the same reason.</p>
     *
     * <p>The value lives in a mutable {@code Slot} rather than being the {@code ClassValue}'s own value,
     * because these caches need three things {@code ClassValue} alone does not offer: a "look up without
     * computing" read, an explicit invalidation that does not race with a concurrent recompute, and the
     * ability to publish a value derived under an external lock. Reading and writing {@code Slot.value} is
     * the happens-before edge for everything the writer prepared beforehand.</p>
     *
     * @param <V> the cached value type
     */
    private static final class ClassCache<V> {
        private static final class Slot<V> {
            private volatile V value;
        }

        private final ClassValue<Slot<V>> slots = new ClassValue<>() {
            @Override
            protected Slot<V> computeValue(final Class<?> type) {
                return new Slot<>();
            }
        };

        /**
         * @param targetClass the class to look up; a {@code null} class simply has no entry, matching the
         *        {@code null}-tolerant {@code get} of the {@link ConcurrentCacheMap}s this replaced - several
         *        {@code getProp*} entry points read the pool before validating their argument
         * @return the cached value, or {@code null} if nothing has been published for {@code targetClass}
         */
        V get(final Class<?> targetClass) {
            return targetClass == null ? null : slots.get(targetClass).value;
        }

        boolean containsKey(final Class<?> targetClass) {
            return get(targetClass) != null;
        }

        void put(final Class<?> targetClass, final V value) {
            slots.get(targetClass).value = value;
        }

        /** Drops the entry. The {@code Slot} itself stays, so a concurrent reader never sees a stale one. */
        void remove(final Class<?> targetClass) {
            slots.get(targetClass).value = null;
        }

        /**
         * Computes and publishes a value if none is present, locking only this class's slot.
         *
         * <p>{@code mappingFunction} must not call back into the same slot, and must not return
         * {@code null} - a {@code null} is indistinguishable from "absent" here, so it would be
         * recomputed under the lock on every subsequent call.</p>
         */
        V computeIfAbsent(final Class<?> targetClass, final Function<Class<?>, ? extends V> mappingFunction) {
            final Slot<V> slot = slots.get(targetClass);
            V value = slot.value;

            if (value == null) {
                synchronized (slot) {
                    value = slot.value;

                    if (value == null) {
                        value = mappingFunction.apply(targetClass);
                        slot.value = value;
                    }
                }
            }

            return value;
        }
    }

    /**
     * The monitor guarding every read-modify-write of the property model: the registration pools and the
     * publication of a scan into the per-class caches.
     *
     * <p>The alias scans in the {@code getPropField}/{@code getPropGetter}/{@code getPropSetter} miss paths do
     * <b>not</b> take it. They only read the published (immutable) declared maps and write through
     * {@link #cachePropLookup}, which tolerates a lost or duplicated insert; holding the global monitor there
     * serialized every tolerant lookup JVM-wide once a class's alias cache was full, and could even run a
     * re-scan (user constructors, {@code <clinit>}) under the monitor after a concurrent invalidation.</p>
     *
     * <p>A dedicated object rather than {@code beanDeclaredPropGetMethodPool}, which used to serve as both the
     * cache and the lock - that pool is now a {@link ClassCache} and has no identity worth locking on.</p>
     */
    private static final Object METADATA_LOCK = new Object();

    /**
     * The classes whose property model has been published, so {@link #applyRegistration(Class, Runnable)} can
     * find the already-introspected subtypes a registration against a base type also governs.
     *
     * <p>This replaces enumerating {@code beanDeclaredPropGetMethodPool.keySet()}, which a {@link ClassCache}
     * cannot do. Weak keys, and a shared {@link Boolean} as the value so nothing refers back to the key - the
     * entry therefore dies with the class, exactly as the caches it indexes do. Guarded by
     * {@link #METADATA_LOCK}, which is held by both writers ({@link #publishPropAccessors} and
     * {@link #invalidateBeanMetadata}) and the only reader.</p>
     */
    private static final Map<Class<?>, Boolean> introspectedClasses = new java.util.WeakHashMap<>();

    private static final Map<String, String> camelCasePropNamePool = new ConcurrentCacheMap<>(POOL_SIZE * 2);

    private static final Map<String, String> snakeCasePropNamePool = new ConcurrentCacheMap<>(POOL_SIZE * 2);

    private static final Map<String, String> screamingSnakeCasePropNamePool = new ConcurrentCacheMap<>(POOL_SIZE * 2);

    private static final Map<Class<?>, Boolean> registeredXmlBindingClassList = new ConcurrentCacheMap<>(POOL_SIZE);

    private static final Map<Class<?>, Set<String>> registeredNonPropGetSetMethodPool = new ConcurrentCacheMap<>(POOL_SIZE);

    private static final Map<Class<?>, Map<String, Method>> registeredPropGetMethodPool = new ConcurrentCacheMap<>(POOL_SIZE);

    private static final Map<Class<?>, Map<String, Method>> registeredPropSetMethodPool = new ConcurrentCacheMap<>(POOL_SIZE);

    private static final ClassCache<ImmutableList<String>> beanDeclaredPropNameListPool = new ClassCache<>();

    private static final ClassCache<ImmutableMap<String, Field>> beanDeclaredPropFieldPool = new ClassCache<>();

    private static final ClassCache<Map<String, Field>> beanPropFieldPool = new ClassCache<>();

    private static final ClassCache<Map<String, Field>> declaredFieldPool = new ClassCache<>();

    private static final ClassCache<ImmutableMap<String, Method>> beanDeclaredPropGetMethodPool = new ClassCache<>();

    private static final ClassCache<ImmutableMap<String, Method>> beanDeclaredPropSetMethodPool = new ClassCache<>();

    private static final ClassCache<Map<String, Method>> beanPropGetMethodPool = new ClassCache<>();

    private static final ClassCache<Map<String, Method>> beanPropSetMethodPool = new ClassCache<>();

    private static final ClassCache<Map<String, List<Method>>> beanInlinePropGetMethodPool = new ClassCache<>();

    //    /** The Constant beanInlinePropSetMethodPool. */
    //    private static final Map<Class<?>, Map<String, List<Method>>> beanInlinePropSetMethodPool = new ConcurrentCacheMap<>(POOL_SIZE);

    // Normalized property names and reflected method-name metadata.
    private static final Map<String, String> formalizedPropNamePool = new ConcurrentCacheMap<>(POOL_SIZE * 2);

    /**
     * Property name per accessor, grouped by declaring class.
     *
     * <p>Keyed by {@code Method} within a {@link ClassCache} rather than by {@code Method} directly: a
     * {@code Method} strongly references its declaring class, so a flat {@code static Map<Method, String>}
     * pinned that class - and its {@code ClassLoader} - forever. Nested this way the whole group dies with
     * the class. It cannot be keyed by method <i>name</i> alone: a builder can declare both {@code a()} and
     * {@code a(String)}, which resolve through different branches.
     *
     * <p>Never invalidated: the answer depends only on the class's own fields and method names, which no
     * registration can change. It is bounded by the class's own method count, so it needs no
     * {@link #MAX_CACHED_NAMES} cap.
     */
    private static final ClassCache<Map<Method, String>> methodPropNamePool = new ClassCache<>();

    private record SetterParamMeta(Class<?> rawType, boolean hasGenericParam) {
    }

    // Only real, one-argument members are admitted; the declaring class owns their lifetime.
    private static final ClassCache<Map<Method, SetterParamMeta>> methodParameterTypePool = new ClassCache<>();

    // Java keywords mapped to legal property identifiers.
    private static final Map<String, String> keyWordMapper = new HashMap<>(16);

    static {
        keyWordMapper.put("class", "clazz");
    }

    private static final Set<String> nonGetSetMethodName = N.newHashSet(16);

    static {
        nonGetSetMethodName.add("getClass");
        nonGetSetMethodName.add("hashCode");
        nonGetSetMethodName.add("toString");
    }

    private static final ClassCache<ImmutableSet<String>> beanDiffIgnoredPropNamesPool = new ClassCache<>();
    private static final ClassCache<BuilderInfo> builderMap = new ClassCache<>();

    /**
     * The bean class whose introspection published a builder class's setter pools - the reverse of
     * {@link #builderMap}'s {@code beanClass -> BuilderInfo}.
     *
     * <p>A canonical builder (private fields, fluent one-argument methods) is not a bean in its own right, so
     * scanning it on its own derives no properties at all: its setter model exists only because
     * {@link #publishPropAccessors} wrote it while introspecting the bean it builds. This index is what lets
     * {@link #getPropSetters(Class)} and {@link #getPropSetter(Class, String)} re-derive that model through the
     * owning bean once {@link #invalidateBeanMetadata(Class)} has dropped it, instead of publishing an empty
     * standalone scan in its place, and it is also how {@code getPropSetter} tells a published builder class
     * apart from a class that genuinely has no property model.</p>
     *
     * <p>Like the purely structural {@link #builderMap}, it is never invalidated - which bean a builder belongs
     * to follows from the two classes' shapes, and a registration cannot change it. Dropping it along with the
     * pools would remove exactly what the re-derivation needs.</p>
     */
    private static final ClassCache<Class<?>> builderOwnerMap = new ClassCache<>();

    private static final ClassCache<Boolean> beanClassPool = new ClassCache<>();

    private static final Map<Class<?>, Class<?>> registeredNonBeanClass = new ConcurrentCacheMap<>(POOL_SIZE);

    /**
     * Bumped by {@link #invalidateBeanMetadata(Class)} - i.e. by every registration API - so that a property
     * scan running concurrently can tell that the model it just derived is already stale.
     *
     * <p>{@link #loadPropGetSetMethodList(Class)} deliberately scans <i>outside</i> the
     * {@link #METADATA_LOCK} monitor, because the scan executes application code. That opens a
     * window in which a registration can land between the scan and its publication; comparing the epoch under
     * the monitor closes it by rescanning instead of publishing a pre-registration model.</p>
     */
    private static final java.util.concurrent.atomic.AtomicLong beanMetadataEpoch = new java.util.concurrent.atomic.AtomicLong();

    /**
     * How many times {@link #loadPropGetSetMethodList(Class)} will re-derive a property model that a
     * concurrent registration invalidated before it could be published, before falling back to scanning under
     * the metadata monitor. Only there to guarantee termination.
     */
    private static final int MAX_UNLOCKED_SCAN_ATTEMPTS = 3;

    static {
        registeredNonBeanClass.put(Object.class, Object.class);
        registeredNonBeanClass.put(Class.class, Class.class);
        registeredNonBeanClass.put(Calendar.class, Calendar.class);
        registeredNonBeanClass.put(java.util.Date.class, java.util.Date.class);
        registeredNonBeanClass.put(java.sql.Date.class, java.sql.Date.class);
        registeredNonBeanClass.put(java.sql.Time.class, java.sql.Time.class);
        registeredNonBeanClass.put(java.sql.Timestamp.class, java.sql.Timestamp.class);
        registeredNonBeanClass.put(Throwable.class, Throwable.class);
        registeredNonBeanClass.put(Error.class, Error.class);
        registeredNonBeanClass.put(Exception.class, Exception.class);
        registeredNonBeanClass.put(RuntimeException.class, RuntimeException.class);
    }

    private static final Class<?> recordClass;

    static {
        Class<?> cls = null;

        try {
            cls = Class.forName("java.lang.Record");
        } catch (final ClassNotFoundException e) {
            // ignore.
        }

        recordClass = cls;
    }

    private static final ClassCache<Boolean> recordClassPool = new ClassCache<>();

    /**
     * The point past which the name-conversion pools and the per-class negative lookup caches stop
     * accepting new entries.
     *
     * <p>These caches are keyed by caller-supplied strings, so without a cap they grow for the lifetime of
     * the JVM &mdash; deserializing documents with externally-controlled field names is enough to do it. The
     * cap matches the sizing hint the pools are constructed with, so the backing table never has to grow
     * past its declared size.</p>
     */
    private static final int MAX_CACHED_NAMES = POOL_SIZE * 2;

    /**
     * The longest caller-supplied spelling {@link #resolveAlias(Class, String, Map)} will even consider matching.
     * Also bounds admission of caller spellings to the optimization caches, without limiting exact lookup or conversion.
     *
     * <p>This bounds fuzzy comparison work and retained caller data; it is not a limit on Java property names.
     * Longer declared names still resolve through exact metadata lookup. Refusing to match longer aliases keeps
     * the fuzzy comparison (which strips underscores and accessor prefixes) from scanning arbitrarily long strings.
     * The alias resolver in {@code ParserUtil.BeanInfo} applies the same limit - keep the two in sync.</p>
     */
    private static final int MAX_PROP_NAME_LENGTH = 128;

    /**
     * Memoizes {@code key -> value} only for bounded-length keys while {@code pool} is below {@link #MAX_CACHED_NAMES}.
     *
     * <p>Every one of these pools is a pure cache: skipping an insert costs a recomputation on the next
     * lookup and changes no result. See {@link #MAX_CACHED_NAMES} for why the cap is needed at all.</p>
     *
     * @param <V> the cached value type
     * @param pool the cache to insert into
     * @param key the cache key
     * @param value the value to memoize
     * @return {@code value}, so callers can {@code return cacheName(pool, key, compute())}
     */
    private static <V> V cacheName(final Map<String, V> pool, final String key, final V value) {
        // size() on a ConcurrentHashMap is a cheap sumCount(); a small overshoot under concurrency is
        // harmless, since the cap is about bounding growth rather than an exact limit.
        if (key.length() <= MAX_PROP_NAME_LENGTH && pool.size() < MAX_CACHED_NAMES) {
            pool.put(key, value);
        }

        return value;
    }

    /**
     * Memoizes the outcome of one caller-supplied property-name lookup - the resolved accessor, or the
     * not-found sentinel - so the next lookup for the same spelling is a map hit instead of a full accessor
     * rescan. The entry is only added for bounded-length spellings while the per-class cache is below {@link #MAX_CACHED_NAMES}.
     *
     * <p>Both outcomes have to be capped, because both are keyed by the <i>caller's</i> spelling rather than by
     * the bean's property name, and neither is bounded by the bean. The miss side is obvious. The hit side is
     * not: {@link #resolveAlias(Class, String, Map)} deliberately accepts an unbounded family of spellings for one property -
     * underscores are stripped, so {@code c_ity}, {@code ci__ty}, {@code _city_} and so on all resolve to
     * {@code city} - and each distinct spelling used to be cached forever.</p>
     *
     * <p>The canonical {@code propName -> accessor} entries seeded by {@link #loadPropGetSetMethodList} do not
     * go through here: their number <i>is</i> bounded by the bean, and they must never be crowded out.</p>
     *
     * @param <V> the cached accessor type ({@link Method} or {@link Field}), or its not-found sentinel
     * @param propMap the per-class accessor cache
     * @param propName the caller-supplied property name that was looked up
     * @param value the resolved accessor, or the cache's not-found sentinel
     */
    private static <V> void cachePropLookup(final Map<String, V> propMap, final String propName, final V value) {
        // The entry cap alone would still retain arbitrarily large caller strings. This controls
        // admission only: exact property lookup and name conversion retain their normal behavior.
        if (propName.length() <= MAX_PROP_NAME_LENGTH && propMap.size() < MAX_CACHED_NAMES) {
            propMap.put(propName, value);
        }
    }

    /**
     * Checks if the specified class is a bean class.
     *
     * <p>{@link Throwable} and all its subclasses are excluded, even when annotated with {@code @Entity} or {@code @Record}.
     * Their property-name, field and accessor maps are empty; named property lookups reject them as non-beans.</p>
     *
     * <p>A class is <b>not</b> a bean class if it has been passed to {@link #registerNonBeanClass(Class)};
     * that registration outranks every rule below. Otherwise a class is considered a bean class if it:</p>
     * <ul>
     *   <li>Is annotated with {@code @Entity} (including {@code javax.persistence.Entity} or {@code jakarta.persistence.Entity}), or</li>
     *   <li>Is a record class (Java 14+) or annotated with {@code @Record}, or</li>
     *   <li>Has at least one property (see {@link #getPropNameList(Class)} for what counts as one - a
     *       getter/setter pair, or simply a {@code public} non-{@code static} non-{@code final} field) and is not a
     *       {@link CharSequence}, {@link Number}, {@link Map}, {@link Collection}, or {@link Map.Entry} implementation</li>
     * </ul>
     *
     * <p>A call overlapping a property registration may return its earlier property snapshot's classification.
     * That result is not cached across the registration; calls begun after registration completes use the updated model.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Beans.isBeanClass(User.class);     // returns true  (POJO with a getter/setter pair)
     * Beans.isBeanClass(Integer.class);  // returns false (Number subclass)
     * Beans.isBeanClass(String.class);   // returns false (CharSequence)
     * Beans.isBeanClass(null);           // returns false
     *
     * class Money { private long cents; public long getCents() { return cents; } public void setCents(long c) { cents = c; } }
     * Beans.isBeanClass(Money.class);     // returns true
     * Beans.registerNonBeanClass(Money.class);
     * Beans.isBeanClass(Money.class);     // returns false (explicitly registered as a non-bean)
     * }</pre>
     *
     * @param targetClass the class to be checked.
     * @return {@code true} if the specified class is a bean class, {@code false} otherwise.
     * @see #getPropNameList(Class)
     * @see #registerNonBeanClass(Class)
     */
    public static boolean isBeanClass(final Class<?> targetClass) {
        // Throwable is excluded even when annotated as an entity or explicitly given property accessors.
        if (targetClass == null || Throwable.class.isAssignableFrom(targetClass)) {
            return false;
        }

        // The explicit non-bean registry outranks every other rule, including the @Entity/@Record
        // annotations. It used to be consulted only by the property scan, so registering an annotated
        // entity left this method answering `true` for a class whose getPropNameList() was now empty -
        // an inconsistent pair that made `if (isBeanClass(c)) { ...iterate props... }` silently do nothing.
        if (registeredNonBeanClass.containsKey(targetClass)) {
            return false;
        }

        Boolean ret = beanClassPool.get(targetClass);

        if (ret == null) {
            final long epoch;

            synchronized (METADATA_LOCK) {
                ret = beanClassPool.get(targetClass);

                if (ret != null) {
                    return ret;
                }

                // Invalidation advances the epoch before clearing its pools. Capture it under the same
                // lock so a pre-registration property snapshot cannot be paired with the new epoch.
                epoch = beanMetadataEpoch.get();
            }

            // Property discovery may execute application code; keep it outside the metadata monitor.
            ret = annotatedWithEntity(targetClass) || isRecordClass(targetClass)
                    || (!CharSequence.class.isAssignableFrom(targetClass) && !Number.class.isAssignableFrom(targetClass)
                            && !Map.class.isAssignableFrom(targetClass) && !Collection.class.isAssignableFrom(targetClass)
                            && !Map.Entry.class.isAssignableFrom(targetClass) && N.notEmpty(getPropNameList(targetClass)));

            synchronized (METADATA_LOCK) {
                // An overlapping call may return its old snapshot, but must not cache it after registration.
                if (beanMetadataEpoch.get() == epoch) {
                    beanClassPool.put(targetClass, ret);
                }
            }
        }

        return ret;
    }

    /**
     * Builds the "this is not a bean class" failure for the {@code getProp*} lookups, naming the actual reason.
     *
     * <p>{@link #isBeanClass(Class)} answers {@code false} for several quite different situations, and the old
     * single message ("No property getter/setter method or public field found") only described one of them:
     * {@code String}, {@code Integer} and {@code ArrayList} all have accessors, they are simply excluded by
     * type, and an explicitly registered non-bean class may have had plenty. Reporting which rule rejected the
     * class turns an apparently wrong message into an actionable one.</p>
     *
     * @param targetClass the class that {@link #isBeanClass(Class)} rejected
     * @return the exception to throw
     */
    private static IllegalArgumentException newNotABeanClassException(final Class<?> targetClass) {
        final String reason;

        if (targetClass == null) {
            reason = "the class is null";
        } else if (Throwable.class.isAssignableFrom(targetClass)) {
            reason = "Throwable subclasses are never treated as beans";
        } else if (registeredNonBeanClass.containsKey(targetClass)) {
            reason = "it is registered as a non-bean class - see Beans.registerNonBeanClass(Class)";
        } else if (CharSequence.class.isAssignableFrom(targetClass)) {
            reason = "CharSequence implementations are never treated as beans";
        } else if (Number.class.isAssignableFrom(targetClass)) {
            reason = "Number implementations are never treated as beans";
        } else if (Map.Entry.class.isAssignableFrom(targetClass)) {
            reason = "Map.Entry implementations are never treated as beans";
        } else if (Map.class.isAssignableFrom(targetClass)) {
            reason = "Map implementations are never treated as beans";
        } else if (Collection.class.isAssignableFrom(targetClass)) {
            reason = "Collection implementations are never treated as beans";
        } else {
            reason = "no property getter/setter method or public field was found";
        }

        return new IllegalArgumentException(
                "Not a bean class: " + (targetClass == null ? "null" : ClassUtil.getCanonicalClassName(targetClass)) + " - " + reason);
    }

    /**
     * Validates a bean class for internal consumers in other packages, using the same rejection reasons as property lookup.
     *
     * @param targetClass the class to validate
     * @throws IllegalArgumentException if the class is null or is not a bean class
     */
    @Internal
    public static void checkBeanClass(final Class<?> targetClass) throws IllegalArgumentException {
        if (!isBeanClass(targetClass)) {
            throw newNotABeanClassException(targetClass);
        }
    }

    /**
     * {@link ParserUtil#getBeanInfo(Class)} for a public entry point, rejecting a non-bean class with the
     * reason-bearing {@link #newNotABeanClassException(Class)} shared with ParserUtil.
     *
     * @param targetClass the class; must not be {@code null}
     * @return the bean info
     * @throws IllegalArgumentException if {@code targetClass} is not a bean class
     */
    private static BeanInfo checkedBeanInfo(final Class<?> targetClass) throws IllegalArgumentException {
        // ParserUtil.getBeanInfo(Class) validates through checkBeanClass(Class) before anything else - the same
        // isBeanClass test and the same exception - so checking here as well only ran isBeanClass twice per call.
        return ParserUtil.getBeanInfo(targetClass);
    }

    /**
     * Resolves caller-supplied property names (an {@code ignoredPropNames} set, or a {@link BeanMapBuilder}'s
     * exclusions) to canonical property names of {@code beanInfo}, so that an exclusion matches whichever
     * spelling the caller used - {@code "first_name"}, {@code "FirstName"} and {@code "firstName"} all exclude
     * {@code firstName}, exactly as they would all select it.
     *
     * <p>Exclusion sets used to be compared verbatim against canonical names, so a mis-cased or snake-cased
     * entry silently excluded nothing: an exclusion list is typically there to strip sensitive fields, and that
     * failed open. A name that matches no property (and a {@code null} element) is kept as written rather than
     * rejected - an exclusion is a filter, not a selection, so it simply excludes nothing.</p>
     *
     * <p>Private: nothing outside this class uses it, like the rest of this helper family.</p>
     *
     * @param beanInfo the bean the names are resolved against
     * @param propNames the names to resolve; may be {@code null} or empty
     * @return the canonical names, or {@code null} if {@code propNames} is {@code null} or empty
     */
    private static Set<String> canonicalPropNames(final BeanInfo beanInfo, final Collection<String> propNames) {
        if (N.isEmpty(propNames)) {
            return null;
        }

        final Set<String> canonical = N.newHashSet(propNames.size());

        for (final String propName : propNames) {
            final PropInfo propInfo = propName == null ? null : beanInfo.getPropInfo(propName);

            canonical.add(propInfo == null ? propName : propInfo.name);
        }

        return canonical;
    }

    /**
     * Checks if the specified class is a record class.
     *
     * <p>A class is considered a record class if:</p>
     * <ul>
     *   <li>It extends java.lang.Record (Java 14+)</li>
     *   <li>It is annotated with {@code @Record}</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * record Point(int x, int y) {}
     * Beans.isRecordClass(Point.class);   // returns true  (extends java.lang.Record)
     * Beans.isRecordClass(User.class);    // returns false (regular bean)
     * Beans.isRecordClass(String.class);  // returns false
     * Beans.isRecordClass(null);          // returns false
     * }</pre>
     *
     * @param targetClass the class to be checked.
     * @return {@code true} if the specified class is a record class, {@code false} otherwise.
     */
    public static boolean isRecordClass(final Class<?> targetClass) {
        if (targetClass == null) {
            return false;
        }

        // The mapping function uses its own argument (not targetClass) so it captures nothing and is not re-allocated per call.
        return recordClassPool.computeIfAbsent(targetClass,
                k -> (recordClass != null && recordClass.isAssignableFrom(k)) || k.getAnnotation(Record.class) != null);
    }

    private static final BuilderInfo NO_BUILDER_INFO = new BuilderInfo(null, null, null);

    /**
     * Retrieves or creates a {@link BeanInfo} instance for the specified type.
     *
     * <p>This method maintains a cache of BeanInfo instances to improve performance.
     * The BeanInfo contains metadata about the class including property information,
     * annotations, and type details.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BeanInfo beanInfo = Beans.getBeanInfo(User.class);   // beanInfo is cached metadata for User
     * for (PropInfo prop : beanInfo.propInfoList) {
     *     System.out.println(prop.name + ": " + prop.clazz);   // prints e.g. "name: class java.lang.String"
     * }
     *
     * Beans.getBeanInfo(String.class);   // throws IllegalArgumentException (not a bean class)
     * }</pre>
     *
     * @param beanType the bean type to get bean information for; must be a {@link Class} or a
     *        {@link java.lang.reflect.ParameterizedType} whose raw type is a {@link Class}, and must not be {@code null}.
     * @return a {@link BeanInfo} instance containing metadata about the specified type.
     * @throws IllegalArgumentException if {@code beanType} is {@code null}, is neither a {@link Class} nor a
     *         {@link java.lang.reflect.ParameterizedType} with a {@link Class} raw type, if the specified type is not a bean
     *         class (see {@link #isBeanClass(Class)}; the message names the reason, e.g. that {@code CharSequence}
     *         implementations are never treated as beans), or if its bean metadata is invalid (e.g., conflicting aliases
     *         or invalid format/regex patterns).
     * @throws UnsupportedOperationException if a {@code java.time.LocalDate} or {@code java.time.LocalTime} property uses
     *         the {@code "long"} date format.
     * @see ParserUtil#getBeanInfo(java.lang.reflect.Type)
     */
    public static BeanInfo getBeanInfo(final java.lang.reflect.Type beanType) throws IllegalArgumentException {
        return ParserUtil.getBeanInfo(beanType);
    }

    /**
     * Refreshes the cached bean property information for the specified class.
     *
     * <p>This method invalidates the cached {@link BeanInfo} for the specified class, forcing
     * it to be recreated on the next call to {@link #getBeanInfo(java.lang.reflect.Type)}.
     * This is only needed when a class's structure is modified dynamically at runtime.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // After dynamically modifying a class
     * Beans.refreshBeanPropInfo(ModifiedClass.class);
     * }</pre>
     *
     * @param targetClass the class whose cached bean property information should be refreshed.
     * @see ParserUtil#refreshBeanPropInfo(java.lang.reflect.Type)
     * @deprecated internal use only
     */
    @Deprecated
    @Internal
    public static void refreshBeanPropInfo(final Class<?> targetClass) {
        ParserUtil.refreshBeanPropInfo(targetClass);
    }

    /**
     * Retrieves the builder information for the specified class.
     * The builder information includes the builder class type, a factory for creating builder instances,
     * and a function to build the target object from the builder.
     *
     * <p>This method looks for common builder patterns:</p>
     * <ul>
     *   <li>Static methods named "builder", "newBuilder", or "createBuilder"</li>
     *   <li>Builder classes with "build" or "create" methods</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class Person {
     *     private final String name;
     *     private Person(String name) { this.name = name; }
     *     public static Builder builder() { return new Builder(); }
     *     static class Builder {
     *         private String name;
     *         public Builder name(String name) { this.name = name; return this; }
     *         public Person build() { return new Person(name); }
     *     }
     * }
     * class User {}
     *
     * // Person has a static builder() method returning a Builder with a build() method
     * Beans.BuilderInfo info = Beans.getBuilderInfo(Person.class);   // returns a non-null BuilderInfo
     * if (info != null) {
     *     Person.Builder builder = (Person.Builder) info.newBuilder();
     *     builder.name("Ada");
     *     Person instance = (Person) info.build(builder);
     * }
     *
     * Beans.getBuilderInfo(User.class);  // returns null (no builder pattern detected)
     * Beans.getBuilderInfo(null);        // throws IllegalArgumentException
     * }</pre>
     *
     * @param targetClass the class for which the builder information is to be retrieved.
     * @return a {@link BuilderInfo} describing the builder class, a builder factory, and a build function,
     *         or {@code null} if no builder pattern is detected for the class.
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}.
     */
    @MayReturnNull
    public static BuilderInfo getBuilderInfo(final Class<?> targetClass) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        BuilderInfo builderInfo = builderMap.get(targetClass);

        if (builderInfo == null) {
            Tuple2<Method, Method> pair = findBuilderAndBuildMethods(targetClass, targetClass);

            if (pair == null) {
                for (final Class<?> declaredClass : targetClass.getDeclaredClasses()) {
                    pair = findBuilderAndBuildMethods(declaredClass, targetClass);

                    if (pair != null) {
                        break;
                    }
                }
            }

            if (pair != null) {
                final Method finalBuilderMethod = pair._1;
                final Method finalBuildMethod = pair._2;
                final Class<?> builderClass = finalBuilderMethod.getReturnType();

                // A non-public bean or builder class (the documented package-private shape) has public
                // builder()/build() methods that are still inaccessible from here; the scan already does the
                // same for ordinary getters and setters.
                ClassUtil.setAccessibleQuietly(finalBuilderMethod, true);
                ClassUtil.setAccessibleQuietly(finalBuildMethod, true);

                final com.landawn.abacus.util.function.Supplier<Object> builderSupplier = () -> ClassUtil.invokeMethod(finalBuilderMethod,
                        N.EMPTY_OBJECT_ARRAY);
                final com.landawn.abacus.util.function.Function<Object, Object> buildFunc = instance -> ClassUtil.invokeMethod(instance, finalBuildMethod,
                        N.EMPTY_OBJECT_ARRAY);

                builderInfo = new BuilderInfo(builderClass, builderSupplier, buildFunc);
                builderMap.put(targetClass, builderInfo);

                return builderInfo;
            }

            builderInfo = NO_BUILDER_INFO;
            builderMap.put(targetClass, builderInfo);
        }

        return builderInfo.builderClass == null ? null : builderInfo;
    }

    private static final String[] BUILDER_FACTORY_NAMES = { "builder", "newBuilder", "createBuilder" };

    private static final String[] BUILD_METHOD_NAMES = { "build", "create" };

    private static Tuple2<Method, Method> findBuilderAndBuildMethods(final Class<?> factoryOwner, final Class<?> beanClass) {
        for (final String factoryName : BUILDER_FACTORY_NAMES) {
            final Method candidate;

            try {
                candidate = factoryOwner.getDeclaredMethod(factoryName);
            } catch (final Exception e) {
                continue;
            }

            if (candidate.getParameterCount() == 0 && Modifier.isStatic(candidate.getModifiers()) && Modifier.isPublic(candidate.getModifiers())
                    && !void.class.equals(candidate.getReturnType())) {
                final Method buildMethod = getBuildMethod(candidate.getReturnType(), beanClass);

                if (buildMethod != null) {
                    return Tuple.of(candidate, buildMethod);
                }
            }
        }

        return null;
    }

    private static Method getBuildMethod(final Class<?> builderClass, final Class<?> beanClass) {
        for (final String methodName : BUILD_METHOD_NAMES) {
            Method bridgeFallback = null;

            try {
                final Method buildMethod = builderClass.getMethod(methodName);

                if (isBuildMethod(buildMethod, beanClass)) {
                    if (!buildMethod.isBridge()) {
                        return buildMethod;
                    }

                    bridgeFallback = buildMethod;
                }
            } catch (final Exception e) {
                // ignore
            }

            // Fallback in case a covariant override coexists with an inherited or bridge overload of the same name.
            for (final Method candidate : builderClass.getMethods()) {
                if (methodName.equals(candidate.getName()) && isBuildMethod(candidate, beanClass)) {
                    if (!candidate.isBridge()) {
                        return candidate;
                    }

                    if (bridgeFallback == null) {
                        bridgeFallback = candidate;
                    }
                }
            }

            // A public builder inheriting public build()/create() from a non-public superclass only exposes
            // a javac accessibility bridge in getMethod()/getMethods(), so fall back to it if no non-bridge matches.
            if (bridgeFallback != null) {
                return bridgeFallback;
            }
        }

        return null;
    }

    /**
     * Whether {@code method} is usable as a builder's terminal {@code build()}/{@code create()}.
     *
     * <p>It has to be an <i>instance</i> method: {@link #getBuilderInfo(Class)} invokes it on the populated
     * builder, and a {@code static} one would be called with that builder silently discarded, returning a bean
     * with none of the values the caller set. The mirror-image check on the builder factory
     * ({@link #findBuilderAndBuildMethods(Class, Class)}) has always required {@code static}; this end had no
     * modifier check at all beyond {@code public}.</p>
     *
     * @param method the candidate, or {@code null}
     * @param beanClass the type the builder must produce
     * @return {@code true} if {@code method} can be used to build {@code beanClass}
     */
    private static boolean isBuildMethod(final Method method, final Class<?> beanClass) {
        return method != null && method.getParameterCount() == 0 && Modifier.isPublic(method.getModifiers()) && !Modifier.isStatic(method.getModifiers())
                && beanClass.isAssignableFrom(method.getReturnType());
    }

    /**
     * The builder metadata for a bean class, as returned by {@link #getBuilderInfo(Class)}: the builder
     * class, a factory that creates a new (empty) builder instance, and a function that builds the target
     * bean from a populated builder.
     */
    public static final class BuilderInfo {
        private final Class<?> builderClass;
        private final com.landawn.abacus.util.function.Supplier<Object> builderSupplier;
        private final com.landawn.abacus.util.function.Function<Object, Object> buildFunc;

        BuilderInfo(final Class<?> builderClass, final com.landawn.abacus.util.function.Supplier<Object> builderSupplier,
                final com.landawn.abacus.util.function.Function<Object, Object> buildFunc) {
            this.builderClass = builderClass;
            this.builderSupplier = builderSupplier;
            this.buildFunc = buildFunc;
        }

        /**
         * Returns the builder class (the type returned by the discovered {@code builder()} /
         * {@code newBuilder()} / {@code createBuilder()} method).
         *
         * @return the builder class.
         */
        public Class<?> builderClass() {
            return builderClass;
        }

        /**
         * Creates and returns a new, empty builder instance by invoking the discovered builder factory method.
         *
         * @return a new builder instance.
         * @throws RuntimeException if access to the builder factory method is denied or the factory method throws an exception.
         */
        public Object newBuilder() throws RuntimeException {
            return builderSupplier.get();
        }

        /**
         * Builds the target bean from the given (populated) builder instance by invoking the builder's
         * {@code build()} / {@code create()} method.
         *
         * @param builder a builder instance, typically obtained from {@link #newBuilder()}.
         * @return the built bean instance.
         * @throws IllegalArgumentException if {@code builder} is not an instance of the {@link #builderClass() builder class}.
         * @throws NullPointerException if {@code builder} is {@code null}.
         * @throws RuntimeException if access to the build method is denied or the build method throws an exception.
         */
        public Object build(final Object builder) throws IllegalArgumentException, NullPointerException, RuntimeException {
            return buildFunc.apply(builder);
        }
    }

    /**
     * Registers a class as a non-bean class. Non-bean classes are excluded from
     * bean property introspection and are treated as simple value types.
     *
     * <p>This is useful for classes that should not be treated as JavaBeans,
     * such as primitive wrappers, dates, or custom value objects.</p>
     *
     * <p>The registration is <b>inherited and absolute</b>: {@link #isBeanClass(Class)} answers {@code false}
     * for {@code targetClass} even when it is annotated {@code @Entity} or is a record, and the accessors {@code targetClass}
     * declares stop being properties of its subclasses too - a subclass keeps only what it declares itself.
     * That is how the built-in registrations ({@link java.util.Date}, {@link java.util.Calendar}, ...) keep a
     * bean that extends one of them from exposing the base type's accessors. Already-introspected classes are
     * re-derived, so the effect does not depend on whether they were introspected before or after this call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class Money { private long cents; public long getCents() { return cents; } public void setCents(long c) { cents = c; } }
     * class Price extends Money { private String currency;
     *                             public String getCurrency() { return currency; }
     *                             public void setCurrency(String c) { currency = c; } }
     *
     * Beans.isBeanClass(Money.class);      // returns true before registration
     * Beans.getPropNameList(Price.class);  // returns ["cents", "currency"]
     *
     * // From now on Money is treated as a simple value type during introspection.
     * Beans.registerNonBeanClass(Money.class);
     *
     * Beans.isBeanClass(Money.class);      // returns false
     * Beans.getPropNameList(Money.class);  // returns []
     * Beans.getPropNameList(Price.class);  // returns ["currency"] - "cents" is inherited from a non-bean
     *
     * Beans.registerNonBeanClass(Money.class);   // no exception thrown
     * }</pre>
     *
     * @param targetClass the class to be registered as a non-bean class; must not be {@code null}.
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}.
     * @see #isBeanClass(Class)
     */
    public static void registerNonBeanClass(final Class<?> targetClass) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        applyRegistration(targetClass, () -> {
            registeredNonBeanClass.put(targetClass, targetClass);
            registeredXmlBindingClassList.put(targetClass, false);
        });
    }

    /**
     * Records a registration and drops every property model it could have changed - {@code targetClass}'s own, that
     * of every already-introspected subtype of {@code targetClass}, because a registration against a base type
     * also governs the accessors its subtypes inherit, and that of every already-introspected bean whose builder class
     * is {@code targetClass} or one of its subtypes, because the bean's cached parser model holds the builder's setters.
     *
     * <p>All four registration APIs route through here. Two of them used to skip the subtype sweep entirely,
     * which made their effect depend on introspection order: registering a base type before any subtype was
     * introspected worked, registering it afterwards silently did not.</p>
     *
     * <p>The invalidation is deliberately <i>all</i> that happens under the monitor. The stale models are not
     * re-derived here: re-deriving runs application code (see {@link #loadPropGetSetMethodList(Class)}), and
     * the next lookup rebuilds them lazily with exactly the same result.</p>
     *
     * @param targetClass the class the registration is about
     * @param registration the pool update to perform; run while holding the metadata monitor
     */
    private static void applyRegistration(final Class<?> targetClass, final Runnable registration) {
        applyRegistration(targetClass, () -> {
            registration.run();
            return true;
        });
    }

    @SuppressWarnings("deprecation")
    private static void applyRegistration(final Class<?> targetClass, final BooleanSupplier registration) {
        synchronized (METADATA_LOCK) {
            if (!registration.getAsBoolean()) {
                return;
            }

            final Set<Class<?>> classesToRefresh = N.newLinkedHashSet();
            classesToRefresh.add(targetClass);

            // A registration for a base type also applies to already-introspected subtypes. The index is
            // copied because invalidateBeanMetadata below removes from it.
            for (final Class<?> cachedClass : new ArrayList<>(introspectedClasses.keySet())) {
                if (targetClass.isAssignableFrom(cachedClass)) {
                    classesToRefresh.add(cachedClass);
                } else {
                    // A bean is affected too when the registration covers its builder class: its setter pools and the
                    // parser's cached BeanInfo (which captured the builder's setters) would keep the old model. A builder
                    // published only through its bean is not in this index, so it is reached through the bean.
                    final BuilderInfo builderInfo = builderMap.get(cachedClass);

                    if (builderInfo != null && builderInfo.builderClass != null && targetClass.isAssignableFrom(builderInfo.builderClass)) {
                        classesToRefresh.add(cachedClass);
                    }
                }
            }

            for (final Class<?> classToRefresh : classesToRefresh) {
                invalidateBeanMetadata(classToRefresh);
            }

            // A dotted-path getter chain cached for ANY class ("inner.city" on Outer) embeds the accessors of
            // the nested types it passes through, so a registration against one of those types makes it stale
            // too - and the subtype sweep above cannot find such a class. The chains are pure caches, rebuilt
            // on the next lookup, so drop them for every introspected class.
            for (final Class<?> cachedClass : introspectedClasses.keySet()) {
                beanInlinePropGetMethodPool.remove(cachedClass);
            }

            // Evict ParserUtil.beanInfoPool while still holding METADATA_LOCK so concurrent metadata readers
            // cannot observe the incremented epoch alongside a not-yet-evicted BeanInfo and cache stale results.
            for (final Class<?> classToRefresh : classesToRefresh) {
                ParserUtil.refreshBeanPropInfo(classToRefresh);
            }
        }
    }

    /**
     * Drops every piece of cached metadata derived from {@code targetClass}'s property model.
     *
     * <p>The registration APIs each used to clear their own hand-picked subset of the pools below, and the
     * subsets disagreed: {@code registerXmlBindingClass} and {@code registerNonBeanClass} left
     * {@code beanDeclaredPropNameListPool} and the {@code beanProp*MethodPool}s holding the pre-registration
     * property model, and none of them cleared {@code beanClassPool}, so {@link #isBeanClass(Class)} could keep
     * answering {@code true} for a class whose last property had just been excluded. Every registration now
     * routes through this one method so a class cannot be half-invalidated.</p>
     *
     * <p>{@code declaredFieldPool} is deliberately not cleared: it caches raw {@link Class#getDeclaredFields()}
     * output, which no registration can change.</p>
     *
     * <p>If {@code targetClass} has an already-detected builder, that builder class's metadata is dropped too, because
     * {@link #publishPropAccessors} writes part of it (the builder setter pools) as a side effect of
     * introspecting {@code targetClass}. Strictly, those pools are derived from {@code builderClass.getMethods()} and
     * {@link #getPropNameByMethod}, neither of which consults a registration, so a registration against
     * {@code targetClass} cannot by itself make them wrong - the drop is a deliberately conservative choice, and
     * {@code BeansRegressionBTest.testD6_registrationInvalidatesTheBuilderClassPoolsToo} pins it. <b>Do not
     * "simplify" it away.</b> What a caller sees afterwards is the re-derived builder model, and
     * {@link #builderOwnerMap} is what makes that re-derivation go back through {@code targetClass}: a standalone scan of
     * a canonical builder (private fields, fluent one-argument methods) derives no properties at all, so without
     * that index the drop would silently replace the builder's setters with an empty model. {@code builderMap} is
     * read without computing, because a builder that has never been detected cannot have populated those pools
     * either. The builder detection itself, and the owner index, are purely structural and are never
     * invalidated.</p>
     *
     * <p>The drop has to be <i>symmetric</i>, which is why the builder class goes through exactly the same
     * {@link #dropDerivedMetadata(Class)} as {@code targetClass} rather than through a hand-picked subset of it. Any
     * partial drop leaves two pools disagreeing, and the {@code getProp*} families do not all read the same one:
     * {@link #loadPropGetSetMethodList} decides "already introspected?" from {@code beanDeclaredPropGetMethodPool}
     * alone, so an entry surviving there stops the model from ever being republished - which is how
     * {@code getPropSetters(builderClass)} came to spin forever waiting for the setter pool that had been
     * dropped; and {@link #getPropGetter(Class, String)} answers from {@code beanPropGetMethodPool}, so an entry
     * surviving there is returned as-is and the re-derivation this method exists to force never happens.</p>
     *
     * <p>Callers must hold the {@link #METADATA_LOCK} monitor.</p>
     *
     * @param targetClass the class whose derived metadata is now stale
     */
    private static void invalidateBeanMetadata(final Class<?> targetClass) {
        // Every registration funnels through here, so this is the one place that has to advertise "the
        // property model changed" to a scan that is running concurrently - see beanMetadataEpoch.
        beanMetadataEpoch.incrementAndGet();

        final BuilderInfo builderInfo = builderMap.get(targetClass);

        // The cls == builderClass case needs no separate drop: the call below covers it.
        if (builderInfo != null && builderInfo.builderClass != null && !builderInfo.builderClass.equals(targetClass)) {
            dropDerivedMetadata(builderInfo.builderClass);
        }

        dropDerivedMetadata(targetClass);
    }

    /**
     * Removes every pool entry derived from one class's property model, so that no pool is left holding a value
     * that disagrees with another - see {@link #invalidateBeanMetadata(Class)}, the only caller, which applies
     * this to the bean and to its builder class alike.
     *
     * <p>{@code declaredFieldPool}, {@code methodPropNamePool}, {@code builderMap} and {@link #builderOwnerMap}
     * are deliberately not touched: each of them answers a question about the class's own shape, which no
     * registration changes.</p>
     *
     * <p>Callers must hold the {@link #METADATA_LOCK} monitor.</p>
     *
     * @param targetClass the class whose derived metadata is now stale
     */
    private static void dropDerivedMetadata(final Class<?> targetClass) {
        beanClassPool.remove(targetClass);
        beanDiffIgnoredPropNamesPool.remove(targetClass);
        beanDeclaredPropNameListPool.remove(targetClass);
        beanDeclaredPropFieldPool.remove(targetClass);
        beanDeclaredPropGetMethodPool.remove(targetClass);
        beanDeclaredPropSetMethodPool.remove(targetClass);
        beanPropFieldPool.remove(targetClass);
        beanPropGetMethodPool.remove(targetClass);
        beanPropSetMethodPool.remove(targetClass);
        beanInlinePropGetMethodPool.remove(targetClass);

        // Keep the subtype index in step with the caches it indexes: this class is no longer introspected,
        // so a later registration must not try to refresh it until it has been scanned again.
        introspectedClasses.remove(targetClass);
    }

    /**
     * Registers a non-property get/set method for the specified class.
     * This excludes specific methods from being considered as property accessors
     * during bean introspection.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Exclude the "internal" property (getInternal/setInternal) from introspection
     * // Now MyClass.getInternal() won't be considered a property getter
     * Beans.registerNonPropertyAccessor(MyClass.class, "internal");
     *
     * // Registering a name that is not even a property is harmless (no exception)
     * Beans.registerNonPropertyAccessor(MyClass.class, "nonexistent");
     * }</pre>
     *
     * @param targetClass the class for which the non-property get/set method is to be registered.
     * @param propName the name of the property to be registered as a non-property get/set method.
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}, or if {@code propName} is {@code null} or empty.
     */
    public static void registerNonPropertyAccessor(final Class<?> targetClass, final String propName) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);
        N.checkArgNotEmpty(propName, cs.propName);

        applyRegistration(targetClass, () -> {
            synchronized (registeredNonPropGetSetMethodPool) {
                final Set<String> set = registeredNonPropGetSetMethodPool.computeIfAbsent(targetClass, k -> N.newHashSet());

                set.add(propName);
            }
        });
    }

    /**
     * Registers a getter or setter method as the property accessor for the specified property name.
     * The method must be recognized as a getter (starts with {@code get}, {@code is}, or {@code has},
     * or matches a field name) or a setter (starts with {@code set}, or matches a field name).
     * The registration applies to the method's declaring class and all assignable subclasses.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Method customGetter = MyClass.class.getMethod("getFullName");
     *
     * // Now getFullName() is registered as the getter for property "name"
     * Beans.registerPropertyAccessor("name", customGetter);
     *
     * Method toString = Object.class.getMethod("toString");
     * Beans.registerPropertyAccessor("x", toString);   // throws IllegalArgumentException (not a getter/setter)
     * }</pre>
     *
     * @param propName the name of the property to associate with the method.
     * @param method the getter or setter method to register as the property accessor.
     * @throws IllegalArgumentException if {@code propName} is {@code null} or empty, {@code method} is {@code null},
     *         the method is not a valid getter or setter, or if {@code propName} is already associated with a different
     *         discovered or directly registered accessor on {@code method}'s declaring class.
     */
    public static void registerPropertyAccessor(final String propName, final Method method) throws IllegalArgumentException {
        N.checkArgNotEmpty(propName, cs.propName);
        N.checkArgNotNull(method, cs.method);

        final Class<?> cls = method.getDeclaringClass();
        final boolean isGetter = isGetMethod(method);

        if (!isGetter && !isSetMethod(method)) {
            throw new IllegalArgumentException("Not a property getter/setter method: " + method.getName() + " - " + accessorRejectionReason(method));
        }

        // Warm the accessor pools before taking the metadata monitor: the conflict check below needs the
        // discovered accessors, and deriving them runs application code, which must not happen under the
        // global lock. Only if a concurrent registration invalidates this warm-up in between does the
        // getPropGetters/getPropSetters call inside the registration re-derive the model, then under the lock.
        loadPropGetSetMethodList(cls);

        applyRegistration(cls, () -> {
            final Map<Class<?>, Map<String, Method>> registeredPool = isGetter ? registeredPropGetMethodPool : registeredPropSetMethodPool;

            // The DECLARED pools, not beanPropGetMethodPool/beanPropSetMethodPool: those also memoize the
            // outcome of every tolerant getPropGetter/getPropSetter lookup under the caller's own spelling
            // (see cachePropLookup), so an earlier, side-effect-free lookup of this very alias would make the
            // conflict check fire where the same registration succeeds without it. Registering an alias must
            // not depend on whether somebody looked it up first.
            final Map<String, Method> propMethodMap = isGetter ? getPropGetters(cls) : getPropSetters(cls);

            checkPropertyAccessorConflict(propName, method, cls, propMethodMap, registeredPool);

            registeredPool.computeIfAbsent(cls, k -> new ConcurrentCacheMap<>(16)).put(propName, method);
        });
    }

    /**
     * Names the rule of {@link #isGetMethod(Method)} / {@link #isSetMethod(Method)} that rejected {@code method},
     * for the {@link #registerPropertyAccessor(String, Method)} failure message. The message used to claim the
     * name "must start with 'get/is/has' or 'set'" whatever the actual reason was, even for a static
     * {@code getX()} or a {@code getX(int)}, whose names do start with {@code get}.
     *
     * @param method a method that neither {@code isGetMethod} nor {@code isSetMethod} accepts
     * @return a short description of why it is not a property accessor
     */
    private static String accessorRejectionReason(final Method method) {
        final String mn = method.getName();

        if (Modifier.isStatic(method.getModifiers())) {
            return "a static method cannot be a property accessor";
        }

        if (Object.class.equals(method.getDeclaringClass())) {
            return "a method declared by java.lang.Object cannot be a property accessor";
        }

        if (nonGetSetMethodName.contains(mn)) {
            return "'" + mn + "' is never treated as a property accessor";
        }

        final boolean fieldNamed = hasDeclaredInstanceField(method.getDeclaringClass(), mn);
        final boolean getterNamed = fieldNamed || hasGetterPrefix(mn);
        final boolean setterNamed = fieldNamed || hasSetterPrefix(mn);

        if (!getterNamed && !setterNamed) {
            return "the name must start with 'get/is/has' or 'set', or match a field name";
        }

        final int paramCount = method.getParameterCount();

        if (paramCount == 0) {
            return getterNamed ? "a getter must not return void" : "a setter must take exactly one parameter";
        }

        if (paramCount == 1) {
            return setterNamed ? "a setter must return void or a type assignable from its declaring class" : "a getter must not take any parameter";
        }

        return "a getter must not take any parameter and a setter must take exactly one, but it takes " + paramCount;
    }

    /**
     * @throws IllegalArgumentException if the property already has a conflicting registered accessor.
     */
    @SuppressWarnings("deprecation")
    private static void checkPropertyAccessorConflict(final String propName, final Method method, final Class<?> targetClass,
            final Map<String, Method> propMethodMap, final Map<Class<?>, Map<String, Method>> registeredMethodPool) throws IllegalArgumentException {
        final Map<String, Method> directlyRegisteredMethodMap = registeredMethodPool.get(targetClass);
        final Method directlyRegisteredMethod = directlyRegisteredMethodMap == null ? null : directlyRegisteredMethodMap.get(propName);

        if (directlyRegisteredMethod != null) {
            if (!method.equals(directlyRegisteredMethod)) {
                throw new IllegalArgumentException(propName + " has already been registered with different method: " + directlyRegisteredMethod.getName());
            }

            return;
        }

        final Method existingMethod = propMethodMap.get(propName);

        if (existingMethod != null && existingMethod != ClassUtil.SENTINEL_METHOD && !method.equals(existingMethod)
                && !hasInheritedPropertyAccessor(propName, targetClass, registeredMethodPool)) {
            throw new IllegalArgumentException(propName + " has already been registered with different method: " + existingMethod.getName());
        }
    }

    private static boolean hasInheritedPropertyAccessor(final String propName, final Class<?> targetClass,
            final Map<Class<?>, Map<String, Method>> registeredMethodPool) {
        for (final Map.Entry<Class<?>, Map<String, Method>> entry : registeredMethodPool.entrySet()) {
            if (entry.getKey() != targetClass && entry.getKey().isAssignableFrom(targetClass) && entry.getValue().containsKey(propName)) {
                return true;
            }
        }

        return false;
    }

    /**
     * Registers a class for XML binding (JAXB) support. When a class is registered
     * for XML binding, properties that only have getter methods (without setters)
     * are still considered valid properties if they return collection or map types.
     *
     * <p>This is particularly useful for JAXB-generated classes where collections
     * are typically exposed only through getters.</p>
     *
     * <p>The registration also governs every subclass of {@code targetClass} (the nearest class in a superclass chain
     * that has an explicit entry decides; interfaces are not consulted), matching the other registrations.</p>
     *
     * <p>Deciding whether a getter-only collection/map property is usable requires constructing an instance
     * (through the no-arg constructor) while the class's properties are introspected. If that construction
     * fails, the registration is demoted: {@link #isRegisteredXmlBindingClass(Class)} returns {@code false}
     * afterwards and the getter-only properties are not exposed. Calling this method again restores the
     * registration and discards the cached property model, so the class is introspected again (and demoted
     * again if construction still fails). Only a concrete class with an explicit registration of its own is
     * demoted: a subclass governed through inheritance whose own construction fails is not - it simply exposes
     * no getter-only properties while {@link #isRegisteredXmlBindingClass(Class)} keeps answering {@code true}
     * for it. An abstract class or an interface is not demoted either, because it can never be constructed: its
     * registration is kept, so an abstract class still governs its subclasses, and each subclass that can be
     * constructed exposes the getter-only properties it inherits regardless of whether the abstract class itself
     * was introspected first. The abstract class's own property list leaves out the getter-only properties that only
     * that instance probe can confirm (for example a getter without a backing field), because no instance of it can be
     * probed; a getter-only property that needs no probe is still listed (with a detected builder, one backed by a
     * field). When the abstract class itself is the target of a conversion ({@code mapToBean},
     * JSON/XML deserialization), it is created through its builder if {@link #getBuilderInfo(Class)} detects one,
     * and cannot be created otherwise.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Beans.isRegisteredXmlBindingClass(JaxbBean.class);   // returns false initially
     * Beans.registerXmlBindingClass(JaxbBean.class);
     * Beans.isRegisteredXmlBindingClass(JaxbBean.class);   // returns true
     *
     * Beans.registerXmlBindingClass(JaxbBean.class);       // no exception thrown
     * }</pre>
     *
     * @param targetClass the class to be registered for XML binding; must not be {@code null}.
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}.
     */
    public static void registerXmlBindingClass(final Class<?> targetClass) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        // Check and update under METADATA_LOCK so a concurrent caller cannot short-circuit and return
        // before an in-flight registration finishes invalidating stale caches.
        applyRegistration(targetClass, () -> {
            if (Boolean.TRUE.equals(registeredXmlBindingClassList.get(targetClass))) {
                return false;
            }

            registeredXmlBindingClassList.put(targetClass, true);
            return true;
        });
    }

    /**
     * Checks if the specified class is registered for XML binding.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Beans.isRegisteredXmlBindingClass(JaxbBean.class);   // returns false (not registered yet)
     * Beans.registerXmlBindingClass(JaxbBean.class);
     * Beans.isRegisteredXmlBindingClass(JaxbBean.class);  // returns true
     * Beans.isRegisteredXmlBindingClass(null);            // returns false
     * }</pre>
     *
     * <p>A registration can be withdrawn automatically: if the class cannot be instantiated (its no-arg
     * constructor is missing or throws) when its getter-only collection/map getters are probed during
     * introspection, the registration is demoted and this method returns {@code false} from then on, until
     * {@link #registerXmlBindingClass(Class)} is called again. Only a concrete class with an explicit registration
     * of its own is demoted this way; a subclass governed through inheritance that cannot be constructed is not, so
     * this method keeps answering {@code true} for it although its getter-only properties are not exposed. An
     * abstract class or an interface is never demoted either: introspecting it leaves this method answering
     * {@code true} for it and, for an abstract class, for the subclasses it governs.</p>
     *
     * <p>A registration governs subclasses too: this method returns {@code true} for a subclass of a registered
     * class unless a nearer class in the superclass chain has an explicit entry of its own (for example one
     * excluded by {@link #registerNonBeanClass(Class)}). Interfaces are not consulted.</p>
     *
     * @param targetClass the class to check; may be {@code null}.
     * @return {@code true} if the class, or its nearest superclass with an explicit entry, is registered for XML
     *         binding; {@code false} otherwise, including when {@code targetClass} is {@code null}.
     */
    public static boolean isRegisteredXmlBindingClass(final Class<?> targetClass) {
        // The map also holds FALSE entries (registerNonBeanClass / instantiation-failure demotion); the nearest
        // explicit entry in the superclass chain decides. PropInfo.canSetFieldByGetMethod asks this for the
        // property's DECLARING class, so an exact-class answer would leave a subclass-declared getter-only
        // collection read-only even though the scan discovered it.
        return isXmlBindingRegisteredInHierarchy(targetClass);
    }

    /**
     * Retrieves the property name associated with the specified getter or setter method.
     *
     * <p>This method extracts the property name from method names following JavaBean conventions:</p>
     * <ul>
     *   <li>getName() -&gt; "name"</li>
     *   <li>isActive() -&gt; "active"</li>
     *   <li>hasChildren() -&gt; "children"</li>
     *   <li>setAge(int) -&gt; "age"</li>
     * </ul>
     *
     * <p>If the method name does not follow an accessor pattern ({@code get}/{@code set}/{@code is}/{@code has}
     * prefix) and no backing field matches, the raw method name itself is returned as a fallback
     * (e.g. {@code toString} for {@code Object.toString()}); this method does not return {@code null}
     * or throw for a non-accessor method.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Beans.getPropNameByMethod(User.class.getMethod("getName"));            // returns "name"
     * Beans.getPropNameByMethod(User.class.getMethod("setAge", int.class));  // returns "age"
     * Beans.getPropNameByMethod(User.class.getMethod("getActive"));          // returns "active"
     * Beans.getPropNameByMethod(null);                                       // throws IllegalArgumentException
     * }</pre>
     *
     * @param getSetMethod the method whose property name is to be retrieved.
     * @return the property name associated with the specified method, or the raw method name itself
     *         if the method does not look like a getter/setter and no backing field matches.
     * @throws IllegalArgumentException if {@code getSetMethod} is {@code null}
     */
    public static String getPropNameByMethod(final Method getSetMethod) throws IllegalArgumentException {
        N.checkArgNotNull(getSetMethod, cs.getSetMethod);

        final Map<Method, String> namesByMethod = methodPropNamePool.computeIfAbsent(getSetMethod.getDeclaringClass(), k -> new ConcurrentCacheMap<>(16));
        String propName = namesByMethod.get(getSetMethod);

        if (propName == null) {
            final String methodName = getSetMethod.getName();
            final Class<?>[] paramTypes = getSetMethod.getParameterTypes();
            final boolean isGetter = N.isEmpty(paramTypes);
            final Class<?> targetType = isGetter ? getSetMethod.getReturnType() : paramTypes[0];
            final Class<?> declaringClass = getSetMethod.getDeclaringClass();

            Field field = getDeclaredField(declaringClass, methodName);

            if (isFieldCompatibleWithMethod(field, targetType, isGetter)) {
                propName = field.getName();
            }

            if (Strings.isEmpty(propName)) {
                field = getDeclaredField(declaringClass, "_" + methodName);

                if (isFieldCompatibleWithMethod(field, targetType, isGetter)) {
                    propName = field.getName();
                }
            }

            if (Strings.isEmpty(propName) && ((methodName.startsWith(IS) && methodName.length() > 2)
                    || ((methodName.startsWith(GET) || methodName.startsWith(SET) || methodName.startsWith(HAS)) && methodName.length() > 3))) {
                final String newName = methodName.substring(methodName.startsWith(IS) ? 2 : 3);
                field = getDeclaredField(declaringClass, Strings.uncapitalize(newName));

                if (isFieldCompatibleWithMethod(field, targetType, isGetter)) {
                    propName = field.getName();
                }

                if (Strings.isEmpty(propName) && Strings.isNotEmpty(newName) && newName.charAt(0) != '_') {
                    field = getDeclaredField(declaringClass, "_" + Strings.uncapitalize(newName));

                    if (isFieldCompatibleWithMethod(field, targetType, isGetter)) {
                        propName = field.getName();
                    }
                }

                // review 2026-11-26: the two verbatim-name steps (added after r148) skip a static field. A constant such
                // as `public static final String URL` matched getURL() here and returned "URL" ahead of the instance field
                // `url` that the normalizePropName step below finds (r148: "url"). A static field never backs a property.
                if (Strings.isEmpty(propName)) {
                    field = getDeclaredField(declaringClass, newName);

                    if (isFieldCompatibleWithMethod(field, targetType, isGetter)) {
                        propName = field.getName();
                    }
                }

                if (Strings.isEmpty(propName) && Strings.isNotEmpty(newName) && newName.charAt(0) != '_') {
                    field = getDeclaredField(declaringClass, "_" + newName);

                    if (isFieldCompatibleWithMethod(field, targetType, isGetter)) {
                        propName = field.getName();
                    }
                }

                if (Strings.isEmpty(propName)) {
                    field = getDeclaredField(declaringClass, Beans.normalizePropName(newName));

                    if (isFieldCompatibleWithMethod(field, targetType, isGetter)) {
                        propName = field.getName();
                    }
                }

                if (Strings.isEmpty(propName) && Strings.isNotEmpty(newName) && newName.charAt(0) != '_') {
                    field = getDeclaredField(declaringClass, "_" + Beans.normalizePropName(newName));

                    if (isFieldCompatibleWithMethod(field, targetType, isGetter)) {
                        propName = field.getName();
                    }
                }

                if (Strings.isEmpty(propName)) {
                    propName = Beans.normalizePropName(newName);
                }
            }

            if (Strings.isEmpty(propName)) {
                propName = methodName;
            }

            namesByMethod.put(getSetMethod, propName);
        }

        return propName;
    }

    private static boolean isFieldCompatibleWithMethod(final Field field, final Class<?> targetType, final boolean isGetter) {
        // A static field never backs an instance bean property; skip it across every naming step.
        if (field == null || Modifier.isStatic(field.getModifiers())) {
            return false;
        }

        return isGetter ? (targetType.isAssignableFrom(field.getType()) || field.getType().isAssignableFrom(targetType))
                : field.getType().isAssignableFrom(targetType);
    }

    private static boolean hasDeclaredInstanceField(final Class<?> targetClass, final String fieldName) {
        final Field field = getDeclaredField(targetClass, fieldName);

        return field != null && !Modifier.isStatic(field.getModifiers());
    }

    /**
     * Returns an immutable list of property names for the specified class.
     *
     * <p><b>What counts as a property.</b> This is <i>not</i> the {@link java.beans.Introspector} model, and
     * it is neither "has a getter" nor "has a getter and/or a setter". A member becomes a property when it is:</p>
     * <ul>
     *   <li>a getter ({@code getX}/{@code isX}/{@code hasX}, or a method named exactly like a field) that has a
     *       matching setter; or</li>
     *   <li>a field-backed getter on a class that has a builder or is immutable (no no-arg constructor but
     *       a public all-args one); or</li>
     *   <li>a getter on a class annotated {@code @Entity} or on a record, including a computed getter with
     *       no backing field (the {@code @Entity} rule is decided per class in the hierarchy: the getter-only
     *       properties an {@code @Entity} superclass declares remain properties of a subclass that is not
     *       annotated itself, while that subclass's own getter-only methods do not become properties); or a
     *       JAXB-style {@link Collection}/{@link Map} getter enabled via {@link #registerXmlBindingClass(Class)}
     *       (a registration also covers subclasses), which likewise need not have a backing field; or</li>
     *   <li>a {@code public}, non-{@code static}, non-{@code final} field, with or without any accessor;
     *       a getter without a setter does not remove that field's property. It remains writable unless
     *       {@code @AccessFieldByMethod} disallows direct field access and no supported write accessor is available.</li>
     * </ul>
     *
     * <p>Consequently a setter with no getter, and a getter with no setter on an ordinary mutable class
     * (including a computed getter with no backing field), are <b>excluded</b>; a bare public field is
     * <b>included</b>. {@link #registerPropertyAccessor(String, Method)} and
     * {@link #registerNonPropertyAccessor(Class, String)} adjust the result.</p>
     *
     * <p><b>Order.</b> Every field-backed property comes first - superclasses first, then the class itself, in
     * backing-field declaration order within each level - followed by every property discovered from an accessor
     * alone, across all levels (a {@code static} field never backs a property, so a getter whose name matches only
     * a {@code static} field belongs to this second group). The two groups are not interleaved: for a subclass
     * whose superclass has both a field-backed and an accessor-only property, the subclass's field-backed property
     * still precedes the superclass's accessor-only one. That trailing group is ordered by
     * {@link Class#getMethods()}, whose order the JLS does not specify - do not depend on it.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class User {
     *     private String name;
     *     private int age;
     *     private Boolean active;
     *     public String getName() { return name; }
     *     public void setName(String name) { this.name = name; }
     *     public int getAge() { return age; }
     *     public void setAge(int age) { this.age = age; }
     *     public Boolean getActive() { return active; }
     *     public void setActive(Boolean active) { this.active = active; }
     * }
     * Beans.getPropNameList(User.class);  // returns ["name", "age", "active"] (field-declaration order)
     * Beans.getPropNameList(null);        // throws IllegalArgumentException
     *
     * class Mixed {
     *     public String tag;                                          // public field, no accessors
     *     private String name;
     *     private String secret;
     *     private String label;
     *     public String getName() { return name; }                    // getter + setter
     *     public void setName(String name) { this.name = name; }
     *     public void setSecret(String secret) { this.secret = secret; }  // setter only
     *     public String getLabel() { return label; }                      // getter only
     *     public String getComputed() { return name + label; }            // no field, no setter
     * }
     * Beans.getPropNameList(Mixed.class);   // returns ["tag", "name"]
     * }</pre>
     *
     * @param targetClass the class whose property names are to be retrieved; must not be {@code null}.
     * @return an immutable list of property names for the specified class; empty if it has no properties or is a
     *         {@link Throwable} subclass.
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}.
     * @see #isBeanClass(Class)
     * @see #getPropGetters(Class)
     * @see #getPropFields(Class)
     */
    public static ImmutableList<String> getPropNameList(final Class<?> targetClass) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        ImmutableList<String> propNameList = beanDeclaredPropNameListPool.get(targetClass);

        // `while`, not `if`: a registration on another thread can invalidate the model between the load and
        // the re-read, and handing back a null pool is not something any caller of this family checks for.
        while (propNameList == null) {
            Beans.loadPropGetSetMethodList(targetClass);
            propNameList = beanDeclaredPropNameListPool.get(targetClass);
        }

        return propNameList;
    }

    /**
     * Retrieves a list of property names for the specified class, excluding the specified property names.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class User {
     *     private String name;
     *     private int age;
     *     private Boolean active;
     *     public String getName() { return name; }
     *     public void setName(String name) { this.name = name; }
     *     public int getAge() { return age; }
     *     public void setAge(int age) { this.age = age; }
     *     public Boolean getActive() { return active; }
     *     public void setActive(Boolean active) { this.active = active; }
     * }
     * Beans.getPropNames(User.class, Arrays.asList("age"));            // returns ["name", "active"]
     * Beans.getPropNames(User.class, Arrays.asList("age", "active"));  // returns ["name"]
     * Beans.getPropNames(User.class, (Collection<String>) null);       // returns ["name", "age", "active"]
     * Beans.getPropNames((Class<?>) null, Arrays.asList("age"));       // throws IllegalArgumentException
     * }</pre>
     *
     * @param targetClass the class whose property names are to be retrieved; must not be {@code null}.
     * @param propNameToExclude the collection of property names to exclude from the result. Each name is compared
     *        exactly (case-sensitively) with the canonical names of {@link #getPropNameList(Class)}; unlike the
     *        {@code ignoredPropNames} parameters of the conversion methods, other spellings such as
     *        {@code "first_name"} or {@code "FirstName"} are not resolved and exclude nothing.
     * @return a list of property names for the specified class, excluding the specified property names.
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}.
     * @deprecated replaced by {@link #getPropNames(Class, Set)}
     * @see #getPropNames(Class, Set)
     */
    @Deprecated
    @SuppressWarnings("rawtypes")
    public static List<String> getPropNames(final Class<?> targetClass, final Collection<String> propNameToExclude) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        if (N.isEmpty(propNameToExclude)) {
            return new ArrayList<>(getPropNameList(targetClass));
        }

        if (propNameToExclude instanceof Set) {
            return getPropNames(targetClass, (Set) propNameToExclude);
        }

        return getPropNames(targetClass, N.newHashSet(propNameToExclude));
    }

    /**
     * Retrieves a list of property names for the specified class, excluding the specified property names.
     *
     * <p>This method is more efficient than the deprecated Collection-based version when
     * the excluded properties are already in a Set.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class User {
     *     private String name;
     *     private int age;
     *     private Boolean active;
     *     public String getName() { return name; }
     *     public void setName(String name) { this.name = name; }
     *     public int getAge() { return age; }
     *     public void setAge(int age) { this.age = age; }
     *     public Boolean getActive() { return active; }
     *     public void setActive(Boolean active) { this.active = active; }
     * }
     * Beans.getPropNames(User.class, Set.of("age", "active"));  // returns ["name"]
     * Beans.getPropNames(User.class, Set.of());                 // returns ["name", "age", "active"]
     * Beans.getPropNames(User.class, (Set<String>) null);       // returns ["name", "age", "active"]
     * Beans.getPropNames((Class<?>) null, Set.of());            // throws IllegalArgumentException
     * }</pre>
     *
     * @param targetClass the class whose property names are to be retrieved; must not be {@code null}.
     * @param propNameToExclude the set of property names to exclude from the result. Each name is compared
     *        exactly (case-sensitively) with the canonical names of {@link #getPropNameList(Class)}; unlike the
     *        {@code ignoredPropNames} parameters of the conversion methods, other spellings such as
     *        {@code "first_name"} or {@code "FirstName"} are not resolved and exclude nothing.
     * @return a list of property names for the specified class, excluding the specified property names.
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}.
     */
    public static List<String> getPropNames(final Class<?> targetClass, final Set<String> propNameToExclude) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        final ImmutableList<String> propNameList = getPropNameList(targetClass);

        if (N.isEmpty(propNameToExclude)) {
            return new ArrayList<>(propNameList);
        }

        final List<String> result = new ArrayList<>(N.max(0, propNameList.size() - propNameToExclude.size()));

        for (final String propName : propNameList) {
            if (!propNameToExclude.contains(propName)) {
                result.add(propName);
            }
        }

        return result;
    }

    static final BiPredicate<String, Object> NON_PROP_VALUE = (propName, propValue) -> propValue != null;

    /**
     * Retrieves the property names of the given bean object, optionally filtering out
     * properties with {@code null} values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 25);
     *
     * Beans.getPropNames(user, false);  // returns ["name", "age", "active"] (all props)
     * Beans.getPropNames(user, true);   // returns ["name", "age"] (active is null, excluded)
     * }</pre>
     *
     * @param bean the bean object whose property names are to be retrieved; must not be {@code null}
     *        (an {@code IllegalArgumentException} is thrown otherwise).
     * @param ignoreNullValue if {@code true}, properties with {@code null} values are excluded from the result.
     * @return a mutable list of property names of the given bean object;
     *         properties with {@code null} values are excluded when {@code ignoreNullValue} is {@code true}.
     * @see #getPropNameList(Class)
     * @see #getPropNames(Object, Predicate)
     * @throws IllegalArgumentException if {@code bean} is {@code null},
     *         or if the class of {@code bean} is not a bean class.
     */
    public static List<String> getPropNames(final Object bean, final boolean ignoreNullValue) throws IllegalArgumentException {
        N.checkArgNotNull(bean, cs.bean);

        if (ignoreNullValue) {
            return getPropNames(bean, NON_PROP_VALUE);
        }

        final Class<?> targetClass = bean.getClass();
        checkBeanClass(targetClass);
        return new ArrayList<>(getPropNameList(targetClass));
    }

    /**
     * Retrieves a list of property names for the specified bean, filtered by the given predicate.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 25);
     *
     * Beans.getPropNames(user, name -> name.startsWith("a"));  // returns ["age", "active"]
     * Beans.getPropNames(user, name -> false);                 // returns [] (empty)
     * Beans.getPropNames(user, name -> true);                  // returns ["name", "age", "active"]
     * }</pre>
     *
     * @param bean the bean object whose property names are to be retrieved; must not be {@code null}
     *        (an {@code IllegalArgumentException} is thrown otherwise).
     * @param propNameFilter the predicate to filter property names.
     * @return a list of property names for the specified bean, filtered by the given predicate.
     * @throws IllegalArgumentException if {@code bean} is {@code null}, or if {@code propNameFilter} is {@code null},
     *         or if the class of {@code bean} is not a bean class.
     */
    public static List<String> getPropNames(final Object bean, final Predicate<? super String> propNameFilter) throws IllegalArgumentException {
        N.checkArgNotNull(bean, cs.bean);
        N.checkArgNotNull(propNameFilter, cs.propNameFilter);

        final ParserUtil.BeanInfo beanInfo = checkedBeanInfo(bean.getClass());
        final List<String> result = new ArrayList<>(beanInfo.propInfoList.size());

        for (final ParserUtil.PropInfo propInfo : beanInfo.propInfoList) {
            if (propNameFilter.test(propInfo.name)) {
                result.add(propInfo.name);
            }
        }

        return result;
    }

    /**
     * Retrieves a list of property names for the specified bean, filtered by the given BiPredicate.
     *
     * <p>The BiPredicate receives both the property name and its value, allowing for
     * more sophisticated filtering based on both.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 25);
     * user.setActive(true);
     *
     * // String-valued properties
     * Beans.getPropNames(user,
     *     (name, value) -> value instanceof String);   // returns ["name"]
     * // Numeric properties greater than 20
     * Beans.getPropNames(user,
     *     (name, value) -> value instanceof Number && ((Number) value).intValue() > 20);   // returns ["age"]
     * }</pre>
     *
     * @param bean the bean object whose property names are to be retrieved; must not be {@code null}
     *        (an {@code IllegalArgumentException} is thrown otherwise).
     * @param propNameValueFilter the bi-predicate to filter property names and values, where the first parameter is the property name and the second parameter is the property value.
     * @return a list of property names for the specified bean, filtered by the given bi-predicate.
     * @throws IllegalArgumentException if {@code bean} is {@code null}, or if {@code propNameValueFilter} is {@code null},
     *         or if the class of {@code bean} is not a bean class.
     */
    public static List<String> getPropNames(final Object bean, final BiPredicate<? super String, Object> propNameValueFilter) throws IllegalArgumentException {
        N.checkArgNotNull(bean, cs.bean);
        N.checkArgNotNull(propNameValueFilter, cs.propNameValueFilter);

        final ParserUtil.BeanInfo beanInfo = checkedBeanInfo(bean.getClass());
        final List<String> result = new ArrayList<>(beanInfo.propInfoList.size());

        for (final ParserUtil.PropInfo propInfo : beanInfo.propInfoList) {
            if (propNameValueFilter.test(propInfo.name, propInfo.getPropValue(bean))) {
                result.add(propInfo.name);
            }
        }

        return result;
    }

    /**
     * Retrieves an immutable set of property names that are excluded from diff operations
     * (e.g., {@link com.landawn.abacus.util.Difference.BeanDifference#of(Object, Object)}) for the specified class.
     *
     * <p>A property is excluded if it is annotated with {@link DiffIgnore} or with any annotation whose simple
     * name matches {@code "DiffIgnore"} or {@code "DifferenceIgnore"} (case-insensitively).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class User {
     *     private String name;
     *     @DiffIgnore
     *     private Date lastModified;
     *     public String getName() { return name; }
     *     public void setName(String name) { this.name = name; }
     *     public Date getLastModified() { return lastModified; }
     *     public void setLastModified(Date lastModified) { this.lastModified = lastModified; }
     * }
     *
     * Beans.getIgnoredPropNamesForDiff(User.class);     // returns ["lastModified"]
     * Beans.getIgnoredPropNamesForDiff(Address.class);  // returns [] (no @DiffIgnore properties)
     * }</pre>
     *
     * @param targetClass the class for which the diff-ignored property names are to be retrieved; must be a bean class.
     * @return an immutable set of property names excluded from diff operations; never {@code null}.
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}, or is not a bean class - the message
     *         names the rule that rejected it (see {@link #isBeanClass(Class)}).
     * @see com.landawn.abacus.util.Difference.MapDifference
     * @see com.landawn.abacus.util.Difference.BeanDifference#of(Object, Object)
     */
    public static ImmutableSet<String> getIgnoredPropNamesForDiff(final Class<?> targetClass) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        ImmutableSet<String> propNames = beanDiffIgnoredPropNamesPool.get(targetClass);

        if (propNames == null) {
            final long epoch;

            synchronized (METADATA_LOCK) {
                propNames = beanDiffIgnoredPropNamesPool.get(targetClass);

                if (propNames != null) {
                    return propNames;
                }

                epoch = beanMetadataEpoch.get();
            }

            final BeanInfo beanInfo = checkedBeanInfo(targetClass);
            Set<String> diffIgnored = null;

            for (final PropInfo propInfo : beanInfo.propInfoList) {
                boolean ignored = propInfo.isAnnotationPresent(DiffIgnore.class);

                if (!ignored) {
                    // annotationType(), not getClass(): annotation instances are JDK dynamic proxies
                    // whose simple name is "$ProxyN", so getClass() would never match.
                    for (final Annotation anno : propInfo.annotations.values()) {
                        if (Strings.equalsAnyIgnoreCase(anno.annotationType().getSimpleName(), "DiffIgnore", "DifferenceIgnore")) {
                            ignored = true;
                            break;
                        }
                    }
                }

                if (ignored) {
                    if (diffIgnored == null) {
                        diffIgnored = N.newLinkedHashSet();
                    }

                    diffIgnored.add(propInfo.name);
                }
            }

            propNames = diffIgnored == null ? ImmutableSet.empty() : ImmutableSet.wrap(diffIgnored);

            synchronized (METADATA_LOCK) {
                if (beanMetadataEpoch.get() == epoch) {
                    beanDiffIgnoredPropNamesPool.put(targetClass, propNames);
                }
            }
        }

        return propNames;
    }

    // javax/jakarta persistence are optional at runtime. Referencing javax.persistence.Entity.class inline
    // threw a NoClassDefFoundError whenever the dependency was absent - once per annotation, per call, and
    // annotatedWithEntity is called from inside the per-field and per-method loops of
    // loadPropGetSetMethodList. Resolving each name once here turns that into a single lookup at class-init.
    private static final Class<? extends Annotation> JAVAX_ENTITY_ANNOTATION = loadAnnotationClass("javax.persistence.Entity");

    private static final Class<? extends Annotation> JAKARTA_ENTITY_ANNOTATION = loadAnnotationClass("jakarta.persistence.Entity");

    @SuppressWarnings("unchecked")
    private static Class<? extends Annotation> loadAnnotationClass(final String className) {
        try {
            return (Class<? extends Annotation>) Class.forName(className);
        } catch (final Throwable e) { // NoClassDefFoundError/LinkageError as well as ClassNotFoundException
            return null;
        }
    }

    private static boolean annotatedWithEntity(final Class<?> targetClass) {
        return targetClass.getAnnotation(Entity.class) != null //
                || (JAVAX_ENTITY_ANNOTATION != null && targetClass.getAnnotation(JAVAX_ENTITY_ANNOTATION) != null)
                || (JAKARTA_ENTITY_ANNOTATION != null && targetClass.getAnnotation(JAKARTA_ENTITY_ANNOTATION) != null);
    }

    /**
     * Whether the getter {@code method} must not become the accessor of {@code propName} because that name is already
     * held by a bare public field - one claimed in {@code propFieldMap} without a getter - of an unrelated type.
     *
     * <p>The getter is kept (the method returns {@code false}) in each of these cases:</p>
     * <ul>
     *   <li>The types are related. Both the claimed field's type and the getter's return type are first passed through
     *       {@link ClassUtil#wrap(Class)}, which maps a primitive type to its wrapper and a one-dimensional primitive
     *       array to the matching wrapper array and leaves every other type alone. The two results are related when
     *       either one is assignable from the other ({@code int}/{@code Integer}, {@code int}/{@code Number},
     *       {@code Collection}/{@code List}, {@code String}/{@code Object}, {@code int[]}/{@code Integer[]}), or when
     *       both are among {@code Byte}, {@code Short}, {@code Integer}, {@code Long}, {@code Float}, {@code Double}
     *       and {@code Character} - the types Java converts between by primitive widening or narrowing
     *       ({@code int}/{@code long}, {@code int}/{@code Long}, {@code float}/{@code double}, {@code char}/{@code int}).</li>
     *   <li>The property is restricted to accessor access by {@link AccessFieldByMethod}, whatever the two types are.
     *       The decision mirrors {@code ParserUtil.PropInfo}: the annotation is present on the bean class or on any of
     *       its superclasses or interfaces, on the claimed field itself, on the
     *       getter, or on the setter {@link #getSetMethod(Class, AccessorCandidates, Method)} pairs with the getter.
     *       Such a property is never read or written through its field, so without the getter it would be listed but
     *       unusable.</li>
     * </ul>
     *
     * <p>Otherwise - for example {@code public int value} beside {@code String getValue()}, {@code List}/{@code Set}
     * or {@code int[]}/{@code long[]}, with no {@code @AccessFieldByMethod} involved - the getter is skipped and the
     * property stays a plain field property. The setter needs no type test of its own:
     * {@link #getSetMethod(Class, AccessorCandidates, Method)} only pairs a setter whose parameter type is the getter's
     * return type, so the same rule decides it.</p>
     *
     * @param propFieldMap the fields claimed so far, by property name
     * @param propName the property name the getter maps to
     * @param method the candidate getter
     * @param beanClass the class being introspected
     * @param beanCandidates {@code beanClass}'s accessor candidates
     * @return {@code true} if the getter must be skipped
     */
    private static boolean isClaimedByIncompatibleBareField(final Map<String, Field> propFieldMap, final String propName, final Method method,
            final Class<?> beanClass, final AccessorCandidates beanCandidates) {
        final Field claimedField = propFieldMap.get(propName);

        if (claimedField == null) {
            return false;
        }

        // Bug fix: any same-named getter used to be fused with a bare public field, whatever the two types were. For
        // unrelated types (`public int value` + `String getValue()`/`setValue(String)`) that produced one property
        // whose field and accessors disagree: values were read and written through the int field, yet
        // getPropGetter/getPropSetter answered the String accessors, which never see those values. Such a getter is
        // now skipped, so the property is the public field alone and getPropGetter/getPropSetter answer null. Related
        // types, and properties under @AccessFieldByMethod (where only the accessors may be used), are fused as before.
        final Class<?> fieldType = ClassUtil.wrap(claimedField.getType());
        final Class<?> returnType = ClassUtil.wrap(method.getReturnType());

        if (returnType.isAssignableFrom(fieldType) || fieldType.isAssignableFrom(returnType)
                || (isNumericOrCharacterWrapper(fieldType) && isNumericOrCharacterWrapper(returnType))) {
            return false;
        }

        return !isRestrictedToAccessors(claimedField, method, beanClass, beanCandidates);
    }

    /**
     * Whether {@code wrapperClass} is the wrapper of one of the primitive types Java converts between by widening or
     * narrowing: {@code byte}, {@code short}, {@code int}, {@code long}, {@code float}, {@code double} and {@code char}.
     */
    private static boolean isNumericOrCharacterWrapper(final Class<?> wrapperClass) {
        return wrapperClass == Integer.class || wrapperClass == Long.class || wrapperClass == Double.class || wrapperClass == Float.class
                || wrapperClass == Short.class || wrapperClass == Byte.class || wrapperClass == Character.class;
    }

    /**
     * Whether a property built from {@code field} and the getter {@code getMethod} would be restricted to accessor
     * access by {@link AccessFieldByMethod}. Mirrors {@code ParserUtil.PropInfo}, which looks for the annotation on
     * the field, on the getter, on the paired setter, and on the bean class and all its superclasses and interfaces.
     */
    private static boolean isRestrictedToAccessors(final Field field, final Method getMethod, final Class<?> beanClass,
            final AccessorCandidates beanCandidates) {
        if (field.isAnnotationPresent(AccessFieldByMethod.class) || getMethod.isAnnotationPresent(AccessFieldByMethod.class)
                || beanClass.isAnnotationPresent(AccessFieldByMethod.class)) {
            return true;
        }

        final Method setMethod = getSetMethod(beanClass, beanCandidates, getMethod);

        if (setMethod != null && setMethod.isAnnotationPresent(AccessFieldByMethod.class)) {
            return true;
        }

        for (final Class<?> superType : ClassUtil.getAllSuperTypes(beanClass)) {
            if (superType.isAnnotationPresent(AccessFieldByMethod.class)) {
                return true;
            }
        }

        return false;
    }

    private static boolean isFieldGetMethod(final AccessorCandidate candidate, final Field field) {
        final Method method = candidate.method();

        if (!method.getReturnType().isAssignableFrom(field.getType())) {
            return false;
        }

        final String fieldName = field.getName();
        final String methodName = method.getName();

        if (fieldName.equals(methodName) && hasDeclaredInstanceField(method.getDeclaringClass(), fieldName)) {
            return true;
        }

        final String propName = candidate.suffix();

        return propName.equalsIgnoreCase(fieldName)
                || (!fieldName.isEmpty() && fieldName.charAt(0) == '_' && propName.equalsIgnoreCase(fieldName.substring(1)));
    }

    /**
     * Whether the getter, already accepted by {@link #isFieldGetMethod(AccessorCandidate, Field)}, names {@code field} with its exact
     * case: {@code getUserName()} for {@code userName}, but not {@code getUsername()}. Both {@code getXxx} for {@code xxx}
     * and the JavaBeans spelling {@code getxXX} for {@code xXX} count, as does the leading-underscore form.
     */
    private static boolean isExactFieldGetMethod(final AccessorCandidate candidate, final Field field) {
        final String fieldName = field.getName();
        final String methodName = candidate.method().getName();

        if (fieldName.equals(methodName)) {
            return true;
        }

        final String propName = candidate.suffix();
        final String name = !fieldName.isEmpty() && fieldName.charAt(0) == '_' && !propName.equalsIgnoreCase(fieldName) ? fieldName.substring(1) : fieldName;

        return propName.equals(Strings.capitalize(name)) || propName.equals(name);
    }

    private static boolean hasGetterPrefix(final String methodName) {
        return (methodName.startsWith(IS) && methodName.length() > 2)
                || ((methodName.startsWith(GET) || methodName.startsWith(HAS)) && methodName.length() > 3);
    }

    private static boolean hasSetterPrefix(final String methodName) {
        return methodName.startsWith(SET) && methodName.length() > 3;
    }

    // Zero-arg methods starting with "set" (e.g. a record component `setFlag()`) are getters named like their field,
    // never setters; stripping "set" would misbucket `setFlag()` under `"Flag"` and pair it with field `flag`.
    private static String getterSuffix(final String methodName) {
        if (methodName.startsWith(IS) && methodName.length() > 2) {
            return methodName.substring(2);
        }

        if ((methodName.startsWith(HAS) || methodName.startsWith(GET)) && methodName.length() > 3) {
            return methodName.substring(3);
        }

        return methodName;
    }

    /** The part of an accessor name after its {@code is}/{@code has}/{@code get}/{@code set} prefix, or the whole name without one. */
    private static String accessorSuffix(final String methodName) {
        return hasSetterPrefix(methodName) ? methodName.substring(3) : getterSuffix(methodName);
    }

    /**
     * Whether {@code method} was declared by a class that {@link #registerNonBeanClass(Class)} excluded.
     *
     * <p>The hierarchy walk in {@link #loadPropGetSetMethodList} skips a registered level outright, which is
     * enough for that level's <i>declared fields</i> - but not for its accessors: the per-level scan reads
     * {@code clazz.getMethods()}, which also returns every <i>inherited</i> public method, so a subclass level
     * happily re-discovered everything the registered superclass declared. {@code class MyDate extends
     * java.util.Date} therefore exposed {@code year}, {@code time}, {@code seconds}, {@code month},
     * {@code hours}, {@code minutes} and {@code date} as read/write properties, even though
     * {@code java.util.Date} is one of this class's own built-in registrations. Skipping a registered
     * <i>declaring</i> class makes the exclusion actually inherit.</p>
     *
     * @param method the accessor being considered
     * @return {@code true} if the method's declaring class is registered as a non-bean class
     */
    private static boolean isDeclaredByNonBeanClass(final Method method) {
        return registeredNonBeanClass.containsKey(method.getDeclaringClass());
    }

    private static boolean isGetMethod(final Method method) {
        if (Object.class.equals(method.getDeclaringClass()) || Modifier.isStatic(method.getModifiers())) {
            return false;
        }

        final String mn = method.getName();

        return (hasGetterPrefix(mn) || hasDeclaredInstanceField(method.getDeclaringClass(), mn)) //
                && method.getParameterCount() == 0 && !void.class.equals(method.getReturnType()) && !nonGetSetMethodName.contains(mn);
    }

    private static boolean isJAXBGetMethod(final Class<?> targetClass, final LazyInstance instance, final Method method, final Field field) {
        try {
            // Cheap, instance-free checks first. Only a class that clears all of them is worth constructing:
            // instance.get() is what actually runs the target's constructor.
            if (!(Collection.class.isAssignableFrom(method.getReturnType()) || Map.class.isAssignableFrom(method.getReturnType()))) {
                return false;
            }

            if (!(isXmlBindingRegisteredInHierarchy(targetClass) || N.anyMatch(targetClass.getAnnotations(), Beans::isXmlTypeAnno)
                    || N.anyMatch(method.getAnnotations(), Beans::isXmlElementAnno)
                    || (field != null && N.anyMatch(field.getAnnotations(), Beans::isXmlElementAnno)))) {
                return false;
            }

            final Object bean = instance.get();

            if (bean == null) {
                return false;
            }

            // A public getter of a non-public class cannot be invoked from here otherwise; the scan makes an
            // accepted getter accessible anyway.
            ClassUtil.setAccessibleQuietly(method, true);

            return ClassUtil.invokeMethod(bean, method) != null;
        } catch (final Throwable e) { // NOSONAR - Error as well: this constructs the bean and invokes a user getter
            return false;
        }
    }

    /**
     * Whether {@code targetClass} is governed by an XML-binding registration: the nearest class in its superclass chain
     * (itself first, {@code Object} excluded) that has an explicit entry decides, TRUE or FALSE - so a FALSE
     * written by {@link #registerNonBeanClass(Class)} or by an instantiation demotion of a subclass still
     * overrides a TRUE registered for its base. Interfaces are not consulted.
     *
     * <p>The registration used to apply to the exact class only, unlike the other three registrations, so the
     * getter-only collection of a registered base silently disappeared from every subclass (the xjc shape for a
     * complex-type extension) and its data was dropped by {@code mapToBean}.</p>
     *
     * @param targetClass the class to check; may be {@code null}
     * @return {@code true} if the nearest explicit entry registers the class
     */
    private static boolean isXmlBindingRegisteredInHierarchy(final Class<?> targetClass) {
        for (Class<?> c = targetClass; c != null && c != Object.class; c = c.getSuperclass()) {
            final Boolean registered = registeredXmlBindingClassList.get(c);

            if (registered != null) {
                return registered;
            }
        }

        return false;
    }

    private static boolean isXmlTypeAnno(final Annotation it) {
        final String simpleTypeName = it.annotationType().getSimpleName();

        return simpleTypeName.equals("XmlRootElement") || simpleTypeName.equals("XmlType");
    }

    private static boolean isXmlElementAnno(final Annotation it) {
        final String simpleTypeName = it.annotationType().getSimpleName();

        return simpleTypeName.equals("XmlElement") || simpleTypeName.equals("XmlElements");
    }

    /**
     * How well the (already trimmed) caller spelling {@code input} names the property whose canonical name is
     * {@code propNameByMethod}: {@code 1} case-insensitive equal, {@code 2} equal once underscores are removed,
     * {@code 3} the class-qualified form {@code SimpleClassName.prop}, {@code 4} equal once a
     * {@code get}/{@code set}/{@code is}/{@code has} prefix is removed; {@code 0} no match. Lower is better.
     *
     * @param simpleClassName the simple name of the class the property is being looked up on
     * @param input the trimmed caller-supplied spelling
     * @param inputWithoutUnderscores {@code input} with every underscore removed, or {@code null} when it has none;
     *        computed once per lookup by {@link #resolveAlias(Class, String, Map)}, not once per candidate
     * @param propNameByMethod the bean's canonical property name
     * @return the match rank, {@code 0} for no match
     */
    private static int aliasRank(final String simpleClassName, final String input, final String inputWithoutUnderscores, final String propNameByMethod) {
        if (input.equalsIgnoreCase(propNameByMethod)) {
            return 1;
        }

        // the underscore-stripped spelling is hoisted into resolveAlias - it used to be
        // rebuilt here for every candidate, i.e. once per property of the bean per uncached lookup.
        if (inputWithoutUnderscores != null && inputWithoutUnderscores.equalsIgnoreCase(propNameByMethod)) {
            return 2;
        }

        if (input.length() == (simpleClassName.length() + 1 + propNameByMethod.length())
                && input.regionMatches(true, 0, simpleClassName, 0, simpleClassName.length()) && input.charAt(simpleClassName.length()) == SK._PERIOD
                && input.regionMatches(true, simpleClassName.length() + 1, propNameByMethod, 0, propNameByMethod.length())) {
            return 3;
        }

        final int prefixLength = input.startsWith(IS) ? 2 : input.startsWith(GET) || input.startsWith(SET) || input.startsWith(HAS) ? 3 : 0;

        if (prefixLength != 0 && input.length() > prefixLength && input.length() - prefixLength == propNameByMethod.length()
                && input.regionMatches(true, prefixLength, propNameByMethod, 0, propNameByMethod.length())) {
            return 4;
        }

        return 0;
    }

    /**
     * Resolves a tolerant spelling of a property name against {@code candidates} (canonical property name to
     * accessor) by <b>best</b> match - the lowest {@link #aliasRank} wins, the first entry wins a tie - instead of
     * the first entry that any alias rule accepts.
     *
     * <p>First-match made the answer depend on declaration order: for a bean with {@code children} declared
     * before {@code hasChildren}, {@code "haschildren"} (a PostgreSQL-folded column alias, a lowercase CSV header)
     * matched {@code children} through the {@code has}-prefix rule before the exact case-insensitive match on
     * {@code hasChildren} was reached, so {@code mapToBean} silently wrote the wrong property.</p>
     *
     * <p>Nested paths win over the class-qualified alias: when the best match is rank 3 ({@code "node.name"}
     * read as {@code Node.name}) but the leading segment also names a property of {@code targetClass} whose type is a
     * bean class - or a {@code Collection} whose element type is a bean class, as {@code ParserUtil.BeanInfo}'s copy
     * treats it - on which the remainder resolves, {@code null} is returned so the caller's nested-path logic
     * handles the input. A qualifier that names a non-bean property (say a {@code String}, or a collection of
     * non-bean elements) keeps the alias.</p>
     *
     * <p>Names longer than {@link #MAX_PROP_NAME_LENGTH} (after trimming) simply do not match - an over-long
     * name is "no such property", never an exception, so the tolerant lookup modes stay tolerant.</p>
     *
     * <p>{@code ParserUtil.BeanInfo} has a copy of this resolver (the two live in different packages and neither
     * can see the other's private members, and sharing one would need new public API). Keep the two in sync;
     * they have diverged before.</p>
     *
     * @param <V> the accessor type
     * @param targetClass the class the property is being looked up on
     * @param propName the caller-supplied spelling
     * @param candidates the canonical property names and their accessors
     * @return the best-matching accessor, or {@code null}
     */
    private static <V> V resolveAlias(final Class<?> targetClass, final String propName, final Map<String, V> candidates) {
        final String input = propName.trim();

        if (input.length() > MAX_PROP_NAME_LENGTH) {
            return null;
        }

        // computed once per lookup rather than once per candidate inside aliasRank.
        final String inputWithoutUnderscores = input.indexOf(SK._UNDERSCORE) >= 0 ? input.replace(SK.UNDERSCORE, Strings.EMPTY) : null;
        final String simpleClassName = ClassUtil.getSimpleClassName(targetClass);
        V best = null;
        int bestRank = Integer.MAX_VALUE;

        for (final Map.Entry<String, V> entry : candidates.entrySet()) {
            final int rank = aliasRank(simpleClassName, input, inputWithoutUnderscores, entry.getKey());

            if (rank != 0 && rank < bestRank) {
                best = entry.getValue();
                bestRank = rank;

                if (rank == 1) {
                    break;
                }
            }
        }

        if (bestRank == 3 && isNestedPathThroughBeanProperty(targetClass, input, candidates)) {
            return null;
        }

        return best;
    }

    /**
     * Whether the dotted {@code input} is a genuine nested path of {@code targetClass}: its head segment names a property
     * whose type is a bean class, or a {@code Collection} whose element type is a bean class (including a head backed
     * only by a public field), and the remainder resolves as a <i>property</i> of that (element) type - through
     * {@code ParserUtil.BeanInfo.getPropInfo}, the lookup {@code BeanInfo.getPropInfoChain} walks the path with
     * and the one {@code ParserUtil.BeanInfo}'s copy of the resolver uses - so a tail backed only by a public
     * field counts. See {@link #resolveAlias(Class, String, Map)}.
     */
    private static boolean isNestedPathThroughBeanProperty(final Class<?> targetClass, final String input, final Map<String, ?> candidates) {
        final int dot = input.indexOf(SK._PERIOD);

        if (dot <= 0 || dot == input.length() - 1) {
            return false;
        }

        final String head = input.substring(0, dot);
        Object headAccessor = null;

        for (final Map.Entry<String, ?> entry : candidates.entrySet()) {
            if (head.equalsIgnoreCase(entry.getKey())) {
                headAccessor = entry.getValue();
                break;
            }
        }

        if (headAccessor == null && isBeanClass(targetClass)) {
            // The head property may have no entry in this particular map (say a getter-only property while the
            // field map is being scanned); the getter map is the property model's reference.
            for (final Map.Entry<String, Method> entry : getPropGetters(targetClass).entrySet()) {
                if (head.equalsIgnoreCase(entry.getKey())) {
                    headAccessor = entry.getValue();
                    break;
                }
            }
        }

        if (headAccessor == null) {
            // A getter/setter lookup has no candidate for a field-only head. Consult the published field
            // model too, or the fallback from BeanInfo reinterprets a genuine path as the outer alias.
            for (final Map.Entry<String, Field> entry : getPropFields(targetClass).entrySet()) {
                if (head.equalsIgnoreCase(entry.getKey())) {
                    headAccessor = entry.getValue();
                    break;
                }
            }
        }

        Class<?> headType = headAccessor == null ? null : accessorType(headAccessor);

        // Bug fix: unwrap Collection element types to stay in sync with ParserUtil.BeanInfo.resolveAlias, which
        // treats a collection-headed path like "team.name" through List<Member> as a nested path. Previously the
        // head type List was not a bean class, so on a class Team the class-qualified alias won and
        // getPropGetter(Team.class, "team.name") / "Team.name" returned Team's own getName; now they return null.
        if (headType != null && Collection.class.isAssignableFrom(headType)) {
            final java.lang.reflect.Type genericType = accessorGenericType(headAccessor);
            if (genericType != null) {
                final com.landawn.abacus.type.Type<?> elemType = com.landawn.abacus.type.Type.of(genericType).elementType();
                headType = elemType == null ? null : elemType.javaType();
            }
        }

        // decide with BeanInfo.getPropInfo, not getPropGetter. The getter map has no entry
        // for a property backed solely by a public field, so for `class Inner { public String name; }` this
        // answered false, the class-qualified alias won and "outer.name" read and wrote the OUTER name - while
        // ParserUtil's copy of the resolver (and getPropInfoChain, which mapToBean writes through) resolved the
        // nested path. One predicate for both resolvers keeps them in sync.
        return headType != null && isBeanClass(headType) && ParserUtil.getBeanInfo(headType).getPropInfo(input.substring(dot + 1)) != null;
    }

    private static java.lang.reflect.Type accessorGenericType(final Object accessor) {
        if (accessor instanceof Field f) {
            return f.getGenericType();
        }

        if (accessor instanceof Method m) {
            return m.getParameterCount() == 1 ? m.getGenericParameterTypes()[0] : m.getGenericReturnType();
        }

        return null;
    }

    private static Class<?> accessorType(final Object accessor) {
        if (accessor instanceof Field f) {
            return f.getType();
        }

        if (accessor instanceof Method m) {
            return m.getParameterCount() == 1 ? m.getParameterTypes()[0] : m.getReturnType();
        }

        return null;
    }

    private static boolean isSetMethod(final Method method) {
        final String mn = method.getName();

        return !Modifier.isStatic(method.getModifiers()) && (hasSetterPrefix(mn) || hasDeclaredInstanceField(method.getDeclaringClass(), mn))
                && method.getParameterCount() == 1
                && (void.class.equals(method.getReturnType()) || method.getReturnType().isAssignableFrom(method.getDeclaringClass()))
                && !nonGetSetMethodName.contains(mn);
    }

    /**
     * The outcome of one property scan: everything {@link #scanPropAccessors(Class)} derived from a class's
     * shape, before any registration has been applied to it and before anything has been published.
     *
     * @param builderClass the detected builder class, or {@code null} if the bean has no builder
     * @param propFieldMap property name to backing field, in field-declaration order
     * @param propGetMethodMap property name to getter
     * @param propSetMethodMap property name to setter
     * @param instantiationFailed whether probing a no-arg instance for JAXB getter discovery failed
     */
    private record PropScan(Class<?> builderClass, Map<String, Field> propFieldMap, Map<String, Method> propGetMethodMap, Map<String, Method> propSetMethodMap,
            boolean instantiationFailed) {
    }

    /**
     * Loads the property getter and setter method list for the specified class.
     *
     * <p>This is the single entry point every {@code getProp*} lookup funnels through when its pool has no
     * entry for {@code targetClass}, so it is also where {@code null} is rejected: guarding here gives the whole
     * family the {@link IllegalArgumentException} the class contract promises, instead of the
     * {@link NullPointerException} that used to come out of the superclass walk.</p>
     *
     * <p><b>Why this is two phases.</b> Discovery unavoidably runs <i>application</i> code: reading a class's
     * {@code public static final String} constants triggers its static initializer, and a JAXB-style
     * collection getter can only be recognised by constructing the bean and invoking the getter. Doing that
     * while holding the one global metadata monitor ({@link #METADATA_LOCK}) meant a single bean whose
     * {@code <clinit>} or constructor waited on another thread froze introspection of <i>every other class</i>
     * process-wide. The scan therefore normally runs unlocked and only publication takes the monitor.
     * Repeated invalidation by registrations eventually triggers a scan under the monitor to ensure progress.
     * Two threads may scan the same class concurrently; one then discards its derived metadata.</p>
     *
     * @param targetClass the class to load property getter and setter methods for
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}, or if registered accessors inherited by
     *         {@code targetClass} for the same property are ambiguous
     */
    private static void loadPropGetSetMethodList(final Class<?> targetClass) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        for (int attempt = 0;; attempt++) {
            if (beanDeclaredPropGetMethodPool.containsKey(targetClass)) {
                return;
            }

            if (attempt >= MAX_UNLOCKED_SCAN_ATTEMPTS) {
                // Registrations kept invalidating the model faster than we could publish it. Scan under the
                // monitor instead: that reintroduces running application code under the lock, but it cannot
                // be raced, so this always terminates. Unreachable in practice - registrations happen at
                // startup, not in a loop.
                synchronized (METADATA_LOCK) {
                    if (!beanDeclaredPropGetMethodPool.containsKey(targetClass)) {
                        publishPropAccessorsAndDemoteIfNeeded(targetClass, scanPropAccessors(targetClass));
                    }
                }

                return;
            }

            // Phase 1: derive the property model. Unlocked - see above.
            final long epoch = beanMetadataEpoch.get();
            final PropScan scan = scanPropAccessors(targetClass);

            // Phase 2: apply the registrations and publish, atomically with respect to them.
            synchronized (METADATA_LOCK) {
                if (beanDeclaredPropGetMethodPool.containsKey(targetClass)) {
                    return;
                }

                if (beanMetadataEpoch.get() != epoch) {
                    // A registration landed while we were scanning, so `scan` describes the old model.
                    // Nothing has been published or mutated yet, so simply scan again.
                    continue;
                }

                publishPropAccessorsAndDemoteIfNeeded(targetClass, scan);
            }

            return;
        }
    }

    @SuppressWarnings("deprecation")
    private static void publishPropAccessorsAndDemoteIfNeeded(final Class<?> targetClass, final PropScan scan) throws IllegalArgumentException {
        // Demote a concrete XML-binding registration under METADATA_LOCK and invalidate any already-introspected
        // subclasses whose models were derived while targetClass was still governed as TRUE.
        if (scan.instantiationFailed() && Boolean.TRUE.equals(registeredXmlBindingClassList.get(targetClass))
                && !(targetClass.isInterface() || Modifier.isAbstract(targetClass.getModifiers()))) {
            registeredXmlBindingClassList.put(targetClass, false);
            beanMetadataEpoch.incrementAndGet();

            List<Class<?>> subclassesToRefresh = N.emptyList();

            for (final Class<?> cachedClass : new ArrayList<>(introspectedClasses.keySet())) {
                if (cachedClass != targetClass && targetClass.isAssignableFrom(cachedClass)) {
                    if (subclassesToRefresh.isEmpty()) {
                        subclassesToRefresh = new ArrayList<>();
                    }

                    subclassesToRefresh.add(cachedClass);
                }
            }

            for (final Class<?> sub : subclassesToRefresh) {
                invalidateBeanMetadata(sub);
            }

            if (!subclassesToRefresh.isEmpty()) {
                for (final Class<?> cachedClass : introspectedClasses.keySet()) {
                    beanInlinePropGetMethodPool.remove(cachedClass);
                }

                for (final Class<?> sub : subclassesToRefresh) {
                    ParserUtil.refreshBeanPropInfo(sub);
                }
            }
        }

        publishPropAccessors(targetClass, scan);
    }

    /**
     * The public methods of one hierarchy level, minus any declared by a class that
     * {@link #registerNonBeanClass(Class)} excluded.
     *
     * <p>{@link Class#getMethods()} copies its result array on every call, so this is memoized per level and
     * shared between the immutability pre-scan and the main scan rather than recomputed by each.</p>
     *
     * @param targetClass the hierarchy level being scanned
     * @return the accessor candidates for {@code targetClass}
     */
    private static AccessorCandidates accessorCandidates(final Class<?> targetClass) {
        final Method[] declared = targetClass.getMethods();
        final List<Method> methods = new ArrayList<>(declared.length);

        // getMethods() returns inherited public methods too, so skipping a registered level in the caller is
        // not enough to honour registerNonBeanClass - the filter has to be by DECLARING class. Applied once
        // here before building the scan-local name indexes.
        for (final Method method : declared) {
            if (!isDeclaredByNonBeanClass(method)) {
                methods.add(method);
            }
        }

        return new AccessorCandidates(methods);
    }

    private record AccessorCandidate(Method method, int order, String suffix, Class<?> parameterType) {
    }

    /** Local to one scan: case-insensitive buckets retain getMethods() order and its exact-match tie rules. */
    private static final class AccessorCandidates {
        final List<Method> methods;
        final Map<String, List<AccessorCandidate>> gettersByFieldName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        final Map<String, List<AccessorCandidate>> settersByName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        final Map<String, List<Method>> gettersByExactSuffix = new HashMap<>();

        AccessorCandidates(final List<Method> methods) {
            this.methods = methods;

            for (int i = 0, size = methods.size(); i < size; i++) {
                final Method method = methods.get(i);

                if (Modifier.isStatic(method.getModifiers())) {
                    continue;
                }

                final String name = method.getName();
                final int parameterCount = method.getParameterCount();

                if (parameterCount == 0) {
                    final String suffix = getterSuffix(name);

                    // Ownership checks also consider zero-argument prefixed methods returning void.
                    if (hasGetterPrefix(name)) {
                        gettersByExactSuffix.computeIfAbsent(suffix, k -> new ArrayList<>()).add(method);
                    }

                    if (isGetMethod(method)) {
                        final AccessorCandidate candidate = new AccessorCandidate(method, i, suffix, null);
                        gettersByFieldName.computeIfAbsent(suffix, k -> new ArrayList<>()).add(candidate);

                        // A field named literally "getName" can own getName(), independently of its suffix "Name".
                        if (!suffix.equalsIgnoreCase(name) && hasDeclaredInstanceField(method.getDeclaringClass(), name)) {
                            gettersByFieldName.computeIfAbsent(name, k -> new ArrayList<>()).add(candidate);
                        }
                    }
                } else if (parameterCount == 1) {
                    settersByName.computeIfAbsent(name, k -> new ArrayList<>()).add(new AccessorCandidate(method, i, null, method.getParameterTypes()[0]));
                }
            }
        }

        List<AccessorCandidate> gettersForField(final String fieldName) {
            final List<AccessorCandidate> direct = gettersByFieldName.get(fieldName);
            final List<AccessorCandidate> withoutUnderscore = !fieldName.isEmpty() && fieldName.charAt(0) == '_'
                    ? gettersByFieldName.get(fieldName.substring(1))
                    : null;

            if (direct == null) {
                return withoutUnderscore == null ? List.of() : withoutUnderscore;
            } else if (withoutUnderscore == null) {
                return direct;
            }

            final List<AccessorCandidate> merged = new ArrayList<>(direct.size() + withoutUnderscore.size());
            int i = 0;
            int j = 0;

            while (i < direct.size() && j < withoutUnderscore.size()) {
                if (direct.get(i).order() < withoutUnderscore.get(j).order()) {
                    merged.add(direct.get(i++));
                } else {
                    merged.add(withoutUnderscore.get(j++));
                }
            }

            merged.addAll(direct.subList(i, direct.size()));
            merged.addAll(withoutUnderscore.subList(j, withoutUnderscore.size()));
            return merged;
        }
    }

    /**
     * Pairs each non-{@code static} field {@code targetClass} declares with the getter that backs it, in
     * field-declaration order.
     *
     * <p>A field with no matching getter is kept only when it is a {@code public} non-{@code static}
     * non-{@code final} field - a bare public field is a property in its own right. When several methods
     * match one field, a getter naming the field with its exact case wins over a case-insensitive match, then the
     * longest name wins, so an explicit {@code getFoo()} beats a bare {@code foo()}. A getter that exactly names
     * another declared field is never borrowed case-insensitively: {@code userName} and {@code username} (or
     * {@code url} and {@code URL}) each keep their own accessor.</p>
     *
     * @param targetClass the hierarchy level being scanned
     * @param methods {@code targetClass.getMethods()}, already filtered of accessors declared by a registered
     *        non-bean class
     * @return {@code (field, getter-or-null)} pairs in declaration order
     */
    private static List<Tuple2<Field, Method>> pairFieldsWithGetters(final Class<?> targetClass, final AccessorCandidates methods) {
        final Field[] declaredFields = targetClass.getDeclaredFields();
        final List<Tuple2<Field, Method>> fieldGetMethodList = new ArrayList<>(declaredFields.length);
        final List<List<AccessorCandidate>> candidatesByField = new ArrayList<>(declaredFields.length);

        // Fields differing only in case used to pair with whichever case-insensitive getter getMethods() listed last,
        // an order that varies between JVM runs: one property then read and wrote its sibling's field. Record the
        // getters each field owns by exact name, so a sibling can only fall back to a getter nobody owns.
        Set<Method> exactlyOwnedGetters = null;

        for (final Field field : declaredFields) {
            final List<AccessorCandidate> candidates = Modifier.isStatic(field.getModifiers()) ? List.of() : methods.gettersForField(field.getName());
            candidatesByField.add(candidates);

            // A static field is class state, never a property's backing field (see the pairing loop below).
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }

            for (final AccessorCandidate candidate : candidates) {
                if (isFieldGetMethod(candidate, field) && isExactFieldGetMethod(candidate, field)) {
                    if (exactlyOwnedGetters == null) {
                        exactlyOwnedGetters = new HashSet<>();
                    }

                    exactlyOwnedGetters.add(candidate.method());
                }
            }
        }

        // sort the methods by the order of declared fields
        for (int fieldIndex = 0; fieldIndex < declaredFields.length; fieldIndex++) {
            final Field field = declaredFields[fieldIndex];
            // A static field must not back a property: a getter matching it by name (`static String NAME` with a
            // getName() over another field) became a property read through the static field - a
            // WrongMethodTypeException on every read, and writes that changed the class's static state.
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }

            Method fieldGetMethod = null;
            boolean fieldGetMethodIsExact = false;

            for (final AccessorCandidate candidate : candidatesByField.get(fieldIndex)) {
                if (!isFieldGetMethod(candidate, field)) {
                    continue;
                }

                final Method method = candidate.method();
                final boolean exact = isExactFieldGetMethod(candidate, field);

                if (!exact && exactlyOwnedGetters != null && exactlyOwnedGetters.contains(method)) {
                    continue; // another field's own getter
                }

                if (fieldGetMethod == null || (exact && !fieldGetMethodIsExact)) {
                    fieldGetMethod = method;
                    fieldGetMethodIsExact = exact;
                } else if (exact == fieldGetMethodIsExact) {
                    // Always prefer concrete methods over javac synthetic bridges while keeping bridges as fallback
                    // for public subclasses of non-public superclasses.
                    if (fieldGetMethod.isBridge() != method.isBridge()) {
                        if (!method.isBridge()) {
                            fieldGetMethod = method;
                        }
                    } else {
                        final int lengthDiff = method.getName().length() - fieldGetMethod.getName().length();

                        // Differently spelled ties are decided by length then name rather than unspecified getMethods()
                        // order; same-name ties prefer the narrower return type, falling back to later-wins.
                        if (lengthDiff > 0) {
                            fieldGetMethod = method;
                        } else if (lengthDiff == 0) {
                            final int nameCmp = method.getName().compareTo(fieldGetMethod.getName());

                            if (nameCmp < 0) {
                                fieldGetMethod = method;
                            } else if (nameCmp == 0) {
                                final Class<?> curRet = fieldGetMethod.getReturnType();
                                final Class<?> candRet = method.getReturnType();

                                if (curRet.equals(candRet) || (curRet.isAssignableFrom(candRet) && !candRet.isAssignableFrom(curRet))) {
                                    fieldGetMethod = method;
                                }
                            }
                        }
                    }
                }
            }

            if (fieldGetMethod == null) {
                if (Modifier.isPublic(field.getModifiers()) && !Modifier.isStatic(field.getModifiers()) && !Modifier.isFinal(field.getModifiers())) {
                    fieldGetMethodList.add(Tuple.of(field, null));
                }
            } else {
                fieldGetMethodList.add(Tuple.of(field, fieldGetMethod));
            }
        }

        return fieldGetMethodList;
    }

    /**
     * Answers whether {@code targetClass} is an <i>immutable</i> bean: one that has no no-arg constructor but does
     * have a {@code public} constructor taking exactly its field-backed getters, in hierarchy order. Such a
     * class has no setters by design, so its getters are still properties.
     *
     * <p>Four constructor signatures are tried, in order:</p>
     * <ol>
     *   <li>every field-backed getter in the hierarchy, superclass-first and in declaration order within each
     *       level - the order a hand-written {@code Sub(a, b)} constructor that chains {@code super(a)} uses;</li>
     *   <li>only {@code targetClass}'s own field-backed getters;</li>
     *   <li>form 1, but also including the getter-less {@code public} mutable fields (bare public-field
     *       properties) in declaration order, e.g. {@code Mixed(int id, String label)} for {@code public int id}
     *       plus {@code getLabel()};</li>
     *   <li>form 2, with the same getter-less {@code public} mutable fields included in the same way.</li>
     * </ol>
     *
     * <p>Form 2 is what this used to check, and forms 1 and 2 are kept so that nothing previously classified as
     * immutable stops being so - a class that mixes an inherited mutable property with its own final ones still
     * matches, and so does a class whose constructor ignores an unrelated public field. Form 1 is needed because
     * without it the lookup could only ever succeed for a class with no bean superclass, so a normal immutable
     * subclass silently ended up with <i>zero</i> properties.</p>
     *
     * <p>The match is on the <b>exact ordered parameter types</b>, never on the parameter count: an
     * arity-only test would classify any mutable class that happens to declare a same-arity constructor as
     * immutable, and silently expose its getter-only methods as properties.</p>
     *
     * <p>Levels registered via {@link #registerNonBeanClass(Class)} are skipped, exactly as the main scan
     * skips them, so their fields never enter the constructor signature.</p>
     *
     * @param targetClass the class being introspected
     * @param allClasses {@code targetClass} followed by its superclasses, as collected by the caller
     * @param methodsByLevel per-level accessor-candidate cache, populated here and reused by the main scan
     * @param fieldGetMethodsByLevel per-level pairing cache, populated here and reused by the main scan
     * @return {@code true} if {@code targetClass} is an immutable bean
     */
    private static boolean isImmutableBeanClass(final Class<?> targetClass, final List<Class<?>> allClasses,
            final Map<Class<?>, AccessorCandidates> methodsByLevel, final Map<Class<?>, List<Tuple2<Field, Method>>> fieldGetMethodsByLevel) {
        if (registeredNonBeanClass.containsKey(targetClass)) {
            // The main scan skips cls's own level entirely, so cls contributes no properties and the question
            // does not arise. Answering it from the superclass levels alone could flip a registered non-bean
            // class to "immutable" and start exposing its inherited getter-only methods - which the previous
            // implementation, deriving this from cls's own fields inside the skipped level, never did.
            return false;
        }

        // Keyed by field name so a subclass field that shadows a superclass one contributes a single
        // constructor parameter. The superclass entry wins, matching the main scan, whose
        // `propGetMethodMap.containsKey(propName)` guard keeps the first (superclass-first) property seen.
        // Bug fix: the getter-backed-only signatures (what this method always checked) and the signatures that also
        // include getter-less public mutable fields are BOTH tried. Checking only the latter made a class such as
        // `Imm(int x)` with `getX()` plus an unrelated `public String note` stop being immutable, so its getter-only
        // property `x` silently disappeared; checking only the former misses `Mixed(int id, String label)` whose
        // `id` is a bare public field.
        final Map<String, Class<?>> hierarchyGetterArgTypes = new LinkedHashMap<>();
        final List<Class<?>> ownGetterArgTypes = new ArrayList<>();
        final Map<String, Class<?>> hierarchyArgTypes = new LinkedHashMap<>();
        final List<Class<?>> ownArgTypes = new ArrayList<>();

        for (int i = allClasses.size() - 1; i >= 0; i--) {
            final Class<?> clazz = allClasses.get(i);

            if (registeredNonBeanClass.containsKey(clazz)) {
                continue;
            }

            final AccessorCandidates methods = methodsByLevel.computeIfAbsent(clazz, Beans::accessorCandidates);

            for (final Tuple2<Field, Method> tp : fieldGetMethodsByLevel.computeIfAbsent(clazz, k -> pairFieldsWithGetters(k, methods))) {
                hierarchyArgTypes.putIfAbsent(tp._1.getName(), tp._1.getType());

                if (clazz == targetClass) {
                    ownArgTypes.add(tp._1.getType());
                }

                if (tp._2 != null) {
                    hierarchyGetterArgTypes.putIfAbsent(tp._1.getName(), tp._1.getType());

                    if (clazz == targetClass) {
                        ownGetterArgTypes.add(tp._1.getType());
                    }
                }
            }
        }

        return hasPublicConstructor(targetClass, hierarchyGetterArgTypes.values().toArray(N.EMPTY_CLASS_ARRAY)) //
                || hasPublicConstructor(targetClass, ownGetterArgTypes.toArray(N.EMPTY_CLASS_ARRAY)) //
                || hasPublicConstructor(targetClass, hierarchyArgTypes.values().toArray(N.EMPTY_CLASS_ARRAY)) //
                || hasPublicConstructor(targetClass, ownArgTypes.toArray(N.EMPTY_CLASS_ARRAY));
    }

    /** Whether {@code targetClass} declares a {@code public} constructor with exactly {@code argTypes}, in that order. */
    private static boolean hasPublicConstructor(final Class<?> targetClass, final Class<?>[] argTypes) {
        if (argTypes.length == 0) {
            // A no-arg constructor cannot mark a class immutable - the caller only gets here when there is none.
            return false;
        }

        final Constructor<?> constructor = ClassUtil.getDeclaredConstructor(targetClass, argTypes);

        return constructor != null && Modifier.isPublic(constructor.getModifiers());
    }

    /**
     * Derives {@code targetClass}'s property model from its shape alone - no registration is applied and nothing is
     * published. Normally runs without the {@link #METADATA_LOCK} monitor; see
     * {@link #loadPropGetSetMethodList(Class)} for why.
     *
     * @param targetClass the class to scan
     * @return the derived model
     */
    @SuppressFBWarnings("RV_RETURN_VALUE_IGNORED_NO_SIDE_EFFECT")
    private static PropScan scanPropAccessors(final Class<?> targetClass) {
        // Property-list APIs must agree with isBeanClass for Throwable and explicitly registered non-bean classes.
        if (Throwable.class.isAssignableFrom(targetClass) || registeredNonBeanClass.containsKey(targetClass)) {
            return new PropScan(null, new LinkedHashMap<>(), new LinkedHashMap<>(), new LinkedHashMap<>(), false);
        }

        // Introspection must not construct the class merely to read its metadata: newInstance() runs an
        // arbitrary user constructor, which in real beans opens files, registers listeners or starts
        // threads - and every isBeanClass/getPropNameList call used to trigger it. The instance exists
        // only so isJAXBGetMethod can see whether a JAXB-style collection getter returns non-null, so it
        // is created on demand and at most once.
        final LazyInstance instance = new LazyInstance(targetClass);

        final List<Class<?>> allClasses = new ArrayList<>();
        allClasses.add(targetClass);
        Class<?> superClass = null;

        while ((superClass = allClasses.get(allClasses.size() - 1).getSuperclass()) != null && !superClass.equals(Object.class)) {
            allClasses.add(superClass);
        }

        final BuilderInfo builderInfo = getBuilderInfo(targetClass);
        final Class<?> builderClass = builderInfo == null ? null : builderInfo.builderClass();
        // Constant for the whole scan - hoisted out of the per-field and per-method loops below. The per-level
        // rule (isEntityLevel below) additionally applies it to each @Entity superclass level.
        final boolean isEntityClass = annotatedWithEntity(targetClass);

        final Map<String, Field> propFieldMap = new LinkedHashMap<>();
        final Map<String, Method> propGetMethodMap = new LinkedHashMap<>();
        final Map<String, Method> propSetMethodMap = new LinkedHashMap<>();

        // Mirrors propGetMethodMap's values so "has this getter already been claimed under another property
        // name?" is O(1). It used to be propGetMethodMap.containsValue(method), a linear scan run once per
        // method of every hierarchy level - O(methods x properties) per level on a wide bean.
        // A HashSet, not an identity set: Class.getMethods() hands out a fresh Method copy on every call and
        // this loop calls it once per level, so the same inherited getter is a different instance at each
        // level and only Method.equals - which is what containsValue used - recognises it.
        final Set<Method> claimedGetMethods = new HashSet<>();

        Class<?> clazz = null;
        Method setMethod = null;

        final Constructor<?> noArgConstructor = ClassUtil.getDeclaredConstructor(targetClass);

        // Per-level scan state, computed once and shared between the immutability pre-scan and the main loop
        // below. Both are plain HashMaps: they are local to this call and never escape it.
        final Map<Class<?>, AccessorCandidates> methodsByLevel = new HashMap<>();
        final Map<Class<?>, List<Tuple2<Field, Method>>> fieldGetMethodsByLevel = new HashMap<>();

        // Immutability is a property of the WHOLE hierarchy, so it has to be settled before the first level
        // is processed. It used to be derived inside the loop, from `cls`'s own declared fields only and only
        // once the loop reached `cls` (the last level). Both halves were wrong: a normal immutable subclass
        // takes its superclass's fields in its constructor too, so the constructor lookup never matched and
        // the class silently ended up with ZERO properties; and the superclass levels, which run first, saw
        // isImmutable == false and dropped their own getter-only properties.
        final boolean isImmutable = noArgConstructor == null && isImmutableBeanClass(targetClass, allClasses, methodsByLevel, fieldGetMethodsByLevel);

        // The accessor candidates of the class being introspected, i.e. its whole public API including
        // inherited methods. Setter pairing is done against these rather than against the level currently
        // being walked, so a getter and its setter may be declared by different classes - see getSetMethod.
        final AccessorCandidates beanCandidates = methodsByLevel.computeIfAbsent(targetClass, Beans::accessorCandidates);

        for (int i = allClasses.size() - 1; i >= 0; i--) {
            clazz = allClasses.get(i);

            if (registeredNonBeanClass.containsKey(clazz)) {
                continue;
            }

            final Map<String, String> staticFinalFields = getPublicStaticStringFields(clazz);
            // Decided per hierarchy level, like isRecordClass(clazz): the getter-only state an @Entity superclass
            // declares stays a property of a plain subclass (JPA semantics - an entity superclass's state is
            // persistent), while the subclass's own getter-only helpers do not become properties. Reading the
            // marker on `cls` alone made a plain subclass lose its @Entity base's read-only properties.
            final boolean isEntityLevel = isEntityClass || annotatedWithEntity(clazz);

            // Memoized: when the immutability pre-scan ran it already built both of these for this level,
            // and each is expensive (getMethods() copies its array and the name indexes must be built).
            final AccessorCandidates methods = methodsByLevel.computeIfAbsent(clazz, Beans::accessorCandidates);
            final List<Tuple2<Field, Method>> fieldGetMethodList = fieldGetMethodsByLevel.computeIfAbsent(clazz, k -> pairFieldsWithGetters(k, methods));

            String propName = null;

            {
                Field field = null;
                Method method = null;

                // sort the methods by the order of declared fields
                for (final Tuple2<Field, Method> tp : fieldGetMethodList) {
                    field = tp._1;
                    method = tp._2;

                    if (method != null && claimedGetMethods.contains(method)) {
                        method = null;
                    }

                    final boolean isPublicMutableField = Modifier.isPublic(field.getModifiers()) && !Modifier.isStatic(field.getModifiers())
                            && !Modifier.isFinal(field.getModifiers());

                    if (method != null) {
                        propName = getPropNameByMethod(method);

                        if (!field.equals(getDeclaredField(clazz, propName))) {
                            propName = field.getName();
                        }

                        propName = (staticFinalFields.get(propName) != null) ? staticFinalFields.get(propName) : propName;

                        if (propGetMethodMap.containsKey(propName)) {
                            continue;
                        }

                        setMethod = getSetMethod(targetClass, beanCandidates, method);

                        if (setMethod != null) {
                            //ClassUtil.setAccessibleQuietly(field, true);
                            ClassUtil.setAccessibleQuietly(method, true);
                            ClassUtil.setAccessibleQuietly(setMethod, true);

                            propFieldMap.put(propName, field);
                            propGetMethodMap.put(propName, method);
                            claimedGetMethods.add(method);
                            propSetMethodMap.put(propName, setMethod);

                            continue;
                        }

                        // isJAXBGetMethod last: it is the only disjunct that can construct `cls` and invoke
                        // a user getter, and the structural checks decide the same way.
                        if (isPublicMutableField || isEntityLevel || Beans.isRecordClass(clazz) || builderClass != null || isImmutable
                                || isJAXBGetMethod(targetClass, instance, method, field)) {
                            // A public mutable field remains a property when a getter is added without a setter.
                            // Keep the getter and the writable field, including on a non-public declaring class.
                            if (isPublicMutableField) {
                                ClassUtil.setAccessibleQuietly(field, true);
                            }
                            ClassUtil.setAccessibleQuietly(method, true);

                            propFieldMap.put(propName, field);
                            propGetMethodMap.put(propName, method);
                            claimedGetMethods.add(method);

                            //NOSONAR
                        }
                    } else if (isPublicMutableField) {
                        propName = field.getName();
                        propName = (staticFinalFields.get(propName) != null) ? staticFinalFields.get(propName) : propName;

                        // Rule: a bare public field replaces a bare public field already claimed under this name. Levels
                        // are walked superclass-first, so that earlier claim can only be an inherited field this one
                        // shadows (field names are unique within a class and the static-String remap is an identity), and
                        // the subclass field is the property's backing field, as in Java - whatever the two types are.
                        // A `&& !propFieldMap.containsKey(propName)` test was briefly added here; it protected no other
                        // case and made the hidden superclass field win, so mapToBean/setPropValue/beanToMap wrote and
                        // read a field the subclass's own code never sees. Only a getter-backed claim blocks the field.
                        if (!propGetMethodMap.containsKey(propName)) {
                            ClassUtil.setAccessibleQuietly(field, true);

                            propFieldMap.put(propName, field);
                        }
                    }
                }
            }

            // Scan concrete getters before javac synthetic bridges so a bridge appearing earlier in
            // Class.getMethods() cannot block the typed override while still acting as fallback for
            // public subclasses inheriting from non-public superclasses.
            for (int bridgePass = 0; bridgePass < 2; bridgePass++) {
                final boolean wantBridge = bridgePass == 1;

                for (final Method method : methods.methods) {
                    if (method.isBridge() == wantBridge && isGetMethod(method)) {
                        propName = getPropNameByMethod(method);
                        propName = (staticFinalFields.get(propName) != null) ? staticFinalFields.get(propName) : propName;

                        // A getter is skipped when its type is unrelated to an already-claimed bare public field
                        // and the property is not restricted to accessor access by @AccessFieldByMethod.
                        if (propGetMethodMap.containsKey(propName)
                                || isClaimedByIncompatibleBareField(propFieldMap, propName, method, targetClass, beanCandidates)) {
                            continue;
                        }

                        setMethod = getSetMethod(targetClass, beanCandidates, method);

                        if (setMethod != null && !claimedGetMethods.contains(method)) {
                            ClassUtil.setAccessibleQuietly(method, true);
                            ClassUtil.setAccessibleQuietly(setMethod, true);

                            propGetMethodMap.put(propName, method);
                            claimedGetMethods.add(method);
                            propSetMethodMap.put(propName, setMethod);

                            continue;
                        }

                        // isJAXBGetMethod last - see the field loop above.
                        if ((isEntityLevel || Beans.isRecordClass(clazz) || isJAXBGetMethod(targetClass, instance, method, null))
                                && !claimedGetMethods.contains(method)) {
                            ClassUtil.setAccessibleQuietly(method, true);

                            propGetMethodMap.put(propName, method);
                            claimedGetMethods.add(method);

                            //NOSONAR
                        }
                    }
                }
            }
        }

        return new PropScan(builderClass, propFieldMap, propGetMethodMap, propSetMethodMap, instance.instantiationFailed);
    }

    /**
     * Applies the registration overrides to a completed {@link #scanPropAccessors(Class) scan} and publishes
     * it into the per-class pools.
     *
     * <p>Callers must hold the {@link #METADATA_LOCK} monitor: the registration pools are read
     * here, so this half has to be atomic with respect to the registration APIs. It runs no application code.</p>
     *
     * @param targetClass the class being published
     * @param scan the derived property model
     * @throws IllegalArgumentException if registered accessors inherited by {@code targetClass} for the same property are ambiguous.
     */
    private static void publishPropAccessors(final Class<?> targetClass, final PropScan scan) throws IllegalArgumentException {
        final Class<?> builderClass = scan.builderClass();
        final Map<String, Field> propFieldMap = scan.propFieldMap();
        final Map<String, Method> propGetMethodMap = scan.propGetMethodMap();
        final Map<String, Method> propSetMethodMap = scan.propSetMethodMap();

        applyRegisteredPropertyAccessors(targetClass, propGetMethodMap, registeredPropGetMethodPool);
        applyRegisteredPropertyAccessors(targetClass, propSetMethodMap, registeredPropSetMethodPool);

        // A known builder (see builderOwnerMap) re-derives its fluent setters too. When its pools had been dropped and this
        // standalone scan ran before its bean republished them (a registration against the builder itself never does), the
        // scan - empty for a canonical builder - replaced them: getPropSetters answered {}, mapToBean wrote nothing through it.
        // Merged before the non-property exclusions below, so a name registered against the builder stays excluded.
        final Class<?> ownerBeanClass = builderOwnerMap.get(targetClass);

        if (ownerBeanClass != null && !ownerBeanClass.equals(targetClass)) {
            for (final Map.Entry<String, Method> entry : builderSetMethods(targetClass, beanDeclaredPropGetMethodPool.get(ownerBeanClass),
                    beanDeclaredPropFieldPool.get(ownerBeanClass)).entrySet()) {
                propSetMethodMap.putIfAbsent(entry.getKey(), entry.getValue());
            }
        }

        removeRegisteredNonPropAccessors(targetClass, propFieldMap);
        removeRegisteredNonPropAccessors(targetClass, propGetMethodMap);
        removeRegisteredNonPropAccessors(targetClass, propSetMethodMap);

        final Map<String, Method> existingDeclaredSetters = beanDeclaredPropSetMethodPool.get(targetClass);

        if (existingDeclaredSetters != null) {
            for (final Map.Entry<String, Method> entry : existingDeclaredSetters.entrySet()) {
                propSetMethodMap.putIfAbsent(entry.getKey(), entry.getValue());
            }
        }

        // Compute and validate builder setter metadata BEFORE writing any pool so an ambiguous builder
        // registration cannot leave targetClass half-published.
        ImmutableMap<String, Method> unmodifiableBuilderPropSetMethodMap = null;
        Map<String, Method> builderTmp = null;

        if (builderClass != null) {
            final Map<String, Method> builderPropSetMethodMap = builderSetMethods(builderClass, propGetMethodMap, propFieldMap);

            // Mirror of the union above, for the other introspection order: if the builder class has already
            // been introspected in its own right (or is targetClass itself), keep its own setters too.
            // The builder-derived names win a shared key because mapToBean/copyAs drive the builder by them.
            final Map<String, Method> existingBuilderSetters = builderClass.equals(targetClass) ? propSetMethodMap
                    : beanDeclaredPropSetMethodPool.get(builderClass);

            if (existingBuilderSetters != null) {
                for (final Map.Entry<String, Method> entry : existingBuilderSetters.entrySet()) {
                    builderPropSetMethodMap.putIfAbsent(entry.getKey(), entry.getValue());
                }
            }

            // Apply both custom accessor registrations and non-property exclusions registered against the builder class,
            // so the answer does not depend on whether the builder's setters were published from this bean or standalone.
            applyRegisteredPropertyAccessors(builderClass, builderPropSetMethodMap, registeredPropSetMethodPool);
            removeRegisteredNonPropAccessors(builderClass, builderPropSetMethodMap);

            unmodifiableBuilderPropSetMethodMap = ImmutableMap.wrap(builderPropSetMethodMap);
            //noinspection ResultOfMethodCallIgnored
            unmodifiableBuilderPropSetMethodMap.keySet(); // initialize? //NOSONAR

            builderTmp = new ConcurrentCacheMap<>(N.max(64, builderPropSetMethodMap.size()));
            builderTmp.putAll(builderPropSetMethodMap);
        }

        // for Double-Checked Locking is Broke initialize it before
        final ImmutableMap<String, Field> unmodifiableFieldMap = ImmutableMap.wrap(propFieldMap);
        //noinspection ResultOfMethodCallIgnored
        unmodifiableFieldMap.keySet(); // initialize? //NOSONAR
        beanDeclaredPropFieldPool.put(targetClass, unmodifiableFieldMap);

        // put it into map.
        final Map<String, Field> tempFieldMap = new ConcurrentCacheMap<>(N.max(64, propFieldMap.size()));
        tempFieldMap.putAll(propFieldMap);
        beanPropFieldPool.put(targetClass, tempFieldMap);

        final ImmutableMap<String, Method> unmodifiableGetMethodMap = ImmutableMap.wrap(propGetMethodMap);
        //noinspection ResultOfMethodCallIgnored
        unmodifiableGetMethodMap.keySet(); // initialize? //NOSONAR

        // Replace, never merge into whatever is there. Nothing can publish getters for `cls` before this
        // point - the caller holds METADATA_LOCK and has just checked that cls has not been introspected -
        // so the old "merge if present" branch was unreachable for getters, and had it ever run it would
        // have carried SENTINEL_METHOD negative-lookup entries across an invalidation.
        final Map<String, Method> newGetMethodMap = new ConcurrentCacheMap<>(N.max(64, propGetMethodMap.size()));
        newGetMethodMap.putAll(propGetMethodMap);
        beanPropGetMethodPool.put(targetClass, newGetMethodMap);

        // for Double-Checked Locking is Broke to initialize it before put it into map.
        final ImmutableMap<String, Method> unmodifiableSetMethodMap = ImmutableMap.wrap(propSetMethodMap);
        //noinspection ResultOfMethodCallIgnored
        unmodifiableSetMethodMap.keySet(); // initialize? //NOSONAR
        beanDeclaredPropSetMethodPool.put(targetClass, unmodifiableSetMethodMap);

        final Map<String, Method> newSetMethodMap = new ConcurrentCacheMap<>(N.max(64, propSetMethodMap.size()));
        newSetMethodMap.putAll(propSetMethodMap);
        beanPropSetMethodPool.put(targetClass, newSetMethodMap);

        // LinkedHashSet keeps field-then-getter order while making membership O(1)
        // (the previous ArrayList.contains() merge was O(n²) for large beans).
        final Set<String> propNameSet = new LinkedHashSet<>(propFieldMap.keySet());
        propNameSet.addAll(propGetMethodMap.keySet());
        final List<String> propNameList = new ArrayList<>(propNameSet);

        beanDeclaredPropNameListPool.put(targetClass, ImmutableList.wrap(propNameList));

        if (builderClass != null) {
            // Publish builderOwnerMap BEFORE the builder setter pools so any concurrent getPropSetter(builderClass, ...)
            // observing those pools already sees builderOwnerMap.get(builderClass) != null.
            builderOwnerMap.put(builderClass, targetClass);
            beanDeclaredPropSetMethodPool.put(builderClass, unmodifiableBuilderPropSetMethodMap);
            beanPropSetMethodPool.put(builderClass, builderTmp);
        }

        // The caller holds METADATA_LOCK, which also guards this index.
        introspectedClasses.put(targetClass, Boolean.TRUE);

        // LAST, deliberately. beanDeclaredPropGetMethodPool is the key every entry point tests to decide
        // "already introspected?", and loadPropGetSetMethodList now tests it *without* the monitor. If it
        // were published before its siblings, a reader could take that shortcut and then dereference a
        // pool this method had not filled in yet. Writing it last also gives the reader the
        // happens-before edge for all of the writes above (the volatile write inside ClassCache.put).
        beanDeclaredPropGetMethodPool.put(targetClass, unmodifiableGetMethodMap);
    }

    /**
     * Removes from {@code accessorMap} every property name (compared ignoring case) that
     * {@link #registerNonPropertyAccessor(Class, String)} registered for {@code targetClass} or one of its supertypes.
     *
     * <p>Callers must hold the {@link #METADATA_LOCK} monitor.</p>
     *
     * @param targetClass the class whose registered non-property names apply
     * @param accessorMap the property-name keyed map to filter in place
     */
    private static void removeRegisteredNonPropAccessors(final Class<?> targetClass, final Map<String, ?> accessorMap) {
        synchronized (registeredNonPropGetSetMethodPool) {
            for (final Map.Entry<Class<?>, Set<String>> entry : registeredNonPropGetSetMethodPool.entrySet()) { //NOSONAR
                if (entry.getKey().isAssignableFrom(targetClass)) {
                    for (final String nonPropName : entry.getValue()) {
                        accessorMap.keySet().removeIf(propName -> propName.equalsIgnoreCase(nonPropName));
                    }
                }
            }
        }
    }

    /**
     * The fluent one-argument setters of {@code builderClass}, keyed by property name - the setter model
     * {@link #publishPropAccessors} gives a bean's builder class. Derived from the builder's own public methods only.
     *
     * @param builderClass the builder class
     * @param ownerGetters the owning bean's discovered getters, or {@code null} if unavailable
     * @param ownerFields the owning bean's discovered fields, or {@code null} if unavailable
     * @return a new mutable map of property name to builder setter
     */
    private static Map<String, Method> builderSetMethods(final Class<?> builderClass, final Map<String, Method> ownerGetters,
            final Map<String, Field> ownerFields) {
        final Map<String, Method> builderPropSetMethodMap = new LinkedHashMap<>();

        if (Throwable.class.isAssignableFrom(builderClass) || registeredNonBeanClass.containsKey(builderClass)) {
            return builderPropSetMethodMap;
        }

        for (final Method method : builderClass.getMethods()) {
            // !isStatic: a builder setter is invoked on the builder instance, so a static factory such
            // as `public static Builder of(String)` is not one - it would be called with the builder
            // discarded.
            if (Modifier.isPublic(method.getModifiers()) && !Modifier.isStatic(method.getModifiers()) && !Object.class.equals(method.getDeclaringClass())
                    && !isDeclaredByNonBeanClass(method) && method.getParameterCount() == 1
                    && (void.class.equals(method.getReturnType()) || method.getReturnType().isAssignableFrom(builderClass))) {
                final String propName = getPropNameByMethod(method);
                final Method existing = builderPropSetMethodMap.get(propName);

                // Rank overloaded builder setters deterministically against the property's expected type so
                // convenience overloads (e.g. varargs String... alongside List<String>) never win by JVM method order.
                if (existing != null
                        && !isBetterBuilderSetter(method, existing, resolveBuilderExpectedPropType(builderClass, propName, ownerGetters, ownerFields))) {
                    continue;
                }

                // See getBuilderInfo: a builder setter of a non-public builder class is otherwise unusable.
                ClassUtil.setAccessibleQuietly(method, true);
                builderPropSetMethodMap.put(propName, method);
            }
        }

        return builderPropSetMethodMap;
    }

    private static Class<?> resolveBuilderExpectedPropType(final Class<?> builderClass, final String propName, final Map<String, Method> ownerGetters,
            final Map<String, Field> ownerFields) {
        if (ownerGetters != null) {
            final Method exactGetter = ownerGetters.get(propName);

            if (exactGetter != null) {
                return exactGetter.getReturnType();
            }

            for (final Map.Entry<String, Method> entry : ownerGetters.entrySet()) {
                if (propName.equalsIgnoreCase(entry.getKey())) {
                    return entry.getValue().getReturnType();
                }
            }
        }

        if (ownerFields != null) {
            final Field exactField = ownerFields.get(propName);

            if (exactField != null) {
                return exactField.getType();
            }

            for (final Map.Entry<String, Field> entry : ownerFields.entrySet()) {
                if (propName.equalsIgnoreCase(entry.getKey())) {
                    return entry.getValue().getType();
                }
            }
        }

        for (Class<?> cls = builderClass; cls != null && !Object.class.equals(cls); cls = cls.getSuperclass()) {
            final Field field = getDeclaredField(cls, propName);

            if (field != null && !Modifier.isStatic(field.getModifiers())) {
                return field.getType();
            }
        }

        return null;
    }

    private static boolean isBetterBuilderSetter(final Method candidate, final Method existing, final Class<?> expectedPropType) {
        if (candidate.isBridge() != existing.isBridge()) {
            return !candidate.isBridge();
        }

        final Class<?> candParam = candidate.getParameterTypes()[0];
        final Class<?> existParam = existing.getParameterTypes()[0];
        final int candRank = builderSetterTypeRank(candParam, expectedPropType);
        final int existRank = builderSetterTypeRank(existParam, expectedPropType);

        if (candRank != existRank) {
            return candRank > existRank;
        }

        if (candidate.isVarArgs() != existing.isVarArgs()) {
            return !candidate.isVarArgs();
        }

        final Class<?> candDecl = candidate.getDeclaringClass();
        final Class<?> existDecl = existing.getDeclaringClass();

        if (!candDecl.equals(existDecl)) {
            if (existDecl.isAssignableFrom(candDecl)) {
                return true;
            }

            if (candDecl.isAssignableFrom(existDecl)) {
                return false;
            }
        }

        final int nameCmp = candidate.getName().compareTo(existing.getName());

        return nameCmp != 0 ? nameCmp < 0 : candParam.getName().compareTo(existParam.getName()) < 0;
    }

    private static int builderSetterTypeRank(final Class<?> paramType, final Class<?> expectedPropType) {
        if (expectedPropType == null) {
            return 0;
        }

        if (paramType.equals(expectedPropType)) {
            return 4;
        }

        if (ClassUtil.wrap(paramType).equals(ClassUtil.wrap(expectedPropType))) {
            return 3;
        }

        if (paramType.isAssignableFrom(expectedPropType)) {
            return 2;
        }

        if (expectedPropType.isAssignableFrom(paramType)) {
            return 1;
        }

        return 0;
    }

    /**
     * Creates - on demand, at most once, and only when some caller actually needs it - a throwaway instance of
     * the class currently being introspected.
     *
     * <p>Not thread-safe by design, and it does not need to be: each {@link #scanPropAccessors(Class)} call
     * creates its own instance and never publishes it, so the instance is confined to one thread for its whole
     * life. It does not rely on the {@link #METADATA_LOCK} monitor: scans normally run outside it;
     * see {@link #loadPropGetSetMethodList(Class)}.</p>
     */
    private static final class LazyInstance {
        private final Class<?> cls;

        private boolean resolved = false;

        private Object instance = null;

        private boolean instantiationFailed = false;

        LazyInstance(final Class<?> targetClass) {
            this.cls = targetClass;
        }

        Object get() {
            if (resolved) {
                return instance;
            }

            resolved = true;

            if (registeredNonBeanClass.containsKey(cls)) {
                return null;
            }

            try {
                // Accessible like the constructor BeanInfo.createBeanResult() uses: for a non-public class (or
                // constructor) the plain newInstance() failed with IllegalAccessException, which demoted the class's
                // XML-binding registration and dropped its getter-only collections, although mapToBean can create it.
                final Constructor<?> constructor = cls.getDeclaredConstructor();
                ClassUtil.setAccessibleQuietly(constructor, true);
                instance = constructor.newInstance();
            } catch (final Throwable e) { // NOSONAR - Error as well: newInstance() runs <clinit> and a user constructor
                if (logger.isDebugEnabled() && !(Strings.isNotEmpty(cls.getPackageName()) && cls.getPackageName().startsWith("java."))) {
                    logger.debug(e, "Unable to instantiate {} while discovering property accessors; getter-based setter checks will be skipped", cls.getName());
                }

                instantiationFailed = true;
            }

            return instance;
        }
    }

    /**
     * Overlays the accessors registered via {@link #registerPropertyAccessor(String, Method)} onto a freshly
     * scanned property model.
     *
     * <p>{@link #registerNonBeanClass(Class)} outranks this: a registration against a class that has since
     * been declared a non-bean is ignored, and so is one inherited from a non-bean base. Without that rule the
     * overlay put back what the scan had just excluded, so {@code registerNonBeanClass} was not the "absolute"
     * exclusion it documents - {@code getPropNameList} still answered {@code [amount]} for a class whose
     * {@code isBeanClass} was {@code false}, and its subclasses inherited that phantom property while
     * {@code beanToMap} on the same instance threw "not a bean class".</p>
     *
     * @param targetClass the class being published
     * @param propMethodMap the scanned model to overlay, modified in place
     * @param registeredMethodPool the getter or setter registration pool
     * @throws IllegalArgumentException if inherited registered accessors for the same property are ambiguous.
     */
    private static void applyRegisteredPropertyAccessors(final Class<?> targetClass, final Map<String, Method> propMethodMap,
            final Map<Class<?>, Map<String, Method>> registeredMethodPool) throws IllegalArgumentException {
        // Do not call isBeanClass here: it depends on this scan and would recurse before the model is published.
        // Explicit accessors must not restore properties removed by either exclusion.
        if (Throwable.class.isAssignableFrom(targetClass) || registeredNonBeanClass.containsKey(targetClass)) {
            return;
        }

        final List<Map.Entry<Class<?>, Map<String, Method>>> applicableRegistrations = new ArrayList<>();
        final Set<String> registeredPropNames = new LinkedHashSet<>();

        for (final Map.Entry<Class<?>, Map<String, Method>> entry : registeredMethodPool.entrySet()) {
            // A registration inherited from a non-bean base is excluded for the same reason the scan skips
            // that base's own accessors: a subclass keeps only what it declares itself.
            if (entry.getKey().isAssignableFrom(targetClass) && !registeredNonBeanClass.containsKey(entry.getKey())) {
                applicableRegistrations.add(entry);
                registeredPropNames.addAll(entry.getValue().keySet());
            }
        }

        for (final String propName : registeredPropNames) {
            Method selectedMethod = null;

            for (final Map.Entry<Class<?>, Map<String, Method>> candidateEntry : applicableRegistrations) {
                final Method candidateMethod = candidateEntry.getValue().get(propName);

                if (candidateMethod == null || isShadowedPropertyAccessor(propName, candidateEntry.getKey(), applicableRegistrations)) {
                    continue;
                }

                if (selectedMethod != null && !areCompatiblePropertyAccessors(selectedMethod, candidateMethod)) {
                    throw new IllegalArgumentException("Ambiguous registered property accessor for property '" + propName + "' in class "
                            + ClassUtil.getCanonicalClassName(targetClass) + ": " + selectedMethod + " and " + candidateMethod);
                }

                if (selectedMethod == null || candidateMethod.getDeclaringClass().getName().compareTo(selectedMethod.getDeclaringClass().getName()) < 0) {
                    selectedMethod = candidateMethod;
                }
            }

            if (selectedMethod != null) {
                ClassUtil.setAccessibleQuietly(selectedMethod, true);
                propMethodMap.put(propName, selectedMethod);
            }
        }
    }

    private static boolean isShadowedPropertyAccessor(final String propName, final Class<?> candidateClass,
            final List<Map.Entry<Class<?>, Map<String, Method>>> applicableRegistrations) {
        for (final Map.Entry<Class<?>, Map<String, Method>> otherEntry : applicableRegistrations) {
            final Class<?> otherClass = otherEntry.getKey();

            if (candidateClass != otherClass && candidateClass.isAssignableFrom(otherClass) && otherEntry.getValue().containsKey(propName)) {
                return true;
            }
        }

        return false;
    }

    private static boolean areCompatiblePropertyAccessors(final Method left, final Method right) {
        return left.getName().equals(right.getName()) && left.getReturnType().equals(right.getReturnType())
                && Arrays.equals(left.getParameterTypes(), right.getParameterTypes());
    }

    /**
     * Finds the setter that pairs with {@code getMethod} for the bean class being introspected.
     *
     * <p>The search covers the <b>whole hierarchy</b>, not just the getter's own declaring class. It used to
     * look only at {@code getMethod.getDeclaringClass()}'s declared methods, which silently required the
     * getter and the setter to be declared by the same class - so an ordinary read-only base with a mutating
     * subclass ({@code Base.getName()} + {@code Sub.setName(String)}), and its mirror image, produced no
     * property at all: {@code name} was absent from {@link #getPropNameList(Class)}, and {@code beanToMap},
     * {@code copy}, {@code mergeInto} and {@code mapToBean} all dropped it without a word.</p>
     *
     * <p>{@code candidates} is {@code beanClass}'s accessor candidates - {@link Class#getMethods()}, which
     * already includes inherited public methods, minus anything declared by a registered non-bean class. It
     * is searched first, and the per-class {@code lookupDeclaredMethod} probes are kept as a fallback because
     * they also see <i>non-public</i> declared setters, which this class has always accepted and
     * {@code getMethods()} does not report.</p>
     *
     * <p>Note that {@code candidates} belongs to the class being introspected, not to the hierarchy level
     * currently being walked. That is deliberate and is what makes the pairing work: the property model is
     * built for {@code beanClass}, so the setter may legitimately live anywhere in {@code beanClass}'s public
     * API. Introspecting the base type on its own still sees only its own methods, so a getter-only base
     * class stays getter-only.</p>
     *
     * @param beanClass the class being introspected
     * @param candidates {@code beanClass}'s accessor candidates
     * @param getMethod the getter to pair
     * @return the matching setter, or {@code null} if there is none
     */
    private static Method getSetMethod(final Class<?> beanClass, final AccessorCandidates candidates, final Method getMethod) {
        final Class<?> declaringClass = getMethod.getDeclaringClass();
        final String getMethodName = getMethod.getName();
        final Class<?> propType = getMethod.getReturnType();

        final String setMethodName = SET + getterSuffix(getMethodName);

        Method setMethod = resolveSetter(beanClass, declaringClass, candidates, setMethodName, propType);

        // The case-insensitive fallback must not borrow a sibling property's setter: with getUserName() and
        // getUsername() but only setUsername(), writing userName would otherwise overwrite username.
        if (setMethod != null && !setMethod.getName().equals(setMethodName) && isSetterOfAnotherGetter(candidates, getMethod, setMethod)) {
            setMethod = null;
        }

        // A getter named exactly like its field (`name()` rather than `getName()`) pairs with a setter of the
        // same name (`name(String)`).
        if (setMethod == null && hasDeclaredInstanceField(declaringClass, getMethodName)) {
            setMethod = resolveSetter(beanClass, declaringClass, candidates, getMethodName, propType);
        }

        return ((setMethod != null)
                && (void.class.equals(setMethod.getReturnType()) || setMethod.getReturnType().isAssignableFrom(setMethod.getDeclaringClass()))) ? setMethod
                        : null;
    }

    /**
     * Whether a case-insensitively matched {@code setMethod} is the exact-case setter of a different getter among
     * {@code candidates} (for example {@code setUsername} when pairing {@code getUserName}).
     */
    private static boolean isSetterOfAnotherGetter(final AccessorCandidates candidates, final Method getMethod, final Method setMethod) {
        final String suffix = accessorSuffix(setMethod.getName());
        final List<Method> getters = candidates.gettersByExactSuffix.get(suffix);

        if (getters != null) {
            for (final Method method : getters) {
                if (method != getMethod && !method.getName().equals(getMethod.getName())) {
                    return true;
                }
            }
        }

        return false;
    }

    /**
     * Resolves a setter named {@code setMethodName} taking {@code propType}, in decreasing order of
     * confidence:
     * <ol>
     *   <li>an exact name match among {@code candidates} - the bean's whole public API, inherited included;</li>
     *   <li>a declared method of the getter's own class, then of the bean class - these also see
     *       <i>non-public</i> setters, which this class has always accepted and {@link Class#getMethods()}
     *       does not report;</li>
     *   <li>last, a case-insensitive match among {@code candidates}, mirroring the case-insensitive fallback
     *       {@link ClassUtil#lookupDeclaredMethod(Class, String, Class...)} already applies within one class.</li>
     * </ol>
     *
     * <p>The case-insensitive sweep runs <b>after</b> the declared lookups on purpose: running it with the
     * exact sweep would let an inherited {@code setname} shadow a declared {@code setName}.</p>
     */
    private static Method resolveSetter(final Class<?> beanClass, final Class<?> declaringClass, final AccessorCandidates candidates,
            final String setMethodName, final Class<?> propType) {
        Method setMethod = findAccessibleSetter(candidates, setMethodName, propType, true);

        if (setMethod == null) {
            setMethod = ClassUtil.lookupDeclaredMethod(declaringClass, setMethodName, propType);
        }

        if (setMethod == null && !beanClass.equals(declaringClass)) {
            setMethod = ClassUtil.lookupDeclaredMethod(beanClass, setMethodName, propType);
        }

        return setMethod != null ? setMethod : findAccessibleSetter(candidates, setMethodName, propType, false);
    }

    /**
     * Finds a one-argument, non-{@code static} method named {@code setMethodName} taking {@code propType}
     * among {@code candidates}.
     *
     * <p>{@code static} is excluded here: a static {@code setX(String)} would be invoked with the bean
     * discarded, and {@link Class#getMethods()} reports inherited statics that no other source did, so
     * without this filter widening the search would have started matching them.
     * <br><b>This does not make a static setter unreachable</b>: the declared-method fallbacks in
     * {@link #resolveSetter} do not filter by modifier, so a {@code static setX} declared in the getter's
     * own class is still paired with it, exactly as before. That is pre-existing behaviour and is left
     * alone deliberately - changing it is an API decision, not part of widening the search.</p>
     *
     * @param exactName {@code true} to require an exact name match, {@code false} to match ignoring case
     */
    private static Method findAccessibleSetter(final AccessorCandidates candidates, final String setMethodName, final Class<?> propType,
            final boolean exactName) {
        final List<AccessorCandidate> setters = candidates.settersByName.get(setMethodName);

        if (setters != null) {
            Method bridgeFallback = null;

            for (final AccessorCandidate candidate : setters) {
                if (propType.equals(candidate.parameterType()) && (!exactName || candidate.method().getName().equals(setMethodName))) {
                    final Method method = candidate.method();

                    if (!method.isBridge()) {
                        return method;
                    }

                    if (bridgeFallback == null) {
                        bridgeFallback = method;
                    }
                }
            }

            return bridgeFallback;
        }

        return null;
    }

    /**
     * Retrieves the declared field with the specified name from the given class.
     * Returns {@code null} if no field is found by the specified name.
     *
     * @param targetClass the class from which the field is to be retrieved.
     * @param fieldName the name of the field to retrieve.
     * @return the declared field with the specified name, or {@code null} if not found.
     */
    private static Field getDeclaredField(final Class<?> targetClass, final String fieldName) {
        // computeIfAbsent locks only this class's slot, where the old double-checked block locked the whole
        // pool for every class in the JVM.
        final Map<String, Field> fieldMap = declaredFieldPool.computeIfAbsent(targetClass, k -> {
            Field[] fields = null;

            try {
                fields = k.getDeclaredFields();
            } catch (final SecurityException e) {
                // ignore
            }

            final Map<String, Field> m = new ConcurrentCacheMap<>(fields == null ? 0 : N.max(16, fields.length));

            if (fields != null) {
                for (final Field field : fields) {
                    m.put(field.getName(), field);
                }
            }

            return m;
        });

        return fieldMap.get(fieldName);
    }

    /**
     * Collects the values of {@code targetClass}'s {@code public static final String} fields into a
     * {@code value -> value} map.
     *
     * <p>The identity mapping is deliberate and this is <i>not</i> a no-op lookup table: the caller uses it as
     * {@code propName = staticFinalFields.get(propName) != null ? staticFinalFields.get(propName) : propName}
     * to canonicalize a derived property name onto the exact {@code String} instance held by the class's own
     * constant, so that {@code ==} comparisons against that constant succeed. Do not "simplify" it away.</p>
     *
     * <p><b>This initializes {@code targetClass}.</b> {@link Field#get(Object)} on a static field runs the declaring
     * class's static initializer, so introspecting a class runs its {@code <clinit>} - which is application
     * code that can throw. An {@link ExceptionInInitializerError} (and the {@link NoClassDefFoundError} every
     * later access then raises) is an {@link Error}, not an {@link Exception}, so it used to escape straight
     * out of {@link #isBeanClass(Class)} - a method documented to answer {@code true}/{@code false} and never
     * to throw. A class whose initializer fails simply contributes no constants.</p>
     *
     * @param targetClass the class to scan
     * @return a map whose keys and values are both the constants' values; empty if there are none, or if the
     *         class could not be initialized
     */
    private static Map<String, String> getPublicStaticStringFields(final Class<?> targetClass) {
        final Map<String, String> staticFinalFields = new HashMap<>();

        for (final Field field : targetClass.getFields()) {
            if (Modifier.isPublic(field.getModifiers()) && Modifier.isStatic(field.getModifiers()) && Modifier.isFinal(field.getModifiers())
                    && String.class.equals(field.getType())) {
                String value;

                try {
                    value = (String) field.get(null);
                    staticFinalFields.put(value, value);
                } catch (final Throwable e) { // NOSONAR - Error as well: reading a static field runs <clinit>
                    if (logger.isDebugEnabled()) {
                        logger.debug(e, "Unable to read the constant {}.{} while discovering property accessors; it will not be used to canonicalize "
                                + "property names", targetClass.getName(), field.getName());
                    }
                }
            }
        }

        return staticFinalFields;
    }

    /**
     * Retrieves the field associated with the specified property name from the given class.
     *
     * <p>This method searches for fields that correspond to JavaBean property names,
     * handling various naming conventions and transformations.</p>
     *
     * <p>This lookup does not walk nested paths. A dotted spelling such as {@code "Team.name"} is read as the
     * class-qualified alias of {@code name} only when its leading segment does not also name a property of
     * {@code targetClass} whose type - or, for a {@code Collection}, whose element type - is a bean class on which
     * the remainder resolves; otherwise it is a nested path and {@code null} is returned. So for a class {@code Team}
     * with a {@code List<Member>} property {@code team}, both {@code "team.name"} and {@code "Team.name"} give
     * {@code null}, not Team's own field.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Beans.getPropField(User.class, "name").getName();  // returns "name" (the backing field)
     * Beans.getPropField(User.class, "NAME").getName();  // returns "name" (case-insensitive match)
     * Beans.getPropField(User.class, "nonExistent");     // returns null (no such property)
     * }</pre>
     *
     * @param targetClass the class from which the field is to be retrieved; must not be {@code null}.
     * @param propName the name of the property whose backing field is to be retrieved. Exact declared names may exceed
     *        128 characters; the limit applies to fuzzy alias matching and caching caller-supplied spellings.
     * @return the field associated with the specified property name, or {@code null} if no matching field is found and the class is a bean class.
     * @throws IllegalArgumentException if {@code targetClass} or {@code propName} is {@code null}, or if no matching field is found and the
     *         specified class is not a bean class.
     */
    @MayReturnNull
    @SuppressWarnings("deprecation")
    public static Field getPropField(final Class<?> targetClass, final String propName) throws IllegalArgumentException {
        N.checkArgNotNull(propName, cs.propName);

        Map<String, Field> propFieldMap = beanPropFieldPool.get(targetClass);

        while (propFieldMap == null) { // `while`: see getPropNameList(Class)
            Beans.loadPropGetSetMethodList(targetClass);
            propFieldMap = beanPropFieldPool.get(targetClass);
        }

        Field field = propFieldMap.get(propName);

        if (field == null) {
            if (!Beans.isBeanClass(targetClass)) {
                throw newNotABeanClassException(targetClass);
            }

            // No METADATA_LOCK here (see its javadoc): the scan reads published immutable maps and the cache
            // write tolerates a lost or duplicated insert.
            //
            // Scan the FIELD map, not the getter map. Scanning the getters meant an alias could only ever
            // resolve for a property that happens to have one, so a property backed solely by a public
            // field (`public String user_name;`) matched its exact spelling and nothing else - while the
            // sibling getPropGetter/getPropSetter resolved aliases for their own maps. The old loop also
            // stopped at the first *getter* whose name matched even when that name had no field, so a
            // later, field-backed match was never reached.
            field = resolveAlias(targetClass, propName, getPropFields(targetClass));

            // the normalized candidate is computed WITHOUT touching the name pools.
            // normalizePropName memoizes every input into formalizedPropNamePool, camelCasePropNamePool and
            // NameUtil's process-global pool, and on this path the input is an unknown caller-supplied
            // spelling (a foreign map key, a JSON field the bean lacks, a DataSet column). A stream of such
            // misses filled the bounded pools with junk for the JVM's lifetime and every later legitimate name
            // was refused. A HIT is still memoized by the recursive call (cachePropLookup, per class, capped);
            // a miss now leaves no trace in any global pool.
            if (field == null) {
                final String normalized = normalizePropNameUncached(propName);

                if (!propName.equalsIgnoreCase(normalized)) {
                    field = getPropField(targetClass, normalized);
                }
            }

            // Cache the outcome - hit or miss - so the same spelling is not re-scanned next time. Both
            // go through cachePropLookup: the key is the caller's spelling, which is unbounded either way.
            if (field == null) {
                field = ClassUtil.SENTINEL_FIELD;
            }

            //    ClassUtil.setAccessibleQuietly(field, true);
            cachePropLookup(propFieldMap, propName, field);
        }

        return (field == ClassUtil.SENTINEL_FIELD) ? null : field;
    }

    /**
     * Returns an immutable map of the backing fields for all bean properties of the specified class,
     * keyed by property name.
     *
     * <p>Only properties that have a corresponding declared field in the class hierarchy are included.
     * Properties backed solely by getter/setter methods without a matching field are not included.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableMap<String, Field> fields = Beans.getPropFields(User.class);
     * fields.containsKey("name");    // returns true
     * fields.get("name").getType();  // returns class java.lang.String
     * fields.get("nonExistent");     // returns null
     * }</pre>
     *
     * @param targetClass the class whose property fields are to be retrieved; must not be {@code null}.
     * @return an immutable map of property name to backing {@link Field} for the specified class; empty for
     *         {@link Throwable} subclasses, never {@code null}.
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}.
     */
    public static ImmutableMap<String, Field> getPropFields(final Class<?> targetClass) throws IllegalArgumentException {
        ImmutableMap<String, Field> getterMethodList = beanDeclaredPropFieldPool.get(targetClass);

        while (getterMethodList == null) { // `while`: see getPropNameList(Class)
            Beans.loadPropGetSetMethodList(targetClass);
            getterMethodList = beanDeclaredPropFieldPool.get(targetClass);
        }

        return getterMethodList;
    }

    /**
     * Returns the property get method available on the specified {@code targetClass}, including inherited methods,
     * with the specified property name {@code propName}.
     * {@code null} is returned if no matching method is found and {@code targetClass} is a bean class.
     *
     * <p>Call {@link #registerXmlBindingClass(Class)} first to retrieve the property
     * getter/setter method for a class/bean generated according to the JAXB specification.</p>
     *
     * <p>This lookup does not walk nested paths. A dotted spelling such as {@code "Team.name"} is read as the
     * class-qualified alias of {@code name} only when its leading segment does not also name a property of
     * {@code targetClass} whose type - or, for a {@code Collection}, whose element type - is a bean class on which
     * the remainder resolves; otherwise it is a nested path and {@code null} is returned. So for a class {@code Team}
     * with a {@code List<Member>} property {@code team}, both {@code "team.name"} and {@code "Team.name"} give
     * {@code null}, not Team's own get method.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Beans.getPropGetter(User.class, "name").getName();  // returns "getName"
     * Beans.getPropGetter(User.class, "NAME").getName();  // returns "getName" (case-insensitive)
     * Beans.getPropGetter(User.class, "nonExistent");     // returns null (User is a bean class)
     * }</pre>
     *
     * @param targetClass the class from which the property get method is to be retrieved; must not be {@code null}.
     * @param propName the name of the property whose get method is to be retrieved. Exact declared names may exceed
     *        128 characters; the limit applies to fuzzy alias matching and caching caller-supplied spellings.
     * @return the property get method available on the specified class, or {@code null} if no matching method
     *         is found and the class is a bean class.
     * @throws IllegalArgumentException if {@code targetClass} or {@code propName} is {@code null}, or if no matching method is found and the
     *         specified class is not a bean class.
     */
    @MayReturnNull
    @SuppressWarnings("deprecation")
    public static Method getPropGetter(final Class<?> targetClass, final String propName) throws IllegalArgumentException {
        N.checkArgNotNull(propName, cs.propName);

        Map<String, Method> propGetMethodMap = beanPropGetMethodPool.get(targetClass);

        while (propGetMethodMap == null) { // `while`: see getPropNameList(Class)
            Beans.loadPropGetSetMethodList(targetClass);
            propGetMethodMap = beanPropGetMethodPool.get(targetClass);
        }

        Method method = propGetMethodMap.get(propName);

        if (method == null) {
            if (!Beans.isBeanClass(targetClass)) {
                throw newNotABeanClassException(targetClass);
            }

            // No METADATA_LOCK here - see getPropField(Class, String).
            method = resolveAlias(targetClass, propName, getPropGetters(targetClass));

            // no name-pool writes on the miss path - see getPropField(Class, String).
            if (method == null) {
                final String normalized = normalizePropNameUncached(propName);

                if (!propName.equalsIgnoreCase(normalized)) {
                    method = getPropGetter(targetClass, normalized);
                }
            }

            // Cache the outcome - hit or miss - so the same spelling is not re-scanned next time. Both
            // go through cachePropLookup: the key is the caller's spelling, which is unbounded either way.
            if (method == null) {
                method = ClassUtil.SENTINEL_METHOD;
            }

            cachePropLookup(propGetMethodMap, propName, method);
        }

        return (method == ClassUtil.SENTINEL_METHOD) ? null : method;
    }

    /**
     * Retrieves an immutable map of property get methods for the specified class.
     *
     * <p>Call {@link #registerXmlBindingClass(Class)} first to retrieve the property
     * getter/setter method for a class/bean generated according to the JAXB specification.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableMap<String, Method> getters = Beans.getPropGetters(User.class);
     * getters.get("name").getName();  // returns "getName"
     * getters.containsKey("age");     // returns true
     * getters.get("nonExistent");     // returns null
     * }</pre>
     *
     * @param targetClass the class from which the property getter methods are to be retrieved; must not be {@code null}.
     * @return an immutable map of property name to getter {@link Method} for the specified class; empty for
     *         {@link Throwable} subclasses, never {@code null}.
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}.
     */
    public static ImmutableMap<String, Method> getPropGetters(final Class<?> targetClass) throws IllegalArgumentException {
        ImmutableMap<String, Method> getterMethodList = beanDeclaredPropGetMethodPool.get(targetClass);

        while (getterMethodList == null) { // `while`: see getPropNameList(Class)
            Beans.loadPropGetSetMethodList(targetClass);
            getterMethodList = beanDeclaredPropGetMethodPool.get(targetClass);
        }

        return getterMethodList;
    }

    /**
     * Returns the property set method available on the specified {@code targetClass}, including inherited methods,
     * with the specified property name {@code propName}.
     * {@code null} is returned if no matching method is found and {@code targetClass} is a bean class.
     *
     * <p>Call {@link #registerXmlBindingClass(Class)} first to retrieve the property
     * getter/setter method for a class/bean generated according to the JAXB specification.</p>
     *
     * <p>A bean's <i>builder</i> class is accepted too, although it is not a bean class in its own right:
     * introspecting a bean that has a builder also publishes that builder's fluent one-argument setters, and
     * this method resolves them, with the same tolerant name matching. For a property of the bean that the
     * builder does not expose it returns {@code null}, exactly as it does for an unknown property of a bean
     * class. It is the bean's introspection that makes the builder recognisable here, so a builder class
     * looked up before its bean has ever been introspected is still rejected.</p>
     *
     * <p>This lookup does not walk nested paths. A dotted spelling such as {@code "Team.name"} is read as the
     * class-qualified alias of {@code name} only when its leading segment does not also name a property of
     * {@code targetClass} whose type - or, for a {@code Collection}, whose element type - is a bean class on which
     * the remainder resolves; otherwise it is a nested path and {@code null} is returned. So for a class {@code Team}
     * with a {@code List<Member>} property {@code team}, both {@code "team.name"} and {@code "Team.name"} give
     * {@code null}, not Team's own set method.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Beans.getPropSetter(User.class, "name").getName();  // returns "setName"
     * Beans.getPropSetter(User.class, "NAME").getName();  // returns "setName" (case-insensitive)
     * Beans.getPropSetter(User.class, "nonExistent");     // returns null (User is a bean class)
     * }</pre>
     *
     * @param targetClass the class from which the property set method is to be retrieved; must not be {@code null}.
     * @param propName the name of the property whose set method is to be retrieved. Exact declared names may exceed
     *        128 characters; the limit applies to fuzzy alias matching and caching caller-supplied spellings.
     * @return the property set method available on the specified class, or {@code null} if no matching method
     *         is found and the class is a bean class, or the builder class of an already-introspected one.
     * @throws IllegalArgumentException if {@code targetClass} or {@code propName} is {@code null}, or if no matching method is found and the
     *         specified class is neither a bean class nor the builder class of an already-introspected one.
     */
    @MayReturnNull
    @SuppressWarnings("deprecation")
    public static Method getPropSetter(final Class<?> targetClass, final String propName) throws IllegalArgumentException {
        N.checkArgNotNull(propName, cs.propName);

        Map<String, Method> propSetMethodMap = beanPropSetMethodPool.get(targetClass);

        if (propSetMethodMap == null) {
            loadBuilderSettersThroughOwner(targetClass); // see getPropSetters(Class)
            propSetMethodMap = beanPropSetMethodPool.get(targetClass);
        }

        while (propSetMethodMap == null) { // `while`: see getPropNameList(Class)
            Beans.loadPropGetSetMethodList(targetClass);
            propSetMethodMap = beanPropSetMethodPool.get(targetClass);
        }

        Method method = propSetMethodMap.get(propName);

        if (method == null) {
            // A published builder class is not a bean class in its own right - no getters, no public fields -
            // yet publishPropAccessors fills its setter pools while introspecting the bean it builds, and
            // ParserUtil drives the builder through this method for every property of that bean, including the
            // ones the builder does not expose. builderOwnerMap names exactly those classes, so a class that
            // genuinely has no property model is still rejected.
            if (!Beans.isBeanClass(targetClass) && builderOwnerMap.get(targetClass) == null) {
                throw newNotABeanClassException(targetClass);
            }

            // No METADATA_LOCK here - see getPropField(Class, String).
            method = resolveAlias(targetClass, propName, getPropSetters(targetClass));

            // no name-pool writes on the miss path - see getPropField(Class, String).
            if (method == null) {
                final String normalized = normalizePropNameUncached(propName);

                if (!propName.equalsIgnoreCase(normalized)) {
                    method = getPropSetter(targetClass, normalized);
                }
            }

            // Cache the outcome - hit or miss - so the same spelling is not re-scanned next time. Both
            // go through cachePropLookup: the key is the caller's spelling, which is unbounded either way.
            if (method == null) {
                method = ClassUtil.SENTINEL_METHOD;
            }

            cachePropLookup(propSetMethodMap, propName, method);
        }

        return (method == ClassUtil.SENTINEL_METHOD) ? null : method;
    }

    /**
     * Retrieves an immutable map of property set methods for the specified class.
     *
     * <p>Call {@link #registerXmlBindingClass(Class)} first to retrieve the property
     * getter/setter method for a class/bean generated according to the JAXB specification.</p>
     *
     * <p>A bean's <i>builder</i> class is accepted too: introspecting a bean that has a builder also publishes
     * that builder's fluent one-argument setters under this pool. That model is re-derived through the bean the
     * builder builds, so once the bean has been introspected the answer no longer depends on which of the two
     * classes was introspected first, nor on whether a registration has invalidated it in between. A builder
     * class whose bean has never been introspected has no such model at all: a standalone scan of a canonical
     * builder derives no properties, so the map is empty.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableMap<String, Method> setters = Beans.getPropSetters(User.class);
     * setters.get("name").getName();  // returns "setName"
     * setters.containsKey("age");     // returns true
     * setters.get("nonExistent");     // returns null
     * }</pre>
     *
     * @param targetClass the class from which the property setter methods are to be retrieved; must not be {@code null}.
     * @return an immutable map of property name to setter {@link Method} for the specified class; empty for
     *         {@link Throwable} subclasses, never {@code null}.
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}.
     */
    public static ImmutableMap<String, Method> getPropSetters(final Class<?> targetClass) throws IllegalArgumentException {
        ImmutableMap<String, Method> setterMethodList = beanDeclaredPropSetMethodPool.get(targetClass);

        if (setterMethodList == null) {
            loadBuilderSettersThroughOwner(targetClass);
            setterMethodList = beanDeclaredPropSetMethodPool.get(targetClass);
        }

        while (setterMethodList == null) { // `while`: see getPropNameList(Class)
            Beans.loadPropGetSetMethodList(targetClass);
            setterMethodList = beanDeclaredPropSetMethodPool.get(targetClass);
        }

        return setterMethodList;
    }

    /**
     * Republishes a builder class's setter model by introspecting the bean it builds, when that model is missing
     * - which is the state {@link #invalidateBeanMetadata(Class)} leaves behind for the builder of a bean a
     * registration touched.
     *
     * <p>Only the owning bean can derive it: a canonical builder has private fields and fluent one-argument
     * methods, so a standalone scan of it derives no properties at all and would publish an empty setter model
     * that then answers every later lookup. This is deliberately attempted once, and the callers fall through to
     * their own re-derivation loop afterwards, so termination never depends on the owner actually republishing
     * anything - it does not when the builder was invalidated in its own right, with the bean still
     * introspected.</p>
     *
     * @param targetClass the class being looked up, which may or may not be a known builder class
     */
    private static void loadBuilderSettersThroughOwner(final Class<?> targetClass) {
        final Class<?> ownerBeanClass = builderOwnerMap.get(targetClass);

        if (ownerBeanClass != null && !ownerBeanClass.equals(targetClass)) {
            loadPropGetSetMethodList(ownerBeanClass);
        }
    }

    /**
     * Returns the value of the specified property by invoking the given getter method on the provided bean.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 25);
     * Method getName = User.class.getMethod("getName");
     * Beans.getPropValue(user, getName);   // returns "John" (same as user.getName())
     *
     * Method getAge = User.class.getMethod("getAge");
     * int age = Beans.getPropValue(user, getAge);   // returns 25
     * }</pre>
     *
     * @param <T> the type of the property value.
     * @param bean the object from which the property value is to be retrieved.
     * @param propGetMethod the getter method to invoke on the bean.
     * @return the value returned by the getter method; may be {@code null}.
     * @throws IllegalArgumentException if {@code propGetMethod} is {@code null}, an instance method receives an
     *         incompatible {@code bean}, or the method requires arguments.
     * @throws NullPointerException if {@code bean} is {@code null} and {@code propGetMethod} is an instance method.
     * @throws RuntimeException if access to the getter is denied or the invoked getter throws an exception.
     */
    @SuppressWarnings("unchecked")
    @MayReturnNull
    public static <T> T getPropValue(final Object bean, final Method propGetMethod) throws IllegalArgumentException, NullPointerException, RuntimeException {
        N.checkArgNotNull(propGetMethod, cs.propGetMethod);

        try {
            return (T) propGetMethod.invoke(bean);
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw ExceptionUtil.toRuntimeException(e, true);
        }
    }

    /**
     * Returns the value of the specified property by invoking the getter method associated
     * with the given property name on the provided bean.
     *
     * <p>This is a convenience overload equivalent to
     * {@link #getPropValue(Object, String, boolean) getPropValue(bean, propName, false)},
     * which throws {@link IllegalArgumentException} if the property is not found.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 25);
     * String name = Beans.getPropValue(user, "name");  // returns "John"
     * Integer age = Beans.getPropValue(user, "age");   // returns 25
     * Beans.getPropValue(user, "nonExistent");         // throws IllegalArgumentException
     * }</pre>
     *
     * @param <T> the type of the property value.
     * @param bean the object from which the property value is to be retrieved; must not be {@code null}.
     * @param propName the name of the property whose value is to be retrieved.
     * @return the value of the specified property; may be {@code null}.
     * @throws IllegalArgumentException if {@code bean} or {@code propName} is {@code null}, or if no property with the given name is found,
     *         or if the class of {@code bean} is not a bean class.
     * @see #getPropValue(Object, Method)
     * @see #getPropValue(Object, String, boolean)
     */
    @MayReturnNull
    public static <T> T getPropValue(final Object bean, final String propName) throws IllegalArgumentException {
        return getPropValue(bean, propName, false);
    }

    /**
     * The {@link BeanInfo#getPropInfoChain(String)} of a dotted {@code propName} when it can be walked on a bean
     * instance: at least two segments, none but the last a {@code Collection}-typed property (the chain resolves
     * such a segment through its element type, which cannot be read from the collection itself - that path stays
     * "not found", as the getter walk always answered); otherwise {@code null}. The fallback of
     * {@link #getPropValue(Object, String, boolean)} and {@link #getPropValueIfPresent(Object, String)} for a path
     * the getter walk cannot resolve, typically one through a property backed only by a public field.
     *
     * @param beanInfo the bean the path is resolved against
     * @param propName the caller-supplied, possibly dotted, name
     * @return the walkable chain, or {@code null}
     */
    private static List<PropInfo> nestedPropInfoChain(final BeanInfo beanInfo, final String propName) {
        if (propName.indexOf(SK._PERIOD) < 0) {
            return null;
        }

        final List<PropInfo> chain = beanInfo.getPropInfoChain(propName);

        if (chain.size() < 2) {
            return null;
        }

        for (int i = 0, last = chain.size() - 1; i < last; i++) {
            if (chain.get(i).type.isCollection()) {
                return null;
            }
        }

        return chain;
    }

    /**
     * Resolves a dot-separated property path (e.g. {@code "address.city"}) to the chain of getters that walks
     * it, memoized per class and per caller-supplied spelling.
     *
     * <p>Only reached for a name {@code BeanInfo} could not resolve as a single property. Each segment is
     * resolved against the <i>declared</i> return type of the previous one, so the chain is a function of the
     * bean class rather than of the data. An unresolvable path - a non-bean intermediate, or a segment with no
     * getter - yields an empty chain rather than an exception, leaving each caller free to decide whether that
     * is "not found and ignored" or an error.</p>
     *
     * <p>{@link #getPropValue(Object, String, boolean)} and {@link #getPropValueIfPresent(Object, String)} used
     * to carry a verbatim copy of this each; the two are the only callers and must stay in agreement about
     * which paths resolve.</p>
     *
     * @param targetClass the bean class the path starts from
     * @param propName the caller-supplied, possibly dot-separated property name
     * @return the getters to invoke in order, or an empty list if the path does not resolve; never {@code null}
     */
    private static List<Method> resolveInlinePropGetMethods(final Class<?> targetClass, final String propName) {
        if (propName.indexOf(SK._PERIOD) < 0) {
            return N.emptyList();
        }

        final Map<String, List<Method>> inlinePropGetMethodMap = beanInlinePropGetMethodPool.computeIfAbsent(targetClass,
                k -> new ConcurrentCacheMap<>(N.max(16, getPropNameList(k).size())));
        List<Method> inlinePropGetMethodQueue = inlinePropGetMethodMap.get(propName);

        if (inlinePropGetMethodQueue == null) {
            final String[] strs = PROP_NAME_SPLITTER.splitToArray(propName);

            if (strs.length <= 1) {
                inlinePropGetMethodQueue = N.emptyList();
            } else {
                final List<Method> resolved = new ArrayList<>(strs.length);
                Class<?> currentClass = targetClass;

                for (final String str : strs) {
                    // A non-bean intermediate type can't be navigated further: stop here (path unresolvable)
                    // rather than letting getPropGetter throw for a non-bean class.
                    if (!isBeanClass(currentClass)) {
                        resolved.clear();

                        break;
                    }

                    final Method method = getPropGetter(currentClass, str);

                    if (method == null) {
                        resolved.clear();

                        break;
                    }

                    resolved.add(method);

                    currentClass = method.getReturnType();
                }

                inlinePropGetMethodQueue = resolved.isEmpty() ? N.emptyList() : ImmutableList.wrap(resolved);
            }

            // Capped for the same reason the accessor caches are (see cachePropLookup): this branch is
            // reached only for names BeanInfo could not resolve, so the key is an unresolved, caller-supplied
            // name and an empty queue - a miss - is the common entry. Skipping the insert only costs a
            // re-split on the next lookup.
            cachePropLookup(inlinePropGetMethodMap, propName, inlinePropGetMethodQueue);
        }

        return inlinePropGetMethodQueue;
    }

    /**
     * Returns the value of the specified property by invoking the getter method associated with the given property name on the provided bean.
     * If the property cannot be found and ignoreUnmatchedProperty is {@code true}, it returns {@code null}.
     *
     * <p>This method also supports nested properties using dot notation. A dotted name is walked through the
     * properties {@link BeanInfo#getPropInfoChain(String)} resolves - the same chain {@code mapToBean} writes
     * through - so a segment backed only by a public field is read as well (a {@code Collection}-typed
     * intermediate segment cannot be walked and the path is "not found").</p>
     *
     * <p>For nested paths, if any segment (intermediate or leaf) evaluates to {@code null}, this method returns
     * {@link N#defaultValueOf(Class)} for the leaf property's type ({@code 0} for primitive numeric types,
     * {@code false} for {@code boolean}, {@code '\0'} for {@code char}, the empty instance for JDK {@code Optional*},
     * {@code u.Optional*}, and {@link com.landawn.abacus.util.u.Nullable}, and {@code null} for other reference types).
     * That keeps a primitive-typed leaf assignable without unboxing a {@code null}, but it means the result cannot be
     * told apart from a property that genuinely holds the default: use {@link #getPropValueIfPresent(Object, String)},
     * which returns {@link com.landawn.abacus.util.u.Nullable#empty()} for an unreachable path and
     * {@code Nullable.of(null)} for a reachable {@code null} leaf, when that distinction matters.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Order order = new Order();
     * order.setAddress(new Address("NYC"));
     *
     * // Simple property
     * Beans.getPropValue(order, "id", false);            // returns null (id not set)
     *
     * // Nested property via dot notation
     * Beans.getPropValue(order, "address.city", false);  // returns "NYC"
     *
     * // Unreachable nested path (address is null) -> the leaf type's default, here null for String
     * Beans.getPropValue(new Order(), "address.city", false);   // returns null
     *
     * // Non-existent property with ignore flag
     * Beans.getPropValue(order, "unknown", true);   // returns null
     * Beans.getPropValue(order, "unknown", false);  // throws IllegalArgumentException
     * }</pre>
     *
     * @param <T> the type of the property value.
     * @param bean the object from which the property value is to be retrieved; must not be {@code null}.
     * @param propName the name of the property whose value is to be retrieved; supports dot notation for nested properties.
     * @param ignoreUnmatchedProperty if {@code true}, returns {@code null} when the property is not found;
     *        if {@code false}, throws {@link IllegalArgumentException}.
     * @return the value of the specified property, or {@code null} if the property is not found and
     *         {@code ignoreUnmatchedProperty} is {@code true}.
     * @throws IllegalArgumentException if {@code bean} or {@code propName} is {@code null}, or if the specified property cannot be found and
     *         {@code ignoreUnmatchedProperty} is {@code false},
     *         or if the class of {@code bean} is not a bean class.
     */
    @MayReturnNull
    public static <T> T getPropValue(final Object bean, final String propName, final boolean ignoreUnmatchedProperty) throws IllegalArgumentException {
        N.checkArgNotNull(bean, cs.bean);

        final Class<?> cls = bean.getClass();
        final BeanInfo beanInfo = checkedBeanInfo(cls);
        final ParserUtil.PropInfo propInfo = beanInfo.getPropInfo(propName);

        if (propInfo != null) {
            return propInfo.getPropValue(bean);
        }

        // Resolve via BeanInfo.getPropInfoChain first so field-only properties, @Column/@JsonXmlField
        // aliases, and generic nested types are never shadowed by fuzzy getter-only matches.
        final List<PropInfo> chain = nestedPropInfoChain(beanInfo, propName);

        if (chain != null) {
            Object propBean = bean;

            for (final PropInfo info : chain) {
                propBean = info.getPropValue(propBean);

                if (propBean == null) {
                    // Owner decision 2026-11-28 (do not change): a null at ANY segment, the leaf included, returns the leaf type's
                    // default (Optional.empty() for an Optional leaf); returning null for a null leaf was tried and rolled back.
                    return (T) N.defaultValueOf(chain.get(chain.size() - 1).clazz);
                }
            }

            return (T) propBean;
        }

        final List<Method> inlinePropGetMethodQueue = resolveInlinePropGetMethods(cls, propName);

        if (inlinePropGetMethodQueue.size() == 0) {
            if (ignoreUnmatchedProperty) {
                return null;
            }
            throw new IllegalArgumentException(
                    "No property method found with property name: " + propName + " in class " + ClassUtil.getCanonicalClassName(cls));
        }
        final int len = inlinePropGetMethodQueue.size();
        Object propBean = bean;

        for (final Method method : inlinePropGetMethodQueue) {
            propBean = getPropValue(propBean, method);

            if (propBean == null) {
                // Deliberate, and locked by NTest.testPropGetSetValue_2: an unreachable nested path reads as
                // the leaf type's default so that a primitive-typed leaf can still be assigned without
                // unboxing a null. Callers that must tell "unreachable" from "present and null" use
                // getPropValueIfPresent(Object, String).
                // Owner decision 2026-11-28 (do not change): also for a null leaf (see the chain loop above).
                return (T) N.defaultValueOf(inlinePropGetMethodQueue.get(len - 1).getReturnType());
            }
        }

        return (T) propBean;
    }

    /**
     * Returns the value of the specified property wrapped in a {@link Nullable}, distinguishing
     * "property present (value may be {@code null})" from "property absent / unreachable".
     *
     * <p>Unlike {@link #getPropValue(Object, String, boolean)} — which (with {@code ignoreUnmatchedProperty=true})
     * returns {@code null} both for a genuinely {@code null} value and for an unmatched property, and returns
     * the leaf type's default value when any segment of a nested path (intermediate or leaf) is {@code null} — this method returns:</p>
     * <ul>
     *   <li>{@code Nullable.of(value)} when the property is found (the wrapped value may itself be {@code null});</li>
     *   <li>{@code Nullable.empty()} when no property/path matches {@code propName}, or when a nested
     *       intermediate along a dotted path is {@code null} (so the leaf is unreachable).</li>
     * </ul>
     *
     * <p>Dot notation is supported for nested properties (e.g. {@code "address.city"}), walked through the
     * properties {@link BeanInfo#getPropInfoChain(String)} resolves, so a segment backed only by a public field
     * is read as well. A {@code null} value
     * at the final (leaf) segment is reported as present ({@code Nullable.of(null)}); a {@code null} at any
     * intermediate segment is reported as absent ({@code Nullable.empty()}).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Order order = new Order();                            // id == null, address == null
     *
     * Beans.getPropValueIfPresent(order, "id");            // Nullable.of(null)  -> present, value null
     * Beans.getPropValueIfPresent(order, "unknown");       // Nullable.empty()   -> no such property
     * Beans.getPropValueIfPresent(order, "address.city");  // Nullable.empty()   -> address is null (unreachable)
     *
     * order.setAddress(new Address("NYC"));
     * Beans.getPropValueIfPresent(order, "address.city"); // Nullable.of("NYC")
     * }</pre>
     *
     * @param <T> the type of the property value.
     * @param bean the object from which the property value is to be retrieved; must not be {@code null}.
     * @param propName the property name; supports dot notation for nested properties.
     * @return a {@link Nullable} holding the property value if present, or {@link Nullable#empty()} if the
     *         property is not found or a nested intermediate is {@code null}; never {@code null}.
     * @see #getPropValue(Object, String, boolean)
     * @throws IllegalArgumentException if {@code bean} or {@code propName} is {@code null},
     *         or if the class of {@code bean} is not a bean class.
     */
    @SuppressWarnings("unchecked")
    public static <T> Nullable<T> getPropValueIfPresent(final Object bean, final String propName) throws IllegalArgumentException {
        N.checkArgNotNull(bean, cs.bean);

        final Class<?> cls = bean.getClass();
        final BeanInfo beanInfo = checkedBeanInfo(cls);
        final ParserUtil.PropInfo propInfo = beanInfo.getPropInfo(propName);

        if (propInfo != null) {
            return Nullable.of((T) propInfo.getPropValue(bean));
        }

        // Resolve via BeanInfo.getPropInfoChain first so field-only properties, @Column/@JsonXmlField
        // aliases, and generic nested types are never shadowed by fuzzy getter-only matches.
        final List<PropInfo> chain = nestedPropInfoChain(beanInfo, propName);

        if (chain != null) {
            Object propBean = bean;

            for (int i = 0, n = chain.size(); i < n; i++) {
                propBean = chain.get(i).getPropValue(propBean);

                if (propBean == null) {
                    return i == n - 1 ? Nullable.of((T) null) : Nullable.empty();
                }
            }

            return Nullable.of((T) propBean);
        }

        final List<Method> inlinePropGetMethodQueue = resolveInlinePropGetMethods(cls, propName);

        final int len = inlinePropGetMethodQueue.size();

        if (len == 0) {
            return Nullable.empty();
        }

        Object propBean = bean;

        for (int i = 0; i < len; i++) {
            propBean = getPropValue(propBean, inlinePropGetMethodQueue.get(i));

            if (propBean == null) {
                // null at the leaf segment => present-but-null; null at an intermediate => unreachable.
                return i == len - 1 ? Nullable.of((T) null) : Nullable.empty();
            }
        }

        return Nullable.of((T) propBean);
    }

    /**
     * Sets the specified property value on the given bean by invoking the provided setter method.
     * If the property value is {@code null}, it sets the default value of the parameter type.
     * If the initial attempt to set the property value fails, it tries to convert the property value to the appropriate type and set it again.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User();
     * Method setName = User.class.getMethod("setName", String.class);
     * Beans.setPropValue(user, setName, "John");   // user is updated with name "John"
     *
     * // null value on a primitive setter applies the type default (0 for int)
     * Method setAge = User.class.getMethod("setAge", int.class);
     * Beans.setPropValue(user, setAge, null);      // user is updated with age 0
     * }</pre>
     *
     * <p>If the setter rejects {@code propValue} outright, the value is converted to the setter's own parameter
     * type (or, when {@code propSetMethod} is the bean property's setter, to that property's declared type) and
     * the setter is retried. This works for any one-argument setter, including a setter-only method and a
     * builder's setter. That conversion is performed by {@link N#convert(Object, Type)} and can
     * itself fail, so this method may also propagate whatever that throws - typically
     * {@link IllegalArgumentException} or {@link com.landawn.abacus.exception.ParsingException} - rather than a
     * wrapped reflection exception.</p>
     *
     * <p>An inherited generic setter (declared with a type-variable or generic-array parameter, such as
     * {@code setValue(T)} in {@code class IntBox extends Box<Integer>}) erases to a supertype that accepts almost any
     * value. When {@code propSetMethod} is the bean property's setter and {@code propValue} is not an instance of the
     * property's resolved type, the value is converted to that type before the call even though the erased parameter
     * would accept it (so {@code "42"} is stored as {@code 42}, and {@code "abc"} fails the conversion instead of being
     * stored as a {@code String}). The resolved type is the property's Java type as the bean metadata defines it: a
     * {@code @Type} override, else a {@code @JsonXmlField(type = ...)} override, else the generic binding. If such an
     * annotation declares a type that contradicts the generic binding ({@code type = "String"} on {@code Box<Integer>}'s
     * value), the value is converted to and stored as the annotated type, exactly as JSON/XML deserialization and
     * {@code PropInfo.setPropValue} store it. When {@code @Type} and {@code @JsonXmlField(type)} disagree, {@code @Type}
     * wins: the {@code @JsonXmlField} type only describes the JSON/XML text.</p>
     *
     * @param bean the object on which the property value is to be set.
     * @param propSetMethod the setter method to be invoked on the bean.
     * @param propValue the value to be set; if {@code null}, the type's default value is used instead.
     * @return the actual value that was passed to the setter (after any type conversion); may be {@code null}
     *         when {@code propValue} is {@code null} and the resolved parameter/property type has a {@code null}
     *         default value (ordinary reference types default to {@code null}, whereas {@code Optional} and
     *         {@link com.landawn.abacus.util.u.Nullable} types default to their empty instance).
     * @throws IllegalArgumentException if {@code propSetMethod} is {@code null}, has the wrong parameter count,
     *         {@code bean} is not an instance of {@code propSetMethod}'s declaring class, or {@code propValue} cannot be converted to the property's type.
     * @throws NullPointerException if {@code bean} is {@code null} and {@code propSetMethod} is an instance method.
     * @throws RuntimeException wrapping {@link IllegalAccessException} or {@link InvocationTargetException}
     *         if the setter is inaccessible or itself throws; these are propagated immediately, without the
     *         type-converting retry (that retry only applies when the setter rejects the value's type). If the
     *         setter itself throws on the retry, with the converted value, that failure is what propagates.
     */
    @MayReturnNull
    public static Object setPropValue(final Object bean, final Method propSetMethod, Object propValue)
            throws IllegalArgumentException, NullPointerException, RuntimeException {
        N.checkArgNotNull(propSetMethod, cs.propSetMethod);

        // getParameterCount() instead of getParameterTypes(): the latter clones the array on every call, and the
        // common non-null path never needs it.
        if (propValue == null) {
            if (propSetMethod.getParameterCount() == 1) {
                propValue = defaultMethodArgument(bean, propSetMethod);
            }

            return invokeConvertedMethodArgument(bean, propSetMethod, propValue);
        }

        if (requiresArgumentConversion(bean, propSetMethod, propValue)) {
            // A provably incompatible argument cannot enter the setter. Convert it before reflection allocates an
            // argument-mismatch exception, while leaving invalid receivers, access failures and static initialization
            // on their original invocation path.
            return invokeConvertedMethodArgument(bean, propSetMethod, convertMethodArgument(bean, propSetMethod, propValue));
        }

        return invokeOriginalMethodArgument(bean, propSetMethod, propValue);
    }

    private static Object invokeOriginalMethodArgument(final Object bean, final Method method, final Object value) {
        try {
            method.invoke(bean, value);
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw ExceptionUtil.toRuntimeException(e, true);
        } catch (final IllegalArgumentException e) {
            return retryConvertedSetter(bean, method, value, e);
        }

        return value;
    }

    private static Object invokeConvertedMethodArgument(final Object bean, final Method method, final Object value) {
        try {
            method.invoke(bean, value);
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw ExceptionUtil.toRuntimeException(e, true);
        }

        return value;
    }

    private static Object retryConvertedSetter(final Object bean, final Method method, final Object value, final IllegalArgumentException failure) {
        if (logger.isDebugEnabled()) {
            logger.debug("Failed to set value for field by method: {} in class: {} with value type {}; will retry after type conversion", method.getName(),
                    method.getDeclaringClass().getName(), value.getClass().getName());
        }

        if (method.getParameterCount() != 1 || (!Modifier.isStatic(method.getModifiers()) && !method.getDeclaringClass().isInstance(bean))) {
            throw failure;
        }

        // Report the setter's own failure after conversion, not the original argument mismatch.
        return invokeConvertedMethodArgument(bean, method, convertMethodArgument(bean, method, value));
    }

    private static Object convertMethodArgument(final Object bean, final Method method, final Object value) {
        // Refine the setter's own parameter type only when this very method is the property's setter.
        // Setter-only methods, builder instances and alternate overloads keep their declared conversion type.
        final PropInfo propInfo = bean != null && isBeanClass(bean.getClass())
                ? ParserUtil.getBeanInfo(bean.getClass()).getPropInfo(getPropNameByMethod(method))
                : null;
        // Review 2026-11-28 (owner decision): the property's Java type (@Type first), which the requiresArgumentConversion
        // guard tested with propInfo.clazz - not jsonXmlType, the JSON/XML text type when @Type and @JsonXmlField disagree.
        final Type<?> targetType = propInfo != null && method.equals(propInfo.setMethod) ? propInfo.type : Type.of(genericParameterTypeOrRaw(method));

        return N.convert(value, targetType);
    }

    /**
     * The setter's generic parameter type, or its raw parameter class when the generic signature names a class that is
     * not present at runtime (or is malformed): the raw class is all {@link Method#invoke} checks anyway.
     */
    private static java.lang.reflect.Type genericParameterTypeOrRaw(final Method method) {
        try {
            return method.getGenericParameterTypes()[0];
        } catch (final TypeNotPresentException | java.lang.reflect.MalformedParameterizedTypeException | java.lang.reflect.GenericSignatureFormatError e) {
            return method.getParameterTypes()[0];
        }
    }

    private static SetterParamMeta singleParameterMeta(final Method method) {
        final Map<Method, SetterParamMeta> parameterTypes = methodParameterTypePool.computeIfAbsent(method.getDeclaringClass(),
                k -> new ConcurrentCacheMap<>(16));
        // Review 2026-11-28: only a type variable (T) or a generic array (T[]) erases to a supertype of the property type.
        // A ParameterizedType (List<String>) erases to its own raw class, so treating it as generic only added a bean-info
        // lookup to every setPropValue(bean, Method, value) call (~2x slower) for a branch that could never apply.
        return parameterTypes.computeIfAbsent(method, k -> {
            // A generic signature naming a class absent at runtime reads as its raw class (no generic parameter), so a call
            // Method.invoke would accept does not fail with TypeNotPresentException here (review 2026-11-28).
            final java.lang.reflect.Type genericParameterType = genericParameterTypeOrRaw(k);

            return new SetterParamMeta(k.getParameterTypes()[0],
                    genericParameterType instanceof java.lang.reflect.TypeVariable<?> || genericParameterType instanceof java.lang.reflect.GenericArrayType);
        });
    }

    private static Object defaultMethodArgument(final Object bean, final Method method) {
        final SetterParamMeta meta = singleParameterMeta(method);

        // Inherited generic setters erase T to Object; consult PropInfo.type when generic so Optional/Nullable/@Type
        // properties receive their true default rather than N.defaultValueOf(Object.class) == null.
        if (meta.hasGenericParam() && !Modifier.isStatic(method.getModifiers()) && bean != null && method.getDeclaringClass().isInstance(bean)
                && isBeanClass(bean.getClass())) {
            final PropInfo propInfo = ParserUtil.getBeanInfo(bean.getClass()).getPropInfo(getPropNameByMethod(method));

            if (propInfo != null && method.equals(propInfo.setMethod)) {
                return propInfo.type.defaultValue();
            }
        }

        return N.defaultValueOf(meta.rawType());
    }

    private static boolean requiresArgumentConversion(final Object bean, final Method method, final Object value) {
        if (method.getParameterCount() != 1 || Modifier.isStatic(method.getModifiers()) || bean == null || !method.getDeclaringClass().isInstance(bean)) {
            return false;
        }

        final SetterParamMeta meta = singleParameterMeta(method);
        final Class<?> parameterType = meta.rawType();

        if (isIncompatibleMethodArgument(parameterType, value)) {
            return method.canAccess(bean);
        }

        if (meta.hasGenericParam() && isBeanClass(bean.getClass())) {
            // Inherited generic setters erase their parameter type (e.g. Object), so convert values that do not match
            // the subtype's resolved property type before Method.invoke stores an unconverted value.
            final PropInfo propInfo = ParserUtil.getBeanInfo(bean.getClass()).getPropInfo(getPropNameByMethod(method));

            return propInfo != null && method.equals(propInfo.setMethod) && propInfo.clazz != parameterType && parameterType.isAssignableFrom(propInfo.clazz)
                    && !propInfo.clazz.isInstance(value) && method.canAccess(bean);
        }

        return false;
    }

    private static boolean isIncompatibleMethodArgument(final Class<?> parameterType, final Object value) {
        if (!parameterType.isPrimitive()) {
            return !parameterType.isInstance(value);
        }

        // Method.invoke permits unboxing followed by widening. Such inputs must retain their original value and
        // must not visit custom conversion code (Character is not a Number, but widens to int/long/float/double).
        if (parameterType == boolean.class) {
            return !(value instanceof Boolean);
        } else if (parameterType == char.class) {
            return !(value instanceof Character);
        } else if (parameterType == byte.class) {
            return !(value instanceof Byte);
        } else if (parameterType == short.class) {
            return !(value instanceof Byte || value instanceof Short);
        } else if (parameterType == int.class) {
            return !(value instanceof Byte || value instanceof Short || value instanceof Character || value instanceof Integer);
        } else if (parameterType == long.class) {
            return !(value instanceof Byte || value instanceof Short || value instanceof Character || value instanceof Integer || value instanceof Long);
        } else if (parameterType == float.class) {
            return !(value instanceof Byte || value instanceof Short || value instanceof Character || value instanceof Integer || value instanceof Long
                    || value instanceof Float);
        } else {
            return !(value instanceof Byte || value instanceof Short || value instanceof Character || value instanceof Integer || value instanceof Long
                    || value instanceof Float || value instanceof Double);
        }
    }

    /**
     * Sets the specified property value on the given bean by invoking the setter method associated with the given property name.
     * If the property value is {@code null}, it sets the default value of the parameter type.
     * If the initial attempt to set the property value fails, it tries to convert the property value to the appropriate type and set it again.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User();
     * Beans.setPropValue(user, "name", "John");    // user is updated with name "John"
     * Beans.setPropValue(user, "age", 25);         // user is updated with age 25
     * Beans.setPropValue(user, "nonExistent", 1);  // throws IllegalArgumentException
     * }</pre>
     *
     * @param bean the object on which the property value is to be set.
     * @param propName the name of the property whose value is to be set.
     * @param propValue the value to set; if {@code null}, the property's type default is used.
     * @throws IllegalArgumentException if {@code bean} or {@code propName} is {@code null}, or if the specified property cannot be found or set,
     *         or if the class of {@code bean} is not a bean class.
     * @throws UnsupportedOperationException if {@code bean} is an instance of a class treated as an immutable bean
     *         (a record, a builder-based class, one with no writable property, or one with no accessible no-arg
     *         constructor), or if {@code propName} is a dot-separated path through a nested immutable bean - the
     *         leaf property's owner or any intermediate bean, including a {@code null} intermediate whose declared
     *         type is an immutable bean (it could not be created and attached); such properties cannot be set in
     *         place - build a new instance instead. Nothing is written when this exception is thrown.
     * @deprecated replaced by {@link ParserUtil.BeanInfo#setPropValue(Object, String, Object)}. The replacement is
     *             not a drop-in for an immutable bean (record, builder-based or setter-less class): it skips the
     *             in-place-writable check this method performs, so instead of this method's clear
     *             {@link UnsupportedOperationException} it fails with an unrelated exception (for example a
     *             {@link ClassCastException}). Build a new instance for such a class.
     */
    @Deprecated
    public static void setPropValue(final Object bean, final String propName, final Object propValue)
            throws IllegalArgumentException, UnsupportedOperationException {
        setPropValue(bean, propName, propValue, false);
    }

    /**
     * Sets the specified property value on the given bean by invoking the setter method associated with the given property name.
     * If the property value is {@code null}, it sets the default value of the parameter type.
     * If the initial attempt to set the property value fails, it tries to convert the property value to the appropriate type and set it again.
     *
     * <p>This method supports nested properties and can handle JAXB-style collection properties.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User();
     * // Set simple property
     * Beans.setPropValue(user, "name", "John", false);            // returns true
     *
     * // Ignore unmatched property
     * Beans.setPropValue(user, "unknown", "value", true);   // returns false (not found, ignored)
     * Beans.setPropValue(user, "unknown", "value", false);  // throws IllegalArgumentException
     * }</pre>
     *
     * @param bean the object on which the property value is to be set.
     * @param propName the name of the property whose value is to be set.
     * @param propValue the value to set; if {@code null}, the property's type default is used.
     * @param ignoreUnmatchedProperty if {@code true}, returns {@code false} when the property is not found
     *        instead of throwing an exception.
     * @return {@code true} if the property value was set successfully, {@code false} if the property
     *         was not found and {@code ignoreUnmatchedProperty} is {@code true}.
     * @throws IllegalArgumentException if {@code bean} or {@code propName} is {@code null}, or if the property cannot be found and
     *         {@code ignoreUnmatchedProperty} is {@code false},
     *         or if the class of {@code bean} is not a bean class.
     * @throws UnsupportedOperationException if {@code bean} is an instance of a class treated as an immutable bean
     *         (a record, a builder-based class, one with no writable property, or one with no accessible no-arg
     *         constructor), or if {@code propName} is a dot-separated path through a nested immutable bean - the
     *         leaf property's owner or any intermediate bean, including a {@code null} intermediate whose declared
     *         type is an immutable bean (it could not be created and attached); such properties cannot be set in
     *         place - build a new instance instead. Nothing is written when this exception is thrown.
     * @deprecated replaced by {@link ParserUtil.BeanInfo#setPropValue(Object, String, Object, boolean)}. The
     *             replacement is not a drop-in for an immutable bean (record, builder-based or setter-less class):
     *             it skips the in-place-writable check this method performs, so instead of this method's clear
     *             {@link UnsupportedOperationException} it fails with an unrelated exception (for example a
     *             {@link ClassCastException}). Build a new instance for such a class.
     */
    @Deprecated
    public static boolean setPropValue(final Object bean, final String propName, final Object propValue, final boolean ignoreUnmatchedProperty)
            throws IllegalArgumentException, UnsupportedOperationException {
        N.checkArgNotNull(bean, cs.bean);

        final BeanInfo beanInfo = ParserUtil.getBeanInfo(bean.getClass());
        checkInPlaceWritable(beanInfo, bean);

        // review 2026-11-26: a dot-separated path into a nested immutable bean throws the UnsupportedOperationException
        // of clearProps / mapToBean(Map, Collection, Class), not IllegalArgumentException "No default constructor".
        if (propName != null && propName.indexOf(SK._PERIOD) >= 0 && beanInfo.getPropInfo(propName) == null) {
            final List<PropInfo> chain = beanInfo.getPropInfoChain(propName);

            if (N.notEmpty(chain)) {
                // Review 2026-11-28: the path's mutability is checked before its leaf is checked for read-only, so a key into an
                // immutable intermediate always reports UnsupportedOperationException, whatever the order of the other keys.
                checkInPlaceDottedPathMutable(bean, beanInfo, propName, chain);

                if (isReadOnlyProp(chain.get(chain.size() - 1))) {
                    if (!ignoreUnmatchedProperty) {
                        throw new IllegalArgumentException(readOnlyPropMessage(propName, beanInfo.clazz));
                    }

                    return false;
                }
            }
        }

        return beanInfo.setPropValue(bean, propName, propValue, ignoreUnmatchedProperty);
    }

    /**
     * Sets the property value returned by invoking the getter method on the provided bean.
     * The returned type of the get method should be {@code Collection} or {@code Map}.
     * The specified property value must be a {@code Collection} when the getter returns a
     * {@code Collection}, or a {@code Map} when the getter returns a {@code Map}; its contents
     * are copied into the returned collection or map (the concrete implementations need not match).
     * If {@code propValue} is {@code null}, this method does nothing.
     *
     * <p>The input contents are captured before the destination is cleared, so a backed view of the
     * destination is supported. Map entries retain their key identities and encounter order during the
     * copy; the destination map determines key equivalence when those entries are inserted.</p>
     *
     * <p>This method is particularly useful for JAXB-style beans where collections
     * are exposed only through getter methods without corresponding setters.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // For a JAXB bean with: List<String> getTags() { return tags; }
     * Method getTags = bean.getClass().getMethod("getTags");
     *
     * // bean.getTags() is cleared and repopulated with ["tag1", "tag2"]
     * Beans.setPropValueByGetter(bean, getTags, Arrays.asList("tag1", "tag2"));
     *
     * Beans.setPropValueByGetter(bean, getTags, null);   // no change
     *
     * // Getter returning a non-collection/non-map type is rejected:
     * Method getName = User.class.getMethod("getName");
     * Beans.setPropValueByGetter(new User(), getName, "x");   // throws IllegalArgumentException
     * }</pre>
     *
     * @param bean the object on which the property value is to be set.
     * @param propGetMethod the getter method whose return value (a {@link java.util.Collection} or {@link Map})
     *        will be cleared and repopulated with the contents of {@code propValue}.
     * @param propValue the new contents to populate into the existing collection or map;
     *        must be a {@code Collection} if the getter returns a {@code Collection}, or a
     *        {@code Map} if the getter returns a {@code Map} (the concrete implementations need not match).
     *        If {@code null}, the method does nothing.
     * @throws IllegalArgumentException if {@code propValue} is non-null and {@code propGetMethod} is null, or an instance getter
     *         receives an incompatible {@code bean}, or if the getter does not return a {@link java.util.Collection} or {@link Map},
     *         or if it returns a {@code Collection} and {@code propValue} is not a {@code Collection}, or returns a {@code Map}
     *         and {@code propValue} is not a {@code Map}.
     * @throws NullPointerException if {@code propValue} is non-{@code null}, {@code bean} is {@code null} and
     *         {@code propGetMethod} is an instance method.
     * @throws UnsupportedOperationException if the getter returns an unmodifiable {@code Collection} or {@code Map}
     *         (for example {@code List.of(..)}); its {@code clear()} throws before anything is changed.
     * @throws RuntimeException if access to the getter is denied or the invoked getter throws an exception.
     */
    @SuppressWarnings("unchecked")
    public static void setPropValueByGetter(final Object bean, final Method propGetMethod, final Object propValue)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException, RuntimeException {
        if (propValue == null) {
            return;
        }

        final Object rt = ClassUtil.invokeMethod(bean, propGetMethod);

        if (rt instanceof Collection<?> c) {
            if (rt == propValue) {
                return;
            }

            if (!(propValue instanceof Collection)) {
                throw new IllegalArgumentException("Getter method '" + propGetMethod.getName() + "' returns a Collection, but the specified value is a: "
                        + propValue.getClass().getCanonicalName());
            }

            // Snapshot before clearing: propValue is frequently a view over the very collection about to be
            // cleared (Collections.unmodifiableList(bean.getTags()), list.subList(..)), and clearing first
            // emptied both - silently, or with a ConcurrentModificationException.
            final List<Object> newValues = new ArrayList<>((Collection<Object>) propValue);

            c.clear();
            ((Collection<Object>) c).addAll(newValues);
        } else if (rt instanceof Map<?, ?> m) {
            if (rt == propValue) {
                return;
            }

            if (!(propValue instanceof Map)) {
                throw new IllegalArgumentException("Getter method '" + propGetMethod.getName() + "' returns a Map, but the specified value is a: "
                        + propValue.getClass().getCanonicalName());
            }

            // Snapshot entries without imposing a different key equivalence, and detach live map entries before clearing.
            final List<ImmutableEntry<Object, Object>> newEntries = new ArrayList<>(((Map<?, ?>) propValue).size());

            for (final Map.Entry<?, ?> entry : ((Map<?, ?>) propValue).entrySet()) {
                newEntries.add(ImmutableEntry.of(entry.getKey(), entry.getValue()));
            }

            m.clear();

            for (final ImmutableEntry<Object, Object> entry : newEntries) {
                ((Map<Object, Object>) m).put(entry.getKey(), entry.getValue());
            }
        } else {
            throw new IllegalArgumentException("Failed to set property value by getter method '" + propGetMethod.getName() + "': it returns "
                    + (rt == null ? "null" : "a " + rt.getClass().getCanonicalName()) + " rather than a Collection or Map");
        }
    }

    /**
     * Normalizes the given property name by converting it to camel case and remapping the single
     * reserved word this class knows about.
     * This method is designed for field/method/class/column/table names,
     * and both source and target strings are cached for performance.
     *
     * <p>The method performs the following transformations:</p>
     * <ul>
     *   <li>Converts underscore-separated names to camelCase</li>
     *   <li>Maps the reserved word {@code "class"} to {@code "clazz"}. That is the <i>only</i> remapping:
     *       other Java keywords and literals ({@code "int"}, {@code "enum"}, {@code "null"}, ...) are returned
     *       unchanged and are therefore still illegal Java identifiers</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Beans.normalizePropName("user_name");       // returns "userName"
     * Beans.normalizePropName("class");           // returns "clazz" (reserved keyword)
     * Beans.normalizePropName("ID");              // returns "id"
     * Beans.normalizePropName("address_line_1");  // returns "addressLine1"
     * }</pre>
     *
     * @param str the property name to be normalized; returned as-is if {@code null} or empty.
     * @return the normalized (camelCase, keyword-mapped) property name, or the original string unchanged
     *         if {@code str} is {@code null} or empty (so {@code null} in yields {@code null} out).
     */
    @MayReturnNull
    public static String normalizePropName(final String str) {
        if (Strings.isEmpty(str)) {
            return str;
        }

        String newPropName = formalizedPropNamePool.get(str);

        if (newPropName == null) {
            newPropName = Beans.toCamelCase(str);

            for (final Map.Entry<String, String> entry : keyWordMapper.entrySet()) { //NOSONAR
                if (entry.getKey().equalsIgnoreCase(newPropName)) {
                    newPropName = entry.getValue();

                    break;
                }
            }

            cacheName(formalizedPropNamePool, str, newPropName);
        }

        return newPropName;
    }

    /**
     * {@link #normalizePropName(String)} without the memoization: the same camelCase conversion and the same
     * single {@code "class" -> "clazz"} remapping, but nothing is written to {@code formalizedPropNamePool},
     * {@code camelCasePropNamePool} or {@code NameUtil}'s process-global name pool (an existing
     * {@code formalizedPropNamePool} entry is reused, read-only).
     *
     * <p>For the tolerant lookup miss paths - {@link #getPropGetter(Class, String)}, {@link #getPropSetter(Class, String)},
     * {@link #getPropField(Class, String)}, and {@code ParserUtil.BeanInfo.getPropInfo}, which carries a copy of
     * this logic (keep the two in sync): there the input is an unknown, caller-supplied spelling, while those
     * pools exist for the bounded set of real class and property names.</p>
     *
     * @param str the property name to normalize; returned as-is if {@code null} or empty
     * @return the normalized name, computed without memoizing it
     */
    @MayReturnNull
    static String normalizePropNameUncached(final String str) {
        if (Strings.isEmpty(str)) {
            return str;
        }

        final String cached = formalizedPropNamePool.get(str);

        if (cached != null) {
            return cached;
        }

        final String camel = Strings.toCamelCase(str);

        for (final Map.Entry<String, String> entry : keyWordMapper.entrySet()) { //NOSONAR
            if (entry.getKey().equalsIgnoreCase(camel)) {
                return entry.getValue();
            }
        }

        return camel;
    }

    /**
     * Converts the given property name to camel case.
     *
     * <p>This is a caching wrapper around {@link Strings#toCamelCase(String)}: the conversion
     * behavior is identical, but results are cached for repeated property-name lookups.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Beans.toCamelCase("user_name");       // returns "userName"
     * Beans.toCamelCase("FIRST_NAME");      // returns "firstName"
     * Beans.toCamelCase("address-line-1");  // returns "addressLine1"
     * Beans.toCamelCase("");                // returns "" (unchanged)
     * Beans.toCamelCase((String) null);     // returns null
     * }</pre>
     *
     * @param str the string to be converted; returned as-is if {@code null} or empty.
     * @return the camelCase version of the input string, or the original string unchanged if {@code str}
     *         is {@code null} or empty (so {@code null} in yields {@code null} out).
     * @see Strings#toCamelCase(String)
     */
    @MayReturnNull
    public static String toCamelCase(final String str) {
        if (Strings.isEmpty(str)) {
            return str;
        }

        String newPropName = camelCasePropNamePool.get(str);

        if (newPropName == null) {
            newPropName = Strings.toCamelCase(str);

            if (newPropName.length() <= MAX_PROP_NAME_LENGTH) {
                newPropName = NameUtil.getCachedName(newPropName);
            }

            cacheName(camelCasePropNamePool, str, newPropName);
        }

        return newPropName;
    }

    /**
     * Converts the given string to lower case with underscores.
     *
     * <p>This is a caching wrapper around {@link Strings#toSnakeCase(String)}: the conversion
     * behavior is identical, but results are cached for repeated property-name lookups.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Beans.toSnakeCase("userName");     // returns "user_name"
     * Beans.toSnakeCase("FirstName");    // returns "first_name"
     * Beans.toSnakeCase("userID");       // returns "user_id"
     * Beans.toSnakeCase("");             // returns "" (unchanged)
     * Beans.toSnakeCase((String) null);  // returns null
     * }</pre>
     *
     * @param str the string to be converted; returned as-is if {@code null} or empty.
     * @return the snake_case (lowercase with underscores) version of the string, or the original string
     *         unchanged if {@code str} is {@code null} or empty (so {@code null} in yields {@code null} out).
     * @see Strings#toSnakeCase(String)
     */
    @MayReturnNull
    public static String toSnakeCase(final String str) {
        if (Strings.isEmpty(str)) {
            return str;
        }

        String result = snakeCasePropNamePool.get(str);

        if (result == null) {
            result = Strings.toSnakeCase(str);
            cacheName(snakeCasePropNamePool, str, result);
        }

        return result;
    }

    /**
     * Converts the given string to upper case with underscores.
     *
     * <p>This is a caching wrapper around {@link Strings#toScreamingSnakeCase(String)}: the conversion
     * behavior is identical, but results are cached for repeated property-name lookups.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Beans.toScreamingSnakeCase("userName");     // returns "USER_NAME"
     * Beans.toScreamingSnakeCase("firstName");    // returns "FIRST_NAME"
     * Beans.toScreamingSnakeCase("userID");       // returns "USER_ID"
     * Beans.toScreamingSnakeCase("");             // returns "" (unchanged)
     * Beans.toScreamingSnakeCase((String) null);  // returns null
     * }</pre>
     *
     * @param str the string to be converted; returned as-is if {@code null} or empty.
     * @return the SCREAMING_SNAKE_CASE (uppercase with underscores) version of the string, or the original
     *         string unchanged if {@code str} is {@code null} or empty (so {@code null} in yields {@code null} out).
     * @see Strings#toScreamingSnakeCase(String)
     */
    @MayReturnNull
    public static String toScreamingSnakeCase(final String str) {
        if (Strings.isEmpty(str)) {
            return str;
        }

        String result = screamingSnakeCasePropNamePool.get(str);

        if (result == null) {
            result = Strings.toScreamingSnakeCase(str);
            cacheName(screamingSnakeCasePropNamePool, str, result);
        }

        return result;
    }

    /**
     * Converts a map into a bean object of the specified type.
     * This method takes a map where the keys are the property names and the values are the corresponding property values,
     * and transforms it into a bean object of the specified type.
     * The resulting bean object has its properties set to the values from the map.
     * Unmatched properties from the specified map are ignored by default.
     *
     * <p><b>Nested properties.</b> A nested-bean property may be supplied in either form, so this method is the
     * inverse of both {@link #beanToMap(Object)}/{@link #deepBeanToMap(Object)} and {@link #beanToFlatMap(Object)}:
     * <ul>
     *   <li>as a nested {@code Map} value, e.g. {@code "address" -> {"city": "NYC"}} (inverse of {@code deepBeanToMap}); or</li>
     *   <li>as flat, dot-separated keys, e.g. {@code "address.city" -> "NYC"} (inverse of {@code beanToFlatMap}). Any
     *       missing intermediate bean (here {@code address}) is created automatically as the dotted path is resolved;
     *       each intermediate type must itself be a JavaBean (a {@code Record}/immutable intermediate cannot be populated).</li>
     * </ul>
     * <p>Nested map values retain the property's resolved generic type, including arguments inherited from a superclass.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class Address {
     *     private String city;
     *     private String zipCode;
     *     public String getCity() { return city; }
     *     public void setCity(String city) { this.city = city; }
     *     public String getZipCode() { return zipCode; }
     *     public void setZipCode(String zipCode) { this.zipCode = zipCode; }
     * }
     * class User {
     *     private String name;
     *     private int age;
     *     private Address address;
     *     public String getName() { return name; }
     *     public void setName(String name) { this.name = name; }
     *     public int getAge() { return age; }
     *     public void setAge(int age) { this.age = age; }
     *     public Address getAddress() { return address; }
     *     public void setAddress(Address address) { this.address = address; }
     * }
     * Map<String, Object> userMap = new HashMap<>();
     * userMap.put("name", "John");
     * userMap.put("age", 25);
     *
     * // user.getName() returns "John", user.getAge() returns 25
     * User user = Beans.mapToBean(userMap, User.class);
     *
     * // Nested bean supplied as a sub-map (inverse of deepBeanToMap):
     * User u1 = Beans.mapToBean(N.asMap("name", "John", "address", N.asMap("city", "NYC")), User.class);
     * // u1.getAddress().getCity() returns "NYC"
     *
     * // Nested bean supplied as flat, dotted keys (inverse of beanToFlatMap):
     * User u2 = Beans.mapToBean(N.asMap("name", "John", "address.city", "NYC"), User.class);
     * // u2.getAddress().getCity() returns "NYC"
     *
     * Beans.mapToBean((Map<String, Object>) null, User.class);   // returns null
     * }</pre>
     *
     * @param <T> the type of the bean object to be returned.
     * @param map the map to be converted; keys are property names (a dot-separated key targets a nested-bean property)
     *        and values are the property values; if {@code null}, {@code null} is returned.
     * @param targetType the class of the bean to create; must be a valid bean class.
     * @return a new bean of the specified type with properties populated from the map,
     *         or {@code null} if {@code map} is {@code null}.
     * @throws IllegalArgumentException if {@code targetType} is {@code null} or is not a valid bean class.
     * @throws UnsupportedOperationException if {@code map} is not {@code null} and {@code targetType} cannot be instantiated
     *         (it is abstract without a builder, or has no accessible no-arg constructor and neither a builder nor a constructor
     *         taking all its properties), or if {@code map} has a dot-separated key that traverses a separate-builder target or
     *         a nested immutable bean.
     * @see #mapToBean(Map, boolean, Class)
     * @see #mapToBean(Map, Collection, Class)
     * @see #beanToFlatMap(Object)
     * @see #beanToMap(Object)
     */
    @MayReturnNull
    public static <T> T mapToBean(final Map<String, Object> map, final Class<? extends T> targetType) throws IllegalArgumentException {
        return mapToBean(map, true, targetType);
    }

    /**
     * Converts a map into a bean object of the specified type, with control over unmatched properties.
     * This method takes a map where the keys are the property names and the values are the corresponding property values,
     * and transforms it into a bean object of the specified type. Map entries with {@code null} values are set on the
     * corresponding bean properties (a {@code null} mapped to a primitive property becomes that type's default value).
     *
     * <p>Nested-bean properties may be supplied either as a nested {@code Map} value or as flat, dot-separated keys
     * (e.g. {@code "address.city"}); see {@link #mapToBean(Map, Class)} for details and examples. Note that a
     * dot-separated key only resolves to a nested property when its dotted form is genuinely unmatched as a whole;
     * if {@code ignoreUnmatchedProperty} is {@code false}, a dotted key whose path cannot be resolved throws.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> userMap = new HashMap<>();
     * userMap.put("name", "John");
     * userMap.put("unknownField", "value");
     *
     * // Ignore unmatched properties
     * // user.getName() returns "John"; unknownField ignored
     * User user = Beans.mapToBean(userMap, true, User.class);
     *
     * // Don't ignore unmatched properties -> fails on "unknownField"
     * Beans.mapToBean(userMap, false, User.class);   // throws IllegalArgumentException
     * }</pre>
     *
     * @param <T> the type of the bean object to be returned.
     * @param map the map to be converted; if {@code null}, {@code null} is returned.
     * @param ignoreUnmatchedProperty if {@code true}, map keys that do not correspond to any bean property
     *        (and cannot be resolved as a dotted nested-property path) are silently ignored, and so is a
     *        {@code null} key and a key naming a read-only property (one with no permitted write path,
     *        such as a computed getter or a field restricted by {@code @AccessFieldByMethod} with no write accessor);
     *        if {@code false}, an {@link IllegalArgumentException} is thrown for any of them.
     * @param targetType the class of the bean to create; must be a valid bean class.
     * @return a new bean of the specified type with properties populated from the map,
     *         or {@code null} if {@code map} is {@code null}.
     * @throws IllegalArgumentException if {@code targetType} is {@code null} or is not a valid bean class, or if
     *         {@code ignoreUnmatchedProperty} is {@code false} and an unmatched or {@code null} key is encountered.
     * @throws UnsupportedOperationException if {@code map} is not {@code null} and {@code targetType} cannot be instantiated
     *         (it is abstract without a builder, or has no accessible no-arg constructor and neither a builder nor a constructor
     *         taking all its properties), or if {@code map} has a dot-separated key that traverses a separate-builder target or
     *         a nested immutable bean.
     * @see #mapToBean(Map, Class)
     * @see #mapToBean(Map, Collection, Class)
     */
    @MayReturnNull
    @SuppressWarnings("unchecked")
    public static <T> T mapToBean(final Map<String, Object> map, final boolean ignoreUnmatchedProperty, final Class<? extends T> targetType)
            throws IllegalArgumentException {
        N.checkArgNotNull(targetType, cs.targetType);

        if (map == null) {
            N.checkBeanClass(targetType);

            return null;
        }

        // ParserUtil.getBeanInfo(Class) validates through checkBeanClass(Class) before anything else - the same test
        // and exception as N.checkBeanClass - so a non-null map no longer runs that check twice per call.
        return mapToBean(map, ignoreUnmatchedProperty, ParserUtil.getBeanInfo(targetType), null);
    }

    /**
     * Converts a non-null map using metadata that retains the nested property's resolved generic arguments.
     * The public entry point validates the root class and handles a null map before calling this helper.
     *
     * @param <T> the result bean type
     * @param map the non-null property map
     * @param ignoreUnmatchedProperty whether unknown or read-only properties are ignored at every level
     * @param beanInfo metadata for the exact target type, including generic arguments
     * @param visited active ancestor maps for cycle detection, lazily allocated on the first nested map conversion
     * @return the populated bean
     * @throws IllegalArgumentException if a cyclic map reference is encountered
     */
    private static <T> T mapToBean(final Map<String, Object> map, final boolean ignoreUnmatchedProperty, final BeanInfo beanInfo,
            final IdentityHashMap<Map<?, ?>, Boolean> visited) {
        checkInstantiableTarget(beanInfo);

        return mapToBeanUnchecked(map, ignoreUnmatchedProperty, beanInfo, visited);
    }

    private static void checkInstantiableTarget(final BeanInfo beanInfo) throws UnsupportedOperationException {
        if (!isRegisteredXmlBindingClass(beanInfo.clazz)) {
            checkInstantiableBeanClass(beanInfo.clazz);
        }
    }

    /**
     * {@link #mapToBean(Map, boolean, BeanInfo, IdentityHashMap)} without the instantiability check, for callers that
     * have already made it for {@code beanInfo} (the {@code mapsToBeans} loops check once, not once per map).
     */
    @SuppressWarnings("unchecked")
    private static <T> T mapToBeanUnchecked(final Map<String, Object> map, final boolean ignoreUnmatchedProperty, final BeanInfo beanInfo,
            final IdentityHashMap<Map<?, ?>, Boolean> visited) {
        final Object result = beanInfo.createBeanResult();
        ParserUtil.PropInfo propInfo = null;

        String propName = null;
        Object propValue = null;

        for (final Map.Entry<String, Object> entry : map.entrySet()) {
            propName = entry.getKey();
            propValue = entry.getValue();

            // A null key names no property, so in tolerant mode it is just another unmatched key; only the
            // strict mode reports it (IllegalArgumentException from getPropInfo).
            if (propName == null && ignoreUnmatchedProperty) {
                continue;
            }

            propInfo = beanInfo.getPropInfo(propName);

            // A read-only (computed) property is skipped in tolerant mode and rejected in strict mode.
            if (propInfo == null) {
                if (propName != null && propName.indexOf(SK._PERIOD) >= 0) {
                    final List<PropInfo> chain = beanInfo.getPropInfoChain(propName);

                    if (N.notEmpty(chain)) {
                        // Review 2026-11-28: the path's mutability is checked before its leaf is checked for read-only, so a key into an
                        // immutable intermediate always reports UnsupportedOperationException, whatever the order of the other keys.
                        checkNewBeanDottedPathMutable(beanInfo, propName, chain);

                        if (isReadOnlyProp(chain.get(chain.size() - 1))) {
                            if (!ignoreUnmatchedProperty) {
                                throw new IllegalArgumentException(readOnlyPropMessage(propName, beanInfo.clazz));
                            }

                            continue;
                        }
                    } else if (!ignoreUnmatchedProperty) {
                        // Strict mode only: the key fails either way, and this makes it fail as UnsupportedOperationException
                        // when it runs through an immutable intermediate, whatever the order of the other keys. In tolerant
                        // mode an unresolvable key is ignored, as in r162.
                        checkNewBeanDottedPrefixMutable(beanInfo, propName);
                    }
                }

                final Object convertedValue = convertDottedNestedMap(map, beanInfo, propName, propValue, ignoreUnmatchedProperty, visited);
                beanInfo.setPropValue(result, propName, convertedValue, ignoreUnmatchedProperty);
            } else if (isReadOnlyProp(propInfo)) {
                if (!ignoreUnmatchedProperty) {
                    throw new IllegalArgumentException(readOnlyPropMessage(propName, beanInfo.clazz));
                }
            } else {
                if (propValue instanceof Map && isNestedBeanProp(propInfo)) {
                    propInfo.setPropValue(result, convertNestedMap(map, (Map<String, Object>) propValue, ignoreUnmatchedProperty,
                            ParserUtil.getBeanInfo(propInfo.jsonXmlType.reflectType()), visited));
                } else {
                    propInfo.setPropValue(result, propValue);
                }
            }
        }

        return beanInfo.finishBeanResult(result);
    }

    @SuppressWarnings("unchecked")
    private static Object convertDottedNestedMap(final Map<String, Object> parentMap, final BeanInfo beanInfo, final String propName, final Object propValue,
            final boolean ignoreUnmatchedProperty, final IdentityHashMap<Map<?, ?>, Boolean> visited) {
        if (propValue instanceof Map && propName != null && propName.indexOf(SK._PERIOD) >= 0) {
            final List<PropInfo> chain = beanInfo.getPropInfoChain(propName);

            if (N.notEmpty(chain)) {
                final PropInfo leaf = chain.get(chain.size() - 1);

                if (!isReadOnlyProp(leaf) && isNestedBeanProp(leaf)) {
                    return convertNestedMap(parentMap, (Map<String, Object>) propValue, ignoreUnmatchedProperty,
                            ParserUtil.getBeanInfo(leaf.jsonXmlType.reflectType()), visited);
                }
            }
        }

        return propValue;
    }

    private static Object convertNestedMap(final Map<String, Object> parentMap, final Map<String, Object> nestedMap, final boolean ignoreUnmatchedProperty,
            final BeanInfo nestedBeanInfo, IdentityHashMap<Map<?, ?>, Boolean> visited) {
        final boolean createdVisited = visited == null;

        if (createdVisited) {
            visited = new IdentityHashMap<>(4);
            visited.put(parentMap, Boolean.TRUE);
        }

        if (visited.put(nestedMap, Boolean.TRUE) != null) {
            throw new IllegalArgumentException("Cyclic map reference cannot be converted to a bean: " + ClassUtil.getCanonicalClassName(nestedBeanInfo.clazz));
        }

        try {
            return mapToBean(nestedMap, ignoreUnmatchedProperty, nestedBeanInfo, visited);
        } finally {
            visited.remove(nestedMap);

            if (createdVisited) {
                visited.remove(parentMap);
            }
        }
    }

    private static final PropInfo[] EMPTY_PROP_INFOS = new PropInfo[0];

    /**
     * Converts a map into a bean object of the specified type, including only selected properties.
     * This method takes a map where the keys are the property names and the values are the corresponding property values,
     * and transforms it into a bean object of the specified type.
     * Only the properties specified in selectPropNames will be set on the bean. If
     * {@code selectPropNames} is {@code null}, all properties are considered. If it is empty,
     * no properties are set.
     *
     * <p><b>Unmatched names are rejected at the top level only.</b> Every name in {@code selectPropNames} must
     * resolve against {@code targetType} - as a property or as a dot-separated path - or this method throws.
     * A selected name whose value is a nested {@code Map}, however, is converted with
     * {@link #mapToBean(Map, Class)}, which ignores unmatched keys: a key of that nested map that the nested
     * bean type has no property for is silently dropped rather than reported. Use
     * {@link #mapToBean(Map, boolean, Class)} with {@code false} when the strict rule has to apply at every
     * level.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> userMap = new HashMap<>();
     * userMap.put("name", "John");
     * userMap.put("age", 25);
     *
     * // Only include the "name" property
     * // user.getName() returns "John"; user.getAge() stays at default 0
     * User user = Beans.mapToBean(userMap, Arrays.asList("name"), User.class);
     *
     * Beans.mapToBean((Map<String, Object>) null, Arrays.asList("name"), User.class);   // returns null
     * Beans.mapToBean((Map<String, Object>) null, Arrays.asList("bogus"), User.class);  // throws IllegalArgumentException
     * }</pre>
     *
     * @param <T> the type of the bean object to be returned.
     * @param map the map to be converted; if {@code null}, {@code null} is returned (after
     *        {@code selectPropNames} has been validated).
     * @param selectPropNames the property names to copy from the map to the bean. If {@code null},
     *        all properties are considered. If empty, no properties are set. Properties not in this
     *        collection are left at their default values. A selected name that the map does not contain is
     *        skipped, so the new bean keeps whatever its constructor or field initializer set; mapping a name
     *        to an explicit {@code null} is the way to clear a property.
     * @param targetType the class of the bean to create; must be a valid bean class.
     * @return a new bean of the specified type with the selected properties populated from the map,
     *         or {@code null} if {@code map} is {@code null}.
     * @throws IllegalArgumentException if {@code targetType} is {@code null} or is not a valid bean class, or if a selected property
     *         does not exist in the target bean class, or if a cyclic map reference is encountered during nested bean conversion.
     *         A key of a <i>nested</i> map that the nested bean type has no property for does not throw - it is ignored; see above.
     *         A read-only property (one with no permitted write path), or a dot-separated path ending in one,
     *         is rejected with this exception as well when that selected name is reached (after earlier selected
     *         properties have been written to the new instance).
     * @throws UnsupportedOperationException if {@code map} is not {@code null} and {@code targetType} cannot be instantiated
     *         (it is abstract without a builder, or has no accessible no-arg constructor and neither a builder nor a constructor
     *         taking all its properties), or if {@code selectPropNames} contains a dot-separated path that traverses a
     *         separate-builder target or a nested immutable bean (whether {@code map} is {@code null} or not).
     * @see #mapToBean(Map, boolean, Class)
     */
    @MayReturnNull
    @SuppressWarnings("unchecked")
    public static <T> T mapToBean(final Map<String, Object> map, final Collection<String> selectPropNames, final Class<? extends T> targetType)
            throws IllegalArgumentException, UnsupportedOperationException {
        N.checkArgNotNull(targetType, cs.targetType);

        // The bean class is checked once per call: mapToBean(Map, Class) and ParserUtil.getBeanInfo(Class) both
        // validate it through checkBeanClass(Class) before doing anything else, with the same exception.
        if (selectPropNames == null) {
            return mapToBean(map, targetType);
        }

        final ParserUtil.BeanInfo beanInfo = ParserUtil.getBeanInfo(targetType);

        if (map == null) {
            for (final String propName : selectPropNames) {
                checkPropExists(beanInfo, propName);
            }

            return null;
        }

        if (!isRegisteredXmlBindingClass(beanInfo.clazz)) {
            checkInstantiableBeanClass(beanInfo.clazz);
        }
        final Object result = beanInfo.createBeanResult();

        for (final String propName : selectPropNames) {
            // Each name is checked just before it is written, as in r148: an unknown name fails after the bean was
            // created and the earlier names were written (pinned by BeansPerformanceMemoryTest G004-03).
            final PropInfo propInfo = beanInfo.getPropInfo(propName);
            checkPropExists(beanInfo, propName, propInfo);

            // A selected name the map does not contain is skipped rather than written as the type's default:
            // writing it clobbered a constructor/field initializer, and the sibling mapToBean(Map, Class),
            // which iterates entrySet(), already leaves such a property alone. An explicit null in the map is
            // still written, so clearing a property remains possible.
            if (!map.containsKey(propName)) {
                continue;
            }

            final Object propValue = map.get(propName);

            if (propInfo == null) {
                final Object convertedValue = convertDottedNestedMap(map, beanInfo, propName, propValue, true, null);
                beanInfo.setPropValue(result, propName, convertedValue, false);
            } else if (propValue instanceof Map && isNestedBeanProp(propInfo)) {
                // Deliberately lenient for nested maps: this method's strictness is about the *selection*,
                // which only names top-level properties. An unmatched key inside a nested map is dropped -
                // documented above. mapToBean(Map, boolean, Class) is the overload that propagates strictness.
                propInfo.setPropValue(result,
                        convertNestedMap(map, (Map<String, Object>) propValue, true, ParserUtil.getBeanInfo(propInfo.jsonXmlType.reflectType()), null));
            } else {
                propInfo.setPropValue(result, propValue);
            }
        }

        return beanInfo.finishBeanResult(result);
    }

    /**
     * Converts a collection of maps into a list of bean objects of the specified type.
     * Each map in the collection represents a bean object where the map's keys are the property names
     * and the values are the corresponding property values.
     * Unmatched properties from the maps are ignored by default.
     *
     * <p>Each map is converted via {@link #mapToBean(Map, Class)}, so a nested-bean property in any map may be
     * supplied either as a nested {@code Map} value (e.g. {@code "address" -> {"city": "NYC"}}) or as flat,
     * dot-separated keys (e.g. {@code "address.city" -> "NYC"}); see {@link #mapToBean(Map, Class)} for full
     * details and examples.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Map<String, Object>> userMaps = new ArrayList<>();
     * userMaps.add(Map.of("name", "John", "age", 25));
     * userMaps.add(Map.of("name", "Jane", "age", 30));
     *
     * // users.size() == 2; users.get(0).getName() == "John"; users.get(1).getName() == "Jane"
     * List<User> users = Beans.mapsToBeans(userMaps, User.class);
     *
     * Beans.mapsToBeans(Collections.emptyList(), User.class);   // returns [] (empty list)
     * }</pre>
     *
     * @param <T> the type of the bean objects to be returned.
     * @param mapList the collection of maps to convert; if {@code null} or empty, an empty list is returned. A {@code null}
     *        element yields a {@code null} entry at the same position of the result, as {@code mapToBean} returns
     *        {@code null} for a {@code null} map.
     * @param targetType the class of the bean to create for each map; must be a valid bean class.
     * @return a list of new bean instances with properties populated from the corresponding map entries.
     * @throws IllegalArgumentException if {@code targetType} is {@code null} or is not a valid bean class.
     * @throws UnsupportedOperationException if {@code mapList} contains a non-{@code null} map and {@code targetType} cannot be
     *         instantiated (it is abstract without a builder, or has no accessible no-arg constructor and neither a builder nor a
     *         constructor taking all its properties), or if a map has a dot-separated key that traverses a separate-builder target
     *         or a nested immutable bean.
     * @see #mapToBean(Map, Class)
     * @see #mapsToBeans(Collection, Collection, Class)
     */
    public static <T> List<T> mapsToBeans(final Collection<? extends Map<String, Object>> mapList, final Class<? extends T> targetType)
            throws IllegalArgumentException {
        return mapsToBeans(mapList, true, targetType);
    }

    /**
     * Converts a collection of maps into a list of bean objects of the specified type, with control over unmatched properties.
     * Each map in the collection represents a bean object where the map's keys are the property names
     * and the values are the corresponding property values.
     * The resulting list contains bean objects of the specified type with their properties set to the values from the corresponding map.
     * Map entries with {@code null} values are set on the corresponding bean properties (a {@code null} mapped to a primitive
     * property becomes that type's default value).
     *
     * <p>Each map is converted via {@link #mapToBean(Map, boolean, Class)}, so nested-bean properties may be supplied
     * as nested {@code Map} values or as flat, dot-separated keys (e.g. {@code "address.city"}); see
     * {@link #mapToBean(Map, Class)} for details and examples.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Map<String, Object>> userMaps = new ArrayList<>();
     * Map<String, Object> user1 = new HashMap<>();
     * user1.put("name", "John");
     * user1.put("unknownField", "value");
     * userMaps.add(user1);
     *
     * // Ignore unmatched properties
     * List<User> users = Beans.mapsToBeans(userMaps, true, User.class);
     * // users.get(0).getName() returns "John"; unknownField ignored
     * }</pre>
     *
     * @param <T> the type of the bean objects to be returned.
     * @param mapList the collection of maps to convert; if {@code null} or empty, an empty list is returned. A {@code null}
     *        element yields a {@code null} entry at the same position of the result, as {@code mapToBean} returns
     *        {@code null} for a {@code null} map.
     * @param ignoreUnmatchedProperty if {@code true}, map keys without a matching bean property are silently ignored;
     *        if {@code false}, an {@link IllegalArgumentException} is thrown for unmatched keys. A key naming a read-only
     *        property counts as unmatched (see {@link #mapToBean(Map, boolean, Class)}).
     * @param targetType the class of the bean to create for each map; must be a valid bean class.
     * @return a list of new bean instances with properties populated from the corresponding map entries.
     * @throws IllegalArgumentException if {@code targetType} is {@code null} or is not a valid bean class, or if
     *         {@code ignoreUnmatchedProperty} is {@code false} and a map contains an unmatched key.
     * @throws UnsupportedOperationException if {@code mapList} contains a non-{@code null} map and {@code targetType} cannot be
     *         instantiated (it is abstract without a builder, or has no accessible no-arg constructor and neither a builder nor a
     *         constructor taking all its properties), or if a map has a dot-separated key that traverses a separate-builder target
     *         or a nested immutable bean.
     * @see #mapToBean(Map, Class)
     */
    public static <T> List<T> mapsToBeans(final Collection<? extends Map<String, Object>> mapList, final boolean ignoreUnmatchedProperty,
            final Class<? extends T> targetType) throws IllegalArgumentException {
        N.checkArgNotNull(targetType, cs.targetType);

        final ParserUtil.BeanInfo beanInfo = ParserUtil.getBeanInfo(targetType);
        final int size = N.size(mapList);
        final List<T> beanList = new ArrayList<>(size);

        if (size == 0) {
            return beanList;
        }

        boolean targetChecked = false;

        for (final Map<String, Object> map : mapList) {
            if (map == null) {
                beanList.add(null);
                continue;
            }

            // Checked once, before the first non-null map (as before, a list of only null maps never checks).
            if (!targetChecked) {
                checkInstantiableTarget(beanInfo);
                targetChecked = true;
            }

            beanList.add(mapToBeanUnchecked(map, ignoreUnmatchedProperty, beanInfo, null));
        }

        return beanList;
    }

    /**
     * Converts a collection of maps into a list of bean objects of the specified type, including only selected properties.
     * This method takes a collection of maps where each map represents a bean object.
     * The keys in the map are the property names and the values are the corresponding property values.
     * Only the properties specified in selectPropNames will be set on the beans.
     *
     * <p>Each non-{@code null} map is populated using the selection rules of {@link #mapToBean(Map, Collection, Class)},
     * after validating {@code selectPropNames} up front across the batch; among the selected properties, a
     * nested-bean property may be supplied as a nested {@code Map} value or as flat, dot-separated keys (e.g.
     * {@code "address.city"}); see {@link #mapToBean(Map, Class)} for details and examples.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Map<String, Object>> userMaps = new ArrayList<>();
     * userMaps.add(Map.of("name", "John", "age", 25));
     * userMaps.add(Map.of("name", "Jane", "age", 30));
     *
     * // Only include the "name" property
     * List<User> users = Beans.mapsToBeans(userMaps, Arrays.asList("name"), User.class);
     * // users.get(0).getName() returns "John"; age stays at default 0
     * }</pre>
     *
     * @param <T> the type of the bean objects to be returned.
     * @param mapList the collection of maps to convert; if {@code null} or empty, an empty list is returned. A {@code null}
     *        element yields a {@code null} entry at the same position of the result, as {@code mapToBean} returns
     *        {@code null} for a {@code null} map.
     * @param selectPropNames the property names to populate on each bean from the corresponding map.
     *        If {@code null}, all properties are considered. If empty, no properties are set.
     * @param targetType the class of the bean to create for each map; must be a valid bean class.
     * @return a list of new bean instances with the selected properties populated from the corresponding maps.
     * @throws IllegalArgumentException if {@code targetType} is {@code null} or is not a valid bean class, or if a selected property
     *         does not exist in the target bean class or has no permitted write path, or if a cyclic map reference is encountered during
     *         nested bean conversion. For a dot-separated path, the last property must be writable.
     * @throws UnsupportedOperationException if {@code mapList} contains a non-{@code null} map and {@code targetType} cannot be
     *         instantiated (it is abstract without a builder, or has no accessible no-arg constructor and neither a builder nor a
     *         constructor taking all its properties), or if {@code selectPropNames} contains a dot-separated path that traverses a
     *         separate-builder target or a nested immutable bean (even if {@code mapList} is {@code null} or empty).
     * @see #mapToBean(Map, Class)
     */
    @SuppressWarnings("unchecked")
    public static <T> List<T> mapsToBeans(final Collection<? extends Map<String, Object>> mapList, final Collection<String> selectPropNames,
            final Class<? extends T> targetType) throws IllegalArgumentException, UnsupportedOperationException {
        N.checkArgNotNull(targetType, cs.targetType);

        if (selectPropNames == null) {
            return mapsToBeans(mapList, true, targetType);
        }

        final ParserUtil.BeanInfo beanInfo = ParserUtil.getBeanInfo(targetType);
        final String[] propNames = selectPropNames.toArray(N.EMPTY_STRING_ARRAY);
        final int propCount = propNames.length;
        final PropInfo[] propInfos = propCount == 0 ? EMPTY_PROP_INFOS : new PropInfo[propCount];

        // Validate and resolve every selected name before creating any bean or writing any property.
        for (int i = 0; i < propCount; i++) {
            final String propName = propNames[i];
            final PropInfo propInfo = beanInfo.getPropInfo(propName);
            checkPropExists(beanInfo, propName, propInfo);
            propInfos[i] = propInfo;
        }

        final int size = N.size(mapList);
        final List<T> beanList = new ArrayList<>(size);

        if (size == 0) {
            return beanList;
        }

        boolean targetChecked = false;

        for (final Map<String, Object> map : mapList) {
            if (map == null) {
                beanList.add(null);
                continue;
            }

            // Checked once, before the first non-null map (as before, a list of only null maps never checks).
            if (!targetChecked) {
                checkInstantiableTarget(beanInfo);
                targetChecked = true;
            }

            final Object result = beanInfo.createBeanResult();

            for (int i = 0; i < propCount; i++) {
                final String propName = propNames[i];

                if (!map.containsKey(propName)) {
                    continue;
                }

                final PropInfo propInfo = propInfos[i];
                final Object propValue = map.get(propName);

                if (propInfo == null) {
                    final Object convertedValue = convertDottedNestedMap(map, beanInfo, propName, propValue, true, null);
                    beanInfo.setPropValue(result, propName, convertedValue, false);
                } else if (propValue instanceof Map && isNestedBeanProp(propInfo)) {
                    propInfo.setPropValue(result,
                            convertNestedMap(map, (Map<String, Object>) propValue, true, ParserUtil.getBeanInfo(propInfo.jsonXmlType.reflectType()), null));
                } else {
                    propInfo.setPropValue(result, propValue);
                }
            }

            beanList.add(beanInfo.finishBeanResult(result));
        }

        return beanList;
    }

    /**
     * {@link #checkPropExists(BeanInfo, String)} for a name whose {@code beanInfo.getPropInfo(propName)} the caller has
     * already resolved, so a selected name is not resolved twice. Must stay equivalent to that method: a resolved
     * property is rejected only when it is read-only; an unresolved name takes the dot-separated path check.
     *
     * @param beanInfo metadata for the bean being written
     * @param propName the selected property name
     * @param propInfo {@code beanInfo.getPropInfo(propName)}
     * @throws IllegalArgumentException if the bean class has no such property, or it (the last property of a path) is
     *         read-only
     * @throws UnsupportedOperationException if {@code propName} is a dot-separated path that traverses a separate-builder
     *         target or a nested immutable bean (including an immutable intermediate whose remaining path does not resolve)
     */
    private static void checkPropExists(final BeanInfo beanInfo, final String propName, final PropInfo propInfo)
            throws IllegalArgumentException, UnsupportedOperationException {
        if (propInfo == null) {
            checkPropExists(beanInfo, propName);
        } else if (isReadOnlyProp(propInfo)) {
            throw new IllegalArgumentException(readOnlyPropMessage(propName, beanInfo.clazz));
        }
    }

    /**
     * {@code targetBeanInfo.getPropInfo(sourcePropInfo)}, except that a read-only same-name target property gives way to
     * a writable target property named by one of the source property's aliases - the fallback
     * {@code BeanInfo.setPropValue(target, sourcePropInfo, value, ...)} applies - so every copy/merge overload moves the
     * value to the same target property. Returns the read-only property when no alias is writable.
     */
    private static PropInfo writableTargetPropInfo(final BeanInfo targetBeanInfo, final PropInfo sourcePropInfo) {
        final PropInfo targetPropInfo = targetBeanInfo.getPropInfo(sourcePropInfo);

        if (targetPropInfo == null || sourcePropInfo.aliases.isEmpty() || !isReadOnlyProp(targetPropInfo)) {
            return targetPropInfo;
        }

        for (final String alias : sourcePropInfo.aliases) {
            final PropInfo aliasPropInfo = targetBeanInfo.getPropInfo(alias);

            if (aliasPropInfo != null && !isReadOnlyProp(aliasPropInfo)) {
                return aliasPropInfo;
            }
        }

        return targetPropInfo;
    }

    private static String noSetterFoundMessage(final String propName, final Class<?> targetType) {
        return "No setter method found with property name: " + propName + " in class: " + targetType.getCanonicalName();
    }

    /**
     * Converts a bean object into a map.
     * The keys of the map are the property names of the bean, and the values are the corresponding property values of the bean.
     * The resulting map is a LinkedHashMap to preserve the order of properties.
     * By default, properties with {@code null} values are omitted; use
     * {@link #beanToMap(Object, boolean)} with {@code ignoreNullProperty=false} to include them.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 25);
     * user.setActive(true);
     *
     * Beans.beanToMap(user);   // returns {name=John, age=25, active=true}
     *
     * user.setActive(null);
     * Beans.beanToMap(user);            // returns {name=John, age=25} (null "active" omitted)
     *
     * Beans.beanToMap((Object) null);   // returns {} (empty map)
     * }</pre>
     *
     * @param bean the bean object to be converted into a map; if {@code null}, an empty map is returned.
     * @return a {@link java.util.LinkedHashMap} where the keys are property names and the values are
     *         the corresponding non-{@code null} property values of the bean; never {@code null}.
     * @throws IllegalArgumentException if {@code bean} is not {@code null} and its class is not a bean class.
     */
    public static Map<String, Object> beanToMap(final Object bean) throws IllegalArgumentException {
        return beanToMap(bean, IntFunctions.ofLinkedHashMap());
    }

    /**
     * Converts a bean object into a map using the provided map supplier.
     * The keys of the map are the property names of the bean, and the values are the corresponding property values of the bean.
     * The map supplier function determines the type of the map to be returned.
     * By default, properties with {@code null} values are omitted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 25);
     * // Using TreeMap to get keys sorted
     * // sortedMap: {age=25, name=John} (sorted by key; null "active" omitted)
     * TreeMap<String, Object> sortedMap = Beans.beanToMap(user, IntFunctions.<String, Object> ofTreeMap());
     *
     * Beans.beanToMap((Object) null, IntFunctions.<String, Object> ofMap());   // returns {} (empty map)
     * }</pre>
     *
     * @param <M> the type of the resulting Map.
     * @param bean the bean object to be converted into a map; if {@code null}, an empty map is returned.
     * @param mapSupplier a function that creates a new Map instance given an initial capacity.
     * @return a map of the specified type containing the non-{@code null} property name-value pairs of the bean;
     *         never {@code null}.
     * @throws IllegalArgumentException if {@code mapSupplier} is {@code null}, or if {@code bean} is not {@code null} and its class is not a bean
     *         class.
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}.
     */
    public static <M extends Map<String, Object>> M beanToMap(final Object bean, final IntFunction<? extends M> mapSupplier)
            throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        return beanToMap(bean, null, mapSupplier);
    }

    /**
     * Converts a bean object into a map, selecting only the properties specified in the provided collection.
     * The keys of the map are the property names of the bean, and the values are the corresponding property values of the bean.
     * Only the properties whose names are included in the <i>selectPropNames</i> collection are added to the map.
     * If {@code selectPropNames} is {@code null}, all non-{@code null} properties are included.
     * If it is empty, no properties are included.
     * The resulting map is a LinkedHashMap to preserve the order of properties.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 25);
     * user.setActive(true);
     *
     * // Only include "name" and "age"
     * Beans.beanToMap(user, Arrays.asList("name", "age"));   // returns {name=John, age=25}
     *
     * Beans.beanToMap(user, (Collection<String>) null);      // returns all non-null props
     * }</pre>
     *
     * @param bean the bean object to be converted into a map; if {@code null}, an empty map is returned.
     * @param selectPropNames a collection of property names to be included in the map.
     *        If {@code null}, all non-{@code null} properties are included. If empty, no properties
     *        are included. Selected properties are included even when their values are {@code null}.
     * @return a {@link java.util.LinkedHashMap} with the selected (or all non-{@code null}) property name-value pairs;
     *         never {@code null}.
     * @throws IllegalArgumentException if a selected property does not exist in the bean class,
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     */
    public static Map<String, Object> beanToMap(final Object bean, final Collection<String> selectPropNames) throws IllegalArgumentException {
        return beanToMap(bean, selectPropNames, IntFunctions.ofLinkedHashMap());
    }

    /**
     * Converts a bean object into a map, selecting only the properties specified in the provided collection.
     * The keys of the map are the property names of the bean, and the values are the corresponding property values of the bean.
     * Only the properties whose names are included in the <i>selectPropNames</i> collection are added to the map.
     * If {@code selectPropNames} is {@code null}, all non-{@code null} properties are included.
     * If it is empty, no properties are included.
     * The map supplier function determines the type of the map to be returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 25);
     * user.setActive(true);
     *
     * // Only include "name" and "age", using a TreeMap
     * TreeMap<String, Object> sortedMap = Beans.beanToMap(user, Arrays.asList("name", "age"), IntFunctions.<String, Object> ofTreeMap());
     * // sortedMap: {age=25, name=John} (sorted by key)
     * }</pre>
     *
     * @param <M> the type of the resulting Map.
     * @param bean the bean object to be converted into a map; if {@code null}, an empty map is returned.
     * @param selectPropNames a collection of property names to be included in the map.
     *        If {@code null}, all non-{@code null} properties are included. If empty, no properties
     *        are included. Selected properties are included even when their values are {@code null}.
     * @param mapSupplier a function that creates a new Map instance given an initial capacity.
     * @return a map of the specified type with the selected (or all non-{@code null}) property name-value pairs;
     *         never {@code null}.
     * @throws IllegalArgumentException if a selected property does not exist in the bean class, or if {@code mapSupplier} is {@code null}, or if
     *         {@code bean} is not {@code null} and its class is not a bean class.
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}.
     */
    public static <M extends Map<String, Object>> M beanToMap(final Object bean, final Collection<String> selectPropNames,
            final IntFunction<? extends M> mapSupplier) throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        return beanToMap(bean, selectPropNames, NamingPolicy.CAMEL_CASE, mapSupplier);
    }

    /**
     * Converts a bean object into a map, selecting only the properties specified.
     * The keys of the map are the property names of the bean, and the values are the corresponding property values of the bean.
     * If {@code selectPropNames} is {@code null}, all non-{@code null} properties are included.
     * If it is empty, no properties are included.
     * The keys are named according to the provided naming policy.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class User {
     *     private String firstName;
     *     private String lastName;
     *     public String getFirstName() { return firstName; }
     *     public void setFirstName(String firstName) { this.firstName = firstName; }
     *     public String getLastName() { return lastName; }
     *     public void setLastName(String lastName) { this.lastName = lastName; }
     * }
     * User user = new User();
     * user.setFirstName("John");
     * user.setLastName("Doe");
     * Collection<String> props = Arrays.asList("firstName", "lastName");
     *
     * Beans.beanToMap(user, props, NamingPolicy.SNAKE_CASE, IntFunctions.<String, Object> ofLinkedHashMap());
     * // returns {first_name=John, last_name=Doe}
     *
     * Beans.beanToMap(user, props, NamingPolicy.SCREAMING_SNAKE_CASE, IntFunctions.<String, Object> ofLinkedHashMap());
     * // returns {FIRST_NAME=John, LAST_NAME=Doe}
     * }</pre>
     *
     * @param <M> the type of the map to be returned.
     * @param bean the bean object to be converted into a map; if {@code null}, an empty map is returned.
     * @param selectPropNames the property names to include. If {@code null}, all non-{@code null}
     *        properties are included. If empty, no properties are included. Selected properties are
     *        included even when their values are {@code null}. A name may be any spelling the property
     *        resolver accepts (case-insensitive, underscore-stripped, or {@code get}/{@code is}/
     *        {@code has}-prefixed); the emitted key is always the bean's own property name with
     *        {@code keyNamingPolicy} applied, so two spellings of one property yield one entry.
     * @param keyNamingPolicy the naming policy applied to map keys; if {@code null}, defaults to
     *        {@link NamingPolicy#CAMEL_CASE}. {@link NamingPolicy#CAMEL_CASE} and {@link NamingPolicy#NO_CHANGE}
     *        both emit the bean's property names unchanged &mdash; see the class documentation.
     * @param mapSupplier a function that creates a new Map instance given an initial capacity.
     * @return a map of the specified type with property name-value pairs; never {@code null}.
     * @throws IllegalArgumentException if a selected property does not exist in the bean class, or if {@code mapSupplier} is {@code null}, or if
     *         {@code bean} is not {@code null} and its class is not a bean class.
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}.
     */
    public static <M extends Map<String, Object>> M beanToMap(final Object bean, final Collection<String> selectPropNames, final NamingPolicy keyNamingPolicy,
            final IntFunction<? extends M> mapSupplier) throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        if (bean == null) {
            return N.requireNonNull(mapSupplier.apply(0), "mapSupplier returned null");
        }

        final ParserUtil.BeanInfo beanInfo = ParserUtil.getBeanInfo(bean.getClass());

        if (selectPropNames == null) {
            final M output = N.requireNonNull(mapSupplier.apply(beanInfo.propInfoList.size()), "mapSupplier returned null");
            beanToMap(bean, beanInfo, true, null, keyNamingPolicy, output);
            return output;
        }

        final List<PropInfo> selectedProps = resolveSelectedProps(beanInfo, selectPropNames);
        final M output = N.requireNonNull(mapSupplier.apply(selectedProps.size()), "mapSupplier returned null");
        beanToMapSelected(bean, selectedProps, keyNamingPolicy, output);
        return output;
    }

    /**
     * Converts a bean object into the provided output map.
     * The keys of the map are the property names of the bean, and the values are the corresponding property values of the bean.
     * By default, only non-{@code null} properties are included.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 25);
     * user.setActive(true);
     *
     * Map<String, Object> existingMap = new HashMap<>();
     * existingMap.put("id", 123);
     *
     * // existingMap now also contains name=John, age=25, active=true (id=123 preserved)
     * Beans.beanToMap(user, existingMap);
     *
     * Beans.beanToMap(null, existingMap);   // existingMap is unchanged
     * }</pre>
     *
     * @param bean the bean object to be converted into a map; if {@code null}, the output map is not modified.
     * @param output the map into which the bean's non-{@code null} properties will be put. Existing entries are preserved unless overwritten by a
     *        generated key. Must not be {@code null}.
     * @throws IllegalArgumentException if {@code output} is {@code null},
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     */
    public static void beanToMap(final Object bean, final Map<String, Object> output) throws IllegalArgumentException {
        beanToMap(bean, null, output);
    }

    /**
     * Converts a bean object into the provided output map, selecting only specified properties.
     * The keys of the map are the property names of the bean, and the values are the corresponding property values of the bean.
     * Only the properties whose names are included in the selectPropNames collection are added to the map.
     * If {@code selectPropNames} is {@code null}, all non-{@code null} properties are included.
     * If it is empty, no properties are included.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 25);
     * user.setActive(true);
     *
     * Map<String, Object> existingMap = new HashMap<>();
     * existingMap.put("id", 123);
     *
     * Beans.beanToMap(user, Arrays.asList("name"), existingMap);
     * // existingMap now also contains name=John (id=123 preserved; age/active not included)
     * }</pre>
     *
     * @param bean the bean object to be converted into a map; if {@code null}, the output map is not modified.
     * @param selectPropNames a collection of property names to be included in the map.
     *        If {@code null}, all non-{@code null} properties are included. If empty, no properties
     *        are included. Selected properties are included even when their values are {@code null}.
     * @param output the map into which the bean's properties will be put. Existing entries are preserved unless overwritten by a generated key. Must
     *        not be {@code null}.
     * @throws IllegalArgumentException if {@code output} is {@code null}, or if a selected property does not exist in the bean class,
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     */
    public static void beanToMap(final Object bean, final Collection<String> selectPropNames, final Map<String, Object> output)
            throws IllegalArgumentException {
        beanToMap(bean, selectPropNames, NamingPolicy.CAMEL_CASE, output);
    }

    /**
     * Converts a bean object into a map, selecting only the properties specified.
     * The keys of the map are the property names of the bean, and the values are the corresponding property values of the bean.
     * If {@code selectPropNames} is {@code null}, all non-{@code null} properties are included.
     * If it is empty, no properties are included.
     * The keys are named according to the provided naming policy.
     * The output map is provided as a parameter and will be filled with the bean's properties.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class User {
     *     private String firstName;
     *     private String lastName;
     *     public String getFirstName() { return firstName; }
     *     public void setFirstName(String firstName) { this.firstName = firstName; }
     *     public String getLastName() { return lastName; }
     *     public void setLastName(String lastName) { this.lastName = lastName; }
     * }
     * User user = new User();
     * user.setFirstName("John");
     * user.setLastName("Doe");
     *
     * Map<String, Object> outputMap = new LinkedHashMap<>();
     * Beans.beanToMap(user, Arrays.asList("firstName", "lastName"), NamingPolicy.SNAKE_CASE, outputMap);
     * // outputMap: {first_name=John, last_name=Doe}
     * }</pre>
     *
     * @param bean the bean object to be converted into a map; if {@code null}, the output map is not modified.
     * @param selectPropNames the property names to include. If {@code null}, all non-{@code null}
     *        properties are included. If empty, no properties are included. Selected properties are
     *        included even when their values are {@code null}. A name may be any spelling the property
     *        resolver accepts (case-insensitive, underscore-stripped, or {@code get}/{@code is}/
     *        {@code has}-prefixed); the emitted key is always the bean's own property name with
     *        {@code keyNamingPolicy} applied, so two spellings of one property yield one entry.
     * @param keyNamingPolicy the naming policy applied to map keys; if {@code null}, defaults to
     *        {@link NamingPolicy#CAMEL_CASE}. {@link NamingPolicy#CAMEL_CASE} and {@link NamingPolicy#NO_CHANGE}
     *        both emit the bean's property names unchanged &mdash; see the class documentation.
     * @param output the map into which the bean's properties will be put. Existing entries are preserved unless overwritten by a generated key. Must
     *        not be {@code null}.
     * @throws IllegalArgumentException if {@code output} is {@code null}, or if a selected property does not exist in the bean class,
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     */
    public static void beanToMap(final Object bean, final Collection<String> selectPropNames, final NamingPolicy keyNamingPolicy,
            final Map<String, Object> output) throws IllegalArgumentException {
        N.checkArgNotNull(output, cs.output);

        if (bean == null) {
            return;
        }

        final ParserUtil.BeanInfo beanInfo = ParserUtil.getBeanInfo(bean.getClass());

        if (selectPropNames == null) {
            beanToMap(bean, beanInfo, true, null, keyNamingPolicy, output);
        } else {
            beanToMapSelected(bean, resolveSelectedProps(beanInfo, selectPropNames), keyNamingPolicy, output);
        }
    }

    private static void beanToMapSelected(final Object bean, final List<PropInfo> selectedProps, NamingPolicy keyNamingPolicy,
            final Map<String, Object> output) {
        keyNamingPolicy = keyNamingPolicy == null ? NamingPolicy.CAMEL_CASE : keyNamingPolicy;
        final boolean isCamelCaseOrNoChange = isVerbatimKeyPolicy(keyNamingPolicy);

        for (final PropInfo propInfo : selectedProps) {
            final String propName = propInfo.name;
            output.put(isCamelCaseOrNoChange ? propName : convertPropName(propName, keyNamingPolicy), propInfo.getPropValue(bean));
        }
    }

    /**
     * Resolves and de-duplicates {@code selectPropNames} against {@code beanInfo} before any output map is
     * allocated or modified, rejecting unknown property names up front.
     */
    private static List<PropInfo> resolveSelectedProps(final BeanInfo beanInfo, final Collection<String> selectPropNames) throws IllegalArgumentException {
        if (selectPropNames.isEmpty()) {
            return N.emptyList();
        }

        final List<PropInfo> selectedProps = new ArrayList<>(selectPropNames.size());
        final Set<String> seen = N.newHashSet(selectPropNames.size());

        for (final String propName : selectPropNames) {
            final PropInfo propInfo = beanInfo.getPropInfo(propName);

            if (propInfo == null) {
                throw new IllegalArgumentException("Property: " + propName + " is not found in bean class: " + beanInfo.clazz); //NOSONAR
            }

            if (seen.add(propInfo.name)) {
                selectedProps.add(propInfo);
            }
        }

        return selectedProps;
    }

    /**
     * The map key for {@code propName} under {@code keyNamingPolicy}.
     *
     * <p>{@link NamingPolicy#CAMEL_CASE} (the default, including a {@code null} policy) and
     * {@link NamingPolicy#NO_CHANGE} both emit the property name verbatim rather than re-running the
     * camelCase converter over it &mdash; see the class documentation for why.</p>
     *
     * @param propName the property name to convert
     * @param keyNamingPolicy the policy to apply; {@code null} is treated as {@link NamingPolicy#CAMEL_CASE}
     * @return the key to store under
     */
    private static String convertMapKey(final String propName, final NamingPolicy keyNamingPolicy) {
        return isVerbatimKeyPolicy(keyNamingPolicy) ? propName : convertPropName(propName, keyNamingPolicy);
    }

    /**
     * {@code keyNamingPolicy.convert(propName)} for a property name, answered from the name caches where one exists.
     *
     * <p>The conversion loops used to run the full case conversion for every property of every bean they
     * converted: under {@link NamingPolicy#SNAKE_CASE} the {@code Strings.toSnakeCase} call per key cost several
     * times the rest of a {@code beanToMap} call. Property names are a small, fixed vocabulary, which is what
     * {@link #toSnakeCase(String)} and {@link #toScreamingSnakeCase(String)} cache; they return exactly what those
     * two policies' converters return. The other converting policies have no cache and convert as before.</p>
     *
     * @param propName the property name to convert
     * @param keyNamingPolicy a converting (not verbatim) policy
     * @return the converted name
     */
    private static String convertPropName(final String propName, final NamingPolicy keyNamingPolicy) {
        if (keyNamingPolicy == NamingPolicy.SNAKE_CASE) {
            return toSnakeCase(propName);
        } else if (keyNamingPolicy == NamingPolicy.SCREAMING_SNAKE_CASE) {
            return toScreamingSnakeCase(propName);
        } else {
            return keyNamingPolicy.convert(propName);
        }
    }

    /**
     * Whether {@code keyNamingPolicy} emits property names verbatim, so the converter never has to run.
     *
     * <p>This is the single definition of that rule. The conversion loops hoist it out of their per-property
     * loop rather than calling {@link #convertMapKey(String, NamingPolicy)} for every entry, and the rule had
     * ended up spelled out inline at each of those sites - four copies of one decision that has to stay
     * identical for the naming contract in the class documentation to hold.</p>
     *
     * @param keyNamingPolicy the policy to test; {@code null} is treated as {@link NamingPolicy#CAMEL_CASE}
     * @return {@code true} if keys are the bean's property names unchanged
     */
    private static boolean isVerbatimKeyPolicy(final NamingPolicy keyNamingPolicy) {
        return keyNamingPolicy == null || NamingPolicy.CAMEL_CASE == keyNamingPolicy || NamingPolicy.NO_CHANGE == keyNamingPolicy;
    }

    /**
     * Whether a property expands into a nested map under {@code deepBeanToMap}/{@code beanToFlatMap}, and
     * (equivalently) whether {@code mapToBean} converts a nested {@code Map} value back into it.
     *
     * <p>These two directions have to agree for the round trip the class documents to hold, so they share this
     * one predicate rather than each testing a {@code Type} of its own. The decision is made from the
     * property's <b>declared</b> type, never from the runtime class of its value - see {@link #putDeep}; the write
     * side's {@code isNestedBeanValue} additionally lets a value whose own class is not a bean class veto it.</p>
     *
     * @param propInfo the property being classified
     * @return {@code true} if the property is treated as a nested bean
     */
    private static boolean isNestedBeanProp(final PropInfo propInfo) {
        return propInfo.jsonXmlType.isBean();
    }

    private static boolean isNestedBeanValue(final PropInfo propInfo, final Object propValue) {
        return propValue != null && isNestedBeanProp(propInfo) && isBeanClass(propValue.getClass());
    }

    /**
     * Emits one already-read property into a <i>deep</i> bean-to-map result.
     *
     * <p>Whether the value is nested is decided by the property's <b>declared</b> type, not by the runtime
     * class of {@code propValue}: an {@code Object}- or interface-typed property is emitted as-is even when
     * it happens to hold a bean, while a value whose own class is not a bean class is emitted as-is even under a
     * bean-typed property (the runtime class can veto, never trigger, the expansion). That keeps the output shape a function of the bean class rather than of the
     * data, keeps it invertible by {@link #mapToBean(Map, Class)} (which gates on the same declared type),
     * and avoids expanding values such as {@link java.io.File}, whose useful state is not in its bean properties.
     * {@link Throwable} subclasses are excluded from the bean model altogether.</p>
     *
     * @param propInfo metadata for the property being emitted
     * @param propName the name to derive the key from
     * @param propValue the value already read from the bean
     * @param ignoreNullProperty whether {@code null}-valued properties of the nested bean are dropped
     * @param keyNamingPolicy the policy applied to the key
     * @param nestedMapSupplier creates the map for a nested bean; {@code null} means {@link java.util.LinkedHashMap}
     * @param output the map being filled
     */
    private static void putDeep(final PropInfo propInfo, final String propName, final Object propValue, final boolean ignoreNullProperty,
            final NamingPolicy keyNamingPolicy, final IntFunction<? extends Map<String, Object>> nestedMapSupplier, final Map<String, Object> output) {
        final String key = convertMapKey(propName, keyNamingPolicy);

        if (!isNestedBeanValue(propInfo, propValue)) {
            output.put(key, propValue);
        } else {
            output.put(key, nestedBeanToDeepMap(propValue, ignoreNullProperty, keyNamingPolicy, nestedMapSupplier));
        }
    }

    private static Map<String, Object> nestedBeanToDeepMap(final Object propValue, final boolean ignoreNullProperty, final NamingPolicy keyNamingPolicy,
            final IntFunction<? extends Map<String, Object>> nestedMapSupplier) {
        if (!enterDeepBean(propValue)) {
            throw new IllegalArgumentException("Cyclic bean reference cannot be converted to a map: " + ClassUtil.getCanonicalClassName(propValue.getClass()));
        }
        try {
            final ParserUtil.BeanInfo nestedBeanInfo = ParserUtil.getBeanInfo(propValue.getClass());
            final IntFunction<? extends Map<String, Object>> supplier = nestedMapSupplierOrDefault(nestedMapSupplier);
            final Map<String, Object> nested = N.requireNonNull(supplier.apply(nestedBeanInfo.propInfoList.size()), "mapSupplier returned null");

            deepBeanToMapAllBody(propValue, nestedBeanInfo, ignoreNullProperty, null, keyNamingPolicy, nestedMapSupplier, nested);
            return nested;
        } finally {
            exitDeepBean(propValue);
        }
    }

    /**
     * The supplier to build a nested bean's map with, defaulting to {@link java.util.LinkedHashMap}.
     *
     * @param nestedMapSupplier the caller's supplier, or {@code null}
     * @return a non-{@code null} supplier
     */
    private static IntFunction<? extends Map<String, Object>> nestedMapSupplierOrDefault(final IntFunction<? extends Map<String, Object>> nestedMapSupplier) {
        return nestedMapSupplier == null ? IntFunctions.ofLinkedHashMap() : nestedMapSupplier;
    }

    /**
     * Emits one already-read property into a <i>flat</i> bean-to-map result, recursing under a dotted key
     * when the property's declared type is a bean. See {@link #putDeep} for why the declared type decides.
     *
     * @param propInfo metadata for the property being emitted
     * @param propName the name to derive the key from
     * @param propValue the value already read from the bean
     * @param ignoreNullProperty whether {@code null}-valued properties of the nested bean are dropped
     * @param keyNamingPolicy the policy applied to the key
     * @param output the map being filled
     */
    private static void putFlat(final PropInfo propInfo, final String propName, final Object propValue, final boolean ignoreNullProperty,
            final NamingPolicy keyNamingPolicy, final Map<String, Object> output) {
        final String key = convertMapKey(propName, keyNamingPolicy);

        if (!isNestedBeanValue(propInfo, propValue)) {
            output.put(key, propValue);
        } else {
            beanToFlatMap(propValue, ignoreNullProperty, null, keyNamingPolicy, key, output);
        }
    }

    /**
     * Converts a bean object into a map with optional {@code null} property filtering.
     * The keys of the map are the property names of the bean, and the values are the corresponding property values of the bean.
     * If <i>ignoreNullProperty</i> is {@code true}, properties of the bean with {@code null} values will not be included in the map.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 25);
     *
     * // Include null properties
     * Beans.beanToMap(user, false);   // returns {name=John, age=25, active=null}
     *
     * // Ignore null properties
     * Beans.beanToMap(user, true);    // returns {name=John, age=25}
     * }</pre>
     *
     * @param bean the bean object to be converted into a map; if {@code null}, an empty map is returned.
     * @param ignoreNullProperty if {@code true}, properties with {@code null} values are excluded from the map.
     * @return a {@link java.util.LinkedHashMap} with the bean's property name-value pairs; never {@code null}.
     * @throws IllegalArgumentException if {@code bean} is not {@code null} and its class is not a bean class.
     */
    public static Map<String, Object> beanToMap(final Object bean, final boolean ignoreNullProperty) throws IllegalArgumentException {
        return beanToMap(bean, ignoreNullProperty, (Set<String>) null);
    }

    /**
     * Converts a bean object into a map with optional {@code null} property filtering and property exclusion.
     * The keys of the map are the property names of the bean, and the values are the corresponding property values of the bean.
     * If <i>ignoreNullProperty</i> is {@code true}, properties of the bean with {@code null} values will not be included in the map.
     * Properties whose names are included in the <i>ignoredPropNames</i> set will not be added to the map.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 25);
     * Set<String> ignoredProps = new HashSet<>(Arrays.asList("age"));
     *
     * // Ignore null properties and the "age" property
     * Beans.beanToMap(user, true, ignoredProps);
     * // returns {name=John} (active is null, age is ignored)
     * }</pre>
     *
     * @param bean the bean object to be converted into a map; if {@code null}, an empty map is returned.
     * @param ignoreNullProperty if {@code true}, properties with {@code null} values are excluded from the map.
     * @param ignoredPropNames a set of property names to exclude from the map; ignored if {@code null}.
     *        Each name is resolved the way a selected name is (case-insensitive, underscores ignored), so any
     *        accepted spelling of a property excludes it; a name matching no property excludes nothing.
     * @return a {@link java.util.LinkedHashMap} with the bean's property name-value pairs; never {@code null}.
     * @throws IllegalArgumentException if {@code bean} is not {@code null} and its class is not a bean class.
     */
    public static Map<String, Object> beanToMap(final Object bean, final boolean ignoreNullProperty, final Set<String> ignoredPropNames)
            throws IllegalArgumentException {
        return beanToMap(bean, ignoreNullProperty, ignoredPropNames, NamingPolicy.CAMEL_CASE);
    }

    /**
     * Converts a bean object into a map with optional {@code null} property filtering and property exclusion.
     * The keys of the map are the property names of the bean, and the values are the corresponding property values of the bean.
     * If <i>ignoreNullProperty</i> is {@code true}, properties of the bean with {@code null} values will not be included in the map.
     * Properties whose names are included in the <i>ignoredPropNames</i> set will not be added to the map.
     * The map is created by the provided <i>mapSupplier</i>.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example with custom map type
     * User user = new User();
     * user.setName("John");
     * user.setAge(null);
     * user.setEmail("john@example.com");
     *
     * Set<String> ignoredProps = new HashSet<>(Arrays.asList("password"));
     *
     * // Create TreeMap ignoring null properties
     * TreeMap<String, Object> sortedMap = Beans.beanToMap(user, true, ignoredProps, IntFunctions.<String, Object> ofTreeMap());
     * // sortedMap: {email=john@example.com, name=John} (sorted by key)
     * }</pre>
     *
     * @param <M> the type of the map to be returned.
     * @param bean the bean object to be converted into a map; if {@code null}, an empty map is returned.
     * @param ignoreNullProperty if {@code true}, properties with {@code null} values are excluded from the map.
     * @param ignoredPropNames a set of property names to exclude from the map; ignored if {@code null}.
     *        Each name is resolved the way a selected name is (case-insensitive, underscores ignored), so any
     *        accepted spelling of a property excludes it; a name matching no property excludes nothing.
     * @param mapSupplier a function that creates a new Map instance given an initial capacity.
     * @return a map of the specified type with the bean's property name-value pairs; never {@code null}.
     * @throws IllegalArgumentException if {@code mapSupplier} is {@code null}, or if {@code bean} is not {@code null} and its class is not a bean
     *         class.
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}.
     */
    public static <M extends Map<String, Object>> M beanToMap(final Object bean, final boolean ignoreNullProperty, final Set<String> ignoredPropNames,
            final IntFunction<? extends M> mapSupplier) throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        return beanToMap(bean, ignoreNullProperty, ignoredPropNames, NamingPolicy.CAMEL_CASE, mapSupplier);
    }

    /**
     * Converts a bean object into a map with optional {@code null} property filtering, property exclusion, and key naming policy.
     * The keys of the map are the property names of the bean, and the values are the corresponding property values of the bean.
     * If <i>ignoreNullProperty</i> is {@code true}, properties of the bean with {@code null} values will not be included in the map.
     * Properties whose names are included in the <i>ignoredPropNames</i> set will not be added to the map.
     * The keys of the map are formatted according to the provided <i>keyNamingPolicy</i>.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example with naming policy
     * User user = new User();
     * user.setFirstName("John");
     * user.setLastName("Doe");
     * user.setAge(null);
     *
     * Set<String> ignoredProps = new HashSet<>();
     *
     * // Convert to snake_case, ignoring null properties
     * Map<String, Object> snakeMap = Beans.beanToMap(user, true, ignoredProps,
     *     NamingPolicy.SNAKE_CASE);
     * // snakeMap: {first_name=John, last_name=Doe}
     * // age is not included because it's null
     * }</pre>
     *
     * @param bean the bean object to be converted into a map; if {@code null}, an empty map is returned.
     * @param ignoreNullProperty if {@code true}, properties with {@code null} values are excluded from the map.
     * @param ignoredPropNames a set of property names to exclude from the map; ignored if {@code null}.
     *        Each name is resolved the way a selected name is (case-insensitive, underscores ignored), so any
     *        accepted spelling of a property excludes it; a name matching no property excludes nothing.
     * @param keyNamingPolicy the naming policy applied to map keys; if {@code null}, defaults to
     *        {@link NamingPolicy#CAMEL_CASE}. {@link NamingPolicy#CAMEL_CASE} and {@link NamingPolicy#NO_CHANGE}
     *        both emit the bean's property names unchanged &mdash; see the class documentation.
     * @return a {@link java.util.LinkedHashMap} with the bean's property name-value pairs; never {@code null}.
     * @throws IllegalArgumentException if {@code bean} is not {@code null} and its class is not a bean class.
     */
    public static Map<String, Object> beanToMap(final Object bean, final boolean ignoreNullProperty, final Set<String> ignoredPropNames,
            final NamingPolicy keyNamingPolicy) throws IllegalArgumentException {
        return beanToMap(bean, ignoreNullProperty, ignoredPropNames, keyNamingPolicy, IntFunctions.ofLinkedHashMap());
    }

    /**
     * Converts a bean object into a map with optional {@code null} property filtering, property exclusion, and key naming policy.
     * The keys of the map are the property names of the bean, and the values are the corresponding property values of the bean.
     * Properties can be filtered based on {@code null} values, excluded by name, and keys can be transformed using a naming policy.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example with all options
     * User user = new User();
     * user.setFirstName("John");
     * user.setLastName("Doe");
     * user.setAge(null);
     * user.setPassword("secret");
     *
     * Set<String> ignoredProps = new HashSet<>(Arrays.asList("password"));
     *
     * // Create custom map with snake_case keys, ignoring nulls and password
     * TreeMap<String, Object> customMap = Beans.beanToMap(user, true, ignoredProps,
     *     NamingPolicy.SNAKE_CASE, size -> new TreeMap<>());
     * // customMap: {first_name=John, last_name=Doe}
     * }</pre>
     *
     * @param <M> the type of the map to be returned.
     * @param bean the bean object to be converted into a map; if {@code null}, an empty map is returned.
     * @param ignoreNullProperty if {@code true}, properties with {@code null} values are excluded from the map.
     * @param ignoredPropNames a set of property names to exclude from the map; ignored if {@code null}.
     *        Each name is resolved the way a selected name is (case-insensitive, underscores ignored), so any
     *        accepted spelling of a property excludes it; a name matching no property excludes nothing.
     * @param keyNamingPolicy the naming policy applied to map keys; if {@code null}, defaults to
     *        {@link NamingPolicy#CAMEL_CASE}. {@link NamingPolicy#CAMEL_CASE} and {@link NamingPolicy#NO_CHANGE}
     *        both emit the bean's property names unchanged &mdash; see the class documentation.
     * @param mapSupplier a function that creates a new Map instance given an initial capacity.
     * @return a map of the specified type with the bean's property name-value pairs; never {@code null}.
     * @throws IllegalArgumentException if {@code mapSupplier} is {@code null}, or if {@code bean} is not {@code null} and its class is not a bean
     *         class.
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}.
     */
    public static <M extends Map<String, Object>> M beanToMap(final Object bean, final boolean ignoreNullProperty, final Set<String> ignoredPropNames,
            final NamingPolicy keyNamingPolicy, final IntFunction<? extends M> mapSupplier) throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        if (bean == null) {
            return N.requireNonNull(mapSupplier.apply(0), "mapSupplier returned null");
        }

        final ParserUtil.BeanInfo beanInfo = ParserUtil.getBeanInfo(bean.getClass());
        final int initCapacity = N.max(0, beanInfo.propInfoList.size() - N.size(ignoredPropNames));
        final M output = N.requireNonNull(mapSupplier.apply(initCapacity), "mapSupplier returned null");

        beanToMap(bean, beanInfo, ignoreNullProperty, ignoredPropNames, keyNamingPolicy, output);

        return output;
    }

    /**
     * Converts a bean object into a map and stores the result in the provided map.
     * The keys of the map are the property names of the bean, and the values are the corresponding property values of the bean.
     * If <i>ignoreNullProperty</i> is {@code true}, properties of the bean with {@code null} values will not be included in the map.
     * The result is stored in the provided output map.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 25);
     *
     * Map<String, Object> existingMap = new HashMap<>();
     * existingMap.put("id", 123);
     *
     * // Add properties to existing map, ignoring nulls
     * Beans.beanToMap(user, true, existingMap); // existingMap contains name=John, age=25 (active omitted; id=123 preserved)
     * }</pre>
     *
     * @param bean the bean object to be converted into a map; if {@code null}, the output map is not modified.
     * @param ignoreNullProperty if {@code true}, properties with {@code null} values are not added to the output map.
     * @param output the map into which the bean's properties will be put. Existing entries are preserved unless overwritten by a generated key. Must
     *        not be {@code null}.
     * @throws IllegalArgumentException if {@code output} is {@code null},
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     */
    public static void beanToMap(final Object bean, final boolean ignoreNullProperty, final Map<String, Object> output) throws IllegalArgumentException {
        beanToMap(bean, ignoreNullProperty, null, output);
    }

    /**
     * Converts a bean object into a map and stores the result in the provided map.
     * The keys of the map are the property names of the bean, and the values are the corresponding property values of the bean.
     * If <i>ignoreNullProperty</i> is {@code true}, properties of the bean with {@code null} values will not be included in the map.
     * Properties whose names are included in the <i>ignoredPropNames</i> set will not be added to the map.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 25);
     * user.setActive(true);
     *
     * Map<String, Object> existingMap = new HashMap<>();
     * Set<String> ignoredProps = new HashSet<>(Arrays.asList("active"));
     *
     * Beans.beanToMap(user, true, ignoredProps, existingMap);
     * // existingMap: {name=John, age=25} (active is ignored)
     * }</pre>
     *
     * @param bean the bean object to be converted into a map; if {@code null}, the output map is not modified.
     * @param ignoreNullProperty if {@code true}, properties with {@code null} values are not added to the output map.
     * @param ignoredPropNames a set of property names to exclude from the output map; ignored if {@code null}.
     *        Each name is resolved the way a selected name is (case-insensitive, underscores ignored), so any
     *        accepted spelling of a property excludes it; a name matching no property excludes nothing.
     * @param output the map into which the bean's properties will be put. Existing entries are preserved unless overwritten by a generated key. Must
     *        not be {@code null}.
     * @throws IllegalArgumentException if {@code output} is {@code null},
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     */
    public static void beanToMap(final Object bean, final boolean ignoreNullProperty, final Set<String> ignoredPropNames, final Map<String, Object> output)
            throws IllegalArgumentException {
        beanToMap(bean, ignoreNullProperty, ignoredPropNames, NamingPolicy.CAMEL_CASE, output);
    }

    /**
     * Converts a bean object into a map and stores the result in the provided map with optional {@code null} property filtering and property exclusion.
     * The keys of the map are the property names of the bean, and the values are the corresponding property values of the bean.
     * The keys are named according to the provided naming policy.
     * The output map is provided as a parameter and will be filled with the bean's properties.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example with all options and output map
     * User user = new User();
     * user.setFirstName("John");
     * user.setLastName("Doe");
     * user.setAge(null);
     * user.setPassword("secret");
     *
     * Map<String, Object> outputMap = new LinkedHashMap<>();
     * Set<String> ignoredProps = new HashSet<>(Arrays.asList("password"));
     *
     * // Fill output map with snake_case keys, ignoring nulls and password
     * Beans.beanToMap(user, true, ignoredProps,
     *     NamingPolicy.SNAKE_CASE, outputMap);
     * // outputMap: {first_name=John, last_name=Doe}
     * }</pre>
     *
     * @param bean the bean object to be converted into a map; if {@code null}, the output map is not modified.
     * @param ignoreNullProperty if {@code true}, properties with {@code null} values are not added to the output map.
     * @param ignoredPropNames a set of property names to exclude from the output map; ignored if {@code null}.
     *        Each name is resolved the way a selected name is (case-insensitive, underscores ignored), so any
     *        accepted spelling of a property excludes it; a name matching no property excludes nothing.
     * @param keyNamingPolicy the naming policy applied to map keys; if {@code null}, defaults to
     *        {@link NamingPolicy#CAMEL_CASE}. {@link NamingPolicy#CAMEL_CASE} and {@link NamingPolicy#NO_CHANGE}
     *        both emit the bean's property names unchanged &mdash; see the class documentation.
     * @param output the map into which the bean's properties will be put. Existing entries are preserved unless overwritten by a generated key. Must
     *        not be {@code null}.
     * @throws IllegalArgumentException if {@code output} is {@code null},
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     */
    public static void beanToMap(final Object bean, final boolean ignoreNullProperty, final Set<String> ignoredPropNames, final NamingPolicy keyNamingPolicy,
            final Map<String, Object> output) throws IllegalArgumentException {
        N.checkArgNotNull(output, cs.output);

        if (bean == null) {
            return;
        }

        beanToMap(bean, ParserUtil.getBeanInfo(bean.getClass()), ignoreNullProperty, ignoredPropNames, keyNamingPolicy, output);
    }

    private static void beanToMap(final Object bean, final BeanInfo beanInfo, final boolean ignoreNullProperty, final Set<String> ignoredPropNames,
            NamingPolicy keyNamingPolicy, final Map<String, Object> output) {
        keyNamingPolicy = keyNamingPolicy == null ? NamingPolicy.CAMEL_CASE : keyNamingPolicy;
        final boolean isCamelCaseOrNoChange = isVerbatimKeyPolicy(keyNamingPolicy);
        final Set<String> canonicalIgnoredPropNames = canonicalPropNames(beanInfo, ignoredPropNames);
        final boolean hasIgnoredPropNames = canonicalIgnoredPropNames != null;

        String propName = null;
        Object propValue = null;

        for (final ParserUtil.PropInfo propInfo : beanInfo.propInfoList) {
            propName = propInfo.name;

            if (hasIgnoredPropNames && canonicalIgnoredPropNames.contains(propName)) {
                continue;
            }

            propValue = propInfo.getPropValue(bean);

            if (ignoreNullProperty && (propValue == null)) {
                continue;
            }

            output.put(isCamelCaseOrNoChange ? propName : convertPropName(propName, keyNamingPolicy), propValue);
        }
    }

    /**
     * Converts the provided bean into a Map where the keys are the property names of the bean and the values are the corresponding property values.
     * This method recursively converts non-null properties declared as nested bean types into maps;
     * see the class documentation for property types that remain unchanged.
     * The resulting map uses LinkedHashMap to preserve property order.
     * By default, properties with {@code null} values are omitted.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example with nested beans
     * User user = new User();
     * user.setName("John");
     * Address address = new Address();
     * address.setCity("New York");
     * address.setZipCode("10001");
     * user.setAddress(address);
     *
     * Map<String, Object> deepMap = Beans.deepBeanToMap(user);
     * // deepMap: {
     * //   name=John,
     * //   address={city=New York, zipCode=10001}
     * // }
     * // Note: address is converted to a Map, not kept as Address object
     * }</pre>
     *
     * @param bean the bean to be converted into a Map; if {@code null}, an empty map is returned.
     * @return a {@link java.util.LinkedHashMap} representation of the provided bean; never {@code null}.
     * @throws IllegalArgumentException if the traversed bean graph contains a reference cycle,
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     * @see #deepBeanToMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static Map<String, Object> deepBeanToMap(final Object bean) throws IllegalArgumentException {
        return deepBeanToMap(bean, IntFunctions.ofLinkedHashMap());
    }

    /**
     * Converts the provided bean into a Map where the keys are the property names of the bean and the values are the corresponding property values.
     * This method recursively converts non-null properties declared as nested bean types into maps;
     * see the class documentation for property types that remain unchanged.
     * The map type is determined by the provided mapSupplier.
     * By default, properties with {@code null} values are omitted.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example with custom map type
     * User user = new User();
     * user.setName("John");
     * Address address = new Address();
     * address.setCity("New York");
     * user.setAddress(address);
     * // Using TreeMap for sorted keys
     * TreeMap<String, Object> sortedDeepMap = Beans.deepBeanToMap(user, IntFunctions.<String, Object> ofTreeMap());
     * // sortedDeepMap: {
     * //   address={city=New York},
     * //   name=John
     * // } (sorted by key)
     * }</pre>
     *
     * @param <M> the type of the Map to which the bean will be converted.
     * @param bean the bean to be converted into a Map; if {@code null}, an empty map is returned.
     * @param mapSupplier a supplier function to create the Map instance. It is used for <i>every</i> map the
     *        conversion creates, including the nested map of each nested bean.
     * @return a Map of the specified type representing the provided bean; never {@code null}.
     * @throws IllegalArgumentException if {@code mapSupplier} is {@code null}, or if the traversed bean graph contains a reference cycle, or if
     *         {@code bean} is not {@code null} and its class is not a bean class.
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}.
     * @see #deepBeanToMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static <M extends Map<String, Object>> M deepBeanToMap(final Object bean, final IntFunction<? extends M> mapSupplier)
            throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        return deepBeanToMap(bean, null, mapSupplier);
    }

    /**
     * Converts the provided bean into a Map where the keys are the property names of the bean and the values are the corresponding property values.
     * This method recursively converts non-null properties declared as nested bean types into maps;
     * see the class documentation for property types that remain unchanged.
     * Only properties specified in selectPropNames are included. If {@code selectPropNames} is
     * {@code null}, all non-{@code null} properties are included. If it is empty, no properties
     * are included.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example with selected properties
     * User user = new User();
     * user.setName("John");
     * user.setAge(25);
     * Address address = new Address();
     * address.setCity("New York");
     * user.setAddress(address);
     *
     * Collection<String> props = Arrays.asList("name", "address");
     * Map<String, Object> selectedDeepMap = Beans.deepBeanToMap(user, props);
     * // selectedDeepMap: {
     * //   name=John,
     * //   address={city=New York}
     * // }
     * // age is not included
     * }</pre>
     *
     * @param bean the bean to be converted into a Map; if {@code null}, an empty map is returned.
     * @param selectPropNames a collection of property names to be included during the conversion process.
     *        If {@code null}, all non-{@code null} properties are included. If empty, no properties
     *        are included. In selection mode, selected top-level properties are included even when
     *        {@code null}, while {@code null} properties inside nested beans are always omitted.
     *        <br>A selected nested bean whose every property is {@code null} therefore comes back as an empty
     *        nested map rather than being dropped; the {@code beanToFlatMap} twin, which cannot represent an
     *        empty nested object in a flat key space, drops it instead. Use {@link Beans#mapBuilder(Object)},
     *        whose null policy applies at every level, when the nested {@code null}s must survive.
     * @return a {@link java.util.LinkedHashMap} representation of the provided bean; never {@code null}.
     * @throws IllegalArgumentException if a selected property does not exist, or if the traversed bean graph contains a reference cycle,
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     * @see #deepBeanToMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static Map<String, Object> deepBeanToMap(final Object bean, final Collection<String> selectPropNames) throws IllegalArgumentException {
        return deepBeanToMap(bean, selectPropNames, IntFunctions.ofLinkedHashMap());
    }

    /**
     * Converts the provided bean into a Map where the keys are the property names of the bean and the values are the corresponding property values.
     * This method recursively converts non-null properties declared as nested bean types into maps;
     * see the class documentation for property types that remain unchanged.
     * Only properties specified in selectPropNames are included, and the map type is determined by mapSupplier.
     * If {@code selectPropNames} is {@code null}, all non-{@code null} properties are included.
     * If it is empty, no properties are included.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example with selected properties and custom map
     * User user = new User();
     * user.setName("John");
     * Address address = new Address();
     * address.setCity("New York");
     * address.setZipCode("10001");
     * user.setAddress(address);
     *
     * Collection<String> props = Arrays.asList("name", "address");
     * Map<String, Object> customDeepMap = Beans.deepBeanToMap(user, props, IntFunctions.<String, Object> ofMap());
     * // customDeepMap: {
     * //   name=John,
     * //   address={city=New York, zipCode=10001}
     * // }
     * }</pre>
     *
     * @param <M> the type of the Map to which the bean will be converted.
     * @param bean the bean to be converted into a Map; if {@code null}, an empty map is returned.
     * @param selectPropNames a collection of property names to be included during the conversion process.
     *        If {@code null}, all non-{@code null} properties are included. If empty, no properties
     *        are included. In selection mode, selected top-level properties are included even when
     *        {@code null}, while {@code null} properties inside nested beans are always omitted.
     *        <br>A selected nested bean whose every property is {@code null} therefore comes back as an empty
     *        nested map rather than being dropped; the {@code beanToFlatMap} twin, which cannot represent an
     *        empty nested object in a flat key space, drops it instead. Use {@link Beans#mapBuilder(Object)},
     *        whose null policy applies at every level, when the nested {@code null}s must survive.
     * @param mapSupplier a supplier function to create the Map instance. It is used for <i>every</i> map the
     *        conversion creates, including the nested map of each nested bean.
     * @return a Map of the specified type representing the provided bean; never {@code null}.
     * @throws IllegalArgumentException if a selected property does not exist, or if {@code mapSupplier} is {@code null}, or if the traversed bean
     *         graph contains a reference cycle, or if {@code bean} is not {@code null} and its class is not a bean class.
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}.
     * @see #deepBeanToMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static <M extends Map<String, Object>> M deepBeanToMap(final Object bean, final Collection<String> selectPropNames,
            final IntFunction<? extends M> mapSupplier) throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        return deepBeanToMap(bean, selectPropNames, NamingPolicy.CAMEL_CASE, mapSupplier);
    }

    /**
     * Converts the provided bean into a Map where the keys are the property names of the bean and the values are the corresponding property values.
     * This method recursively converts non-null properties declared as nested bean types into maps;
     * see the class documentation for property types that remain unchanged.
     * If {@code selectPropNames} is {@code null}, all non-{@code null} properties are included.
     * If it is empty, no properties are included.
     * The keys in the map are transformed according to the specified naming policy.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example with naming policy
     * User user = new User();
     * user.setFirstName("John");
     * Address address = new Address();
     * address.setStreetName("Main St");
     * user.setHomeAddress(address);
     *
     * Collection<String> props = Arrays.asList("firstName", "homeAddress");
     * Map<String, Object> snakeMap = Beans.deepBeanToMap(user, props,
     *     NamingPolicy.SNAKE_CASE, LinkedHashMap::new);
     * // snakeMap: {
     * //   first_name=John,
     * //   home_address={street_name=Main St}
     * // }
     * // Note: nested properties are also converted
     * }</pre>
     *
     * @param <M> the type of the Map to which the bean will be converted.
     * @param bean the bean to be converted into a Map; if {@code null}, an empty map is returned.
     * @param selectPropNames a collection of property names to be included during the conversion process.
     *        If {@code null}, all non-{@code null} properties are included. If empty, no properties
     *        are included. In selection mode, selected top-level properties are included even when
     *        {@code null}, while {@code null} properties inside nested beans are always omitted.
     *        <br>A selected nested bean whose every property is {@code null} therefore comes back as an empty
     *        nested map rather than being dropped; the {@code beanToFlatMap} twin, which cannot represent an
     *        empty nested object in a flat key space, drops it instead. Use {@link Beans#mapBuilder(Object)},
     *        whose null policy applies at every level, when the nested {@code null}s must survive.
     * @param keyNamingPolicy the naming policy applied to map keys; if {@code null}, defaults to
     *        {@link NamingPolicy#CAMEL_CASE}. {@link NamingPolicy#CAMEL_CASE} and {@link NamingPolicy#NO_CHANGE}
     *        both emit the bean's property names unchanged &mdash; see the class documentation.
     * @param mapSupplier a supplier function to create the Map instance into which the bean properties will be
     *        put. It is used for <i>every</i> map the conversion creates, including the nested map of each
     *        nested bean.
     * @return a Map of the specified type representing the provided bean; never {@code null}.
     * @throws IllegalArgumentException if a selected property does not exist, or if {@code mapSupplier} is {@code null}, or if the traversed bean
     *         graph contains a reference cycle, or if {@code bean} is not {@code null} and its class is not a bean class.
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}.
     */
    public static <M extends Map<String, Object>> M deepBeanToMap(final Object bean, final Collection<String> selectPropNames,
            final NamingPolicy keyNamingPolicy, final IntFunction<? extends M> mapSupplier) throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        if (bean == null) {
            return N.requireNonNull(mapSupplier.apply(0), "mapSupplier returned null");
        }

        final ParserUtil.BeanInfo beanInfo = ParserUtil.getBeanInfo(bean.getClass());

        if (selectPropNames == null) {
            if (!enterDeepBean(bean)) {
                throw new IllegalArgumentException("Cyclic bean reference cannot be converted to a map: " + ClassUtil.getCanonicalClassName(bean.getClass()));
            }
            try {
                final M output = N.requireNonNull(mapSupplier.apply(beanInfo.propInfoList.size()), "mapSupplier returned null");
                deepBeanToMapAllBody(bean, beanInfo, true, null, keyNamingPolicy, mapSupplier, output);
                return output;
            } finally {
                exitDeepBean(bean);
            }
        }

        final List<PropInfo> selectedProps = resolveSelectedProps(beanInfo, selectPropNames);

        if (!enterDeepBean(bean)) {
            throw new IllegalArgumentException("Cyclic bean reference cannot be converted to a map: " + ClassUtil.getCanonicalClassName(bean.getClass()));
        }
        try {
            final M output = N.requireNonNull(mapSupplier.apply(selectedProps.size()), "mapSupplier returned null");
            deepBeanToMapSelectedProps(bean, selectedProps, true, keyNamingPolicy, mapSupplier, output);
            return output;
        } finally {
            exitDeepBean(bean);
        }
    }

    /**
     * Converts the provided bean into a Map where the keys are the property names of the bean and the values are the corresponding property values.
     * This method recursively converts non-null properties declared as nested bean types into maps;
     * see the class documentation for property types that remain unchanged.
     * By default, only non-{@code null} properties are included and stored in the provided output map.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example with output map
     * User user = new User();
     * user.setName("John");
     * Address address = new Address();
     * address.setCity("New York");
     * user.setAddress(address);
     *
     * Map<String, Object> existingMap = new HashMap<>();
     * existingMap.put("id", 123);
     *
     * Beans.deepBeanToMap(user, existingMap);
     * // existingMap: {
     * //   id=123,
     * //   name=John,
     * //   address={city=New York}
     * // }
     * }</pre>
     *
     * @param bean the bean to be converted into a Map; if {@code null}, the output map is not modified.
     * @param output the map into which the bean's properties will be put. Nested beans become {@link java.util.LinkedHashMap}s, since this overload
     *        is given a map rather than a supplier; use an overload taking a {@code mapSupplier} to control the nested map type as well. Must not be
     *        {@code null}.
     *        The conversion is not atomic: if it throws (a reference cycle, or a getter that throws), {@code output}
     *        may already hold the entries written before the failure.
     * @throws IllegalArgumentException if {@code output} is {@code null}, or if the traversed bean graph contains a reference cycle,
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     * @see #deepBeanToMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static void deepBeanToMap(final Object bean, final Map<String, Object> output) throws IllegalArgumentException {
        deepBeanToMap(bean, null, output);
    }

    /**
     * Converts the provided bean into a Map where the keys are the property names of the bean and the values are the corresponding property values.
     * This method recursively converts non-null properties declared as nested bean types into maps;
     * see the class documentation for property types that remain unchanged.
     * Only properties specified in selectPropNames are included and stored in the provided output map.
     * If {@code selectPropNames} is {@code null}, all non-{@code null} properties are included.
     * If it is empty, no properties are included.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example with selected properties and output map
     * User user = new User();
     * user.setName("John");
     * user.setAge(25);
     * Address address = new Address();
     * address.setCity("New York");
     * user.setAddress(address);
     *
     * Map<String, Object> outputMap = new LinkedHashMap<>();
     * Collection<String> props = Arrays.asList("name", "address");
     *
     * Beans.deepBeanToMap(user, props, outputMap);
     * // outputMap: {
     * //   name=John,
     * //   address={city=New York}
     * // }
     * }</pre>
     *
     * @param bean the bean to be converted into a Map; if {@code null}, the output map is not modified.
     * @param selectPropNames a collection of property names to be included during the conversion process.
     *        If {@code null}, all non-{@code null} properties are included. If empty, no properties
     *        are included. In selection mode, selected top-level properties are included even when
     *        {@code null}, while {@code null} properties inside nested beans are always omitted.
     *        <br>A selected nested bean whose every property is {@code null} therefore comes back as an empty
     *        nested map rather than being dropped; the {@code beanToFlatMap} twin, which cannot represent an
     *        empty nested object in a flat key space, drops it instead. Use {@link Beans#mapBuilder(Object)},
     *        whose null policy applies at every level, when the nested {@code null}s must survive.
     * @param output the map into which the bean's properties will be put. Nested beans become {@link java.util.LinkedHashMap}s, since this overload
     *        is given a map rather than a supplier; use an overload taking a {@code mapSupplier} to control the nested map type as well. Must not be
     *        {@code null}.
     *        The conversion is not atomic: if it throws (a reference cycle, or a getter that throws), {@code output}
     *        may already hold the entries written before the failure.
     * @throws IllegalArgumentException if {@code output} is {@code null}, or if a selected property does not exist, or if the traversed bean graph contains a
     *         reference cycle,
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     * @see #deepBeanToMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static void deepBeanToMap(final Object bean, final Collection<String> selectPropNames, final Map<String, Object> output)
            throws IllegalArgumentException {
        deepBeanToMap(bean, selectPropNames, NamingPolicy.CAMEL_CASE, output);
    }

    /**
     * Converts the provided bean into a Map where the keys are the property names of the bean and the values are the corresponding property values.
     * This method recursively converts non-null properties declared as nested bean types into maps;
     * see the class documentation for property types that remain unchanged.
     * Only properties specified in selectPropNames are included, keys are transformed according to the naming policy, and results are stored in the output map.
     * If {@code selectPropNames} is {@code null}, all non-{@code null} properties are included.
     * If it is empty, no properties are included.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example with all options
     * User user = new User();
     * user.setFirstName("John");
     * Address address = new Address();
     * address.setStreetName("Main St");
     * user.setHomeAddress(address);
     *
     * Map<String, Object> outputMap = new LinkedHashMap<>();
     * Collection<String> props = Arrays.asList("firstName", "homeAddress");
     *
     * Beans.deepBeanToMap(user, props,
     *     NamingPolicy.SNAKE_CASE, outputMap);
     * // outputMap: {
     * //   first_name=John,
     * //   home_address={street_name=Main St}
     * // }
     * }</pre>
     *
     * @param bean the bean to be converted into a Map; if {@code null}, the output map is not modified.
     * @param selectPropNames a collection of property names to be included during the conversion process.
     *        If {@code null}, all non-{@code null} properties are included. If empty, no properties
     *        are included. In selection mode, selected top-level properties are included even when
     *        {@code null}, while {@code null} properties inside nested beans are always omitted.
     *        <br>A selected nested bean whose every property is {@code null} therefore comes back as an empty
     *        nested map rather than being dropped; the {@code beanToFlatMap} twin, which cannot represent an
     *        empty nested object in a flat key space, drops it instead. Use {@link Beans#mapBuilder(Object)},
     *        whose null policy applies at every level, when the nested {@code null}s must survive.
     * @param keyNamingPolicy the naming policy applied to map keys; if {@code null}, defaults to
     *        {@link NamingPolicy#CAMEL_CASE}. {@link NamingPolicy#CAMEL_CASE} and {@link NamingPolicy#NO_CHANGE}
     *        both emit the bean's property names unchanged &mdash; see the class documentation.
     * @param output the map into which the bean's properties will be put. Nested beans become {@link java.util.LinkedHashMap}s, since this overload
     *        is given a map rather than a supplier; use an overload taking a {@code mapSupplier} to control the nested map type as well. Must not be
     *        {@code null}.
     *        The conversion is not atomic: if it throws (a reference cycle, or a getter that throws), {@code output}
     *        may already hold the entries written before the failure.
     * @throws IllegalArgumentException if {@code output} is {@code null}, or if a selected property does not exist, or if the traversed bean graph contains a
     *         reference cycle,
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     * @see #deepBeanToMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static void deepBeanToMap(final Object bean, final Collection<String> selectPropNames, final NamingPolicy keyNamingPolicy,
            final Map<String, Object> output) throws IllegalArgumentException {
        N.checkArgNotNull(output, cs.output);

        deepBeanToMapSelected(bean, selectPropNames, true, keyNamingPolicy, null, output);
    }

    /**
     * The shared body of the selection-based {@code deepBeanToMap} overloads.
     *
     * @param bean the bean to convert; {@code null} leaves {@code output} untouched
     * @param selectPropNames the properties to emit, or {@code null} for "all, minus nulls"
     * @param nestedIgnoreNullProperty whether {@code null} properties of a <i>nested</i> bean are dropped. The
     *        public selection overloads pass {@code true} (their documented behaviour); {@link BeanMapBuilder}
     *        passes its own {@code skipNulls} so that its null policy is the same at every level
     * @param keyNamingPolicy the policy applied to the keys
     * @param nestedMapSupplier creates the map for a nested bean; {@code null} means {@link java.util.LinkedHashMap}
     * @param output the map being filled
     * @throws IllegalArgumentException if the class of a non-{@code null} {@code bean} is not a bean class, if a selected
     *         property does not exist, or if the traversed bean graph is cyclic
     */
    private static void deepBeanToMapSelected(final Object bean, final Collection<String> selectPropNames, final boolean nestedIgnoreNullProperty,
            final NamingPolicy keyNamingPolicy, final IntFunction<? extends Map<String, Object>> nestedMapSupplier, final Map<String, Object> output)
            throws IllegalArgumentException {
        if (bean == null) {
            return;
        }

        if (selectPropNames == null) {
            deepBeanToMapAll(bean, nestedIgnoreNullProperty, null, keyNamingPolicy, nestedMapSupplier, output);
        } else {
            final ParserUtil.BeanInfo beanInfo = ParserUtil.getBeanInfo(bean.getClass());
            final List<PropInfo> selectedProps = resolveSelectedProps(beanInfo, selectPropNames);

            // Track the root bean on the visited stack so a selected nested bean pointing back to `bean`
            // is rejected as a cycle on the first revisit instead of converting `bean` a second time.
            if (!enterDeepBean(bean)) {
                throw new IllegalArgumentException("Cyclic bean reference cannot be converted to a map: " + ClassUtil.getCanonicalClassName(bean.getClass()));
            }
            try {
                deepBeanToMapSelectedProps(bean, selectedProps, nestedIgnoreNullProperty, keyNamingPolicy, nestedMapSupplier, output);
            } finally {
                exitDeepBean(bean);
            }
        }
    }

    private static void deepBeanToMapSelectedProps(final Object bean, final List<PropInfo> selectedProps, final boolean nestedIgnoreNullProperty,
            final NamingPolicy keyNamingPolicy, final IntFunction<? extends Map<String, Object>> nestedMapSupplier, final Map<String, Object> output) {
        for (final PropInfo propInfo : selectedProps) {
            putDeep(propInfo, propInfo.name, propInfo.getPropValue(bean), nestedIgnoreNullProperty, keyNamingPolicy, nestedMapSupplier, output);
        }
    }

    /**
     * Converts the provided bean into a Map where the keys are the property names of the bean and the values are the corresponding property values.
     * This method recursively converts non-null properties declared as nested bean types into maps;
     * see the class documentation for property types that remain unchanged.
     * Whether {@code null} values are included is controlled by {@code ignoreNullProperty}.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Given a User bean with nested Address
     * User user = new User("John", 25, new Address("NYC", "10001"));
     * // result: {name=John, age=25, address={city=NYC, zipCode=10001}}
     * Map<String, Object> result = Beans.deepBeanToMap(user, false);
     *
     * // With ignoreNullProperty=true
     * User userWithNull = new User("Jane", null, null);
     * Map<String, Object> filtered = Beans.deepBeanToMap(userWithNull, true);
     * // filtered: {name=Jane} (null properties excluded)
     * }</pre>
     *
     * @param bean the bean object to be converted into a Map; if {@code null}, an empty map is returned.
     * @param ignoreNullProperty if {@code true}, properties with {@code null} values will not be included in the resulting Map.
     * @return a {@link java.util.LinkedHashMap} representation of the bean where nested beans are recursively converted to Maps; never {@code null}.
     * @throws IllegalArgumentException if the traversed bean graph contains a reference cycle,
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     * @see #deepBeanToMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static Map<String, Object> deepBeanToMap(final Object bean, final boolean ignoreNullProperty) throws IllegalArgumentException {
        return deepBeanToMap(bean, ignoreNullProperty, (Set<String>) null);
    }

    /**
     * Converts the provided bean into a Map where the keys are the property names of the bean and the values are the corresponding property values.
     * This method recursively converts non-null properties declared as nested bean types into maps;
     * see the class documentation for property types that remain unchanged.
     * Properties whose names are in the ignoredPropNames set will be excluded from the conversion.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Given a User bean with multiple properties
     * User user = new User("John", 25, "john@example.com", new Address("NYC"));
     * Set<String> ignored = new HashSet<>(Arrays.asList("email", "age"));
     * Map<String, Object> result = Beans.deepBeanToMap(user, false, ignored);
     * // result: {name=John, address={city=NYC}} (email and age excluded)
     * }</pre>
     *
     * @param bean the bean object to be converted into a Map; if {@code null}, an empty map is returned.
     * @param ignoreNullProperty if {@code true}, properties with {@code null} values will not be included in the resulting Map.
     * @param ignoredPropNames a set of property names to be ignored during the conversion process. Can be {@code null}.
     *        Each name is resolved the way a selected name is (case-insensitive, underscores ignored), so any
     *        accepted spelling of a property excludes it; a name matching no property excludes nothing.
     *        Applies to TOP-LEVEL property names only; properties inside nested beans are not matched.
     * @return a {@link java.util.LinkedHashMap} representation of the bean with specified properties excluded; never {@code null}.
     * @throws IllegalArgumentException if the traversed bean graph contains a reference cycle,
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     * @see #deepBeanToMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static Map<String, Object> deepBeanToMap(final Object bean, final boolean ignoreNullProperty, final Set<String> ignoredPropNames)
            throws IllegalArgumentException {
        return deepBeanToMap(bean, ignoreNullProperty, ignoredPropNames, NamingPolicy.CAMEL_CASE);
    }

    /**
     * Converts the provided bean into a Map where the keys are the property names of the bean and the values are the corresponding property values.
     * This method recursively converts non-null properties declared as nested bean types into maps;
     * see the class documentation for property types that remain unchanged.
     * The resulting Map type can be customized using the mapSupplier function.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a TreeMap instead of default LinkedHashMap
     * User user = new User("John", 25, new Address("NYC"));
     * TreeMap<String, Object> result = Beans.deepBeanToMap(user, false, null,
     *     size -> new TreeMap<>());
     * // result: TreeMap with {address={city=NYC}, age=25, name=John} (sorted keys)
     * }</pre>
     *
     * @param <M> the type of Map to be returned.
     * @param bean the bean object to be converted into a Map; if {@code null}, an empty map is returned.
     * @param ignoreNullProperty if {@code true}, properties with {@code null} values will not be included in the resulting Map.
     * @param ignoredPropNames a set of property names to be ignored during the conversion process.
     *        Each name is resolved the way a selected name is (case-insensitive, underscores ignored), so any
     *        accepted spelling of a property excludes it; a name matching no property excludes nothing.
     *        Applies to TOP-LEVEL property names only; properties inside nested beans are not matched.
     * @param mapSupplier a function that creates a new Map instance. The function argument is the initial
     *        capacity. It is used for <i>every</i> map the conversion creates, including the nested map of each
     *        nested bean.
     * @return a Map of the specified type containing the bean properties; never {@code null}.
     * @throws IllegalArgumentException if {@code mapSupplier} is {@code null}, or if the traversed bean graph contains a reference cycle, or if
     *         {@code bean} is not {@code null} and its class is not a bean class.
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}.
     * @see #deepBeanToMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static <M extends Map<String, Object>> M deepBeanToMap(final Object bean, final boolean ignoreNullProperty, final Set<String> ignoredPropNames,
            final IntFunction<? extends M> mapSupplier) throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        return deepBeanToMap(bean, ignoreNullProperty, ignoredPropNames, NamingPolicy.CAMEL_CASE, mapSupplier);
    }

    /**
     * Converts the provided bean into a Map where the keys are the property names of the bean and the values are the corresponding property values.
     * This method recursively converts non-null properties declared as nested bean types into maps;
     * see the class documentation for property types that remain unchanged.
     * The keys in the resulting Map can be transformed according to the specified naming policy.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Given a bean with camelCase properties
     * User user = new User();
     * user.setFirstName("John");
     * user.setLastName("Doe");
     *
     * Map<String, Object> snakeCase = Beans.deepBeanToMap(user, false, null,
     *     NamingPolicy.SNAKE_CASE);
     * // snakeCase: {first_name=John, last_name=Doe}
     *
     * Map<String, Object> upperCase = Beans.deepBeanToMap(user, false, null,
     *     NamingPolicy.SCREAMING_SNAKE_CASE);
     * // upperCase: {FIRST_NAME=John, LAST_NAME=Doe}
     * }</pre>
     *
     * @param bean the bean object to be converted into a Map; if {@code null}, an empty map is returned.
     * @param ignoreNullProperty if {@code true}, properties with {@code null} values will not be included in the resulting Map.
     * @param ignoredPropNames a set of property names to be ignored during the conversion process.
     *        Each name is resolved the way a selected name is (case-insensitive, underscores ignored), so any
     *        accepted spelling of a property excludes it; a name matching no property excludes nothing.
     *        Applies to TOP-LEVEL property names only; properties inside nested beans are not matched.
     * @param keyNamingPolicy the naming policy applied to map keys; if {@code null}, defaults to
     *        {@link NamingPolicy#CAMEL_CASE}. {@link NamingPolicy#CAMEL_CASE} and {@link NamingPolicy#NO_CHANGE}
     *        both emit the bean's property names unchanged &mdash; see the class documentation.
     * @return a {@link java.util.LinkedHashMap} representation of the bean with keys transformed according to the naming policy; never {@code null}.
     * @throws IllegalArgumentException if the traversed bean graph contains a reference cycle,
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     * @see #deepBeanToMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static Map<String, Object> deepBeanToMap(final Object bean, final boolean ignoreNullProperty, final Set<String> ignoredPropNames,
            final NamingPolicy keyNamingPolicy) throws IllegalArgumentException {
        return deepBeanToMap(bean, ignoreNullProperty, ignoredPropNames, keyNamingPolicy, IntFunctions.ofLinkedHashMap());
    }

    /**
     * Converts the provided bean into a Map where the keys are the property names of the bean and the values are the corresponding property values.
     * This method recursively converts non-null properties declared as nested bean types into maps;
     * see the class documentation for property types that remain unchanged.
     * Provides full control over the conversion process including naming policy and Map type.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Custom conversion with all options
     * User user = new User("John", (Integer) null, new Address("NYC"));
     * Set<String> ignored = new HashSet<>(Arrays.asList("internalId"));
     *
     * LinkedHashMap<String, Object> result = Beans.deepBeanToMap(user, true, ignored,
     *     NamingPolicy.SCREAMING_SNAKE_CASE,
     *     size -> new LinkedHashMap<>(size));
     * // result: {NAME=John, ADDRESS={CITY=NYC}} (ordered, uppercase with underscores)
     * }</pre>
     *
     * @param <M> the type of Map to be returned.
     * @param bean the bean object to be converted into a Map; if {@code null}, an empty map is returned.
     * @param ignoreNullProperty if {@code true}, properties with {@code null} values will not be included in the resulting Map.
     * @param ignoredPropNames a set of property names to be ignored during the conversion process.
     *        Each name is resolved the way a selected name is (case-insensitive, underscores ignored), so any
     *        accepted spelling of a property excludes it; a name matching no property excludes nothing.
     *        Applies to TOP-LEVEL property names only; properties inside nested beans are not matched.
     * @param keyNamingPolicy the naming policy applied to map keys; if {@code null}, defaults to
     *        {@link NamingPolicy#CAMEL_CASE}. {@link NamingPolicy#CAMEL_CASE} and {@link NamingPolicy#NO_CHANGE}
     *        both emit the bean's property names unchanged &mdash; see the class documentation.
     * @param mapSupplier a function that creates a new Map instance. The function argument is the initial
     *        capacity. It is used for <i>every</i> map the conversion creates, including the nested map of each
     *        nested bean.
     * @return a Map of the specified type with full customization applied; never {@code null}.
     * @throws IllegalArgumentException if {@code mapSupplier} is {@code null}, or if the traversed bean graph contains a reference cycle, or if
     *         {@code bean} is not {@code null} and its class is not a bean class.
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}.
     * @see #deepBeanToMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static <M extends Map<String, Object>> M deepBeanToMap(final Object bean, final boolean ignoreNullProperty, final Set<String> ignoredPropNames,
            final NamingPolicy keyNamingPolicy, final IntFunction<? extends M> mapSupplier) throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        if (bean == null) {
            return N.requireNonNull(mapSupplier.apply(0), "mapSupplier returned null");
        }

        final ParserUtil.BeanInfo beanInfo = ParserUtil.getBeanInfo(bean.getClass());
        final int initCapacity = N.max(0, beanInfo.propInfoList.size() - N.size(ignoredPropNames));

        if (!enterDeepBean(bean)) {
            throw new IllegalArgumentException("Cyclic bean reference cannot be converted to a map: " + ClassUtil.getCanonicalClassName(bean.getClass()));
        }
        try {
            final M output = N.requireNonNull(mapSupplier.apply(initCapacity), "mapSupplier returned null");
            deepBeanToMapAllBody(bean, beanInfo, ignoreNullProperty, ignoredPropNames, keyNamingPolicy, mapSupplier, output);
            return output;
        } finally {
            exitDeepBean(bean);
        }
    }

    /**
     * Converts the provided bean into the specified Map instance where the keys are the property names of the bean and the values are the corresponding property values.
     * This method recursively converts non-null properties declared as nested bean types into maps;
     * see the class documentation for property types that remain unchanged.
     * The conversion is performed in-place into the provided output Map.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Reuse existing map
     * Map<String, Object> existingMap = new HashMap<>();
     * existingMap.put("timestamp", System.currentTimeMillis());
     *
     * User user = new User("John", 25);
     * Beans.deepBeanToMap(user, false, existingMap); // existingMap contains {timestamp=..., name=John, age=25}
     * }</pre>
     *
     * @param bean the bean object to be converted into a Map; if {@code null}, the output map is not modified.
     * @param ignoreNullProperty if {@code true}, properties with {@code null} values will not be included in the output Map.
     * @param output the Map instance into which the bean properties will be put. Existing entries are preserved unless overwritten by a generated
     *        key. Nested beans become {@link java.util.LinkedHashMap}s, since this overload is given a map rather than a supplier; use an overload
     *        taking a {@code mapSupplier} to control the nested map type as well. Must not be {@code null}.
     *        The conversion is not atomic: if it throws (a reference cycle, or a getter that throws), {@code output}
     *        may already hold the entries written before the failure.
     * @throws IllegalArgumentException if {@code output} is {@code null}, or if the traversed bean graph contains a reference cycle,
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     * @see #deepBeanToMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static void deepBeanToMap(final Object bean, final boolean ignoreNullProperty, final Map<String, Object> output) throws IllegalArgumentException {
        deepBeanToMap(bean, ignoreNullProperty, null, output);
    }

    /**
     * Converts the provided bean into the specified Map instance where the keys are the property names of the bean and the values are the corresponding property values.
     * This method recursively converts non-null properties declared as nested bean types into maps;
     * see the class documentation for property types that remain unchanged.
     * Properties whose names are in the ignoredPropNames set will be excluded from the conversion.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Populate map with selective properties
     * Map<String, Object> output = new HashMap<>();
     * Set<String> ignored = new HashSet<>(Arrays.asList("password", "ssn"));
     *
     * User user = new User("John", "pass123", "123-45-6789");
     * Beans.deepBeanToMap(user, false, ignored, output);
     * // output: {name=John} (sensitive fields excluded)
     * }</pre>
     *
     * @param bean the bean object to be converted into a Map; if {@code null}, the output map is not modified.
     * @param ignoreNullProperty if {@code true}, properties with {@code null} values will not be included in the output Map.
     * @param ignoredPropNames a set of property names to be ignored during the conversion process.
     *        Each name is resolved the way a selected name is (case-insensitive, underscores ignored), so any
     *        accepted spelling of a property excludes it; a name matching no property excludes nothing.
     *        Applies to TOP-LEVEL property names only; properties inside nested beans are not matched.
     * @param output the Map instance into which the bean properties will be put. Existing entries are preserved unless overwritten by a generated
     *        key. Nested beans become {@link java.util.LinkedHashMap}s, since this overload is given a map rather than a supplier; use an overload
     *        taking a {@code mapSupplier} to control the nested map type as well. Must not be {@code null}.
     *        The conversion is not atomic: if it throws (a reference cycle, or a getter that throws), {@code output}
     *        may already hold the entries written before the failure.
     * @throws IllegalArgumentException if {@code output} is {@code null}, or if the traversed bean graph contains a reference cycle,
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     * @see #deepBeanToMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static void deepBeanToMap(final Object bean, final boolean ignoreNullProperty, final Set<String> ignoredPropNames, final Map<String, Object> output)
            throws IllegalArgumentException {
        deepBeanToMap(bean, ignoreNullProperty, ignoredPropNames, NamingPolicy.CAMEL_CASE, output);
    }

    /**
     * Converts the provided bean into the specified Map instance where the keys are the property names of the bean and the values are the corresponding property values.
     * This method recursively converts non-null properties declared as nested bean types into maps;
     * see the class documentation for property types that remain unchanged.
     * The conversion process can be customized by specifying properties to ignore, whether to ignore {@code null} properties, and the naming policy for keys.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Full control over in-place conversion
     * Map<String, Object> output = new TreeMap<>();
     * Set<String> ignored = new HashSet<>(Arrays.asList("id"));
     *
     * Product product = new Product("Widget", 29.99, new Category("Electronics"));
     * Beans.deepBeanToMap(product, true, ignored, NamingPolicy.SCREAMING_SNAKE_CASE, output);
     * // output: {CATEGORY={NAME=Electronics}, NAME=Widget, PRICE=29.99} (sorted)
     * }</pre>
     *
     * @param bean the bean object to be converted into a Map; if {@code null}, the output map is not modified.
     * @param ignoreNullProperty if {@code true}, properties of the bean with {@code null} values will not be included in the output Map.
     * @param ignoredPropNames a set of property names to be ignored during the conversion process.
     *        Each name is resolved the way a selected name is (case-insensitive, underscores ignored), so any
     *        accepted spelling of a property excludes it; a name matching no property excludes nothing.
     *        Applies to TOP-LEVEL property names only; properties inside nested beans are not matched.
     * @param keyNamingPolicy the naming policy applied to map keys; if {@code null}, defaults to
     *        {@link NamingPolicy#CAMEL_CASE}. {@link NamingPolicy#CAMEL_CASE} and {@link NamingPolicy#NO_CHANGE}
     *        both emit the bean's property names unchanged &mdash; see the class documentation.
     * @param output the Map instance into which the bean properties will be put. Nested beans become {@link java.util.LinkedHashMap}s, since this
     *        overload is given a map rather than a supplier; use an overload taking a {@code mapSupplier} to control the nested map type as well.
     *        Must not be {@code null}.
     *        The conversion is not atomic: if it throws (a reference cycle, or a getter that throws), {@code output}
     *        may already hold the entries written before the failure.
     * @throws IllegalArgumentException if {@code output} is {@code null}, or if the traversed bean graph contains a reference cycle,
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     */
    public static void deepBeanToMap(final Object bean, final boolean ignoreNullProperty, final Set<String> ignoredPropNames,
            final NamingPolicy keyNamingPolicy, final Map<String, Object> output) throws IllegalArgumentException {
        N.checkArgNotNull(output, cs.output);

        deepBeanToMapAll(bean, ignoreNullProperty, ignoredPropNames, keyNamingPolicy, null, output);
    }

    /**
     * The shared body of the exclusion-based {@code deepBeanToMap} overloads.
     *
     * @param bean the bean to convert; {@code null} leaves {@code output} untouched
     * @param ignoreNullProperty whether {@code null}-valued properties are dropped, at every level
     * @param ignoredPropNames top-level property names to skip; not applied to nested beans
     * @param keyNamingPolicy the policy applied to the keys
     * @param nestedMapSupplier creates the map for a nested bean; {@code null} means {@link java.util.LinkedHashMap}
     * @param output the map being filled
     * @throws IllegalArgumentException if the traversed bean graph contains a reference cycle, or if the class of a
     *         non-{@code null} {@code bean} is not a bean class
     */
    private static void deepBeanToMapAll(final Object bean, final boolean ignoreNullProperty, final Set<String> ignoredPropNames,
            final NamingPolicy keyNamingPolicy, final IntFunction<? extends Map<String, Object>> nestedMapSupplier, final Map<String, Object> output)
            throws IllegalArgumentException {
        if (bean == null) {
            return;
        }

        final ParserUtil.BeanInfo beanInfo = ParserUtil.getBeanInfo(bean.getClass());

        // Cycle guard: if `bean` is already being converted higher up the call stack (e.g. bidirectional
        // `parent <-> child` references), reject the input instead of infinite-recursing into a
        // StackOverflowError. Bailing out silently used to hand back a map that was quietly missing a whole
        // branch; Maps.flatten already refuses a cyclic structure the same way.
        if (!enterDeepBean(bean)) {
            throw new IllegalArgumentException("Cyclic bean reference cannot be converted to a map: " + ClassUtil.getCanonicalClassName(bean.getClass()));
        }
        try {
            deepBeanToMapAllBody(bean, beanInfo, ignoreNullProperty, ignoredPropNames, keyNamingPolicy, nestedMapSupplier, output);
        } finally {
            exitDeepBean(bean);
        }
    }

    private static void deepBeanToMapAllBody(final Object bean, final BeanInfo beanInfo, final boolean ignoreNullProperty, final Set<String> ignoredPropNames,
            final NamingPolicy keyNamingPolicy, final IntFunction<? extends Map<String, Object>> nestedMapSupplier, final Map<String, Object> output) {
        final boolean isCamelCaseOrNoChange = isVerbatimKeyPolicy(keyNamingPolicy);
        final Set<String> canonicalIgnoredPropNames = canonicalPropNames(beanInfo, ignoredPropNames);
        final boolean hasIgnoredPropNames = canonicalIgnoredPropNames != null;

        String propName = null;
        Object propValue = null;

        for (final ParserUtil.PropInfo propInfo : beanInfo.propInfoList) {
            propName = propInfo.name;

            if (hasIgnoredPropNames && canonicalIgnoredPropNames.contains(propName)) {
                continue;
            }

            propValue = propInfo.getPropValue(bean);

            if (ignoreNullProperty && (propValue == null)) {
                continue;
            }

            final String key = isCamelCaseOrNoChange ? propName : convertPropName(propName, keyNamingPolicy);

            if (!isNestedBeanValue(propInfo, propValue)) {
                output.put(key, propValue);
            } else {
                // The caller's supplier builds every level, not just the outermost map: a
                // deepBeanToMap(bean, IntFunctions.ofTreeMap()) whose nested beans came back as
                // LinkedHashMaps was silently ignoring the supplier everywhere but the top.
                output.put(key, nestedBeanToDeepMap(propValue, ignoreNullProperty, keyNamingPolicy, nestedMapSupplier));
            }
        }
    }

    /**
     * Per-thread visited-bean set (identity-keyed) for {@link #deepBeanToMap} and
     * {@link #beanToFlatMap}. Used to detect reference cycles in the bean graph.
     * It holds only the beans on the current nesting path and is dropped when that path is empty, so it is
     * created once per top-level call: it starts small (the default capacity allocates a 64-slot table) and
     * grows on demand for a deeply nested graph.
     */
    private static final ThreadLocal<java.util.IdentityHashMap<Object, Boolean>> DEEP_BEAN_VISITED = ThreadLocal
            .withInitial(() -> new java.util.IdentityHashMap<>(4));

    /** @return true if the bean was added (no cycle); false if it was already in progress. */
    private static boolean enterDeepBean(final Object bean) {
        return DEEP_BEAN_VISITED.get().putIfAbsent(bean, Boolean.TRUE) == null;
    }

    private static void exitDeepBean(final Object bean) {
        final java.util.IdentityHashMap<Object, Boolean> visited = DEEP_BEAN_VISITED.get();
        visited.remove(bean);
        if (visited.isEmpty()) {
            DEEP_BEAN_VISITED.remove();
        }
    }

    /**
     * Converts a bean object into a flat map representation where nested properties are represented with dot notation.
     * Values from nested beans are set to the resulting map with property names concatenated with a dot, e.g., {@code "address.city"}.
     * By default, properties with {@code null} values are omitted from the result.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Given nested beans
     * User user = new User("John", new Address("NYC", "10001"));
     * // flat: {name=John, address.city=NYC, address.zipCode=10001}
     * Map<String, Object> flat = Beans.beanToFlatMap(user);
     *
     * // Deep nesting
     * Company company = new Company("TechCorp",
     *     new Address("NYC", new Location(40.7128, -74.0060)));
     * Map<String, Object> result = Beans.beanToFlatMap(company);
     * // result: {name=TechCorp, address.city=NYC,
     * //          address.location.latitude=40.7128,
     * //          address.location.longitude=-74.0060}
     * }</pre>
     *
     * @param bean the bean object to be converted into a flat map; if {@code null}, an empty map is returned.
     * @return a map representing the bean object with nested properties flattened using dot notation; never {@code null}.
     * @throws IllegalArgumentException if the traversed bean graph contains a reference cycle,
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     * @see #beanToFlatMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static Map<String, Object> beanToFlatMap(final Object bean) throws IllegalArgumentException {
        return beanToFlatMap(bean, IntFunctions.ofLinkedHashMap());
    }

    /**
     * Converts a bean object into a flat map representation where nested properties are represented with dot notation.
     * Values from nested beans are set to the resulting map with property names concatenated with a dot, e.g., {@code "address.city"}.
     * The type of Map returned can be customized using the mapSupplier. By default, properties with {@code null} values are omitted.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a sorted flat map
     * User user = new User("John", new Address("NYC", "10001"));
     * TreeMap<String, Object> sortedFlat = Beans.beanToFlatMap(user,
     *     size -> new TreeMap<>());
     * // sortedFlat: {address.city=NYC, address.zipCode=10001, name=John} (sorted)
     * }</pre>
     *
     * @param <M> the type of Map to be returned.
     * @param bean the bean object to be converted into a flat map; if {@code null}, an empty map is returned.
     * @param mapSupplier a function that creates a new Map instance. The function argument is the initial capacity.
     * @return a map of the specified type with nested properties flattened; never {@code null}.
     * @throws IllegalArgumentException if {@code mapSupplier} is {@code null}, or if the traversed bean graph contains a reference cycle, or if
     *         {@code bean} is not {@code null} and its class is not a bean class.
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}.
     * @see #beanToFlatMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static <M extends Map<String, Object>> M beanToFlatMap(final Object bean, final IntFunction<? extends M> mapSupplier)
            throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        return beanToFlatMap(bean, null, mapSupplier);
    }

    /**
     * Converts a bean object into a flat map representation with only selected properties.
     * Values from nested beans are set to the resulting map with property names concatenated with a dot, e.g., {@code "address.city"}.
     * Only properties specified in selectPropNames are included in the result. If {@code selectPropNames} is {@code null},
     * all non-{@code null} properties are included. If it is empty, no properties are included.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Select specific properties including nested ones
     * User user = new User("John", 25, new Address("NYC", "10001"));
     * Collection<String> select = Arrays.asList("name", "address");
     * // result: {name=John, address.city=NYC, address.zipCode=10001}
     * Map<String, Object> result = Beans.beanToFlatMap(user, select);
     *
     * // Select only top-level properties
     * Collection<String> topLevel = Arrays.asList("name", "age");
     * Map<String, Object> flat = Beans.beanToFlatMap(user, topLevel);
     * // flat: {name=John, age=25} (address excluded)
     * }</pre>
     *
     * @param bean the bean object to be converted into a flat map; if {@code null}, an empty map is returned.
     * @param selectPropNames a collection of property names to be included in the resulting map. Nested properties of selected beans are automatically included.
     *        If {@code null}, all non-{@code null} properties are included. If empty, no properties
     *        are included. In selection mode, selected top-level properties are included
     *        even when {@code null}, while {@code null} properties inside nested beans are always omitted.
     *        <br><b>A selected nested bean can therefore contribute no key at all:</b> a flat map has no way to
     *        represent an empty nested object, so a nested bean whose every property is {@code null} simply
     *        disappears. Given a {@code User} whose {@code address} is non-{@code null} but whose
     *        {@code address.city} is {@code null}, {@code beanToFlatMap(user, ["address"])} returns {@code {}} -
     *        while the deep twin {@code deepBeanToMap(user, ["address"])} returns {@code {address={}}}. Use
     *        {@link Beans#mapBuilder(Object)}, whose null policy applies at every level, when a selected
     *        property must always appear: {@code mapBuilder(user).flat().select("address").toMap()} yields
     *        {@code {address.city=null}}.
     * @return a map with only the selected properties flattened; never {@code null}.
     * @throws IllegalArgumentException if a selected property does not exist, or if the traversed bean graph contains a reference cycle,
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     */
    public static Map<String, Object> beanToFlatMap(final Object bean, final Collection<String> selectPropNames) throws IllegalArgumentException {
        return beanToFlatMap(bean, selectPropNames, IntFunctions.ofLinkedHashMap());
    }

    /**
     * Converts a bean object into a flat map representation with only selected properties and custom Map type.
     * Values from nested beans are set to the resulting map with property names concatenated with a dot, e.g., {@code "address.city"}.
     * Combines property selection with Map type customization. If {@code selectPropNames} is {@code null},
     * all non-{@code null} properties are included. If it is empty, no properties are included.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Select properties and use custom map type
     * Employee emp = new Employee("John", "IT", new Manager("Jane"));
     * Collection<String> select = Arrays.asList("name", "manager");
     *
     * LinkedHashMap<String, Object> result = Beans.beanToFlatMap(emp, select,
     *     size -> new LinkedHashMap<>(size));
     * // result: {name=John, manager.name=Jane} (ordered, dept excluded)
     * }</pre>
     *
     * @param <M> the type of Map to be returned.
     * @param bean the bean object to be converted into a flat map; if {@code null}, an empty map is returned.
     * @param selectPropNames a collection of property names to be included in the resulting map.
     *        If {@code null}, all non-{@code null} properties are included. If empty, no properties
     *        are included. In selection mode, selected top-level properties are included
     *        even when {@code null}, while {@code null} properties inside nested beans are always omitted.
     *        <br><b>A selected nested bean can therefore contribute no key at all:</b> a flat map has no way to
     *        represent an empty nested object, so a nested bean whose every property is {@code null} simply
     *        disappears. Given a {@code User} whose {@code address} is non-{@code null} but whose
     *        {@code address.city} is {@code null}, {@code beanToFlatMap(user, ["address"])} returns {@code {}} -
     *        while the deep twin {@code deepBeanToMap(user, ["address"])} returns {@code {address={}}}. Use
     *        {@link Beans#mapBuilder(Object)}, whose null policy applies at every level, when a selected
     *        property must always appear: {@code mapBuilder(user).flat().select("address").toMap()} yields
     *        {@code {address.city=null}}.
     * @param mapSupplier a function that creates a new Map instance. The function argument is the initial capacity.
     * @return a map of the specified type with selected properties flattened; never {@code null}.
     * @throws IllegalArgumentException if a selected property does not exist, or if {@code mapSupplier} is {@code null}, or if the traversed bean
     *         graph contains a reference cycle, or if {@code bean} is not {@code null} and its class is not a bean class.
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}.
     * @see #beanToFlatMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static <M extends Map<String, Object>> M beanToFlatMap(final Object bean, final Collection<String> selectPropNames,
            final IntFunction<? extends M> mapSupplier) throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        return beanToFlatMap(bean, selectPropNames, NamingPolicy.CAMEL_CASE, mapSupplier);
    }

    /**
     * Converts a bean object into a flat map representation with selected properties and a specified naming policy.
     * This method takes a bean object and transforms it into a map where the keys are the property names of the bean and the values are the corresponding property values.
     * Values from nested beans are set to the resulting map with property names concatenated with a dot, e.g., {@code "address.city"}.
     * If {@code selectPropNames} is {@code null}, all non-{@code null} properties are included.
     * If it is empty, no properties are included.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // With naming policy transformation
     * User user = new User();
     * user.setFirstName("John");
     * user.setHomeAddress(new Address("NYC"));
     *
     * Collection<String> select = Arrays.asList("firstName", "homeAddress");
     * Map<String, Object> snakeCase = Beans.beanToFlatMap(user, select,
     *     NamingPolicy.SNAKE_CASE,
     *     size -> new HashMap<>(size));
     * // snakeCase: {first_name=John, home_address.city=NYC}
     * }</pre>
     *
     * @param <M> the type of the map to be returned.
     * @param bean the bean object to be converted into a flat map; if {@code null}, an empty map is returned.
     * @param selectPropNames a collection of property names to be included in the resulting map.
     *        If {@code null}, all non-{@code null} properties are included. If empty, no properties
     *        are included. In selection mode, selected top-level properties are included
     *        even when {@code null}, while {@code null} properties inside nested beans are always omitted.
     *        <br><b>A selected nested bean can therefore contribute no key at all:</b> a flat map has no way to
     *        represent an empty nested object, so a nested bean whose every property is {@code null} simply
     *        disappears. Given a {@code User} whose {@code address} is non-{@code null} but whose
     *        {@code address.city} is {@code null}, {@code beanToFlatMap(user, ["address"])} returns {@code {}} -
     *        while the deep twin {@code deepBeanToMap(user, ["address"])} returns {@code {address={}}}. Use
     *        {@link Beans#mapBuilder(Object)}, whose null policy applies at every level, when a selected
     *        property must always appear: {@code mapBuilder(user).flat().select("address").toMap()} yields
     *        {@code {address.city=null}}.
     * @param keyNamingPolicy the naming policy applied to map keys; if {@code null}, defaults to
     *        {@link NamingPolicy#CAMEL_CASE}. {@link NamingPolicy#CAMEL_CASE} and {@link NamingPolicy#NO_CHANGE}
     *        both emit the bean's property names unchanged &mdash; see the class documentation.
     * @param mapSupplier a function that generates a new map instance. The function argument is the initial map capacity.
     * @return a map of the specified type with the bean's (selected) properties flattened using dot notation for nested beans; never {@code null}.
     * @throws IllegalArgumentException if a selected property does not exist, or if {@code mapSupplier} is {@code null}, or if the traversed bean
     *         graph contains a reference cycle, or if {@code bean} is not {@code null} and its class is not a bean class.
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}.
     */
    public static <M extends Map<String, Object>> M beanToFlatMap(final Object bean, final Collection<String> selectPropNames,
            final NamingPolicy keyNamingPolicy, final IntFunction<? extends M> mapSupplier) throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        if (bean == null) {
            return N.requireNonNull(mapSupplier.apply(0), "mapSupplier returned null");
        }

        final ParserUtil.BeanInfo beanInfo = ParserUtil.getBeanInfo(bean.getClass());

        if (selectPropNames == null) {
            if (!enterDeepBean(bean)) {
                throw new IllegalArgumentException("Cyclic bean reference cannot be flattened: " + ClassUtil.getCanonicalClassName(bean.getClass()));
            }
            try {
                final M output = N.requireNonNull(mapSupplier.apply(beanInfo.propInfoList.size()), "mapSupplier returned null");
                beanToFlatMapBody(bean, beanInfo, true, null, keyNamingPolicy, null, false, output);
                return output;
            } finally {
                exitDeepBean(bean);
            }
        }

        final List<PropInfo> selectedProps = resolveSelectedProps(beanInfo, selectPropNames);

        if (!enterDeepBean(bean)) {
            throw new IllegalArgumentException("Cyclic bean reference cannot be flattened: " + ClassUtil.getCanonicalClassName(bean.getClass()));
        }
        try {
            final M output = N.requireNonNull(mapSupplier.apply(selectedProps.size()), "mapSupplier returned null");
            beanToFlatMapSelectedProps(bean, selectedProps, true, keyNamingPolicy, output);
            return output;
        } finally {
            exitDeepBean(bean);
        }
    }

    /**
     * Converts a bean object into a flat map representation and stores the result in the provided Map instance.
     * Values from nested beans are set to the map with property names concatenated with a dot, e.g., {@code "address.city"}.
     * By default, only non-{@code null} properties from the bean are included in the output.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Populate existing map with flattened bean
     * Map<String, Object> output = new HashMap<>();
     * output.put("version", "1.0");
     *
     * User user = new User("John", new Address("NYC"));
     * Beans.beanToFlatMap(user, output);
     * // output: {version=1.0, name=John, address.city=NYC}
     * }</pre>
     *
     * @param bean the bean object to be converted into a flat map; if {@code null}, the output map is not modified.
     * @param output the Map instance into which the flattened bean properties will be put. Existing entries are preserved unless overwritten by a
     *        generated key. Must not be {@code null}.
     *        The conversion is not atomic: if it throws (a reference cycle, or a getter that throws), {@code output}
     *        may already hold the entries written before the failure.
     * @throws IllegalArgumentException if {@code output} is {@code null}, or if the traversed bean graph contains a reference cycle,
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     * @see #beanToFlatMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static void beanToFlatMap(final Object bean, final Map<String, Object> output) throws IllegalArgumentException {
        beanToFlatMap(bean, null, output);
    }

    /**
     * Converts a bean object into a flat map representation with selected properties and stores the result in the provided Map instance.
     * Values from nested beans are set to the map with property names concatenated with a dot, e.g., {@code "address.city"}.
     * Only properties specified in selectPropNames are included. If {@code selectPropNames} is {@code null},
     * all non-{@code null} properties are included. If it is empty, no properties are included.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Selective flattening into existing map
     * Map<String, Object> output = new LinkedHashMap<>();
     * Collection<String> select = Arrays.asList("name", "contact");
     *
     * Customer customer = new Customer("John", "123-456",
     *     new Contact("john@email.com", "555-1234"));
     * Beans.beanToFlatMap(customer, select, output);
     * // output: {name=John, contact.email=john@email.com, contact.phone=555-1234}
     * // (customerId excluded)
     * }</pre>
     *
     * @param bean the bean object to be converted into a flat map; if {@code null}, the output map is not modified.
     * @param selectPropNames a collection of property names to be included in the output map.
     *        If {@code null}, all non-{@code null} properties are included. If empty, no properties
     *        are included. In selection mode, selected top-level properties are included
     *        even when {@code null}, while {@code null} properties inside nested beans are always omitted.
     *        <br><b>A selected nested bean can therefore contribute no key at all:</b> a flat map has no way to
     *        represent an empty nested object, so a nested bean whose every property is {@code null} simply
     *        disappears. Given a {@code User} whose {@code address} is non-{@code null} but whose
     *        {@code address.city} is {@code null}, {@code beanToFlatMap(user, ["address"])} returns {@code {}} -
     *        while the deep twin {@code deepBeanToMap(user, ["address"])} returns {@code {address={}}}. Use
     *        {@link Beans#mapBuilder(Object)}, whose null policy applies at every level, when a selected
     *        property must always appear: {@code mapBuilder(user).flat().select("address").toMap()} yields
     *        {@code {address.city=null}}.
     * @param output the Map instance into which the flattened bean properties will be put. Must not be {@code null}.
     *        The conversion is not atomic: if it throws (a reference cycle, or a getter that throws), {@code output}
     *        may already hold the entries written before the failure.
     * @throws IllegalArgumentException if {@code output} is {@code null}, or if a selected property does not exist, or if the traversed bean graph contains a
     *         reference cycle,
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     * @see #beanToFlatMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static void beanToFlatMap(final Object bean, final Collection<String> selectPropNames, final Map<String, Object> output)
            throws IllegalArgumentException {
        beanToFlatMap(bean, selectPropNames, NamingPolicy.CAMEL_CASE, output);
    }

    /**
     * Converts a bean object into a flat map representation with full customization options and stores the result in the provided Map instance.
     * Values from nested beans are set to the map with property names concatenated with a dot, e.g., {@code "address.city"}.
     * Provides control over property selection and key naming policy. If {@code selectPropNames} is {@code null},
     * all non-{@code null} properties are included. If it is empty, no properties are included.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Full customization of flattening process
     * Map<String, Object> output = new TreeMap<>();
     * Collection<String> select = Arrays.asList("productName", "category");
     *
     * Product product = new Product("WidgetPro",
     *     new Category("Electronics", "Gadgets"));
     * Beans.beanToFlatMap(product, select, NamingPolicy.SCREAMING_SNAKE_CASE, output);
     * // output: {CATEGORY.NAME=Electronics, CATEGORY.SUBCATEGORY=Gadgets,
     * //          PRODUCT_NAME=WidgetPro} (sorted, uppercase)
     * }</pre>
     *
     * @param bean the bean object to be converted into a flat map; if {@code null}, the output map is not modified.
     * @param selectPropNames a collection of property names to be included in the output map.
     *        If {@code null}, all non-{@code null} properties are included. If empty, no properties
     *        are included. In selection mode, selected top-level properties are included
     *        even when {@code null}, while {@code null} properties inside nested beans are always omitted.
     *        <br><b>A selected nested bean can therefore contribute no key at all:</b> a flat map has no way to
     *        represent an empty nested object, so a nested bean whose every property is {@code null} simply
     *        disappears. Given a {@code User} whose {@code address} is non-{@code null} but whose
     *        {@code address.city} is {@code null}, {@code beanToFlatMap(user, ["address"])} returns {@code {}} -
     *        while the deep twin {@code deepBeanToMap(user, ["address"])} returns {@code {address={}}}. Use
     *        {@link Beans#mapBuilder(Object)}, whose null policy applies at every level, when a selected
     *        property must always appear: {@code mapBuilder(user).flat().select("address").toMap()} yields
     *        {@code {address.city=null}}.
     * @param keyNamingPolicy the naming policy applied to map keys; if {@code null}, defaults to
     *        {@link NamingPolicy#CAMEL_CASE}. {@link NamingPolicy#CAMEL_CASE} and {@link NamingPolicy#NO_CHANGE}
     *        both emit the bean's property names unchanged &mdash; see the class documentation.
     * @param output the Map instance into which the flattened bean properties will be put. Must not be {@code null}.
     *        The conversion is not atomic: if it throws (a reference cycle, or a getter that throws), {@code output}
     *        may already hold the entries written before the failure.
     * @throws IllegalArgumentException if {@code output} is {@code null}, or if a selected property does not exist, or if the traversed bean graph contains a
     *         reference cycle,
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     * @see #beanToFlatMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static void beanToFlatMap(final Object bean, final Collection<String> selectPropNames, final NamingPolicy keyNamingPolicy,
            final Map<String, Object> output) throws IllegalArgumentException {
        N.checkArgNotNull(output, cs.output);

        beanToFlatMapSelected(bean, selectPropNames, true, keyNamingPolicy, output);
    }

    /**
     * The shared body of the selection-based {@code beanToFlatMap} overloads.
     *
     * @param bean the bean to flatten; {@code null} leaves {@code output} untouched
     * @param selectPropNames the properties to emit, or {@code null} for "all, minus nulls"
     * @param nestedIgnoreNullProperty whether {@code null} properties of a <i>nested</i> bean are dropped. The
     *        public selection overloads pass {@code true} (their documented behaviour); {@link BeanMapBuilder}
     *        passes its own {@code skipNulls} so that its null policy is the same at every level
     * @param keyNamingPolicy the policy applied to the keys; {@code null} means {@link NamingPolicy#CAMEL_CASE}
     * @param output the map being filled
     * @throws IllegalArgumentException if the class of a non-{@code null} {@code bean} is not a bean class, if a selected
     *         property does not exist, or if the traversed bean graph is cyclic
     */
    private static void beanToFlatMapSelected(final Object bean, final Collection<String> selectPropNames, final boolean nestedIgnoreNullProperty,
            NamingPolicy keyNamingPolicy, final Map<String, Object> output) throws IllegalArgumentException {
        if (bean == null) {
            return;
        }

        keyNamingPolicy = keyNamingPolicy == null ? NamingPolicy.CAMEL_CASE : keyNamingPolicy;

        if (selectPropNames == null) {
            beanToFlatMap(bean, nestedIgnoreNullProperty, null, keyNamingPolicy, output);
        } else {
            final ParserUtil.BeanInfo beanInfo = ParserUtil.getBeanInfo(bean.getClass());
            final List<PropInfo> selectedProps = resolveSelectedProps(beanInfo, selectPropNames);

            if (!enterDeepBean(bean)) {
                throw new IllegalArgumentException("Cyclic bean reference cannot be flattened: " + ClassUtil.getCanonicalClassName(bean.getClass()));
            }
            try {
                beanToFlatMapSelectedProps(bean, selectedProps, nestedIgnoreNullProperty, keyNamingPolicy, output);
            } finally {
                exitDeepBean(bean);
            }
        }
    }

    private static void beanToFlatMapSelectedProps(final Object bean, final List<PropInfo> selectedProps, final boolean nestedIgnoreNullProperty,
            final NamingPolicy keyNamingPolicy, final Map<String, Object> output) {
        for (final PropInfo propInfo : selectedProps) {
            putFlat(propInfo, propInfo.name, propInfo.getPropValue(bean), nestedIgnoreNullProperty, keyNamingPolicy, output);
        }
    }

    /**
     * Converts a bean object into a flat map representation with control over {@code null} property handling.
     * Values from nested beans are set to the resulting map with property names concatenated with a dot, e.g., {@code "address.city"}.
     * Properties with {@code null} values can be included or excluded based on the ignoreNullProperty parameter.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Include null properties
     * User user = new User("John", (Integer) null, new Address("NYC", (String) null));
     * // withNulls: {name=John, age=null, address.city=NYC, address.zipCode=null}
     * Map<String, Object> withNulls = Beans.beanToFlatMap(user, false);
     *
     * // Exclude null properties
     * Map<String, Object> noNulls = Beans.beanToFlatMap(user, true);
     * // noNulls: {name=John, address.city=NYC}
     * }</pre>
     *
     * @param bean the bean object to be converted into a flat map; if {@code null}, an empty map is returned.
     * @param ignoreNullProperty if {@code true}, properties with {@code null} values will not be included in the resulting map.
     * @return a flat map representation of the bean with {@code null} handling as specified; never {@code null}.
     * @throws IllegalArgumentException if the traversed bean graph contains a reference cycle,
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     * @see #beanToFlatMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static Map<String, Object> beanToFlatMap(final Object bean, final boolean ignoreNullProperty) throws IllegalArgumentException {
        return beanToFlatMap(bean, ignoreNullProperty, (Set<String>) null);
    }

    /**
     * Converts a bean object into a flat map representation with control over {@code null} property handling and property exclusion.
     * Values from nested beans are set to the resulting map with property names concatenated with a dot, e.g., {@code "address.city"}.
     * Combines {@code null} value filtering with property name exclusion.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Filter nulls and exclude specific properties
     * User user = new User("John", (Integer) null, "secret123", new Address("NYC"));
     * Set<String> ignored = new HashSet<>(Arrays.asList("password"));
     *
     * Map<String, Object> result = Beans.beanToFlatMap(user, true, ignored);
     * // result: {name=John, address.city=NYC}
     * // (age is null, password is in ignored set)
     * }</pre>
     *
     * @param bean the bean object to be converted into a flat map; if {@code null}, an empty map is returned.
     * @param ignoreNullProperty if {@code true}, properties with {@code null} values will not be included in the resulting map.
     * @param ignoredPropNames a set of property names to be excluded from the resulting map.
     *        Each name is resolved the way a selected name is (case-insensitive, underscores ignored), so any
     *        accepted spelling of a property excludes it; a name matching no property excludes nothing.
     *        Applies to TOP-LEVEL property names only; properties inside nested beans are not
     *        matched (dotted names such as {@code "address.city"} are not supported).
     * @return a flat map with the specified filtering applied; never {@code null}.
     * @throws IllegalArgumentException if the traversed bean graph contains a reference cycle,
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     * @see #beanToFlatMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static Map<String, Object> beanToFlatMap(final Object bean, final boolean ignoreNullProperty, final Set<String> ignoredPropNames)
            throws IllegalArgumentException {
        return beanToFlatMap(bean, ignoreNullProperty, ignoredPropNames, NamingPolicy.CAMEL_CASE);
    }

    /**
     * Converts a bean object into a flat map representation with control over {@code null} handling, property exclusion, and Map type.
     * Values from nested beans are set to the resulting map with property names concatenated with a dot, e.g., {@code "address.city"}.
     * Provides flexibility in filtering and Map implementation.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Custom map with filtering
     * Employee emp = new Employee("John", null, "IT", new Office("Building A"));
     * Set<String> ignored = new HashSet<>(Arrays.asList("department"));
     *
     * TreeMap<String, Object> result = Beans.beanToFlatMap(emp, true, ignored,
     *     size -> new TreeMap<>());
     * // result: {name=John, office.building=Building A}
     * // (sorted, salary null excluded, department ignored)
     * }</pre>
     *
     * @param <M> the type of Map to be returned.
     * @param bean the bean object to be converted into a flat map; if {@code null}, an empty map is returned.
     * @param ignoreNullProperty if {@code true}, properties with {@code null} values will not be included in the resulting map.
     * @param ignoredPropNames a set of property names to be excluded from the resulting map.
     *        Each name is resolved the way a selected name is (case-insensitive, underscores ignored), so any
     *        accepted spelling of a property excludes it; a name matching no property excludes nothing.
     *        Applies to TOP-LEVEL property names only; properties inside nested beans are not
     *        matched (dotted names such as {@code "address.city"} are not supported).
     * @param mapSupplier a function that creates a new Map instance. The function argument is the initial capacity.
     * @return a map of the specified type with filtering applied; never {@code null}.
     * @throws IllegalArgumentException if {@code mapSupplier} is {@code null}, or if the traversed bean graph contains a reference cycle, or if
     *         {@code bean} is not {@code null} and its class is not a bean class.
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}.
     * @see #beanToFlatMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static <M extends Map<String, Object>> M beanToFlatMap(final Object bean, final boolean ignoreNullProperty, final Set<String> ignoredPropNames,
            final IntFunction<? extends M> mapSupplier) throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        return beanToFlatMap(bean, ignoreNullProperty, ignoredPropNames, NamingPolicy.CAMEL_CASE, mapSupplier);
    }

    /**
     * Converts a bean object into a flat map representation with control over {@code null} handling, property exclusion, and key naming policy.
     * Values from nested beans are set to the resulting map with property names concatenated with a dot, e.g., {@code "address.city"}.
     * Provides comprehensive control over the flattening process.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Transform to snake_case with filtering
     * UserProfile profile = new UserProfile();
     * profile.setFirstName("John");
     * profile.setLastLogin(null);
     * profile.setHomeAddress(new Address("NYC"));
     *
     * Set<String> ignored = new HashSet<>(Arrays.asList("internalId"));
     * Map<String, Object> result = Beans.beanToFlatMap(profile, true, ignored,
     *     NamingPolicy.SNAKE_CASE);
     * // result: {first_name=John, home_address.city=NYC}
     * // (last_login null excluded, internal_id ignored, snake_case keys)
     * }</pre>
     *
     * @param bean the bean object to be converted into a flat map; if {@code null}, an empty map is returned.
     * @param ignoreNullProperty if {@code true}, properties with {@code null} values will not be included in the resulting map.
     * @param ignoredPropNames a set of property names to be excluded from the resulting map.
     *        Each name is resolved the way a selected name is (case-insensitive, underscores ignored), so any
     *        accepted spelling of a property excludes it; a name matching no property excludes nothing.
     *        Applies to TOP-LEVEL property names only; properties inside nested beans are not
     *        matched (dotted names such as {@code "address.city"} are not supported).
     * @param keyNamingPolicy the naming policy applied to map keys; if {@code null}, defaults to
     *        {@link NamingPolicy#CAMEL_CASE}. {@link NamingPolicy#CAMEL_CASE} and {@link NamingPolicy#NO_CHANGE}
     *        both emit the bean's property names unchanged &mdash; see the class documentation.
     * @return a flat map with comprehensive customization applied; never {@code null}.
     * @throws IllegalArgumentException if the traversed bean graph contains a reference cycle,
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     * @see #beanToFlatMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static Map<String, Object> beanToFlatMap(final Object bean, final boolean ignoreNullProperty, final Set<String> ignoredPropNames,
            final NamingPolicy keyNamingPolicy) throws IllegalArgumentException {
        return beanToFlatMap(bean, ignoreNullProperty, ignoredPropNames, keyNamingPolicy, IntFunctions.ofLinkedHashMap());
    }

    /**
     * Converts a bean object into a flat map representation with full control over all conversion aspects.
     * Values from nested beans are set to the resulting map with property names concatenated with a dot, e.g., {@code "address.city"}.
     * This is the most flexible variant offering complete customization.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Complete customization example
     * Order order = new Order("ORD-123", null,
     *     new Customer("John", new Address("NYC", "10001")));
     * Set<String> ignored = new HashSet<>(Arrays.asList("internalNotes"));
     *
     * LinkedHashMap<String, Object> result = Beans.beanToFlatMap(order, true, ignored,
     *     NamingPolicy.SCREAMING_SNAKE_CASE,
     *     size -> new LinkedHashMap<>(size * 2));
     * // result: {ORDER_ID=ORD-123, CUSTOMER.NAME=John,
     * //          CUSTOMER.ADDRESS.CITY=NYC, CUSTOMER.ADDRESS.ZIP_CODE=10001}
     * // (amount null excluded, internal_notes ignored, ordered map)
     * }</pre>
     *
     * @param <M> the type of Map to be returned.
     * @param bean the bean object to be converted into a flat map; if {@code null}, an empty map is returned.
     * @param ignoreNullProperty if {@code true}, properties with {@code null} values will not be included in the resulting map.
     * @param ignoredPropNames a set of property names to be excluded from the resulting map.
     *        Each name is resolved the way a selected name is (case-insensitive, underscores ignored), so any
     *        accepted spelling of a property excludes it; a name matching no property excludes nothing.
     *        Applies to TOP-LEVEL property names only; properties inside nested beans are not
     *        matched (dotted names such as {@code "address.city"} are not supported).
     * @param keyNamingPolicy the naming policy applied to map keys; if {@code null}, defaults to
     *        {@link NamingPolicy#CAMEL_CASE}. {@link NamingPolicy#CAMEL_CASE} and {@link NamingPolicy#NO_CHANGE}
     *        both emit the bean's property names unchanged &mdash; see the class documentation.
     * @param mapSupplier a function that creates a new Map instance. The function argument is the initial capacity.
     * @return a fully customized flat map representation of the bean; never {@code null}.
     * @throws IllegalArgumentException if {@code mapSupplier} is {@code null}, or if the traversed bean graph contains a reference cycle, or if
     *         {@code bean} is not {@code null} and its class is not a bean class.
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}.
     * @see #beanToFlatMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static <M extends Map<String, Object>> M beanToFlatMap(final Object bean, final boolean ignoreNullProperty, final Set<String> ignoredPropNames,
            final NamingPolicy keyNamingPolicy, final IntFunction<? extends M> mapSupplier) throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        if (bean == null) {
            return N.requireNonNull(mapSupplier.apply(0), "mapSupplier returned null");
        }

        final ParserUtil.BeanInfo beanInfo = ParserUtil.getBeanInfo(bean.getClass());
        final int initCapacity = N.max(0, beanInfo.propInfoList.size() - N.size(ignoredPropNames));

        if (!enterDeepBean(bean)) {
            throw new IllegalArgumentException("Cyclic bean reference cannot be flattened: " + ClassUtil.getCanonicalClassName(bean.getClass()));
        }
        try {
            final M output = N.requireNonNull(mapSupplier.apply(initCapacity), "mapSupplier returned null");
            beanToFlatMapBody(bean, beanInfo, ignoreNullProperty, ignoredPropNames, keyNamingPolicy, null, false, output);
            return output;
        } finally {
            exitDeepBean(bean);
        }
    }

    /**
     * Converts a bean object into a flat map representation and stores the result in the provided Map instance with {@code null} handling.
     * Values from nested beans are set to the map with property names concatenated with a dot, e.g., {@code "address.city"}.
     * This is an in-place operation that modifies the provided output Map.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Populate existing map with null filtering
     * Map<String, Object> output = new HashMap<>();
     * output.put("timestamp", new Date());
     *
     * User user = new User("John", (Integer) null, new Address("NYC"));
     * Beans.beanToFlatMap(user, true, output);
     * // output: {timestamp=..., name=John, address.city=NYC}
     * // (age null is excluded)
     * }</pre>
     *
     * @param bean the bean object to be converted into a flat map; if {@code null}, the output map is not modified.
     * @param ignoreNullProperty if {@code true}, properties with {@code null} values will not be included in the output map.
     * @param output the map into which the flattened bean properties will be put. Must not be {@code null}.
     *        The conversion is not atomic: if it throws (a reference cycle, or a getter that throws), {@code output}
     *        may already hold the entries written before the failure.
     * @throws IllegalArgumentException if {@code output} is {@code null}, or if the traversed bean graph contains a reference cycle,
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     * @see #beanToFlatMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static void beanToFlatMap(final Object bean, final boolean ignoreNullProperty, final Map<String, Object> output) throws IllegalArgumentException {
        beanToFlatMap(bean, ignoreNullProperty, null, output);
    }

    /**
     * Converts a bean object into a flat map representation and stores the result in the provided Map instance with filtering options.
     * Values from nested beans are set to the map with property names concatenated with a dot, e.g., {@code "address.city"}.
     * Combines in-place operation with {@code null} handling and property exclusion.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // In-place population with multiple filters
     * Map<String, Object> output = new LinkedHashMap<>();
     * Set<String> ignored = new HashSet<>(Arrays.asList("password", "ssn"));
     *
     * Account account = new Account("john123", "pass", null, "123-45-6789");
     * Beans.beanToFlatMap(account, true, ignored, output);
     * // output: {username=john123}
     * // (password and ssn ignored, balance null excluded)
     * }</pre>
     *
     * @param bean the bean object to be converted into a flat map; if {@code null}, the output map is not modified.
     * @param ignoreNullProperty if {@code true}, properties with {@code null} values will not be included in the output map.
     * @param ignoredPropNames a set of property names to be excluded from the output map.
     *        Each name is resolved the way a selected name is (case-insensitive, underscores ignored), so any
     *        accepted spelling of a property excludes it; a name matching no property excludes nothing.
     *        Applies to TOP-LEVEL property names only; properties inside nested beans are not
     *        matched (dotted names such as {@code "address.city"} are not supported).
     * @param output the map into which the flattened bean properties will be put. Must not be {@code null}.
     *        The conversion is not atomic: if it throws (a reference cycle, or a getter that throws), {@code output}
     *        may already hold the entries written before the failure.
     * @throws IllegalArgumentException if {@code output} is {@code null}, or if the traversed bean graph contains a reference cycle,
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     * @see #beanToFlatMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static void beanToFlatMap(final Object bean, final boolean ignoreNullProperty, final Set<String> ignoredPropNames, final Map<String, Object> output)
            throws IllegalArgumentException {
        beanToFlatMap(bean, ignoreNullProperty, ignoredPropNames, NamingPolicy.CAMEL_CASE, output);
    }

    /**
     * Converts a bean object into a flat map representation and stores the result in the provided Map instance with full customization.
     * Values from nested beans are set to the map with property names concatenated with a dot, e.g., {@code "address.city"}.
     * This method provides complete control over the in-place flattening operation.
     *
     * <p><b>Cycles encountered while traversing nested-bean properties are rejected.</b> For example, a
     * bidirectional {@code parent <-> child} pair throws {@link IllegalArgumentException} when both
     * properties are traversed. Cycles inside values emitted unchanged are not inspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Full control in-place flattening
     * Map<String, Object> output = new TreeMap<>();
     * Set<String> ignored = new HashSet<>(Arrays.asList("metadata"));
     *
     * Document doc = new Document("Report", null,
     *     new Author("John", new Department("Research")));
     * Beans.beanToFlatMap(doc, true, ignored,
     *     NamingPolicy.SNAKE_CASE, output);
     * // output: {author.department.name=Research, author.name=John, title=Report}
     * // (sorted keys, snake_case, version null excluded, metadata ignored)
     * }</pre>
     *
     * @param bean the bean object to be converted into a flat map; if {@code null}, the output map is not modified.
     * @param ignoreNullProperty if {@code true}, properties with {@code null} values will not be included in the output map.
     * @param ignoredPropNames a set of property names to be excluded from the output map.
     *        Each name is resolved the way a selected name is (case-insensitive, underscores ignored), so any
     *        accepted spelling of a property excludes it; a name matching no property excludes nothing.
     *        Applies to TOP-LEVEL property names only; properties inside nested beans are not
     *        matched (dotted names such as {@code "address.city"} are not supported).
     * @param keyNamingPolicy the naming policy applied to map keys; if {@code null}, defaults to
     *        {@link NamingPolicy#CAMEL_CASE}. {@link NamingPolicy#CAMEL_CASE} and {@link NamingPolicy#NO_CHANGE}
     *        both emit the bean's property names unchanged &mdash; see the class documentation.
     * @param output the map into which the flattened bean properties will be put. Must not be {@code null}.
     *        The conversion is not atomic: if it throws (a reference cycle, or a getter that throws), {@code output}
     *        may already hold the entries written before the failure.
     * @throws IllegalArgumentException if {@code output} is {@code null}, or if the traversed bean graph contains a reference cycle,
     *         or if {@code bean} is not {@code null} and its class is not a bean class.
     * @see #beanToFlatMap(Object, Collection, NamingPolicy, IntFunction)
     */
    public static void beanToFlatMap(final Object bean, final boolean ignoreNullProperty, final Set<String> ignoredPropNames,
            final NamingPolicy keyNamingPolicy, final Map<String, Object> output) throws IllegalArgumentException {
        N.checkArgNotNull(output, cs.output);

        beanToFlatMap(bean, ignoreNullProperty, ignoredPropNames, keyNamingPolicy, null, output);
    }

    /**
     * @throws IllegalArgumentException if flattening encounters a cyclic bean reference, or if the class of a non-{@code null}
     *         {@code bean} is not a bean class.
     */
    private static void beanToFlatMap(final Object bean, final boolean ignoreNullProperty, final Collection<String> ignoredPropNames,
            final NamingPolicy keyNamingPolicy, final String parentPropName, final Map<String, Object> output) throws IllegalArgumentException {
        flattenBean(bean, ignoreNullProperty, ignoredPropNames, keyNamingPolicy, parentPropName == null ? null : new StringBuilder(parentPropName),
                parentPropName != null, output);
    }

    private static void flattenBean(final Object bean, final boolean ignoreNullProperty, final Collection<String> ignoredPropNames,
            final NamingPolicy keyNamingPolicy, final StringBuilder path, final boolean hasParent, final Map<String, Object> output) {
        if (bean == null) {
            return;
        }

        final ParserUtil.BeanInfo beanInfo = ParserUtil.getBeanInfo(bean.getClass());

        // Cycle guard - see deepBeanToMap(Object, boolean, Set, NamingPolicy, Map).
        if (!enterDeepBean(bean)) {
            throw new IllegalArgumentException("Cyclic bean reference cannot be flattened: " + ClassUtil.getCanonicalClassName(bean.getClass()));
        }
        try {
            beanToFlatMapBody(bean, beanInfo, ignoreNullProperty, ignoredPropNames, keyNamingPolicy, path, hasParent, output);
        } finally {
            exitDeepBean(bean);
        }
    }

    private static void beanToFlatMapBody(final Object bean, final BeanInfo beanInfo, final boolean ignoreNullProperty,
            final Collection<String> ignoredPropNames, final NamingPolicy keyNamingPolicy, StringBuilder path, final boolean hasParent,
            final Map<String, Object> output) {
        final boolean isCamelCaseOrNoChange = isVerbatimKeyPolicy(keyNamingPolicy);
        final Set<String> canonicalIgnoredPropNames = canonicalPropNames(beanInfo, ignoredPropNames);
        final boolean hasIgnoredPropNames = canonicalIgnoredPropNames != null;

        String propName = null;
        Object propValue = null;

        for (final ParserUtil.PropInfo propInfo : beanInfo.propInfoList) {
            propName = propInfo.name;

            if (hasIgnoredPropNames && canonicalIgnoredPropNames.contains(propName)) {
                continue;
            }

            propValue = propInfo.getPropValue(bean);

            if (ignoreNullProperty && (propValue == null)) {
                continue;
            }

            final boolean nested = isNestedBeanValue(propInfo, propValue);
            final String key = isCamelCaseOrNoChange ? propName : convertPropName(propName, keyNamingPolicy);

            if (!hasParent && !nested) {
                output.put(key, propValue);
            } else {
                // Allocate no prefix buffer for a shallow bean, and share one buffer across the whole nested walk.
                // Only emitted keys become Strings; ancestor prefixes no longer copy all earlier segments.
                if (path == null) {
                    path = new StringBuilder();
                }

                final int parentLength = path.length();

                try {
                    if (hasParent) {
                        path.append(SK._PERIOD);
                    }

                    path.append(key);

                    if (nested) {
                        flattenBean(propValue, ignoreNullProperty, null, keyNamingPolicy, path, true, output);
                    } else {
                        output.put(path.toString(), propValue);
                    }
                } finally {
                    path.setLength(parentLength);
                }
            }
        }
    }

    /**
     * Creates a fluent builder for converting the given bean into a {@link Map}, capping the large family of
     * {@code beanToMap} / {@code deepBeanToMap} / {@code beanToFlatMap} overloads with a single configurable
     * entry point.
     *
     * <p>All configuration methods are optional and may be chained in any order; a terminal method
     * ({@link BeanMapBuilder#toMap()}, {@link BeanMapBuilder#toMap(IntFunction)}, or {@link BeanMapBuilder#into(Map)})
     * produces the result. Property selection is composable: {@code select} restricts the candidate properties
     * (default: all), {@code exclude} removes properties, {@code filter} keeps only properties for which the
     * predicate returns {@code true}, and {@code skipNulls} drops {@code null}-valued properties. By default all
     * properties (including {@code null}-valued ones, at every level) are converted, using
     * {@link NamingPolicy#CAMEL_CASE} keys and a {@link java.util.LinkedHashMap}, in shallow mode.</p>
     *
     * <p><b>This is not a drop-in replacement for {@link #beanToMap(Object)}:</b> {@code beanToMap(bean)} drops
     * {@code null}-valued properties, whereas the builder keeps them unless you call
     * {@link BeanMapBuilder#skipNulls()}. {@code Beans.mapBuilder(bean).skipNulls().toMap()} is the equivalent
     * of {@code Beans.beanToMap(bean)}. The builder's default was chosen to be "convert everything unless told
     * otherwise", so that each configuration method only ever removes properties.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> m = Beans.mapBuilder(user)
     *         .exclude("password")
     *         .skipNulls()
     *         .naming(NamingPolicy.SNAKE_CASE)
     *         .deep()
     *         .toMap();
     *
     * // Filter by name/value (no overload ambiguity: filter is a builder method, not an overload)
     * Map<String, Object> strings = Beans.mapBuilder(user)
     *         .filter((name, value) -> value instanceof String)
     *         .toMap();
     * }</pre>
     *
     * @param bean the bean to convert; if {@code null}, {@code toMap} produces an empty map and {@code into(Map)}
     *        returns the target map unchanged.
     * @return a new {@link BeanMapBuilder} for {@code bean}.
     * @see BeanMapBuilder
     */
    public static BeanMapBuilder mapBuilder(final Object bean) {
        return new BeanMapBuilder(bean);
    }

    /**
     * A fluent builder, created by {@link Beans#mapBuilder(Object)}, that converts a bean into a {@link Map} with
     * configurable property selection, {@code null} handling, key naming, conversion depth, and output map type.
     * Not thread-safe; intended to be configured and consumed in a single statement.
     *
     * <p>Unlike the {@code deepBeanToMap}/{@code beanToFlatMap} overloads that take a {@code selectPropNames}
     * collection - which always drop {@code null} properties inside nested beans - this builder applies
     * {@link #skipNulls()} at every level, so with the default (nulls kept) a nested bean whose properties are
     * all {@code null} still appears in the result.</p>
     *
     * @see Beans#mapBuilder(Object)
     */
    public static final class BeanMapBuilder {
        private enum Shape {
            SHALLOW, DEEP, FLAT
        }

        private final Object bean;
        private Collection<String> selectPropNames;
        private Set<String> excludePropNames;
        private BiPredicate<? super String, Object> propFilter;
        private boolean skipNulls;
        private NamingPolicy namingPolicy = NamingPolicy.CAMEL_CASE;
        private Shape shape = Shape.SHALLOW;

        BeanMapBuilder(final Object bean) {
            this.bean = bean;
        }

        /**
         * Restricts the conversion to the specified properties, in the given order. By default all properties
         * are converted. Calling this replaces any previously specified selection.
         *
         * @param propNames the property names to include; {@code null} clears the selection.
         * @return this builder.
         */
        public final BeanMapBuilder select(final String... propNames) {
            return select(propNames == null ? null : java.util.Arrays.asList(propNames));
        }

        /**
         * Restricts the conversion to the specified properties. By default all properties are converted; passing
         * {@code null} clears the selection (all properties). Calling this replaces any previously specified selection.
         *
         * @param propNames the property names to include; {@code null} clears the selection.
         * @return this builder.
         */
        public BeanMapBuilder select(final Collection<String> propNames) {
            // Copied, like exclude(..): a later change to the caller's collection must not alter this builder.
            this.selectPropNames = propNames == null ? null : new ArrayList<>(propNames);
            return this;
        }

        /**
         * Excludes the specified properties from the conversion. Applies to <b>top-level</b> property names
         * only: under {@link #deep()} or {@link #flat()} a nested bean's property of the same name is still
         * emitted. Calling this replaces any previously specified exclusions.
         *
         * @param propNames the property names to exclude; {@code null} or empty clears the exclusions.
         * @return this builder.
         */
        public final BeanMapBuilder exclude(final String... propNames) {
            return exclude(propNames == null ? null : java.util.Arrays.asList(propNames));
        }

        /**
         * Excludes the specified properties from the conversion. Applies to <b>top-level</b> property names
         * only: under {@link #deep()} or {@link #flat()} a nested bean's property of the same name is still
         * emitted. Calling this replaces any previously specified exclusions.
         *
         * @param propNames the property names to exclude; {@code null} or empty clears the exclusions.
         * @return this builder.
         */
        public BeanMapBuilder exclude(final Collection<String> propNames) {
            this.excludePropNames = N.isEmpty(propNames) ? null : N.newHashSet(propNames);
            return this;
        }

        /**
         * Includes only the properties for which the given predicate returns {@code true}. The predicate receives
         * the property name and its value; it is applied to top-level properties only.
         *
         * @param propFilter the predicate receiving the property name and value.
         * @return this builder.
         * @throws IllegalArgumentException if {@code propFilter} is {@code null}.
         */
        public BeanMapBuilder filter(final BiPredicate<? super String, Object> propFilter) throws IllegalArgumentException {
            N.checkArgNotNull(propFilter, cs.propFilter);

            this.propFilter = propFilter;
            return this;
        }

        /**
         * Drops properties whose value is {@code null}, at the top level and inside nested beans alike. By
         * default {@code null}-valued properties are kept.
         *
         * @return this builder.
         */
        public BeanMapBuilder skipNulls() {
            this.skipNulls = true;
            return this;
        }

        /**
         * Sets the naming policy applied to the map keys. Defaults to {@link NamingPolicy#CAMEL_CASE}.
         *
         * @param keyNamingPolicy the key naming policy; {@code null} resets to {@link NamingPolicy#CAMEL_CASE}.
         * @return this builder.
         */
        public BeanMapBuilder naming(final NamingPolicy keyNamingPolicy) {
            this.namingPolicy = keyNamingPolicy == null ? NamingPolicy.CAMEL_CASE : keyNamingPolicy;
            return this;
        }

        /**
         * Converts properties declared as nested bean types recursively into nested maps. Mutually exclusive with
         * {@link #flat()}: calling both (in either order) throws {@link IllegalStateException}. Calling
         * {@code deep()} more than once is harmless.
         *
         * @return this builder.
         * @throws IllegalStateException if {@link #flat()} has already been called on this builder.
         */
        public BeanMapBuilder deep() throws IllegalStateException {
            if (shape == Shape.FLAT) {
                throw new IllegalStateException("flat() was already called; deep() and flat() are mutually exclusive");
            }

            shape = Shape.DEEP;
            return this;
        }

        /**
         * Flattens properties declared as nested bean types into the resulting map using dot-separated keys (e.g.
         * {@code "address.city"}). Mutually exclusive with {@link #deep()}: calling both (in either order)
         * throws {@link IllegalStateException}. Calling {@code flat()} more than once is harmless.
         *
         * @return this builder.
         * @throws IllegalStateException if {@link #deep()} has already been called on this builder.
         */
        public BeanMapBuilder flat() throws IllegalStateException {
            if (shape == Shape.DEEP) {
                throw new IllegalStateException("deep() was already called; deep() and flat() are mutually exclusive");
            }

            shape = Shape.FLAT;
            return this;
        }

        /**
         * Performs the conversion, returning a {@link java.util.LinkedHashMap}.
         *
         * @return a new {@link java.util.LinkedHashMap} with the converted properties; never {@code null}.
         * @throws IllegalArgumentException if a property selected via {@code select(...)} is not found in the bean class,
         *         or if the bean given to {@link Beans#mapBuilder(Object)} is not {@code null} and its class is not a bean class,
         *         or if, under {@link #deep()} or {@link #flat()}, the traversed bean graph contains a reference cycle.
         */
        public Map<String, Object> toMap() throws IllegalArgumentException {
            return toMap(IntFunctions.ofLinkedHashMap());
        }

        /**
         * Performs the conversion into a map created by the given supplier. Under {@link #deep()} the supplier
         * also creates each nested bean's map.
         *
         * @param <M> the map type.
         * @param mapSupplier a function that creates a new map given an initial capacity.
         * @return the created map with the converted properties; never {@code null}.
         * @throws IllegalArgumentException if a property selected via {@code select(...)} is not found in the bean class, or if {@code mapSupplier}
         *         is {@code null}, or if the bean given to {@link Beans#mapBuilder(Object)} is not {@code null} and its class is not a bean class, or
         *         if, under {@link #deep()} or {@link #flat()}, the traversed bean graph contains a reference cycle.
         * @throws NullPointerException if {@code mapSupplier} returns {@code null}.
         */
        public <M extends Map<String, Object>> M toMap(final IntFunction<? extends M> mapSupplier) throws IllegalArgumentException, NullPointerException {
            N.checkArgNotNull(mapSupplier, cs.mapSupplier);

            final Selection selection = select();
            final M output = N.requireNonNull(mapSupplier.apply(selection == null ? 0 : selection.propInfos().size()), "mapSupplier returned null");
            fill(selection, mapSupplier, output);
            return output;
        }

        /**
         * Performs the conversion into the provided map, which is returned. Existing entries are preserved unless
         * overwritten by a converted key. Under {@link #deep()}, nested beans become
         * {@link java.util.LinkedHashMap}s, since this terminal is given a map rather than a supplier; use
         * {@link #toMap(IntFunction)} to control the nested map type as well.
         *
         * @param <M> the map type.
         * @param output the map to fill; must not be {@code null}.
         * @return {@code output}.
         * @throws IllegalArgumentException if {@code output} is {@code null}, or if a property selected via
         *         {@code select(...)} is not found in the bean class,
         *         or if the bean given to {@link Beans#mapBuilder(Object)} is not {@code null} and its class is not a bean class,
         *         or if, under {@link #deep()} or {@link #flat()}, the traversed bean graph contains a reference cycle.
         */
        public <M extends Map<String, Object>> M into(final M output) throws IllegalArgumentException {
            N.checkArgNotNull(output, cs.output);

            fill(select(), null, output);

            return output;
        }

        /**
         * The properties this builder will emit, in order, plus the values already read for them.
         *
         * <p>{@code values} is {@code null} unless {@code skipNulls} or a {@code propFilter} forced the
         * getters to be read during selection; when it is non-{@code null} it is index-aligned with
         * {@code propInfos}. The entries are de-duplicated by canonical name: two accepted
         * spellings of one property - {@code select("firstName", "FirstName")} - contribute a single entry,
         * read once.</p>
         *
         * @param propInfos the resolved properties to emit, in selection order, without repeats
         * @param values the corresponding values, or {@code null} if no getter has been read yet
         */
        private record Selection(List<PropInfo> propInfos, List<Object> values) {
        }

        /**
         * Resolves which properties to emit, reading each getter <b>at most once</b>.
         *
         * <p>Reading once matters for more than speed: this used to decide inclusion from one read and then
         * let the conversion read the getter a second time, so a getter whose value changed between the two
         * could report non-{@code null} to {@code skipNulls} and then store a {@code null}.</p>
         *
         * @return the resolved selection, or {@code null} if there is no bean to convert
         * @throws IllegalArgumentException if a name passed to {@code select(...)} is not a property
         */
        private Selection select() throws IllegalArgumentException {
            if (bean == null) {
                return null;
            }

            final BeanInfo beanInfo = ParserUtil.getBeanInfo(bean.getClass());
            final boolean needValue = skipNulls || propFilter != null;
            final int expectedSize = selectPropNames == null ? beanInfo.propInfoList.size() : selectPropNames.size();
            final List<PropInfo> propInfos = new ArrayList<>(expectedSize);
            final List<Object> values = needValue ? new ArrayList<>(expectedSize) : null;
            final Set<String> excludes = canonicalPropNames(beanInfo, excludePropNames);

            if (selectPropNames == null) {
                // propInfoList cannot contain the same property twice, so no de-duplication is needed here.
                for (final PropInfo propInfo : beanInfo.propInfoList) {
                    accept(propInfo, needValue, excludes, null, propInfos, values);
                }
            } else {
                // Two accepted spellings of one property (say "firstName" and "first_name") resolve to the
                // same PropInfo and must contribute one entry: without this the getter would be read twice
                // and a propFilter consulted twice for the same value.
                final Set<String> seen = N.newHashSet(selectPropNames.size());

                for (final String propName : selectPropNames) {
                    final PropInfo propInfo = beanInfo.getPropInfo(propName);

                    if (propInfo == null) {
                        throw new IllegalArgumentException("Property: " + propName + " is not found in bean class: " + beanInfo.clazz);
                    }

                    accept(propInfo, needValue, excludes, seen, propInfos, values);
                }
            }

            return new Selection(propInfos, values);
        }

        private void accept(final PropInfo propInfo, final boolean needValue, final Set<String> excludes, final Set<String> seen,
                final List<PropInfo> propInfos, final List<Object> values) {
            // Always the canonical name: it is what becomes the map key, what `excludes` is resolved to, and
            // what a propFilter is handed - so a filter written against property names keeps matching after
            // a select(..) is added.
            final String propName = propInfo.name;

            if (seen != null && !seen.add(propName)) {
                return;
            }

            if (excludes != null && excludes.contains(propName)) {
                return;
            }

            if (!needValue) {
                propInfos.add(propInfo);
                return;
            }

            final Object value = propInfo.getPropValue(bean);

            if ((skipNulls && value == null) || (propFilter != null && !propFilter.test(propName, value))) {
                return;
            }

            propInfos.add(propInfo);
            values.add(value);
        }

        /**
         * Emits the resolved selection into {@code output}.
         *
         * <p>{@code skipNulls} is carried into the nested levels, not applied only to the top one. The
         * per-property helpers used to hard-code "drop nested nulls", which contradicted this builder's
         * documented default of converting every property: under {@link #flat()} a nested bean whose
         * properties were all {@code null} disappeared from the result entirely, and under {@link #deep()} it
         * came back as an empty map.</p>
         *
         * @param selection the properties (and, when already read, the values) to emit
         * @param nestedMapSupplier builds nested maps under {@link #deep()}; {@code null} means
         *        {@link java.util.LinkedHashMap}
         * @param output the map being filled
         */
        private void fill(final Selection selection, final IntFunction<? extends Map<String, Object>> nestedMapSupplier, final Map<String, Object> output) {
            if (bean == null) {
                return;
            }

            if (shape == Shape.SHALLOW) {
                fillProps(selection, null, output);
                return;
            }

            if (!enterDeepBean(bean)) {
                final String prefix = shape == Shape.FLAT ? "Cyclic bean reference cannot be flattened: "
                        : "Cyclic bean reference cannot be converted to a map: ";
                throw new IllegalArgumentException(prefix + ClassUtil.getCanonicalClassName(bean.getClass()));
            }
            try {
                fillProps(selection, nestedMapSupplier, output);
            } finally {
                exitDeepBean(bean);
            }
        }

        private void fillProps(final Selection selection, final IntFunction<? extends Map<String, Object>> nestedMapSupplier,
                final Map<String, Object> output) {
            final List<PropInfo> propInfos = selection.propInfos();
            final List<Object> values = selection.values();
            final boolean isCamelCaseOrNoChange = isVerbatimKeyPolicy(namingPolicy);

            for (int i = 0, size = propInfos.size(); i < size; i++) {
                final PropInfo propInfo = propInfos.get(i);
                final String propName = propInfo.name;
                final Object propValue = values != null ? values.get(i) : propInfo.getPropValue(bean);

                switch (shape) {
                    case DEEP:
                        putDeep(propInfo, propName, propValue, skipNulls, namingPolicy, nestedMapSupplier, output);
                        break;
                    case FLAT:
                        putFlat(propInfo, propName, propValue, skipNulls, namingPolicy, output);
                        break;
                    default:
                        output.put(isCamelCaseOrNoChange ? propName : convertPropName(propName, namingPolicy), propValue);
                }
            }
        }
    }

    /**
     * Creates a new instance of the specified class.
     *
     * <p>This method simply delegates to {@link N#newInstance(Class)}: it does <b>not</b> check that
     * {@code targetType} is a bean class, and it inherits that method's rules. A concrete class is created
     * through its accessible no-argument constructor. An abstract {@link java.util.Collection} or {@link Map}
     * type (e.g. {@code List}, {@code Set}, {@code Map}) is created as its registered default implementation
     * ({@code ArrayList}, {@code HashSet}, {@code HashMap}, ...), and a non-bean type such as {@code String}
     * is created as well ({@code ""}). Any other abstract class or interface is rejected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // user.getName() returns null; user.getAge() returns 0
     * User user = Beans.newBean(User.class);   // returns a new User instance
     *
     * Beans.newBean(List.class);          // returns a new ArrayList (no bean check)
     * Beans.newBean(AbstractUser.class);  // throws IllegalArgumentException (abstract)
     * }</pre>
     *
     * @param <T> the type of the object to be created.
     * @param targetType the class to instantiate; must not be {@code null}. A concrete class needs an accessible
     *        no-argument constructor.
     * @return a new instance of the specified class; never {@code null}.
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or the class cannot be
     *         instantiated (e.g., abstract - other than the Collection/Map types above - or no accessible no-arg constructor).
     * @throws RuntimeException if reflective construction is inaccessible, instantiation fails, or the invoked constructor
     *         throws an exception.
     */
    public static <T> T newBean(final Class<T> targetType) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(targetType, cs.targetType);

        return N.newInstance(targetType);
    }

    /**
     * {@code targetBeanInfo.createBeanResult()} for the {@code copyAs} family, rejecting an abstract target
     * class up front with the {@link IllegalArgumentException} {@link #newBean(Class)} uses.
     *
     * <p>An abstract class without a builder was classified as an immutable bean and reached
     * {@code createArgsForConstructor}, which threw an undocumented {@link UnsupportedOperationException}
     * claiming a missing all-arguments constructor - the real problem is that the class is abstract. An
     * abstract class <i>with</i> a detected builder (AutoValue style) is still created through that builder.</p>
     *
     * @param targetBeanInfo the target's bean info
     * @param targetType the target class
     * @return the intermediate result to populate
     * @throws IllegalArgumentException if {@code targetType} is abstract and has no builder
     */
    private static Object createCopyTarget(final BeanInfo targetBeanInfo, final Class<?> targetType) throws IllegalArgumentException {
        if (Modifier.isAbstract(targetType.getModifiers()) && getBuilderInfo(targetType) == null) {
            throw new IllegalArgumentException("Can't create instance for abstract class: " + ClassUtil.getCanonicalClassName(targetType));
        }

        return targetBeanInfo.createBeanResult();
    }

    /**
     * Remembers, per class, that Kryo could not <i>shallow</i>-copy it, so the next shallow copy of the same
     * class does not pay for the failed attempt again. A shallow copy only touches the root object, so its
     * failure really is a verdict on the class.
     *
     * <p>Deep-copy failures are deliberately <b>not</b> memoized. They are usually caused by the data - an
     * {@code Object}-, interface- or collection-typed field holding a value Kryo cannot instantiate - and say
     * nothing about the root class. Memoizing them switched the whole root class (even {@code ArrayList}) to the
     * XML round trip for the rest of the JVM's life after one bad instance, so later copies of good instances
     * silently lost shared identity and cyclic copies that had worked started to throw.</p>
     *
     * <p><b>Why {@link ClassValue} and not a {@code Set<Class<?>>}:</b> a {@code static} set of {@code Class}
     * objects is never evicted and therefore pins every class it holds - and its {@code ClassLoader} - for the
     * life of the JVM. {@code ClassValue} stores its value on the class itself, so the entry dies with the
     * class. (A {@code WeakHashMap<Class<?>, ?>} would <em>not</em> work here for the general case: a value
     * that refers back to its key keeps the weak entry alive.)</p>
     *
     * <p>There used to be a deep-copy flag here as well; one shared flag once disabled both paths on either
     * failure, and a separate deep flag still made the deep path depend on what had been copied before.</p>
     */
    private static final ClassValue<KryoSupport> kryoSupport = new ClassValue<>() {
        @Override
        protected KryoSupport computeValue(final Class<?> type) {
            return new KryoSupport();
        }
    };

    /** Per-class Kryo fallback state; see {@link #kryoSupport}. */
    private static final class KryoSupport {
        private volatile boolean shallowCopyUnsupported = false;
    }

    /**
     * Creates a deep clone of the given object using Kryo copying or an XML round trip.
     *
     * <p>This method first attempts Kryo's object-copy operation when available, then falls back
     * to serializing and deserializing XML. Both mechanisms copy nested objects as supported by
     * their serializers; objects treated as immutable may be shared.</p>
     *
     * <p>The object must support Kryo copying or XML serialization. If the Kryo copy
     * throws a {@link RuntimeException}, the method falls back to XML serialization.</p>
     *
     * <p>Kryo is used only for a same-class copy when Kryo is on the classpath, and that path
     * preserves cycles and shared identity. {@link #deepCopyAs(Object, Class)} to a different type
     * always uses XML. The XML round-trip does not restore cyclic graphs and is capped at the
     * parser's serialization depth (256); a cycle typically surfaces as a parse/serialization
     * exception rather than a restored back-reference.</p>
     *
     * <p>Note: this method returns {@code null} for a {@code null} source, whereas
     * {@link #deepCopyAs(Object, Class)} returns a new empty instance of the target type.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User original = new User("John", 25);
     *
     * User clone = Beans.deepCopy(original);
     *
     * // clone != original but clone.getName().equals("John")
     * // original.getName() is still "John"
     * clone.setName("Jane");
     *
     * Beans.deepCopy(null);   // returns null
     * }</pre>
     *
     * @param <T> the type of the object to be cloned.
     * @param obj the object to clone; must support Kryo copying or Abacus XML serialization.
     * @return a deep clone of the object, or {@code null} if {@code obj} is {@code null}.
     * @throws RuntimeException if the object cannot be copied by either mechanism. Kryo failures are absorbed
     *         (the XML round trip is tried next), but a failure of the XML round trip itself propagates as
     *         whatever the parser raises - typically a {@link com.landawn.abacus.exception.ParsingException}, or an
     *         {@link Error} such as {@code NoClassDefFoundError} when the XML binding API is absent.
     * @see #deepCopyAs(Object, Class)
     */
    @MayReturnNull
    @SuppressWarnings("unchecked")
    public static <T> T deepCopy(final T obj) throws RuntimeException {
        if (obj == null) {
            return null; // NOSONAR
        }

        return (T) deepCopyAs(obj, obj.getClass());
    }

    /**
     * Creates a deep clone of the given object and converts it to the specified target type.
     *
     * <p>A same-class copy may use Kryo's object-copy operation. Otherwise, this method serializes
     * the object to XML and deserializes it as an instance of the target type. This is useful for
     * creating type-converted copies or for ensuring type safety when cloning objects.</p>
     *
     * <p>If the source object is {@code null}, the method creates a new instance of the
     * target type by calling {@link #copyAs(Object, Class)} for bean targets or
     * {@link N#newInstance(Class)} for non-bean targets (which requires an accessible no-arg
     * constructor).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 25);
     * User copy = Beans.deepCopyAs(user, User.class);   // returns a populated User copy
     *
     * // Null source produces a new empty (non-null) instance
     * User empty = Beans.deepCopyAs(null, User.class);   // returns a new empty User
     *
     * Beans.deepCopyAs(user, null);                      // throws IllegalArgumentException
     * }</pre>
     *
     * @param <T> the type of the target object.
     * @param obj the source object; if {@code null}, a new empty instance of {@code targetType} is returned.
     * @param targetType the class of the target type to create; must not be {@code null}.
     * @return a new instance of the target type populated from the source object; never {@code null}.
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or if {@code obj} is {@code null} and
     *         {@code targetType} cannot be instantiated: a non-bean class that is abstract or has no accessible no-arg
     *         constructor, or an abstract bean class with no detected builder.
     * @throws UnsupportedOperationException if {@code obj} is {@code null} and {@code targetType} is a bean class that is not abstract
     *         but is treated as an immutable bean (for example it has no accessible no-arg constructor) and has neither a builder nor a
     *         constructor taking all its properties, so no instance of it can be created.
     * @throws RuntimeException if the object cannot be copied by either mechanism - see {@link #deepCopy(Object)}.
     *         A Kryo {@link RuntimeException} is absorbed and the XML round trip is used <em>for that call only</em>:
     *         the next copy of the same class tries Kryo again, so one instance Kryo cannot copy does not change
     *         how later instances are copied. An {@link Error} raised by Kryo is <em>not</em> absorbed, because an
     *         {@code OutOfMemoryError} or {@code StackOverflowError} must reach the caller.
     */
    @SuppressWarnings("unchecked")
    public static <T> T deepCopyAs(final Object obj, @NotNull final Class<? extends T> targetType) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(targetType, cs.targetType);

        if (obj == null) {
            if (isBeanClass(targetType)) {
                return copyAs(null, targetType);
            } else {
                return N.newInstance(targetType);
            }
        }

        final Class<?> srcCls = obj.getClass();
        Object copy = null;

        if (Utils.kryoParser != null && targetType.equals(srcCls)) {
            try {
                copy = Utils.kryoParser.deepCopy(obj);
            } catch (final RuntimeException e) {
                // RuntimeException only, never Throwable: an OutOfMemoryError or StackOverflowError must reach
                // the caller. And NOT memoized per class: a deep-copy failure is usually caused by this
                // instance's data (an Object/interface/collection-typed field holding something Kryo cannot
                // instantiate), and remembering it switched every later copy of the class - even
                // java.util.ArrayList - to the XML round trip, which loses shared identity and cannot copy
                // cycles. See kryoSupport.

                // Fall through to the XML round-trip below, for this call only.
            }
        }

        if (copy == null) {
            final String xml = Utils.abacusXmlParser.serialize(obj, Utils.xscForClone);
            copy = Utils.abacusXmlParser.deserialize(xml, targetType);
        }

        return (T) copy;
    }

    /**
     * Creates a shallow copy of the given source bean.
     *
     * <p>This method creates a new instance of the same class as the source bean and copies
     * all property values from the source to the new instance. Unlike {@link #deepCopy(Object)},
     * this method performs a shallow copy - nested objects are not cloned but referenced.</p>
     *
     * <p>Note: this method returns {@code null} for a {@code null} source, whereas
     * {@link #copyAs(Object, Class)} returns a new empty instance of the target type.</p>
     *
     * <p><b>Non-property state:</b> because nothing here narrows the copy, this overload can take the optimized
     * whole-object shortcut described in {@link #copyAs(Object, Class)} - and so can
     * {@link #copy(Object, Collection)} with a {@code null} selection and {@link #copy(Object, BiPredicate)} with
     * {@link BiPredicates#alwaysTrue()}. That shortcut also carries fields which are <i>not</i> properties (a
     * private field with no accessor, for instance), and it is only available when the optional Kryo library
     * initializes successfully. Do not rely on non-property field state being either preserved or reset; pass an
     * explicit selection when only the properties must be copied.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User original = new User("John", 25);
     *
     * // copy != original; copy.getName() returns "John", copy.getAge() returns 25
     * User copy = Beans.copy(original);
     *
     * Beans.copy((User) null);   // returns null
     * }</pre>
     *
     * @param <T> the type of the source bean.
     * @param sourceBean the source bean to copy; may be {@code null}.
     * @return a new instance of the same class as {@code sourceBean} with all properties copied,
     *         or {@code null} if {@code sourceBean} is {@code null}.
     * @throws IllegalArgumentException if the copy is made property by property (not by the optimized whole-object copy) and the class of
     *         {@code sourceBean} is not a bean class.
     * @throws UnsupportedOperationException if the copy is made property by property and the class of {@code sourceBean} is treated as
     *         an immutable bean (for example it has no accessible no-arg constructor) that has neither a builder nor a constructor taking
     *         all its properties, so no instance of it can be created.
     */
    @MayReturnNull
    @SuppressWarnings("unchecked")
    public static <T> T copy(final T sourceBean) throws IllegalArgumentException {
        if (sourceBean == null) {
            return null; // NOSONAR
        }

        return copyAs(sourceBean, (Class<T>) sourceBean.getClass());
    }

    /**
     * Creates a shallow copy of the source bean with only selected properties.
     *
     * <p>This method creates a new instance of the same class as the source bean and copies
     * only the specified properties. Properties not in the selection list will have their
     * default values in the new instance.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User original = new User("John", 25);
     *
     * // Copy only "name"
     * // partial.getName() returns "John"; partial.getAge() returns 0 (default)
     * User partial = Beans.copy(original, Arrays.asList("name"));
     *
     * Beans.copy(original, Collections.emptyList());   // returns an empty copy (no props set)
     * }</pre>
     *
     * @param <T> the type of the source bean.
     * @param sourceBean the source bean to copy; may be {@code null}.
     * @param selectPropNames the property names to copy; unselected properties retain their default values.
     *        If {@code null}, all properties are copied; an empty collection copies no properties.
     * @return a new instance of the same class as {@code sourceBean} with the selected properties copied,
     *         or {@code null} if {@code sourceBean} is {@code null}.
     * @throws IllegalArgumentException if a selected property is not found in the bean class,
     *         or if the copy is made property by property (not by the optimized whole-object copy) and the class of a
     *         non-{@code null} {@code sourceBean} is not a bean class.
     *         A selected read-only target property is rejected with this exception as well.
     * @throws UnsupportedOperationException if the copy is made property by property and the class of {@code sourceBean} is treated as
     *         an immutable bean (for example it has no accessible no-arg constructor) that has neither a builder nor a constructor taking
     *         all its properties, so no instance of it can be created.
     */
    @MayReturnNull
    public static <T> T copy(final T sourceBean, final Collection<String> selectPropNames) throws IllegalArgumentException {
        if (sourceBean == null) {
            return null; // NOSONAR
        }

        return copyAs(sourceBean, selectPropNames, (Class<T>) sourceBean.getClass());
    }

    /**
     * Creates a shallow copy of the source bean with properties filtered by a predicate.
     *
     * <p>This method creates a new instance of the same class as the source bean and copies
     * only the properties that pass the filter predicate. The predicate receives the property
     * name and value and should return {@code true} to include the property in the copy.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User original = new User("John", 25);
     *
     * // Copy only String-valued properties
     * User copy = Beans.copy(original,
     *     (propName, propValue) -> propValue instanceof String);
     * // copy.getName() returns "John"; copy.getAge() returns 0 (age is int, filtered out)
     * }</pre>
     *
     * @param <T> the type of the source bean.
     * @param sourceBean the source bean to copy; may be {@code null}.
     * @param propFilter a predicate receiving the property name and value; returns {@code true} to include
     *        the property in the copy.
     * @return a new instance of the same class as {@code sourceBean} with the properties that pass
     *         {@code propFilter} copied, or {@code null} if {@code sourceBean} is {@code null}.
     * @throws IllegalArgumentException if {@code propFilter} is {@code null},
     *         or if the copy is made property by property (not by the optimized whole-object copy) and the class of a
     *         non-{@code null} {@code sourceBean} is not a bean class.
     * @throws UnsupportedOperationException if the copy is made property by property and the class of {@code sourceBean} is treated as
     *         an immutable bean (for example it has no accessible no-arg constructor) that has neither a builder nor a constructor taking
     *         all its properties, so no instance of it can be created.
     * @see Fn#identity()
     * @see Fn#selectFirst()
     */
    @MayReturnNull
    public static <T> T copy(final T sourceBean, final BiPredicate<? super String, Object> propFilter) throws IllegalArgumentException {
        N.checkArgNotNull(propFilter, cs.propFilter);

        if (sourceBean == null) {
            return null; // NOSONAR
        }

        return copyAs(sourceBean, propFilter, (Class<T>) sourceBean.getClass());
    }

    /**
     * Creates a new instance of the specified target type with properties copied from the source bean.
     *
     * <p>This method is useful for converting between different bean types that share common
     * properties. Properties are matched by name - if a property exists in both source and
     * target types with the same name, its value will be copied.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 25);
     *
     * // Convert/copy to another bean type that shares property names
     * UserDTO dto = Beans.copyAs(user, UserDTO.class);   // returns UserDTO with matching properties
     *
     * Beans.copyAs(null, User.class);          // returns a new empty (non-null) instance
     * Beans.copyAs(user, (Class<User>) null);  // throws IllegalArgumentException
     * }</pre>
     *
     * <p><b>Non-property state:</b> when {@code targetType} is the source's own class and no property
     * selection or name conversion is requested, an optimized whole-object copy may be used instead of a
     * property-by-property copy. That copy also carries fields which are <i>not</i> properties, and it is
     * only available when the optional Kryo library initializes successfully. Do not rely on non-property
     * field state being either preserved or reset by this method.
     * <br>The same shortcut is reachable from every {@code copyAs} overload that ends up asking for "all
     * properties, unrenamed, into the source's own class": a {@code null} {@code selectPropNames}, a
     * {@code propFilter} of {@link BiPredicates#alwaysTrue()}, and a {@code propNameConverter} of
     * {@link Fn#identity()}. It is <em>not</em> reachable from
     * {@link #copyAs(Object, boolean, Set, Class)}, which must skip {@code null}/default source values and
     * so always copies property by property.</p>
     *
     * @param <T> the type of the target bean.
     * @param sourceBean the source bean to copy properties from; may be {@code null}.
     * @param targetType the class of the target bean to create; must not be {@code null}.
     * @return a new instance of the target type with matching properties copied from {@code sourceBean};
     *         never {@code null}.
     * @throws IllegalArgumentException if {@code targetType} is {@code null},
     *         or if the copy is made property by property (not by the optimized whole-object copy) and {@code targetType}, or the class of a
     *         non-{@code null} {@code sourceBean}, is not a bean class.
     *         An abstract {@code targetType} with no detected builder is rejected with this exception as well
     *         (it cannot be instantiated).
     * @throws UnsupportedOperationException if the copy is made property by property and {@code targetType} is not abstract but is
     *         treated as an immutable bean (for example it has no accessible no-arg constructor) that has neither a builder nor a
     *         constructor taking all its properties, so no instance of it can be created.
     */
    public static <T> T copyAs(final Object sourceBean, final Class<? extends T> targetType) throws IllegalArgumentException {
        return copyAs(sourceBean, (Collection<String>) null, targetType);
    }

    /**
     * Creates a new instance of the target type with selected properties copied from the source bean.
     *
     * <p>This method allows selective property copying when converting between different bean types.
     * Only properties whose names are in the selection list will be copied, and they must exist
     * in both source and target types.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * UserEntity entity = new UserEntity("John", 25, "john@example.com", "password123");
     *
     * // Convert to DTO excluding sensitive data
     * UserDTO dto = Beans.copyAs(entity,
     *     Arrays.asList("name", "age", "email"),
     *     UserDTO.class); // dto has name, age, and email but not password
     * }</pre>
     *
     * @param <T> the type of the target bean.
     * @param sourceBean the source bean to copy properties from; may be {@code null}.
     * @param selectPropNames the property names to copy; unselected properties retain their default values.
     *        If {@code null}, all matching properties are copied; an empty collection copies no properties.
     * @param targetType the class of the target bean to create; must not be {@code null}.
     * @return a new instance of the target type with the selected properties copied; never {@code null}.
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or if a selected property is not found
     *         in the source bean or in the target bean,
     *         or if the copy is made property by property (not by the optimized whole-object copy) and {@code targetType}, or the class of a
     *         non-{@code null} {@code sourceBean}, is not a bean class.
     *         An abstract {@code targetType} with no detected builder is rejected with this exception as well
     *         (it cannot be instantiated).
     *         A selected read-only target property is rejected with this exception as well.
     * @throws UnsupportedOperationException if the copy is made property by property and {@code targetType} is not abstract but is
     *         treated as an immutable bean (for example it has no accessible no-arg constructor) that has neither a builder nor a
     *         constructor taking all its properties, so no instance of it can be created.
     */
    public static <T> T copyAs(final Object sourceBean, final Collection<String> selectPropNames, @NotNull final Class<? extends T> targetType)
            throws IllegalArgumentException {
        return copyAs(sourceBean, selectPropNames, Fn.identity(), targetType);
    }

    /**
     * Creates a new instance of the target type with selected properties copied from the source bean,
     * applying property name conversion.
     *
     * <p>This method is useful when property names differ between source and target beans.
     * The property name converter function transforms source property names to their corresponding
     * target property names.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Source has camelCase, target expects snake_case
     * UserEntity entity = new UserEntity();
     * entity.setFirstName("John");
     * entity.setLastName("Doe");
     *
     * UserDTO dto = Beans.copyAs(entity,
     *     Arrays.asList("firstName", "lastName"),
     *     propName -> Strings.toSnakeCase(propName),
     *     UserDTO.class);
     * // dto.first_name will be "John"
     * // dto.last_name will be "Doe"
     * }</pre>
     *
     * @param <T> the type of the target bean.
     * @param sourceBean the source bean to copy properties from; may be {@code null}.
     * @param selectPropNames the source property names to copy; if {@code null}, all matching properties
     *        are copied; an empty collection copies no properties.
     * @param propNameConverter a function that converts each source property name to the corresponding
     *        target property name; use {@link Fn#identity()} to keep names unchanged.
     * @param targetType the class of the target bean to create; must not be {@code null}.
     * @return a new instance of the target type with properties copied and names converted; never {@code null}.
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or if a selected property is not found
     *         in the source bean or its (converted) name is not found in the target bean, or if
     *         {@code propNameConverter} is {@code null},
     *         or if the copy is made property by property (not by the optimized whole-object copy) and {@code targetType}, or the class of a
     *         non-{@code null} {@code sourceBean}, is not a bean class.
     *         An abstract {@code targetType} with no detected builder is rejected with this exception as well
     *         (it cannot be instantiated).
     *         A selected read-only target property is rejected with this exception as well.
     * @throws UnsupportedOperationException if the copy is made property by property and {@code targetType} is not abstract but is
     *         treated as an immutable bean (for example it has no accessible no-arg constructor) that has neither a builder nor a
     *         constructor taking all its properties, so no instance of it can be created.
     * @see Fn#identity()
     * @see Fn#selectFirst()
     */
    @SuppressWarnings("unchecked")
    public static <T> T copyAs(final Object sourceBean, final Collection<String> selectPropNames, final Function<String, String> propNameConverter,
            @NotNull final Class<? extends T> targetType) throws IllegalArgumentException {
        N.checkArgNotNull(propNameConverter, cs.propNameConverter);
        N.checkArgNotNull(targetType, cs.targetType);

        if (sourceBean != null) {
            final Class<?> srcCls = sourceBean.getClass();

            // The Kryo shortcut copies properties verbatim, so it must not be taken when a
            // non-identity propNameConverter is supposed to remap property names.
            if (selectPropNames == null && propNameConverter == Fn.<String> identity() && Utils.kryoParser != null && targetType.equals(srcCls)
                    && !kryoSupport.get(srcCls).shallowCopyUnsupported) {
                try {
                    final T copy = (T) Utils.kryoParser.shallowCopy(sourceBean);

                    if (copy != null) {
                        return copy;
                    }
                } catch (final RuntimeException e) {
                    // A shallow copy only touches the root, so a RuntimeException is Kryo's structural verdict
                    // on the class and is remembered (see kryoSupport); an Error must reach the caller.
                    kryoSupport.get(srcCls).shallowCopyUnsupported = true;

                    // Fall through to the property-by-property copy below.
                }
            }
        }

        final BeanInfo targetBeanInfo = ParserUtil.getBeanInfo(targetType);
        Object result = createCopyTarget(targetBeanInfo, targetType);

        if (sourceBean != null) {
            mergeInto(sourceBean, result, selectPropNames, propNameConverter, Fn.selectFirst(), targetBeanInfo);
        }

        result = targetBeanInfo.finishBeanResult(result);

        return (T) result;
    }

    /**
     * Creates a new instance of the target type with properties filtered by a predicate and copied from the source bean.
     *
     * <p>This method combines property filtering with type conversion. Only properties that pass
     * the filter predicate will be copied to the new instance of the target type.</p>
     *
     * <p><b>A filter is a selection, not a sieve.</b> Unlike {@link #copyAs(Object, Class)} - which silently
     * skips a source property the target does not have, and is what makes copying into a narrower DTO work -
     * a property that <i>passes</i> the filter is treated as explicitly requested, so it must exist on the
     * target too or an {@link IllegalArgumentException} is thrown. Exclude such properties in the filter
     * itself, or drop the filter, if that is not what you want. A passing property the target cannot write - a
     * read-only property - is skipped.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * UserEntity entity = new UserEntity("John", 25, null, "password123");
     *
     * // Copy only non-null and non-sensitive properties
     * UserDTO dto = Beans.copyAs(entity,
     *     (propName, propValue) -> propValue != null && !propName.equals("password"),
     *     UserDTO.class); // dto has name and age but not email (null) or password
     * }</pre>
     *
     * @param <T> the type of the target bean.
     * @param sourceBean the source bean to copy properties from; may be {@code null}.
     * @param propFilter a predicate receiving the property name and value; returns {@code true} to include
     *        the property in the copy.
     * @param targetType the class of the target bean to create; must not be {@code null}.
     * @return a new instance of the target type with filtered properties copied; never {@code null}.
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or if a source property that passes
     *         the filter has no matching property in the target bean, or if {@code propFilter} is {@code null},
     *         or if the copy is made property by property (not by the optimized whole-object copy) and {@code targetType}, or the class of a
     *         non-{@code null} {@code sourceBean}, is not a bean class.
     *         An abstract {@code targetType} with no detected builder is rejected with this exception as well
     *         (it cannot be instantiated).
     * @throws UnsupportedOperationException if the copy is made property by property and {@code targetType} is not abstract but is
     *         treated as an immutable bean (for example it has no accessible no-arg constructor) that has neither a builder nor a
     *         constructor taking all its properties, so no instance of it can be created.
     * @see Fn#identity()
     * @see Fn#selectFirst()
     */
    public static <T> T copyAs(final Object sourceBean, final BiPredicate<? super String, Object> propFilter, final Class<? extends T> targetType)
            throws IllegalArgumentException {
        N.checkArgNotNull(propFilter, cs.propFilter);

        return copyAs(sourceBean, propFilter, Fn.identity(), targetType);
    }

    /**
     * Creates a new instance of the target type with properties filtered by a predicate and copied from the source bean,
     * applying property name conversion.
     *
     * <p>This method provides the most flexible copying mechanism, combining property filtering,
     * name conversion, and type conversion in a single operation.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * UserEntity entity = new UserEntity();
     * entity.setFirstName("John");
     * entity.setLastName("Doe");
     * entity.setPassword("secret");
     *
     * // Copy non-sensitive properties with name conversion
     * UserDTO dto = Beans.copyAs(entity,
     *     (propName, propValue) -> !propName.equals("password"),
     *     propName -> Strings.toSnakeCase(propName),
     *     UserDTO.class);
     * // dto.first_name will be "John"
     * // dto.last_name will be "Doe"
     * // password is excluded
     * }</pre>
     *
     * @param <T> the type of the target bean.
     * @param sourceBean the source bean to copy properties from; may be {@code null}.
     * @param propFilter a predicate receiving the property name and value; returns {@code true} to include
     *        the property in the copy.
     * @param propNameConverter a function that converts each source property name to the corresponding
     *        target property name; use {@link Fn#identity()} to keep names unchanged.
     * @param targetType the class of the target bean to create; must not be {@code null}.
     * @return a new instance of the target type with filtered and name-converted properties copied;
     *         never {@code null}.
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or if a source property that passes
     *         the filter has no matching (converted) property name in the target bean, or if any of
     *         {@code propFilter}, {@code propNameConverter} is {@code null},
     *         or if the copy is made property by property (not by the optimized whole-object copy) and {@code targetType}, or the class of a
     *         non-{@code null} {@code sourceBean}, is not a bean class.
     *         An abstract {@code targetType} with no detected builder is rejected with this exception as well
     *         (it cannot be instantiated).
     * @throws UnsupportedOperationException if the copy is made property by property and {@code targetType} is not abstract but is
     *         treated as an immutable bean (for example it has no accessible no-arg constructor) that has neither a builder nor a
     *         constructor taking all its properties, so no instance of it can be created.
     * @see Fn#identity()
     * @see Fn#selectFirst()
     */
    public static <T> T copyAs(final Object sourceBean, final BiPredicate<? super String, Object> propFilter, final Function<String, String> propNameConverter,
            final Class<? extends T> targetType) throws IllegalArgumentException {
        N.checkArgNotNull(propFilter, cs.propFilter);
        N.checkArgNotNull(propNameConverter, cs.propNameConverter);
        N.checkArgNotNull(targetType, cs.targetType);

        if (sourceBean != null) {
            final Class<?> srcCls = sourceBean.getClass();

            // The Kryo shortcut copies properties verbatim, so it must not be taken when a
            // non-identity propNameConverter is supposed to remap property names.
            if (propFilter == BiPredicates.alwaysTrue() && propNameConverter == Fn.<String> identity() && Utils.kryoParser != null && targetType.equals(srcCls)
                    && !kryoSupport.get(srcCls).shallowCopyUnsupported) {
                try {
                    final T copy = (T) Utils.kryoParser.shallowCopy(sourceBean);

                    if (copy != null) {
                        return copy;
                    }
                } catch (final RuntimeException e) {
                    // A shallow copy only touches the root, so a RuntimeException is Kryo's structural verdict
                    // on the class and is remembered (see kryoSupport); an Error must reach the caller.
                    kryoSupport.get(srcCls).shallowCopyUnsupported = true;

                    // Fall through to the property-by-property copy below.
                }
            }
        }

        final BeanInfo targetBeanInfo = ParserUtil.getBeanInfo(targetType);
        Object result = createCopyTarget(targetBeanInfo, targetType);

        if (sourceBean != null) {
            mergeIntoIf(sourceBean, result, propFilter, propNameConverter, Fn.selectFirst(), targetBeanInfo);
        }

        result = targetBeanInfo.finishBeanResult(result);

        return (T) result;
    }

    /**
     * Creates a new instance of the target type with properties copied from the source bean,
     * excluding specified properties and optionally ignoring unmatched properties.
     *
     * <p>This method is useful when you want to copy most properties except for a specific set.
     * The {@code ignoreUnmatchedProperty} parameter controls whether an exception is thrown
     * when a property exists in the source but not in the target.</p>
     *
     * <p><b>Note:</b> unlike the other {@code copyAs} overloads, source properties whose value is
     * {@code null}, or equal to its <i>runtime</i> type's default value as reported by {@code N.defaultValueOf}
     * - an <i>empty optional</i> ({@code java.util.Optional/OptionalInt/OptionalLong/OptionalDouble},
     * {@code u.Optional*} or {@code u.Nullable}), a {@link Holder} holding {@code null} - are skipped: for
     * those properties the new instance keeps the value assigned by its constructor/initializer. Every other
     * value is copied - including {@code 0}, {@code false} and {@code ""}, since primitives are read as their
     * boxed wrappers, whose default value is {@code null}. The unmatched-property check (and the resulting exception when
     * {@code ignoreUnmatchedProperty} is {@code false}) is therefore only applied to source properties
     * whose value is copied.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * UserEntity entity = new UserEntity("John", 25, "john@example.com", "password123");
     *
     * // Copy all properties except sensitive ones
     * UserDTO dto = Beans.copyAs(entity,
     *     true,
     *     N.asSet("password", "internalId"),
     *     UserDTO.class); // dto has all properties except password and internalId
     * }</pre>
     *
     * @param <T> the type of the target bean.
     * @param sourceBean the source bean to copy properties from; may be {@code null}.
     * @param ignoreUnmatchedProperty if {@code true}, source properties without a matching target property
     *        are silently skipped; if {@code false}, an {@link IllegalArgumentException} is thrown. A target property that
     *        cannot be written (a read-only property) counts as unmatched.
     * @param ignoredPropNames a set of source property names to exclude from copying; ignored if {@code null}.
     *        Each name is resolved the way a selected name is (case-insensitive, underscores ignored), so any
     *        accepted spelling of a property excludes it; a name matching no property excludes nothing.
     * @param targetType the class of the target bean to create; must not be {@code null}.
     * @return a new instance of the target type with properties copied (excluding ignored ones);
     *         never {@code null}.
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or if {@code ignoreUnmatchedProperty}
     *         is {@code false} and an unmatched property with a non-{@code null}, non-default source value is found (see above),
     *         or if {@code targetType}, or the class of a non-{@code null} {@code sourceBean}, is not a bean class.
     *         An abstract {@code targetType} with no detected builder is rejected with this exception as well
     *         (it cannot be instantiated).
     * @throws UnsupportedOperationException if {@code targetType} is not abstract but is
     *         treated as an immutable bean (for example it has no accessible no-arg constructor) that has neither a builder nor a
     *         constructor taking all its properties, so no instance of it can be created.
     */
    @SuppressWarnings("unchecked")
    public static <T> T copyAs(final Object sourceBean, final boolean ignoreUnmatchedProperty, final Set<String> ignoredPropNames,
            @NotNull final Class<? extends T> targetType) throws IllegalArgumentException {
        N.checkArgNotNull(targetType, cs.targetType);

        // No Kryo shallowCopy fast-path here: this overload skips null/default-valued source properties
        // (see javadoc), but shallowCopy clones verbatim including nulls, which would violate that contract
        // whenever Kryo is present and targetType == source class (making the result Kryo-presence dependent).
        final BeanInfo targetBeanInfo = ParserUtil.getBeanInfo(targetType);
        Object result = createCopyTarget(targetBeanInfo, targetType);

        if (sourceBean != null) {
            mergeInto(sourceBean, result, ignoreUnmatchedProperty, ignoredPropNames, targetBeanInfo);
        }

        result = targetBeanInfo.finishBeanResult(result);

        return (T) result;
    }

    /**
     * @throws IllegalArgumentException if a source or target property cannot be resolved or assigned under the requested unmatched-property policy
     * @throws RuntimeException if inspecting the source bean or reading, converting, or writing a selected property fails
     */
    @SuppressWarnings("deprecation")
    private static <T> T mergeInto(final Object sourceBean, @NotNull final T targetBean, final boolean ignoreUnmatchedProperty,
            final Set<String> ignoredPropNames, final BeanInfo targetBeanInfo) throws IllegalArgumentException, RuntimeException {
        if (sourceBean == null) {
            return targetBean;
        }

        final BeanInfo srcBeanInfo = ParserUtil.getBeanInfo(sourceBean.getClass());
        final Set<String> canonicalIgnoredPropNames = canonicalPropNames(srcBeanInfo, ignoredPropNames);

        Object propValue = null;

        for (final PropInfo propInfo : srcBeanInfo.propInfoList) {
            if (canonicalIgnoredPropNames == null || !canonicalIgnoredPropNames.contains(propInfo.name)) {
                propValue = propInfo.getPropValue(sourceBean);

                if (N.notNullOrDefault(propValue)) {
                    // Owner decision 2026-11-28 (do not change): BeanInfo.setPropValue(target, PropInfo, ...) also falls back to the
                    // source property's aliases when the same-name target property cannot be written; resolving only the
                    // same-name target property here (and reporting it as unmatched) was tried and rolled back.
                    targetBeanInfo.setPropValue(targetBean, propInfo, propValue, ignoreUnmatchedProperty);
                }
            }
        }

        return targetBean;
    }

    private static final BinaryOperator<?> DEFAULT_MERGE_FUNC = (a, b) -> a == null ? b : a;

    // Fn.selectFirst() is a singleton (Fn.RETURN_FIRST), so identity is a reliable test. The whole copy family
    // merges with it, and it never looks at its second argument - which lets the merge loops below skip the
    // target read entirely. That matters beyond speed: createBeanResult() hands back a BUILDER for a
    // builder-based target, and reading a bean property off a builder throws (see checkInPlaceWritable).
    private static final BinaryOperator<?> SELECT_FIRST_MERGE_FUNC = Fn.selectFirst();

    /**
     * Merges properties from the source bean into the target bean.
     *
     * <p>This method copies all properties from the source bean to the target bean.
     * The default merge strategy uses the source value when it is non-{@code null}; when the
     * source value is {@code null}, the existing target value is retained (note: primitive
     * properties are never {@code null}, so their values — including defaults such as {@code 0} —
     * always overwrite the target). Source properties with no matching property in the target
     * bean are silently skipped. Unlike {@code copy}
     * methods, which create new instances, this modifies the existing target bean in place.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User source = new User("Jane", 30);
     * User target = new User("John", 25);
     *
     * // target.getName() returns "Jane"; target.getAge() returns 30
     * Beans.mergeInto(source, target);
     *
     * Beans.mergeInto(null, target);  // target is unchanged
     * Beans.mergeInto(source, null);  // throws IllegalArgumentException
     * }</pre>
     *
     * @param <T> the type of the target bean.
     * @param sourceBean the source bean from which properties are copied; if {@code null}, the target bean is returned unchanged.
     * @param targetBean the target bean into which properties are merged; must not be {@code null}.
     * @return {@code targetBean} with merged properties applied.
     * @throws IllegalArgumentException if {@code targetBean} is {@code null},
     *         or if {@code sourceBean} is not {@code null} and its class or the class of {@code targetBean} is not a bean class.
     * @throws UnsupportedOperationException if {@code sourceBean} is not {@code null} and {@code targetBean} is an
     *         instance of a class treated as an immutable bean (a record, a builder-based class, one with no writable
     *         property, or one with no accessible no-arg constructor); it cannot be merged into in place.
     */
    public static <T> T mergeInto(final Object sourceBean, final T targetBean) throws IllegalArgumentException, UnsupportedOperationException {
        return mergeInto(sourceBean, targetBean, DEFAULT_MERGE_FUNC);
    }

    /**
     * Merges properties from the source bean into the target bean using a custom merge function.
     *
     * <p>The merge function determines how to combine values when a property exists in both beans.
     * It receives the source value and target value, and returns the value to set in the target.</p>
     *
     * <p><b>Note:</b> source properties with no matching property in the target bean are silently
     * skipped, consistent with {@link #mergeInto(Object, Object)} and
     * {@link #mergeInto(Object, Object, Function, BinaryOperator)}. Use an overload that accepts a
     * {@code boolean ignoreUnmatchedProperty} (passing {@code false}) if you instead want an
     * {@link IllegalArgumentException} thrown for an unmatched source property.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User source = new User("A", 5);
     * User target = new User("B", 10);
     *
     * // Sum numeric properties; otherwise keep the source value.
     * Beans.mergeInto(source, target, (sourceVal, targetVal) -> {
     *     if (sourceVal instanceof Integer && targetVal instanceof Integer) {
     *         return ((Integer) sourceVal) + ((Integer) targetVal);
     *     }
     *     return sourceVal;
     * });
     * // target.getName() returns "A"; target.getAge() returns 15 (5 + 10)
     * }</pre>
     *
     * @param <T> the type of the target bean.
     * @param sourceBean the source bean from which properties are copied; if {@code null}, the target bean is returned unchanged.
     * @param targetBean the target bean into which properties are merged; must not be {@code null}.
     * @param mergeFunction a binary operator that receives {@code (sourceValue, targetValue)} and returns
     *        the value to set on the target.
     * @return {@code targetBean} with merged properties applied.
     * @throws IllegalArgumentException if {@code targetBean} is {@code null}, or if {@code mergeFunction} is
     *         {@code null},
     *         or if {@code sourceBean} is not {@code null} and its class or the class of {@code targetBean} is not a bean class.
     * @throws UnsupportedOperationException if {@code sourceBean} is not {@code null} and {@code targetBean} is an
     *         instance of a class treated as an immutable bean (a record, a builder-based class, one with no writable
     *         property, or one with no accessible no-arg constructor); it cannot be merged into in place.
     * @see Fn#identity()
     * @see Fn#selectFirst()
     */
    public static <T> T mergeInto(final Object sourceBean, final T targetBean, final BinaryOperator<?> mergeFunction)
            throws IllegalArgumentException, UnsupportedOperationException {
        N.checkArgNotNull(mergeFunction, cs.mergeFunction);

        return mergeInto(sourceBean, targetBean, true, null, mergeFunction);
    }

    /**
     * Merges properties from the source bean into the target bean, excluding specified properties.
     *
     * <p>This method merges all properties except those in the ignored set. The
     * {@code ignoreUnmatchedProperty} parameter controls whether an exception is thrown
     * when a property exists in the source but not in the target.
     * The default merge strategy is null-preserving: a non-{@code null} source value replaces the
     * target value, while a {@code null} source value leaves the existing target value unchanged.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User source = new User("John", 30, "john@example.com", "password123");
     * User target = new User("Jane", 25, "jane@example.com", "oldpass");
     *
     * // Merge all except password
     * Beans.mergeInto(source, target,
     *     true,
     *     N.asSet("password")); // keeps target password unchanged
     * // target: name="John", age=30, email="john@example.com", password="oldpass"
     * }</pre>
     *
     * @param <T> the type of the target bean.
     * @param sourceBean the source bean from which properties are copied; if {@code null}, the target bean is returned unchanged.
     * @param targetBean the target bean into which properties are merged; must not be {@code null}.
     * @param ignoreUnmatchedProperty if {@code true}, source properties without a matching target property
     *        are silently skipped; if {@code false}, an {@link IllegalArgumentException} is thrown. A target property that
     *        cannot be written (a read-only property) counts as unmatched.
     * @param ignoredPropNames a set of source property names to exclude from merging; ignored if {@code null}.
     *        Each name is resolved the way a selected name is (case-insensitive, underscores ignored), so any
     *        accepted spelling of a property excludes it; a name matching no property excludes nothing.
     * @return {@code targetBean} with properties merged (excluding ignored ones).
     * @throws IllegalArgumentException if {@code targetBean} is {@code null}, or if {@code ignoreUnmatchedProperty}
     *         is {@code false} and an unmatched property is found,
     *         or if {@code sourceBean} is not {@code null} and its class or the class of {@code targetBean} is not a bean class.
     * @throws UnsupportedOperationException if {@code sourceBean} is not {@code null} and {@code targetBean} is an
     *         instance of a class treated as an immutable bean (a record, a builder-based class, one with no writable
     *         property, or one with no accessible no-arg constructor); it cannot be merged into in place.
     */
    public static <T> T mergeInto(final Object sourceBean, @NotNull final T targetBean, final boolean ignoreUnmatchedProperty,
            final Set<String> ignoredPropNames) throws IllegalArgumentException, UnsupportedOperationException {
        return mergeInto(sourceBean, targetBean, ignoreUnmatchedProperty, ignoredPropNames, DEFAULT_MERGE_FUNC);
    }

    /**
     * Merges properties from the source bean into the target bean with a custom merge function,
     * excluding specified properties.
     *
     * <p>This method combines exclusion-based merging with custom merge logic, useful when
     * you want to merge most properties with special handling for certain values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Product source = new Product("New Product", 200, 15, "2024-01-01");
     * Product target = new Product("Old Product", 150, 10, "2023-01-01");
     *
     * // Merge all except createdDate, using custom logic to add integer values
     * Beans.mergeInto(source, target,
     *     true,
     *     N.asSet("createdDate"),
     *     (srcVal, tgtVal) -> {
     *         // For integer values, add them together
     *         if (srcVal instanceof Integer && tgtVal instanceof Integer) {
     *             return ((Integer) srcVal) + ((Integer) tgtVal);
     *         }
     *         return srcVal;
     *     });
     * // target: name="New Product", price=350, quantity=25, createdDate="2023-01-01"
     * }</pre>
     *
     * @param <T> the type of the target bean.
     * @param sourceBean the source bean from which properties are copied; if {@code null}, the target bean is returned unchanged.
     * @param targetBean the target bean into which properties are merged; must not be {@code null}.
     * @param ignoreUnmatchedProperty if {@code true}, source properties without a matching target property
     *        are silently skipped; if {@code false}, an {@link IllegalArgumentException} is thrown. A target property that
     *        cannot be written (a read-only property) counts as unmatched.
     * @param ignoredPropNames a set of source property names to exclude from merging; ignored if {@code null}.
     *        Each name is resolved the way a selected name is (case-insensitive, underscores ignored), so any
     *        accepted spelling of a property excludes it; a name matching no property excludes nothing.
     * @param mergeFunction a binary operator that receives {@code (sourceValue, targetValue)} and returns
     *        the value to set on the target.
     * @return {@code targetBean} with properties merged using custom logic.
     * @throws IllegalArgumentException if {@code targetBean} is {@code null}, or if {@code ignoreUnmatchedProperty}
     *         is {@code false} and an unmatched property is found, or if {@code mergeFunction} is {@code null},
     *         or if {@code sourceBean} is not {@code null} and its class or the class of {@code targetBean} is not a bean class.
     * @throws UnsupportedOperationException if {@code sourceBean} is not {@code null} and {@code targetBean} is an
     *         instance of a class treated as an immutable bean (a record, a builder-based class, one with no writable
     *         property, or one with no accessible no-arg constructor); it cannot be merged into in place.
     */
    public static <T> T mergeInto(final Object sourceBean, @NotNull final T targetBean, final boolean ignoreUnmatchedProperty,
            final Set<String> ignoredPropNames, final BinaryOperator<?> mergeFunction) throws IllegalArgumentException, UnsupportedOperationException {
        N.checkArgNotNull(targetBean, cs.targetBean);
        N.checkArgNotNull(mergeFunction, cs.mergeFunction);

        if (sourceBean == null) {
            return targetBean;
        }

        final BeanInfo srcBeanInfo = ParserUtil.getBeanInfo(sourceBean.getClass());
        final BeanInfo targetBeanInfo = ParserUtil.getBeanInfo(targetBean.getClass());
        checkInPlaceWritable(targetBeanInfo, targetBean);

        final Set<String> canonicalIgnoredPropNames = canonicalPropNames(srcBeanInfo, ignoredPropNames);
        final BinaryOperator<Object> objMergeFunc = (BinaryOperator<Object>) mergeFunction;

        // Two passes - see MergeStep: every source value is read (and, with ignoreUnmatchedProperty == false, every
        // property validated) before the first write, so a throwing source getter or the first unmatched property
        // leaves the caller's target untouched. Fix: a single pass for ignoreUnmatchedProperty == true wrote the
        // properties read before a throwing getter, leaving the target half-merged where r148 left it untouched.
        final List<MergeStep> steps = new ArrayList<>(srcBeanInfo.propInfoList.size());
        PropInfo targetPropInfo = null;

        for (final PropInfo propInfo : srcBeanInfo.propInfoList) {
            if (canonicalIgnoredPropNames == null || !canonicalIgnoredPropNames.contains(propInfo.name)) {
                targetPropInfo = writableTargetPropInfo(targetBeanInfo, propInfo);

                if (targetPropInfo == null || isReadOnlyProp(targetPropInfo)) {
                    // A read-only target property cannot receive a value: it is unmatched, exactly like a missing one.
                    if (!ignoreUnmatchedProperty) {
                        throw new IllegalArgumentException(
                                targetPropInfo == null ? "No property found by name: " + propInfo.name + " in target bean class: " + targetBeanInfo.clazz
                                        : readOnlyPropMessage(propInfo.name, targetBeanInfo.clazz));
                    }
                } else {
                    steps.add(new MergeStep(targetPropInfo, propInfo.getPropValue(sourceBean)));
                }
            }
        }

        applyMergeSteps(steps, targetBean, objMergeFunc);

        return targetBean;
    }

    /**
     * Merges properties from the source bean into the target bean with property name conversion
     * and a custom merge function.
     *
     * <p>This method allows property name mapping during the merge operation, useful when
     * source and target beans have different naming conventions. Source properties whose
     * (converted) names have no matching property in the target bean are silently skipped.</p>
     *
     * <p>When source and target are the same bean, matching source values are read before any target property
     * is written, including when the converter exchanges property names. For distinct beans, matched values
     * are applied as they are read; a failure in user code or a setter may leave earlier assignments in place.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Source has camelCase, target has snake_case
     * SourceBean source = new SourceBean();
     * source.setFirstName("John");
     * TargetBean target = new TargetBean();
     *
     * Beans.mergeInto(source, target,
     *     propName -> Strings.toSnakeCase(propName),
     *     (srcVal, tgtVal) -> srcVal != null ? srcVal : tgtVal);
     * // target.first_name is now "John"
     * }</pre>
     *
     * @param <T> the type of the target bean.
     * @param sourceBean the source bean from which properties are copied; if {@code null}, the target bean is returned unchanged.
     * @param targetBean the target bean into which properties are merged; must not be {@code null}.
     * @param propNameConverter a function that converts each source property name to the corresponding
     *        target property name; use {@link Fn#identity()} to keep names unchanged.
     * @param mergeFunction a binary operator that receives {@code (sourceValue, targetValue)} and returns
     *        the value to set on the target.
     * @return {@code targetBean} with merged properties applied.
     * @throws IllegalArgumentException if {@code targetBean} is {@code null}, or if any of
     *         {@code propNameConverter}, {@code mergeFunction} is {@code null},
     *         or if {@code sourceBean} is not {@code null} and its class or the class of {@code targetBean} is not a bean class.
     * @throws UnsupportedOperationException if {@code sourceBean} is not {@code null} and {@code targetBean} is an
     *         instance of a class treated as an immutable bean (a record, a builder-based class, one with no writable
     *         property, or one with no accessible no-arg constructor); it cannot be merged into in place.
     * @see Fn#identity()
     * @see Fn#selectFirst()
     */
    public static <T> T mergeInto(final Object sourceBean, final T targetBean, final Function<String, String> propNameConverter,
            final BinaryOperator<?> mergeFunction) throws IllegalArgumentException, UnsupportedOperationException {
        N.checkArgNotNull(targetBean, cs.targetBean);
        N.checkArgNotNull(propNameConverter, cs.propNameConverter);
        N.checkArgNotNull(mergeFunction, cs.mergeFunction);

        if (sourceBean == null) {
            return targetBean;
        }

        final BeanInfo targetBeanInfo = ParserUtil.getBeanInfo(targetBean.getClass());
        checkInPlaceWritable(targetBeanInfo, targetBean);

        return mergeInto(sourceBean, targetBean, (Collection<String>) null, propNameConverter, mergeFunction, targetBeanInfo);
    }

    /**
     * Merges selected properties from the source bean into the target bean.
     *
     * <p>Only properties whose names are in the selection list will be merged.
     * This is useful for partial updates where only specific fields should be modified.
     * The default merge strategy is null-preserving: a non-{@code null} source value replaces the
     * target value, while a {@code null} source value leaves the existing target value unchanged.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User existingUser = new User("John", 25, "john@old.com");
     * User updates = new User("Jane", 30, "jane@new.com");
     *
     * // Only update email
     * Beans.mergeInto(updates, existingUser, Arrays.asList("email"));
     * // existingUser still has name="John", age=25, but email="jane@new.com"
     * }</pre>
     *
     * @param <T> the type of the target bean.
     * @param sourceBean the source bean from which properties are copied; if {@code null}, the target bean is returned unchanged.
     * @param targetBean the target bean into which properties are merged; must not be {@code null}.
     * @param selectPropNames the source property names to merge. If {@code null}, all properties
     *        are merged. If empty, no properties are merged.
     * @return {@code targetBean} with the selected properties merged.
     * @throws IllegalArgumentException if {@code targetBean} is {@code null}, or if a selected property is not found
     *         in the source bean or in the target bean,
     *         or if {@code sourceBean} is not {@code null} and its class or the class of {@code targetBean} is not a bean class.
     *         A selected read-only target property is rejected with this exception as well.
     * @throws UnsupportedOperationException if {@code sourceBean} is not {@code null} and {@code targetBean} is an
     *         instance of a class treated as an immutable bean (a record, a builder-based class, one with no writable
     *         property, or one with no accessible no-arg constructor); it cannot be merged into in place.
     */
    public static <T> T mergeInto(final Object sourceBean, @NotNull final T targetBean, final Collection<String> selectPropNames)
            throws IllegalArgumentException, UnsupportedOperationException {
        return mergeInto(sourceBean, targetBean, selectPropNames, Fn.identity());
    }

    /**
     * Merges selected properties from the source bean into the target bean using a custom merge function.
     *
     * <p>Combines selective property merging with custom merge logic for maximum control
     * over the merge process.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User existingUser = new User("John", 25);
     * existingUser.setScore(100);
     * User updates = new User("Jane", 30);
     * updates.setScore(200);
     *
     * // Only merge age and score, keeping the higher value when both are integers
     * Beans.mergeInto(updates, existingUser,
     *     Arrays.asList("age", "score"),
     *     (srcVal, tgtVal) -> {
     *         if (srcVal instanceof Integer && tgtVal instanceof Integer) {
     *             return Math.max((Integer) srcVal, (Integer) tgtVal);
     *         }
     *         return srcVal;
     *     });
     * // existingUser: name="John", age=30, score=200
     * }</pre>
     *
     * @param <T> the type of the target bean.
     * @param sourceBean the source bean from which properties are copied; if {@code null}, the target bean is returned unchanged.
     * @param targetBean the target bean into which properties are merged; must not be {@code null}.
     * @param selectPropNames the source property names to merge. If {@code null}, all properties
     *        are merged. If empty, no properties are merged.
     * @param mergeFunction a binary operator that receives {@code (sourceValue, targetValue)} and returns
     *        the value to set on the target.
     * @return {@code targetBean} with the selected properties merged.
     * @throws IllegalArgumentException if {@code targetBean} is {@code null}, or if a selected property is not found
     *         in the source bean or in the target bean, or if {@code mergeFunction} is {@code null},
     *         or if {@code sourceBean} is not {@code null} and its class or the class of {@code targetBean} is not a bean class.
     *         A selected read-only target property is rejected with this exception as well.
     * @throws UnsupportedOperationException if {@code sourceBean} is not {@code null} and {@code targetBean} is an
     *         instance of a class treated as an immutable bean (a record, a builder-based class, one with no writable
     *         property, or one with no accessible no-arg constructor); it cannot be merged into in place.
     * @see Fn#identity()
     * @see Fn#selectFirst()
     */
    public static <T> T mergeInto(final Object sourceBean, @NotNull final T targetBean, final Collection<String> selectPropNames,
            final BinaryOperator<?> mergeFunction) throws IllegalArgumentException, UnsupportedOperationException {
        N.checkArgNotNull(mergeFunction, cs.mergeFunction);

        return mergeInto(sourceBean, targetBean, selectPropNames, Fn.identity(), mergeFunction);
    }

    /**
     * Merges selected properties from the source bean into the target bean with property name conversion.
     *
     * <p>This method combines selective property merging with name conversion, useful when
     * merging between beans with different naming conventions.
     * The default merge strategy is null-preserving: a non-{@code null} source value replaces the
     * target value, while a {@code null} source value leaves the existing target value unchanged.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * SourceBean source = new SourceBean();
     * source.setFirstName("John");
     * source.setLastName("Doe");
     *
     * TargetBean target = new TargetBean();
     *
     * // Merge only firstName, converting to snake_case
     * Beans.mergeInto(source, target,
     *     Arrays.asList("firstName"),
     *     propName -> Strings.toSnakeCase(propName));
     * // target.first_name is now "John"
     * }</pre>
     *
     * @param <T> the type of the target bean.
     * @param sourceBean the source bean from which properties are copied; if {@code null}, the target bean is returned unchanged.
     * @param targetBean the target bean into which properties are merged; must not be {@code null}.
     * @param selectPropNames the source property names to merge. If {@code null}, all properties
     *        are merged. If empty, no properties are merged.
     * @param propNameConverter a function that converts each source property name to the corresponding
     *        target property name; use {@link Fn#identity()} to keep names unchanged.
     * @return {@code targetBean} with the selected (and name-converted) properties merged.
     * @throws IllegalArgumentException if {@code targetBean} is {@code null}, or if a selected property is not found
     *         in the source bean or in the target bean, or if {@code propNameConverter} is {@code null},
     *         or if {@code sourceBean} is not {@code null} and its class or the class of {@code targetBean} is not a bean class.
     *         A selected read-only target property is rejected with this exception as well.
     * @throws UnsupportedOperationException if {@code sourceBean} is not {@code null} and {@code targetBean} is an
     *         instance of a class treated as an immutable bean (a record, a builder-based class, one with no writable
     *         property, or one with no accessible no-arg constructor); it cannot be merged into in place.
     * @see Fn#identity()
     * @see Fn#selectFirst()
     */
    public static <T> T mergeInto(final Object sourceBean, @NotNull final T targetBean, final Collection<String> selectPropNames,
            final Function<String, String> propNameConverter) throws IllegalArgumentException, UnsupportedOperationException {
        N.checkArgNotNull(targetBean, cs.targetBean);
        N.checkArgNotNull(propNameConverter, cs.propNameConverter);

        return mergeInto(sourceBean, targetBean, selectPropNames, propNameConverter, DEFAULT_MERGE_FUNC);
    }

    /**
     * Merges selected properties from the source bean into the target bean with property name conversion
     * and a custom merge function.
     *
     * <p>This method provides the most flexible selective merging, combining property selection,
     * name conversion, and custom merge logic.</p>
     *
     * <p>Matching source values are read before any target property is written when properties are explicitly
     * selected or source and target are the same bean. With {@code selectPropNames == null} and distinct beans,
     * matched values are applied as they are read. A failure in user code or a setter may leave earlier
     * assignments in place.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * SourceBean source = new SourceBean();
     * source.setFirstName("John");
     * source.setTotalAmount(150);
     *
     * TargetBean target = new TargetBean();
     * target.setTotal_amount(100);
     *
     * Beans.mergeInto(source, target,
     *     Arrays.asList("firstName", "totalAmount"),
     *     propName -> Strings.toSnakeCase(propName),
     *     (srcVal, tgtVal) -> {
     *         // For amounts, add them together
     *         if (srcVal instanceof Number && tgtVal instanceof Number) {
     *             return ((Number) srcVal).intValue() + ((Number) tgtVal).intValue();
     *         }
     *         return srcVal;
     *     });
     * // target.first_name = "John"
     * // target.total_amount = 250 (150 + 100)
     * }</pre>
     *
     * @param <T> the type of the target bean.
     * @param sourceBean the source bean from which properties are copied; if {@code null}, the target bean is returned unchanged.
     * @param targetBean the target bean into which properties are merged; must not be {@code null}.
     * @param selectPropNames the source property names to merge. If {@code null}, all properties
     *        are merged. If empty, no properties are merged.
     * @param propNameConverter a function that converts each source property name to the corresponding
     *        target property name; use {@link Fn#identity()} to keep names unchanged.
     * @param mergeFunction a binary operator that receives {@code (sourceValue, targetValue)} and returns
     *        the value to set on the target.
     * @return {@code targetBean} with the selected, name-converted, and merged properties applied.
     * @throws IllegalArgumentException if {@code targetBean} is {@code null}, or if a selected property is not found
     *         in the source bean or in the target bean, or if any of {@code propNameConverter}, {@code mergeFunction} is
     *         {@code null},
     *         or if {@code sourceBean} is not {@code null} and its class or the class of {@code targetBean} is not a bean class.
     *         A selected read-only target property is rejected with this exception as well.
     * @throws UnsupportedOperationException if {@code sourceBean} is not {@code null} and {@code targetBean} is an
     *         instance of a class treated as an immutable bean (a record, a builder-based class, one with no writable
     *         property, or one with no accessible no-arg constructor); it cannot be merged into in place.
     * @see Fn#identity()
     * @see Fn#selectFirst()
     */
    public static <T> T mergeInto(final Object sourceBean, @NotNull final T targetBean, final Collection<String> selectPropNames,
            final Function<String, String> propNameConverter, final BinaryOperator<?> mergeFunction)
            throws IllegalArgumentException, UnsupportedOperationException {
        N.checkArgNotNull(targetBean, cs.targetBean);
        N.checkArgNotNull(propNameConverter, cs.propNameConverter);
        N.checkArgNotNull(mergeFunction, cs.mergeFunction);

        // Before the target's BeanInfo is resolved, as in the sibling overloads: a null source means "nothing to
        // do" and must not start rejecting the target's class.
        if (sourceBean == null) {
            return targetBean;
        }

        final BeanInfo targetBeanInfo = ParserUtil.getBeanInfo(targetBean.getClass());
        checkInPlaceWritable(targetBeanInfo, targetBean);

        return mergeInto(sourceBean, targetBean, selectPropNames, propNameConverter, mergeFunction, targetBeanInfo);
    }

    /**
     * @throws IllegalArgumentException if the class of a non-null {@code sourceBean} is not a bean class, or if a selected property is
     *         absent from the source or target bean.
     */
    private static <T> T mergeInto(final Object sourceBean, final T targetBean, final Collection<String> selectPropNames,
            final Function<String, String> propNameConverter, final BinaryOperator<?> mergeFunction, final BeanInfo targetBeanInfo)
            throws IllegalArgumentException {
        if (sourceBean == null) {
            return targetBean;
        }

        final boolean isIdentityPropNameConverter = propNameConverter == Fn.<String> identity();
        final BeanInfo srcBeanInfo = ParserUtil.getBeanInfo(sourceBean.getClass());
        final BinaryOperator<Object> objMergeFunc = (BinaryOperator<Object>) mergeFunction;

        String targetPropName = null;
        PropInfo targetPropInfo = null;

        if (selectPropNames == null) {
            // A self-merge must read all source values before a renamed assignment can overwrite one.
            // Distinct beans retain the direct-copy path without a list and one record per property.
            final List<MergeStep> steps = sourceBean == targetBean ? new ArrayList<>(srcBeanInfo.propInfoList.size()) : null;
            final boolean selectFirst = steps == null && objMergeFunc == SELECT_FIRST_MERGE_FUNC;
            final boolean defaultMerge = steps == null && objMergeFunc == DEFAULT_MERGE_FUNC;

            for (final PropInfo propInfo : srcBeanInfo.propInfoList) {
                if (isIdentityPropNameConverter) {
                    targetPropInfo = writableTargetPropInfo(targetBeanInfo, propInfo);
                } else {
                    targetPropName = propNameConverter.apply(propInfo.name);

                    if (targetPropName == null) {
                        targetPropInfo = null;
                    } else if (propInfo.name.equals(targetPropName)) {
                        targetPropInfo = writableTargetPropInfo(targetBeanInfo, propInfo);
                    } else {
                        targetPropInfo = targetBeanInfo.getPropInfo(targetPropName);
                    }
                }

                if (targetPropInfo == null || isReadOnlyProp(targetPropInfo)) {
                    // unmatched source properties are deliberately skipped on this path
                    // (the selectPropNames-based overload throws for explicitly selected names); a read-only
                    // target property counts as unmatched
                } else if (steps != null) {
                    steps.add(new MergeStep(targetPropInfo, propInfo.getPropValue(sourceBean)));
                } else {
                    final Object sourceValue = propInfo.getPropValue(sourceBean);

                    if (defaultMerge) {
                        if (sourceValue != null) {
                            targetPropInfo.setPropValue(targetBean, sourceValue);
                        }
                    } else {
                        targetPropInfo.setPropValue(targetBean,
                                selectFirst ? sourceValue : objMergeFunc.apply(sourceValue, targetPropInfo.getPropValue(targetBean)));
                    }
                }
            }

            if (steps != null) {
                applyMergeSteps(steps, targetBean, objMergeFunc);
            }
        } else {
            // Two passes: an explicitly selected name that is missing from either bean must not leave the
            // caller's target half-merged. Resolving first also reads each source getter exactly once.
            final List<MergeStep> steps = new ArrayList<>(selectPropNames.size());
            final Set<String> seen = N.newHashSet(selectPropNames.size());
            PropInfo propInfo = null;

            for (final String propName : selectPropNames) {
                propInfo = srcBeanInfo.getPropInfo(propName);

                if (propInfo == null) {
                    throw new IllegalArgumentException("No property found by name: " + propName + " in source bean class: " + srcBeanInfo.clazz);
                }

                if (!seen.add(propInfo.name)) {
                    continue;
                }

                if (isIdentityPropNameConverter) {
                    targetPropInfo = writableTargetPropInfo(targetBeanInfo, propInfo);
                } else {
                    targetPropName = propNameConverter.apply(propInfo.name);

                    if (targetPropName == null) {
                        targetPropInfo = null;
                    } else if (propInfo.name.equals(targetPropName)) {
                        targetPropInfo = writableTargetPropInfo(targetBeanInfo, propInfo);
                    } else {
                        targetPropInfo = targetBeanInfo.getPropInfo(targetPropName);
                    }
                }

                final String missingTargetName = isIdentityPropNameConverter ? propName : targetPropName;

                if (targetPropInfo == null) {
                    // An explicitly selected name must exist on both sides; only the null-selection branch
                    // above is allowed to skip a source property the target does not have.
                    throw new IllegalArgumentException("No property found by name: " + missingTargetName + " in target bean class: " + targetBeanInfo.clazz); //NOSONAR
                }

                if (isReadOnlyProp(targetPropInfo)) {
                    throw new IllegalArgumentException(readOnlyPropMessage(missingTargetName, targetBeanInfo.clazz));
                }

                steps.add(new MergeStep(targetPropInfo, propInfo.getPropValue(sourceBean)));
            }

            applyMergeSteps(steps, targetBean, objMergeFunc);
        }

        return targetBean;
    }

    /**
     * One resolved source-value-to-target-property assignment, queued when selected properties need
     * prevalidation, a self-merge could overwrite unread source values, or (in
     * {@code mergeInto(Object, Object, boolean, Set, BinaryOperator)}) every source value must be read before the
     * first write. Collecting the whole plan before the first {@code setPropValue} also prevents resolution and
     * source-read failures from leaving a partially updated target.
     * A failure while applying the plan can still leave earlier assignments in place.
     *
     * @param targetPropInfo the property to write on the target bean
     * @param sourceValue the value already read from the source bean
     */
    private record MergeStep(PropInfo targetPropInfo, Object sourceValue) {
    }

    /**
     * Writes a resolved merge plan onto the target bean. The target value is read here rather than during
     * resolution, so a merge function still sees the target's state as of its own assignment.
     *
     * @param steps the resolved assignments, in source-property order
     * @param targetBean the bean being merged into
     * @param mergeFunction receives {@code (sourceValue, targetValue)} and returns the value to write
     */
    private static void applyMergeSteps(final List<MergeStep> steps, final Object targetBean, final BinaryOperator<Object> mergeFunction) {
        // See SELECT_FIRST_MERGE_FUNC: selectFirst ignores the target value, so reading it is not just wasted
        // work - it is what made copyAs/copy throw for a builder-based target. Likewise, DEFAULT_MERGE_FUNC leaves
        // null source properties untouched without reading or writing the target property.
        final boolean selectFirst = mergeFunction == SELECT_FIRST_MERGE_FUNC;
        final boolean defaultMerge = mergeFunction == DEFAULT_MERGE_FUNC;

        for (final MergeStep step : steps) {
            final Object sourceValue = step.sourceValue();

            if (defaultMerge) {
                if (sourceValue != null) {
                    step.targetPropInfo().setPropValue(targetBean, sourceValue);
                }
            } else {
                step.targetPropInfo()
                        .setPropValue(targetBean, selectFirst ? sourceValue : mergeFunction.apply(sourceValue, step.targetPropInfo().getPropValue(targetBean)));
            }
        }
    }

    /**
     * Merges properties from the source bean into the target bean based on a filter predicate.
     *
     * <p>The predicate receives each property name and value from the source bean and
     * determines whether that property should be merged into the target.
     * The default merge strategy is null-preserving: a non-{@code null} source value replaces the
     * target value, while a {@code null} source value leaves the existing target value unchanged.</p>
     *
     * <p><b>A filter is a selection, not a sieve.</b> {@link #mergeInto(Object, Object)} and the
     * {@code mergeFunction}-only overload silently skip a source property the target does not have; a property
     * that <i>passes</i> this filter is instead treated as explicitly requested, so it must exist on the
     * target or an {@link IllegalArgumentException} is thrown - the same rule an explicit
     * {@code selectPropNames} collection follows. Unlike a selected one, a passing property the target cannot write - a
     * read-only property - is skipped.</p>
     *
     * <p><b>Why {@code mergeIntoIf} rather than another {@code mergeInto} overload:</b> this family used to
     * be named {@code mergeInto}, which made {@code mergeInto(src, tgt, (a, b) -> a)} an "ambiguous method
     * call" compile error. A {@link BiPredicate} and a {@link BinaryOperator} are both two-argument
     * functional interfaces, so with an implicitly typed lambda - which is not pertinent to applicability
     * (JLS 15.12.2.2) - both three-argument overloads were applicable and neither was more specific. The
     * only way to call either was to wrap the lambda in {@code Fn.p(..)} or {@code Fn.o(..)}. The distinct
     * name removes the collision, so both {@code mergeInto(src, tgt, (a, b) -> a)} and
     * {@code mergeIntoIf(src, tgt, (n, v) -> v != null)} now compile as written.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User source = new User("John", 0, null);
     * User target = new User("Jane", 25, "jane@example.com");
     *
     * // Only merge non-null and non-zero values.
     * Beans.mergeIntoIf(source, target,
     *     (propName, propValue) -> propValue != null &&
     *         !(propValue instanceof Number && ((Number) propValue).intValue() == 0));
     * // target keeps age=25 and email="jane@example.com" but name becomes "John"
     * }</pre>
     *
     * @param <T> the type of the target bean.
     * @param sourceBean the source bean from which properties are copied; if {@code null}, the target bean is returned unchanged.
     * @param targetBean the target bean into which properties are merged; must not be {@code null}.
     * @param propFilter a predicate receiving the property name and source value; returns {@code true} to
     *        merge the property into the target.
     * @return {@code targetBean} with matching properties merged.
     * @throws IllegalArgumentException if {@code targetBean} is {@code null}, or if a property that passes the
     *         filter has no matching property in the target bean, or if {@code propFilter} is {@code null},
     *         or if {@code sourceBean} is not {@code null} and its class or the class of {@code targetBean} is not a bean class.
     * @throws UnsupportedOperationException if {@code sourceBean} is not {@code null} and {@code targetBean} is an
     *         instance of a class treated as an immutable bean (a record, a builder-based class, one with no writable
     *         property, or one with no accessible no-arg constructor); it cannot be merged into in place.
     * @see Fn#identity()
     * @see Fn#selectFirst()
     */
    public static <T> T mergeIntoIf(final Object sourceBean, final T targetBean, final BiPredicate<? super String, Object> propFilter)
            throws IllegalArgumentException, UnsupportedOperationException {
        N.checkArgNotNull(propFilter, cs.propFilter);

        return mergeIntoIf(sourceBean, targetBean, propFilter, DEFAULT_MERGE_FUNC);
    }

    /**
     * Merges properties from the source bean into the target bean based on a filter predicate
     * and using a custom merge function.
     *
     * <p>Combines property filtering with custom merge logic for fine-grained control
     * over the merge process.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Product source = new Product("New Name", 150, 10);
     * Product target = new Product("Old Name", 100, 5);
     *
     * // Merge numeric properties by adding them, others by replacing
     * Beans.mergeIntoIf(source, target,
     *     (propName, propValue) -> propValue != null,
     *     (srcVal, tgtVal) -> {
     *         if (srcVal instanceof Number && tgtVal instanceof Number) {
     *             return ((Number) srcVal).intValue() + ((Number) tgtVal).intValue();
     *         }
     *         return srcVal;
     *     });
     * // target: name="New Name", price=250, quantity=15
     * }</pre>
     *
     * @param <T> the type of the target bean.
     * @param sourceBean the source bean from which properties are copied; if {@code null}, the target bean is returned unchanged.
     * @param targetBean the target bean into which properties are merged; must not be {@code null}.
     * @param propFilter a predicate receiving the property name and source value; returns {@code true} to
     *        merge the property into the target.
     * @param mergeFunction a binary operator that receives {@code (sourceValue, targetValue)} and returns
     *        the value to set on the target.
     * @return {@code targetBean} with filtered and merged properties applied.
     * @throws IllegalArgumentException if {@code targetBean} is {@code null}, or if a property that passes the
     *         filter has no matching property in the target bean, or if any of {@code propFilter},
     *         {@code mergeFunction} is {@code null},
     *         or if {@code sourceBean} is not {@code null} and its class or the class of {@code targetBean} is not a bean class.
     * @throws UnsupportedOperationException if {@code sourceBean} is not {@code null} and {@code targetBean} is an
     *         instance of a class treated as an immutable bean (a record, a builder-based class, one with no writable
     *         property, or one with no accessible no-arg constructor); it cannot be merged into in place.
     * @see Fn#identity()
     * @see Fn#selectFirst()
     */
    public static <T> T mergeIntoIf(final Object sourceBean, @NotNull final T targetBean, final BiPredicate<? super String, Object> propFilter,
            final BinaryOperator<?> mergeFunction) throws IllegalArgumentException, UnsupportedOperationException {
        N.checkArgNotNull(propFilter, cs.propFilter);
        N.checkArgNotNull(mergeFunction, cs.mergeFunction);

        return mergeIntoIf(sourceBean, targetBean, propFilter, Fn.identity(), mergeFunction);
    }

    /**
     * Merges properties from the source bean into the target bean based on a filter predicate
     * with property name conversion.
     *
     * <p>This method allows filtering properties and converting their names during the merge,
     * useful when working with beans that have different naming conventions.
     * The default merge strategy is null-preserving: a non-{@code null} source value replaces the
     * target value, while a {@code null} source value leaves the existing target value unchanged.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * SourceBean source = new SourceBean();
     * source.setFirstName("John");
     * source.setLastName("");   // source is set with an empty lastName
     *
     * TargetBean target = new TargetBean();
     *
     * // Only merge non-empty strings, converting to snake_case
     * Beans.mergeIntoIf(source, target,
     *     (propName, propValue) -> propValue instanceof String && !((String) propValue).isEmpty(),
     *     propName -> Strings.toSnakeCase(propName));
     * // target.first_name = "John", last_name is not merged
     * }</pre>
     *
     * @param <T> the type of the target bean.
     * @param sourceBean the source bean from which properties are copied; if {@code null}, the target bean is returned unchanged.
     * @param targetBean the target bean into which properties are merged; must not be {@code null}.
     * @param propFilter a predicate receiving the property name and source value; returns {@code true} to
     *        merge the property into the target.
     * @param propNameConverter a function that converts each source property name to the corresponding
     *        target property name; use {@link Fn#identity()} to keep names unchanged.
     * @return {@code targetBean} with filtered and name-converted properties merged.
     * @throws IllegalArgumentException if {@code targetBean} is {@code null}, or if a property that passes the
     *         filter has no matching property in the target bean, or if any of {@code propFilter},
     *         {@code propNameConverter} is {@code null},
     *         or if {@code sourceBean} is not {@code null} and its class or the class of {@code targetBean} is not a bean class.
     * @throws UnsupportedOperationException if {@code sourceBean} is not {@code null} and {@code targetBean} is an
     *         instance of a class treated as an immutable bean (a record, a builder-based class, one with no writable
     *         property, or one with no accessible no-arg constructor); it cannot be merged into in place.
     * @see Fn#identity()
     * @see Fn#selectFirst()
     */
    public static <T> T mergeIntoIf(final Object sourceBean, @NotNull final T targetBean, final BiPredicate<? super String, Object> propFilter,
            final Function<String, String> propNameConverter) throws IllegalArgumentException, UnsupportedOperationException {
        N.checkArgNotNull(propFilter, cs.propFilter);
        N.checkArgNotNull(propNameConverter, cs.propNameConverter);

        return mergeIntoIf(sourceBean, targetBean, propFilter, propNameConverter, DEFAULT_MERGE_FUNC);
    }

    /**
     * Merges properties from the source bean into the target bean with full control over filtering,
     * name conversion, and merge logic.
     *
     * <p>This is the most flexible merge method, providing complete control over which properties
     * are merged, how their names are converted, and how values are combined.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * SourceBean source = new SourceBean();
     * source.setFirstName("John");
     * source.setTotalCount(10);
     * source.setLastUpdated(new Date());
     *
     * TargetBean target = new TargetBean();
     * target.setTotal_count(5);
     *
     * Beans.mergeIntoIf(source, target,
     *     // Only merge non-null values
     *     (propName, propValue) -> propValue != null,
     *     // Convert camelCase to snake_case
     *     propName -> Strings.toSnakeCase(propName),
     *     // Custom merge logic
     *     (srcVal, tgtVal) -> {
     *         if (srcVal instanceof Integer && tgtVal instanceof Integer) {
     *             return ((Integer) srcVal) + ((Integer) tgtVal);
     *         } else if (srcVal instanceof Date && tgtVal instanceof Date) {
     *             // Keep the more recent date
     *             return ((Date) srcVal).after((Date) tgtVal) ? srcVal : tgtVal;
     *         }
     *         return srcVal;
     *     });
     * // Result: first_name="John", total_count=15, last_updated=most recent date
     * }</pre>
     *
     * @param <T> the type of the target bean.
     * @param sourceBean the source bean from which properties are copied; if {@code null}, the target bean is returned unchanged.
     * @param targetBean the target bean into which properties are merged; must not be {@code null}.
     * @param propFilter a predicate receiving the property name and source value; returns {@code true} to
     *        merge the property into the target.
     * @param propNameConverter a function that converts each source property name to the corresponding
     *        target property name; use {@link Fn#identity()} to keep names unchanged.
     * @param mergeFunction a binary operator that receives {@code (sourceValue, targetValue)} and returns
     *        the value to set on the target.
     * @return {@code targetBean} with filtered, name-converted, and merged properties applied.
     * @throws IllegalArgumentException if {@code targetBean} is {@code null}, or if a property that passes the
     *         filter has no matching property in the target bean, or if any of {@code propFilter},
     *         {@code propNameConverter}, {@code mergeFunction} is {@code null},
     *         or if {@code sourceBean} is not {@code null} and its class or the class of {@code targetBean} is not a bean class.
     * @throws UnsupportedOperationException if {@code sourceBean} is not {@code null} and {@code targetBean} is an
     *         instance of a class treated as an immutable bean (a record, a builder-based class, one with no writable
     *         property, or one with no accessible no-arg constructor); it cannot be merged into in place.
     * @see Fn#identity()
     * @see Fn#selectFirst()
     */
    public static <T> T mergeIntoIf(final Object sourceBean, @NotNull final T targetBean, final BiPredicate<? super String, Object> propFilter,
            final Function<String, String> propNameConverter, final BinaryOperator<?> mergeFunction)
            throws IllegalArgumentException, UnsupportedOperationException {
        N.checkArgNotNull(targetBean, cs.targetBean);
        N.checkArgNotNull(propFilter, cs.propFilter);
        N.checkArgNotNull(propNameConverter, cs.propNameConverter);
        N.checkArgNotNull(mergeFunction, cs.mergeFunction);

        // See mergeInto(Object, Object, Collection, Function, BinaryOperator): a null source is a no-op.
        if (sourceBean == null) {
            return targetBean;
        }

        final BeanInfo targetBeanInfo = ParserUtil.getBeanInfo(targetBean.getClass());
        checkInPlaceWritable(targetBeanInfo, targetBean);

        return mergeIntoIf(sourceBean, targetBean, propFilter, propNameConverter, mergeFunction, targetBeanInfo);
    }

    /**
     * @throws IllegalArgumentException if the class of a non-null {@code sourceBean} is not a bean class, or if a source property that
     *         passes {@code propFilter} has no matching target property.
     */
    private static <T> T mergeIntoIf(final Object sourceBean, final T targetBean, final BiPredicate<? super String, Object> propFilter,
            final Function<String, String> propNameConverter, final BinaryOperator<?> mergeFunction, final BeanInfo targetBeanInfo)
            throws IllegalArgumentException {
        if (sourceBean == null) {
            return targetBean;
        }

        final boolean isIdentityPropNameConverter = propNameConverter == Fn.<String> identity();
        final BeanInfo srcBeanInfo = ParserUtil.getBeanInfo(sourceBean.getClass());
        final BinaryOperator<Object> objPropMergeFunc = (BinaryOperator<Object>) mergeFunction;

        // Two passes - see MergeStep: the plan is resolved before the first write so a failure part-way
        // through cannot leave the caller's target half-merged.
        final List<MergeStep> steps = new ArrayList<>(srcBeanInfo.propInfoList.size());
        Object propValue = null;
        PropInfo targetPropInfo = null;
        String targetPropName = null;

        for (final PropInfo propInfo : srcBeanInfo.propInfoList) {
            propValue = propInfo.getPropValue(sourceBean);

            if (propFilter.test(propInfo.name, propValue)) {
                if (isIdentityPropNameConverter) {
                    targetPropInfo = writableTargetPropInfo(targetBeanInfo, propInfo);
                } else {
                    targetPropName = propNameConverter.apply(propInfo.name);

                    if (targetPropName == null) {
                        targetPropInfo = null;
                    } else if (propInfo.name.equals(targetPropName)) {
                        targetPropInfo = writableTargetPropInfo(targetBeanInfo, propInfo);
                    } else {
                        targetPropInfo = targetBeanInfo.getPropInfo(targetPropName);
                    }
                }

                if (targetPropInfo == null) {
                    // Deliberately strict, and test-locked (BeansTest.testCopyAs_biPredicate_
                    // unmatchedTargetProp_throws, .testCopyInto_BiPredicate_UnmatchedTargetProp_Throws,
                    // BeansReviewFixes20260830Test.testC010_mergeIntoFilteredIsAllOrNothing). A propFilter is
                    // read as a *selection* - the caller named the properties to move - so, exactly like an
                    // explicit selectPropNames collection, every selected name must exist on both sides. The
                    // no-filter and mergeFunc-only overloads are the lenient ones.
                    final String missingTargetName = isIdentityPropNameConverter ? propInfo.name : targetPropName;
                    throw new IllegalArgumentException("No property found by name: " + missingTargetName + " in target bean class: " + targetBeanInfo.clazz);
                }

                // A read-only (computed) target property is skipped rather than rejected: a filter such as
                // (name, value) -> true or value != null selects every property, computed ones included, and a
                // "copy everything" filter must not fail on a value the target derives by itself.
                if (!isReadOnlyProp(targetPropInfo)) {
                    steps.add(new MergeStep(targetPropInfo, propValue));
                }
            }
        }

        applyMergeSteps(steps, targetBean, objPropMergeFunc);

        return targetBean;
    }

    /**
     * Erases (sets to default values) the specified properties of the given bean.
     *
     * <p>This method sets the specified properties to their default values:</p>
     * <ul>
     *   <li>Primitive numeric types: 0</li>
     *   <li>Primitive char: {@code '\0'}</li>
     *   <li>Primitive boolean: {@code false}</li>
     *   <li>Object references: {@code null} (except {@code Optional} and {@link com.landawn.abacus.util.u.Nullable} types, which default to their empty instance)</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 25);
     * user.setActive(true);
     *
     * // user.getName() returns null; user.getAge() returns 0; user.getActive() still true
     * Beans.clearProps(user, "name", "age");
     *
     * Beans.clearProps(user, new String[0]);  // no change
     * Beans.clearProps(null, "name");         // no change
     * }</pre>
     *
     * @param bean the bean object whose properties are to be cleared; if {@code null}, the method does nothing.
     * @param propNames the names of the properties to clear; if {@code null} or empty, the method does nothing.
     * @throws IllegalArgumentException if any name in {@code propNames} is not a property of the bean,
     *         or if {@code bean} is not {@code null}, {@code propNames} is not {@code null} or empty, and the class of {@code bean} is not a bean class.
     *         A read-only property (one with no permitted write path) is rejected with this exception as well,
     *         before anything is written.
     * @throws UnsupportedOperationException if {@code bean} is an instance of a class treated as an immutable bean
     *         (a record, a builder-based class, one with no writable property, or one with no accessible no-arg
     *         constructor), or if {@code propNames} contains a dot-separated path whose leaf or missing intermediate
     *         property belongs to a nested immutable bean; its properties cannot be set in place - build a new instance instead.
     */
    public static void clearProps(final Object bean, final String... propNames) throws IllegalArgumentException, UnsupportedOperationException {
        if (bean == null || N.isEmpty(propNames)) {
            return;
        }

        clearProps(bean, Arrays.asList(propNames));
    }

    /**
     * Erases (sets to default values) the specified properties of the given bean.
     *
     * <p>This method sets the specified properties to their default values.
     * This overload accepts a collection of property names instead of varargs.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 25);
     * user.setActive(true);
     *
     * Beans.clearProps(user, Arrays.asList("name", "age"));
     * // user.getName() returns null; user.getAge() returns 0; user.getActive() still true
     *
     * Beans.clearProps(user, Collections.emptyList());  // no change
     * Beans.clearProps(null, Arrays.asList("name"));    // no change
     * }</pre>
     *
     * @param bean the bean object whose properties are to be cleared; if {@code null}, the method does nothing.
     * @param propNames the collection of property names to clear; if {@code null} or empty, the method does nothing.
     * @throws IllegalArgumentException if any name in {@code propNames} is not a property of the bean,
     *         or if {@code bean} is not {@code null}, {@code propNames} is not {@code null} or empty, and the class of {@code bean} is not a bean class.
     *         A read-only property (one with no permitted write path) is rejected with this exception as well,
     *         before anything is written.
     * @throws UnsupportedOperationException if {@code bean} is an instance of a class treated as an immutable bean
     *         (a record, a builder-based class, one with no writable property, or one with no accessible no-arg
     *         constructor), or if {@code propNames} contains a dot-separated path whose leaf or missing intermediate
     *         property belongs to a nested immutable bean; its properties cannot be set in place - build a new instance instead.
     */
    public static void clearProps(final Object bean, final Collection<String> propNames) throws IllegalArgumentException, UnsupportedOperationException {
        if (bean == null || N.isEmpty(propNames)) {
            return;
        }

        final BeanInfo beanInfo = ParserUtil.getBeanInfo(bean.getClass());
        checkInPlaceWritable(beanInfo, bean);

        // Two passes: an unknown or unwritable nested path must not leave the bean half-cleared.
        // Review 2026-11-28: a dotted path is checked against the state the names before it leave behind - an earlier
        // name may clear one of its intermediates ("mid" before "mid.leaf.name"), and the later write must then create
        // that intermediate, which an immutable bean cannot be.
        final List<List<PropInfo>> clearedChains = new ArrayList<>(propNames.size());

        for (final String propName : propNames) {
            final List<PropInfo> chain = checkPropExistsOnInstance(bean, beanInfo, propName, clearedChains);
            clearedChains.add(chain);
        }

        for (final String propName : propNames) {
            beanInfo.setPropValue(bean, propName, null);
        }
    }

    /**
     * The length of the longest chain in {@code clearedChains} that is a proper prefix of {@code chain} (the same
     * {@code PropInfo} instances), or 0: the segments from that index on are {@code null} once those names are cleared.
     */
    private static int clearedPrefixLength(final List<PropInfo> chain, final List<List<PropInfo>> clearedChains) {
        int longest = 0;

        for (final List<PropInfo> cleared : clearedChains) {
            final int len = cleared.size();

            if (len > longest && len < chain.size()) {
                boolean prefix = true;

                for (int i = 0; i < len && prefix; i++) {
                    prefix = cleared.get(i) == chain.get(i);
                }

                if (prefix) {
                    longest = len;
                }
            }
        }

        return longest;
    }

    /**
     * Throws if {@code propName} is not settable on a newly constructed instance of {@code beanInfo}'s class, without writing anything.
     *
     * @param beanInfo metadata for the bean being created
     * @param propName the property name to check; may be a dot-separated nested path
     * @throws IllegalArgumentException if the bean class has no such property, or it (the last property of a path) is
     *         read-only
     * @throws UnsupportedOperationException if {@code propName} is a dot-separated path that traverses a separate-builder
     *         target or a nested immutable bean
     */
    private static void checkPropExists(final BeanInfo beanInfo, final String propName) throws IllegalArgumentException, UnsupportedOperationException {
        final PropInfo propInfo = beanInfo.getPropInfo(propName);

        if (propInfo != null) {
            if (isReadOnlyProp(propInfo)) {
                throw new IllegalArgumentException(readOnlyPropMessage(propName, beanInfo.clazz));
            }

            return;
        }

        final List<PropInfo> chain = propName != null && propName.indexOf(SK._PERIOD) >= 0 ? beanInfo.getPropInfoChain(propName) : null;

        if (N.isEmpty(chain)) {
            checkNewBeanDottedPrefixMutable(beanInfo, propName);

            throw new IllegalArgumentException(noSetterFoundMessage(propName, beanInfo.clazz));
        }

        // Review 2026-11-28: the path's mutability is checked before its leaf is checked for read-only, so a key into an
        // immutable intermediate always reports UnsupportedOperationException, whatever the order of the other keys.
        checkNewBeanDottedPathMutable(beanInfo, propName, chain);

        if (isReadOnlyProp(chain.get(chain.size() - 1))) {
            throw new IllegalArgumentException(readOnlyPropMessage(propName, beanInfo.clazz));
        }
    }

    /**
     * The in-place counterpart of {@code checkPropExists(BeanInfo, String)} for writes into an existing {@code bean}:
     * rejects an unknown or read-only property with {@link IllegalArgumentException} and a dotted path through an
     * immutable bean with {@link UnsupportedOperationException}, before anything is written. For clearProps,
     * {@code clearedChains} are the chains of the names before {@code propName} in the same call: an intermediate those
     * writes set to {@code null} counts as {@code null}.
     *
     * @return the chain of {@code propName} (a single-element list for a plain property)
     */
    private static List<PropInfo> checkPropExistsOnInstance(final Object bean, final BeanInfo beanInfo, final String propName,
            final List<List<PropInfo>> clearedChains) throws IllegalArgumentException, UnsupportedOperationException {
        final PropInfo propInfo = beanInfo.getPropInfo(propName);

        if (propInfo != null) {
            if (isReadOnlyProp(propInfo)) {
                throw new IllegalArgumentException(readOnlyPropMessage(propName, beanInfo.clazz));
            }

            return java.util.Collections.singletonList(propInfo);
        }

        final List<PropInfo> chain = propName != null && propName.indexOf(SK._PERIOD) >= 0 ? beanInfo.getPropInfoChain(propName) : null;

        if (N.isEmpty(chain)) {
            final List<PropInfo> prefixWithPlaceholderLeaf = resolvableDottedPrefix(beanInfo, propName);

            if (prefixWithPlaceholderLeaf != null) {
                // As for a resolvable chain below: an intermediate an earlier name of this call clears counts as null, so
                // an unresolvable key through it reports the same exception whatever the order of the keys.
                checkInPlaceDottedPathMutable(bean, beanInfo, propName, prefixWithPlaceholderLeaf,
                        clearedPrefixLength(prefixWithPlaceholderLeaf, clearedChains));
            }

            throw new IllegalArgumentException(noSetterFoundMessage(propName, beanInfo.clazz));
        }

        // Review 2026-11-28: the path's mutability is checked before its leaf is checked for read-only, so a key into an
        // immutable intermediate always reports UnsupportedOperationException, whatever the order of the other keys.
        checkInPlaceDottedPathMutable(bean, beanInfo, propName, chain, clearedPrefixLength(chain, clearedChains));

        if (isReadOnlyProp(chain.get(chain.size() - 1))) {
            throw new IllegalArgumentException(readOnlyPropMessage(propName, beanInfo.clazz));
        }

        return chain;
    }

    /**
     * The bean metadata of the value at {@code chain[segmentIndex]} (its element type for a collection-typed segment),
     * {@code rootBeanInfo} for index {@code -1}, or {@code null} if that segment is not a bean type.
     */
    private static BeanInfo resolveSegmentBeanInfo(final BeanInfo rootBeanInfo, final List<PropInfo> chain, final int segmentIndex) {
        if (segmentIndex < 0) {
            return rootBeanInfo;
        }

        final PropInfo seg = chain.get(segmentIndex);
        final Type<?> segType = seg.type.isCollection() && seg.type.elementType() != null ? seg.type.elementType() : seg.type;

        return Beans.isBeanClass(segType.javaType()) ? ParserUtil.getBeanInfo(segType.reflectType()) : null;
    }

    /**
     * For a dotted name whose full chain cannot be resolved (for example a getter-only leaf, which no writable chain
     * reaches, or one or more unknown trailing segments), applies
     * {@link #checkNewBeanDottedPathMutable(BeanInfo, String, List)} to its longest resolvable prefix, so a key through an
     * immutable intermediate reports {@link UnsupportedOperationException} whatever its leaf, and therefore whatever the
     * order of the other keys. Call it only where the key is rejected anyway (strict mode): it changes which exception is
     * thrown, not whether one is.
     */
    private static void checkNewBeanDottedPrefixMutable(final BeanInfo beanInfo, final String propName) throws UnsupportedOperationException {
        final List<PropInfo> prefixWithPlaceholderLeaf = resolvableDottedPrefix(beanInfo, propName);

        if (prefixWithPlaceholderLeaf != null) {
            checkNewBeanDottedPathMutable(beanInfo, propName, prefixWithPlaceholderLeaf);
        }
    }

    /**
     * The property chain of the longest proper prefix of the dotted {@code propName} that resolves (dropping one trailing
     * segment at a time), followed by a placeholder leaf, or {@code null} if not even the first segment resolves. The
     * placeholder makes every resolved segment an intermediate, which is what the {@code check*DottedPathMutable}
     * methods inspect.
     */
    private static List<PropInfo> resolvableDottedPrefix(final BeanInfo beanInfo, final String propName) {
        if (propName == null) {
            return null;
        }

        for (int dot = propName.lastIndexOf(SK._PERIOD); dot > 0; dot = propName.lastIndexOf(SK._PERIOD, dot - 1)) {
            final String prefix = propName.substring(0, dot);
            final List<PropInfo> prefixChain;

            if (prefix.indexOf(SK._PERIOD) >= 0) {
                prefixChain = beanInfo.getPropInfoChain(prefix);
            } else {
                final PropInfo first = beanInfo.getPropInfo(prefix);
                prefixChain = first == null ? java.util.Collections.emptyList() : java.util.Collections.singletonList(first);
            }

            if (N.notEmpty(prefixChain)) {
                final List<PropInfo> withLeaf = new ArrayList<>(prefixChain.size() + 1);
                withLeaf.addAll(prefixChain);
                withLeaf.add(prefixChain.get(prefixChain.size() - 1));
                return withLeaf;
            }
        }

        return null;
    }

    /**
     * For a dotted write into a bean that is still being built ({@code mapToBean}): throws
     * {@link UnsupportedOperationException} if the root is built through a separate builder or any intermediate
     * segment's bean type is immutable, since such a nested value cannot be created and populated.
     */
    static void checkNewBeanDottedPathMutable(final BeanInfo beanInfo, final String propName, final List<PropInfo> chain) throws UnsupportedOperationException {
        if (beanInfo.isImmutable) {
            final BuilderInfo builderInfo = getBuilderInfo(beanInfo.clazz);

            if (builderInfo != null && !beanInfo.clazz.equals(builderInfo.builderClass())) {
                throw new UnsupportedOperationException("Cannot set nested property '" + propName + "' on builder-based immutable bean "
                        + ClassUtil.getCanonicalClassName(beanInfo.clazz) + ".");
            }
        }

        for (int i = 0, lastIntermediate = chain.size() - 2; i <= lastIntermediate; i++) {
            final BeanInfo segBeanInfo = resolveSegmentBeanInfo(beanInfo, chain, i);

            if (segBeanInfo != null && segBeanInfo.isImmutable) {
                throw cannotSetNestedInPlace(propName, segBeanInfo.clazz);
            }
        }
    }

    private static UnsupportedOperationException cannotSetNestedInPlace(final String propName, final Class<?> immutableBeanClass) {
        return new UnsupportedOperationException(
                "Cannot set nested property '" + propName + "' on immutable bean " + ClassUtil.getCanonicalClassName(immutableBeanClass) + " in place.");
    }

    /**
     * For a dotted write into the existing {@code bean}: throws {@link UnsupportedOperationException} if the leaf's
     * owner type is an immutable bean, or - walking the current values along {@code chain} - if the owner of a
     * {@code null} intermediate or the declared type of a {@code null} intermediate is, so a write never stops half-way
     * through the path.
     */
    private static void checkInPlaceDottedPathMutable(final Object bean, final BeanInfo beanInfo, final String propName, final List<PropInfo> chain)
            throws UnsupportedOperationException {
        checkInPlaceDottedPathMutable(bean, beanInfo, propName, chain, 0);
    }

    /**
     * As {@link #checkInPlaceDottedPathMutable(Object, BeanInfo, String, List)}, with the value of every segment at
     * index {@code nullFromSegment - 1} or later counted as {@code null} when {@code nullFromSegment > 0} (an earlier
     * write of the same call clears it).
     */
    private static void checkInPlaceDottedPathMutable(final Object bean, final BeanInfo beanInfo, final String propName, final List<PropInfo> chain,
            final int nullFromSegment) throws UnsupportedOperationException {
        final int lastIntermediate = chain.size() - 2;
        final BeanInfo leafOwnerBeanInfo = resolveSegmentBeanInfo(beanInfo, chain, lastIntermediate);

        if (leafOwnerBeanInfo != null && leafOwnerBeanInfo.isImmutable) {
            throw cannotSetNestedInPlace(propName, leafOwnerBeanInfo.clazz);
        }

        if (lastIntermediate < 1) {
            return;
        }

        Object cur = bean;

        for (int i = 0; i <= lastIntermediate; i++) {
            final PropInfo seg = chain.get(i);
            final Object next = nullFromSegment > 0 && i >= nullFromSegment - 1 ? null : seg.getPropValue(cur);

            if (next == null) {
                if (i > 0) {
                    final BeanInfo ownerBeanInfo = resolveSegmentBeanInfo(beanInfo, chain, i - 1);

                    if (ownerBeanInfo != null && ownerBeanInfo.isImmutable) {
                        throw cannotSetNestedInPlace(propName, ownerBeanInfo.clazz);
                    }
                }

                for (int j = i; j <= lastIntermediate; j++) {
                    final BeanInfo segBeanInfo = resolveSegmentBeanInfo(beanInfo, chain, j);

                    if (segBeanInfo != null && segBeanInfo.isImmutable) {
                        throw cannotSetNestedInPlace(propName, segBeanInfo.clazz);
                    }
                }

                return;
            }

            if (seg.type.isCollection()) {
                final Collection<?> coll = (Collection<?>) next;
                final Object elem = coll.isEmpty() ? null : coll.iterator().next();

                if (elem == null) {
                    for (int j = i; j <= lastIntermediate; j++) {
                        final BeanInfo segBeanInfo = resolveSegmentBeanInfo(beanInfo, chain, j);

                        if (segBeanInfo != null && segBeanInfo.isImmutable) {
                            throw cannotSetNestedInPlace(propName, segBeanInfo.clazz);
                        }
                    }

                    return;
                }

                cur = elem;
            } else {
                cur = next;
            }
        }
    }

    /**
     * Whether {@code propInfo} is a read-only property, which {@code PropInfo.setPropValue} rejects with
     * {@link UnsupportedOperationException}. This includes a getter with no backing field or setter and a
     * method-only property whose backing field cannot substitute for a missing setter.
     *
     * <p>Use the metadata's write capability directly: field presence and serialization direction cannot identify
     * method-only properties reliably. Supported getter-bound collections and immutable constructor/builder slots
     * remain writable.</p>
     *
     * <p>The write-side "all properties" operations used to call {@code setPropValue} on such a property and
     * failed with that exception - usually after other properties had already been written.</p>
     *
     * @param propInfo the property
     * @return {@code true} if the property cannot be written
     */
    private static boolean isReadOnlyProp(final PropInfo propInfo) {
        // Owner decision 2026-11-28 (do not change): read-only means PropInfo.isReadOnlyProperty, for mutable and immutable
        // beans alike. Treating record helper getters, builder-omitted or constructor-less properties of immutable beans as
        // read-only (strict mapToBean/copyAs/newRandomBean of a record with a derived getter then failed) was rolled back.
        return propInfo.isReadOnlyProperty;
    }

    /**
     * The properties of {@code beanInfo} that can be written, in declaration order: every property except
     * the read-only ones (see {@link #isReadOnlyProp(PropInfo)}).
     *
     * @param beanInfo the bean metadata
     * @return the writable properties
     */
    private static List<PropInfo> writablePropInfos(final BeanInfo beanInfo) {
        final List<PropInfo> result = new ArrayList<>(beanInfo.propInfoList.size());

        for (final PropInfo propInfo : beanInfo.propInfoList) {
            if (!isReadOnlyProp(propInfo)) {
                result.add(propInfo);
            }
        }

        return result;
    }

    private static void checkInstantiableBeanClass(final Class<?> beanClass) throws UnsupportedOperationException {
        if (Modifier.isAbstract(beanClass.getModifiers()) && getBuilderInfo(beanClass) == null) {
            throw new UnsupportedOperationException("Can't create instance for abstract class: " + ClassUtil.getCanonicalClassName(beanClass));
        }
    }

    private static String readOnlyPropMessage(final String propName, final Class<?> targetClass) {
        return "No setter method found with property name: " + propName + " in class: " + ClassUtil.getCanonicalClassName(targetClass)
                + " (the property is read-only: no permitted field write, setter, or supported getter-based write)";
    }

    /**
     * Rejects an attempt to write into a finished instance of a bean this library treats as immutable
     * ({@link BeanInfo#isImmutable}).
     *
     * <p>Such a bean is still a bean: {@link #isBeanClass(Class)} answers {@code true} for it and
     * {@link #getPropNameList(Class)} lists its properties, so the read side ({@code beanToMap},
     * {@code stream}) and the new-instance side ({@code mapToBean}, {@code newRandomBean}) both work. Only
     * in-place writing is impossible. The message therefore recommends {@code mapToBean}; {@code copyAs}
     * also constructs new instances, including builder-based targets, without reading finished-bean properties
     * from the builder. Without this check {@code PropInfo.setPropValue} reached its immutable-bean branch, which
     * assumes it was handed the {@code Object[]} of constructor arguments that
     * {@code BeanInfo.createBeanResult()} produces, and the caller got a bare
     * {@code ClassCastException: class Xxx cannot be cast to class [Ljava.lang.Object;} naming an internal
     * representation they never asked for.</p>
     *
     * <p><b>Called only by in-place write entry points.</b> {@code copyAs} and {@code copy} always write into a
     * freshly created target from {@code createCopyTarget(...)} (which may be a constructor-argument array, a
     * separate builder, a subclass builder, or a self-builder instance of {@code beanInfo.clazz}) and therefore
     * bypass this guard.</p>
     *
     * <p><b>"Immutable" here is {@code BeanInfo}'s verdict, which is broader than "declares no setter".</b>
     * A class with perfectly good setters is also classified immutable when it has no accessible no-arg
     * constructor, because that is what {@code BeanInfo} probes with. The message therefore names the
     * condition rather than claiming the class has no setters - it may well have some, they simply cannot be
     * reached without an instance the library knows how to create.</p>
     *
     * @param beanInfo metadata for the target's class
     * @param target the object about to be written to
     * @throws UnsupportedOperationException if {@code target} is a finished instance of an immutable bean class
     */
    private static void checkInPlaceWritable(final BeanInfo beanInfo, final Object target) throws UnsupportedOperationException {
        if (beanInfo.isImmutable && beanInfo.clazz.isInstance(target)) {
            throw new UnsupportedOperationException("Cannot set properties on " + ClassUtil.getCanonicalClassName(beanInfo.clazz)
                    + " in place: it is treated as an immutable bean - a record, a builder-based class, one with no writable "
                    + "property, or one with no accessible no-arg constructor. Build a new instance instead, for example with "
                    + "Beans.mapToBean(Beans.beanToMap(bean), " + ClassUtil.getSimpleClassName(beanInfo.clazz) + ".class).");
        }
    }

    /**
     * Erases all properties of the given bean, setting them to their default values.
     *
     * <p>This method sets all properties of the bean to their default values:</p>
     * <ul>
     *   <li>Primitive numeric types: 0</li>
     *   <li>Primitive char: {@code '\0'}</li>
     *   <li>Primitive boolean: {@code false}</li>
     *   <li>Object references: {@code null} (except {@code Optional} and {@link com.landawn.abacus.util.u.Nullable} types, which default to their empty instance)</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 25);
     * user.setActive(true);
     *
     * Beans.clearAllProps(user);
     * // user.getName() returns null; user.getAge() returns 0; user.getActive() returns null
     *
     * Beans.clearAllProps(null);   // no change
     * }</pre>
     *
     * <p>Read-only properties (see {@link PropInfo#isReadOnlyProperty}) are skipped. Examples include computed
     * getters and properties restricted to accessor access by {@code @AccessFieldByMethod} when no supported
     * write accessor is available.</p>
     *
     * @param bean the bean object whose properties are to be erased. If this is {@code null}, the method does nothing.
     * @throws IllegalArgumentException if {@code bean} is not {@code null} and its class is not a bean class.
     * @throws UnsupportedOperationException if {@code bean} is an instance of a class treated as an immutable bean
     *         (a record, a builder-based class, one with no writable property, or one with no accessible no-arg
     *         constructor); its properties cannot be set in place - build a new instance instead.
     */
    public static void clearAllProps(final Object bean) throws IllegalArgumentException, UnsupportedOperationException {
        if (bean == null) {
            return;
        }

        final Class<?> cls = bean.getClass();
        final BeanInfo beanInfo = ParserUtil.getBeanInfo(cls);
        checkInPlaceWritable(beanInfo, bean);

        for (final PropInfo propInfo : beanInfo.propInfoList) {
            // A read-only (computed) property has nothing to clear; writing it threw after the earlier
            // properties had already been cleared.
            if (!isReadOnlyProp(propInfo)) {
                propInfo.setPropValue(bean, null);
            }
        }
    }

    /**
     * Fills all properties of the specified bean with random values.
     *
     * <p>This method uses reflection to discover all properties of the bean and fills them
     * with appropriate random values based on their types. Nested bean properties are also
     * filled recursively.</p>
     *
     * <p><b>Supported types:</b></p>
     * <ul>
     *   <li>Primitives and their wrappers (int, boolean, etc.)</li>
     *   <li>String - a 16-character UUID fragment, except that a property whose <i>name</i> contains
     *       {@code "email"} (ignoring case) gets a syntactically plausible address instead
     *       ({@code <a 12-character prefix of a canonical UUID>@email.com}, e.g. {@code b329ba66-935@email.com}),
     *       so generated data passes naive e-mail validation</li>
     *   <li>Date and Calendar (current timestamp)</li>
     *   <li>Concrete Number subclasses ({@code BigInteger}, {@code BigDecimal}, {@code AtomicInteger}, ...); a
     *       property declared as the abstract {@code java.lang.Number} itself is left at its default value, and so
     *       is a {@code Number} subclass that cannot be created from a string (such as {@code LongAdder})</li>
     *   <li>Nested bean objects (filled recursively; a reference cycle stops the recursion and leaves the
     *       property at its default value, and so does a bean type that cannot be instantiated - an abstract one
     *       with no detected builder, or one with no accessible no-arg constructor, builder or all-arguments constructor)</li>
     * </ul>
     *
     * <p>Read-only properties (see {@link PropInfo#isReadOnlyProperty}) are skipped. Examples include computed
     * getters and properties restricted to accessor access by {@code @AccessFieldByMethod} when no supported
     * write accessor is available.</p>
     *
     * <p><b>Unsupported property types are still written:</b> a property whose type is not in the list above -
     * a {@link java.util.Collection}, a {@link Map}, an {@code enum} or a {@code java.time} type, for example -
     * is <i>set to its type's default value</i> ({@code null} for a reference type). On an already-populated bean that clears the
     * property rather than leaving it alone. Pass an explicit property list to
     * {@link #randomize(Object, Collection)} to limit which properties are touched.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User();
     * Beans.randomize(user);
     * // every property is now filled with a random value
     * // user.getName() is a non-null random String (e.g. a 16-char UUID fragment)
     *
     * Beans.randomize((Object) null);   // throws IllegalArgumentException
     * }</pre>
     *
     * @param bean the bean object to populate; must not be {@code null} and must be a valid bean class.
     * @throws IllegalArgumentException if {@code bean} is {@code null} or not a valid bean class.
     * @throws UnsupportedOperationException if {@code bean} is an instance of a class treated as an immutable bean
     *         (a record, a builder-based class, one with no writable property, or one with no accessible no-arg
     *         constructor); its properties cannot be set in place - build a new instance instead.
     */
    public static void randomize(final Object bean) throws IllegalArgumentException, UnsupportedOperationException {
        N.checkArgNotNull(bean, cs.bean);

        final Class<?> beanClass = bean.getClass();
        final BeanInfo beanInfo = ParserUtil.getBeanInfo(beanClass);
        checkInPlaceWritable(beanInfo, bean);

        fillInRandomScope(beanClass, bean, writablePropInfos(beanInfo));
    }

    /**
     * Fills the specified properties of the bean with random values.
     *
     * <p>Only the properties whose names are contained in the provided collection will be filled.
     * This is useful when you want to test specific scenarios with only certain fields populated.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User();
     * Beans.randomize(user, Arrays.asList("name"));
     * // user.getName() is now a non-null random value; user.getAge() stays 0; active stays null
     * }</pre>
     *
     * <p><b>Unsupported property types are still written:</b> a property whose type is not one of the types
     * {@link #randomize(Object)} lists as supported - a {@link Collection}, a {@link Map}, an {@code enum} or a
     * {@code java.time} type, for example - is <i>set to its type's default value</i> ({@code null} for a
     * reference type). On an already-populated bean that clears the property rather than leaving it alone.</p>
     *
     * @param bean the bean object to populate; must not be {@code null} and must be a valid bean class.
     * @param propNamesToFill the names of the properties to fill with random values; must not be {@code null}.
     * @throws IllegalArgumentException if {@code bean} is {@code null} or not a valid bean class, if
     *         {@code propNamesToFill} is {@code null}, or if a property name is not found in the bean.
     *         A read-only property (one with no permitted write path) is rejected with this exception as well,
     *         before anything is written.
     * @throws UnsupportedOperationException if {@code bean} is an instance of a class treated as an immutable bean
     *         (a record, a builder-based class, one with no writable property, or one with no accessible no-arg
     *         constructor); its properties cannot be set in place - build a new instance instead.
     */
    public static void randomize(final Object bean, final Collection<String> propNamesToFill) throws IllegalArgumentException, UnsupportedOperationException {
        N.checkArgNotNull(bean, cs.bean);

        final Class<?> beanClass = bean.getClass();
        final BeanInfo beanInfo = ParserUtil.getBeanInfo(beanClass);
        checkInPlaceWritable(beanInfo, bean);

        fillInRandomScope(beanClass, bean, resolvePropInfos(beanInfo, propNamesToFill));
    }

    /**
     * Creates a new instance of the specified bean class and fills all its properties with random values.
     *
     * <p>This is a convenience method that combines object creation and property filling in one step.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // user is non-null with every property filled (user.getName() is non-null)
     * User user = Beans.newRandomBean(User.class);
     *
     * Beans.newRandomBean((Class<?>) null);   // throws IllegalArgumentException
     * }</pre>
     *
     * <p>Read-only properties (see {@link PropInfo#isReadOnlyProperty}) are skipped. Examples include computed
     * getters and properties restricted to accessor access by {@code @AccessFieldByMethod} when no supported
     * write accessor is available.</p>
     *
     * <p><b>Unsupported property types are still written:</b> a property whose type is not one of the types
     * {@link #randomize(Object)} lists as supported - a {@link Collection}, a {@link Map}, an {@code enum} or a
     * {@code java.time} type, for example - is <i>set to its type's default value</i> ({@code null} for a
     * reference type). Any value assigned to that property by the constructor or field initializer is therefore
     * overwritten with the default value.</p>
     *
     * @param <T> the type of the bean.
     * @param beanClass the class to instantiate and populate; must not be {@code null} and must be a valid bean class.
     * @return a new instance with all properties filled with random values; never {@code null}.
     * @throws IllegalArgumentException if {@code beanClass} is {@code null} or not a valid bean class.
     * @throws UnsupportedOperationException if {@code beanClass} cannot be instantiated: it is abstract without a builder,
     *         or has no accessible no-argument constructor and no builder or constructor taking all its properties either.
     */
    public static <T> T newRandomBean(final Class<? extends T> beanClass) throws IllegalArgumentException, UnsupportedOperationException {
        N.checkArgNotNull(beanClass, cs.beanClass);

        final BeanInfo beanInfo = ParserUtil.getBeanInfo(beanClass);
        checkInstantiableBeanClass(beanClass);

        final Object result = beanInfo.createBeanResult();

        fillInRandomScope(beanClass, result, writablePropInfos(beanInfo));

        return beanInfo.finishBeanResult(result);
    }

    /**
     * Creates a new instance of the specified bean class and fills only the specified properties.
     *
     * <p>Properties not included in the collection will retain their default values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class User {
     *     private String name;
     *     private int age;
     *     private Boolean active;
     *     public String getName() { return name; }
     *     public void setName(String name) { this.name = name; }
     *     public int getAge() { return age; }
     *     public void setAge(int age) { this.age = age; }
     *     public Boolean getActive() { return active; }
     *     public void setActive(Boolean active) { this.active = active; }
     * }
     * User user = Beans.newRandomBean(User.class, Arrays.asList("name"));
     *
     * // user.getName() is a non-null random value; user.getAge() stays 0; active stays null
     * }</pre>
     *
     * <p><b>Unsupported property types are still written:</b> a property whose type is not one of the types
     * {@link #randomize(Object)} lists as supported - a {@link Collection}, a {@link Map}, an {@code enum} or a
     * {@code java.time} type, for example - is <i>set to its type's default value</i> ({@code null} for a
     * reference type). If such a property is included in {@code propNamesToFill}, any value assigned to it by the
     * constructor or field initializer is overwritten with the default value.</p>
     *
     * @param <T> the type of the bean.
     * @param beanClass the class to instantiate and populate; must not be {@code null} and must be a valid bean class.
     * @param propNamesToFill the names of the properties to fill with random values; must not be {@code null}.
     * @return a new instance with the specified properties filled with random values; never {@code null}.
     * @throws IllegalArgumentException if {@code beanClass} is {@code null} or not a valid bean class, if
     *         {@code propNamesToFill} is {@code null}, or if a property name is not found in the class.
     *         A read-only property (one with no permitted write path) is rejected with this exception as well,
     *         before anything is written.
     * @throws UnsupportedOperationException if {@code beanClass} cannot be instantiated: it is abstract without a builder,
     *         or has no accessible no-argument constructor and no builder or constructor taking all its properties either.
     */
    public static <T> T newRandomBean(final Class<? extends T> beanClass, final Collection<String> propNamesToFill)
            throws IllegalArgumentException, UnsupportedOperationException {
        N.checkArgNotNull(beanClass, cs.beanClass);

        final BeanInfo beanInfo = ParserUtil.getBeanInfo(beanClass);
        final List<PropInfo> propInfos = resolvePropInfos(beanInfo, propNamesToFill);
        checkInstantiableBeanClass(beanClass);

        final Object result = beanInfo.createBeanResult();

        fillInRandomScope(beanClass, result, propInfos);

        return beanInfo.finishBeanResult(result);
    }

    /** Per-thread visited-class set used by the random-bean family to break reference cycles. */
    private static final ThreadLocal<java.util.Set<Class<?>>> NEW_RANDOM_VISITED = ThreadLocal.withInitial(java.util.HashSet::new);

    private static final int RANDOM_SCOPE_TOP_LEVEL = 1;
    private static final int RANDOM_SCOPE_ADDED = 2;

    /**
     * Fills {@code bean} with random values while {@code beanClass} is marked as "being filled" on this
     * thread, so a self-referential property stops instead of recursing forever.
     *
     * <p>Every entry point into the random-bean family goes through here. {@code newRandomBeanList} used to
     * call {@code populateWithRandomValues} directly, which left its own class off the visited set: for
     * {@code class Node { Node parent; }}, {@code newRandomBean(Node.class)} produced {@code parent == null}
     * while {@code newRandomBeanList(Node.class, 1)} produced a non-{@code null} {@code parent} - the same
     * class, two different graph depths, depending only on which factory was called.</p>
     *
     * @param beanClass the class being filled, marked as in-progress for the duration
     * @param bean the instance (or the constructor-argument array) to write into
     * @param propInfos the already-resolved properties to fill
     */
    private static void fillInRandomScope(final Class<?> beanClass, final Object bean, final List<PropInfo> propInfos) {
        final int scopeState = enterRandomScope(beanClass);

        try {
            populateWithRandomValues(bean, propInfos);
        } finally {
            exitRandomScope(beanClass, scopeState);
        }
    }

    /**
     * Marks {@code beanClass} as being filled on this thread. Mirrors {@link #enterDeepBean(Object)}.
     *
     * @param beanClass the class entering the scope
     * @return bitmask recording whether this call opened the outermost scope and whether it newly added
     *         {@code beanClass}, to be passed back to {@link #exitRandomScope(Class, int)}
     */
    private static int enterRandomScope(final Class<?> beanClass) {
        final java.util.Set<Class<?>> visited = NEW_RANDOM_VISITED.get();
        final boolean topLevel = visited.isEmpty();
        final boolean added = visited.add(beanClass);

        return (topLevel ? RANDOM_SCOPE_TOP_LEVEL : 0) | (added ? RANDOM_SCOPE_ADDED : 0);
    }

    /** Ends a {@link #enterRandomScope(Class)} scope, dropping the thread-local once the outermost one closes. */
    private static void exitRandomScope(final Class<?> beanClass, final int scopeState) {
        if ((scopeState & RANDOM_SCOPE_ADDED) != 0) {
            NEW_RANDOM_VISITED.get().remove(beanClass);
        }

        if ((scopeState & RANDOM_SCOPE_TOP_LEVEL) != 0) {
            NEW_RANDOM_VISITED.remove();
        }
    }

    /**
     * Creates multiple instances of the specified bean class, each filled with random values.
     *
     * <p>This method is useful for generating test data sets or when you need multiple
     * test objects with varying random data.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // users.size() == 3; each element has every property filled with a random value
     * List<User> users = Beans.newRandomBeanList(User.class, 3);
     *
     * Beans.newRandomBeanList(User.class, 0);   // returns [] (empty list)
     * }</pre>
     *
     * <p>Read-only properties (see {@link PropInfo#isReadOnlyProperty}) are skipped. Examples include computed
     * getters and properties restricted to accessor access by {@code @AccessFieldByMethod} when no supported
     * write accessor is available.</p>
     *
     * <p><b>Unsupported property types are still written:</b> a property whose type is not one of the types
     * {@link #randomize(Object)} lists as supported - a {@link Collection}, a {@link Map}, an {@code enum} or a
     * {@code java.time} type, for example - is <i>set to its type's default value</i> ({@code null} for a
     * reference type). Any value assigned to that property by the constructor or field initializer is therefore
     * overwritten with the default value.</p>
     *
     * @param <T> the type of the bean.
     * @param beanClass the class to instantiate and populate; must not be {@code null} and must be a valid bean class.
     * @param count the number of instances to create; must not be negative.
     * @return a list containing exactly {@code count} newly created and fully populated bean instances;
     *         never {@code null}.
     * @throws IllegalArgumentException if {@code beanClass} is {@code null}, not a valid bean class, or
     *         {@code count} is negative.
     * @throws UnsupportedOperationException if {@code count} is positive and {@code beanClass} cannot be instantiated: it is
     *         abstract without a builder, or has no accessible no-argument constructor and no builder or constructor taking all
     *         its properties either.
     */
    public static <T> List<T> newRandomBeanList(final Class<? extends T> beanClass, final int count)
            throws IllegalArgumentException, UnsupportedOperationException {
        N.checkArgNotNull(beanClass, cs.beanClass);

        final BeanInfo beanInfo = ParserUtil.getBeanInfo(beanClass);
        N.checkArgNotNegative(count, cs.count);

        if (count == 0) {
            return new ArrayList<>(0);
        }

        checkInstantiableBeanClass(beanClass);

        return createRandomBeanList(beanClass, beanInfo, writablePropInfos(beanInfo), count);
    }

    /**
     * Creates multiple instances of the specified bean class with only the specified properties filled.
     *
     * <p>Each instance will have the same set of properties filled but with different random values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class User {
     *     private String name;
     *     private int age;
     *     private Boolean active;
     *     public String getName() { return name; }
     *     public void setName(String name) { this.name = name; }
     *     public int getAge() { return age; }
     *     public void setAge(int age) { this.age = age; }
     *     public Boolean getActive() { return active; }
     *     public void setActive(Boolean active) { this.active = active; }
     * }
     * // users.size() == 2; each user has a random name but age stays 0 and active stays null
     * List<User> users = Beans.newRandomBeanList(User.class, Arrays.asList("name"), 2);
     *
     * Beans.newRandomBeanList(User.class, Arrays.asList("name"), 0);   // returns [] (empty list)
     * }</pre>
     *
     * <p><b>Unsupported property types are still written:</b> a property whose type is not one of the types
     * {@link #randomize(Object)} lists as supported - a {@link Collection}, a {@link Map}, an {@code enum} or a
     * {@code java.time} type, for example - is <i>set to its type's default value</i> ({@code null} for a
     * reference type). If such a property is included in {@code propNamesToFill}, any value assigned to it by the
     * constructor or field initializer is overwritten with the default value.</p>
     *
     * @param <T> the type of the bean.
     * @param beanClass the class to instantiate and populate; must not be {@code null} and must be a valid bean class.
     * @param propNamesToFill the names of the properties to fill with random values; must not be {@code null}.
     * @param count the number of instances to create; must not be negative.
     * @return a list containing exactly {@code count} newly created bean instances with the specified
     *         properties filled; never {@code null}.
     * @throws IllegalArgumentException if {@code beanClass} is {@code null} or not a valid bean class,
     *         {@code propNamesToFill} is {@code null} or contains an unknown property name, or {@code count} is negative.
     *         A read-only property (one with no permitted write path) is rejected with this exception as well,
     *         before anything is written.
     * @throws UnsupportedOperationException if {@code count} is positive and {@code beanClass} cannot be instantiated: it is
     *         abstract without a builder, or has no accessible no-argument constructor and no builder or constructor taking all
     *         its properties either.
     */
    public static <T> List<T> newRandomBeanList(final Class<? extends T> beanClass, final Collection<String> propNamesToFill, final int count)
            throws IllegalArgumentException, UnsupportedOperationException {
        N.checkArgNotNull(beanClass, cs.beanClass);

        final BeanInfo beanInfo = ParserUtil.getBeanInfo(beanClass);
        // Resolve once, up front: with count == 0 the loop below never runs, so validating inside it would
        // let newRandomBeanList(cls, null, 0) and newRandomBeanList(cls, List.of("bogus"), 0) return an empty
        // list instead of throwing, contradicting this method's @throws.
        final List<PropInfo> propInfos = resolvePropInfos(beanInfo, propNamesToFill);
        N.checkArgNotNegative(count, cs.count);

        if (count == 0) {
            return new ArrayList<>(0);
        }

        checkInstantiableBeanClass(beanClass);

        return createRandomBeanList(beanClass, beanInfo, propInfos, count);
    }

    private static <T> List<T> createRandomBeanList(final Class<?> beanClass, final BeanInfo beanInfo, final List<PropInfo> propInfos, final int count) {
        final List<T> resultList = new ArrayList<>(count);
        Object result = null;

        // One scope around the whole batch, not one per element: entering it is what stops a self-referential
        // bean expanding a level further here than newRandomBean produces for the same class, and the class
        // is "being filled" for the batch's whole duration - so re-entering per element would only churn the
        // thread-local.
        final int scopeState = enterRandomScope(beanClass);

        try {
            for (int i = 0; i < count; i++) {
                result = beanInfo.createBeanResult();

                populateWithRandomValues(result, propInfos);

                resultList.add(beanInfo.finishBeanResult(result));
            }
        } finally {
            exitRandomScope(beanClass, scopeState);
        }

        return resultList;
    }

    /**
     * Resolves every name in {@code propNamesToFill} to its {@link PropInfo}, rejecting the whole request if
     * any name is unknown or read-only.
     *
     * <p>Resolving before the first write prevents unknown-property errors from causing partial updates: validating inside
     * the write loop left {@code randomize(bean, List.of("name", "bogus"))} with a randomized {@code name} and
     * an {@link IllegalArgumentException}.</p>
     *
     * @param beanInfo metadata for the bean being filled
     * @param propNamesToFill the property names to resolve; must not be {@code null}
     * @return the resolved property metadata, in the order the names were given
     * @throws IllegalArgumentException if {@code propNamesToFill} is {@code null} or names a property that the
     *         bean class does not have or cannot write because it is read-only
     */
    private static List<PropInfo> resolvePropInfos(final BeanInfo beanInfo, final Collection<String> propNamesToFill) throws IllegalArgumentException {
        N.checkArgNotNull(propNamesToFill, cs.propNamesToFill);

        final List<PropInfo> propInfos = new ArrayList<>(propNamesToFill.size());

        for (final String propName : propNamesToFill) {
            final PropInfo propInfo = beanInfo.getPropInfo(propName);

            if (propInfo == null) {
                throw new IllegalArgumentException("Property: " + propName + " is not found in bean class: " + beanInfo.clazz);
            }

            if (isReadOnlyProp(propInfo)) {
                throw new IllegalArgumentException(readOnlyPropMessage(propName, beanInfo.clazz));
            }

            propInfos.add(propInfo);
        }

        return propInfos;
    }

    private static void populateWithRandomValues(final Object bean, final List<PropInfo> propInfos) {
        final ThreadLocalRandom random = ThreadLocalRandom.current();
        Type<Object> type = null;
        Class<?> parameterClass = null;
        Object propValue = null;

        for (final PropInfo propInfo : propInfos) {
            final String propName = propInfo.name;

            parameterClass = propInfo.clazz;
            // `type`, not `jsonXmlType`: every branch below dispatches on propInfo.clazz, which is
            // propInfo.type.javaType(). Producing the value from a different Type than the one that chose the
            // branch can hand the setter an instance of the wrong class.
            type = propInfo.type;

            if (String.class.equals(parameterClass)) {
                // randomUuid(random), not Strings.uuid(): see randomUuid.
                if (Strings.containsIgnoreCase(propName, "email")) {
                    propValue = randomUuid(random).substring(0, 12) + "@email.com";
                } else {
                    propValue = randomUuid(random).substring(0, 16);
                }
            } else if (boolean.class.equals(parameterClass) || Boolean.class.equals(parameterClass)) {
                propValue = random.nextBoolean();
            } else if (char.class.equals(parameterClass) || Character.class.equals(parameterClass)) {
                propValue = (char) ('a' + random.nextInt(26));
            } else if (int.class.equals(parameterClass) || Integer.class.equals(parameterClass)) {
                propValue = random.nextInt();
            } else if (long.class.equals(parameterClass) || Long.class.equals(parameterClass)) {
                propValue = random.nextLong();
            } else if (float.class.equals(parameterClass) || Float.class.equals(parameterClass)) {
                propValue = random.nextFloat();
            } else if (double.class.equals(parameterClass) || Double.class.equals(parameterClass)) {
                propValue = random.nextDouble();
            } else if (byte.class.equals(parameterClass) || Byte.class.equals(parameterClass)) {
                propValue = (byte) random.nextInt();
            } else if (short.class.equals(parameterClass) || Short.class.equals(parameterClass)) {
                propValue = (short) random.nextInt();
            } else if (Number.class.isAssignableFrom(parameterClass) && !Modifier.isAbstract(parameterClass.getModifiers())) {
                // Concrete only: java.lang.Number itself (abstract) has no factory, and type.valueOf threw
                // UnsupportedOperationException for it - an unsupported type falls through to its default value.
                propValue = randomNumberOf(type, random);
            } else if (java.util.Date.class.isAssignableFrom(parameterClass) || Calendar.class.isAssignableFrom(parameterClass)) {
                final Object candidate = type.valueOf(System.currentTimeMillis());
                final boolean assignable = candidate == null || ((propInfo.field == null || propInfo.field.getType().isInstance(candidate))
                        && (propInfo.setMethod == null || propInfo.setMethod.getParameterTypes()[0].isInstance(candidate)));
                propValue = assignable ? candidate : type.defaultValue();
            } else if (Beans.isBeanClass(parameterClass) && !parameterClass.isEnum()
                    && !(Modifier.isAbstract(parameterClass.getModifiers()) && getBuilderInfo(parameterClass) == null)) {
                // An abstract bean type without a builder cannot be instantiated (newRandomBean threw
                // UnsupportedOperationException after earlier properties had been written); it gets its default.
                // Neither can an enum, although isBeanClass accepts one that declares a getter/setter pair or a public
                // mutable field: an enum property is an unsupported type and gets its default like any other.
                // Skip recursion if we'd revisit a class already on this thread's call stack
                // (cycle / self-reference). Leaves the property at its default (null) value.
                if (NEW_RANDOM_VISITED.get().contains(parameterClass)) {
                    propValue = type.defaultValue();
                } else {
                    propValue = newNestedRandomBean(parameterClass, type);
                }
            } else {
                propValue = type.defaultValue();
            }

            propInfo.setPropValue(bean, propValue);
        }
    }

    /**
     * A random version-4 UUID in the canonical string form of {@link java.util.UUID#randomUUID()}, drawn from
     * {@code random}.
     *
     * <p>{@code UUID.randomUUID()} - which {@link Strings#uuid()} returns - draws from a shared, synchronized
     * {@code SecureRandom}. That one call cost several times the rest of a random fill and serialized concurrent
     * callers, while every other random value of this fill already comes from {@link ThreadLocalRandom}. The
     * version and variant bits are set exactly as {@code UUID.randomUUID()} sets them, so the string has the same
     * shape: 32 lowercase hex digits in 8-4-4-4-12 groups, a {@code 4} at index 14.</p>
     *
     * @param random the generator of the current fill
     * @return a new random UUID string
     */
    private static String randomUuid(final ThreadLocalRandom random) {
        final long mostSigBits = (random.nextLong() & ~0xF000L) | 0x4000L; // version 4
        final long leastSigBits = (random.nextLong() & 0x3FFFFFFFFFFFFFFFL) | 0x8000000000000000L; // IETF variant

        return new java.util.UUID(mostSigBits, leastSigBits).toString();
    }

    // newRandomBean(beanClass) for a nested bean property, except that a concrete bean type which cannot be instantiated
    // (no accessible no-arg constructor, builder or all-arguments constructor: createBeanResult() throws
    // UnsupportedOperationException) gets its default, like an abstract one. The exception used to abort the whole fill
    // after the earlier properties had been written. Only creation is guarded - failures while filling still propagate.
    private static Object newNestedRandomBean(final Class<?> beanClass, final Type<Object> type) {
        final java.lang.reflect.Type reflectType = type.reflectType();
        final BeanInfo beanInfo = ParserUtil.getBeanInfo(reflectType instanceof ParameterizedType pt && beanClass.equals(pt.getRawType()) ? pt : beanClass);
        final Object result;

        try {
            result = beanInfo.createBeanResult();
        } catch (final UnsupportedOperationException e) {
            return type.defaultValue();
        }

        fillInRandomScope(beanClass, result, writablePropInfos(beanInfo));

        return beanInfo.finishBeanResult(result);
    }

    /**
     * A random value for a concrete {@code Number} property, or the type's default value when the type cannot create
     * a value from a String.
     *
     * <p>Such a {@code Number} ({@code LongAdder}, {@code DoubleAdder}, a user-defined {@code Number} without a String
     * factory) is an unsupported type and gets its default value, like every other unsupported type. Its
     * {@code valueOf} threw {@link UnsupportedOperationException}, which aborted the whole random fill - after the
     * earlier properties had already been written.</p>
     */
    private static Object randomNumberOf(final Type<Object> type, final ThreadLocalRandom random) {
        try {
            return type.valueOf(String.valueOf(random.nextInt()));
        } catch (final UnsupportedOperationException e) {
            // no String factory at all: an unsupported type, left at its default value
            return type.defaultValue();
        } catch (final RuntimeException e) {
            // a narrow type (MutableByte, MutableShort, an unsigned or byte-sized user Number) rejects most
            // random ints: retry with a value in [0, 127], which such types accept
        }

        try {
            return type.valueOf(String.valueOf(random.nextInt(Byte.MAX_VALUE + 1)));
        } catch (final RuntimeException e) {
            // its factory rejects even that: treated as an unsupported type
            return type.defaultValue();
        }
    }

    /**
     * Creates a stream of property name-value pairs from the specified bean.
     *
     * <p>This method uses reflection to extract all properties of the bean and returns
     * them as a stream of Map.Entry objects. Each entry contains the property name as
     * the key and the property value as the value.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 25);
     * user.setActive(true);
     *
     * Beans.stream(user).count();   // returns 3 (one entry per property)
     * // Outputs: name: John / age: 25 / active: true
     * Beans.stream(user).forEach(e -> System.out.println(e.getKey() + ": " + e.getValue()));
     *
     * Beans.stream(null);   // throws IllegalArgumentException
     * }</pre>
     *
     * <p>The stream is <b>lazy</b>: the getters are invoked by the terminal operation, not by this call, so
     * the values observed are the bean's state at consumption time. Consume the stream before mutating the
     * bean, or use {@link #beanToMap(Object)} for an eager snapshot.</p>
     *
     * @param bean the bean object to extract properties from; must not be {@code null}.
     * @return a {@link Stream} of {@link Map.Entry} objects where each key is a property name
     *         and each value is the corresponding property value (which may be {@code null}).
     * @throws IllegalArgumentException if {@code bean} is {@code null},
     *         or if the class of {@code bean} is not a bean class.
     */
    public static Stream<Map.Entry<String, Object>> stream(final Object bean) throws IllegalArgumentException {
        N.checkArgNotNull(bean, cs.bean);

        final BeanInfo beanInfo = ParserUtil.getBeanInfo(bean.getClass());

        return Stream.of(beanInfo.propInfoList).map(propInfo -> N.newEntry(propInfo.name, propInfo.getPropValue(bean)));
    }

    /**
     * Creates a filtered stream of property name-value pairs from the specified bean.
     *
     * <p>This method is similar to {@link #stream(Object)} but allows filtering
     * of properties based on a predicate. Only properties that match the predicate
     * criteria are included in the returned stream.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 25);
     *
     * // Only String-valued properties
     * Beans.stream(user, (name, value) -> value instanceof String).count();   // returns 1 (name)
     *
     * // Only non-null properties (active is null, excluded)
     * Beans.stream(user, (name, value) -> value != null).count();             // returns 2 (name, age)
     * }</pre>
     *
     * @param bean the bean object to extract properties from; must not be {@code null}.
     * @param propFilter a {@link BiPredicate} that receives the property name and its value and returns
     *        {@code true} to include the property in the stream, or {@code false} to skip it.
     * @return a lazy {@link Stream} of {@link Map.Entry} objects where each key is a property name
     *         and each value is the corresponding property value (which may be {@code null}),
     *         containing only those properties for which {@code propFilter} returned {@code true}. As with
     *         {@link #stream(Object)}, the getters run at consumption time, not at call time.
     * @throws IllegalArgumentException if {@code bean} is {@code null}, or if {@code propFilter} is {@code null},
     *         or if the class of {@code bean} is not a bean class.
     */
    public static Stream<Map.Entry<String, Object>> stream(final Object bean, final BiPredicate<? super String, Object> propFilter)
            throws IllegalArgumentException {
        N.checkArgNotNull(bean, cs.bean);
        N.checkArgNotNull(propFilter, cs.propFilter);

        final BeanInfo beanInfo = ParserUtil.getBeanInfo(bean.getClass());

        return Stream.of(beanInfo.propInfoList).map(propInfo -> {
            final Object propValue = propInfo.getPropValue(bean);
            return propFilter.test(propInfo.name, propValue) ? N.newEntry(propInfo.name, propValue) : null;
        }).skipNulls();
    }
}
