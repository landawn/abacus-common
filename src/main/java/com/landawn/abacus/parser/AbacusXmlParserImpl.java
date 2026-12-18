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

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.TreeMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import javax.xml.datatype.DatatypeConstants;
import javax.xml.datatype.XMLGregorianCalendar;
import javax.xml.parsers.SAXParser;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import com.landawn.abacus.annotation.JsonXmlField;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.parser.ParserUtil.BeanInfo;
import com.landawn.abacus.parser.ParserUtil.PropInfo;
import com.landawn.abacus.type.HolderType;
import com.landawn.abacus.type.InstantType;
import com.landawn.abacus.type.MillisTimestampType;
import com.landawn.abacus.type.OffsetDateTimeType;
import com.landawn.abacus.type.TimestampType;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.type.Type.SerializationType;
import com.landawn.abacus.type.TypeFactory;
import com.landawn.abacus.type.XMLGregorianCalendarType;
import com.landawn.abacus.type.ZonedDateTimeType;
import com.landawn.abacus.util.Beans;
import com.landawn.abacus.util.BooleanList;
import com.landawn.abacus.util.BufferedXmlWriter;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.ConcurrentCacheMap;
import com.landawn.abacus.util.DateTimeFormat;
import com.landawn.abacus.util.Dates;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.IOUtil;
import com.landawn.abacus.util.IdentityHashSet;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.NamingPolicy;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Tuple.Tuple2;
import com.landawn.abacus.util.XmlUtil;
import com.landawn.abacus.util.cs;

/**
 * Abacus-specific implementation of XML parser supporting SAX, DOM, and StAX parsing modes.
 *
 * <p>This implementation extends {@link AbstractNativeXmlParser} for Abacus XML. All three readers
 * use a value type configured under the root element's name (or its {@code name} attribute) only
 * for an {@code Object} target. A more specific root type retains its declared schema even when a
 * property or map key has the same name as the root.</p>
 *
 * <p>Key features:</p>
 * <ul>
 *   <li>Multiple parser types (SAX, DOM, StAX) selected via the constructor and used for deserialization</li>
 *   <li>Efficient handling of large XML documents through streaming</li>
 *   <li>Support for complex object graphs and collections</li>
 *   <li>Circular reference handling when {@code XmlSerConfig.setCircularReferenceSupported(true)} is set;
 *       with the default configuration no object identity is tracked and a cyclic graph is rejected with a
 *       {@link ParsingException} once {@link #MAX_SERIALIZATION_DEPTH} nested values have been written</li>
 *   <li>Dynamic type resolution through node class mappings</li>
 *   <li>Configurable property naming policies and exclusions</li>
 *   <li>Pretty-printing and indentation support</li>
 *   <li>Type information preservation in XML attributes</li>
 * </ul>
 * <p>Array and collection item type attributes preserve compatible runtime types. Explicit
 * declared/configured item types retain precedence over incompatible attributes, and declared
 * generic arguments are retained when metadata selects a concrete container implementation.</p>
 * <p>With {@link DateTimeFormat#LONG}, the built-in date, calendar (including {@link XMLGregorianCalendar}) and instant handlers write
 * epoch milliseconds in element text using at least five characters, including a minus sign.
 * This distinguishes short timestamps from ambiguous year-only text. Submillisecond keys can use
 * exact text as described in {@link XmlParser}.</p>
 * <p>The same rule applies to root and nested maps and collections: runtime metadata selects construction while the declared
 * key, value and element types supply the parsing schema, including declared Optional/Nullable wrappers. Compatible
 * metadata may refine individual {@code Object} arguments without replacing specific declared arguments. Compatible
 * implementation hints inside type arguments survive refinement, preserving nested identity-map membership and
 * collection ordering. Metadata may describe the payload on its property/key/value/item wrapper or on the single
 * nested container element. Container
 * implementations that cannot be instantiated retain the mutable fallback for Object slots at any nesting level.</p>
 * <p>For a declared map or collection, compatible metadata arguments still refine Object slots when the runtime
 * implementation requires mutable fallback. At a root collection, a configured element type overrides the target
 * collection's generic element type, for both child-element and compact JSON-text representations. Nested
 * property and map-value declarations retain their explicit element constraints; configuration fills their
 * open {@code Object} components. A declared array component is reified, so it beats global element
 * configuration for JSON text and for child elements, at the root and on map values: a {@code Long[]} target
 * reads its elements as {@code Long} whatever {@code setElementType} says. Only an open {@code Object[]}
 * component yields to configuration, and even then the array keeps its declared {@code Object} component
 * type.</p>
 * <p>Item attributes remain effective when an ancestor omits its own type attribute.</p>
 * <p>Every consumed value's type attribute requires approval, even when ancestor metadata is absent or
 * the value is marked null. Map {@code <entry>} wrapper attributes also require approval, including entries with ignored
 * keys, but do not select the key or value type. Explicitly ignored properties and their subtrees remain opaque.</p>
 * <p>An empty enum element is passed to its type codec. Name-based enums read it as null; annotated value/creator
 * codecs may accept the empty token or reject it with an exception. An explicit {@code isNull="true"} marker
 * bypasses token conversion and remains null.</p>
 * <p>The null marker also applies to structured values and their property/key/value/item wrappers. After
 * approving that element's own type metadata, readers skip its complete subtree and retain following siblings.</p>
 *
 * <p>{@code Dataset}, {@code Sheet} and {@code MapEntity} values are not supported by this parser: a
 * {@link ParsingException} is thrown for them at the root and inside bean properties, regardless of
 * {@code failOnEmptyBean}. That setting controls empty beans and generic property-less objects only.
 * Use {@code Dataset.toXml()} or the JSON parser for those structured types.</p>
 *
 * <p>The backend choice affects reads only. SAX consumes events, DOM reads a tree and StAX
 * pulls events from a stream. All three use the same writer.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Create parser with StAX for balanced performance
 * XmlParser parser = new AbacusXmlParserImpl(XmlParserType.StAX);
 *
 * // Serialize object to XML
 * MyBean bean = new MyBean();
 * String xml = parser.serialize(bean);
 *
 * // Deserialize with configuration
 * XmlDeserConfig config = new XmlDeserConfig()
 *     .setIgnoreUnmatchedProperty(true);
 * MyBean restored = parser.deserialize(xml, config, MyBean.class);
 *
 * // Use SAX for memory-efficient parsing of large documents
 * XmlParser saxParser = new AbacusXmlParserImpl(XmlParserType.SAX);
 * LargeBean large = saxParser.deserialize(largeXmlFile, LargeBean.class);
 * }</pre>
 *
 * <p>This class is package-private and should be accessed through {@link ParserFactory} or
 * {@link XmlParser} interface.</p>
 *
 * @see AbstractXmlParser
 * @see XmlParser
 * @see XmlParserType
 * @see XmlSerConfig
 * @see XmlDeserConfig
 */
final class AbacusXmlParserImpl extends AbstractNativeXmlParser {

    /** Per-thread serialization nesting depth counter (used as a single-element mutable int). */
    private static final ThreadLocal<int[]> SERIALIZATION_DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    // Cached node-name and node-type metadata used during deserialization.
    private static final ClassValue<Map<String, WeakReference<Class<?>>>> nodeNameClassMapPool = new ClassValue<>() {
        @Override
        protected Map<String, WeakReference<Class<?>>> computeValue(final Class<?> type) {
            // Keep the value JDK-only: a map subclass would retain this loader through long-lived target classes.
            // Reads are unlocked; insertion below bounds input-driven names and weak values allow class unloading.
            return new ConcurrentHashMap<>(4);
        }
    };

    private static final int MAX_FALLBACK_PACKAGES = 256;

    // Keyed by 3-segment caller package name when targetClass is a JDK/unnamed-package type (e.g. Object/List/Map),
    // preventing caller-package-specific hits/misses from poisoning ClassValue entries on shared JDK classes.
    // Bounded to MAX_FALLBACK_PACKAGES on insertion so long-running dynamic-classloader JVMs cannot accumulate unbounded keys.
    private static final Map<String, Map<String, WeakReference<Class<?>>>> fallbackPackageNodeClassPool = new ConcurrentCacheMap<>(64);

    // A scan collects all matching classes. Keep only positive lists, weakly, so rejecting the first
    // candidate can reuse the scan without spreading an anchor's misses to other classes in the package.
    private static final Map<String, Map<String, List<WeakReference<Class<?>>>>> discoveryCandidatesByPackagePool = new ConcurrentCacheMap<>(64);

    private static final Map<String, NodeType> NODE_TYPES = Map.of(XmlConstants.ARRAY, NodeType.ARRAY, XmlConstants.LIST, NodeType.COLLECTION, XmlConstants.SET,
            NodeType.COLLECTION, XmlConstants.COLLECTION, NodeType.COLLECTION, XmlConstants.MAP, NodeType.MAP, XmlConstants.E, NodeType.ELEMENT,
            XmlConstants.ENTRY, NodeType.ENTRY, XmlConstants.KEY, NodeType.KEY, XmlConstants.VALUE, NodeType.VALUE);

    // Reusable SAX handlers; each handler is reset before it returns to this pool.
    private static final Queue<XmlSAXHandler<?>> xmlSAXHandlerPool = new ArrayBlockingQueue<>(POOL_SIZE);

    // Pool ordinary traversal stacks, but let unusually large backing arrays be reclaimed after a parse.
    // This is a pooling threshold, not a limit on the depth of accepted SAX input.
    private static final int MAX_POOLED_SAX_DEPTH = 256;

    /**
     * Constructs a new AbacusXmlParserImpl with the specified parser type and default configurations.
     *
     * @param parserType the XML parser type to use (SAX, DOM, or StAX); must not be {@code null}
     * @throws IllegalArgumentException if {@code parserType} is {@code null}
     */
    AbacusXmlParserImpl(final XmlParserType parserType) {
        this(parserType, null, null);
    }

    /**
     * Constructs a new AbacusXmlParserImpl with the specified parser type and custom configurations.
     *
     * @param parserType the XML parser type to use (SAX, DOM, or StAX); must not be {@code null}
     * @param xsc the XML serialization configuration; may be {@code null} for defaults
     * @param xdc the XML deserialization configuration; may be {@code null} for defaults
     * @throws IllegalArgumentException if {@code parserType} is {@code null}
     */
    AbacusXmlParserImpl(final XmlParserType parserType, final XmlSerConfig xsc, final XmlDeserConfig xdc) {
        super(parserType, xsc, xdc);
    }

    /**
     * Constructs a new AbacusXmlParserImpl with the specified parser type, custom configurations,
     * and an explicit allowlist of application classes permitted in XML {@code type} attributes and
     * node-name bean discovery.
     *
     * @param parserType the XML parser type to use (SAX, DOM, or StAX); must not be {@code null}
     * @param xsc the XML serialization configuration; may be {@code null} for defaults
     * @param xdc the XML deserialization configuration; may be {@code null} for defaults
     * @param allowedTypeClasses application classes permitted during deserialization; must not be {@code null} or contain {@code null}
     * @throws IllegalArgumentException if {@code parserType} or {@code allowedTypeClasses} is {@code null}, or an approved XML type name is ambiguous
     * @throws NullPointerException if {@code allowedTypeClasses} contains a {@code null} element
     */
    AbacusXmlParserImpl(final XmlParserType parserType, final XmlSerConfig xsc, final XmlDeserConfig xdc, final java.util.Set<Class<?>> allowedTypeClasses)
            throws IllegalArgumentException, NullPointerException {
        super(parserType, xsc, xdc, allowedTypeClasses);
    }

    @Override
    void write(final Object obj, final XmlSerConfig config, final String indentation, final IdentityHashSet<Object> serializedObjects,
            final BufferedXmlWriter bw, final boolean flush) throws ParsingException, IOException {
        write(obj, null, config, indentation, serializedObjects, bw, flush);
    }

    /**
     * Writes an object to XML using the specified configuration and writer.
     * This is the main internal method that handles the serialization logic, including
     * circular-reference detection and raw-JSON-value passthrough for properties marked as such.
     *
     * @param obj the object to write
     * @param propInfo the property metadata for {@code obj} when it is being written as a bean
     *        property (used to detect {@code isJsonRawValue}/format handling), or {@code null} at the root
     * @param config the serialization configuration
     * @param indentation the current indentation string for pretty printing, or {@code null}
     * @param serializedObjects set of already serialized objects for circular reference detection, or {@code null}
     * @param bw the buffered XML writer
     * @param flush whether to flush the writer after writing
     * @throws ParsingException if the object type is not supported (a generic property-less object only when {@code failOnEmptyBean} is set;
     *         {@code Dataset}, {@code Sheet} and {@code MapEntity} always), if a String/character value contains a code
     *         unit that cannot be represented in XML 1.0, if a bean property's custom name is not usable in the position {@code tagByPropertyName}
     *         writes it, or if more than {@link #MAX_SERIALIZATION_DEPTH} values are nested on one path (a circular reference)
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    void write(final Object obj, final PropInfo propInfo, final XmlSerConfig config, final String indentation, final IdentityHashSet<Object> serializedObjects,
            final BufferedXmlWriter bw, final boolean flush) throws ParsingException, IOException {
        writeNative(obj, propInfo, config, indentation, serializedObjects, bw, flush, declaredSlots(propInfo), propInfo == null);
    }

    private void writeNative(final Object obj, final PropInfo propInfo, final XmlSerConfig config, final String indentation,
            final IdentityHashSet<Object> serializedObjects, final BufferedXmlWriter bw, final boolean flush, final Type<?> schema, final boolean root)
            throws IOException {
        final XmlSerConfig configToUse = check(config);

        if (obj == null) {
            if (flush) {
                bw.flush();
            }
            return;
        }

        final Class<?> cls = obj.getClass();
        final Type<Object> type = Type.of(cls);
        final Type<?> declared = root ? rootSlots(type, configToUse) : schema;

        if (serializedObjects != null && hasCircularReference(obj, type, serializedObjects, configToUse)) {
            return;
        }

        final SerializationType serializationType = type.serializationType();

        // Only the structured values recurse (a scalar cannot nest, and the reader side is guarded by
        // XML_NESTING_DEPTH): with circularReferenceSupported=false no identity set is allocated, so a cyclic
        // graph unwound in StackOverflowError instead of a ParsingException. A scalar never recurses from here,
        // but a serializable object array/collection does, so those are counted too.
        final int[] depth = serializationType == SerializationType.SERIALIZABLE && !type.isObjectArray() && !type.isCollection() ? null
                : SERIALIZATION_DEPTH.get();

        if (depth != null && ++depth[0] > MAX_SERIALIZATION_DEPTH) {
            // Undo this level's increment and path entry: the finally block below is not reached from here.
            depth[0]--;
            if (serializedObjects != null) {
                serializedObjects.remove(obj);
            }

            throw new ParsingException("Serialization nesting depth exceeded " + MAX_SERIALIZATION_DEPTH + " while writing " + ClassUtil.getClassName(cls)
                    + (configToUse.isCircularReferenceSupported() ? ": nesting is too deep"
                            : ": the object graph is probably circular (self reference). "
                                    + "Enable XmlSerConfig.setCircularReferenceSupported(true) to write repeated objects as null elements"));
        }

        try {
            if (propInfo != null && propInfo.isJsonRawValue) {
                writeCurrentAsJson(bw, null, obj, configToUse, true, serializedObjects);
            } else {
                switch (serializationType) {
                    case SERIALIZABLE:
                        if (type.isObjectArray() || type.isCollection()) {
                            writeSequence(obj, configToUse, indentation, serializedObjects, type, bw, declared);
                        } else {
                            if (propInfo != null && propInfo.hasFormat) {
                                propInfo.writePropValue(bw, obj, configToUse);
                            } else if (propInfo == null) {
                                // Root scalar: plain text form, documented on serialize(Object, XmlSerConfig).
                                writeXmlScalar(bw, type, obj, configToUse, "Root value");
                            } else if (type.isOptionalOrNullable() || isTupleLike(type)) {
                                // An Object-typed property holding a wrapper/tuple: an empty wrapper leaves the element empty.
                                final Object unwrapped = unwrapOptional(obj);

                                if (unwrapped != null) {
                                    writeUnwrappedValue(bw, null, unwrapped, configToUse, "Property", propInfo.name, serializedObjects);
                                }
                            } else {
                                // The property name is passed separately so the failure message is only built on failure.
                                writeElementScalar(bw, type, obj, configToUse, "Property", propInfo.name, serializedObjects);
                            }
                        }

                        break;

                    case ENTITY:
                        writeBean(obj, configToUse, indentation, serializedObjects, type, bw, declared);

                        break;

                    case MAP:
                        writeMap((Map<?, ?>) obj, configToUse, indentation, serializedObjects, type, bw, declared);

                        break;

                    case ARRAY:
                    case COLLECTION:
                        writeSequence(obj, configToUse, indentation, serializedObjects, type, bw, declared);

                        break;

                    default:
                        if (writeEmptyObject(type, configToUse, indentation, bw)) {
                            break;
                        }
                        throw new ParsingException("Unsupported class: " + ClassUtil.getCanonicalClassName(cls)
                                + ". Only Array/List/Map and Bean class with getter/setter methods are supported");
                }
            }
        } finally {
            if (depth != null && --depth[0] < 0) {
                depth[0] = 0;
            }

            // Path-based cycle detection (like JsonParserImpl.write): without removing the object
            // after it is fully written, two sibling references to the SAME object (a DAG, not a
            // cycle) would be misidentified as circular and silently emitted as null elements.
            if (serializedObjects != null) {
                serializedObjects.remove(obj);
            }
        }

        if (flush) {
            bw.flush();
        }
    }

    @Override
    void writeNestedProperty(final Object value, final PropInfo prop, final XmlSerConfig config, final String propIndentation, final String nextIndentation,
            final IdentityHashSet<Object> serializedObjects, final BufferedXmlWriter bw) throws ParsingException, IOException {
        write(value, prop, config, nextIndentation, serializedObjects, bw, false);

        // Whitespace after a runtime scalar becomes part of its value when read back.
        if (propIndentation != null && !isBareScalar(value)) {
            bw.write(IOUtil.LINE_SEPARATOR_UNIX);
            bw.write(propIndentation);
        }
    }

    // Milliseconds can merge distinct map keys. Only override built-in handlers in LONG
    // mode. Other formats and ordinary values retain their configured precision.
    private static boolean writeExactTemporalKey(final BufferedXmlWriter bw, final Object key, final Type<?> type, final Type<?> declared,
            final XmlSerConfig config) throws IOException {
        final Class<?> keyClass = key.getClass();
        if (keyClass != Timestamp.class && keyClass != Instant.class && keyClass != OffsetDateTime.class && keyClass != ZonedDateTime.class
                && !(key instanceof XMLGregorianCalendar)) {
            return false;
        }
        if (config.getDateTimeFormat() != DateTimeFormat.LONG) {
            return false;
        }

        // Resolve the effective payload handler so Holder-wrapped keys honor declared custom/interface
        // temporal handlers (matching writeWrappedContent -> slotWriter/scalarPayloadType).
        final Type<?> writer = slotWriter(type, declared);
        final Type<?> payloadType = writer == type ? (type.getClass() == HolderType.class ? scalarPayloadType(type) : TypeFactory.effectiveHandler(type))
                : scalarPayloadType(writer);
        final Type<?> resolved = payloadType == null || payloadType.isObject() || !payloadType.javaType().isInstance(key) ? Type.of(keyClass) : payloadType;
        final Class<?> handler = resolved.getClass();
        if ((handler == TimestampType.class || handler == MillisTimestampType.class) && ((Timestamp) key).getNanos() % 1_000_000 != 0) {
            bw.writeCharacter(Dates.formatDateKey((Timestamp) key));
        } else if (handler == OffsetDateTimeType.class || handler == ZonedDateTimeType.class
                || (handler == InstantType.class && ((Instant) key).getNano() % 1_000_000 != 0)) {
            bw.writeCharacter(key.toString());
        } else if (handler == XMLGregorianCalendarType.class) {
            final String text = preciseCalendarKey((XMLGregorianCalendar) key);
            if (text == null) {
                return false;
            }
            bw.writeCharacter(text);
        } else {
            return false;
        }
        return true;
    }

    // Preserve epoch conversion for millisecond-aligned keys and incomplete XML Schema date-times.
    private static String preciseCalendarKey(final XMLGregorianCalendar key) {
        final BigDecimal fraction = key.getFractionalSecond();
        if (fraction == null || fraction.scale() <= 3 || key.getEon() != null || key.getYear() < 1 || key.getYear() > 9999
                || key.getTimezone() == DatatypeConstants.FIELD_UNDEFINED || key.getMonth() <= 0 || key.getDay() <= 0 || key.getHour() < 0
                || key.getMinute() < 0 || key.getSecond() < 0 || key.getSecond() >= 60) {
            return null;
        }

        final BigDecimal significant = fraction.stripTrailingZeros();
        if (significant.scale() <= 3) {
            return null;
        }
        if (fraction.scale() > 9 && significant.scale() <= 9) {
            // Earlier readers count padding against their nine-digit limit. Never mutate the key in the caller's map.
            final XMLGregorianCalendar copy = (XMLGregorianCalendar) key.clone();
            copy.setFractionalSecond(significant);
            return Dates.format(copy);
        }
        return Dates.format(key);
    }

    /**
     * Writes a map to XML, emitting an enclosing map element and, for each entry, an
     * {@code <entry>} element containing a {@code <key>} element followed by a {@code <value>} element.
     *
     * <p>With {@code circularReferenceSupported}, both keys and values referring to an ancestor use
     * the {@code isNull="true"} marker. This keeps circular keys distinct from empty string keys.
     * Two keys requiring a null marker cannot be distinguished on read and are rejected.</p>
     *
     * @param m the map to write
     * @param config the serialization configuration
     * @param indentation the current indentation string for pretty printing, or {@code null}
     * @param serializedObjects set of already serialized objects for circular reference detection, or {@code null}
     * @param type the type information for the map
     * @param bw the buffered XML writer
     * @param declared the declared map handler for class-based formats, or {@code null} for runtime dispatch
     * @throws ParsingException if multiple keys require a null marker, a key or value contains a code unit that cannot
     *         be represented in XML 1.0, or a nested value cannot be serialized
     *         (see {@link #write(Object, PropInfo, XmlSerConfig, String, IdentityHashSet, BufferedXmlWriter, boolean)})
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    void writeMap(final Map<?, ?> m, final XmlSerConfig config, final String indentation, final IdentityHashSet<Object> serializedObjects,
            final Type<Object> type, final BufferedXmlWriter bw, final Type<?> declared) throws ParsingException, IOException {
        final boolean writeTypeInfo = config.isWriteTypeInfo();
        final Type<?> slots = refinedContentSlots(declared, type, writeTypeInfo);
        final Type<?> declaredKey = mapContentSlot(slots, type, 0);
        final Type<?> declaredValue = mapContentSlot(slots, type, 1);
        final Collection<String> ignoredClassPropNames = config.getIgnoredPropNames(Map.class);
        final boolean isPrettyFormat = config.isPrettyFormat();

        if (isPrettyFormat && indentation != null) {
            bw.write(IOUtil.LINE_SEPARATOR_UNIX);
            bw.write(indentation);
        }

        if (writeTypeInfo && writesNativeType(type, declared)) {
            bw.write(XmlConstants.START_MAP_ELE_WITH_TYPE);
            writeSlotType(bw, type);
            bw.write(XmlConstants.CLOSE_ATTR_AND_ELE);
        } else {
            bw.write(XmlConstants.MAP_ELE_START);
        }

        final String unit = isPrettyFormat ? config.getIndentation() : null;
        final String entryIndentation = isPrettyFormat ? (indentation == null ? unit : indentation + unit) : null;
        final String keyValueIndentation = isPrettyFormat ? entryIndentation + unit : null;
        final String nextIndentation = isPrettyFormat ? keyValueIndentation + unit : null;

        final Type<Object> stringType = Type.of(String.class);
        boolean wroteNullKey = false;

        for (final Map.Entry<?, ?> entry : m.entrySet()) {
            Object key = entry.getKey();
            Type<?> keySlot = declaredKey;
            // A String can occupy a slot with an interface or named text format.
            // The reader uses that format when no concrete type overrides it.
            Type<Object> keyType = key instanceof String && (keySlot == null || keySlot == stringType) ? stringType : slotType(key, keySlot, writeTypeInfo);

            while (keyType != null && keyType.isOptionalOrNullable()) {
                // Same unwrapping the value gets below: an empty wrapper key is written as the null key form, a
                // present one as its element. Without it a wrapper key reaches writeXmlScalar as
                // the wrapper itself, writing the literal "null" and, under writeTypeInfo, a type attribute the
                // readers reject. Unwrapped before the ignored-name test so that test sees the same key.
                key = unwrapOptional(key);
                // The Abacus readers convert the payload via the declared Optional,
                // even if a runtime type attribute names its concrete subclass.
                keySlot = optionalPayload(keySlot);
                keyType = slotType(key, keySlot, false);
            }

            // A null marker (including a circular map key) is filtered under "null" before touching
            // key.toString(), which would StackOverflowError on multi-hop cyclic keys or miss "null".
            // Keep the original key's spelling for non-empty non-circular holders, matching deserialization.
            final Object keyPayload = holderPayload(key, keyType, serializedObjects, "Map key", null);
            final boolean nullKey = keyPayload == null || isCircularValue(keyPayload, keyType, serializedObjects, config);
            if (ignoredClassPropNames != null) {
                final String keyName = nullKey ? NULL_STRING : key.toString();
                if (keyName != null && ignoredClassPropNames.contains(keyName)) {
                    continue;
                }
            }
            key = keyPayload;

            Object value = entry.getValue();
            Type<?> valueSlot = declaredValue;
            Type<Object> valueType = slotType(value, valueSlot, writeTypeInfo);

            while (valueType != null && valueType.isOptionalOrNullable()) {
                // An empty wrapper is written as the null value form; a present one as its element (runtime type).
                value = unwrapOptional(value);
                valueSlot = optionalPayload(valueSlot);
                valueType = slotType(value, valueSlot, false);
            }
            value = holderPayload(value, valueType, serializedObjects, "Map value", null);

            if (isPrettyFormat) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                bw.write(entryIndentation);
            }

            bw.write(XmlConstants.ENTRY_ELE_START);

            if (isPrettyFormat) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                bw.write(keyValueIndentation);
            }

            // An empty <key></key> means the empty string, which may already be a different entry.
            if (nullKey) {
                if (wroteNullKey) {
                    throw new ParsingException("Multiple map keys require the same XML null marker");
                }
                wroteNullKey = true;
                bw.write(XmlConstants.KEY_NULL_ELE);
            } else {
                if (keyType == stringType) {
                    if (writeTypeInfo) {
                        bw.write(XmlConstants.START_KEY_ELE_WITH_STRING_TYPE);
                    } else {
                        bw.write(XmlConstants.KEY_ELE_START);
                    }

                    writeXmlScalar(bw, stringType, key, config, "Map key");
                } else {
                    // A tuple-like key is written as its JSON text (see writeUnwrappedValue), so its own
                    // xmlName describes the wrong shape and is not an accepted type-attribute name: the readers
                    // reject the parser's own output. Same suppression as the bean-property path above.
                    if (writeTypeInfo && !isTupleLike(keyType) && writesNativeType(keyType, keySlot)) {
                        bw.write(XmlConstants.START_KEY_ELE_WITH_TYPE);
                        writeSlotType(bw, keyType);
                        bw.write(XmlConstants.CLOSE_ATTR_AND_ELE);
                    } else {
                        bw.write(XmlConstants.KEY_ELE_START);
                    }

                    if (!writeExactTemporalKey(bw, key, keyType, keySlot, config)) {
                        writeWrappedContent(key, keyType, config, keyValueIndentation, nextIndentation, serializedObjects, bw, "Map key", keySlot);
                    }
                }

                bw.write(XmlConstants.KEY_ELE_END);
            }

            if (isPrettyFormat) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                bw.write(keyValueIndentation);
            }

            if (value == null || isCircularValue(value, valueType, serializedObjects, config)) {
                bw.write(XmlConstants.VALUE_NULL_ELE);
            } else {
                // A tuple-like value is written as its JSON text (see writeUnwrappedValue), so its own
                // xmlName describes the wrong shape and is not an accepted type-attribute name: the readers
                // reject the parser's own output. Same suppression as the bean-property path above.
                if (writeTypeInfo && !isTupleLike(valueType) && writesNativeType(valueType, valueSlot)) {
                    bw.write(XmlConstants.START_VALUE_ELE_WITH_TYPE);
                    writeSlotType(bw, valueType);
                    bw.write(XmlConstants.CLOSE_ATTR_AND_ELE);
                } else {
                    bw.write(XmlConstants.VALUE_ELE_START);
                }

                writeWrappedContent(value, valueType, config, keyValueIndentation, nextIndentation, serializedObjects, bw, "Map value", valueSlot);
                bw.write(XmlConstants.VALUE_ELE_END);
            }

            if (isPrettyFormat) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                bw.write(entryIndentation);
            }

            bw.write(XmlConstants.ENTRY_ELE_END);
        }

        if (isPrettyFormat) {
            bw.write(IOUtil.LINE_SEPARATOR_UNIX);

            if (indentation != null) {
                bw.write(indentation);
            }
        }

        bw.write(XmlConstants.MAP_ELE_END);
    }

    /**
     * Writes an array to XML, emitting an enclosing array element and an {@code <e>} element for each
     * array element. An object array is indexed directly; a primitive array is read through
     * {@link java.lang.reflect.Array}, which boxes each element.
     *
     * @param obj the array to write (may be a primitive or object array)
     * @param config the serialization configuration
     * @param indentation the current indentation string for pretty printing, or {@code null}
     * @param serializedObjects set of already serialized objects for circular reference detection, or {@code null}
     * @param type the type information for the array
     * @param bw the buffered XML writer
     * @param declared the declared sequence handler for class-based formats, or {@code null} for runtime dispatch
     * @throws ParsingException if an element contains a code unit that cannot be represented in XML 1.0, or a nested value cannot be serialized
     *         (see {@link #write(Object, PropInfo, XmlSerConfig, String, IdentityHashSet, BufferedXmlWriter, boolean)})
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    void writeArray(final Object obj, final XmlSerConfig config, final String indentation, final IdentityHashSet<Object> serializedObjects,
            final Type<Object> type, final BufferedXmlWriter bw, final Type<?> declared) throws ParsingException, IOException {
        writeSequence(obj, config, indentation, serializedObjects, type, bw, declared);
    }

    /**
     * Writes a collection to XML, emitting an enclosing element appropriate to the collection
     * kind (list, set, or generic collection) and an {@code <e>} element for each collection element.
     *
     * @param c the collection to write
     * @param config the serialization configuration
     * @param indentation the current indentation string for pretty printing, or {@code null}
     * @param serializedObjects set of already serialized objects for circular reference detection, or {@code null}
     * @param type the type information for the collection
     * @param bw the buffered XML writer
     * @param declared the declared sequence handler for class-based formats, or {@code null} for runtime dispatch
     * @throws ParsingException if an element contains a code unit that cannot be represented in XML 1.0, or a nested value cannot be serialized
     *         (see {@link #write(Object, PropInfo, XmlSerConfig, String, IdentityHashSet, BufferedXmlWriter, boolean)})
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    void writeCollection(final Collection<?> c, final XmlSerConfig config, final String indentation, final IdentityHashSet<Object> serializedObjects,
            final Type<Object> type, final BufferedXmlWriter bw, final Type<?> declared) throws ParsingException, IOException {
        writeSequence(c, config, indentation, serializedObjects, type, bw, declared);
    }

    private void writeSequence(final Object sequence, final XmlSerConfig config, final String indentation, final IdentityHashSet<Object> serializedObjects,
            final Type<Object> type, final BufferedXmlWriter bw, final Type<?> declared) throws ParsingException, IOException {
        final boolean writeTypeInfo = config.isWriteTypeInfo();
        final Type<?> declaredElement = elementSlot(refinedContentSlots(declared, type, writeTypeInfo));
        final boolean pretty = config.isPrettyFormat();
        if (pretty && indentation != null) {
            bw.write(IOUtil.LINE_SEPARATOR_UNIX);
            bw.write(indentation);
        }

        final String end = writeSequenceStart(bw, type, sequence.getClass().isArray(), writeTypeInfo && writesNativeType(type, declared));
        final String unit = pretty ? config.getIndentation() : null;
        final String eleIndentation = pretty ? (indentation == null ? unit : indentation + unit) : null;
        final String nextIndentation = pretty ? eleIndentation + unit : null;

        if (sequence instanceof Object[] array) {
            for (final Object element : array) {
                writeElement(element, config, eleIndentation, nextIndentation, serializedObjects, bw, "Array element", declaredElement);
            }
        } else if (sequence instanceof Collection<?> collection) {
            for (final Object element : collection) {
                writeElement(element, config, eleIndentation, nextIndentation, serializedObjects, bw, "Collection element", declaredElement);
            }
        } else {
            // Direct primitive-array writes need reflective boxing. Ordinary object arrays use direct indexing.
            final int length = Array.getLength(sequence);
            for (int i = 0; i < length; i++) {
                writeElement(Array.get(sequence, i), config, eleIndentation, nextIndentation, serializedObjects, bw, "Array element", declaredElement);
            }
        }

        if (pretty) {
            bw.write(IOUtil.LINE_SEPARATOR_UNIX);
            if (indentation != null) {
                bw.write(indentation);
            }
        }
        bw.write(end);
    }

    private void writeElement(Object value, final XmlSerConfig config, final String indentation, final String nextIndentation,
            final IdentityHashSet<Object> serializedObjects, final BufferedXmlWriter bw, final String what, Type<?> declared) throws IOException {
        final boolean writeTypeInfo = config.isWriteTypeInfo();
        Type<?> type = slotType(value, declared, writeTypeInfo);
        while (type != null && type.isOptionalOrNullable()) {
            value = unwrapOptional(value);
            declared = optionalPayload(declared);
            type = slotType(value, declared, false);
        }
        value = holderPayload(value, type, serializedObjects, what, null);

        if (indentation != null) {
            bw.write(IOUtil.LINE_SEPARATOR_UNIX);
            bw.write(indentation);
        }

        if (value == null || isCircularValue(value, type, serializedObjects, config)) {
            bw.write(XmlConstants.E_NULL_ELE);
            return;
        }

        if (writeTypeInfo && !isTupleLike(type) && writesNativeType(type, declared)) {
            bw.write(XmlConstants.START_E_ELE_WITH_TYPE);
            writeSlotType(bw, type);
            bw.write(XmlConstants.CLOSE_ATTR_AND_ELE);
        } else {
            bw.write(XmlConstants.E_ELE_START);
        }

        writeWrappedContent(value, type, config, indentation, nextIndentation, serializedObjects, bw, what, declared);
        bw.write(XmlConstants.E_ELE_END);
    }

    private void writeWrappedContent(final Object value, final Type<?> type, final XmlSerConfig config, final String indentation, final String nextIndentation,
            final IdentityHashSet<Object> serializedObjects, final BufferedXmlWriter bw, final String what, final Type<?> declared) throws IOException {
        if (type.isSerializable() && declared != null && (declared.isCollection() || declared.isObjectArray()) && declared.javaType().isInstance(value)) {
            writeEmbeddedJson(bw, compactSequenceType(declared, type, config), value, config, false, serializedObjects);
        } else if (type.isSerializable()) {
            final Type<?> writer = slotWriter(type, declared);
            writeUnwrappedValue(bw, writer == type ? type : scalarPayloadType(writer), value, config, what, null, serializedObjects);
        } else {
            writeNative(value, null, config, nextIndentation, serializedObjects, bw, false, declared, false);
            if (indentation != null) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                bw.write(indentation);
            }
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation uses DOM parsing to deserialize from a pre-parsed node using node class mappings.
     * The target type is determined by looking up the node's name in the nodeTypes map.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlParser parser = new AbacusXmlParserImpl(XmlParserType.DOM);
     *
     * Map<String, Type<?>> nodeTypes = new HashMap<>();
     * nodeTypes.put("product", Type.of(Product.class));
     * nodeTypes.put("service", Type.of(Service.class));
     *
     * Document doc = XmlUtil.createDOMParser().parse(new File("items.xml"));
     *
     * Object item = parser.deserialize(doc.getDocumentElement(), null, nodeTypes);
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the DOM node containing XML data; must not be {@code null}. A {@link org.w3c.dom.Document}
     *        is read as its document element
     * @param config the deserialization configuration (may be {@code null} for default behavior)
     * @param nodeTypes mapping of XML element names to their corresponding types (if {@code null} or empty, a {@link ParsingException} is thrown)
     * @return the deserialized object of type {@code T}
     * @throws IllegalArgumentException if {@code source} is {@code null}
     * @throws ParsingException if no matching type is found in nodeTypes, the XML structure is invalid, or the root
     *         element cannot be read as the mapped type
     */
    @SuppressWarnings("unchecked")
    @Override
    public <T> T deserialize(final Node source, final XmlDeserConfig config, final Map<String, Type<?>> nodeTypes)
            throws IllegalArgumentException, ParsingException {
        N.checkArgNotNull(source, cs.source);

        // Resolved on the element itself: a Document (what DocumentBuilder.parse returns) is named #document and
        // carries no attributes, so the lookup could only fail on it.
        final Node sourceElement = toElementNode(source);
        String nodeName = XmlUtil.getAttribute(sourceElement, XmlConstants.NAME);

        if (Strings.isEmpty(nodeName)) {
            nodeName = localName(sourceElement);
        }

        final Type<?> targetType = N.notEmpty(nodeTypes) ? nodeTypes.get(nodeName) : null;

        if (targetType == null) {
            throw new ParsingException("No target class is specified for xml node: " + nodeName
                    + (nodeName.equals(sourceElement.getNodeName()) ? "" : " (element <" + sourceElement.getNodeName() + ">)"));
        }

        return (T) readByDOMParser(sourceElement, config, targetType);
    }

