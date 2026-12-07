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

package com.landawn.abacus.parser;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import com.esotericsoftware.kryo.Serializer;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Tuple;
import com.landawn.abacus.util.Tuple.Tuple2;
import com.landawn.abacus.util.cs;

/**
 * Factory class for creating various parser instances.
 * This factory provides methods to create parsers for different serialization formats
 * including JSON, XML, Avro, and Kryo. It also manages parser availability checks
 * and Kryo class registration.
 *
 * <p>The factory performs each optional dependency check when its availability method is first called,
 * and caches that result independently. Creating a JSON parser does not initialize other formats:</p>
 * <ul>
 *   <li>Abacus XML support (requires XML processing libraries)</li>
 *   <li>Standard XML support (requires JAXP)</li>
 *   <li>Avro support (requires Apache Avro library)</li>
 *   <li>Kryo support (requires Kryo library)</li>
 *   <li>JAXB support (requires the Jakarta XML Binding API and a runtime implementation)</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Check availability before creating parsers
 * if (ParserFactory.isKryoParserAvailable()) {
 *     KryoParser parser = ParserFactory.createKryoParser();
 *     // Use Kryo parser
 * }
 *
 * // Create JSON parser (always available)
 * JsonParser jsonParser = ParserFactory.createJsonParser();
 *
 * // Create XML parser with configuration
 * XmlSerConfig xsc = new XmlSerConfig();
 * XmlDeserConfig xdc = new XmlDeserConfig();
 * XmlParser xmlParser = ParserFactory.createXmlParser(xsc, xdc);
 *
 * // Register Kryo classes for better performance
 * ParserFactory.registerKryo(MyClass.class);
 * ParserFactory.registerKryo(MyClass.class, 100);   // uses an explicit ID
 * }</pre>
 *
 * @see JsonParser
 * @see XmlParser
 * @see AvroParser
 * @see KryoParser
 */
@SuppressWarnings("unused")
public final class ParserFactory {

    private static final class AbacusXmlAvailability {
        static final boolean AVAILABLE;

        static {
            boolean isAvailable = false;

            try {
                new AbacusXmlParserImpl(XmlParserType.StAX);
                isAvailable = true;
            } catch (final Throwable e) {
                // ignore;
            }

            AVAILABLE = isAvailable;
        }
    }

    private static final class XmlAvailability {
        static final boolean AVAILABLE;

        static {
            boolean isAvailable = false;

            try {
                new XmlParserImpl(XmlParserType.StAX);
                isAvailable = true;
            } catch (final Throwable e) {
                // ignore;
            }

            AVAILABLE = isAvailable;
        }
    }

    private static final class AvroAvailability {
        static final boolean AVAILABLE;

        static {
            boolean isAvailable = false;

            try {
                final org.apache.avro.Schema schema = new org.apache.avro.Schema.Parser().parse("""
                        {"namespace": "example.avro",\r
                         "type": "record",\r
                         "name": "User",\r
                         "fields": [\r
                             {"name": "name", "type": "string"},\r
                             {"name": "favorite_number",  "type": ["int", "null"]},\r
                             {"name": "favorite_color", "type": ["string", "null"]}\r
                         ]\r
                        }""");

                new org.apache.avro.generic.GenericData.Record(schema);
                isAvailable = true;
            } catch (final Throwable e) {
                // ignore;
            }

            AVAILABLE = isAvailable;
        }
    }

    private static final class KryoAvailability {
        static final boolean AVAILABLE;

        static {
            boolean isAvailable = false;

            try {
                Class.forName("com.esotericsoftware.kryo.Kryo");
                ParserFactory.createKryoParser();
                isAvailable = true;
            } catch (final Throwable e) {
                // ignore;
            }

            AVAILABLE = isAvailable;
        }
    }

    private static final class JaxbAvailability {
        static final boolean AVAILABLE;

        static {
            boolean isAvailable = false;

            try {
                // JaxbParser relies on the Jakarta XML Binding API (jakarta.xml.bind.*) AND a runtime
                // implementation of it. Probe both: load the API class, then create a JAXBContext for a
                // trivial type, which fails (NoClassDefFoundError/JAXBException/etc.) when no provider is present.
                Class.forName("jakarta.xml.bind.JAXBContext");
                jakarta.xml.bind.JAXBContext.newInstance(JaxbAvailabilityProbe.class);
                isAvailable = true;
            } catch (final Throwable e) {
                // ignore;
            }

            AVAILABLE = isAvailable;
        }
    }