    @Override
    <T> T readBySAXParser(final InputSource input, final XmlDeserConfig config, final Map<String, Type<?>> nodeTypes, final Type<? extends T> targetType)
            throws SAXException, IOException {
        final SAXParser parser = XmlUtil.createSAXParser();
        try {
            final XmlSAXHandler<T> handler = getXmlSAXHandler(config, nodeTypes, targetType);
            try {
                parser.parse(input, handler);
                return checkRootValue(handler.resultHolder.value(), handler.inputType);
            } finally {
                recycle(handler);
            }
        } finally {
            XmlUtil.recycleSAXParser(parser);
        }
    }

    /**
     * Reads a whole document with the StAX pull parser, starting from the root element the reader is
     * positioned on.
     *
     * @param <T> the type of the target object
     * @param xmlReader the stream reader positioned at the root element
     * @param config the deserialization configuration
     * @param inputType the type to deserialize the root element into
     * @return the deserialized object of type {@code T}
     * @throws ParsingException if the XML does not match the target type
     * @throws XMLStreamException if the underlying stream reader fails
     */
    @Override
    <T> T readByStreamParser(final XMLStreamReader xmlReader, final XmlDeserConfig config, final Type<? extends T> inputType)
            throws ParsingException, XMLStreamException {
        return checkRootValue(readByStreamParser(xmlReader, config, null, null, false, false, false, true, inputType, inputType), inputType);
    }

    // A key named "map", "list", etc. may have a scalar value type override. Use configuredStructuredType
    // so non-scalar overrides apply to Object roots while scalar overrides never clobber container root metadata.
    private static Type<?> rootTargetType(final XmlDeserConfig config, final String nodeName, final Type<?> requested) {
        if (requested != null && requested.javaType() == Object.class) {
            final Type<?> configured = configuredStructuredType(config, nodeName, requested);
            return configured != null ? configured : requested;
        }
        return requested;
    }

    /**
     * Returns the value read for the root element, after checking that it is an instance of the requested type.
     *
     * <p>The kind of the root element decides the shape of the value - an {@code <array>}, {@code <list>} or {@code <map>}
     * root is read as an array, list or map - so a root of another kind than the requested type is rejected here instead of
     * being returned as a value the caller's type cannot hold ({@code deserialize(xml, Alpha.class)} with an
     * {@code <array>} root).</p>
     *
     * @param <T> the requested type
     * @param value the value read for the root element; may be {@code null}
     * @param targetType the requested type; {@code null} skips the check
     * @return {@code value}
     * @throws ParsingException if {@code value} is not an instance of the requested type
     */
    @SuppressWarnings("unchecked")
    private static <T> T checkRootValue(final Object value, final Type<?> targetType) throws ParsingException {
        final Class<?> targetClass = targetType == null ? null : targetType.javaType();

        if (value != null && targetClass != null && !ClassUtil.wrapPrimitive(targetClass).isInstance(value)) {
            throw new ParsingException("The XML root element was read as " + ClassUtil.getCanonicalClassName(value.getClass())
                    + ", which is not the requested type: " + targetType.name());
        }

        return (T) value;
    }

    /**
     * Maximum permitted XML element-nesting depth. Defends against StackOverflowError on hostile input.
     * Equal to {@link #MAX_SERIALIZATION_DEPTH} (and to the JSON parser's limits), so whatever is written can be read back
     * with the StAX reader and a document rejected here could not have been written. The JDK's DOM and SAX parsers also
     * apply their own {@code jdk.xml.maxElementDepth} limit (100 elements by default on JDK 25), which can reject a
     * written document before this limit is reached. The previous 1000 levels was no real guard: a 1000-level
     * list overflowed a 1 MB thread stack before the limit was reached.
     */
    private static final int MAX_XML_NESTING_DEPTH = MAX_SERIALIZATION_DEPTH;

    /** Per-thread XML nesting depth counter. Single-element int[] used as a mutable holder. */
    private static final ThreadLocal<int[]> XML_NESTING_DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    /**
     * Increments the current thread's XML element-nesting depth.
     *
     * @throws ParsingException if the depth would exceed {@code MAX_XML_NESTING_DEPTH}
     */
    private static int[] enterXmlNesting() throws ParsingException {
        final int[] depth = XML_NESTING_DEPTH.get();
        if (++depth[0] > MAX_XML_NESTING_DEPTH) {
            depth[0]--;
            throw new ParsingException("XML nesting depth exceeded " + MAX_XML_NESTING_DEPTH + " (defends against stack-overflow DoS)");
        }
        return depth;
    }

    /**
     * Decrements the current thread's XML element-nesting depth.
     */
    private static void exitXmlNesting(final int[] depth) {
        if (--depth[0] <= 0) {
            depth[0] = 0;
            // The outermost read frame is exiting: the caller frame the cached package was derived from may now
            // leave the stack, so the next top-level read on this thread must walk the stack again.
            CALLER_ROOT_PACKAGE.get()[0] = null;
        }
    }

    // Per-thread memo of the caller root package that getClassByNodeName derives from the call stack. It is only
    // filled while a StAX/DOM read is in progress on the thread (XML_NESTING_DEPTH > 0) and only when the deciding
    // frame lies below every parser frame, and it is cleared by exitXmlNesting when the outermost read returns.
    // Single-element String[] used as a mutable holder.
    private static final ThreadLocal<String[]> CALLER_ROOT_PACKAGE = ThreadLocal.withInitial(() -> new String[1]);

    /**
     * Reads the element the StAX reader is positioned on - and, recursively, its children - into a bean,
     * array, collection, map, or scalar value, guarding the recursion with the XML nesting-depth counter.
     * Once a map key identifies an ignored entry, its value is consumed without type resolution or conversion.
     *
     * @param <T> the type of the target object
     * @param xmlReader the stream reader positioned at the element to read
     * @param config the deserialization configuration
     * @param propType the element/value type declared by the enclosing property, or {@code null}
     * @param propInfo the metadata of the property this element maps to, or {@code null}
     * @param checkedAttr whether the caller has already determined how element names are encoded
     * @param isTagByPropertyName whether the element name is the property name itself rather than a
     *        {@code name} attribute
     * @param ignoreTypeInfo whether a {@code type} attribute on the element should be ignored
     * @param isFirstCall whether this is the root element of the document
     * @param targetType the type to read this element into, or {@code null} to resolve it from the element
     * @param inputType the type originally requested for the document, used to resolve bean classes by node name
     * @return the deserialized value of type {@code T}
     * @throws ParsingException if the nesting depth limit is exceeded, or the XML does not match the target type
     * @throws XMLStreamException if the underlying stream reader fails
     */
    @SuppressFBWarnings("RCN_REDUNDANT_NULLCHECK_OF_NULL_VALUE")
    <T> T readByStreamParser(final XMLStreamReader xmlReader, final XmlDeserConfig config, final Type<?> propType, final PropInfo propInfo,
            final boolean checkedAttr, final boolean isTagByPropertyName, final boolean ignoreTypeInfo, final boolean isFirstCall, final Type<?> targetType,
            final Type<?> inputType) throws ParsingException, XMLStreamException {

        final int[] depth = enterXmlNesting();
        try {
            return readByStreamParserBody(xmlReader, config, propType, propInfo, checkedAttr, isTagByPropertyName, ignoreTypeInfo, isFirstCall, targetType,
                    inputType, null);
        } finally {
            exitXmlNesting(depth);
        }
    }

    /**
     * Performs the actual StAX read dispatch for
     * {@link #readByStreamParser(XMLStreamReader, XmlDeserConfig, Type, PropInfo, boolean, boolean, boolean, boolean, Type, Type)},
     * without the surrounding nesting-depth bookkeeping.
     *
     * @param <T> the type of the target object
     * @param xmlReader the stream reader positioned at the element to read
     * @param config the deserialization configuration
     * @param propType the element/value type declared by the enclosing property, or {@code null}
     * @param propInfo the metadata of the property this element maps to, or {@code null}
     * @param checkedAttr whether the caller has already determined how element names are encoded
     * @param isTagByPropertyName whether the element name is the property name itself
     * @param ignoreTypeInfo whether a {@code type} attribute on the element should be ignored
     * @param isFirstCall whether this is the root element of the document
     * @param targetType the type to read this element into, or {@code null} to resolve it from the element
     * @param inputType the type originally requested for the document
     * @param wrapperMetadata the enclosing value wrapper's already approved construction metadata, or {@code null}
     * @return the deserialized value of type {@code T}
     * @throws ParsingException if the XML does not match the target type
     * @throws XMLStreamException if the underlying stream reader fails
     */
    @SuppressFBWarnings("RCN_REDUNDANT_NULLCHECK_OF_NULL_VALUE")
    @SuppressWarnings({ "null", "unused", "deprecation", "DataFlowIssue" })
    private <T> T readByStreamParserBody(final XMLStreamReader xmlReader, final XmlDeserConfig config, final Type<?> propType, final PropInfo propInfo,
            final boolean checkedAttr, boolean isTagByPropertyName, boolean ignoreTypeInfo, final boolean isFirstCall, Type<?> targetType,
            final Type<?> inputType, final Type<?> wrapperMetadata) throws ParsingException, XMLStreamException {

        final boolean hasPropTypes = config.hasValueTypes();
        final String nodeName;

        if (checkedAttr && (isTagByPropertyName || xmlReader.getAttributeCount() == 0)) {
            nodeName = xmlReader.getLocalName();
        } else {
            final String nameAttr = getAttribute(xmlReader, XmlConstants.NAME);
            nodeName = Strings.isNotEmpty(nameAttr) ? nameAttr : xmlReader.getLocalName();
        }

        if (hasPropTypes) {
            if (isFirstCall) {
                targetType = rootTargetType(config, nodeName, targetType);
            } else {
                final Type<?> configured = configuredStructuredType(config, nodeName, targetType);
                if (configured != null) {
                    targetType = configured;
                }
            }
        }

        final Type<?> declaredTargetType = !isFirstCall && propType != null && propType.isCollection() ? propType : targetType;
        final Type<?> configuredElement = config.getElementType();
        Class<?> targetClass = targetType == null ? null : targetType.javaType();

        // Approval is independent of whether ancestor metadata makes this attribute affect type selection.
        final Type<?> nodeAttributeType = resolvePresentTypeAttribute(getAttribute(xmlReader, XmlConstants.TYPE),
                declaredTargetType != null ? declaredTargetType : inputType);
        // Review 2026-11-28: as the DOM (and SAX) reader, an abstract-component slot (Number[], List<Number>) honours the
        // element's type attribute even under ignoreTypeInfo: the declaration alone cannot read the elements' text.
        if (!(checkedAttr && ignoreTypeInfo) || hasAbstractComponent(declaredTargetType)) {
            if (wrapperMetadata != null && targetType != null) {
                targetClass = getConcreteClass(wrapperMetadata.javaType(), targetClass);
                targetType = resolveItemType(targetType, targetClass, wrapperMetadata);
            }
            targetClass = getConcreteClass(nodeAttributeType == null ? null : nodeAttributeType.javaType(), targetClass);
            if (targetType != null) {
                targetType = resolveItemType(targetType, targetClass, nodeAttributeType);
                if (targetClass == Object.class && (targetType.isMap() || targetType.isCollection() || targetType.isArray())) {
                    // An open Object slot adopted the metadata's container schema (an uninstantiable container as
                    // its open mutable schema); construction follows the adopted class, where getConcreteClass
                    // could only fall back to Object for a class the readers cannot instantiate.
                    targetClass = targetType.javaType();
                }
            }
            // Array metadata must not close an originally open array slot (or nested open Object[] inside a root
            // List<Object[]>/Map<String, Object[]>): configuration types the elements while the declared runtime is kept.
            final Type<?> slotDeclaration = isFirstCall ? declaredTargetType : propType;
            final Type<?> openSlotType = refineSlot(slotDeclaration, targetType, configuredElement).destination();
            if (openSlotType != targetType) {
                targetType = openSlotType;
                targetClass = targetType.javaType();
            }
        }

        if (targetType == null) {
            if (targetClass == null) {
                throw new ParsingException("Unable to determine target type for xml element: " + nodeName);
            }

            targetType = Type.of(targetClass);
        } else if (targetClass == null) {
            targetClass = targetType.javaType();
        } else if (!targetType.javaType().equals(targetClass)) {
            targetType = containerReadType(targetType, targetClass);
        }

        final NodeType nodeType;

        if (nodeName == null) {
            if (targetType.isMap()) {
                nodeType = NodeType.MAP;
            } else if (targetType.isArray()) {
                nodeType = NodeType.ARRAY;
            } else if (targetType.isCollection()) {
                nodeType = NodeType.COLLECTION;
            } else if (targetType.isBean()) {
                nodeType = NodeType.ENTITY;
            } else {
                nodeType = NodeType.PROPERTY;
            }
        } else {
            nodeType = valueNodeType(getNodeType(nodeName, null), nodeName, declaredTargetType);
        }

        if ((nodeType == NodeType.ENTITY || nodeType == NodeType.MAP || nodeType == NodeType.ARRAY || nodeType == NodeType.COLLECTION)
                && Boolean.parseBoolean(getAttribute(xmlReader, XmlConstants.IS_NULL))) {
            skipXmlElement(xmlReader);
            return null;
        }

        switch (nodeType) {
            case ENTITY: {
                if (!targetType.isBean()) {
                    if ((propType != null) && propType.isBean()) {
                        targetType = propType;
                    } else {
                        if (inputType.isBean() && ClassUtil.getSimpleClassName(inputType.javaType()).equalsIgnoreCase(nodeName)) {
                            targetType = inputType;
                        } else {
                            final Class<?> anchorClass = (inputType.isCollection() || inputType.isArray() || inputType.isMap())
                                    ? (propType != null ? propType.javaType() : null)
                                    : inputType.javaType();
                            final Class<?> classByNodeName = findAcceptedDiscoveredBeanClass(nodeName, anchorClass, propType, isFirstCall, inputType, null);

                            // Enforce slot assignability for interfaces, abstract base classes, and containers
                            // so an unrelated discovered bean cannot populate an incompatible slot (while preserving
                            // unwrapped typed collection element beans and DOM/SAX mixed-content handling on scalar properties).
                            if (classByNodeName != null) {
                                targetType = Type.of(classByNodeName);
                            } else if (isOpenBeanSlot(propType, isFirstCall, inputType)) {
                                // No class for the element: an open slot reads the bean-shaped element as a map of its
                                // properties, as the standard readers do, instead of failing on the writer's own untyped output.
                                return (T) readBeanShapedElementAsMap(xmlReader, config, checkedAttr, isTagByPropertyName, ignoreTypeInfo, inputType);
                            }

                            // When discovery fails, targetType keeps its non-bean value so checkBeanType
                            // raises the descriptive ParsingException (not Type.of(null)'s IAE).
                            checkBeanType(targetType.javaType(), nodeName, inputType.javaType());
                        }
                    }

                    targetClass = targetType.javaType();
                }

                // A bean-typed slot used to accept ANY child element as the wrapper and drop its text, so an
                // unwrapped nested bean (<friend><name>b</name></friend>) read back as an empty instance.
                final boolean unknownWrapper = !isFirstCall && propType != null && propType.isBean() && !(hasPropTypes && config.getValueType(nodeName) != null)
                        && !isKnownBeanWrapper(nodeName, propType, targetClass);
                final String slotName = propInfo == null ? null : propInfo.name;

                if (!checkedAttr) {
                    isTagByPropertyName = Strings.isEmpty(getAttribute(xmlReader, XmlConstants.NAME));
                    ignoreTypeInfo = Strings.isEmpty(getAttribute(xmlReader, XmlConstants.TYPE));
                }

                final boolean ignoreUnmatchedProperty = config.isIgnoreUnmatchedProperty();
                final Collection<String> ignoredClassPropNames = config.getIgnoredPropNames(targetClass);
                final BeanInfo beanInfo = ParserUtil.getBeanInfo(targetType.reflectType());
                final Object result = beanInfo.createBeanResult();

                for (int event = xmlReader.next(); xmlReader.hasNext(); event = xmlReader.next()) {
                    if (event == XMLStreamConstants.END_ELEMENT) {
                        return beanInfo.finishBeanResult(result);
                    }
                    if (event != XMLStreamConstants.START_ELEMENT) {
                        // Text directly inside an unknown wrapper indicates an unwrapped bean property.
                        if (unknownWrapper && isTextEvent(event) && !xmlReader.isWhiteSpace()) {
                            throw unexpectedBeanWrapper(nodeName, propType, slotName);
                        }
                        continue;
                    }

                    final String name = isTagByPropertyName ? xmlReader.getLocalName() : getAttribute(xmlReader, XmlConstants.NAME);
                    if (name == null) {
                        throw new ParsingException("Missing '" + XmlConstants.NAME + "' attribute on XML element: " + xmlReader.getLocalName());
                    }

                    final PropInfo member = beanInfo.getPropInfo(name);
                    // Match aliases as well as the literal tag. An ignored subtree is opaque even when it contains
                    // mixed text, nested tags with the same name, or metadata that would otherwise select a codec.
                    final boolean ignored = ignoredClassPropNames != null
                            && (ignoredClassPropNames.contains(name) || member != null && ignoredClassPropNames.contains(member.name));
                    if (ignored || member == null && ignoreUnmatchedProperty) {
                        skipXmlElement(xmlReader);
                        continue;
                    }
                    if (member == null) {
                        throw new ParsingException("Unknown property element: " + name + " for class: " + targetClass);
                    }

                    final Object value = readStreamProperty(xmlReader, config, name, member, hasPropTypes, isTagByPropertyName, ignoreTypeInfo, inputType);
                    if (member.jsonXmlExpose != JsonXmlField.Direction.SERIALIZE_ONLY) {
                        member.setPropValue(result, value);
                    }
                }

                throw new ParsingException("Unknown parser error"); //NOSONAR
            }

            case MAP: {
                if ((targetType == null) || !targetType.isMap()) {
                    if ((propType != null) && propType.isMap()) {
                        targetType = propType;
                    } else {
                        targetType = linkedHashMapType;
                    }

                    targetClass = targetType.javaType();
                }

                final Collection<String> ignoredClassPropNames = config.getIgnoredPropNames(Map.class);
                final Type<?> property = propType != null || propInfo == null ? propType : propInfo.jsonXmlType;
                final Type<?> keyType = mapArgument(property, declaredTargetType, targetType, configuredElement, config, 0);
                final Type<?> valueType = mapArgument(property, declaredTargetType, targetType, configuredElement, config, 1);

                // Immutable* targets are filled through a mutable stand-in and wrapped on return, and an EnumMap needs its
                // key enum, as in JsonParserImpl.readMap: N.newMap would hand back a plain HashMap/TreeMap for all of them.
                final Tuple2<Function<Class<?>, Object>, Function<Object, Object>> creatorAndConverter = mapCreatorAndConverter(targetClass, valueType,
                        scalarOverrides(config));

                final boolean reuseCompactContainer = canReuseCompactContainer(targetClass);
                Map<Object, Object> mResult = reuseCompactContainer ? null : createMap(targetClass, keyType, creatorAndConverter);
                boolean hasMapEntries = false;
                StringBuilder mapText = null;

                for (int event = xmlReader.next(); xmlReader.hasNext(); event = xmlReader.next()) {
                    switch (event) {
                        case XMLStreamConstants.SPACE:
                        case XMLStreamConstants.CDATA:
                        case XMLStreamConstants.CHARACTERS: {
                            // Text directly inside the map element: the compact JSON form when it is the whole content (see
                            // END_ELEMENT); indentation and text next to entries are skipped, as the DOM and SAX readers do.
                            if (hasMapEntries || (mapText == null && xmlReader.isWhiteSpace())) {
                                break;
                            }

                            if (mapText == null) {
                                mapText = new StringBuilder();
                            }
                            mapText.append(xmlReader.getTextCharacters(), xmlReader.getTextStart(), xmlReader.getTextLength());
                            break;
                        }

                        case XMLStreamConstants.START_ELEMENT: {
                            // a map may only contain <entry> wrappers, as the SAX reader already requires
                            if (!XmlConstants.ENTRY.equals(xmlReader.getLocalName())) {
                                throw new ParsingException(MALFORMED_MAP_ENTRY);
                            }

                            // Structural wrappers do not select a value type, but their attributes must obey the same
                            // approval policy as SAX, including entries whose key will subsequently be ignored.
                            resolvePresentTypeAttribute(getAttribute(xmlReader, XmlConstants.TYPE));

                            // move to a key element; text between the entry parts is skipped as the DOM reader does.
                            // The element must be named <key>: read positionally, <key>a</key><key>b</key> would be
                            // silently mis-read as the entry a -> b, which the SAX reader rejects.
                            if (nextElementEvent(xmlReader) != XMLStreamConstants.START_ELEMENT || !XmlConstants.KEY.equals(xmlReader.getLocalName())) {
                                throw new ParsingException(MALFORMED_MAP_ENTRY);
                            }

                            final Type<?> keyAttributeType = resolvePresentTypeAttribute(getAttribute(xmlReader, XmlConstants.TYPE), keyType);

                            // Keep the declared schema separate from runtime construction, as for collection items.
                            // An attribute class that does not fit the declared key type (a primitive name fits its wrapper) is dropped,
                            // as the DOM and SAX readers drop it: taken as is, <key type="String">1</key> put a String key into a Map<Integer, V>.
                            final Type<?> entryKeyType = resolveItemType(keyType, keyAttributeType);
                            final Object key = readWrappedValue(xmlReader, config, entryKeyType, keyType, keyAttributeType, checkedAttr, isTagByPropertyName,
                                    ignoreTypeInfo, inputType, true);

                            // Even an ignored entry must have exactly one value. Skip it before type resolution or conversion.
                            if (nextElementEvent(xmlReader) != XMLStreamConstants.START_ELEMENT || !XmlConstants.VALUE.equals(xmlReader.getLocalName())) {
                                throw new ParsingException(MALFORMED_MAP_ENTRY);
                            }
                            if (ignoredClassPropNames != null && ignoredClassPropNames.contains(key == null ? NULL_STRING : key.toString())) {
                                skipXmlElement(xmlReader);
                                if (nextElementEvent(xmlReader) != XMLStreamConstants.END_ELEMENT) {
                                    throw new ParsingException(MALFORMED_MAP_ENTRY);
                                }
                                break;
                            }

                            final Type<?> valueAttributeType = resolvePresentTypeAttribute(getAttribute(xmlReader, XmlConstants.TYPE), valueType);

                            // a map value written with type info carries its RAW runtime type
                            // (`type="java.util.EnumMap<Object, Object>"`, `type="ImmutableList<Object>"`). Taking it as-is dropped
                            // the key enum of a declared EnumMap<K, V> value ("EnumMap requires an enum key type") and the element
                            // type of a declared ImmutableList<E> value. Keep the declared type arguments, as the DOM reader does,
                            // and drop an attribute class that does not fit the declared value type (a Long in a Map<String, Integer>).
                            Type<?> entryValueType = resolveItemType(valueType, valueAttributeType);

                            Type<?> declaredEntryValueType = valueType;
                            // Named value configuration applies to any key by its text, as on the standard readers and in JSON.
                            if (hasPropTypes && key != null) {
                                // A scalar per-key type on a declared list value names its element type (elementOverride).
                                final Type<?> tmpType = elementOverride(targetClass, valueType, config.getValueType(N.toString(key)));
                                if (tmpType != null) {
                                    entryValueType = tmpType;
                                    declaredEntryValueType = tmpType;

                                    if (tmpType.javaType() == Object.class && valueAttributeType != null) {
                                        // An explicit Object override is an open slot of its own: container metadata is adopted
                                        // as its schema, as the DOM and SAX readers adopt it, so a nested element is read as
                                        // that container (it was read as an open slot: a bean-shaped element became a map
                                        // where the other readers reject it as no item of the container).
                                        final Type<?> adopted = resolveItemType(tmpType, getConcreteClass(valueAttributeType.javaType(), Object.class),
                                                valueAttributeType);

                                        if (adopted.isMap() || adopted.isCollection() || adopted.isArray()) {
                                            entryValueType = adopted;
                                        }
                                    }
                                }
                            }

                            final Object value = readWrappedValue(xmlReader, config, entryValueType, declaredEntryValueType, valueAttributeType, checkedAttr,
                                    isTagByPropertyName, ignoreTypeInfo, inputType, false);

                            // end of entry: a second value element (or anything else) is malformed
                            if (nextElementEvent(xmlReader) != XMLStreamConstants.END_ELEMENT) {
                                throw new ParsingException(MALFORMED_MAP_ENTRY);
                            }

                            if (mResult == null) {
                                mResult = createMap(targetClass, keyType, creatorAndConverter);
                            }
                            mResult.put(key, value);
                            final Class<?> resultClass = mResult.getClass();
                            if (resultClass == HashMap.class || resultClass == LinkedHashMap.class || resultClass == TreeMap.class
                                    || resultClass == EnumMap.class) {
                                // Successful insertion into these exact built-in maps prevents compact-text fallback.
                                // Do not call custom isEmpty() implementations more often or change their insertion hooks.
                                hasMapEntries = true;
                                mapText = null;
                            }

                            break;
                        }

                        case XMLStreamConstants.END_ELEMENT: {
                            if ((mResult == null || mResult.isEmpty()) && mapText != null) {
                                final String compactText = mapText.toString();
                                if (isCompactMapText(compactText)) {
                                    // The same resolved key/value schema applies to compact text and structured entries.
                                    final Type<?> schemaPropType = !isFirstCall && propType != null && propType.isMap() && propType.parameterTypes().size() == 2
                                            && propType.parameterTypes().get(0).equals(keyType) && propType.parameterTypes().get(1).equals(valueType) ? propType
                                                    : null;
                                    return (T) readContainerText(compactText,
                                            compactMapSchema(isFirstCall || schemaPropType == null, schemaPropType, keyType, valueType), targetClass, config);
                                }
                            }
                            if (mResult == null) {
                                mResult = createMap(targetClass, keyType, creatorAndConverter);
                            }
                            return (T) (creatorAndConverter == null ? mResult : creatorAndConverter._2.apply(mResult));
                        }

                        default:
                            // continue;
                    }
                }

                throw new ParsingException("Unknown parser error");
            }

            case ARRAY: {
                boolean untypedArray = false;
                // An untyped <array> whose items the configured element type types gets an array of the configured class
                // (Integer[] for configured Integer items, as the SAX reader builds it): the String[] placeholder cannot hold them.
                boolean configuredUntypedArray = false;

                if ((targetType == null) || !targetType.isArray()) {
                    if ((propType != null) && propType.javaType().isArray()) {
                        targetType = propType;
                    } else {
                        targetType = strArrayType;
                        untypedArray = true;
                    }
                }

                Type<?> eleType;

                if (propType != null && (propType.isArray() || propType.isCollection()) && propType.elementType() != null
                        && !propType.elementType().isObject()) {
                    eleType = refinedItemType(propType.elementType(), targetType, configuredElement);
                    untypedArray = false;
                } else if (propType == null && propInfo != null && propInfo.clazz.isArray() && !Object.class.equals(propInfo.clazz.getComponentType())) {
                    eleType = Type.of(propInfo.clazz.getComponentType());
                } else if (!untypedArray && targetType.elementType() != null && !targetType.elementType().isObject()) {
                    // A declared array component is reified: it beats global element configuration for JSON text
                    // and <e> children alike (unlike a root collection's erased generic component).
                    eleType = targetType.elementType();
                } else {
                    // The configured component types the open elements once, never a configured item's own elements.
                    if (configuredElement != null && !configuredElement.isObject()) {
                        eleType = configuredElement;
                        configuredUntypedArray = untypedArray;
                        untypedArray = false;
                    } else {
                        eleType = targetType.isArray() ? targetType.elementType() : strType;
                    }
                }

                // Runtime metadata never narrows a declared array class: a declared Map[] or Number[] slot is constructed
                // as declared (openArrayDestination) while its items take the refined or configured component
                // (arrayItemType), as on the standard readers. The refined schema arrives as targetType, or is rebuilt
                // from the metadata when the head above already restored the declared array: the value wrapper's, or
                // the <array> element's own (the writer puts the type on both; a trimmed document may keep only one).
                // At the root the requested array is the declared slot.
                final Type<?> declaredSlot = isFirstCall ? declaredTargetType : propType;
                final boolean declaredArray = declaredSlot != null && declaredSlot.isArray() && !untypedArray;
                final Type<?> arrayMetadata = wrapperMetadata != null ? wrapperMetadata
                        : (checkedAttr && ignoreTypeInfo && !hasAbstractComponent(declaredSlot)) ? null : nodeAttributeType;
                final Type<?> refinedArray = declaredArray && targetType == declaredSlot && arrayMetadata != null
                        ? refineDeclaredSchema(declaredSlot, arrayMetadata)
                        : targetType;
                final Type<?> itemOverride = declaredArray ? arrayItemType(declaredSlot, refinedArray, configuredElement) : null;
                if (itemOverride != null) {
                    eleType = itemOverride;
                }
                final Type<?> arrayDestination = declaredArray ? openArrayDestination(declaredSlot, refinedArray, configuredElement) : targetType;

                // Only a text-only element is the compact JSON form. Skip mixed text after the first child without
                // allocating strings for indentation or creating a temporary list for compact input.
                final String text = readLeadingText(xmlReader, true);
                if (xmlReader.getEventType() == XMLStreamConstants.END_ELEMENT && Strings.isNotBlank(text)) {
                    final Type<?> component = declaredArray ? arrayComponentOverride(declaredSlot, refinedArray, configuredElement)
                            : textComponent(eleType, arrayDestination);
                    final Object parsed = readArrayText(text, arrayDestination, component, config);
                    if (parsed == null) {
                        throw new ParsingException("Cannot parse array content: " + text);
                    }
                    return (T) parsed;
                }

                // An untyped array uses String[] for compact text. Its structured items stay open until the class
                // can be inferred. A configured container component needs just one child configuration per array.
                final Type<?> itemSlot = untypedArray ? defaultValueType : eleType;
                final XmlDeserConfig elementConfig = itemConfig(config, declaredSlot, eleType);
                final List<Object> list = Objectory.createList();
                try {
                    while (xmlReader.getEventType() == XMLStreamConstants.START_ELEMENT) {
                        list.add(readWrappedItem(xmlReader, elementConfig, itemSlot, checkedAttr, isTagByPropertyName, ignoreTypeInfo, inputType));
                        nextElementEvent(xmlReader);
                    }
                    checkEndElement(xmlReader.getEventType());
                    return collectionToArray(list,
                            configuredUntypedArray ? configuredArrayType(list, eleType) : untypedArray ? inferArrayType(list) : arrayDestination);
                } finally {
                    Objectory.recycle(list);
                }
            }

            case COLLECTION: {
                if ((targetType == null) || !targetType.isCollection()) {
                    if ((propType != null) && propType.isCollection()) {
                        targetType = propType;
                    } else {
                        targetType = listType;
                    }

                    targetClass = targetType.javaType();
                }

                Type<?> eleType = defaultValueType;

                if (propType != null && propType.parameterTypes().size() == 1 && Collection.class.isAssignableFrom(propType.javaType())
                        && !propType.parameterTypes().get(0).isObject()) {
                    // The container's metadata may name a specialized item (a LinkedMultiValueMap in a declared
                    // List<Map<String, Object>>): child elements construct it as compact text does.
                    eleType = refinedItemType(propType.parameterTypes().get(0), targetType, configuredElement);
                } else if (propType == null && propInfo != null && propInfo.clazz.isArray() && !Object.class.equals(propInfo.clazz.getComponentType())) {
                    eleType = Type.of(propInfo.clazz.getComponentType());
                } else {
                    // The configured component types the open elements once (never a configured item's own elements), and a
                    // requested container element (List<Object[]> at the root) keeps its shape with the configuration inside it.
                    if (applicableElementType(configuredElement, declaredTargetType) != null) {
                        eleType = configuredElement;
                    } else if (targetType.elementType() != null && !targetType.elementType().isObject()) {
                        eleType = targetType.elementType();
                    }
                }

                // Immutable* targets are filled through a mutable stand-in and wrapped on return, as in
                // JsonParserImpl.readCollection: N.newCollection would hand back a plain ArrayList/HashSet/TreeSet.
                final Tuple2<Function<Class<?>, Object>, Function<Object, Object>> creatorAndConverter = collectionCreatorAndConverter(targetClass, true);
                final boolean reuseCompactContainer = canReuseCompactContainer(targetClass);

                // Construct custom collections eagerly to preserve factory and bulk-add hooks. Built-in compact
                // collections use the JSON reader's result directly.
                Collection<Object> result = reuseCompactContainer ? null : newStreamCollection(creatorAndConverter, targetClass);
                String text = readLeadingText(xmlReader, true);
                if (xmlReader.getEventType() == XMLStreamConstants.START_ELEMENT) {
                    if (result == null) {
                        result = newStreamCollection(creatorAndConverter, targetClass);
                    }
                    final XmlDeserConfig elementConfig = itemConfig(config, isFirstCall ? declaredTargetType : propType, eleType);
                    do {
                        result.add(readWrappedItem(xmlReader, elementConfig, eleType, checkedAttr, isTagByPropertyName, ignoreTypeInfo, inputType));
                        if (reuseCompactContainer) {
                            text = null;
                            nextElementEvent(xmlReader);
                        } else {
                            // A custom add may discard the item. Retain the compact fallback and the single
                            // isEmpty query on a trailing text token in that case.
                            text = readLeadingText(xmlReader, true);
                        }
                    } while (xmlReader.getEventType() == XMLStreamConstants.START_ELEMENT);
                }
                checkEndElement(xmlReader.getEventType());

                if (text != null && (result == null || result.isEmpty())) {
                    final Object parsed = parseJsonCollectionText(text, eleType, targetType, targetClass, isFirstCall ? null : declaredTargetType, config);
                    if (parsed != null) {
                        return (T) parsed;
                    }
                }
                if (result == null) {
                    result = newStreamCollection(creatorAndConverter, targetClass);
                }
                return (T) (creatorAndConverter == null ? result : creatorAndConverter._2.apply(result));
            }

            default:
                throw new ParsingException("Unsupported class type: " + targetClass + ". Only object array, collection, map and bean types are supported");
        }
    }