    /**
     * Minimal JAXB-annotated type used only when probing JAXB runtime availability.
     * Declared {@code public} with a public no-arg constructor so that any JAXB runtime implementation can
     * build a {@code JAXBContext} for it without accessibility issues (which would otherwise cause a
     * false-negative availability result).
     */
    @jakarta.xml.bind.annotation.XmlRootElement
    public static final class JaxbAvailabilityProbe {
        /** Public no-arg constructor required by JAXB. */
        public JaxbAvailabilityProbe() {
        }
    }

    /** Set of classes registered for Kryo serialization (guarded by {@link #_kryoRegistrationLock}). */
    static final Set<Class<?>> _kryoClassSet = new java.util.HashSet<>();

    /** Map of class IDs registered for Kryo serialization (guarded by {@link #_kryoRegistrationLock}). */
    static final Map<Class<?>, Integer> _kryoClassIdMap = new java.util.HashMap<>();

    /** Map of custom serializers registered for Kryo serialization (guarded by {@link #_kryoRegistrationLock}). */
    static final Map<Class<?>, Serializer<?>> _kryoClassSerializerMap = new java.util.HashMap<>();

    /** Map of custom serializers and IDs registered for Kryo serialization (guarded by {@link #_kryoRegistrationLock}). */
    static final Map<Class<?>, Tuple2<Serializer<?>, Integer>> _kryoClassSerializerIdMap = new java.util.HashMap<>();

    /**
     * Every class registered through {@code registerKryo}, in the order of its latest call, whichever overload made it.
     * The four collections above hold what each class is registered with; Kryo instances replay them by walking this
     * order once per kind of registration, because a class without an explicit ID receives the next free ID when it is
     * replayed, and iterating the identity-hashed collections instead would assign different IDs in two JVMs that
     * make the same calls. Guarded by {@link #_kryoRegistrationLock}.
     */
    static final Set<Class<?>> _kryoRegistrationOrder = new LinkedHashSet<>();

    /** Incremented after each global Kryo registration so existing parser pools can refresh. */
    static final AtomicLong _kryoRegistrationVersion = new AtomicLong();

    /** Guards replacement and ID uniqueness across the four registration maps, and their replay order. */
    static final Object _kryoRegistrationLock = new Object();

    /**
     * Private constructor to prevent instantiation of this utility class.
     */
    private ParserFactory() {
        // Utility class - prevent instantiation
    }

    /**
     * Checks if abacus-common XML parser is available.
     * abacus-common XML parser provides extended XML functionality specific to the abacus-common framework.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * if (ParserFactory.isAbacusXmlParserAvailable()) {
     *     XmlParser parser = ParserFactory.createAbacusXmlParser();
     * }
     * }</pre>
     *
     * @return {@code true} if abacus-common XML parser is available, {@code false} otherwise
     */
    public static boolean isAbacusXmlParserAvailable() {
        return AbacusXmlAvailability.AVAILABLE;
    }

    /**
     * Checks if standard XML parser is available.
     * This checks for the availability of standard Java XML processing capabilities.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * if (ParserFactory.isXmlParserAvailable()) {
     *     XmlParser parser = ParserFactory.createXmlParser();
     * }
     * }</pre>
     *
     * @return {@code true} if XML parser is available, {@code false} otherwise
     */
    public static boolean isXmlParserAvailable() {
        return XmlAvailability.AVAILABLE;
    }

    /**
     * Checks if Apache Avro parser is available.
     * Avro is a data serialization system that provides rich data structures and a compact, fast, binary data format.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * if (ParserFactory.isAvroParserAvailable()) {
     *     AvroParser parser = ParserFactory.createAvroParser();
     * }
     * }</pre>
     *
     * @return {@code true} if Avro parser is available, {@code false} otherwise
     */
    public static boolean isAvroParserAvailable() {
        return AvroAvailability.AVAILABLE;
    }