    // Consume the complete property so fragments separated by a comment or processing instruction are decoded
    // together. On return, the next event always belongs to the enclosing bean.
    private Object readStreamProperty(final XMLStreamReader reader, final XmlDeserConfig config, final String name, final PropInfo member,
            final boolean hasPropTypes, final boolean named, final boolean ignoreTypeInfo, final Type<?> inputType) throws XMLStreamException {
        final boolean serializeOnly = member.jsonXmlExpose == JsonXmlField.Direction.SERIALIZE_ONLY;
        final Type<?> attribute = resolvePresentTypeAttribute(getAttribute(reader, XmlConstants.TYPE), member.jsonXmlType);
        final Type<?> configured = hasPropTypes ? config.getValueType(name) : null;
        final Type<?> declared = configured != null ? configured : member.jsonXmlType;
        // A property's JSON/XML type can differ from its Java type. Keep the original declaration beside the
        // metadata-refined schema so metadata cannot close an open Object slot or narrow a declared array.
        Type<?> property = declared;
        if (configured == null && attribute != null && !ignoresTypeAttribute(declared)) {
            property = resolveItemType(declared, getConcreteClass(attribute.javaType(), declared.javaType()), attribute);
        }
        if (isRefinableSlot(property)) {
            property = refineSlot(declared, property, config).destination();
        }
        if (Boolean.parseBoolean(getAttribute(reader, XmlConstants.IS_NULL))) {
            skipXmlElement(reader);
            return null;
        }

        final String text = readLeadingText(reader, false);
        if (reader.getEventType() == XMLStreamConstants.END_ELEMENT) {
            // A codec may legitimately return null. Only an element without text uses the empty token.
            if (text == null && serializeOnly) {
                return null;
            }
            return readStreamPropertyText(member, property, declared, attribute, configured != null, ignoreTypeInfo, text == null ? Strings.EMPTY : text,
                    config);
        }

        if (text != null && !text.isBlank()) {
            if (!serializeOnly) {
                throw new ParsingException("Mixed scalar and nested XML values are not supported");
            }
            // A read-disabled property still decodes plain text, but ignores mixed content in its entirety.
            do {
                skipXmlElement(reader);
            } while (nextElementEvent(reader) == XMLStreamConstants.START_ELEMENT);
            checkEndElement(reader.getEventType());
            return null;
        }

        final Type<?> wrapped = refineObjectWrapper(property, attribute);
        final Type<?> valueType = isRefinableSlot(wrapped) ? refineSlot(declared, wrapped, config).refined() : wrapped;
        final Type<?> nestedType = openArrayDestination(declared, optionalPayload(valueType), config.getElementType());
        final Object value;
        final int[] depth = enterXmlNesting();
        try {
            value = readByStreamParserBody(reader, config, nestedType, member, true, named, ignoreTypeInfo, false, nestedType, inputType, attribute);
        } finally {
            exitXmlNesting(depth);
        }

        // Trailing text is ignored like the DOM and SAX paths. A second child would otherwise be lost.
        if (nextElementEvent(reader) == XMLStreamConstants.START_ELEMENT) {
            throw new ParsingException("Unexpected element <" + reader.getLocalName() + "> after the value of property '" + name + "'");
        }
        if (reader.getEventType() != XMLStreamConstants.END_ELEMENT || !reader.getLocalName().equals(named ? name : XmlConstants.PROPERTY)) {
            throw new ParsingException("Unknown parser error at element: " + reader.getLocalName());
        }
        return nestedType == valueType ? value : wrapOptional(valueType, value);
    }

    private static final String MALFORMED_MAP_ENTRY = "An XML map entry must contain exactly one key element and one value element";

    @SuppressWarnings("unchecked")
    private static Collection<Object> newStreamCollection(final Tuple2<Function<Class<?>, Object>, Function<Object, Object>> creatorAndConverter,
            final Class<?> targetClass) {
        return creatorAndConverter == null ? newReaderCollection(targetClass) : (Collection<Object>) creatorAndConverter._1.apply(targetClass);
    }

    /**
     * Returns the component an array's JSON text converts its elements with when the reader resolved an element type
     * other than the destination's own component, otherwise {@code null} (see {@code readArrayText}).
     *
     * @param eleType the element type the reader resolved, possibly {@code null}
     * @param arrayType the array destination
     * @return the component override, or {@code null}
     */
    private static Type<?> textComponent(final Type<?> eleType, final Type<?> arrayType) {
        return eleType != null && arrayType != null && arrayType.isArray() && !eleType.equals(arrayType.elementType()) ? eleType : null;
    }

    /**
     * Parses collection text directly into the resolved implementation without replacing the effective element schema.
     *
     * @param text the element text
     * @param eleType the effective element type, including declared/configured generic arguments
     * @param targetType the declared parsing schema
     * @param targetClass the validated implementation class
     * @param declaredType the collection schema before metadata refinement, possibly {@code null}
     * @param config the effective deserialization configuration
     * @return the parsed collection, or {@code null} for blank text
     */
    private static Object parseJsonCollectionText(final String text, final Type<?> eleType, final Type<?> targetType, final Class<?> targetClass,
            final Type<?> declaredType, final XmlDeserConfig config) {
        if (Strings.isBlank(text)) {
            return null;
        }
        final Type<?> textElementType = collectionTextElementType(declaredType, targetType, eleType);
        if (targetClass == targetType.javaType() && textElementType.equals(targetType.elementType())) {
            if (textElementType.isObject()) {
                // Open elements use per-key overrides on maps inside the compact JSON.
                return readCompactJson(Strings.strip(text), config, targetType);
            }
            if (textElementType.isString()) {
                return targetType.valueOf(text);
            }
        }
        // Root configuration can override the target component; nested slots keep explicit constraints. The shared reader
        // types the open components nested in the element (List<Object[]> with a configured Long).
        return readCollectionText(text, targetType, targetClass, textElementType, config);
    }

    // Core JDK classes cannot have registered factories, and the fixed converter registry owns its
    // immutable stand-ins. Custom containers retain their original construction and bulk-insertion hooks.
    private static boolean canReuseCompactContainer(final Class<?> targetClass) {
        return targetClass.getModule() == Object.class.getModule() || mapOfCreatorAndConverterForTargetType.containsKey(targetClass);
    }

    /**
     * Creates the destination of a DOM map element: an {@code EnumMap} keyed by its enum, the mutable stand-in of
     * an {@code Immutable*} target, or else the requested class. The single construction rule for both the eager
     * and the deferred construction in the DOM MAP case.
     *
     * @param creatorAndConverter the stand-in creator and converter for the target class, or {@code null}
     * @param targetClass the requested map class
     * @param keyType the resolved key type, which names the enum of an {@code EnumMap}
     * @param attributeClass the resolved implementation from the node's metadata, or {@code null}
     * @return a new, empty map
     * @throws ParsingException if the map class cannot be instantiated
     */
    @SuppressWarnings("unchecked")
    private static Map<Object, Object> newDomMap(final Tuple2<Function<Class<?>, Object>, Function<Object, Object>> creatorAndConverter,
            final Class<?> targetClass, final Type<?> keyType, final Class<?> attributeClass) throws ParsingException {
        return EnumMap.class.isAssignableFrom(targetClass) ? newEnumMap(targetClass, keyType, XmlDeserConfig.class)
                : creatorAndConverter != null ? (Map<Object, Object>) creatorAndConverter._1.apply(targetClass) : newPropInstance(targetClass, attributeClass);
    }

    /**
     * Creates the destination of a DOM collection element: the mutable stand-in of an {@code Immutable*} target,
     * or else the requested class. The single construction rule for the eager and the two deferred constructions
     * in the DOM COLLECTION case.
     *
     * @param creatorAndConverter the stand-in creator and converter for the target class, or {@code null}
     * @param targetClass the requested collection class
     * @param attributeClass the resolved implementation from the node's metadata, or {@code null}
     * @return a new, empty collection
     * @throws ParsingException if the collection class cannot be instantiated
     */
    @SuppressWarnings("unchecked")
    private static Collection<Object> newDomCollection(final Tuple2<Function<Class<?>, Object>, Function<Object, Object>> creatorAndConverter,
            final Class<?> targetClass, final Class<?> attributeClass) throws ParsingException {
        return creatorAndConverter != null ? (Collection<Object>) creatorAndConverter._1.apply(targetClass) : newPropInstance(targetClass, attributeClass);
    }

    /**
     * Returns whether the element a bean-typed slot is read from is a wrapper the serializer emits for that
     * bean (its class name under any naming policy, or the concrete class named by a {@code type} attribute),
     * or names a sibling class resolvable by node name (polymorphic wrappers). Any other wrapper name is still
     * accepted when the element holds child elements (legacy leniency, pinned by the parser tests); it is
     * rejected by the readers when the element holds only text, which is the unwrapped-bean shape
     * ({@code <friend><name>b</name></friend>}) that used to read back as an empty bean.
     *
     * @param nodeName the element name, or the {@code name} attribute when properties are tagged that way
     * @param declaredType the declared bean type of the slot
     * @param concreteClass the class resolved from the element's {@code type} attribute, or the declared class
     * @return {@code true} if the element is a known wrapper for the bean
     */
    private static boolean isKnownBeanWrapper(final String nodeName, final Type<?> declaredType, final Class<?> concreteClass) {
        if (nodeName == null) {
            return true;
        }

        final Class<?> declaredClass = declaredType.javaType();

        if (isBeanWrapperName(nodeName, declaredClass)
                || (concreteClass != null && concreteClass != declaredClass && isBeanWrapperName(nodeName, concreteClass))) {
            return true;
        }

        // Polymorphic wrapper: the element names a subclass of the declared bean. The package scan matches ANY
        // class of that simple name under the root package, so the assignability check is what makes it a wrapper.
        final Class<?> classByNodeName = getClassByNodeName(nodeName, declaredClass);

        if (classByNodeName == null) {
            return false;
        }

        return declaredClass.isAssignableFrom(classByNodeName)
                || findMatchingBeanClassByFilter(nodeName, declaredClass, null, declaredClass::isAssignableFrom) != null;
    }

    /**
     * Builds the exception for a text-only element read where a bean wrapper was expected.
     *
     * @param nodeName the offending element name
     * @param declaredType the declared bean type of the slot
     * @param propName the property being read, for the message; may be {@code null}
     * @return the exception to throw
     */
    private static ParsingException unexpectedBeanWrapper(final String nodeName, final Type<?> declaredType, final String propName) {
        final Class<?> declaredClass = declaredType.javaType();

        return new ParsingException(
                "Expected element <" + String.valueOf(ParserUtil.getBeanInfo(declaredClass).xmlNameTags()[NamingPolicy.CAMEL_CASE.ordinal()].name) + "> for a "
                        + ClassUtil.getSimpleClassName(declaredClass) + " value" + (propName == null ? "" : " of property '" + propName + "'") + " but found <"
                        + nodeName + "> holding text");
    }

    /**
     * Chooses the array type for an {@code <array>} element without a declared array type. The readers use
     * {@code String[]} as the placeholder; elements that are not Strings (beans, nested containers) get an
     * array of their common runtime class (as the readers produced before {@code collectionToArray} started
     * rejecting elements the declared component type cannot hold), or {@code Object[]} when they differ.
     *
     * @param c the collected elements
     * @return the array type to convert {@code c} to
     */
    private static Type<?> inferArrayType(final Collection<?> c) {
        Class<?> cls = null;

        for (final Object e : c) {
            if (e == null) {
                continue;
            }

            if (cls == null) {
                cls = e.getClass();
            } else if (cls != e.getClass()) {
                cls = Object.class;
                break;
            }
        }

        return cls == null || cls == String.class ? strArrayType : Type.of(cls.arrayType());
    }

    /**
     * Chooses the array type for an {@code <array>} element without a declared array type whose items the configured
     * element type typed: an array of the configured class, as the SAX reader builds it. Items that are all Strings or
     * {@code null} keep the {@code String[]} placeholder (the readers' result for them before the configured class was
     * used), and a configured {@code String} infers the class from the items, both as for an unconfigured untyped array.
     *
     * @param c the collected elements
     * @param configuredType the configured element type that typed the elements
     * @return the array type to convert {@code c} to
     */
    private static Type<?> configuredArrayType(final Collection<?> c, final Type<?> configuredType) {
        final Type<?> inferred = inferArrayType(c);

        return inferred == strArrayType || configuredType == strType ? inferred : Type.of(configuredType.javaType().arrayType());
    }

    private static boolean isBeanWrapperName(final String nodeName, final Class<?> beanClass) {
        if (!Beans.isBeanClass(beanClass)) {
            return true;
        }

        final BeanInfo beanInfo = ParserUtil.getBeanInfo(beanClass);

        if (nodeName.equalsIgnoreCase(beanInfo.simpleClassName)) {
            return true;
        }

        for (final ParserUtil.XmlNameTag tag : beanInfo.xmlNameTags()) {
            if (nodeName.length() == tag.name.length && nodeName.equalsIgnoreCase(String.valueOf(tag.name))) {
                return true;
            }
        }

        return false;
    }

    private static Type<?> mapArgument(final Type<?> property, final Type<?> requested, final Type<?> target, final Type<?> configuredElement,
            final XmlDeserConfig config, final int index) {
        final Type<?> declared = mapSlot(property, index);
        if (declared == null || declared.isObject()) {
            return configuredMapArgument(requested, target, config, index);
        }

        final Type<?> refined = mapSlot(target, index);
        if (refined == null || refined == declared) {
            return declared;
        }
        // An open nested container keeps its shape. The configured component types its own items.
        if (configuredElement != null && !configuredElement.isObject() && (declared.isArray() || declared.isCollection())
                && openComponentDepth(declared) >= 0) {
            return declared;
        }
        return refineDeclaredSchema(declared, refined, true);
    }

    /**
     * Reads a collection/array item after approving its metadata once. The same resolved type supplies both
     * item-type selection and Optional/Nullable refinement; neither step reparses the attribute text.
     *
     * @param xmlReader the reader positioned on the item wrapper
     * @param config the effective deserialization configuration
     * @param declaredType the declared item schema
     * @param checkedAttr whether enclosing attribute handling has been determined
     * @param isTagByPropertyName whether tags represent property names
     * @param ignoreTypeInfo whether ordinary enclosing type metadata is ignored
     * @param inputType the enclosing input type
     * @return the decoded item
     * @throws XMLStreamException if advancing the XML reader fails
     * @throws ParsingException if the element carries a nonblank {@code type} attribute that is not allowed
     */
    private Object readWrappedItem(final XMLStreamReader xmlReader, final XmlDeserConfig config, final Type<?> declaredType, final boolean checkedAttr,
            final boolean isTagByPropertyName, final boolean ignoreTypeInfo, final Type<?> inputType) throws XMLStreamException, ParsingException {
        // Approval is required even for null items and incompatible metadata, before any declared-type fallback.
        final Type<?> attributeType = resolvePresentTypeAttribute(getAttribute(xmlReader, XmlConstants.TYPE), declaredType);
        final Type<?> itemType = resolveItemType(declaredType, attributeType);
        return readWrappedValue(xmlReader, config, itemType, declaredType, attributeType, checkedAttr, isTagByPropertyName, ignoreTypeInfo, inputType, false);
    }

    /**
     * Selects an item type from a node's already approved metadata: the item, key and value readers read and
     * approve a node's {@code type} attribute once and pass the result here and to the text / nested value readers
     * (each of which used to resolve the same attribute again).
     *
     * @param declaredType the declared item schema
     * @param attributeType the node's approved metadata, or {@code null}
     * @return the effective item type
     */
    private static Type<?> resolveItemType(final Type<?> declaredType, final Type<?> attributeType) {
        return resolveItemType(declaredType,
                getConcreteClass(attributeType == null ? null : ClassUtil.wrapPrimitive(attributeType.javaType()), declaredType.javaType()), attributeType);
    }

    /**
     * Selects an item type from already approved metadata while preserving declared generic constraints.
     * A declared container can use compatible metadata arguments even when the resolved implementation is a mutable fallback.
     *
     * @param declaredType the declared item schema
     * @param concreteClass the compatible, usable implementation class
     * @param attributeType the approved item metadata, or {@code null}
     * @return the effective item type
     */
    private static Type<?> resolveItemType(final Type<?> declaredType, final Class<?> concreteClass, final Type<?> attributeType) {
        if (attributeType != null && (declaredType.isMap() || declaredType.isCollection() || declaredType.isArray() || declaredType.isOptionalOrNullable()
                || declaredType.isObject())) {
            // Construction may reject an immutable class while its compatible key/value/element schema remains useful.
            // An open Object declaration adopts the metadata, an uninstantiable container as an open mutable schema.
            return refineDeclaredSchema(declaredType, attributeType);
        }
        final Type<?> result = attributeType != null && (attributeType.javaType() == concreteClass
                || attributeType.javaType().isPrimitive() && ClassUtil.wrap(attributeType.javaType()) == concreteClass) ? attributeType : declaredType;
        return retainDeclaredParameters(declaredType, result);
    }