    /**
     * Checks if Kryo parser is available.
     * Kryo is a fast and efficient object graph serialization framework for Java.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * if (ParserFactory.isKryoParserAvailable()) {
     *     KryoParser parser = ParserFactory.createKryoParser();
     * }
     * }</pre>
     *
     * @return {@code true} if Kryo parser is available, {@code false} otherwise
     */
    public static boolean isKryoParserAvailable() {
        return KryoAvailability.AVAILABLE;
    }

    /**
     * Checks if the JAXB (Jakarta XML Binding) parser is available.
     * JAXB provides annotation-based mapping between Java objects and XML representations.
     * It requires both the {@code jakarta.xml.bind} API and a runtime implementation on the classpath.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * if (ParserFactory.isJaxbParserAvailable()) {
     *     XmlParser parser = ParserFactory.createJaxbParser();
     * }
     * }</pre>
     *
     * @return {@code true} if the JAXB parser is available, {@code false} otherwise
     */
    public static boolean isJaxbParserAvailable() {
        return JaxbAvailability.AVAILABLE;
    }

    /**
     * Creates a new {@code AvroParser} instance.
     * Avro provides schema evolution and is particularly useful for data interchange.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * if (ParserFactory.isAvroParserAvailable()) {
     *     AvroParser parser = ParserFactory.createAvroParser();
     *     // Use Avro parser
     * }
     * }</pre>
     *
     * @return a new {@code AvroParser} instance
     * @throws NoClassDefFoundError if Avro library is not available
     */
    public static AvroParser createAvroParser() throws NoClassDefFoundError {
        return new AvroParser();
    }

    /**
     * Creates a new {@code KryoParser} instance.
     * Kryo provides fast binary serialization with automatic deep copying.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * if (ParserFactory.isKryoParserAvailable()) {
     *     KryoParser parser = ParserFactory.createKryoParser();
     *     String data = parser.serialize(myObject);   // Base64-encoded
     * }
     * }</pre>
     *
     * @return a new {@code KryoParser} instance
     * @throws NoClassDefFoundError if Kryo library is not available
     */
    public static KryoParser createKryoParser() throws NoClassDefFoundError {
        return new KryoParser();
    }

    /**
     * Creates a new JSON parser instance with default configuration.
     * JSON parser is always available as it has no external dependencies.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonParser parser = ParserFactory.createJsonParser();
     * String json = parser.serialize(myObject);
     * MyObject obj = parser.deserialize(json, MyObject.class);
     * }</pre>
     *
     * @return a new {@code JsonParser} instance
     */
    public static JsonParser createJsonParser() {
        return new JsonParserImpl();
    }

    /**
     * Creates a new JSON parser instance with specified configurations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonSerConfig jsc = new JsonSerConfig()
     *     .setPrettyFormat(true)
     *     .setWriteLongAsString(true);
     * JsonDeserConfig jdc = new JsonDeserConfig()
     *     .setIgnoreUnmatchedProperty(true);
     *
     * JsonParser parser = ParserFactory.createJsonParser(jsc, jdc);
     * }</pre>
     *
     * @param jsonSerConfig the JSON serialization configuration (may be {@code null} for default behavior)
     * @param jsonDeserConfig the JSON deserialization configuration (may be {@code null} for default behavior)
     * @return a new {@code JsonParser} instance with the specified configurations
     */
    public static JsonParser createJsonParser(final JsonSerConfig jsonSerConfig, final JsonDeserConfig jsonDeserConfig) {
        return new JsonParserImpl(jsonSerConfig, jsonDeserConfig);
    }

    /**
     * Creates a new abacus-common XML parser instance with default configuration.
     * Uses {@code StAX} (Streaming API for XML) as the default parser type.
     * Type attributes may name built-ins and already-registered classes by their intrinsic names,
     * including classes supplied to deserialize or encountered during serialization. Unknown class names
     * and registration aliases are rejected. Use the approved-class overload for a fixed application-type policy.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * if (ParserFactory.isAbacusXmlParserAvailable()) {
     *     XmlParser parser = ParserFactory.createAbacusXmlParser();
     *     String xml = parser.serialize(myObject);
     * }
     * }</pre>
     *
     * @return a new abacus-common {@code XmlParser} instance
     * @throws NoClassDefFoundError if abacus-common XML support is not available
     */
    public static XmlParser createAbacusXmlParser() throws NoClassDefFoundError {
        return new AbacusXmlParserImpl(XmlParserType.StAX);
    }

    /**
     * Creates a new abacus-common XML parser instance with specified configurations.
     * Uses the same registered-class type policy as {@link #createAbacusXmlParser()}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlSerConfig xsc = new XmlSerConfig()
     *     .setTagByPropertyName(true)
     *     .setWriteTypeInfo(false);
     * XmlDeserConfig xdc = new XmlDeserConfig()
     *     .setIgnoreUnmatchedProperty(true);
     *
     * XmlParser parser = ParserFactory.createAbacusXmlParser(xsc, xdc);
     * }</pre>
     *
     * @param xsc the XML serialization configuration (may be {@code null} for default behavior)
     * @param xdc the XML deserialization configuration (may be {@code null} for default behavior)
     * @return a new abacus-common {@code XmlParser} instance with the specified configurations
     * @throws NoClassDefFoundError if abacus-common XML support is not available
     */
    public static XmlParser createAbacusXmlParser(final XmlSerConfig xsc, final XmlDeserConfig xdc) throws NoClassDefFoundError {
        return new AbacusXmlParserImpl(XmlParserType.StAX, xsc, xdc);
    }

    /**
     * Creates a parser with an immutable, parser-local set of approved application classes for XML type attributes.
     * Built-in scalar/container names remain available, including Abacus primitive lists and mutable scalars,
     * and the exact runtime classes returned by JDK collection factories and wrappers. Type approval does not
     * guarantee that a container can be instantiated or that its original mutability is preserved.
     * Neither global type registration nor the former
     * {@code abacus.xml.allowTypeAttrClassForName} system property grants additional permissions.
     * The supplied set is copied; subsequent changes cannot alter this parser's policy. Normal target-slot
     * assignability checks still apply. Include each application class used in array or generic type attributes.
     *
     * @param xsc serialization configuration, or null for defaults
     * @param xdc deserialization configuration, or null for defaults
     * @param allowedTypeClasses application classes approved for this parser; must not be null or contain null
     * @return a new parser with the supplied type policy
     * @throws IllegalArgumentException if the set is null or approved names are ambiguous
     * @throws NullPointerException if the set contains null
     */
    public static XmlParser createAbacusXmlParser(final XmlSerConfig xsc, final XmlDeserConfig xdc, final Set<Class<?>> allowedTypeClasses)
            throws IllegalArgumentException, NullPointerException {
        return new AbacusXmlParserImpl(XmlParserType.StAX, xsc, xdc, allowedTypeClasses);
    }

    /**
     * Creates a new abacus-common XML SAX parser instance.
     * SAX parser is event-driven and memory efficient for large documents.
     *
     * @return a new abacus-common XML SAX parser
     */
    static XmlParser createAbacusXmlSAXParser() {
        return new AbacusXmlParserImpl(XmlParserType.SAX);
    }

    /**
     * Creates a new abacus-common XML StAX parser instance.
     * StAX parser provides a good balance between performance and ease of use.
     *
     * @return a new abacus-common XML StAX parser
     */
    static XmlParser createAbacusXmlStAXParser() {
        return new AbacusXmlParserImpl(XmlParserType.StAX);
    }

    /**
     * Creates a new abacus-common XML DOM parser instance.
     * DOM parser loads the entire document into memory but provides random access.
     *
     * @return a new abacus-common XML DOM parser
     */
    static XmlParser createAbacusXmlDOMParser() {
        return new AbacusXmlParserImpl(XmlParserType.DOM);
    }

    /**
     * Creates a new standard XML parser instance with default configuration.
     * Uses {@code StAX} (Streaming API for XML) as the default parser type.
     * Type attributes may name built-ins and already-registered classes by their intrinsic names,
     * including classes supplied to deserialize or encountered during serialization. Unknown class names
     * and registration aliases are rejected. Use the approved-class overload for a fixed application-type policy.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * if (ParserFactory.isXmlParserAvailable()) {
     *     XmlParser parser = ParserFactory.createXmlParser();
     *     String xml = parser.serialize(myObject);
     * }
     * }</pre>
     *
     * @return a new standard {@code XmlParser} instance
     * @throws NoClassDefFoundError if XML support is not available
     */
    public static XmlParser createXmlParser() throws NoClassDefFoundError {
        return new XmlParserImpl(XmlParserType.StAX);
    }