    /**
     * Keeps the declared container schema when metadata selects a compatible concrete class.
     *
     * <p>{@code Type.of(Class)} is raw, so building the type from the concrete class alone
     * dropped the key enum of a declared {@code EnumMap<K, V>} ("EnumMap requires an enum key type") and the element
     * type of a declared {@code ImmutableList<E>} at the SAX property/key/value sites; the DOM reader applies this
     * rule already. The construction class is carried separately to the nested reader.</p>
     *
     * @param declaredType the declared property, key or value type
     * @param concreteClass the class resolved through {@code getConcreteClass}, i.e. the declared class when the
     *        attribute is absent, incompatible or names an uninstantiable container
     * @return the declared type for the same class or a constrained container schema, otherwise the concrete type
     */
    private static Type<?> keepDeclaredType(final Type<?> declaredType, final Class<?> concreteClass) {
        return concreteClass == declaredType.javaType() ? declaredType : containerReadType(declaredType, concreteClass);
    }

    /**
     * Reads a bean property's scalar text with the type the DOM reader reads it with, so that the three readers agree. An
     * {@code Object} property (or one declared as an interface the Object handler reads) adopts the approved scalar class its
     * type attribute names while type information is honoured and no value type is configured for the property
     * ({@code <open type="Long">5</open>} reads as {@code Long 5}: the class {@code getConcreteClass} selects for the open slot,
     * as {@link #keepDeclaredType} keeps it in the DOM property loop); a primitive name does not fit an Object slot and keeps the
     * declared type. Every other property keeps its own codec, and a formatted property always reads through its format. A
     * value type configured for the property types its text as on the DOM reader, which reads it through
     * {@code readValueText} with the configured type: the configuration wins over a scalar attribute, an {@code Object}
     * configuration keeps scalar text and adopts container metadata. An attribute naming the declared class itself, whose
     * codec cannot read text at all ({@code type="Number"} on a {@code Number} property, the writer's own output), is the
     * {@link ParsingException} of {@code valueOfAdoptedText}, as on the DOM and standard readers. Container metadata on an
     * unconfigured property never reaches this reader: the callers route container-typed text to {@code readValueText}.
     *
     * @param propInfo the bean property
     * @param configuredType the value type configured for the property, or {@code null}
     * @param attributeType the property element's approved metadata, or {@code null}
     * @param adoptable whether metadata may type the property: type information honoured and no configured value type
     * @param text the property text
     * @param config the deserialization configuration
     * @return the decoded value
     */
    private static Object readPropertyText(final PropInfo propInfo, final Type<?> configuredType, final Type<?> attributeType, final boolean adoptable,
            final String text, final XmlDeserConfig config) {
        if (propInfo.hasFormat) {
            return propInfo.readPropValue(text);
        }

        if (configuredType != null) {
            return readValueText(refineObjectWrapper(configuredType, attributeType), configuredType, attributeType, text, config);
        }

        if (attributeType != null && adoptable && propInfo.jsonXmlType.isObject()) {
            final Type<?> adopted = keepDeclaredType(propInfo.jsonXmlType, getConcreteClass(attributeType.javaType(), propInfo.jsonXmlType.javaType()));

            if (adopted != propInfo.jsonXmlType) {
                return valueOfAdoptedText(adopted, attributeType, text);
            }
        }

        // PropInfo.readPropValue without a format is jsonXmlType.valueOf(text).
        return valueOfAdoptedText(propInfo.jsonXmlType, attributeType, text);
    }

    /**
     * The value of a bean property's text on the StAX reader: the text of an element that holds text, or the empty text of an
     * element without content. The same routing as the DOM reader's {@code readValueText(Node, ...)}: a container, array or
     * Optional/Nullable schema (declared, configured or adopted from metadata) reads through {@code readValueText}, anything
     * else through {@link #readPropertyText}.
     *
     * @param propInfo the bean property
     * @param propType the property's schema after configuration and metadata
     * @param declaredSlotType the property's declared or configured type before metadata refinement
     * @param attributeType the property element's approved metadata, or {@code null}
     * @param propConfigured whether a value type is configured for the property ({@code propType} is then that type)
     * @param ignoreTypeInfo whether type information is ignored for the document
     * @param text the property text, empty for an element without content
     * @param config the deserialization configuration
     * @return the decoded value
     */
    private static Object readStreamPropertyText(final PropInfo propInfo, final Type<?> propType, final Type<?> declaredSlotType, final Type<?> attributeType,
            final boolean propConfigured, final boolean ignoreTypeInfo, final String text, final XmlDeserConfig config) {
        return propInfo.hasFormat || !(propType.isMap() || propType.isCollection() || propType.isArray() || propType.isOptionalOrNullable())
                ? readPropertyText(propInfo, propConfigured ? propType : null, attributeType, !ignoreTypeInfo && !propConfigured, text, config)
                : readValueText(refineObjectWrapper(propType, attributeType), declaredSlotType, attributeType, text, config);
    }

    /**
     * Retains declared generic arguments without attaching them to a potentially different subclass layout.
     *
     * @param declaredType the declared or configured schema
     * @param result the compatible type selected from approved metadata
     * @return the declared container schema with Object slots refined, otherwise the metadata type
     */
    private static Type<?> retainDeclaredParameters(final Type<?> declaredType, final Type<?> result) {
        if (result == declaredType) {
            return declaredType;
        }
        if (declaredType.isMap() || declaredType.isCollection() || declaredType.isArray() || declaredType.isOptionalOrNullable()) {
            return refineDeclaredSchema(declaredType, result);
        }
        final List<Type<?>> parameters = declaredType.parameterTypes();
        for (int i = 0, size = parameters.size(); i < size; i++) {
            if (!parameters.get(i).isObject()) {
                // A subtype may bind, reorder or fix its base class's variables. Keep the original parsing schema;
                // the readers carry the compatible runtime class separately instead of transplanting argument text.
                return declaredType;
            }
        }
        return result;
    }

    /**
     * Reads an entry key/value or item wrapper, leaving the reader on its end element.
     * Text is retained until the following event distinguishes a scalar from an indented child.
     * Callers must approve the current wrapper's metadata before invoking this method, including for null values
     * and configured types. Reusing that result avoids another attribute parse for every scalar item.
     *
     * @param xmlReader the reader positioned on the value wrapper
     * @param config the effective deserialization configuration
     * @param valueType the selected declared/configured value type
     * @param declaredValueType the original value schema before metadata refinement
     * @param attributeType the current wrapper's approved metadata, or {@code null}
     * @param checkedAttr whether enclosing attribute handling has been determined
     * @param isTagByPropertyName whether tags represent property names
     * @param ignoreTypeInfo whether ordinary enclosing type metadata is ignored
     * @param inputType the enclosing input type
     * @param mapKey whether to preserve XML calendar fractions finer than nanoseconds for this key
     * @return the decoded value
     * @throws XMLStreamException if advancing the XML reader fails
     * @throws ParsingException if a value wrapper mixes scalar and nested values, has an unexpected closing element, or ends prematurely
     */
    private Object readWrappedValue(final XMLStreamReader xmlReader, final XmlDeserConfig config, Type<?> valueType, final Type<?> declaredValueType,
            final Type<?> attributeType, final boolean checkedAttr, final boolean isTagByPropertyName, final boolean ignoreTypeInfo, final Type<?> inputType,
            final boolean mapKey) throws XMLStreamException, ParsingException {
        valueType = refineObjectWrapper(valueType, attributeType);
        // Keep a declared array's runtime class while the refined schema types its items. Scalar slots
        // need neither a collection component nor map arguments.
        if (isRefinableSlot(valueType)) {
            valueType = withSlotMapTypes(declaredValueType, withSlotComponent(declaredValueType, valueType, config.getElementType()), config);
        }
        if (Boolean.parseBoolean(getAttribute(xmlReader, XmlConstants.IS_NULL))) {
            skipXmlElement(xmlReader);
            return null;
        }

        final String text = readLeadingText(xmlReader, false);
        if (xmlReader.getEventType() == XMLStreamConstants.END_ELEMENT) {
            final String content = text == null ? Strings.EMPTY : text;
            return mapKey ? readKeyText(valueType, declaredValueType, attributeType, content, config)
                    : readValueText(valueType, declaredValueType, attributeType, content, config);
        }
        if (text != null && !text.isBlank()) {
            throw new ParsingException("Mixed scalar and nested XML values are not supported");
        }

        // See wrapOptional: a nested value of an Optional/Nullable slot is read with the wrapper's element type.
        final Type<?> nestedType = optionalPayload(valueType);
        // Refinement must not turn an originally open element slot into an explicit constraint that defeats configuration.
        final Type<?> declaredNestedType = optionalPayload(declaredValueType);
        final Type<?> childType = declaredNestedType.isCollection() || declaredNestedType.isMap() || declaredNestedType.isArray() ? declaredNestedType
                : nestedType;
        // A String slot cannot hold a nested element: the wrapper's container metadata types it as in an open slot, as the
        // SAX and DOM readers type it (<value type="List<Integer>"><list>.. in a Map<String, String> read String items
        // here). Bean metadata does not open the slot on any reader, and the slot itself (childType) still decides bean
        // discovery.
        final Type<?> nestedTarget = nestedType.isString() && attributeType != null
                && (attributeType.isMap() || attributeType.isCollection() || attributeType.isArray()) ? objType : nestedType;
        final Object value;
        final int[] depth = enterXmlNesting();
        try {
            value = readByStreamParserBody(xmlReader, config, childType, null, checkedAttr, isTagByPropertyName, ignoreTypeInfo, false, nestedTarget, inputType,
                    attributeType);
        } finally {
            exitXmlNesting(depth);
        }
        if (nextStructuralEvent(xmlReader) != XMLStreamConstants.END_ELEMENT) {
            throw new ParsingException("Expected the end of an XML value wrapper");
        }
        return nestedType == valueType ? value : wrapOptional(valueType, value);
    }

    private static Object readKeyText(final Type<?> type, final Type<?> declared, final Type<?> metadata, final String text, final XmlDeserConfig config) {
        if (text != null && text.length() > 30) {
            final Type<?> handler = calendarKeyHandler(type);
            if (handler != null) {
                final Object key = extendedCalendarKey(type, handler, text);
                if (key != null) {
                    return key;
                }
            }
        }
        return readValueText(type, declared, metadata, text, config);
    }

    /**
     * Reads container text using its declared schema and runtime construction class, then reapplies any wrapper.
     * An open Object slot adopts container metadata as its schema (an uninstantiable container as an open mutable
     * schema) instead of falling back to a plain String, and keeps global element configuration ahead of the
     * component the metadata supplied.
     *
     * @param valueType the selected declared or configured value type
     * @param declaredSlot the value schema before metadata refinement, possibly a wrapper
     * @param metadata the approved runtime metadata, or {@code null}
     * @param text the scalar or JSON-form container content
     * @param config the deserialization configuration: its element type fills open components, and its value types
     *        reach compact container text
     * @return the decoded value
     */
    private static Object readValueText(final Type<?> valueType, final Type<?> declaredSlot, final Type<?> metadata, final String text,
            final XmlDeserConfig config) {
        final Type<?> payload = optionalPayload(valueType);
        // DOM/SAX text slots may reach this reader before nested-element type selection runs.
        // Even without a local attribute, the payload can carry refined metadata from its parent.
        final Type<?> schema = payload.isMap() || payload.isCollection() || payload.isArray() || payload.isObject() ? refineDeclaredSchema(payload, metadata)
                : payload;
        if (schema.isMap() || schema.isCollection() || schema.isArray()) {
            // The global map types fill a declared map slot's open arguments ahead of the metadata's (the construction
            // then falls back from a list-valued implementation that cannot hold the configured values), and JSON text
            // of an array value keeps its declared runtime class: an originally open slot lets global element
            // configuration type the elements (an Object[] of Long, never a Long[]), and array metadata must not close
            // that open slot's destination either. refineSlot decides both.
            final Type<?> configuredElementType = schema.isArray() ? config.getElementType() : null;
            final SlotSchema slotSchema = refineSlot(declaredSlot, schema, config);
            final Type<?> effective = slotSchema.refined();
            final Object value = schema.isArray()
                    ? readArrayText(text, slotSchema.destination(), arrayComponentOverride(declaredSlot, effective, configuredElementType), config)
                    : readContainerText(text, effective, getConcreteClass(metadata == null ? null : metadata.javaType(), effective.javaType()), config);
            return payload == valueType ? value : wrapOptional(valueType, value);
        }
        return valueOfAdoptedText(valueType, metadata, text);
    }

    /**
     * Reads a whole DOM subtree, starting from the given root node.
     *
     * @param <T> the type of the target object
     * @param node the root element node to read; a {@link Document} is read as its document element
     * @param config the deserialization configuration; may be {@code null} for defaults
     * @param targetType the type to deserialize the root node into
     * @return the deserialized object of type {@code T}
     * @throws ParsingException if the XML does not match the target type
     */
    @Override
    <T> T readByDOMParser(final Node node, final XmlDeserConfig config, final Type<? extends T> targetType) throws ParsingException {
        return checkRootValue(readByDOMParser(toElementNode(node), check(config), null, false, false, false, true, targetType), targetType);
    }

    /**
     * Reads the given DOM element - and, recursively, its children - into a bean, array, collection, map,
     * or scalar value, guarding the recursion with the XML nesting-depth counter.
     *
     * @param <T> the type of the target object
     * @param node the element node to read; {@code null} is returned for any non-element node
     * @param config the deserialization configuration
     * @param propType the element/value type declared by the enclosing property, or {@code null}
     * @param checkedAttr whether the caller has already determined how element names are encoded
     * @param isTagByPropertyName whether the element name is the property name itself rather than a
     *        {@code name} attribute
     * @param ignoreTypeInfo whether a {@code type} attribute on the element should be ignored
     * @param isFirstCall whether this is the root element of the document
     * @param inputType the type originally requested for the document, used to resolve bean classes by node name
     * @return the deserialized value of type {@code T}
     * @throws ParsingException if the nesting depth limit is exceeded, or the XML does not match the target type
     */
    <T> T readByDOMParser(final Node node, final XmlDeserConfig config, Type<?> propType, boolean checkedAttr, boolean isTagByPropertyName,
            boolean ignoreTypeInfo, final boolean isFirstCall, final Type<T> inputType) throws ParsingException {
        final int[] depth = enterXmlNesting();
        try {
            return readByDOMParserBody(node, config, propType, checkedAttr, isTagByPropertyName, ignoreTypeInfo, isFirstCall, inputType, null);
        } finally {
            exitXmlNesting(depth);
        }
    }