    /**
     * Creates a new standard XML parser instance with specified configurations.
     * Uses the same registered-class type policy as {@link #createXmlParser()}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlSerConfig xsc = new XmlSerConfig()
     *     .setPrettyFormat(true);
     * XmlDeserConfig xdc = new XmlDeserConfig()
     *     .setElementType(String.class);
     *
     * XmlParser parser = ParserFactory.createXmlParser(xsc, xdc);
     * }</pre>
     *
     * @param xsc the XML serialization configuration (may be {@code null} for default behavior)
     * @param xdc the XML deserialization configuration (may be {@code null} for default behavior)
     * @return a new standard {@code XmlParser} instance with the specified configurations
     * @throws NoClassDefFoundError if XML support is not available
     */
    public static XmlParser createXmlParser(final XmlSerConfig xsc, final XmlDeserConfig xdc) throws NoClassDefFoundError {
        return new XmlParserImpl(XmlParserType.StAX, xsc, xdc);
    }

    /**
     * Creates a parser with an immutable, parser-local set of approved application classes for XML type attributes.
     * Built-in scalar/container names remain available, including Abacus primitive lists and mutable scalars,
     * and the exact runtime classes returned by JDK collection factories and wrappers. Type approval does not
     * guarantee that a container can be instantiated or that its original mutability is preserved.
     * Neither global type registration nor the former
     * {@code abacus.xml.allowTypeAttrClassForName} system property grants additional permissions.
     * The supplied set is copied; subsequent changes cannot alter this parser's policy. Normal target-slot
     * assignability checks still apply. Include each application class used in array or generic type attributes.
     *
     * @param xsc serialization configuration, or null for defaults
     * @param xdc deserialization configuration, or null for defaults
     * @param allowedTypeClasses application classes approved for this parser; must not be null or contain null
     * @return a new parser with the supplied type policy
     * @throws IllegalArgumentException if the set is null or approved names are ambiguous
     * @throws NullPointerException if the set contains null
     */
    public static XmlParser createXmlParser(final XmlSerConfig xsc, final XmlDeserConfig xdc, final Set<Class<?>> allowedTypeClasses)
            throws IllegalArgumentException, NullPointerException {
        return new XmlParserImpl(XmlParserType.StAX, xsc, xdc, allowedTypeClasses);
    }

    /**
     * Creates a new standard XML StAX parser instance.
     * StAX parser provides a good balance between performance and ease of use.
     *
     * @return a new standard XML StAX parser
     */
    static XmlParser createXmlStAXParser() {
        return new XmlParserImpl(XmlParserType.StAX);
    }

    /**
     * Creates a new standard XML DOM parser instance.
     * DOM parser loads the entire document into memory but provides random access.
     *
     * @return a new standard XML DOM parser
     */
    static XmlParser createXmlDOMParser() {
        return new XmlParserImpl(XmlParserType.DOM);
    }

    /**
     * Creates a new JAXB parser instance with default configuration.
     * JAXB (Jakarta XML Binding) provides annotation-based XML binding.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlParser parser = ParserFactory.createJaxbParser();
     * // Use with JAXB-annotated classes
     * }</pre>
     *
     * @return a new JAXB {@code XmlParser} instance
     * @throws NoClassDefFoundError if JAXB implementation is not available
     */
    public static XmlParser createJaxbParser() throws NoClassDefFoundError {
        return new JaxbParser();
    }

    /**
     * Creates a new JAXB parser instance with specified configurations.
     * JAXB (Jakarta XML Binding) provides annotation-based XML binding.
     *
     * <p><b>&#9888;&#65039; Note:</b> the JAXB parser marshals/unmarshals through the underlying JAXB runtime and
     * does <i>not</i> apply {@code XmlSerConfig}/{@code XmlDeserConfig} settings such as
     * {@code prettyFormat}. The only configuration setting acted upon is a non-empty {@code ignoredPropNames},
     * which is rejected with a {@code ParsingException} (as JAXB does not support it).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlParser parser = ParserFactory.createJaxbParser(new XmlSerConfig(), new XmlDeserConfig());
     * }</pre>
     *
     * @param xsc the XML serialization configuration (may be {@code null}); JAXB-specific settings are not applied
     * @param xdc the XML deserialization configuration (may be {@code null}); JAXB-specific settings are not applied
     * @return a new JAXB {@code XmlParser} instance with the specified configurations
     * @throws NoClassDefFoundError if JAXB implementation is not available
     */
    public static XmlParser createJaxbParser(final XmlSerConfig xsc, final XmlDeserConfig xdc) throws NoClassDefFoundError {
        return new JaxbParser(xsc, xdc);
    }

    /**
     * Registers a class with Kryo for serialization.
     * Registration can improve performance and reduce serialized size.
     * If this class was registered previously through another overload, this call replaces that
     * registration; the most recent call is authoritative.
     *
     * <p>A built-in type of {@link KryoParser} keeps its built-in ID unless an explicit ID takes it (see
     * {@link KryoParser#register(Class, int)}). Any other class receives the next free ID when it is applied: every
     * Kryo instance applies the built-in types, then the global registrations kind by kind -
     * {@code registerKryo(Class)}, then {@code registerKryo(Class, int)}, then {@code registerKryo(Class, Serializer)},
     * then {@code registerKryo(Class, Serializer, int)} - each kind in the order of its calls (a class registered again
     * takes the position of its latest call), then the registrations of its own parser in the same way (see the
     * {@link KryoParser} class documentation). Two JVMs are therefore guaranteed to assign the same ID to such a class
     * only when they make the same registration calls in the same order with the same library version. Only explicit
     * IDs ({@link #registerKryo(Class, int)}) stay stable across different registration sequences and library
     * versions; use them for data that is persisted or exchanged between processes.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Register commonly used classes
     * ParserFactory.registerKryo(MyDomainObject.class);
     * ParserFactory.registerKryo(MyValueObject.class);
     * }</pre>
     *
     * @param type the class to register (must not be {@code null})
     * @throws IllegalArgumentException if {@code type} is {@code null}.
     */
    public static void registerKryo(final Class<?> type) throws IllegalArgumentException {
        N.checkArgNotNull(type, cs.type);

        synchronized (_kryoRegistrationLock) {
            clearKryoRegistration(type);
            _kryoClassSet.add(type);
            _kryoRegistrationOrder.add(type);
            _kryoRegistrationVersion.incrementAndGet();
        }
    }

    /**
     * Registers a class with Kryo using a specific ID.
     * Using fixed IDs ensures compatibility across different JVM instances: unlike the ID of a class registered
     * without one, an explicit ID does not depend on the order of the registration calls.
     * Any earlier registration of the same class through another overload is replaced.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Register with fixed IDs for compatibility
     * ParserFactory.registerKryo(User.class, 100);
     * ParserFactory.registerKryo(Order.class, 101);
     * ParserFactory.registerKryo(Product.class, 102);
     * }</pre>
     *
     * @param type the class to register (must not be {@code null})
     * @param id the non-negative unique ID for this class
     * @throws IllegalArgumentException if {@code type} is {@code null}, {@code id} is negative, or {@code id} is
     *         already assigned to a different registration target (a primitive type and its wrapper class, such as
     *         {@code int.class} and {@code Integer.class}, share the same Kryo registration target and may reuse or
     *         replace the same ID).
     */
    public static void registerKryo(final Class<?> type, final int id) throws IllegalArgumentException {
        N.checkArgNotNull(type, cs.type);
        N.checkArgNotNegative(id, cs.id);

        synchronized (_kryoRegistrationLock) {
            checkKryoRegistrationIdAvailable(type, id);
            clearKryoRegistration(type);
            _kryoClassIdMap.put(type, id);
            _kryoRegistrationOrder.add(type);
            _kryoRegistrationVersion.incrementAndGet();
        }
    }