    /**
     * Performs the actual DOM read dispatch for
     * {@link #readByDOMParser(Node, XmlDeserConfig, Type, boolean, boolean, boolean, boolean, Type)},
     * without the surrounding nesting-depth bookkeeping.
     *
     * @param <T> the type of the target object
     * @param node the element node to read; {@code null} is returned for any non-element node
     * @param config the deserialization configuration
     * @param propType the element/value type declared by the enclosing property, or {@code null}
     * @param checkedAttr whether the caller has already determined how element names are encoded
     * @param isTagByPropertyName whether the element name is the property name itself
     * @param ignoreTypeInfo whether a {@code type} attribute on the element should be ignored
     * @param isFirstCall whether this is the root element of the document
     * @param inputType the type originally requested for the document
     * @param wrapperMetadata the enclosing value wrapper's already approved construction metadata, or {@code null}
     * @return the deserialized value of type {@code T}
     * @throws ParsingException if the XML does not match the target type
     */
    @SuppressWarnings("deprecation")
    private <T> T readByDOMParserBody(final Node node, final XmlDeserConfig config, Type<?> propType, boolean checkedAttr, boolean isTagByPropertyName,
            boolean ignoreTypeInfo, final boolean isFirstCall, final Type<T> inputType, final Type<?> wrapperMetadata) throws ParsingException {
        if (node.getNodeType() != Node.ELEMENT_NODE) {
            return null;
        }

        final boolean hasPropTypes = config.hasValueTypes();

        String nodeName = checkedAttr ? (isTagByPropertyName ? localName(node) : XmlUtil.getAttribute(node, XmlConstants.NAME))
                : XmlUtil.getAttribute(node, XmlConstants.NAME);
        nodeName = Strings.isEmpty(nodeName) ? localName(node) : nodeName;

        Type<?> targetType = isFirstCall && hasPropTypes ? rootTargetType(config, nodeName, inputType) : inputType;
        // Check before the null-root shortcut and reuse the result when type refinement is enabled.
        final Type<?> nodeAttributeType = resolvePresentTypeAttribute(XmlUtil.getAttribute(node, XmlConstants.TYPE),
                isFirstCall || propType == null ? targetType : propType);
        if (isFirstCall && Boolean.parseBoolean(XmlUtil.getAttribute(node, XmlConstants.IS_NULL))) {
            return null;
        }
        final Class<?> attributeClass = nodeAttributeType == null ? null : nodeAttributeType.javaType();
        Class<?> targetClass = null;
        // Set when an open Object slot (root or nested) adopted container metadata as its schema below.
        boolean objectSlotAdopted = false;

        if (isFirstCall) {
            targetClass = targetType.javaType();
            propType = null; // The root has no enclosing property. Its configured component applies to its children.
        } else {
            if (propType == null || propType.isString() || propType.isObject()) {
                // Match StAX: ignore scalar setValueType overrides on the five structural container tags.
                targetType = hasPropTypes ? configuredStructuredType(config, nodeName, propType) : null;
            } else {
                targetType = propType;
            }

            if ((targetType == null || targetType.isObject()) && !(checkedAttr && ignoreTypeInfo)) {
                // A String slot is open for a nested element (see above), so wrapper metadata types it as in an Object slot, as
                // the StAX and SAX readers type it: a map under map metadata kept String values here, unlike a list.
                Type<?> payloadType = targetType != null ? targetType : propType == null || propType.isString() ? objType : propType;
                if (wrapperMetadata != null) {
                    payloadType = resolveItemType(payloadType, getConcreteClass(wrapperMetadata.javaType(), payloadType.javaType()), wrapperMetadata);
                }
                payloadType = resolveItemType(payloadType, getConcreteClass(attributeClass, payloadType.javaType()), nodeAttributeType);
                if (payloadType.isMap() || payloadType.isCollection() || payloadType.isArray()) {
                    // An open Object slot adopted the metadata's container schema; the declaration remembered
                    // below stays Object, so global element configuration still overrides the adopted component.
                    objectSlotAdopted = true;
                    targetType = payloadType;
                }
            }

            if (targetType == null || targetType.isString() || targetType.isObject()) {
                targetType = listType;
            }

            targetClass = targetType == null ? null : targetType.javaType();
        }

        final Type<?> declaredTargetType = objectSlotAdopted ? objType : targetType;
        final Type<?> configuredElement = config.getElementType();
        if (!(checkedAttr && ignoreTypeInfo) || hasAbstractComponent(declaredTargetType)) {
            if (wrapperMetadata != null) {
                targetClass = getConcreteClass(wrapperMetadata.javaType(), targetClass);
                targetType = resolveItemType(targetType, targetClass, wrapperMetadata);
            }
            targetClass = getConcreteClass(attributeClass, targetClass);
            targetType = resolveItemType(targetType, targetClass, nodeAttributeType);
            if (targetClass == Object.class && (targetType.isMap() || targetType.isCollection() || targetType.isArray())) {
                // An open Object slot adopted the metadata's container schema at the root (an uninstantiable
                // container as its open mutable schema); construction follows the adopted class.
                targetClass = targetType.javaType();
            }
            // Array metadata must not close an originally open array slot (or nested open Object[] inside a root
            // List<Object[]>/Map<String, Object[]>): configuration types the elements while the declared runtime is kept.
            final Type<?> openSlotType = refineSlot(declaredTargetType, targetType, configuredElement).destination();
            if (openSlotType != targetType) {
                targetType = openSlotType;
                targetClass = targetType.javaType();
            }
        }

        if (targetType == null) {
            if (targetClass == null) {
                throw new ParsingException("Unable to determine target type for xml node: " + nodeName);
            }

            targetType = Type.of(targetClass);
        } else if (targetClass == null) {
            targetClass = targetType.javaType();
        } else if (!targetType.javaType().equals(targetClass)) {
            targetType = containerReadType(targetType, targetClass);
        }

        final NodeType nodeType = valueNodeType(getNodeType(nodeName, null), nodeName, declaredTargetType);

        if ((nodeType == NodeType.ENTITY || nodeType == NodeType.MAP || nodeType == NodeType.ARRAY || nodeType == NodeType.COLLECTION)
                && Boolean.parseBoolean(XmlUtil.getAttribute(node, XmlConstants.IS_NULL))) {
            return null;
        }

        switch (nodeType) {
            case ENTITY: {
                if (!targetType.isBean()) {
                    if ((propType != null) && propType.isBean()) {
                        targetType = propType;
                    } else if (!isFirstCall && nodeAttributeType != null && !(checkedAttr && ignoreTypeInfo)
                            && (propType == null || propType.javaType().isAssignableFrom(attributeClass)) && nodeAttributeType.isBean()) {
                        // A bean held in an Object property names its class in its type attribute, which the StAX reader uses.
                        // Keep nodeAttributeType directly so generic type parameters (e.g. Box<Integer>) are not erased.
                        targetType = nodeAttributeType;
                    } else {
                        if (inputType.isBean() && ClassUtil.getSimpleClassName(inputType.javaType()).equalsIgnoreCase(nodeName)) {
                            targetType = inputType;
                        } else {
                            final Class<?> anchorClass = (inputType.isCollection() || inputType.isArray() || inputType.isMap())
                                    ? (propType != null ? propType.javaType() : null)
                                    : inputType.javaType();
                            final Class<?> classByNodeName = findAcceptedDiscoveredBeanClass(nodeName, anchorClass, propType, isFirstCall, inputType, null);

                            // Enforce slot assignability for interfaces, abstract base classes, and containers
                            // so an unrelated discovered bean cannot populate an incompatible slot (while preserving
                            // unwrapped typed collection element beans and DOM/SAX mixed-content handling on scalar properties).
                            if (classByNodeName != null) {
                                targetType = Type.of(classByNodeName);
                            } else if (isOpenBeanSlot(propType, isFirstCall, inputType)) {
                                // No class for the element: an open slot reads the bean-shaped element as a map of its
                                // properties, as the standard readers do, instead of failing on the writer's own untyped output.
                                return (T) readBeanShapedNodeAsMap(node, config, checkedAttr, isTagByPropertyName, ignoreTypeInfo, inputType);
                            }

                            // When discovery fails, targetType keeps its non-bean value so checkBeanType
                            // raises the descriptive ParsingException (not Type.of(null)'s IAE).
                            checkBeanType(targetType.javaType(), nodeName, inputType.javaType());
                        }
                    }

                    targetClass = targetType.javaType();
                }

                if (!isFirstCall && propType != null && propType.isBean() && !(hasPropTypes && config.getValueType(nodeName) != null)
                        && !isKnownBeanWrapper(nodeName, propType, targetClass) && XmlUtil.isTextElement(node)
                        && Strings.isNotBlank(XmlUtil.getTextContent(node))) {
                    // Same guard as the StAX reader: a text-only element that is no wrapper for the bean is the
                    // unwrapped-bean shape, which used to read back as an empty instance.
                    throw unexpectedBeanWrapper(nodeName, propType, null);
                }

                if (!checkedAttr) {
                    isTagByPropertyName = Strings.isEmpty(XmlUtil.getAttribute(node, XmlConstants.NAME));
                    ignoreTypeInfo = Strings.isEmpty(XmlUtil.getAttribute(node, XmlConstants.TYPE));
                    checkedAttr = true;
                }

                final boolean ignoreUnmatchedProperty = config.isIgnoreUnmatchedProperty();
                final Collection<String> ignoredClassPropNames = config.getIgnoredPropNames(targetClass);
                final BeanInfo beanInfo = ParserUtil.getBeanInfo(targetType.reflectType());
                final Object result = beanInfo.createBeanResult();

                // Sibling links rather than getChildNodes().item(i): on the JDK DOM an item(i) pass over a child list that the
                // caller (or a second read) also passes releases its NodeList cache twice, leaving the caller's document with a
                // cyclic cache pool on which every later interleaved child-list traversal is quadratic (see XmlUtil.isTextElement).
                for (Node propNode = node.getFirstChild(); propNode != null; propNode = propNode.getNextSibling()) {
                    if (propNode.getNodeType() != Node.ELEMENT_NODE) {
                        continue;
                    }

                    final String propName = isTagByPropertyName ? localName(propNode) : XmlUtil.getAttribute(propNode, XmlConstants.NAME); //NOSONAR

                    if (propName == null) {
                        throw new ParsingException("Missing '" + XmlConstants.NAME + "' attribute on XML element: " + propNode.getNodeName());
                    }

                    final PropInfo propInfo = beanInfo.getPropInfo(propName);

                    // Test the resolved property name too: getPropInfo also matches case and snake-case variants.
                    if (ignoredClassPropNames != null
                            && (ignoredClassPropNames.contains(propName) || (propInfo != null && ignoredClassPropNames.contains(propInfo.name)))) {
                        continue;
                    }

                    if (propInfo == null) {
                        if (ignoreUnmatchedProperty) {
                            continue;
                        } else {
                            throw new ParsingException("Unknown property element: " + propName + " for class: " + ClassUtil.getCanonicalClassName(targetClass));
                        }
                    }

                    // Check the property wrapper before scalar/configured-type shortcuts on the DOM path. The approved
                    // metadata is reused below (getConcreteClass) and by the text / nested value readers, each of which
                    // used to read and resolve the attribute again.
                    final Type<?> propAttributeType = resolvePresentTypeAttribute(XmlUtil.getAttribute(propNode, XmlConstants.TYPE), propInfo.jsonXmlType);
                    propType = hasPropTypes ? config.getValueType(propName) : null;

                    if (propType == null) {
                        // A serializable property ignores its type attribute, except an array or collection of an abstract
                        // scalar (Number[]), whose metadata names the component the elements are read with.
                        if (ignoresTypeAttribute(propInfo.jsonXmlType) || (ignoreTypeInfo && !hasAbstractComponent(propInfo.jsonXmlType))) {
                            propType = propInfo.jsonXmlType;
                        } else {
                            // Keep the declared type (with its type arguments) when the type attribute names the declared class
                            // itself: Type.of(Class) is raw, and a raw EnumMap<K, V> property would lose the key enum it needs.
                            final Class<?> concreteClass = getConcreteClass(propAttributeType == null ? null : propAttributeType.javaType(),
                                    propInfo.jsonXmlType.javaType());

                            propType = hasAbstractComponent(propInfo.jsonXmlType) ? resolveItemType(propInfo.jsonXmlType, concreteClass, propAttributeType)
                                    : keepDeclaredType(propInfo.jsonXmlType, concreteClass);
                        }

                        // Array metadata must not close an originally open array slot: configuration types the
                        // elements while the property's own declared runtime (Object[]) is constructed.
                        propType = openArrayDestination(propInfo.jsonXmlType, propType, config.getElementType());
                    }

                    final Object propValue;
                    if (XmlUtil.isTextElement(propNode)) {
                        propValue = readValueText(propNode, propType, propInfo, propName, config, propAttributeType);
                    } else {
                        //noinspection ConstantValue
                        propValue = readNestedValue(propNode, config, propType, checkedAttr, isTagByPropertyName, ignoreTypeInfo, inputType, propAttributeType);
                    }

                    if (propInfo.jsonXmlExpose != JsonXmlField.Direction.SERIALIZE_ONLY) {
                        propInfo.setPropValue(result, propValue);
                    }
                }

                return beanInfo.finishBeanResult(result);
            }

            case MAP: {
                if ((targetType == null) || !targetType.isMap()) {
                    if ((propType != null) && propType.isMap()) {
                        targetType = propType;
                    } else {
                        targetType = linkedHashMapType;
                    }

                    targetClass = targetType.javaType();
                }

                final Collection<String> ignoredClassPropNames = config.getIgnoredPropNames(Map.class);
                final Type<?> keyType = mapArgument(propType, declaredTargetType, targetType, configuredElement, config, 0);
                final Type<?> valueType = mapArgument(propType, declaredTargetType, targetType, configuredElement, config, 1);

                // Same creation as the StAX reader above: Immutable* via a mutable stand-in, EnumMap keyed by its enum.
                final Tuple2<Function<Class<?>, Object>, Function<Object, Object>> creatorAndConverter = mapCreatorAndConverter(targetClass, valueType,
                        scalarOverrides(config));

                Map<Object, Object> mResult = canReuseCompactContainer(targetClass) ? null
                        : newDomMap(creatorAndConverter, targetClass, keyType, attributeClass);

                if (XmlUtil.isTextElement(node)) {
                    final String compactText = XmlUtil.getTextContent(node);
                    if (isCompactMapText(compactText)) {
                        // The compact reader already constructs the requested implementation and applies its converter.
                        final Type<?> schemaPropType = !isFirstCall && propType != null && propType.isMap() && propType.parameterTypes().size() == 2
                                && propType.parameterTypes().get(0).equals(keyType) && propType.parameterTypes().get(1).equals(valueType) ? propType : null;
                        return (T) readContainerText(compactText, compactMapSchema(isFirstCall || schemaPropType == null, schemaPropType, keyType, valueType),
                                targetClass, config);
                    }
                }

                if (mResult == null) {
                    mResult = newDomMap(creatorAndConverter, targetClass, keyType, attributeClass);
                }

                // Sibling links, not NodeList.item(i), for the JDK DOM cache-pool reason given in the ENTITY branch.
                for (Node entryNode = node.getFirstChild(); entryNode != null; entryNode = entryNode.getNextSibling()) {
                    if (entryNode.getNodeType() != Node.ELEMENT_NODE) {
                        continue;
                    }

                    // a map may only contain <entry> wrappers, as the SAX reader already requires
                    if (!XmlConstants.ENTRY.equals(localName(entryNode))) {
                        throw new ParsingException(MALFORMED_MAP_ENTRY);
                    }

                    // Match SAX/StAX: an entry's type does not select its value type, but still requires approval.
                    resolvePresentTypeAttribute(XmlUtil.getAttribute(entryNode, XmlConstants.TYPE));

                    Node propKeyNode = null;
                    Node propValueNode = null;

                    for (Node childNode = entryNode.getFirstChild(); childNode != null; childNode = childNode.getNextSibling()) {
                        if (childNode.getNodeType() != Node.ELEMENT_NODE) {
                            continue;
                        }

                        if (propKeyNode == null) {
                            propKeyNode = childNode;
                        } else if (propValueNode == null) {
                            propValueNode = childNode;
                        } else {
                            throw new ParsingException(MALFORMED_MAP_ENTRY);
                        }
                    }

                    if (propKeyNode == null || propValueNode == null) {
                        throw new ParsingException(MALFORMED_MAP_ENTRY);
                    }

                    // the two child elements must actually be <key> then <value>: taken positionally,
                    // <key>a</key><key>b</key> and <value>1</value><key>k</key> would be silently mis-read
                    if (!XmlConstants.KEY.equals(localName(propKeyNode)) || !XmlConstants.VALUE.equals(localName(propValueNode))) {
                        throw new ParsingException(MALFORMED_MAP_ENTRY);
                    }

                    // The key wrapper's type attribute is read and approved once per entry and reused by the open-key fallback
                    // and the text / nested readers below (each used to resolve it again). Approval is required even when
                    // type info is ignored: every path below resolved the attribute before reading the key.
                    final Type<?> keyMetadata = resolvePresentTypeAttribute(XmlUtil.getAttribute(propKeyNode, XmlConstants.TYPE), keyType);
                    Class<?> propKeyClass = getConcreteClass(keyMetadata == null ? null : ClassUtil.wrapPrimitive(keyMetadata.javaType()), keyType.javaType());

                    // A text key of an open slot is read as a String; a nested key keeps the Object key type as an open slot, as a
                    // nested value does. A key whose attribute names a concrete class (a bean) is read with that class, as a value
                    // is on every backend (the nested reader used to receive the declared Object type and read the bean as a map).
                    final boolean objectKey = propKeyClass == Object.class;

                    if (objectKey) {
                        propKeyClass = String.class;
                    }

                    Type<?> propKeyType = keepDeclaredType(keyType, propKeyClass);

                    if (propKeyClass == String.class && keyType.javaType() == Object.class) {
                        // getConcreteClass fell back to Object because the attribute names an uninstantiable
                        // container (List.of(..)/Set.of(..)/Map.of(..)): an open Object KEY still adopts its
                        // arguments as an open mutable schema, as the value side does, before the String fallback.
                        final Type<?> adoptedKey = withSlotComponent(keyType, resolveItemType(keyType, keyMetadata), configuredElement);
                        if (adoptedKey.isMap() || adoptedKey.isCollection() || adoptedKey.isArray()) {
                            propKeyType = adoptedKey;
                        }
                    }

                    final Object propKey;
                    if (XmlUtil.isTextElement(propKeyNode)) {
                        if (Boolean.parseBoolean(getDomAttribute(propKeyNode, XmlConstants.IS_NULL))) {
                            propKey = null;
                        } else {
                            propKey = readKeyText(refineObjectWrapper(propKeyType, keyMetadata), propKeyType, keyMetadata, XmlUtil.getTextContent(propKeyNode),
                                    config);
                        }
                    } else {
                        // An open key that adopted container metadata (an uninstantiable container as its open mutable schema) is
                        // read with that schema, as an open value is and as the StAX and SAX readers read it: a nested element
                        // that is no item of the container is rejected (it was read through the open Object key as a map).
                        final boolean adoptedContainerKey = propKeyType.isMap() || propKeyType.isCollection() || propKeyType.isArray();
                        propKey = readNestedValue(propKeyNode, config, objectKey && !adoptedContainerKey ? keyType : propKeyType, checkedAttr,
                                isTagByPropertyName, ignoreTypeInfo, inputType, keyMetadata);
                    }

                    // NULL_STRING, not a bare null: contains(null) throws NPE on a Set.of(..) - see writeMap.
                    if (ignoredClassPropNames != null && ignoredClassPropNames.contains(propKey == null ? NULL_STRING : propKey.toString())) {
                        continue;
                    }

                    // Named value configuration applies to any key by its text, as on the standard readers and in JSON.
                    // A scalar per-key type on a declared list value names its element type (elementOverride).
                    Type<?> propValueType = hasPropTypes && propKey != null ? elementOverride(targetClass, valueType, config.getValueType(N.toString(propKey)))
                            : null;
                    // The configured type is the entry's declaration: a configured String[] is constructed, not the map's Integer[].
                    final Type<?> configuredValueType = propValueType;
                    // An explicit Object override reads the value as an open slot of its own: the map's value schema no
                    // longer applies to it, as on the StAX and SAX readers and in compact text.
                    final boolean explicitObjectOverride = propValueType != null && propValueType.javaType() == Object.class;
                    // The value wrapper's type attribute is read and approved once per entry and reused by the open-value
                    // fallback and the text / nested readers below (each used to resolve it again). Approval is required even
                    // for a configured value type or ignored type info: every path below resolved the attribute before reading.
                    final Type<?> valueMetadata = resolvePresentTypeAttribute(XmlUtil.getAttribute(propValueNode, XmlConstants.TYPE),
                            propValueType != null ? propValueType : valueType);

                    Class<?> propValueClass;
                    if (propValueType == null) {
                        propValueClass = getConcreteClass(valueMetadata == null ? null : ClassUtil.wrapPrimitive(valueMetadata.javaType()),
                                valueType.javaType());
                    } else {
                        propValueClass = propValueType.javaType();
                    }

                    // A text value is read as a String; a nested element keeps the Object value type, so that a bean in it is read
                    // through its type attribute (the nested reader only accepts an attribute class that fits the slot).
                    boolean objectValue = propValueClass == Object.class;

                    if (objectValue) {
                        propValueClass = String.class;
                    }

                    // A configured value type is kept whole, as the StAX and SAX readers keep it: Type.of(its class) is raw,
                    // so a configured List<Integer> value read back as a list of Strings.
                    propValueType = propValueType != null && propValueType.javaType() == propValueClass ? propValueType
                            : keepDeclaredType(valueType, propValueClass);
                    // Array metadata must not close an originally open array slot: configuration types the elements
                    // while the slot's own declared runtime (Object[]) is constructed.
                    propValueType = openArrayDestination(configuredValueType != null ? configuredValueType : valueType, propValueType, configuredElement);

                    if (objectValue) {
                        // getConcreteClass fell back to Object because the attribute names an uninstantiable
                        // container (List.of(..)/Set.of(..)/Map.of(..)): the open Object slot still adopts its
                        // arguments as an open mutable schema, with global element configuration ahead of them.
                        final Type<?> openSlot = explicitObjectOverride ? objType : valueType;
                        final Type<?> adopted = withSlotComponent(openSlot, resolveItemType(openSlot, valueMetadata), configuredElement);
                        if (adopted.isMap() || adopted.isCollection() || adopted.isArray()) {
                            propValueType = adopted;
                            objectValue = false;
                        }
                    }

                    final Object propValue;
                    if (XmlUtil.isTextElement(propValueNode)) {
                        propValue = readValueText(propValueNode, propValueType, null, XmlConstants.VALUE, config, valueMetadata);
                    } else {
                        Type<?> nestedSlot = objectValue ? objType : propValueType;

                        if (objectValue && explicitObjectOverride && valueMetadata != null && valueMetadata.isBean()) {
                            // An explicit Object override is an open slot of its own: a nested element carrying an approved bean
                            // class is read as that bean, as the StAX and SAX readers read it (an unconfigured open slot adopts
                            // the class through getConcreteClass above; text under the override stays a String either way).
                            nestedSlot = valueMetadata;
                        }

                        propValue = readNestedValue(propValueNode, config, nestedSlot, checkedAttr, isTagByPropertyName, ignoreTypeInfo, inputType,
                                valueMetadata);
                    }

                    mResult.put(propKey, propValue);
                }

                return (T) (creatorAndConverter == null ? mResult : creatorAndConverter._2.apply(mResult));
            }

            case ARRAY: { //NOSONAR
                boolean untypedArray = false;
                // An untyped <array> whose items the configured element type types gets an array of the configured class
                // (Integer[] for configured Integer items, as the SAX reader builds it): the String[] placeholder cannot hold them.
                boolean configuredUntypedArray = false;

                if ((targetType == null) || !targetType.isArray()) {
                    if ((propType != null) && propType.isArray()) {
                        targetType = propType;
                    } else {
                        targetType = strArrayType;
                        untypedArray = true;
                    }
                }

                Type<?> eleType;

                if (propType != null && (propType.isArray() || propType.isCollection()) && propType.elementType() != null
                        && !propType.elementType().isObject()) {
                    // The array's metadata may name a specialized item: child elements construct it as compact text does.
                    eleType = refinedItemType(propType.elementType(), targetType, configuredElement);
                    untypedArray = false;
                } else if (!untypedArray && targetType.elementType() != null && !targetType.elementType().isObject()) {
                    // A declared array component is reified: it beats global element configuration, as on the StAX reader.
                    eleType = targetType.elementType();
                } else {
                    // The configured component types the open elements once, never a configured item's own elements.
                    if (configuredElement != null && !configuredElement.isObject()) {
                        eleType = configuredElement;
                        configuredUntypedArray = untypedArray;
                        untypedArray = false;
                    } else {
                        eleType = targetType.isArray() ? targetType.elementType() : objType;
                    }
                }

                // Runtime metadata never narrows a declared array class: a declared Map[] or Number[] slot is constructed
                // as declared (openArrayDestination) while its items take the refined or configured component
                // (arrayItemType), as on the standard readers. The refined schema arrives as targetType, or is rebuilt
                // from the metadata when the head above already restored the declared array: the value wrapper's, or
                // the <array> element's own (the writer puts the type on both; a trimmed document may keep only one).
                // At the root the requested array is the declared slot.
                final Type<?> declaredSlot = isFirstCall ? declaredTargetType : propType;
                final boolean declaredArray = declaredSlot != null && declaredSlot.isArray() && !untypedArray;
                final Type<?> arrayMetadata = wrapperMetadata != null ? wrapperMetadata
                        : (checkedAttr && ignoreTypeInfo && !hasAbstractComponent(declaredSlot)) ? null : nodeAttributeType;
                final Type<?> refinedArray = declaredArray && targetType == declaredSlot && arrayMetadata != null
                        ? refineDeclaredSchema(declaredSlot, arrayMetadata)
                        : targetType;
                final Type<?> itemOverride = declaredArray ? arrayItemType(declaredSlot, refinedArray, configuredElement) : null;
                if (itemOverride != null) {
                    eleType = itemOverride;
                }
                final Type<?> arrayDestination = declaredArray ? openArrayDestination(declaredSlot, refinedArray, configuredElement) : targetType;

                if (XmlUtil.isTextElement(node)) {
                    final String st = XmlUtil.getTextContent(node);

                    // Whitespace-only content is the pretty-printed empty array; Type.valueOf(blank) would answer null.
                    if (Strings.isBlank(st)) {
                        // A typed array keeps its DECLARED component: configuration types the elements, never the
                        // reified array type (an Object[] stays Object[0]), matching the SAX placeholder rule.
                        return N.newArray(untypedArray ? eleType.javaType() : arrayDestination.javaType().getComponentType(), 0);
                    } else {
                        // The JSON form must use the same configured component as individual item elements.
                        // The shared array reader: the configured component reaches the open elements nested in the items
                        // (Object[][] with a configured Long), as on the standard readers.
                        final Object parsed = readArrayText(st, arrayDestination,
                                declaredArray ? arrayComponentOverride(declaredSlot, refinedArray, configuredElement)
                                        : textComponent(eleType, arrayDestination),
                                config);

                        if (parsed == null) {
                            throw new ParsingException("Cannot parse array content: " + st);
                        }

                        return (T) parsed;
                    }
                } else {
                    final List<Object> c = Objectory.createList();

                    try {
                        readDomItems(node, c, untypedArray ? defaultValueType : eleType, itemConfig(config, declaredSlot, eleType), checkedAttr,
                                isTagByPropertyName, ignoreTypeInfo, inputType);

                        return collectionToArray(c,
                                configuredUntypedArray ? configuredArrayType(c, eleType) : untypedArray ? inferArrayType(c) : arrayDestination);
                    } finally {
                        Objectory.recycle(c);
                    }
                }
            }

            case COLLECTION: {
                if ((targetType == null) || !targetType.isCollection()) {
                    if ((propType != null) && propType.isCollection()) {
                        targetType = propType;
                    } else {
                        targetType = listType;
                    }

                    targetClass = targetType.javaType();
                }

                Type<?> eleType = null;

                if (propType != null && (propType.isCollection() || propType.isArray()) && !propType.elementType().isObject()) {
                    // The container's metadata may name a specialized item (a LinkedMultiValueMap in a declared
                    // List<Map<String, Object>>): child elements construct it as compact text does.
                    eleType = refinedItemType(propType.elementType(), targetType, configuredElement);
                } else {
                    // The configured component types the open elements once (never a configured item's own elements), and a
                    // requested container element (List<Object[]> at the root) keeps its shape with the configuration inside it.
                    if (applicableElementType(configuredElement, declaredTargetType) != null) {
                        eleType = configuredElement;
                    } else {
                        // An Object or interface element type (List<SomeInterface>) is an Object slot, as on the StAX and SAX
                        // readers: an item's type attribute names its class.
                        eleType = targetType.elementType() == null || targetType.elementType().isObject() ? objType : targetType.elementType();
                    }
                }

                final Type<?> declaredSlot = isFirstCall ? declaredTargetType : propType;

                // Same creation as the StAX reader above: Immutable* targets via a mutable stand-in, wrapped on return.
                final Tuple2<Function<Class<?>, Object>, Function<Object, Object>> creatorAndConverter = collectionCreatorAndConverter(targetClass, true);
                final boolean reuseCompactContainer = canReuseCompactContainer(targetClass);
                Collection<Object> result = reuseCompactContainer ? null : newDomCollection(creatorAndConverter, targetClass, attributeClass);

                if (XmlUtil.isTextElement(node)) {
                    // JSON text form <list>[1, 2, 3]</list>, as the StAX reader accepts it; blank text is an empty collection.
                    final Object parsed = parseJsonCollectionText(XmlUtil.getTextContent(node), eleType, targetType, targetClass,
                            isFirstCall ? null : declaredTargetType, config);

                    if (parsed != null) {
                        if (reuseCompactContainer) {
                            return (T) parsed;
                        }
                        result.addAll((Collection<Object>) parsed);
                    }

                    if (result == null) {
                        result = newDomCollection(creatorAndConverter, targetClass, attributeClass);
                    }
                    return (T) (creatorAndConverter == null ? result : creatorAndConverter._2.apply(result));
                }

                if (result == null) {
                    result = newDomCollection(creatorAndConverter, targetClass, attributeClass);
                }

                readDomItems(node, result, eleType, itemConfig(config, declaredSlot, eleType), checkedAttr, isTagByPropertyName, ignoreTypeInfo, inputType);

                return (T) (creatorAndConverter == null ? result : creatorAndConverter._2.apply(result));
            }

            default:
                throw new ParsingException("Unsupported class type: " + ClassUtil.getCanonicalClassName(targetClass)
                        + ". Only object array, collection, map and bean types are supported");
        }
    }

    // Array and collection wrappers both use one approved type attribute per item. A plain Object item reads
    // text as String, while a structured item retains the slot's original container schema for its children.
    private void readDomItems(final Node node, final Collection<Object> result, final Type<?> slot, final XmlDeserConfig config, final boolean checkedAttr,
            final boolean named, final boolean ignoreTypeInfo, final Type<?> inputType) {
        final Type<?> declared = optionalPayload(slot);
        final boolean keepContainer = declared.isCollection() || declared.isMap() || declared.isArray();
        final Type<?> component = config.getElementType();
        for (Node item = node.getFirstChild(); item != null; item = item.getNextSibling()) {
            if (item.getNodeType() != Node.ELEMENT_NODE) {
                continue;
            }

            final Type<?> metadata = resolvePresentTypeAttribute(getDomAttribute(item, XmlConstants.TYPE), slot);
            final Type<?> type = openArrayDestination(slot, resolveItemType(slot, metadata), component);
            if (XmlUtil.isTextElement(item)) {
                result.add(readValueText(item, type.isObject() ? strType : type, slot, null, XmlConstants.E, config, metadata));
            } else {
                result.add(readNestedValue(item, config, keepContainer ? slot : type, checkedAttr, named, ignoreTypeInfo, inputType, metadata));
            }
        }
    }

    /**
     * Reads the single child element of a property, key, value or item wrapper node whose {@code type} attribute
     * the caller has already read and approved: the callers resolve it once to select the slot's type and pass the
     * approved {@code metadata} down here so it is not resolved again.
     *
     * @param wrapperNode the enclosing property, key, value or item node
     * @param config the deserialization configuration
     * @param valueType the declared or configured slot schema
     * @param checkedAttr whether enclosing attribute handling has been determined
     * @param isTagByPropertyName whether tags represent property names
     * @param ignoreTypeInfo whether ordinary enclosing type metadata is ignored
     * @param inputType the type originally requested for the document
     * @param metadata the wrapper's approved type attribute, or {@code null} when it is absent or blank
     * @return {@code null} for a null-marked wrapper, otherwise the decoded value with any declared Optional/Nullable reapplied
     * @throws ParsingException if a wrapper without a null marker does not contain exactly one child
     */
    private Object readNestedValue(final Node wrapperNode, final XmlDeserConfig config, Type<?> valueType, final boolean checkedAttr,
            final boolean isTagByPropertyName, final boolean ignoreTypeInfo, final Type<?> inputType, final Type<?> metadata) throws ParsingException {
        if (Boolean.parseBoolean(getDomAttribute(wrapperNode, XmlConstants.IS_NULL))) {
            return null;
        }
        final Type<?> declaredNestedType = optionalPayload(valueType);
        // Preserve the open wrapper payload while applying configuration, before metadata looks like a declaration.
        valueType = withSlotMapTypes(valueType, withSlotComponent(valueType, refineObjectWrapper(valueType, metadata), config.getElementType()), config);
        final Type<?> nestedType = optionalPayload(valueType);
        final Object value;
        final int[] depth = enterXmlNesting();
        try {
            // The child resolves the wrapper metadata itself. Retain the original container schema for configuration precedence.
            final Type<?> childType = declaredNestedType.isCollection() || declaredNestedType.isMap() || declaredNestedType.isArray() ? declaredNestedType
                    : nestedType;
            value = readByDOMParserBody(checkOneNode(wrapperNode), config, childType, checkedAttr, isTagByPropertyName, ignoreTypeInfo, false, inputType,
                    metadata);
        } finally {
            exitXmlNesting(depth);
        }

        return nestedType == valueType ? value : wrapOptional(valueType, value);
    }

    /**
     * Reads the text content of a property, key, value or item node whose {@code type} attribute the caller has
     * already read and approved: the callers resolve it once to select the slot's type and pass the approved
     * {@code metadata} down here and on to {@code getPropValue}, avoiding repeated attribute resolution on
     * null-marked or formatted nodes.
     *
     * @param node the property, key, value or item node
     * @param valueType the selected parsing schema
     * @param propInfo optional bean property metadata
     * @param propName the property name for conversion diagnostics
     * @param config the effective deserialization configuration
     * @param metadata the node's approved type attribute, or {@code null} when it is absent or blank
     * @return the decoded value
     * @throws ParsingException if the text cannot be read into the slot
     */
    private Object readValueText(final Node node, final Type<?> valueType, final PropInfo propInfo, final String propName, final XmlDeserConfig config,
            final Type<?> metadata) throws ParsingException {
        return readValueText(node, valueType, valueType, propInfo, propName, config, metadata);
    }

    private Object readValueText(final Node node, Type<?> valueType, final Type<?> declaredSlot, final PropInfo propInfo, final String propName,
            final XmlDeserConfig config, final Type<?> metadata) throws ParsingException {
        valueType = refineObjectWrapper(valueType, metadata);
        final Type<?> payload = optionalPayload(valueType);
        // Arrays included: an attribute-less Object[] text slot must reach the slot-component rule in readValueText,
        // not fall to valueOf with its raw Object component (which read the JSON numbers as Strings).
        if ((metadata != null || payload.isMap() || payload.isCollection() || payload.isArray())
                && !Boolean.parseBoolean(getDomAttribute(node, XmlConstants.IS_NULL)) && (propInfo == null || !propInfo.hasFormat)) {
            return readValueText(valueType, declaredSlot, metadata, XmlUtil.getTextContent(node), config);
        }
        return getPropValue(propName, valueType, propInfo, node, metadata);
    }

    /**
     * Marks a bean-shaped element on the SAX stack, distinct from an ordinary {@code <map>} with key/value
     * wrappers. Keeping this marker outside the result lets us pass the plain map to its parent without
     * rebuilding all of its entries when the element closes.
     */
    private static final class BeanShapedMap {
        private final Map<String, Object> properties = new LinkedHashMap<>();
    }

    /**
     * Whether an element whose name resolves to no bean class fills an open slot, where it is read as a map of its
     * properties: the slot is undeclared or {@code Object}, or another general object type that a map can be assigned
     * to (such as {@code Serializable} or {@code Cloneable}), and the element is not the root of a document requested
     * as a bean (whose mismatch is reported). An interface or abstract bean type a map cannot be assigned to is not an
     * open slot, so an unknown element there is reported instead of being stored as a map.
     *
     * @param slotType the slot's declared type, or {@code null}
     * @param isFirstCall whether the element is the document root
     * @param inputType the requested root type
     * @return whether the element is read as a map
     */
    private static boolean isOpenBeanSlot(final Type<?> slotType, final boolean isFirstCall, final Type<?> inputType) {
        // Bug fix: `javaType() == Object.class` alone turned `Serializable`/`Cloneable`-typed slots, which read such an
        // element as a map before, into a ParsingException. Keep the map-assignable ones open while user interfaces and
        // abstract classes (to which a map could never be assigned) stay closed.
        return (slotType == null || slotType.javaType() == Object.class || (slotType.isObject() && slotType.javaType().isAssignableFrom(LinkedHashMap.class)))
                && !(isFirstCall && inputType.isBean());
    }

    /**
     * Reads a bean-shaped element that has no bean class ({@code <account><name>n</name><age>3</age></account>} in an
     * open slot) as a map of its properties, the way the standard readers read such an element: each property's text
     * or nested value under its name, typed by configuration or by its own approved type attribute. The reader must be
     * positioned on the element's start and is left on its end.
     *
     * @param xmlReader the reader
     * @param config the effective deserialization configuration
     * @param checkedAttr whether an enclosing element already decided the use of name and type attributes
     * @param isTagByPropertyName whether elements are named after their properties
     * @param ignoreTypeInfo whether ordinary type attributes are ignored; a compatible {@code type} attribute on a slot whose
     *        declared type is abstract (or has an abstract component, such as {@code Number[]} or {@code List<Number>}) is still honoured
     * @param inputType the requested root type
     * @return the map of properties
     * @throws XMLStreamException if advancing the reader fails
     * @throws ParsingException if a property cannot be read
     */
    private Map<String, Object> readBeanShapedElementAsMap(final XMLStreamReader xmlReader, final XmlDeserConfig config, boolean checkedAttr,
            boolean isTagByPropertyName, boolean ignoreTypeInfo, final Type<?> inputType) throws XMLStreamException, ParsingException {
        if (!checkedAttr) {
            isTagByPropertyName = Strings.isEmpty(getAttribute(xmlReader, XmlConstants.NAME));
            ignoreTypeInfo = Strings.isEmpty(getAttribute(xmlReader, XmlConstants.TYPE));
            checkedAttr = true;
        }

        final boolean hasPropTypes = config.hasValueTypes();
        final Collection<String> ignored = config.getIgnoredPropNames(Map.class);
        final String elementName = xmlReader.getLocalName();
        final Map<String, Object> map = new LinkedHashMap<>();

        while (xmlReader.hasNext()) {
            final int event = xmlReader.next();

            if (isTextEvent(event) && map.isEmpty() && !xmlReader.isWhiteSpace()) {
                // Text instead of properties: the element is no bean-shaped element, so its unknown name is reported as before.
                throw noBeanClassFound(elementName, inputType);
            } else if (event == XMLStreamConstants.START_ELEMENT) {
                final String name = isTagByPropertyName ? xmlReader.getLocalName() : getAttribute(xmlReader, XmlConstants.NAME);

                if (name == null) {
                    throw new ParsingException("Missing '" + XmlConstants.NAME + "' attribute on XML element: " + xmlReader.getLocalName());
                }
                if (ignored != null && ignored.contains(name)) {
                    skipXmlElement(xmlReader);
                    continue;
                }

                // Approved even when type information is ignored, as for a bean's property.
                final Type<?> attributeType = resolvePresentTypeAttribute(getAttribute(xmlReader, XmlConstants.TYPE));
                final Type<?> effectiveMeta = ignoreTypeInfo ? null : attributeType;
                final Type<?> configured = hasPropTypes ? config.getValueType(name) : null;
                final Type<?> declaredSlot = configured != null ? configured : defaultValueType;
                final Type<?> valueType = configured != null ? configured
                        : (effectiveMeta != null ? refineDeclaredSchema(defaultValueType, effectiveMeta) : defaultValueType);

                map.put(name, readWrappedValue(xmlReader, config, valueType, declaredSlot, effectiveMeta, checkedAttr, isTagByPropertyName, ignoreTypeInfo,
                        inputType, false));
            } else if (event == XMLStreamConstants.END_ELEMENT) {
                return map;
            }
            // text between properties is ignored, as inside a bean
        }

        throw new ParsingException("Unexpected end of XML stream inside element: " + elementName);
    }

    /**
     * DOM counterpart of {@link #readBeanShapedElementAsMap}.
     *
     * @param node the bean-shaped element
     * @param config the effective deserialization configuration
     * @param checkedAttr whether an enclosing element already decided the use of name and type attributes
     * @param isTagByPropertyName whether elements are named after their properties
     * @param ignoreTypeInfo whether ordinary type attributes are ignored; a compatible {@code type} attribute on a slot whose
     *        declared type is abstract (or has an abstract component, such as {@code Number[]} or {@code List<Number>}) is still honoured
     * @param inputType the requested root type
     * @return the map of properties
     * @throws ParsingException if a property cannot be read
     */
    private Map<String, Object> readBeanShapedNodeAsMap(final Node node, final XmlDeserConfig config, boolean checkedAttr, boolean isTagByPropertyName,
            boolean ignoreTypeInfo, final Type<?> inputType) throws ParsingException {
        if (!checkedAttr) {
            isTagByPropertyName = Strings.isEmpty(getDomAttribute(node, XmlConstants.NAME));
            ignoreTypeInfo = Strings.isEmpty(getDomAttribute(node, XmlConstants.TYPE));
            checkedAttr = true;
        }

        if (XmlUtil.isTextElement(node) && Strings.isNotBlank(XmlUtil.getTextContent(node))) {
            // Text instead of properties: the element is no bean-shaped element, so its unknown name is reported as before.
            throw noBeanClassFound(localName(node), inputType);
        }

        final boolean hasPropTypes = config.hasValueTypes();
        final Collection<String> ignored = config.getIgnoredPropNames(Map.class);
        final Map<String, Object> map = new LinkedHashMap<>();

        // Sibling links, not NodeList.item(i), for the JDK DOM cache-pool reason given in readByDOMParserBody.
        for (Node propNode = node.getFirstChild(); propNode != null; propNode = propNode.getNextSibling()) {
            if (propNode.getNodeType() != Node.ELEMENT_NODE) {
                continue;
            }

            final String name = isTagByPropertyName ? localName(propNode) : getDomAttribute(propNode, XmlConstants.NAME);

            if (name == null) {
                throw new ParsingException("Missing '" + XmlConstants.NAME + "' attribute on XML element: " + propNode.getNodeName());
            }
            if (ignored != null && ignored.contains(name)) {
                continue;
            }

            final Type<?> attributeType = resolvePresentTypeAttribute(getDomAttribute(propNode, XmlConstants.TYPE));
            final Type<?> effectiveMeta = ignoreTypeInfo ? null : attributeType;
            final Type<?> configured = hasPropTypes ? config.getValueType(name) : null;
            final Type<?> textSlotType = configured != null ? configured
                    : (effectiveMeta != null && !(effectiveMeta.isMap() || effectiveMeta.isCollection() || effectiveMeta.isArray())
                            ? refineDeclaredSchema(defaultValueType, effectiveMeta)
                            : defaultValueType);
            // Keep collection metadata off nestedSlotType so readByDOMParserBody treats the property as an open
            // Object slot (matching StAX and SAX) and lets global elementType overrides apply; array, map, and bean
            // metadata still refine nestedSlotType so reified array classes (e.g. Integer[]), typed Map<K, V>
            // arguments, and wrapper-typed beans are preserved identically to StAX and SAX.
            final Type<?> nestedSlotType = configured != null ? configured
                    : (effectiveMeta != null && !effectiveMeta.isCollection() ? refineDeclaredSchema(defaultValueType, effectiveMeta) : defaultValueType);

            map.put(name, XmlUtil.isTextElement(propNode) ? readValueText(propNode, textSlotType, null, name, config, effectiveMeta)
                    : readNestedValue(propNode, config, nestedSlotType, checkedAttr, isTagByPropertyName, ignoreTypeInfo, inputType, effectiveMeta));
        }

        return map;
    }