    /**
     * Registers a class with Kryo using a custom serializer.
     * Custom serializers can handle special serialization requirements.
     * Any earlier registration of the same class through another overload is replaced.
     * The class has no explicit ID: it receives the next free ID when it is applied, after the global
     * {@code registerKryo(Class)} and {@code registerKryo(Class, int)} registrations and the earlier calls of this
     * overload, as described for {@link #registerKryo(Class)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Register with custom serializer
     * ParserFactory.registerKryo(DateTime.class, new DateTimeSerializer());
     * ParserFactory.registerKryo(Money.class, new MoneySerializer());
     * }</pre>
     *
     * @param type the class to register (must not be {@code null})
     * @param serializer the custom serializer for this class (must not be {@code null})
     * @throws IllegalArgumentException if {@code type} or {@code serializer} is {@code null}.
     */
    public static void registerKryo(final Class<?> type, final Serializer<?> serializer) throws IllegalArgumentException {
        N.checkArgNotNull(type, cs.type);
        N.checkArgNotNull(serializer, cs.serializer);

        synchronized (_kryoRegistrationLock) {
            clearKryoRegistration(type);
            _kryoClassSerializerMap.put(type, serializer);
            _kryoRegistrationOrder.add(type);
            _kryoRegistrationVersion.incrementAndGet();
        }
    }

    /**
     * Registers a class with Kryo using a custom serializer and specific ID.
     * Combines the benefits of custom serialization and fixed IDs; the ID does not depend on the order of the
     * registration calls.
     * Any earlier registration of the same class through another overload is replaced.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Register with both custom serializer and ID
     * ParserFactory.registerKryo(BigDecimal.class, new BigDecimalSerializer(), 200);
     * ParserFactory.registerKryo(UUID.class, new UUIDSerializer(), 201);
     * }</pre>
     *
     * @param type the class to register (must not be {@code null})
     * @param serializer the custom serializer for this class (must not be {@code null})
     * @param id the non-negative unique ID for this class
     * @throws IllegalArgumentException if {@code type} or {@code serializer} is {@code null}, {@code id} is
     *         negative, or {@code id} is already assigned to a different registration target (a primitive type and
     *         its wrapper class, such as {@code int.class} and {@code Integer.class}, share the same Kryo
     *         registration target and may reuse or replace the same ID).
     */
    public static void registerKryo(final Class<?> type, final Serializer<?> serializer, final int id) throws IllegalArgumentException {
        N.checkArgNotNull(type, cs.type);
        N.checkArgNotNull(serializer, cs.serializer);
        N.checkArgNotNegative(id, cs.id);

        synchronized (_kryoRegistrationLock) {
            checkKryoRegistrationIdAvailable(type, id);
            clearKryoRegistration(type);
            _kryoClassSerializerIdMap.put(type, Tuple.of(serializer, id));
            _kryoRegistrationOrder.add(type);
            _kryoRegistrationVersion.incrementAndGet();
        }
    }

    static boolean sameKryoRegistrationTarget(final Class<?> a, final Class<?> b) {
        return a == b || (!a.isArray() && !b.isArray() && (a.isPrimitive() || b.isPrimitive())
                && com.landawn.abacus.util.ClassUtil.wrap(a) == com.landawn.abacus.util.ClassUtil.wrap(b));
    }

    /**
     * @throws IllegalArgumentException if the registration ID is already assigned to a different class
     */
    private static void checkKryoRegistrationIdAvailable(final Class<?> type, final int id) throws IllegalArgumentException {
        for (final Map.Entry<Class<?>, Integer> entry : _kryoClassIdMap.entrySet()) {
            if (entry.getValue().intValue() == id && !sameKryoRegistrationTarget(entry.getKey(), type)) {
                throw new IllegalArgumentException("Kryo registration ID " + id + " is already assigned to " + entry.getKey().getName());
            }
        }

        for (final Map.Entry<Class<?>, Tuple2<Serializer<?>, Integer>> entry : _kryoClassSerializerIdMap.entrySet()) {
            if (entry.getValue()._2.intValue() == id && !sameKryoRegistrationTarget(entry.getKey(), type)) {
                throw new IllegalArgumentException("Kryo registration ID " + id + " is already assigned to " + entry.getKey().getName());
            }
        }
    }

    /**
     * Removes every previous registration form for {@code type}. A class can have exactly one
     * effective global Kryo registration; consequently, a later overload call replaces an earlier
     * one instead of leaving stale entries that are replayed in a fixed map order. The class also
     * leaves the replay order, so the caller's registration is appended at the position of the latest call.
     */
    private static void clearKryoRegistration(final Class<?> type) {
        _kryoClassSet.remove(type);
        _kryoClassIdMap.remove(type);
        _kryoClassSerializerMap.remove(type);
        _kryoClassSerializerIdMap.remove(type);
        _kryoRegistrationOrder.remove(type);
    }
}