    private boolean acceptsDiscoveredBeanClass(final Type<?> propType, final boolean isFirstCall, final Type<?> inputType, final Class<?> classByNodeName) {
        if (classByNodeName == null || !Beans.isBeanClass(classByNodeName) || !allowsDiscoveredBeanClass(classByNodeName)) {
            return false;
        }
        final Type<?> slotType = propType != null ? propType : (isFirstCall ? inputType : null);
        if (slotType == null) {
            return true;
        }
        final Class<?> slotJavaType = slotType.javaType();
        if (!isFirstCall && propType != null && propType.isCollection()) {
            // A non-root Collection property slot may contain an unwrapped bean matching its typed element class
            // (e.g., <soKids><g141VKid>...</g141VKid></soKids> for List<G141VKid>), while unrelated beans (e.g.,
            // DiscoveryTruck in List<String> or raw List<Object>) remain rejected.
            final Type<?> elemType = propType.elementType();
            return slotJavaType.isAssignableFrom(classByNodeName)
                    || (elemType != null && elemType.javaType() != Object.class && elemType.javaType().isAssignableFrom(classByNodeName));
        }
        if (slotJavaType.isInterface() || java.lang.reflect.Modifier.isAbstract(slotJavaType.getModifiers()) || slotType.isCollection() || slotType.isMap()) {
            return slotJavaType.isAssignableFrom(classByNodeName);
        }
        return true;
    }

    /**
     * Verifies that the class resolved for an XML node is usable as a bean.
     *
     * @param targetClass the class resolved for the node
     * @param nodeName the node name that produced {@code targetClass}, used in the error message
     * @param inputClass the class whose package was searched, used in the error message
     * @throws ParsingException if {@code targetClass} is not a bean class
     */
    private static void checkBeanType(final Class<?> targetClass, final String nodeName, final Class<?> inputClass) throws ParsingException {
        if (!Beans.isBeanClass(targetClass)) {
            throw noBeanClassFound(nodeName, inputClass);
        }
    }

    private static ParsingException noBeanClassFound(final String nodeName, final Type<?> inputType) {
        return noBeanClassFound(nodeName, inputType.javaType());
    }

    private static ParsingException noBeanClassFound(final String nodeName, final Class<?> inputClass) {
        return new ParsingException("No bean class found for node name: " + nodeName + " in package of class: " + inputClass.getCanonicalName());
    }

    /**
     * Classifies an XML element by its name and the kind of its parent element.
     *
     * @param nodeName the element name
     * @param previousNodeType the node type of the enclosing element
     * @return {@code PROPERTY} for any child of a bean element, {@code ELEMENT} for any child of an array or
     *         collection element; otherwise the type reserved for the element name (array, list/set/collection,
     *         map, entry, key, value, e), or {@code ENTITY} when the name is not reserved
     */
    private static NodeType getNodeType(final String nodeName, final NodeType previousNodeType) {
        if (previousNodeType == NodeType.ENTITY) {
            return NodeType.PROPERTY;
        }

        // Every child of an array/collection is an item wrapper, whatever its name, exactly as the StAX and DOM readers
        // treat it. Classified by name instead, a non-<e> child such as <list><c isNull="true"/></list> became a bean that
        // no ELEMENT end ever added to the collection: silently dropped, misread, or failing with an IAE/NPE.
        if (previousNodeType == NodeType.COLLECTION || previousNodeType == NodeType.ARRAY) {
            return NodeType.ELEMENT;
        }

        return NODE_TYPES.getOrDefault(nodeName, NodeType.ENTITY);
    }

    // The writer names bean elements after their classes. A declared bean called Map (or List, Set, Collection,
    // Array) therefore has the same tag as a real container. Only a matching bean may displace a container tag.
    // Structural wrappers such as <e> and <key> never represent a value on their own.
    private static NodeType valueNodeType(final NodeType nodeType, final String name, final Type<?> declared) {
        if (nodeType == NodeType.ENTITY || declared == null || !declared.isBean()) {
            return nodeType;
        }
        return nodeType == NodeType.ELEMENT || nodeType == NodeType.ENTRY || nodeType == NodeType.KEY || nodeType == NodeType.VALUE
                || isBeanWrapperName(name, declared.javaType()) ? NodeType.ENTITY : nodeType;
    }

    /**
     * Resolves the bean class whose simple name matches an XML element name.
     *
     * <p>The search is anchored on {@code targetClass} with any array dimensions removed ({@code User[]} and
     * {@code User[][]} anchor on {@code User}). The package scanned is the root package of the anchor - its first
     * three name segments, or the whole name when it has fewer - including sub-packages.
     * Candidates matching the original name precede those matching only its normalized form. Within each
     * group, prefer exact case, then a shallower package, then the lexicographically first binary name.</p>
     *
     * <p>When the anchor is in {@code java.lang}/{@code java.util} (or a sub-package of either) or has no package
     * (primitives, classes in the unnamed package), the root package is instead taken from the outermost call-stack
     * class - the one nearest the thread's entry point - that is outside {@code java.lang}, {@code java.util} and this
     * parser's package and has a named package. If there is no such frame, {@code null} is returned. That package is
     * derived at most once per top-level parse when the deciding frame lies below every parser frame.</p>
     *
     * <p>Results - including misses - are cached, with at most 256 names retained per cache: per anchor class in the
     * first case, and per caller root package in the second, so that a class resolved for one caller is never returned
     * to a caller from a different root package. Only the name as given is cached; a match found through its normalized
     * form is stored under the original name. Resolved classes are weakly referenced; an evicted name or collected
     * class is resolved again on demand.</p>
     *
     * @param <T> the resolved class type
     * @param nodeName the element name to resolve; matched case-insensitively against simple class names, and
     *        retried against the normalized form of the name; {@code null} yields {@code null}
     * @param targetClass the class whose package anchors the search; {@code null} yields {@code null}
     * @return the matching class, or {@code null} if no class in the searched package matches, that package
     *         cannot be scanned, or no caller package can be determined
     */
    private static <T> Class<T> getClassByNodeName(final String nodeName, final Class<?> targetClass) {
        return getClassByNodeName(nodeName, targetClass, null);
    }

    /**
     * Same as {@link #getClassByNodeName(String, Class)}, with an explicit holder for the caller root package.
     *
     * @param <T> the resolved class type
     * @param nodeName the element name to resolve; {@code null} yields {@code null}
     * @param targetClass the class whose package anchors the search; {@code null} yields {@code null}
     * @param callerRootPackageHolder a single-element holder that lives exactly as long as one top-level parse (the
     *        SAX handler's), or {@code null} to use the current thread's holder while a StAX/DOM read is in progress
     * @return the matching class, or {@code null}
     */
    @SuppressWarnings({ "unchecked", "deprecation", "null" })
    private static <T> Class<T> getClassByNodeName(final String nodeName, final Class<?> targetClass, final String[] callerRootPackageHolder) {
        if (targetClass == null || nodeName == null) {
            return null;
        }

        Class<?> anchorClass = targetClass;
        while (anchorClass.isArray()) {
            anchorClass = anchorClass.getComponentType();
        }

        final String anchorPkgName = anchorClass.getPackageName();

        Map<String, WeakReference<Class<?>>> nodeNameClassMap;
        final String packName;

        if (usesAnchorPackage(anchorPkgName)) {
            nodeNameClassMap = nodeNameClassMapPool.get(anchorClass);
            final WeakReference<Class<?>> cachedClass = nodeNameClassMap.get(nodeName);
            final Class<?> hit = cachedClass == null ? null : cachedClass.get();
            if (hit != null) {
                return (Class<T>) (hit == ClassUtil.SENTINEL_CLASS ? null : hit);
            }
            packName = rootSearchPackage(anchorPkgName);
        } else {
            packName = resolveDiscoveryPackage(anchorClass, callerRootPackageHolder);
            if (packName == null) {
                return null;
            }

            // Unlocked read first; the lock is only needed to create the per-package map.
            nodeNameClassMap = fallbackPackageNodeClassPool.get(packName);

            if (nodeNameClassMap == null) {
                synchronized (fallbackPackageNodeClassPool) {
                    nodeNameClassMap = fallbackPackageNodeClassPool.get(packName);
                    if (nodeNameClassMap == null) {
                        while (fallbackPackageNodeClassPool.size() >= MAX_FALLBACK_PACKAGES) {
                            fallbackPackageNodeClassPool.remove(fallbackPackageNodeClassPool.keySet().iterator().next());
                        }
                        nodeNameClassMap = new ConcurrentHashMap<>(4);
                        fallbackPackageNodeClassPool.put(packName, nodeNameClassMap);
                    }
                }
            }
            final WeakReference<Class<?>> cachedClass = nodeNameClassMap.get(nodeName);
            final Class<?> hit = cachedClass == null ? null : cachedClass.get();
            if (hit != null) {
                return (Class<T>) (hit == ClassUtil.SENTINEL_CLASS ? null : hit);
            }
        }

        // Resolve both spellings and break ties in one scan, even when the first candidate is acceptable.
        final List<Class<?>> matches = matchingBeanClasses(packName, nodeName, false);
        final Class<?> nodeClass = matches.isEmpty() ? ClassUtil.SENTINEL_CLASS : matches.getFirst();

        // Resolve outside the lock. All writes share this lock so eviction and insertion keep a strict
        // bound under concurrent misses, without making cache hits wait or clearing the entire cache.
        synchronized (nodeNameClassMap) {
            if (!nodeNameClassMap.containsKey(nodeName) && nodeNameClassMap.size() >= 256) {
                nodeNameClassMap.remove(nodeNameClassMap.keySet().iterator().next());
            }

            nodeNameClassMap.put(nodeName, new WeakReference<>(nodeClass));
        }

        return (Class<T>) (nodeClass == ClassUtil.SENTINEL_CLASS ? null : nodeClass);
    }

    private static boolean usesAnchorPackage(final String packageName) {
        // Class.getPackageName() returns the empty string for unnamed classes and java.lang for primitives.
        return !packageName.isEmpty() && !packageName.startsWith("java.lang") && !packageName.startsWith("java.util");
    }

    private static String rootSearchPackage(final String packName) {
        final int dot1 = packName.indexOf('.');
        if (dot1 < 0) {
            return packName;
        }
        final int dot2 = packName.indexOf('.', dot1 + 1);
        if (dot2 < 0) {
            return packName;
        }
        final int dot3 = packName.indexOf('.', dot2 + 1);
        return dot3 < 0 ? packName : packName.substring(0, dot3);
    }

    private Class<?> findAcceptedDiscoveredBeanClass(final String nodeName, final Class<?> anchorClass, final Type<?> propType, final boolean isFirstCall,
            final Type<?> inputType, final String[] callerRootPackageHolder) {
        if (anchorClass == null || nodeName == null) {
            return null;
        }

        final Class<?> first = getClassByNodeName(nodeName, anchorClass, callerRootPackageHolder);
        if (first == null) {
            return null;
        }
        if (acceptsDiscoveredBeanClass(propType, isFirstCall, inputType, first)) {
            return first;
        }

        // Another subpackage under the same root package may define a class with the same simple name
        // that is allowed by this parser's allowlist and assignable to the slot.
        return findMatchingBeanClassByFilter(nodeName, anchorClass, callerRootPackageHolder,
                candidate -> candidate != first && acceptsDiscoveredBeanClass(propType, isFirstCall, inputType, candidate));
    }

    private static Class<?> findMatchingBeanClassByFilter(final String nodeName, final Class<?> targetClass, final String[] callerRootPackageHolder,
            final java.util.function.Predicate<Class<?>> filter) {
        final String packName = resolveDiscoveryPackage(targetClass, callerRootPackageHolder);
        if (Strings.isEmpty(packName)) {
            return null;
        }

        final List<Class<?>> candidates = matchingBeanClasses(packName, nodeName, true);
        for (final Class<?> candidate : candidates) {
            if (filter == null || filter.test(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private static List<Class<?>> matchingBeanClasses(final String packName, final String nodeName, final boolean reuseCandidates) {
        Map<String, List<WeakReference<Class<?>>>> pkgMap = discoveryCandidatesByPackagePool.get(packName);
        final List<WeakReference<Class<?>>> cachedRefs = reuseCandidates && pkgMap != null ? pkgMap.get(nodeName) : null;
        if (cachedRefs != null) {
            final List<Class<?>> live = new ArrayList<>(cachedRefs.size());
            boolean allLive = true;
            for (final WeakReference<Class<?>> ref : cachedRefs) {
                final Class<?> cls = ref.get();
                if (cls == null) {
                    allLive = false;
                    break;
                }
                live.add(cls);
            }
            if (allLive) {
                return live;
            }
        }

        final String normalized = Beans.normalizePropNameUncached(nodeName);
        final List<Class<?>> matches = findAllMatchingBeanClasses(packName, nodeName, nodeName.equalsIgnoreCase(normalized) ? null : normalized);
        if (matches.isEmpty()) {
            return matches;
        }

        if (pkgMap == null) {
            synchronized (discoveryCandidatesByPackagePool) {
                pkgMap = discoveryCandidatesByPackagePool.get(packName);
                if (pkgMap == null) {
                    while (discoveryCandidatesByPackagePool.size() >= MAX_FALLBACK_PACKAGES) {
                        discoveryCandidatesByPackagePool.remove(discoveryCandidatesByPackagePool.keySet().iterator().next());
                    }
                    pkgMap = new ConcurrentHashMap<>(16);
                    discoveryCandidatesByPackagePool.put(packName, pkgMap);
                }
            }
        }

        final List<WeakReference<Class<?>>> refs = new ArrayList<>(matches.size());
        for (final Class<?> cls : matches) {
            refs.add(new WeakReference<>(cls));
        }
        final List<WeakReference<Class<?>>> immutableRefs = List.copyOf(refs);

        synchronized (pkgMap) {
            if (!pkgMap.containsKey(nodeName) && pkgMap.size() >= 256) {
                pkgMap.remove(pkgMap.keySet().iterator().next());
            }
            pkgMap.put(nodeName, immutableRefs);
        }

        return matches;
    }

    /**
     * Returns the number of package name segments: 0 for the unnamed package, 1 for {@code a}, 2 for {@code a.b}.
     * Counting dots alone gave the unnamed package and a single-segment package the same depth, so a candidate in the
     * unnamed package was not preferred as the shallower match.
     *
     * @param cls the candidate class
     * @return the package depth of {@code cls}
     */
    private static int packageDepth(final Class<?> cls) {
        final Package pkg = cls.getPackage();
        if (pkg == null || pkg.getName().isEmpty()) {
            return 0;
        }
        final String name = pkg.getName();
        int depth = 1;
        for (int i = 0, len = name.length(); i < len; i++) {
            if (name.charAt(i) == '.') {
                depth++;
            }
        }
        return depth;
    }

    private static void sortDiscoveredCandidates(final List<Class<?>> candidates, final String preferredSimpleName) {
        if (candidates != null && candidates.size() > 1) {
            candidates.sort((a, b) -> {
                final boolean aExactCase = ClassUtil.getSimpleClassName(a).equals(preferredSimpleName);
                final boolean bExactCase = ClassUtil.getSimpleClassName(b).equals(preferredSimpleName);
                if (aExactCase != bExactCase) {
                    return aExactCase ? -1 : 1;
                }
                final int depthCmp = Integer.compare(packageDepth(a), packageDepth(b));
                return depthCmp != 0 ? depthCmp : a.getName().compareTo(b.getName());
            });
        }
    }

    private static List<Class<?>> findAllMatchingBeanClasses(final String packName, final String exactName, final String normalizedName) {
        final List<Class<?>> classList = findClassesInPackageOrEmpty(packName, exactName, normalizedName);
        if (classList.size() <= 1) {
            return classList;
        }

        List<Class<?>> exactMatches = null;
        List<Class<?>> normalizedMatches = null;
        for (final Class<?> e : classList) {
            final String simpleName = ClassUtil.getSimpleClassName(e);
            if (simpleName.equalsIgnoreCase(exactName)) {
                if (exactMatches == null) {
                    exactMatches = new ArrayList<>(2);
                }
                exactMatches.add(e);
            } else if (normalizedName != null && simpleName.equalsIgnoreCase(normalizedName)) {
                if (normalizedMatches == null) {
                    normalizedMatches = new ArrayList<>(2);
                }
                normalizedMatches.add(e);
            }
        }
        sortDiscoveredCandidates(exactMatches, exactName);
        sortDiscoveredCandidates(normalizedMatches, normalizedName);
        if (exactMatches == null) {
            return normalizedMatches == null ? List.of() : normalizedMatches;
        }
        if (normalizedMatches != null) {
            exactMatches.addAll(normalizedMatches);
        }
        return exactMatches;
    }

    private static String resolveDiscoveryPackage(final Class<?> targetClass, final String[] callerRootPackageHolder) {
        final String anchorPkgName = targetClass.getPackageName();
        if (usesAnchorPackage(anchorPkgName)) {
            return rootSearchPackage(anchorPkgName);
        }

        final String[] holder = callerRootPackageHolder != null ? callerRootPackageHolder : (XML_NESTING_DEPTH.get()[0] > 0 ? CALLER_ROOT_PACKAGE.get() : null);
        if (holder != null && Strings.isNotEmpty(holder[0])) {
            return holder[0];
        }

        final StackTraceElement[] stackTrace = Thread.currentThread().getStackTrace();
        final String parserPackage = AbacusXmlParserImpl.class.getPackageName();
        boolean parserFrameBelow = false;
        for (int i = stackTrace.length - 1; i >= 0; i--) {
            final String className = stackTrace[i].getClassName();
            if (className.startsWith(parserPackage)) {
                parserFrameBelow = true;
            } else if (!className.startsWith("java.lang") && !className.startsWith("java.util")) {
                try {
                    final String callerPackage = ClassUtil.forName(className).getPackageName();
                    if (!callerPackage.isEmpty()) {
                        final String root = rootSearchPackage(callerPackage);
                        // Only a caller below every parser frame stays on the stack for the whole parse.
                        // Higher frames can change between lookups, in particular during SAX callbacks.
                        if (holder != null && !parserFrameBelow) {
                            holder[0] = root;
                        }
                        return root;
                    }
                } catch (final RuntimeException e) {
                    // Continue past synthetic, hidden and unloadable classes.
                }
            }
        }
        return null;
    }

    /**
     * Runs the package scan for {@link #getClassByNodeName(String, Class)}, answering an empty list when the
     * package cannot be scanned.
     * <p>
     * When the anchor class is a JDK class the scan root is guessed from the call stack, so it can land on a
     * package that is not on the classpath as a scannable resource - under the SAX backend the frames below the
     * parser belong to the XML implementation itself, so a caller inside this package resolves {@code com.sun.org}.
     * {@link ClassUtil#findClassesInPackage(String, boolean, boolean, java.util.function.Predicate)} reports that with an
     * {@link IllegalArgumentException}, which would otherwise escape a public {@code deserialize} call in place of
     * the descriptive {@link ParsingException} raised for an unresolvable node name.
     *
     * @param packName the package to scan
     * @param exactName the original node name
     * @param normalizedName the normalized name, or {@code null} if equivalent
     * @return the matching classes in {@code packName}, or an empty list if it cannot be scanned
     */
    private static List<Class<?>> findClassesInPackageOrEmpty(final String packName, final String exactName, final String normalizedName) {
        try {
            return ClassUtil.findClassesInPackage(packName, true, true, cls -> {
                final String simpleName = ClassUtil.getSimpleClassName(cls);
                return simpleName.equalsIgnoreCase(exactName) || (normalizedName != null && simpleName.equalsIgnoreCase(normalizedName));
            });
        } catch (final IllegalArgumentException e) {
            return N.emptyList();
        }
    }

    /**
     * Borrows a SAX handler from the pool (or creates one) and initialises it for a single parse.
     * The caller must return it via {@code recycle(XmlSAXHandler)} once parsing finishes.
     *
     * @param <T> the target object type produced by the handler
     * @param config the deserialization configuration
     * @param nodeTypes a mapping from root node name to target type, may be {@code null}
     * @param targetType the type to deserialize into, may be {@code null}
     * @return a handler ready to be passed to a {@code SAXParser}
     */
    @SuppressWarnings("unchecked")
    private <T> XmlSAXHandler<T> getXmlSAXHandler(final XmlDeserConfig config, final Map<String, Type<?>> nodeTypes, Type<? extends T> targetType) {
        XmlSAXHandler<T> xmlSAXHandler = (XmlSAXHandler<T>) xmlSAXHandlerPool.poll();

        if (xmlSAXHandler == null) {
            xmlSAXHandler = new XmlSAXHandler<>();
        }

        xmlSAXHandler.xmlParser = this;
        xmlSAXHandler.callerRootPackageHolder[0] = null;
        xmlSAXHandler.nodeTypes = nodeTypes;
        xmlSAXHandler.inputType = targetType;
        xmlSAXHandler.setConfig(config);

        return xmlSAXHandler;
    }

    /**
     * Resets a SAX handler and returns it to the pool. A {@code null} handler, one with unusually large
     * traversal stacks, or one offered when the pool is already full, is discarded.
     *
     * @param xmlSAXHandler the handler to recycle, may be {@code null}
     */
    private static void recycle(final XmlSAXHandler<?> xmlSAXHandler) {
        if (xmlSAXHandler == null) {
            return;
        }

        final boolean reusable = xmlSAXHandler.maxNodeStackDepth <= MAX_POOLED_SAX_DEPTH;
        xmlSAXHandler.reset();
        xmlSAXHandler.xmlParser = null;

        if (reusable) {
            xmlSAXHandlerPool.offer(xmlSAXHandler);
        }
    }

    /**
     * SAX event handler for XML deserialization, supporting beans, arrays, collections, and maps.
     *
     * <p>This handler maintains parse state via stacks of node types, values, and property metadata
     * as SAX events arrive. After parsing completes, the result is accessible through
     * {@code resultHolder}. Instances are pooled and re-used; configuration must be initialised via
     * {@code setConfig(XmlDeserConfig)} (along with the {@code nodeTypes} and {@code inputType}
     * fields) before parsing, and {@code reset()} is invoked when the handler is returned to the
     * pool.</p>
     *
     * @param <T> the target object type produced by this SAX handler
     */
    static final class XmlSAXHandler<T> extends DefaultHandler { // NOSONAR

        private AbacusXmlParserImpl xmlParser;

        private final Holder<T> resultHolder = new Holder<>();

        private StringBuilder sb = null;

        private int maxNodeStackDepth;

        // Caller root package memo for getClassByNodeName, valid for one parse only; cleared by reset().
        private final String[] callerRootPackageHolder = new String[1];

        private Map<String, Type<?>> nodeTypes;

        private Type<? extends T> inputType;

        private XmlDeserConfig config;

        private boolean hasPropTypes = false;

        private boolean ignoreUnmatchedProperty;

        private Collection<String> mapIgnoredPropNames;

        private BeanInfo beanInfo;

        private PropInfo propInfo;

        private final List<String> beanOrPropNameQueue = new ArrayList<>();

        private final List<NodeType> nodeTypeQueue = new ArrayList<>();

        // Parallel to nodeTypeQueue: each property/item/key/value wrapper may contain only one child value.
        // Track presence per depth, not through eleValue, which nested parsing consumes and overwrites.
        private final BooleanList valueChildSeenQueue = new BooleanList();

        // Parallel to nodeTypeQueue: the declared Optional/Nullable type of a key/value/item wrapper whose nested child is read with
        // the wrapper's element type (see startElement), so that its end wraps the child's value again; null otherwise.
        private final List<Type<?>> optionalWrapperQueue = new ArrayList<>();

        private final List<Object> nodeValueQueue = new ArrayList<>();

        private final List<Object> keyQueue = new ArrayList<>();

        // Scalar state for the node currently being parsed.
        private String nodeName;

        private String beanOrPropName;

        private Collection<String> ignoredClassPropNames;

        private Object bean;

        private Class<?> beanClass;

        private Object array;

        private Collection<Object> coll;

        private Map<Object, Object> map;

        private Object eleValue;

        private Type<?> targetType;

        private Class<?> targetClass;

        private Type<?> propType;

        // The active key/value/item wrapper's construction hint; consumed when its single child starts.
        private Type<?> valueMetadata;

        // The active key/value/item/property schema before metadata refinement: remembered so an originally open
        // Object slot stays open to global element configuration in readValueText.
        private Type<?> declaredSlotType;

        private Type<?> eleType;

        private Type<?> keyType;

        private Type<?> valueType;

        private final List<Type<?>> eleTypeQueue = new ArrayList<>();

        /**
         * Original schema of a text-only collection, which ends before another collection can replace this reference.
         * Collections with parsed children are nonempty and do not take the JSON-text path.
         */
        private Type<?> collectionTextDeclaredType;
        /** The element component each open {@code <array>} converts its JSON text with (see {@code readArrayText}). */
        private final List<Type<?>> arrayTextComponentQueue = new ArrayList<>();
        /** Whether each open item was typed by the element configuration, and the configurations replaced for such items. */
        private final List<Boolean> configuredItemQueue = new ArrayList<>();
        /** Precomputed item configuration for each open array/collection (null when unchanged, pushed with eleTypeQueue). */
        private final List<XmlDeserConfig> containerItemConfigQueue = new ArrayList<>();
        private final List<XmlDeserConfig> configQueue = new ArrayList<>();

        private final List<Type<?>> keyTypeQueue = new ArrayList<>();

        private final List<Type<?>> valueTypeQueue = new ArrayList<>();

        private final IdentityHashMap<Object, BeanInfo> beanInfoQueue = new IdentityHashMap<>(1);

        // Mutable stand-ins created for Immutable* map/collection targets, keyed by identity, with the converter that wraps
        // them once their element closes (see finishContainer).
        private final IdentityHashMap<Object, Function<Object, Object>> containerConverters = new IdentityHashMap<>(1);

        private boolean isNull = false;

        private boolean checkedPropNameTag = false;

        private boolean checkedTypeInfo = false;

        private boolean isTagByPropertyName = false;

        private boolean ignoreTypeInfo = false;

        /**
         * The depth (open-element count) of the bean element that decided {@code checkedPropNameTag}, {@code checkedTypeInfo},
         * {@code isTagByPropertyName} and {@code ignoreTypeInfo}, or {@code -1}.
         */
        private int typeInfoDecisionDepth = -1;

        /** Whether the current element's type attribute has already been checked against the approval policy. */
        private boolean typeAttributeChecked = false;

        /** Whether a value type is configured for the current bean property: configuration, not metadata, then types its text. */
        private boolean propConfigured = false;

        /**
         * The type the text of the current map value is read with when an explicit Object value-type override keeps the bean
         * class its type attribute names for a nested element only (the open Object type), or {@code null}.
         */
        private Type<?> overrideTextType = null;

        /**
         * The current element's resolved type attribute ({@code null} when absent or blank), valid once
         * {@code elementTypeAttributeResolved} is set; see {@link #typeAttributeOf}.
         */
        private Type<?> elementTypeAttribute;

        private boolean elementTypeAttributeResolved = false;

        private boolean isFirstCall = true;

        private int inIgnorePropRefCount = 0;

        // Set when the root element carries isNull="true": the whole document is skipped and the result stays null.
        private boolean rootIsNull = false;

        /** Depth of the null subtree being skipped after the marked element's own metadata is approved. */
        private int inNullValueRefCount = 0;

        /** Whether the skipped structured value has no frame to pop, unlike a null property/item/key/value wrapper. */
        private boolean nullStructuredValue = false;

        /** Whether the elements being skipped are the rest of an entry whose key is ignored, and whether its value was seen. */
        private boolean inIgnoredEntry = false;
        private boolean ignoredEntryValueSeen = false;

        // keyQueue size at the start of each open <entry>, so a missing/duplicate key or value is detected per entry.
        private final List<Integer> entryKeyMarkQueue = new ArrayList<>();

        /** Per open {@code <entry>}: whether its {@code <value>} has been read (exactly one key and one value are allowed). */
        private final List<Boolean> entryValueSeenQueue = new ArrayList<>();

        // Placeholders pushed for an <array> without a declared type (identity-compared in endElement).
        private static final String[] UNTYPED_ARRAY_PLACEHOLDER = new String[0];
        private static final String[] CONFIGURED_UNTYPED_ARRAY_PLACEHOLDER = new String[0];

        // The bean whose wrapper element name is unknown, until a property child proves it is a wrapper.
        private Object unknownWrapperBean;

        private Type<?> unknownWrapperType;

        private String unknownWrapperName;

        /**
         * @throws ParsingException if the element has no resolvable input class, required name metadata is missing, an unknown bean property is rejected,
         *         a value wrapper contains multiple child elements, or the element violates the enclosing container structure
         */
        @SuppressWarnings("unchecked")
        @Override
        public void startElement(final String namespaceURI, final String localName, final String qName, final Attributes attrs) throws ParsingException {
            if (inNullValueRefCount > 0) {
                inNullValueRefCount++;
                return;
            }
            if (inIgnorePropRefCount > 0) {
                // The rest of an entry whose key is ignored is skipped, but the entry must still be well formed, as the StAX
                // and DOM readers require: exactly one <value> follows the key.
                if (inIgnoredEntry && inIgnorePropRefCount == 1) {
                    if (ignoredEntryValueSeen || !XmlConstants.VALUE.equals(Strings.isEmpty(localName) ? qName : localName)) {
                        throw new ParsingException(MALFORMED_MAP_ENTRY);
                    }

                    ignoredEntryValueSeen = true;
                }

                inIgnorePropRefCount++;

                return;
            }

            // Record before processing the frame so an exception cannot hide an oversized partial stack.
            maxNodeStackDepth = Math.max(maxNodeStackDepth, nodeTypeQueue.size() + 1);

            typeAttributeChecked = false;
            elementTypeAttributeResolved = false;
            elementTypeAttribute = null;
            overrideTextType = null;

            if (sb == null) {
                sb = Objectory.createStringBuilder();
            } else {
                sb.setLength(0);
            }

            // The parser is namespace-aware: match on the local name so a prefixed document (<p:name>) resolves
            // the same properties as the StAX reader does.
            nodeName = Strings.isEmpty(localName) ? qName : localName;
            final NodeType previousNodeType = nodeTypeQueue.isEmpty() ? null : nodeTypeQueue.get(nodeTypeQueue.size() - 1);
            NodeType nodeType = getNodeType(nodeName, previousNodeType);
            final Type<?> wrapperMetadata = valueMetadata;
            valueMetadata = null;

            if (checkedPropNameTag) {
                beanOrPropName = isTagByPropertyName || attrs == null || attrs.getLength() == 0 ? nodeName : attrs.getValue(XmlConstants.NAME);
            } else {
                beanOrPropName = attrs.getValue(XmlConstants.NAME);

                if (Strings.isEmpty(beanOrPropName)) {
                    beanOrPropName = nodeName;
                }
            }

            if (isFirstCall) {
                if (N.notEmpty(nodeTypes) && (inputType == null)) {
                    inputType = (Type<T>) nodeTypes.get(beanOrPropName);
                }

                if (inputType == null) {
                    if (nodeTypes != null) {
                        final String rawElemName = Strings.isEmpty(qName) ? nodeName : qName;
                        throw new ParsingException("No target type is specified for xml node: " + beanOrPropName
                                + (beanOrPropName.equals(rawElemName) ? "" : " (element <" + rawElemName + ">)"));
                    }
                    throw new ParsingException("No input class found for node: " + nodeName);
                }

                targetType = hasPropTypes ? rootTargetType(config, beanOrPropName, inputType) : inputType;
            } else {
                final int parentIndex = nodeTypeQueue.size() - 1;
                final NodeType parentNodeType = parentIndex < 0 ? null : nodeTypeQueue.get(parentIndex);

                // A nested element in an Optional/Nullable key/value/item slot is the value the wrapper holds (the writers unwrap
                // it): read it with the element type, as the StAX/DOM readers do, and wrap it again when the slot ends.
                if ((parentNodeType == NodeType.KEY || parentNodeType == NodeType.VALUE || parentNodeType == NodeType.ELEMENT
                        || parentNodeType == NodeType.PROPERTY) && propType != null && propType.isOptionalOrNullable() && propType.elementType() != null) {
                    optionalWrapperQueue.set(parentIndex, propType);
                    propType = propType.elementType();
                    // The bean property's argument describes the wrapper payload, not the payload's elements.
                    // The held type now supplies that schema; the property is looked up again when its wrapper ends.
                    propInfo = null;
                }

                if (propType == null || propType.isString() || propType.isObject()) {
                    // Match StAX/DOM: ignore scalar setValueType overrides on the five structural container tags.
                    targetType = hasPropTypes ? configuredStructuredType(config, nodeName, propType) : null;
                } else {
                    targetType = propType;
                }
            }

            final Type<?> declaredTargetType = targetType;

            if (previousNodeType == null || previousNodeType == NodeType.PROPERTY || previousNodeType == NodeType.ELEMENT || previousNodeType == NodeType.KEY
                    || previousNodeType == NodeType.VALUE) {
                nodeType = valueNodeType(nodeType, nodeName, declaredTargetType);
            }

            // The metadata-refined schema, kept beside the declared array that openArrayDestination may restore below.
            Type<?> refinedTargetType = targetType;
            Class<?> containerAttribute = null;
            final boolean container = nodeType == NodeType.MAP || nodeType == NodeType.COLLECTION || nodeType == NodeType.ARRAY;
            final Type<?> configuredElement = container ? config.getElementType() : null;
            if (container) {
                // Resolve the child's complete metadata before Object falls back to the node-kind default. A wrapper
                // can supply the implementation too, but neither location may overwrite the declared parsing schema.
                final Type<?> metadata = xmlParser.resolvePresentTypeAttribute(attrs == null ? null : attrs.getValue(XmlConstants.TYPE),
                        targetType != null ? targetType : inputType);
                // Resolve once with the declared type. Looking up the text again while
                // constructing a custom container would lose the declaration's loader.
                containerAttribute = metadata == null ? null : metadata.javaType();
                typeAttributeChecked = true;
                targetType = targetType == null ? objType : targetType;
                targetClass = targetType.javaType();
                if (!(checkedTypeInfo && ignoreTypeInfo) || hasAbstractComponent(declaredTargetType)) {
                    if (wrapperMetadata != null) {
                        targetClass = getConcreteClass(wrapperMetadata.javaType(), targetClass);
                        targetType = resolveItemType(targetType, targetClass, wrapperMetadata);
                    }
                    targetClass = getConcreteClass(containerAttribute, targetClass);
                    targetType = resolveItemType(targetType, targetClass, metadata);
                    if (targetClass == Object.class && (targetType.isMap() || targetType.isCollection() || targetType.isArray())) {
                        // An open Object slot adopted the metadata's container schema (an uninstantiable container
                        // as its open mutable schema); construction follows the adopted class, where
                        // getConcreteClass could only fall back to Object for an uninstantiable attribute class.
                        targetClass = targetType.javaType();
                    }
                }
                // Array metadata must not close an originally open array slot: configuration types the elements
                // while the slot's own declared runtime (Object[]) is constructed, as on the StAX/DOM readers.
                // The construction class follows the restored type, as the containerReadType resync would otherwise
                // rebuild the metadata's array class.
                refinedTargetType = targetType;
                final Type<?> openSlotType = refineSlot(declaredTargetType, targetType, configuredElement).destination();
                if (openSlotType != targetType) {
                    targetType = openSlotType;
                    targetClass = targetType.javaType();
                }
            } else if (nodeType == NodeType.ENTITY && targetType != null) {
                targetClass = targetType.javaType();

                if (!(checkedTypeInfo && ignoreTypeInfo)) {
                    if (wrapperMetadata != null) {
                        targetClass = getConcreteClass(wrapperMetadata.javaType(), targetClass);
                        targetType = resolveItemType(targetType, targetClass, wrapperMetadata);
                    }
                    if (attrs != null && attrs.getLength() != 0) {
                        final Type<?> entityAttrType = typeAttributeOf(attrs, targetType);
                        targetClass = getConcreteClass(entityAttrType == null ? null : entityAttrType.javaType(), targetClass);
                        targetType = resolveItemType(targetType, targetClass, entityAttrType);
                    }
                }

                if (!targetType.javaType().equals(targetClass)) {
                    targetType = containerReadType(targetType, targetClass);
                }
            }

            if (previousNodeType == NodeType.PROPERTY || previousNodeType == NodeType.ELEMENT || previousNodeType == NodeType.KEY
                    || previousNodeType == NodeType.VALUE) {
                // Reject a second direct child before it can overwrite the completed value. Children inside
                // the bean/collection/map itself have a different parent frame and remain unrestricted.
                if (valueChildSeenQueue.set(nodeTypeQueue.size() - 1, true)) {
                    throw new ParsingException("Unexpected element <" + nodeName + "> after the value of an XML value wrapper");
                }
            }

            isNull = attrs != null && attrs.getLength() != 0 && Boolean.parseBoolean(attrs.getValue(XmlConstants.IS_NULL));

            if (isFirstCall && isNull
                    && (nodeType == NodeType.ENTITY || nodeType == NodeType.MAP || nodeType == NodeType.ARRAY || nodeType == NodeType.COLLECTION)) {
                // The root itself carries the null marker: the StAX reader returns null, so do the same instead
                // of building an empty instance. Everything inside it is skipped like an ignored property.
                rootIsNull = true;
                isFirstCall = false;
                inIgnorePropRefCount = 1;

                return;
            }

            // A map may only contain <entry> wrappers, the same requirement the StAX and DOM readers carry.
            // Anything else is classified as a bean node here, so <map><pair><key>a</key><value>1</value></pair></map>
            // and <map><foo>a</foo></map> were read as a bean and then discarded: the reader returned an EMPTY
            // map, silently dropping the entry, instead of reporting the document as malformed.
            if (previousNodeType == NodeType.MAP && nodeType != NodeType.ENTRY) {
                throw new ParsingException(MALFORMED_MAP_ENTRY);
            }

            // Likewise an <entry> may only hold its <key> and <value>: a bean element directly inside it was built and then
            // dropped, and the entry silently lost, where the StAX and DOM readers report the document as malformed.
            if (previousNodeType == NodeType.ENTRY && nodeType != NodeType.KEY && nodeType != NodeType.VALUE) {
                throw new ParsingException(MALFORMED_MAP_ENTRY);
            }

            // And <entry> belongs directly in a map, <key>/<value> directly in an <entry>: inside an item or a value they used
            // the state of the enclosing entry (its key was put into the outer map) and failed with a NullPointerException.
            if (nodeType == NodeType.ENTRY && previousNodeType != NodeType.MAP) {
                throw new ParsingException("Element <" + nodeName + "> is only allowed inside a map element");
            }

            if ((nodeType == NodeType.KEY || nodeType == NodeType.VALUE) && previousNodeType != NodeType.ENTRY) {
                throw new ParsingException(MALFORMED_MAP_ENTRY);
            }

            // Likewise an item wrapper belongs directly in an array/collection: an <e> inside an <e> was added to the enclosing
            // collection and its end failed with a NullPointerException.
            if (nodeType == NodeType.ELEMENT && previousNodeType != NodeType.COLLECTION && previousNodeType != NodeType.ARRAY) {
                throw new ParsingException("Element <" + nodeName + "> is only allowed inside an array or collection element");
            }

            if (isNull && (nodeType == NodeType.ENTITY || nodeType == NodeType.MAP || nodeType == NodeType.ARRAY || nodeType == NodeType.COLLECTION)) {
                // The parent wrapper already records that its child was seen. Do not construct a value
                // or push container frames for null; its close supplies a null child to that wrapper.
                if (!typeAttributeChecked) {
                    typeAttributeOf(attrs);
                }
                inNullValueRefCount = 1;
                nullStructuredValue = true;
                return;
            }

            // Whether the element is a map value whose configured value type is an explicit Object override (see case VALUE).
            boolean explicitObjectOverride = false;

            switch (nodeType) {
                case ENTITY: {
                    // Whether the element is bean-shaped without a class and read as a map (see BeanShapedMap).
                    boolean beanShapedElement = false;

                    if (!checkedPropNameTag) {
                        isTagByPropertyName = (attrs == null) || (Strings.isEmpty(attrs.getValue(XmlConstants.NAME)));
                        ignoreTypeInfo = (attrs == null) || (Strings.isEmpty(attrs.getValue(XmlConstants.TYPE)));
                        checkedPropNameTag = true;
                        checkedTypeInfo = true;
                        typeInfoDecisionDepth = nodeTypeQueue.size();
                    }

                    if (!isTagByPropertyName) {
                        //noinspection DataFlowIssue
                        beanOrPropName = attrs.getValue(XmlConstants.NAME);
                        beanOrPropNameQueue.add(beanOrPropName);
                    }

                    if (!isFirstCall && hasPropTypes) {
                        targetType = config.getValueType(beanOrPropName, targetType);
                    }

                    Type<?> attributeBeanType = null;

                    if (targetType == null || !targetType.isBean()) {
                        if ((eleType != null) && eleType.isBean()) {
                            targetType = eleType;
                        } else if ((attributeBeanType = objectSlotBeanType(attrs, propType)) != null) {
                            targetType = attributeBeanType;
                        } else {
                            // In the name-attribute form an element without a name attribute (an anonymous <bean> in an Object
                            // property, a stray child of a property) is looked up by its local name, as the StAX and DOM readers
                            // look it up: the missing name reached the node-name cache as a null key (NullPointerException).
                            final String elementName = beanOrPropName == null ? nodeName : beanOrPropName;

                            if (inputType.isBean() && ClassUtil.getSimpleClassName(inputType.javaType()).equalsIgnoreCase(elementName)) {
                                targetType = inputType;
                            } else {
                                final Class<?> anchorClass;

                                if (inputType.isCollection() || inputType.isArray() || inputType.isMap()) {
                                    // Must match the StAX/DOM siblings: without a configured element type,
                                    // fall back to node-name discovery instead of leaving targetType null. A bean ROOT is
                                    // rejected, as by those readers: discovery through the configured element type
                                    // returned that bean where a List or Map was requested.
                                    // The search starts at the slot's declared class when it is more specific than Object (an
                                    // interface component type of an array root), as the StAX reader's does.
                                    if (isFirstCall) {
                                        anchorClass = null;
                                    } else if (propType != null && propType.javaType() != Object.class) {
                                        anchorClass = propType.javaType();
                                    } else {
                                        final Type<?> component = config.getElementType();
                                        anchorClass = component != null ? component.javaType() : inputType.javaType();
                                    }
                                } else {
                                    anchorClass = inputType.javaType();
                                }

                                // Enforce slot assignability for interfaces, abstract base classes, and containers
                                // so an unrelated discovered bean cannot populate an incompatible slot (while preserving
                                // unwrapped typed collection element beans and SAX mixed-content handling on scalar properties).
                                final Class<?> resolvedClass = xmlParser.findAcceptedDiscoveredBeanClass(elementName, anchorClass, propType, isFirstCall,
                                        inputType, callerRootPackageHolder);

                                // propType is the slot's own type (a map value's, an item's): the element type of an enclosing
                                // list says nothing about a bean-shaped element nested in a map value inside its items.
                                if (resolvedClass == null && isOpenBeanSlot(propType, isFirstCall, inputType)) {
                                    // No class for the element: an open slot reads the bean-shaped element as a map of its
                                    // properties, as the StAX and DOM readers and the standard readers do.
                                    beanShapedElement = true;
                                    targetType = defaultValueType;
                                } else {
                                    // Check before Type.of: a failed discovery must raise the descriptive
                                    // ParsingException, not Type.of(null)'s IllegalArgumentException.
                                    checkBeanType(resolvedClass, nodeName, inputType.javaType());

                                    targetType = Type.of(resolvedClass);
                                }
                            }
                        }

                        targetClass = targetType.javaType();
                    }

                    final boolean unknownWrapper = !isFirstCall && propType != null && propType.isBean()
                            && !(hasPropTypes && config.getValueType(beanOrPropName) != null) && !isKnownBeanWrapper(beanOrPropName, propType, targetClass);

                    if (beanShapedElement) {
                        // With no BeanInfo on the stack the property handler adds entries directly to this map.
                        final BeanShapedMap sink = new BeanShapedMap();
                        beanInfo = null;
                        beanClass = null;
                        bean = sink;
                        eleType = null;
                        nodeValueQueue.add(sink);

                        if (isFirstCall) {
                            resultHolder.setValue((T) sink.properties);
                            isFirstCall = false;
                        }

                        propInfo = null;
                        propType = null;

                        break;
                    }

                    beanClass = targetClass;
                    beanInfo = ParserUtil.getBeanInfo(targetType.reflectType());
                    // eleType belongs to the enclosing array/collection and is restored by popupNodeValue when this bean
                    // closes; left set, it typed every nested bean/map/collection reached through an Object property.
                    eleType = null;

                    bean = beanInfo.createBeanResult();
                    nodeValueQueue.add(bean);

                    if (unknownWrapper) {
                        // Same guard as the StAX reader: remembered until the element ends, when a text-only body
                        // (no property child cleared it) is the unwrapped-bean shape and is rejected.
                        unknownWrapperBean = bean;
                        unknownWrapperType = propType;
                        unknownWrapperName = beanOrPropName;
                    }

                    beanInfoQueue.put(bean, beanInfo);

                    if (isFirstCall) {
                        resultHolder.setValue((T) bean);
                        isFirstCall = false;
                    }

                    propInfo = null;
                    propType = null;

                    break;
                }

                case MAP: {
                    // A container does not decide whether type attributes are used: as on the StAX and DOM readers, the first bean
                    // element outside an already deciding bean does (see the ENTITY end), whatever the container carries.

                    if (targetType == null || !targetType.isMap()) {
                        if ((eleType != null) && eleType.isMap()) {
                            targetType = eleType;
                        } else {
                            targetType = linkedHashMapType;
                        }

                        targetClass = targetType.javaType();
                    }

                    final Type<?> property = propType != null || propInfo == null ? propType : propInfo.jsonXmlType;
                    keyType = mapArgument(property, declaredTargetType, targetType, configuredElement, config, 0);
                    valueType = mapArgument(property, declaredTargetType, targetType, configuredElement, config, 1);

                    keyTypeQueue.add(keyType);
                    valueTypeQueue.add(valueType);
                    // As for a bean: an enclosing collection's element type must not type the values nested in this map.
                    eleType = null;

                    // Same creation as the StAX/DOM readers: Immutable* via a mutable stand-in (wrapped in finishContainer),
                    // EnumMap keyed by its enum.
                    final Tuple2<Function<Class<?>, Object>, Function<Object, Object>> mapCreatorAndConverter = mapCreatorAndConverter(targetClass, valueType,
                            scalarOverrides(config));

                    if (EnumMap.class.isAssignableFrom(targetClass)) {
                        map = newEnumMap(targetClass, keyType, XmlDeserConfig.class);
                    } else if (mapCreatorAndConverter != null) {
                        map = (Map<Object, Object>) mapCreatorAndConverter._1.apply(targetClass);
                        containerConverters.put(map, mapCreatorAndConverter._2);
                    } else {
                        map = newPropInstance(targetClass, containerAttribute);
                    }

                    nodeValueQueue.add(map);

                    if (isFirstCall) {
                        resultHolder.setValue((T) map);
                        isFirstCall = false;
                    }

                    propInfo = null;
                    propType = null;

                    break;
                }

                case ARRAY: {
                    // A container does not decide whether type attributes are used (see MAP above).

                    boolean untypedArray = false;
                    boolean configuredUntypedArray = false;

                    if (targetType == null || !targetType.isArray()) {
                        if ((eleType != null) && eleType.isArray()) {
                            targetType = eleType;
                        } else {
                            targetType = strArrayType;
                            untypedArray = true;
                        }

                        targetClass = targetType.javaType();
                    }

                    if (propType != null && (propType.isArray() || propType.isCollection()) && propType.elementType() != null
                            && !propType.elementType().isObject()) {
                        eleType = refinedItemType(propType.elementType(), targetType, configuredElement);
                        untypedArray = false;
                    } else if (propType == null && propInfo != null && propInfo.clazz.isArray() && !Object.class.equals(propInfo.clazz.getComponentType())) {
                        eleType = Type.of(propInfo.clazz.getComponentType());
                    } else if (!untypedArray && targetType.elementType() != null && !targetType.elementType().isObject()) {
                        // A declared array component is reified: it beats global element configuration, as on the
                        // StAX/DOM readers (config here made <e> children Integers that Long[] could not hold).
                        eleType = targetType.elementType();
                    } else {
                        // The configured component types the open elements once, never a configured item's own elements.
                        if (configuredElement != null && !configuredElement.isObject()) {
                            eleType = configuredElement;
                            configuredUntypedArray = untypedArray;
                            untypedArray = false;
                        } else {
                            // must match the StAX/DOM siblings: forcing String for an Object[] target made the
                            // String[] placeholder drive the final conversion and dropped per-element type info.
                            eleType = targetType.isArray() ? targetType.elementType() : strType;
                        }
                    }

                    if (declaredTargetType != null && declaredTargetType.isArray() && !untypedArray) {
                        // Metadata never narrows a declared array class (the placeholder below is the declared array); its
                        // refined component, or the configured component of an open slot, still types the items.
                        final Type<?> itemOverride = arrayItemType(declaredTargetType, refinedTargetType, configuredElement);
                        if (itemOverride != null) {
                            eleType = itemOverride;
                        }
                    }

                    eleTypeQueue.add(eleType);
                    final XmlDeserConfig arrayItemConfig = itemConfig(config, declaredTargetType, eleType);
                    containerItemConfigQueue.add(arrayItemConfig == config ? null : arrayItemConfig);
                    // The component the array's JSON text converts its elements with (see readArrayText), popped at the end.
                    arrayTextComponentQueue.add(declaredTargetType != null && declaredTargetType.isArray() && !untypedArray
                            ? arrayComponentOverride(declaredTargetType, refinedTargetType, configuredElement)
                            : textComponent(eleType, targetType));

                    // The shared placeholders mark an <array> without a declared type, so endElement can infer or apply
                    // configuredArrayType from the elements. A typed array keeps its DECLARED component.
                    array = configuredUntypedArray ? CONFIGURED_UNTYPED_ARRAY_PLACEHOLDER
                            : (untypedArray && eleType == strType ? UNTYPED_ARRAY_PLACEHOLDER
                                    : N.newArray(untypedArray ? eleType.javaType() : targetType.javaType().getComponentType(), 0));
                    nodeValueQueue.add(array);

                    coll = new ArrayList<>();
                    nodeValueQueue.add(coll);

                    if (isFirstCall) {
                        isFirstCall = false;
                    }

                    propInfo = null;
                    propType = null;

                    break;
                }

                case COLLECTION: {
                    // A container does not decide whether type attributes are used (see MAP above).
                    collectionTextDeclaredType = isFirstCall ? null : declaredTargetType;

                    if (targetType == null || !targetType.isCollection()) {
                        if ((eleType != null) && Collection.class.isAssignableFrom(eleType.javaType())) {
                            targetType = eleType;
                        } else {
                            targetType = listType;
                        }

                        targetClass = targetType.javaType();
                    }

                    if (propType != null && propType.parameterTypes().size() == 1 && Collection.class.isAssignableFrom(propType.javaType())
                            && !propType.parameterTypes().get(0).isObject()) {
                        // The container's metadata may name a specialized item (a LinkedMultiValueMap in a declared
                        // List<Map<String, Object>>): child elements construct it as compact text does.
                        eleType = refinedItemType(propType.parameterTypes().get(0), targetType, configuredElement);
                    } else if (propType == null && propInfo != null && propInfo.jsonXmlType.parameterTypes().size() == 1
                            && !propInfo.jsonXmlType.parameterTypes().get(0).isObject()) {
                        eleType = refinedItemType(propInfo.jsonXmlType.parameterTypes().get(0), targetType, configuredElement);
                    } else {
                        // The configured component types the open elements once (never a configured item's own elements), and a
                        // requested container element (List<Object[]> at the root) keeps its shape with the configuration inside it.
                        if (applicableElementType(configuredElement, declaredTargetType) != null) {
                            eleType = configuredElement;
                        } else if (targetType.elementType() != null && !targetType.elementType().isObject()) {
                            eleType = targetType.elementType();
                        } else {
                            eleType = defaultValueType;
                        }
                    }

                    eleTypeQueue.add(eleType);
                    final XmlDeserConfig collItemConfig = itemConfig(config, declaredTargetType, eleType);
                    containerItemConfigQueue.add(collItemConfig == config ? null : collItemConfig);

                    // Same creation as the StAX/DOM readers: Immutable* via a mutable stand-in, wrapped in finishContainer.
                    final Tuple2<Function<Class<?>, Object>, Function<Object, Object>> collCreatorAndConverter = collectionCreatorAndConverter(targetClass,
                            true);

                    if (collCreatorAndConverter != null) {
                        coll = (Collection<Object>) collCreatorAndConverter._1.apply(targetClass);
                        containerConverters.put(coll, collCreatorAndConverter._2);
                    } else {
                        coll = newPropInstance(targetClass, containerAttribute);
                    }

                    nodeValueQueue.add(coll);

                    if (isFirstCall) {
                        resultHolder.setValue((T) coll);
                        isFirstCall = false;
                    }

                    propInfo = null;
                    propType = null;

                    break;
                }

                case PROPERTY: {
                    if (bean == unknownWrapperBean) {
                        unknownWrapperBean = null; // a child element: the wrapper holds properties, not text
                    }

                    if (!isTagByPropertyName) {
                        //noinspection DataFlowIssue
                        beanOrPropName = attrs.getValue(XmlConstants.NAME);

                        if (beanOrPropName == null) {
                            throw new ParsingException("Missing '" + XmlConstants.NAME + "' attribute on XML element: " + qName);
                        }

                        beanOrPropNameQueue.add(beanOrPropName);
                    }

                    if (beanInfo == null) {
                        // A property of a bean-shaped element read as a map (see BeanShapedMap): an open entry, typed by
                        // configuration or by its own approved type attribute.
                        propInfo = null;
                        if (mapIgnoredPropNames != null && mapIgnoredPropNames.contains(beanOrPropName)) {
                            inIgnorePropRefCount = 1;
                            break;
                        }
                        final Type<?> attributeType = typeAttributeOf(attrs);
                        final Type<?> effectiveMeta = checkedTypeInfo && ignoreTypeInfo ? null : attributeType;
                        final Type<?> configured = hasPropTypes ? config.getValueType(beanOrPropName) : null;
                        declaredSlotType = configured != null ? configured : defaultValueType;
                        propType = configured != null ? configured
                                : effectiveMeta != null ? refineDeclaredSchema(defaultValueType, effectiveMeta) : defaultValueType;
                        propType = withSlotMapTypes(declaredSlotType, withSlotComponent(declaredSlotType, propType, config.getElementType()), config);
                        valueMetadata = effectiveMeta;
                        typeAttributeChecked = true;

                        break;
                    }

                    propInfo = beanInfo.getPropInfo(beanOrPropName);
                    ignoredClassPropNames = config.getIgnoredPropNames(beanClass);

                    // Test the resolved property name too: getPropInfo also matches case and snake-case variants.
                    if (N.notEmpty(ignoredClassPropNames)
                            && (ignoredClassPropNames.contains(beanOrPropName) || (propInfo != null && ignoredClassPropNames.contains(propInfo.name)))) {
                        inIgnorePropRefCount = 1;

                        break;
                    }

                    if (propInfo == null) {
                        if (ignoreUnmatchedProperty) {
                            inIgnorePropRefCount = 1;
                            break;
                        } else {
                            throw new ParsingException("Unknown property element: " + beanOrPropName + " for class: " + beanClass.getCanonicalName());
                        }
                    }

                    // keep the declared (parameterized) property type when the attribute names its class.
                    propType = hasPropTypes ? config.getValueType(beanOrPropName) : null;
                    propConfigured = propType != null;

                    if (!propConfigured) {
                        // Review 2026-11-28: as the DOM reader - a serializable property ignores its type attribute, and the
                        // element is read with the JSON/XML type's class, not propInfo.clazz (the @Type Java class, which
                        // differs when @Type and @JsonXmlField(type) disagree and then dropped a declared List<Long>).
                        if (ignoresTypeAttribute(propInfo.jsonXmlType) || (ignoreTypeInfo && !hasAbstractComponent(propInfo.jsonXmlType))) {
                            propType = propInfo.jsonXmlType;
                        } else {
                            final Type<?> propAttrType = typeAttributeOf(attrs, propInfo.jsonXmlType);
                            final Class<?> concreteClass = getConcreteClass(propAttrType == null ? null : propAttrType.javaType(),
                                    propInfo.jsonXmlType.javaType());
                            propType = hasAbstractComponent(propInfo.jsonXmlType) ? resolveItemType(propInfo.jsonXmlType, concreteClass, propAttrType)
                                    : keepDeclaredType(propInfo.jsonXmlType, concreteClass);
                        }
                    }

                    // Array metadata must not close an originally open array slot: configuration types the elements
                    // while the property's own declared runtime (Object[]) is constructed. Preserve explicit setValueType overrides.
                    if (!propConfigured) {
                        propType = openArrayDestination(propInfo.jsonXmlType, propType, config.getElementType());
                    }

                    if ((propType == null) || propType.javaType() == Object.class) {
                        propType = defaultValueType;
                    }

                    break;
                }

                case ELEMENT: {
                    if (eleType == null || coll == null) {
                        throw new ParsingException("Element <" + nodeName + "> is only allowed inside an array or collection element");
                    }

                    // Reuse the container-level itemConfig computed once in case ARRAY/COLLECTION instead of copying config per <e>.
                    final XmlDeserConfig elementConfig = containerItemConfigQueue.isEmpty() ? null
                            : containerItemConfigQueue.get(containerItemConfigQueue.size() - 1);
                    final boolean configuredItem = elementConfig != null;
                    configuredItemQueue.add(configuredItem);
                    if (configuredItem) {
                        configQueue.add(config);
                        config = elementConfig;
                    }

                    final Type<?> elementSlot = eleType.isString() && nodeValueQueue.size() >= 2
                            && nodeValueQueue.get(nodeValueQueue.size() - 2) == UNTYPED_ARRAY_PLACEHOLDER ? defaultValueType : eleType;
                    declaredSlotType = elementSlot;

                    // One resolution of the item's type attribute serves its concrete class, its item type and the approval
                    // check at the end of startElement (resolving the attribute at each use parsed it two or three times).
                    final Type<?> itemAttr = typeAttributeOf(attrs, elementSlot);
                    final Class<?> itemAttrClass = itemAttr == null ? null : ClassUtil.wrapPrimitive(itemAttr.javaType());
                    propType = openArrayDestination(elementSlot,
                            resolveItemType(elementSlot, getConcreteClass(itemAttrClass, elementSlot.javaType()), itemAttr), config.getElementType());

                    if ((propType == null) || propType.javaType() == Object.class) {
                        propType = defaultValueType;
                    }

                    break;
                }

                case KEY: {
                    // a second key after the entry's value was put
                    if (keyType == null || entryKeyMarkQueue.isEmpty() || entryValueSeenQueue.get(entryValueSeenQueue.size() - 1)) {
                        throw new ParsingException(MALFORMED_MAP_ENTRY);
                    }

                    // keep the declared key type (the enum key of an EnumMap) when the attribute names its class.
                    final Class<?> keyAttrClass = typeAttributeClassOf(attrs, keyType);
                    propType = keepDeclaredType(keyType,
                            getConcreteClass(keyAttrClass == null ? null : ClassUtil.wrapPrimitive(keyAttrClass), keyType.javaType()));

                    if ((propType == null) || propType.javaType() == Object.class) {
                        propType = defaultKeyType;
                    }

                    break;
                }

                case VALUE: {
                    checkEntryHasKey();

                    // a map value written with type info carries its RAW runtime type
                    // (`type="java.util.EnumMap<Object, Object>"`, `type="ImmutableList<Object>"`); Type.of(concrete class) dropped
                    // the key enum of a declared EnumMap<K, V> value and the element type of a declared ImmutableList<E> value.
                    final Object key = hasPropTypes ? keyQueue.get(keyQueue.size() - 1) : null;
                    final Type<?> configuredValueType;
                    if (key == null) {
                        configuredValueType = null;
                    } else {
                        // A scalar override on a declared list value names its element type.
                        final Class<?> mapClass = map instanceof ListValuedMapGuard guard ? guard.unwrap().getClass() : map.getClass();
                        configuredValueType = elementOverride(mapClass, valueType, config.getValueType(N.toString(key)));
                    }

                    if (configuredValueType != null) {
                        propType = configuredValueType;
                        explicitObjectOverride = propType.javaType() == Object.class;
                    } else {
                        final Class<?> valAttrClass = typeAttributeClassOf(attrs, valueType);
                        propType = keepDeclaredType(valueType,
                                getConcreteClass(valAttrClass == null ? null : ClassUtil.wrapPrimitive(valAttrClass), valueType.javaType()));
                    }

                    // Array metadata must not close an originally open array slot: configuration types the elements
                    // while the map's own declared value runtime (Object[]) is constructed. A configured type is the
                    // entry's declaration: a configured String[] is constructed, not the map's Integer[].
                    propType = openArrayDestination(configuredValueType != null ? configuredValueType : valueType, propType, config.getElementType());

                    if ((propType == null) || propType.javaType() == Object.class) {
                        propType = defaultValueType;
                    }

                    break;
                }

                case ENTRY: {
                    if (map == null) {
                        throw new ParsingException("Element <" + nodeName + "> is only allowed inside a map element");
                    }

                    entryKeyMarkQueue.add(keyQueue.size());
                    entryValueSeenQueue.add(Boolean.FALSE);

                    break;
                }

                default:
                    throw new ParsingException("only array, collection, map and bean nodes are supported: " + nodeName); //NOSONAR
            }

            if (isFirstCall) {
                throw new ParsingException("only array, collection, map and bean nodes are supported: " + nodeName);
            }

            // The declared slot is remembered before metadata refinement: an originally open Object slot stays
            // open to global element configuration when the value's text is read (readValueText).
            if (!(nodeType == NodeType.PROPERTY && beanInfo == null) && nodeType != NodeType.ELEMENT) {
                declaredSlotType = propType;
            }

            // Ignored properties remain opaque. The Object-slot bean path already checked this element's type attribute;
            // other paths still need this final approval check (reusing the type they resolved above, if any).
            if (inIgnorePropRefCount == 0 && !typeAttributeChecked) {
                final Type<?> attributeType = typeAttributeOf(attrs, propType != null ? propType : (propInfo != null ? propInfo.jsonXmlType : null));
                final Type<?> payloadType = optionalPayload(propType);
                // Container children refine metadata themselves. Keep their original open slots until configuration
                // precedence is decided; text-only wrappers refine in readValueText instead.
                if (payloadType == null || !(payloadType.isCollection() || payloadType.isMap() || payloadType.isArray())) {
                    propType = refineObjectWrapper(propType, attributeType);
                    // An open Object slot (including a wrapper's Object payload) adopts container metadata as an
                    // open mutable schema instead of dropping it; global element configuration still overrides the
                    // adopted component, while a declared component keeps its precedence.
                    Type<?> refined = payloadType != null && payloadType.isObject() ? refineDeclaredSchema(propType, attributeType) : propType;

                    if (explicitObjectOverride && refined != propType
                            && !(refined.isMap() || refined.isCollection() || refined.isArray() || refined.isBean())) {
                        // An explicit Object value-type override is open scalar text: a scalar attribute does not type it, as
                        // on the StAX and DOM readers (container and bean metadata still shape a nested element).
                        refined = propType;
                    } else if (explicitObjectOverride && refined != propType && refined.isBean()) {
                        // Bean metadata under the override shapes a nested element only: text stays open scalar text, as on the
                        // StAX and DOM readers (it was converted with the bean class: "Can't parse", or a bean from JSON text).
                        overrideTextType = propType;
                    }

                    propType = withSlotComponent(declaredSlotType, refined, config.getElementType());
                }
                // The global map types fill a declared map slot's open arguments ahead of the metadata's.
                propType = withSlotMapTypes(declaredSlotType, propType, config);
                if (nodeType == NodeType.KEY || nodeType == NodeType.VALUE || nodeType == NodeType.ELEMENT || nodeType == NodeType.PROPERTY) {
                    valueMetadata = attributeType;
                }
            }
            nodeTypeQueue.add(nodeType);
            valueChildSeenQueue.add(false);
            optionalWrapperQueue.add(null);
            if (isNull && inIgnorePropRefCount == 0
                    && (nodeType == NodeType.PROPERTY || nodeType == NodeType.ELEMENT || nodeType == NodeType.KEY || nodeType == NodeType.VALUE)) {
                inNullValueRefCount = 1;
            }
        }

        /**
         * @throws ParsingException if array content cannot be parsed, a map entry has missing or duplicate components, or the closing node has an unsupported type
         */
        @SuppressWarnings("unchecked")
        @Override
        public void endElement(final String namespaceURI, final String localName, final String qName) throws ParsingException {
            if (inNullValueRefCount > 1) {
                inNullValueRefCount--;
                return;
            }
            if (inNullValueRefCount == 1) {
                inNullValueRefCount = 0;
                if (nullStructuredValue) {
                    nullStructuredValue = false;
                    eleValue = null;
                    return;
                }
            }
            if (inIgnorePropRefCount > 1) {
                inIgnorePropRefCount--;

                return;
            }

            if (rootIsNull) {
                // The end of the null root: nothing was pushed for it, the result stays null.
                inIgnorePropRefCount = 0;

                return;
            }

            nodeName = Strings.isEmpty(localName) ? qName : localName;
            beanOrPropName = nodeName;

            final NodeType nodeType = nodeTypeQueue.remove(nodeTypeQueue.size() - 1);
            // A completed child can itself be null. Presence, rather than eleValue != null, distinguishes
            // that result from a scalar wrapper whose text still needs decoding.
            final boolean valueChildSeen = valueChildSeenQueue.removeAt(nodeTypeQueue.size());
            final Type<?> optionalWrapper = optionalWrapperQueue.remove(nodeTypeQueue.size());

            switch (nodeType) {
                case ENTITY: {

                    if (!isTagByPropertyName) {
                        beanOrPropName = beanOrPropNameQueue.remove(beanOrPropNameQueue.size() - 1);
                    }

                    if (bean == unknownWrapperBean) {
                        unknownWrapperBean = null;

                        if (Strings.isNotBlank(sb)) {
                            throw unexpectedBeanWrapper(unknownWrapperName, unknownWrapperType, null);
                        }
                    }

                    if (nodeValueQueue.get(nodeValueQueue.size() - 1) instanceof BeanShapedMap sink && sink.properties.isEmpty() && Strings.isNotBlank(sb)) {
                        // Text instead of properties: the element is no bean-shaped element, so its unknown name is reported as before.
                        throw noBeanClassFound(nodeName, inputType);
                    }

                    popupNodeValue();

                    // The bean element that decided how property names and type attributes are written has ended: its next
                    // sibling (another item of a root array, collection or map) decides again, as each item does on the StAX
                    // and DOM readers. The decision stuck for the whole document, so an item's type attribute was ignored
                    // whenever an earlier item had none.
                    if (nodeTypeQueue.size() == typeInfoDecisionDepth) {
                        checkedPropNameTag = false;
                        checkedTypeInfo = false;
                        isTagByPropertyName = false;
                        ignoreTypeInfo = false;
                        typeInfoDecisionDepth = -1;
                    }

                    break;
                }

                case ARRAY: {
                    final Type<?> textComponent = arrayTextComponentQueue.remove(arrayTextComponentQueue.size() - 1);
                    final Object placeholder = nodeValueQueue.get(nodeValueQueue.size() - 2);

                    if (!coll.isEmpty()) {
                        array = collectionToArray(coll,
                                placeholder == CONFIGURED_UNTYPED_ARRAY_PLACEHOLDER ? configuredArrayType(coll, eleTypeQueue.get(eleTypeQueue.size() - 1))
                                        : (placeholder == UNTYPED_ARRAY_PLACEHOLDER ? inferArrayType(coll) : Type.of(placeholder.getClass())));
                    } else if (Strings.isNotBlank(sb)) {
                        // The shared array reader: the configured component reaches the open elements nested in the items
                        // (Object[][] with a configured Long), as on the standard readers.
                        array = readArrayText(sb.toString(), targetType, textComponent, config);

                        if (array == null) {
                            throw new ParsingException("Cannot parse array content: " + sb);
                        }
                    } else {
                        // Whitespace-only content (the pretty-printed empty array): keep the empty placeholder
                        // pushed in startElement rather than trusting the `array` field's leftover value.
                        array = placeholder;

                        if (array == UNTYPED_ARRAY_PLACEHOLDER || array == CONFIGURED_UNTYPED_ARRAY_PLACEHOLDER) {
                            array = new String[0];
                        }
                    }

                    if (nodeTypeQueue.isEmpty()) {
                        resultHolder.setValue((T) array);
                    }

                    nodeValueQueue.remove(nodeValueQueue.size() - 1);

                    // The slot at the new top of nodeValueQueue still holds the empty placeholder array
                    // created in startElement. Replace it with the freshly populated `array` so that
                    // popupNodeValue() assigns the actual elements to the enclosing bean/collection/map.
                    // Without this, a nested array would be set as an empty array on its parent.
                    nodeValueQueue.set(nodeValueQueue.size() - 1, array);

                    array = null;

                    popupNodeValue();

                    break;
                }

                case COLLECTION: {
                    if (coll.isEmpty() && Strings.isNotBlank(sb)) {
                        // JSON text form <list>[1, 2, 3]</list>, as the StAX reader accepts it. targetType is still this
                        // collection's own type here: a child element would have made coll non-empty.
                        final Object parsed = parseJsonCollectionText(sb.toString(), eleTypeQueue.get(eleTypeQueue.size() - 1), targetType, targetClass,
                                collectionTextDeclaredType, config);

                        if (parsed != null) {
                            if (canReuseCompactContainer(targetClass)) {
                                replaceContainer(parsed);
                            } else {
                                coll.addAll((Collection<Object>) parsed);
                            }
                        }
                    }

                    finishContainer();
                    popupNodeValue();

                    break;
                }

                case MAP: {
                    final Map<Object, Object> closing = (Map<Object, Object>) nodeValueQueue.get(nodeValueQueue.size() - 1);
                    final String compactText = closing.isEmpty() ? sb.toString() : null;
                    if (compactText != null && isCompactMapText(compactText)) {
                        // The compact JSON form of the map itself, as the StAX and DOM readers read it. The key and value types
                        // resolved at the start apply (at the root an explicit global type ahead of the requested arguments, as
                        // for entries). The text reader already creates and converts the requested implementation.
                        final Object parsed = readContainerText(compactText,
                                compactMapSchema(true, null, keyTypeQueue.get(keyTypeQueue.size() - 1), valueTypeQueue.get(valueTypeQueue.size() - 1)),
                                targetClass, config);
                        if (canReuseCompactContainer(targetClass)) {
                            replaceContainer(parsed);
                        } else {
                            closing.putAll((Map<?, ?>) parsed);
                        }
                    }

                    finishContainer();
                    popupNodeValue();

                    break;
                }

                case PROPERTY: {
                    if (inIgnorePropRefCount == 1) {
                        inIgnorePropRefCount--;

                        if (!isTagByPropertyName) {
                            beanOrPropNameQueue.remove(beanOrPropNameQueue.size() - 1);
                        }

                        eleValue = null;
                        propInfo = null;
                        propType = null;
                        declaredSlotType = null;

                        break;
                    }

                    if (!isTagByPropertyName) {
                        beanOrPropName = beanOrPropNameQueue.remove(beanOrPropNameQueue.size() - 1);
                    }

                    if (beanInfo == null) {
                        // A property of a bean-shaped element read as a map (see BeanShapedMap).
                        final Map<String, Object> sink = ((BeanShapedMap) nodeValueQueue.get(nodeValueQueue.size() - 1)).properties;

                        if (!valueChildSeen) {
                            sink.put(beanOrPropName, isNull ? null : readValueText(propType, declaredSlotType, valueMetadata, sb.toString(), config));
                        } else {
                            sink.put(beanOrPropName, optionalWrapper == null ? eleValue : wrapOptional(optionalWrapper, eleValue));

                            eleValue = null;
                        }

                        propInfo = null;
                        propType = null;
                        declaredSlotType = null;

                        break;
                    }

                    propInfo = beanInfo.getPropInfo(beanOrPropName);

                    // for propInfo is null if it's unknown property
                    if (propInfo != null && propInfo.jsonXmlExpose != JsonXmlField.Direction.SERIALIZE_ONLY) {
                        if (!valueChildSeen) {
                            if (isNull) {
                                propInfo.setPropValue(bean, null);
                            } else {
                                // A configured value type is the declared slot remembered before metadata refinement, and it
                                // routes the text as on the StAX and DOM readers, which do not refine a configured type with the
                                // attribute first (an Object configuration under Optional metadata stays scalar text).
                                final Type<?> routingType = propConfigured ? declaredSlotType : propType;
                                propInfo.setPropValue(bean, propInfo.hasFormat
                                        || !(routingType.isMap() || routingType.isCollection() || routingType.isArray() || routingType.isOptionalOrNullable())
                                                ? readPropertyText(propInfo, propConfigured ? declaredSlotType : null, valueMetadata,
                                                        !ignoreTypeInfo && !propConfigured, sb.toString(), config)
                                                : readValueText(propType, declaredSlotType, valueMetadata, sb.toString(), config));
                            }
                        } else {
                            propInfo.setPropValue(bean, optionalWrapper == null ? eleValue : wrapOptional(optionalWrapper, eleValue));

                            eleValue = null;
                        }
                    }

                    propInfo = null;
                    propType = null;
                    declaredSlotType = null;

                    break;
                }

                case ELEMENT: {

                    if (!valueChildSeen) {
                        if (isNull) {
                            coll.add(null);
                        } else {
                            coll.add(readValueText(propType, declaredSlotType, valueMetadata, sb.toString(), config));
                        }
                    } else {
                        coll.add(optionalWrapper == null ? eleValue : wrapOptional(optionalWrapper, eleValue));
                        eleValue = null;
                    }

                    propType = null;
                    declaredSlotType = null;

                    if (configuredItemQueue.remove(configuredItemQueue.size() - 1)) {
                        config = configQueue.remove(configQueue.size() - 1);
                    }

                    break;
                }

                case KEY: {
                    if (keyQueue.size() != entryKeyMarkQueue.get(entryKeyMarkQueue.size() - 1)) {
                        throw new ParsingException(MALFORMED_MAP_ENTRY); // a second key in the same entry
                    }

                    if (!valueChildSeen) {
                        if (isNull) {
                            keyQueue.add(null);
                        } else {
                            keyQueue.add(readKeyText(propType, declaredSlotType, valueMetadata, sb.toString(), config));
                        }
                    } else {
                        keyQueue.add(optionalWrapper == null ? eleValue : wrapOptional(optionalWrapper, eleValue));
                        eleValue = null;
                    }

                    propType = null;
                    declaredSlotType = null;

                    if (mapIgnoredPropNames != null) {
                        final Object latestKey = keyQueue.get(keyQueue.size() - 1);
                        // A null key is ignored under the name it is written as ("null"), as in the StAX and DOM readers.
                        if (mapIgnoredPropNames.contains(latestKey == null ? NULL_STRING : latestKey.toString())) {
                            inIgnorePropRefCount = 1;
                            inIgnoredEntry = true;
                            ignoredEntryValueSeen = false;
                        }
                    }

                    break;
                }

                case VALUE: {
                    entryValueSeenQueue.set(entryValueSeenQueue.size() - 1, Boolean.TRUE);

                    if (inIgnorePropRefCount == 1) {
                        inIgnorePropRefCount--;

                        eleValue = null;
                        propType = null;
                        declaredSlotType = null;

                        break;
                    }

                    checkEntryHasKey();

                    if (!valueChildSeen) {
                        if (isNull) {
                            map.put(keyQueue.remove(keyQueue.size() - 1), null);
                        } else {
                            map.put(keyQueue.remove(keyQueue.size() - 1), readValueText(overrideTextType != null ? overrideTextType : propType,
                                    declaredSlotType, valueMetadata, sb.toString(), config));
                        }
                    } else {
                        map.put(keyQueue.remove(keyQueue.size() - 1), optionalWrapper == null ? eleValue : wrapOptional(optionalWrapper, eleValue));
                        eleValue = null;
                    }

                    propType = null;
                    declaredSlotType = null;

                    break;
                }

                case ENTRY:
                    // If the key of this entry was marked to be ignored (inIgnorePropRefCount set to 1 at the end of
                    // the <key> element), the matching <value> element was skipped wholesale by the inIgnorePropRefCount
                    // increment/decrement in startElement/endElement, so the VALUE case never got a chance to reset the
                    // flag or to drain the key that was pushed onto keyQueue. Reset both here at the entry boundary;
                    // otherwise the flag stays set and every following entry is silently swallowed.
                    final boolean valueSeen = entryValueSeenQueue.remove(entryValueSeenQueue.size() - 1);

                    if (inIgnorePropRefCount == 1) {
                        if (inIgnoredEntry && !ignoredEntryValueSeen) {
                            throw new ParsingException(MALFORMED_MAP_ENTRY); // an ignored key without a value
                        }

                        inIgnoredEntry = false;
                        inIgnorePropRefCount--;
                        keyQueue.remove(keyQueue.size() - 1);
                    } else if (!valueSeen) {
                        throw new ParsingException(MALFORMED_MAP_ENTRY); // an empty entry, or a key without a value
                    }

                    if (keyQueue.size() != entryKeyMarkQueue.remove(entryKeyMarkQueue.size() - 1)) {
                        throw new ParsingException(MALFORMED_MAP_ENTRY); // defensive: the checks above cover every known shape
                    }

                    // Entry text belongs to its key/value. If every entry was ignored, stale JSON-looking text
                    // must not be reparsed as the enclosing map's compact representation.
                    sb.setLength(0);
                    break;

                default:
                    throw new ParsingException("only array, collection, map and bean nodes are supported: " + nodeName);
            }
        }

        @Override
        public void characters(final char[] buffer, final int offset, final int count) {
            //noinspection StatementWithEmptyBody
            if (inIgnorePropRefCount > 0 || inNullValueRefCount > 0) {
                // ignore.
            } else {
                sb.append(buffer, offset, count);
            }
        }

        /**
         * Verifies that the current {@code <value>} follows exactly one {@code <key>} of the same entry.
         *
         * @throws ParsingException if the value has no key, or is not inside an entry at all
         */
        private void checkEntryHasKey() throws ParsingException {
            if (map == null || entryKeyMarkQueue.isEmpty() || keyQueue.size() != entryKeyMarkQueue.get(entryKeyMarkQueue.size() - 1) + 1) {
                throw new ParsingException(MALFORMED_MAP_ENTRY);
            }
        }

        /**
         * Replaces the just-closed map/collection on top of the value stack by its {@code Immutable*} wrapper when it
         * is the mutable stand-in created for an immutable target; the root result is re-pointed as well.
         */
        @SuppressWarnings("unchecked")
        private void finishContainer() {
            if (containerConverters.isEmpty() || nodeValueQueue.isEmpty()) {
                return;
            }

            final int top = nodeValueQueue.size() - 1;
            final Object container = nodeValueQueue.get(top);
            final Function<Object, Object> converter = containerConverters.remove(container);

            if (converter != null) {
                final Object converted = converter.apply(container);

                nodeValueQueue.set(top, converted);

                if (resultHolder.value() == container) {
                    resultHolder.setValue((T) converted);
                }
            }
        }

        /** Installs an already converted compact-text result in place of its unused structured-content destination. */
        @SuppressWarnings("unchecked")
        private void replaceContainer(final Object replacement) {
            final Object previous = nodeValueQueue.set(nodeValueQueue.size() - 1, replacement);
            containerConverters.remove(previous);
            if (resultHolder.value() == previous) {
                resultHolder.setValue((T) replacement);
            }
        }

        /**
         * Pops the just-closed node off the value stack and makes the enclosing node current again.
         *
         * <p>A popped bean is finished first (which, for records, builders and other immutable beans,
         * produces a new object), and the finished value is what the enclosing bean, collection or map
         * receives. The element/key/value type stacks are unwound in step with the value stack.</p>
         * @throws ParsingException if the closing element has no corresponding value on the node stack
         */
        @SuppressWarnings("unchecked")
        private void popupNodeValue() throws ParsingException {
            eleValue = nodeValueQueue.remove(nodeValueQueue.size() - 1);

            if (eleValue == null) {
                throw new ParsingException("Unexpected empty node value for element: " + nodeName);
            }

            beanInfo = beanInfoQueue.remove(eleValue);

            if (beanInfo != null) {
                beanClass = beanInfo.clazz;

                if (resultHolder.value() == bean) {
                    bean = beanInfo.finishBeanResult(bean);
                    resultHolder.setValue((T) bean);
                } else {
                    bean = beanInfo.finishBeanResult(bean);
                }

                // For immutable beans/records/builders finishBeanResult returns a NEW finished object,
                // so the popped intermediate held in eleValue is stale. Re-point eleValue at the finished
                // bean so the enclosing bean/collection/map consumes the finished value, not the intermediate.
                eleValue = bean;
            } else if (eleValue instanceof BeanShapedMap sink) {
                eleValue = sink.properties;
            } else if (eleValue instanceof Map) {
                keyTypeQueue.remove(keyTypeQueue.size() - 1);
                valueTypeQueue.remove(valueTypeQueue.size() - 1);
            } else if (eleValue.getClass().isArray() || eleValue instanceof Collection) {
                eleTypeQueue.remove(eleTypeQueue.size() - 1);
                containerItemConfigQueue.remove(containerItemConfigQueue.size() - 1);
            }

            if (!nodeValueQueue.isEmpty()) {
                final Object next = nodeValueQueue.get(nodeValueQueue.size() - 1);
                beanInfo = beanInfoQueue.get(next);

                if (beanInfo != null) {
                    bean = next;
                    beanClass = beanInfo.clazz;
                    // Back inside a bean: the element type of the array/collection that just closed no longer applies.
                    eleType = null;
                } else if (next instanceof BeanShapedMap sink) {
                    // Back inside a bean-shaped element read as a map (see BeanShapedMap): its remaining properties are
                    // entries of the sink, which has no BeanInfo and no queued key/value types (treating it as a map
                    // popped the enclosing map's types, or failed on an empty queue inside a list item).
                    bean = sink;
                    beanClass = null;
                    eleType = null;
                } else {
                    targetClass = next instanceof ListValuedMapGuard guard ? guard.unwrap().getClass() : next.getClass();

                    if (next instanceof Collection) {
                        coll = ((Collection<Object>) next);

                        eleType = eleTypeQueue.get(eleTypeQueue.size() - 1);
                    } else if (next instanceof Map) {
                        map = ((Map<Object, Object>) next);

                        keyType = keyTypeQueue.get(keyTypeQueue.size() - 1);
                        valueType = valueTypeQueue.get(valueTypeQueue.size() - 1);
                        eleType = null;
                    }
                }
            }
        }

        /**
         * Resolves the current element's type attribute once. Concrete-class selection, item-type selection and the final
         * approval check at the end of {@code startElement} validate the same attribute text; the first call resolves it (a
         * disallowed name is rejected there, as before) and later calls in the same element reuse the result.
         *
         * @param attrs the element's attributes
         * @return the resolved type, or {@code null} when the attribute is absent or blank
         * @throws ParsingException if the type attribute names a class that is not allowed
         */
        private Type<?> typeAttributeOf(final Attributes attrs) throws ParsingException {
            return typeAttributeOf(attrs, null);
        }

        private Type<?> typeAttributeOf(final Attributes attrs, final Type<?> expectedType) throws ParsingException {
            if (!elementTypeAttributeResolved) {
                elementTypeAttribute = xmlParser.resolvePresentTypeAttribute(attrs == null ? null : attrs.getValue(XmlConstants.TYPE), expectedType);
                elementTypeAttributeResolved = true;
            }

            return elementTypeAttribute;
        }

        private Class<?> typeAttributeClassOf(final Attributes attrs, final Type<?> expectedType) throws ParsingException {
            final Type<?> type = typeAttributeOf(attrs, expectedType);

            return type == null ? null : type.javaType();
        }

        /**
         * The bean type named by the type attribute of a non-root element - a bean held in an Object or interface slot (a
         * property, a list item, a map key or value) - when it fits the slot, or {@code null}. It is used as the StAX reader
         * uses it, before node-name discovery, which searches a fixed package and cannot find a bean anywhere else. A class
         * that does not fit the slot's declared type is left to discovery, as on StAX. Once resolved, the attribute is not
         * checked against the approval policy again at the end of {@code startElement}.
         *
         * @param attrs the element's attributes
         * @param slotType the declared type of the slot the element fills (an interface type is not narrowed to a list here), or {@code null}
         * @return the bean type, or {@code null}
         * @throws ParsingException if the type attribute names a class that is not allowed
         */
        private Type<?> objectSlotBeanType(final Attributes attrs, final Type<?> slotType) throws ParsingException {
            if (isFirstCall || (checkedTypeInfo && ignoreTypeInfo)) {
                return null;
            }

            final Type<?> attributeType = typeAttributeOf(attrs, null);
            typeAttributeChecked = true;

            if (attributeType == null || !attributeType.isBean() || (slotType != null && !slotType.javaType().isAssignableFrom(attributeType.javaType()))) {
                return null;
            }

            return attributeType;
        }

        /**
         * Installs the deserialization configuration for one parse and caches the flags derived from it.
         *
         * @param config the deserialization configuration, must not be {@code null}
         */
        private void setConfig(final XmlDeserConfig config) {
            this.config = config;
            hasPropTypes = config.hasValueTypes();
            ignoreUnmatchedProperty = config.isIgnoreUnmatchedProperty();
            mapIgnoredPropNames = config.getIgnoredPropNames(Map.class);
        }

        /**
         * Clears every piece of parse state so this handler can be returned to the pool and reused.
         */
        private void reset() {
            resultHolder.setValue(null);
            Objectory.recycle(sb);
            sb = null;
            maxNodeStackDepth = 0;
            callerRootPackageHolder[0] = null;

            // Root parse context.
            nodeTypes = null;
            inputType = null;
            config = null;

            // Configuration-derived flags and ignored-name state.
            hasPropTypes = false;
            ignoreUnmatchedProperty = false;
            mapIgnoredPropNames = null;

            // Current bean/property metadata.
            beanInfo = null;
            propInfo = null;
            valueMetadata = null;

            beanOrPropNameQueue.clear();
            nodeTypeQueue.clear();
            // A rejected duplicate wrapper can leave partial frames; none may survive pooled-handler reuse.
            valueChildSeenQueue.clear();
            optionalWrapperQueue.clear();
            nodeValueQueue.clear();
            keyQueue.clear();

            nodeName = null;
            beanOrPropName = null;
            ignoredClassPropNames = null;
            bean = null;
            beanClass = null;
            array = null;
            coll = null;
            map = null;
            eleValue = null;
            targetType = null;
            collectionTextDeclaredType = null;
            arrayTextComponentQueue.clear();
            configuredItemQueue.clear();
            containerItemConfigQueue.clear();
            configQueue.clear();
            targetClass = null;
            eleType = null;
            propType = null;
            // A failed conversion can leave a user-defined type here; a pooled handler must release its class loader.
            declaredSlotType = null;
            keyType = null;
            valueType = null;
            eleTypeQueue.clear();
            keyTypeQueue.clear();
            valueTypeQueue.clear();
            beanInfoQueue.clear();
            containerConverters.clear();

            // Per-node parsing flags.
            isNull = false;
            checkedPropNameTag = false;
            checkedTypeInfo = false;
            isTagByPropertyName = false;
            ignoreTypeInfo = false;
            typeInfoDecisionDepth = -1;
            typeAttributeChecked = false;
            elementTypeAttribute = null;
            elementTypeAttributeResolved = false;
            propConfigured = false;
            overrideTextType = null;
            isFirstCall = true;
            inIgnorePropRefCount = 0;
            rootIsNull = false;
            inNullValueRefCount = 0;
            nullStructuredValue = false;
            inIgnoredEntry = false;
            ignoredEntryValueSeen = false;
            entryKeyMarkQueue.clear();
            entryValueSeenQueue.clear();
            unknownWrapperBean = null;
            unknownWrapperType = null;
            unknownWrapperName = null;
        }
    }
}
