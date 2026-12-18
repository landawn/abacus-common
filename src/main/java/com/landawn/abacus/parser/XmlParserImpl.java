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
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

import org.w3c.dom.Document;
import org.w3c.dom.Node;

import com.landawn.abacus.annotation.JsonXmlField;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.parser.ParserUtil.BeanInfo;
import com.landawn.abacus.parser.ParserUtil.PropInfo;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.type.Type.SerializationType;
import com.landawn.abacus.type.TypeFactory;
import com.landawn.abacus.util.BufferedXmlWriter;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.IOUtil;
import com.landawn.abacus.util.IdentityHashSet;
import com.landawn.abacus.util.MapEntity;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.NamingPolicy;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.SK;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Tuple.Tuple2;
import com.landawn.abacus.util.XmlUtil;
import com.landawn.abacus.util.cs;

/**
 * Implementation of the XmlParser interface providing XML serialization and deserialization capabilities.
 * This parser supports both StAX (Streaming API for XML) and DOM (Document Object Model) parsing modes.
 *
 * <p>The parser handles various Java types including:</p>
 * <ul>
 *   <li>Primitive types and their wrappers</li>
 *   <li>Arrays and Collections</li>
 *   <li>Maps and MapEntity objects</li>
 *   <li>JavaBeans with getter/setter methods</li>
 * </ul>
 *
 * <p>Key features:</p>
 * <ul>
 *   <li>Circular reference handling when {@code XmlSerConfig.setCircularReferenceSupported(true)} is set;
 *       with the default configuration no object identity is tracked and a cyclic graph is rejected with a
 *       {@link ParsingException} once {@link #MAX_SERIALIZATION_DEPTH} nested values have been written</li>
 *   <li>Type information preservation</li>
 *   <li>Pretty-printing support</li>
 *   <li>Flexible property naming policies</li>
 *   <li>Ignoring specific properties during serialization/deserialization</li>
 * </ul>
 *
 * <p>Format notes:</p>
 * <ul>
 *   <li>When {@link com.landawn.abacus.util.DateTimeFormat#LONG} is selected, built-in date, calendar and instant
 *       handlers use at least five characters for epoch milliseconds in XML element text. This distinguishes
 *       timestamps near the epoch from short date text. Embedded JSON uses ordinary numeric tokens.</li>
 *   <li>Compatible runtime container classes retain the declared generic parsing schema at roots, properties and
 *       nested values, even when metadata specifies conflicting generic arguments. Compatible metadata may
 *       refine individual {@code Object} arguments, including those inside nested containers, while specific
 *       declared arguments retain precedence. Compatible implementation hints inside type arguments also survive
 *       refinement, preserving nested identity-map membership and collection ordering. Declared maps and
 *       collections also retain compatible metadata arguments when an immutable runtime class requires
 *       mutable construction fallback. At a root collection, a configured element type overrides the target
 *       collection's generic element type, for both child-element and compact JSON-text representations. Nested
 *       property and map-value declarations retain their explicit element constraints; configuration fills their
 *       open {@code Object} components. A declared array component is reified, so it beats global element
 *       configuration for JSON text and for child elements, at the root and on map values: a {@code Long[]} target
 *       reads its elements as {@code Long} whatever {@code setElementType} says. Only an open {@code Object[]}
 *       component yields to configuration, and even then the array keeps its declared {@code Object} component
 *       type.
 *       A declared {@code Optional<T>} or {@code u.Nullable<T>} is retained while type metadata selects its held value's
 *       type. For map values, use type information or a specific {@code T} to preserve the distinction between a map and a list
 *       containing that map. Without either, both backends read a single map child inside an open or wrapped
 *       {@code Object} as a map and multiple direct value children as a list. An untyped array or collection child
 *       is a list item even when it is the only child; a typed child is the value itself.
 *       Fields inside a child map are part of that map, not separate values. Text between or after structured
 *       children of a wrapped value is ignored; text within each child remains part of its value.</li>
 *   <li>Untyped collection/array elements use ordinary maps, including in {@code MapEntity} properties and
 *       inside Optional/Nullable containers. StAX's standalone untyped {@code Object} payload in a
 *       {@code MapEntity} property retains its existing {@code MapEntity} interpretation.</li>
 *   <li>A present-null {@code u.Nullable} is rejected because XML cannot preserve its distinction from an
 *       empty Nullable. The check also applies inside embedded JSON payloads; empty Nullable values remain supported.</li>
 *   <li>A map entry is written as an element named after its key, so every key must be a valid XML element
 *       name (an NCName). A {@code Map<Integer, ?>} key, a key holding a space or markup, and a key holding
 *       {@code ':'} are rejected with a {@link ParsingException} instead of producing a document that no XML
 *       reader accepts. A {@code null} key is written as {@code <null>} and read back as the String "null".
 *       A {@code MapEntity}'s own entity name and its property names are checked the same way, as is a bean
 *       property whose custom name ({@code @JsonXmlField}, {@code @JSONField}, {@code @JsonProperty}) is not a
 *       valid element name - but only under the default {@code tagByPropertyName=true}, since
 *       {@link XmlSerConfig#setTagByPropertyName(boolean) tagByPropertyName=false} puts that name in attribute
 *       position, where markup is escaped instead. Under that setting the name is still rejected when it holds
 *       a character XML 1.0 cannot represent, because escaping turns such a character into a reference
 *       ({@code name="a&#x1;b"}) that no XML reader accepts. {@code AbacusXmlParser} applies both checks to a
 *       bean property name too.</li>
 *   <li>Text that XML 1.0 cannot carry (control characters other than tab, LF and CR, isolated surrogates,
 *       {@code U+FFFE} and {@code U+FFFF}) is rejected with a {@link ParsingException} when it is written as
 *       element text. The same characters inside an array or collection that is written as an embedded JSON
 *       payload survive instead, because the JSON escape represents them losslessly. NUL written directly as
 *       character element text is rejected, including a boxed Character.</li>
 *   <li>An array or collection whose elements are not all JSON-serializable is written element by element;
 *       a scalar element is wrapped in an {@code <e>} element so that consecutive scalars stay separate
 *       values instead of being concatenated into one text node. {@code e} is therefore reserved: a bean whose
 *       own element name is {@code e} is read back as text when it appears in an {@code Object}-typed mixed
 *       array or collection (a declared element type that is a bean, map or map entity is honoured). An
 *       {@code <e>} wrapper applies the same type-attribute approval policy as other elements; unapproved
 *       nonblank type names are rejected with a {@link ParsingException} on both backends.</li>
 *   <li>An empty element ({@code <s/>} or {@code <s></s>}) represents the empty string for a {@code String}
 *       or open {@code Object} property or map value. Both readers preserve it inside an {@code Optional},
 *       {@code Nullable} or {@code Holder}. The writer uses {@code isNull="true"} for an absent value.
 *       Scalar {@code <e>} wrappers inside arrays and collections also preserve empty strings.
 *       Enum codecs receive the empty token so an annotated enum can map {@code ""} to a value or reject
 *       it. Name-based enums return {@code null} for the empty token. The readers still differ for properties
 *       with a number format and for an {@code Object} property with a scalar {@code type} attribute when
 *       the root has none (L16 and L11 in {@code docs/xml_parser_limitation.txt}).</li>
 *   <li>A null-marked property or array/collection item ignores its entire text or nested payload, after
 *       validating its own type attribute. The StAX reader consumes through that value's matching end
 *       element so later properties/items remain aligned.</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * XmlParser parser = new XmlParserImpl(XmlParserType.StAX);
 *
 * // Serialize object to XML
 * MyBean bean = new MyBean();
 * String xml = parser.serialize(bean);
 *
 * // Deserialize XML to object
 * MyBean restored = parser.deserialize(xml, MyBean.class);
 *
 * // With configuration
 * XmlSerConfig config = new XmlSerConfig()
 *     .setPrettyFormat(true)
 *     .setWriteTypeInfo(false);
 * String xmlWithConfig = parser.serialize(bean, config);
 * }</pre>
 *
 * @see XmlParser
 * @see XmlSerConfig
 * @see XmlDeserConfig
 */
final class XmlParserImpl extends AbstractNativeXmlParser {

    /**
     * Constructs a new XmlParserImpl with the specified parser type and default configurations.
     *
     * @param parserType the XML parser type to use (StAX or DOM); must not be {@code null}
     * @throws IllegalArgumentException if {@code parserType} is {@code null}
     */
    XmlParserImpl(final XmlParserType parserType) {
        this(parserType, null, null);
    }

    /**
     * Constructs a new XmlParserImpl with the specified parser type and custom configurations.
     *
     * @param parserType the XML parser type to use (StAX or DOM); must not be {@code null}
     * @param xsc the XML serialization configuration; may be {@code null} for defaults
     * @param xdc the XML deserialization configuration; may be {@code null} for defaults
     * @throws IllegalArgumentException if {@code parserType} is {@code null}
     */
    XmlParserImpl(final XmlParserType parserType, final XmlSerConfig xsc, final XmlDeserConfig xdc) {
        super(parserType, xsc, xdc);
    }

    /**
     * Constructs a new XmlParserImpl with the specified parser type, custom configurations,
     * and an explicit allowlist of application classes permitted in XML {@code type} attributes.
     *
     * @param parserType the XML parser type to use (StAX or DOM); must not be {@code null}
     * @param xsc the XML serialization configuration; may be {@code null} for defaults
     * @param xdc the XML deserialization configuration; may be {@code null} for defaults
     * @param allowedTypeClasses application classes permitted in XML {@code type} attributes; must not be {@code null} or contain {@code null}
     * @throws IllegalArgumentException if {@code parserType} or {@code allowedTypeClasses} is {@code null}, or an approved XML type name is ambiguous
     * @throws NullPointerException if {@code allowedTypeClasses} contains a {@code null} element
     */
    XmlParserImpl(final XmlParserType parserType, final XmlSerConfig xsc, final XmlDeserConfig xdc, final java.util.Set<Class<?>> allowedTypeClasses)
            throws IllegalArgumentException, NullPointerException {
        super(parserType, xsc, xdc, allowedTypeClasses);
    }

    /** Per-thread serialization nesting depth counter (used as a single-element mutable int). */
    private static final ThreadLocal<int[]> SERIALIZATION_DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    /**
     * Writes an object to XML using the specified configuration and writer.
     * This is the main internal method that handles the serialization logic.
     *
     * @param obj the object to write
     * @param config the serialization configuration
     * @param indentation the current indentation string for pretty printing
     * @param serializedObjects set of already serialized objects for circular reference detection
     * @param bw the buffered XML writer
     * @param flush whether to flush the writer after writing
     * @throws ParsingException if the object type is not supported and the configuration requires failing on it, or if structured values are nested
     *         more than {@link #MAX_SERIALIZATION_DEPTH} levels deep on the current thread (the signature of a cyclic object graph when
     *         circular-reference support is disabled)
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    @Override
    protected void write(final Object obj, final XmlSerConfig config, final String indentation, final IdentityHashSet<Object> serializedObjects,
            final BufferedXmlWriter bw, final boolean flush) throws ParsingException, IOException {
        writeNative(obj, config, indentation, serializedObjects, bw, flush, null, true);
    }

    private void writeNative(final Object obj, final XmlSerConfig config, final String indentation, final IdentityHashSet<Object> serializedObjects,
            final BufferedXmlWriter bw, final boolean flush, final Type<?> schema, final boolean root) throws ParsingException, IOException {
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

        // Bounded-depth guard for structured values (same shape as JsonParserImpl.write and as the read side's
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
            switch (serializationType) {
                case SERIALIZABLE:
                    if (type.isObjectArray() || type.isCollection()) {
                        writeSequence(obj, configToUse, indentation, serializedObjects, type, bw, declared);
                    } else {
                        writeXmlScalar(bw, type, obj, configToUse, "Root value");
                    }

                    break;

                case ENTITY:
                    writeBean(obj, configToUse, indentation, serializedObjects, type, bw, declared);

                    break;

                case MAP:
                    writeMapContent((Map<?, ?>) obj, configToUse, indentation, serializedObjects, type, bw, declared);

                    break;

                case MAP_ENTITY:
                    writeMapEntity((MapEntity) obj, configToUse, indentation, serializedObjects, type, bw);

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
        } finally {
            // Reuse the zeroed primitive counter; it retains no serialized objects or configuration.
            if (depth != null) {
                --depth[0];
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
        writeValue(value, config, propIndentation != null, propIndentation, nextIndentation, serializedObjects, prop, prop.jsonXmlType, bw,
                declaredSlots(prop));
    }

    /**
     * Writes a map to XML, emitting an enclosing map element and a child element for each entry
     * keyed by the entry's string key.
     *
     * <p>As in {@link #writeProperties}, an {@code Optional}/{@code Nullable} value is written as the value it
     * holds: an empty wrapper produces the same {@code isNull="true"} element as a {@code null} value, a present
     * one produces its unwrapped value and that value's {@code type} attribute. A tuple-like value
     * ({@code Pair}, {@code Triple}, {@code Tuple1..9}, {@code Indexed}, {@code Timed}, {@code Map.Entry}) is written as its JSON
     * text and carries no {@code type} attribute, since that text is not a value of the tuple handler's own
     * shape; the declared value type is what reads it back.</p>
     *
     * <p>A wrapper <i>key</i> is unwrapped the same way, before the {@code ignoredPropNames} filter and the
     * element-name check see it: {@code Optional.of("k")} is written as {@code <k>}, and an empty wrapper key
     * as the {@code null} key's {@code <null>} element.</p>
     *
     * <p>With {@code circularReferenceSupported}, a value that is still being written further up (a circular reference)
     * is written as the {@code isNull="true"} element of a {@code null} value, so it reads back as {@code null}.</p>
     *
     * @param m the map to write
     * @param config the serialization configuration
     * @param indentation the current indentation string for pretty printing, or {@code null}
     * @param serializedObjects set of already serialized objects for circular reference detection, or {@code null}
     * @param type the type information for the map
     * @param bw the buffered XML writer
     * @throws ParsingException if a key that is not filtered out by {@code ignoredPropNames} is not a valid XML element name, or if a value holds
     *         text that XML 1.0 cannot carry
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    protected void writeMap(final Map<?, ?> m, final XmlSerConfig config, final String indentation, final IdentityHashSet<Object> serializedObjects,
            final Type<Object> type, final BufferedXmlWriter bw) throws ParsingException, IOException {
        writeMapContent(m, config, indentation, serializedObjects, type, bw, rootSlots(type, config));
    }

    private void writeMapContent(final Map<?, ?> m, final XmlSerConfig config, final String indentation, final IdentityHashSet<Object> serializedObjects,
            final Type<Object> type, final BufferedXmlWriter bw, final Type<?> declared) throws ParsingException, IOException {
        final Type<?> slots = contentSlots(declared, type);
        final Type<?> declaredKey = scalarPayloadType(mapContentSlot(slots, type, 0));
        final boolean namedKey = declaredKey != null && TypeFactory.isNamedValueHandler(declaredKey);
        final Type<?> declaredValue = mapContentSlot(slots, type, 1);
        final Collection<String> ignoredClassPropNames = config.getIgnoredPropNames(Map.class);
        final boolean writeTypeInfo = config.isWriteTypeInfo();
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
        final String propIndentation = isPrettyFormat ? (indentation == null ? unit : indentation + unit) : null;
        final String nextIndentation = isPrettyFormat ? propIndentation + unit : null;

        for (final Map.Entry<?, ?> entry : m.entrySet()) {
            final String strKey;
            Object key = entry.getKey();

            Type<Object> runtimeKey = key == null || key instanceof String ? null : Type.of(key.getClass());
            while (runtimeKey != null && runtimeKey.isOptionalOrNullable()) {
                // The same unwrapping the value gets below, and the one JsonParserImpl and
                // AbacusXmlParserImpl.writeMap already apply to a key: without it the wrapper's own toString
                // became the element name, so a present wrapper key failed ("Map key 'Optional[k]' is not a
                // valid XML element name") while an EMPTY one was written as <Optional.empty> and read back as
                // the String key "Optional.empty". Unwrapped before strKey so the ignored-name filter and the
                // element name both see the key the entry is actually written under.
                key = unwrapOptional(key);
                runtimeKey = key == null || key instanceof String ? null : Type.of(key.getClass());
            }

            // A standard XML key has no place to carry its own type attribute. The
            // reader feeds its exact element name to the declared key handler.
            if (namedKey) {
                key = scalarPayload(key, "Map key", null);
                strKey = key == null ? NULL_STRING : ParserUtil.containerElementType(declaredKey, key).stringOf(key);
            } else if (runtimeKey != null && (declaredKey == null || declaredKey.isObject()) && TypeFactory.isNamedValueHandler(runtimeKey)
                    && !TypeFactory.needsDeclaredValueType(runtimeKey, false)) {
                // A raw root map can still have a registered class format. Reuse the handler
                // already selected during unwrapping and keep ordinary keys on their toString path.
                strKey = runtimeKey.stringOf(key);
            } else {
                strKey = key == null ? NULL_STRING : key.toString();
            }

            // Filtered on the name the entry is actually written (and read back) under: a null key becomes the
            // element <null>, so it is ignored by the name "null", exactly as the reader filters it. Guard against
            // null strKey (e.g. from a custom key handler's stringOf) because Set.of(..).contains(null) throws NPE;
            // null strKey then fails with ParsingException in checkXmlElementName below.
            if (strKey != null && ignoredClassPropNames != null && ignoredClassPropNames.contains(strKey)) {
                continue;
            }

            // The key becomes the element name, and XML cannot escape a name: report it here rather than write a
            // document that neither backend can read back (<map><1>a</1></map>). Checked after the ignore filter
            // so an ignored entry with an unusable key does not throw.
            checkXmlElementName(strKey, "Map key");

            Object value = entry.getValue();
            Type<?> valueSlot = declaredValue;
            Type<Object> valueType = slotType(value, valueSlot, writeTypeInfo);

            while (valueType != null && valueType.isOptionalOrNullable()) {
                // As for a bean property (and as AbacusXmlParserImpl.writeMap does): an empty wrapper is written
                // as the isNull form, a present one as its unwrapped value with the unwrapped value's own type.
                // The wrapper's own name is not in the type-attribute allowlist, so writing it made the DOM
                // backend reject this parser's own output ("XML type attribute is not allowed: Nullable<Object>").
                value = unwrapOptional(value);
                valueSlot = optionalPayload(valueSlot);
                valueType = slotType(value, valueSlot, writeTypeInfo);
            }
            value = holderPayload(value, valueType, serializedObjects, "Map value", strKey);
            writeMapValue(strKey, value, valueType, valueSlot, config, writeTypeInfo, propIndentation, nextIndentation, serializedObjects, bw);
        }

        if (isPrettyFormat) {
            bw.write(IOUtil.LINE_SEPARATOR_UNIX);

            if (indentation != null) {
                bw.write(indentation);
            }
        }

        bw.write(XmlConstants.MAP_ELE_END);
    }

    private void writeMapValue(final String name, final Object value, final Type<Object> valueType, final Type<?> declared, final XmlSerConfig config,
            final boolean writeTypeInfo, final String propIndentation, final String nextIndentation, final IdentityHashSet<Object> serializedObjects,
            final BufferedXmlWriter bw) throws IOException {
        if (propIndentation != null) {
            bw.write(IOUtil.LINE_SEPARATOR_UNIX);
            bw.write(propIndentation);
        }

        bw.write(SK._LESS_THAN);
        bw.write(name);
        // An empty element reads back as an empty string. Use the null marker for circular values as well.
        if (value == null || isCircularValue(value, valueType, serializedObjects, config)) {
            bw.write(XmlConstants.IS_NULL_ATTR);
            bw.write(XmlConstants.END_ELEMENT);
            return;
        }

        // Tuple-like values contain JSON text. Their own XML type name would describe a different shape.
        if (writeTypeInfo && !isTupleLike(valueType) && writesNativeType(valueType, declared)) {
            bw.write(XmlConstants.START_TYPE_ATTR);
            writeSlotType(bw, valueType);
            bw.write(XmlConstants.CLOSE_ATTR_AND_ELE);
        } else {
            bw.write(SK._GREATER_THAN);
        }

        writeValue(value, config, propIndentation != null, propIndentation, nextIndentation, serializedObjects, null, valueType, bw, declared);
        bw.write(SK._LESS_THAN);
        bw.write(SK._SLASH);
        bw.write(name);
        bw.write(SK._GREATER_THAN);
    }

    /**
     * Writes a {@link MapEntity} to XML, emitting an element named after the entity and a child
     * element for each of its properties.
     *
     * <p>As in {@link #writeProperties}, an {@code Optional}/{@code Nullable} value is written as the value it
     * holds: an empty wrapper produces the same {@code isNull="true"} element as a {@code null} value, a present
     * one produces its unwrapped value and that value's {@code type} attribute. A tuple-like value
     * ({@code Pair}, {@code Triple}, {@code Tuple1..9}, {@code Indexed}, {@code Timed}, {@code Map.Entry}) is written as its JSON
     * text and carries no {@code type} attribute, since that text is not a value of the tuple handler's own
     * shape; the declared value type is what reads it back.</p>
     *
     * <p>As in {@link #writeMap}, a circular value (with {@code circularReferenceSupported}) is written as the
     * {@code isNull="true"} element of a {@code null} value.</p>
     *
     * @param mapEntity the map entity to write
     * @param config the serialization configuration
     * @param indentation the current indentation string for pretty printing, or {@code null}
     * @param serializedObjects set of already serialized objects for circular reference detection, or {@code null}
     * @param type the type information for the map entity
     * @param bw the buffered XML writer
     * @throws ParsingException if the entity name is not a valid XML element name, if a property name that is not filtered out by {@code ignoredPropNames}
     *         is not a valid XML element name after the naming policy has been applied, or if a value holds text that XML 1.0 cannot carry
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    protected void writeMapEntity(final MapEntity mapEntity, final XmlSerConfig config, final String indentation,
            final IdentityHashSet<Object> serializedObjects, final Type<Object> type, final BufferedXmlWriter bw) throws ParsingException, IOException {
        // The entity name goes into element-name position (both tags below), exactly like the property names
        // checked further down, and MapEntity accepts any String - including "" and "a b" - as its name.
        checkXmlElementName(mapEntity.entityName(), "MapEntity name");

        final NamingPolicy jsonXmlNamingPolicy = config.getPropNamingPolicy();
        final Collection<String> ignoredClassPropNames = config.getIgnoredPropNames(Map.class);
        final boolean writeTypeInfo = config.isWriteTypeInfo();
        final boolean isPrettyFormat = config.isPrettyFormat();

        if (isPrettyFormat && indentation != null) {
            bw.write(IOUtil.LINE_SEPARATOR_UNIX);
            bw.write(indentation);
        }

        bw.write(SK._LESS_THAN);
        bw.write(mapEntity.entityName());

        if (writeTypeInfo) {
            bw.write(XmlConstants.START_TYPE_ATTR);
            bw.write(type.xmlName());
            bw.write(XmlConstants.CLOSE_ATTR_AND_ELE);
        } else {
            bw.write(SK._GREATER_THAN);
        }

        final String unit = isPrettyFormat ? config.getIndentation() : null;
        final String propIndentation = isPrettyFormat ? (indentation == null ? unit : indentation + unit) : null;
        final String nextIndentation = isPrettyFormat ? propIndentation + unit : null;

        for (final Map.Entry<String, Object> entry : mapEntity.entrySet()) {
            String key = entry.getKey();
            if (ignoredClassPropNames != null && ignoredClassPropNames.contains(key)) {
                continue;
            }

            Object value = entry.getValue();
            Type<Object> valueType = value == null ? null : Type.of(value.getClass());

            while (valueType != null && valueType.isOptionalOrNullable()) {
                // Same as writeMap/writeProperties: an empty wrapper becomes the isNull form and a present one
                // its unwrapped value; the wrapper's own name is not an accepted type attribute.
                value = unwrapOptional(value);
                valueType = value == null ? null : Type.of(value.getClass());
            }
            value = holderPayload(value, valueType, serializedObjects, "MapEntity property", key);
            key = jsonXmlNamingPolicy == null ? key : jsonXmlNamingPolicy.convert(key);

            // Validate the converted spelling, which is the name that lands in the document.
            checkXmlElementName(key, "MapEntity property name");
            writeMapValue(key, value, valueType, null, config, writeTypeInfo, propIndentation, nextIndentation, serializedObjects, bw);
        }

        if (isPrettyFormat) {
            bw.write(IOUtil.LINE_SEPARATOR_UNIX);

            if (indentation != null) {
                bw.write(indentation);
            }
        }

        bw.write(SK._LESS_THAN);
        bw.write(SK._SLASH);
        bw.write(mapEntity.entityName());
        bw.write(SK._GREATER_THAN);
    }

    /**
     * Writes one element of an array or collection that is not written as a JSON payload.
     *
     * <p>A directly serializable scalar is wrapped in an {@code <e>} element (carrying a {@code type} attribute
     * when type information is enabled) so that consecutive scalars stay separate values: written bare, the
     * elements {@code "s"} and {@code 1} fuse into the single text node {@code s1}. Beans, maps, map entities
     * and nested containers keep their own element and are written by
     * {@link #write(Object, XmlSerConfig, String, IdentityHashSet, BufferedXmlWriter, boolean)}; a {@code null}
     * element is written as the {@code <null isNull="true" />} marker. An {@code Optional}/{@code Nullable}
     * element is written as the value it holds, so an empty one produces that same {@code null} marker and a
     * present one the element its unwrapped value would have produced on its own.</p>
     *
     * @param e the element to write; may be {@code null}
     * @param config the serialization configuration
     * @param indentation the indentation string for this element when pretty printing, or {@code null}
     * @param serializedObjects set of already serialized objects for circular reference detection, or {@code null}
     * @param bw the buffered XML writer
     * @param what a short description of the value used in error messages when {@code propName} is {@code null}
     * @param propName the name of the property holding the array or collection, or {@code null}; a non-{@code null} name
     *        describes the element as {@code Property '<propName>'} in error messages, formatted only on failure
     * @param declared the element handler from the property declaration, or {@code null} for runtime dispatch
     * @throws ParsingException if the element holds text that XML 1.0 cannot carry
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    private void writeElement(final Object e, final XmlSerConfig config, final String indentation, final IdentityHashSet<Object> serializedObjects,
            final BufferedXmlWriter bw, final String what, final String propName, Type<?> declared) throws ParsingException, IOException {
        Object value = e;
        final boolean writeTypeInfo = config.isWriteTypeInfo();
        Type<Object> eleType = slotType(value, declared, writeTypeInfo);

        while (eleType != null && eleType.isOptionalOrNullable()) {
            // Unwrap before the null and structured tests, as AbacusXmlParserImpl.writeArray does. An absent
            // optional needs the explicit null marker: both DOM and StAX apply the selected type's empty-string
            // conversion to an empty <e>. A present value carries its own type and structure, not the wrapper's.
            value = unwrapOptional(value);
            declared = optionalPayload(declared);
            eleType = slotType(value, declared, writeTypeInfo);
        }
        value = holderPayload(value, eleType, serializedObjects, what, propName);

        if (value != null && (!eleType.isSerializable() || eleType.isObjectArray() || eleType.isCollection())) {
            if (serializedObjects == null || !config.isCircularReferenceSupported() || !serializedObjects.contains(value)) {
                // Structured values bring their own element and pretty-print indentation.
                writeNative(value, config, indentation, serializedObjects, bw, false, declared, false);
                return;
            }

            // Keep the slot of a reference to an ancestor, just as a JSON array retains a null element.
            value = null;
        }

        if (indentation != null) {
            bw.write(IOUtil.LINE_SEPARATOR_UNIX);
            bw.write(indentation);
        }

        if (value == null) {
            bw.write(XmlConstants.NULL_NULL_ELE);

            return;
        }

        final boolean isTuple = isTupleLike(eleType);

        // A tuple-like element holds its JSON text, not a value of its own handler's shape, and its name is not in
        // the type-attribute allowlist: writing it would make the DOM reader reject this parser's own document.
        if (writeTypeInfo && !isTuple && writesNativeType(eleType, declared)) {
            bw.write(XmlConstants.START_E_ELE_WITH_TYPE);
            writeSlotType(bw, eleType);
            bw.write(XmlConstants.CLOSE_ATTR_AND_ELE);
        } else {
            bw.write(XmlConstants.E_ELE_START);
        }

        if (isTuple) {
            writeUnwrappedValue(bw, eleType, value, config, what, propName, serializedObjects);
        } else {
            writeElementScalar(bw, slotWriter(eleType, declared), value, config, what, propName, serializedObjects);
        }

        bw.write(XmlConstants.E_ELE_END);
    }

    /**
     * Writes an object array to XML, emitting an enclosing array element. If all elements are
     * serializable, the array is written as a JSON payload; otherwise each element is written
     * recursively by {@link #writeElement}, which wraps a scalar element in {@code <e>}.
     *
     * @param obj the array to write
     * @param config the serialization configuration
     * @param indentation the current indentation string for pretty printing, or {@code null}
     * @param serializedObjects set of already serialized objects for circular reference detection, or {@code null}
     * @param type the type information for the array
     * @param bw the buffered XML writer
     * @throws ParsingException if an element holds text that XML 1.0 cannot carry
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    protected void writeArray(final Object obj, final XmlSerConfig config, final String indentation, final IdentityHashSet<Object> serializedObjects,
            final Type<Object> type, final BufferedXmlWriter bw) throws ParsingException, IOException {
        writeSequence(obj, config, indentation, serializedObjects, type, bw, rootSlots(type, config));
    }

    /**
     * Writes a collection to XML, emitting an enclosing element appropriate to the collection
     * kind (list, set, or generic collection). If all elements are serializable, the collection
     * is written as a JSON payload; otherwise each element is written recursively by
     * {@link #writeElement}, which wraps a scalar element in {@code <e>}.
     *
     * @param c the collection to write
     * @param config the serialization configuration
     * @param indentation the current indentation string for pretty printing, or {@code null}
     * @param serializedObjects set of already serialized objects for circular reference detection, or {@code null}
     * @param type the type information for the collection
     * @param bw the buffered XML writer
     * @throws ParsingException if an element holds text that XML 1.0 cannot carry
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    protected void writeCollection(final Collection<?> c, final XmlSerConfig config, final String indentation, final IdentityHashSet<Object> serializedObjects,
            final Type<Object> type, final BufferedXmlWriter bw) throws ParsingException, IOException {
        writeSequence(c, config, indentation, serializedObjects, type, bw, rootSlots(type, config));
    }

    private void writeSequence(final Object sequence, final XmlSerConfig config, final String indentation, final IdentityHashSet<Object> serializedObjects,
            final Type<Object> type, final BufferedXmlWriter bw, final Type<?> declared) throws ParsingException, IOException {
        final boolean writeTypeInfo = config.isWriteTypeInfo();
        final boolean pretty = config.isPrettyFormat();
        if (pretty && indentation != null) {
            bw.write(IOUtil.LINE_SEPARATOR_UNIX);
            bw.write(indentation);
        }

        final boolean array = sequence instanceof Object[];
        final String end = writeSequenceStart(bw, type, array, writeTypeInfo && writesNativeType(type, declared));
        final Type<?> slots = contentSlots(declared, type);
        // Align only compact JSON text with runtime metadata. Child elements keep the unrefined declaration.
        writeSequenceContent(sequence, config, pretty, indentation, null, serializedObjects, bw, array ? "Array element" : "Collection element", null, slots,
                compactSequenceType(slots, type, writeTypeInfo));
        bw.write(end);
    }

    /**
     * Writes a value to XML, handling different types appropriately.
     *
     * <p>A scalar is written as element text; an array or collection whose elements are all serializable is
     * written as a JSON payload, and otherwise element by element with each scalar element wrapped in
     * {@code <e>} (see {@link #writeElement}). A tuple-like value ({@code Pair}, {@code Triple},
     * {@code Tuple1..9}, {@code Indexed}, {@code Timed}, {@code Map.Entry}) is written as the text its own {@code valueOf} reads
     * back. An optional reaching this method is written the same way -- unwrapped, or nothing at all when it is
     * empty -- but {@link #writeProperties}, {@link #writeMap}, {@link #writeMapEntity} and
     * {@link #writeElement} all unwrap first, so an empty wrapper normally produces the enclosing element's
     * {@code isNull="true"} form rather than an empty element.</p>
     *
     * @param value the value to write
     * @param config the serialization configuration
     * @param isPrettyFormat whether pretty formatting is enabled
     * @param propIndentation the property indentation string
     * @param nextIndentation the next level indentation string
     * @param serializedObjects set of already serialized objects
     * @param propInfo the property information
     * @param valueType the value type information
     * @param bw the XML writer
     * @param declared the property or map slot when its Java class selects an application handler
     * @throws ParsingException if the value holds text that XML 1.0 cannot carry
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    protected void writeValue(final Object value, final XmlSerConfig config, final boolean isPrettyFormat, final String propIndentation,
            final String nextIndentation, final IdentityHashSet<Object> serializedObjects, final PropInfo propInfo, final Type<Object> valueType,
            final BufferedXmlWriter bw, final Type<?> declared) throws ParsingException, IOException {
        if (propInfo != null && propInfo.isJsonRawValue) {
            writeEmbeddedJson(bw, value, config, true, serializedObjects);
        } else if (declared != null && (declared.isCollection() || declared.isObjectArray()) && declared.isSerializable()
                && declared.javaType().isInstance(value)) {
            // Preserve compact sequence text while applying the declared element writer, aligned with
            // reader schema refinement when writeTypeInfo narrows an abstract component.
            writeEmbeddedJson(bw, compactSequenceType(declared, valueType, config), value, config, false, serializedObjects);
        } else if (valueType.isSerializable()) {
            if (valueType.isObjectArray() || valueType.isCollection()) {
                writeEmbeddedJson(bw, value, config, false, serializedObjects);
            } else if (valueType.isOptionalOrNullable() || isTupleLike(valueType)) {
                // The wrapper's own serializeTo would write the JSON literal "null" for an empty optional and
                // unquoted String slots for a tuple (a comma inside a slot then breaks the value); the unwrapped
                // element and the tuple's JSON text are what the matching valueOf reads back.
                final Object unwrapped = unwrapOptional(value);

                if (unwrapped != null) {
                    writeUnwrappedValue(bw, valueType.isOptionalOrNullable() ? valueType.elementType() : valueType, unwrapped, config, "Value",
                            propInfo == null ? null : propInfo.name, serializedObjects);
                }
            } else {
                if (propInfo != null && propInfo.hasFormat) {
                    propInfo.writePropValue(bw, value, config);
                } else {
                    writeElementScalar(bw, slotWriter(valueType, declared), value, config, "Value", propInfo == null ? null : propInfo.name, serializedObjects);
                }
            }
        } else if (valueType.isObjectArray() || valueType.isCollection()) {
            if (serializedObjects != null && hasCircularReference(value, valueType, serializedObjects, config)) {
                return;
            }

            try {
                // writeNestedProperty passes the declared property type (e.g. List<?>) as valueType;
                // inspect the runtime collection/array class so contentSlots can retain its inherited named handlers.
                final Type<?> runtimeType = value.getClass() == valueType.javaType() ? valueType : Type.of(value.getClass());
                final Type<?> slots = contentSlots(declared, runtimeType);
                writeSequenceContent(value, config, isPrettyFormat, propIndentation, nextIndentation, serializedObjects, bw, "Value",
                        propInfo == null ? null : propInfo.name, slots, slots);
            } finally {
                if (serializedObjects != null) {
                    serializedObjects.remove(value);
                }
            }

        } else if (!valueType.isBean() && !valueType.isMap() && isBareScalar(value)) {
            // An Object slot may hold a temporal value. Its text is inside an XML element,
            // so use the same epoch disambiguation and tuple handling as a typed property.
            writeUnwrappedValue(bw, null, value, config, "Value", propInfo == null ? null : propInfo.name, serializedObjects);
        } else {

            // A repeated object (circularReferenceSupported) is still held by an enclosing level, and write()
            // then emits nothing at all: tested before write(), which removes a completed value from the set.
            // writeProperties, writeMap and writeMapEntity write such a value as their null element before reaching
            // this method (see isCircularValue); only a direct caller still gets the empty element here.
            final boolean isRepeatedObject = serializedObjects != null && serializedObjects.contains(value);

            writeNative(value, config, nextIndentation, serializedObjects, bw, false, declared, false);

            // A declared type that is not serializable (an Object property) may hold a scalar at runtime, which
            // write() emits as bare element text: a trailing line break here would become part of that value
            // (<any>abc\n    </any> read back as "abc\n    "). Only a structured value gets the closing indentation,
            // and not a repeated object, whose element must stay empty (<self>\n    </self> read back as "\n    ").
            if (isPrettyFormat && !isRepeatedObject && !isBareScalar(value)) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                bw.write(propIndentation);
            }
        }
    }

    // Root sequences and sequence properties use the same payload. Build a deeper indentation only
    // when writing nested XML elements. Whitespace around embedded JSON belongs to the text node.
    private void writeSequenceContent(final Object sequence, final XmlSerConfig config, final boolean pretty, final String indentation,
            final String nextIndentation, final IdentityHashSet<Object> serializedObjects, final BufferedXmlWriter bw, final String what, final String propName,
            final Type<?> declared, final Type<?> compactDeclared) throws IOException {
        if (sequence instanceof Object[] array ? isSerializableByJson(array) : isSerializableByJson((Collection<?>) sequence)) {
            writeCurrentAsJson(bw, compactDeclared, sequence, config, false, serializedObjects);
            return;
        }

        final Type<?> declaredElement = elementSlot(declared);
        final String childIndentation = pretty && nextIndentation == null ? (indentation == null ? Strings.EMPTY : indentation) + config.getIndentation()
                : nextIndentation;
        if (sequence instanceof Object[] array) {
            for (final Object element : array) {
                writeElement(element, config, childIndentation, serializedObjects, bw, what, propName, declaredElement);
            }
        } else {
            for (final Object element : (Collection<?>) sequence) {
                writeElement(element, config, childIndentation, serializedObjects, bw, what, propName, declaredElement);
            }
        }

        if (pretty) {
            bw.write(IOUtil.LINE_SEPARATOR_UNIX);
            if (indentation != null) {
                bw.write(indentation);
            }
        }
    }

    /**
     * Checks if an array can be serialized as JSON.
     * An array can be serialized as JSON for efficiency if its component type is serializable,
     * or if every non-{@code null} element is itself serializable.
     *
     * @param a the array to check
     * @return {@code true} if the array can be serialized as JSON; {@code false} otherwise
     */
    protected boolean isSerializableByJson(final Object[] a) {
        if (Type.of(a.getClass().getComponentType()).isSerializable()) {
            return true;
        } else {
            for (final Object e : a) {
                if (e != null && !Type.of(e.getClass()).isSerializable()) {
                    return false;
                }
            }
        }

        return true;
    }

    /**
     * Checks if a collection can be serialized as JSON.
     * A collection can be serialized as JSON for efficiency if every non-{@code null} element is serializable.
     *
     * @param c the collection to check
     * @return {@code true} if the collection can be serialized as JSON; {@code false} otherwise
     */
    protected boolean isSerializableByJson(final Collection<?> c) {
        for (final Object e : c) {
            if (e != null && !Type.of(e.getClass()).isSerializable()) {
                return false;
            }
        }
        return true;
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation uses DOM parsing to deserialize from a pre-parsed node using node class mappings
     * for dynamic type resolution. The target type is determined by matching the node's name or its "name"
     * attribute against the provided nodeTypes map.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlParser parser = new XmlParserImpl(XmlParserType.DOM);
     *
     * // Define node type mappings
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
     * @throws ParsingException if no matching type is found in nodeTypes or XML structure is invalid
     */
    @SuppressWarnings("unchecked")
    @Override
    public <T> T deserialize(final Node source, final XmlDeserConfig config, final Map<String, Type<?>> nodeTypes)
            throws IllegalArgumentException, ParsingException {
        N.checkArgNotNull(source, cs.source);

        // Resolved on the element itself: a Document (what DocumentBuilder.parse returns) is named #document and
        // carries no attributes, so the lookup could only fail on it.
        final Node sourceElement = toElementNode(source);
        String nodeName = getDomAttribute(sourceElement, XmlConstants.NAME);

        if (Strings.isEmpty(nodeName)) {
            nodeName = localName(sourceElement);
        }

        final Type<? extends T> targetType = N.notEmpty(nodeTypes) ? (Type<T>) nodeTypes.get(nodeName) : null;

        if (targetType == null) {
            throw new ParsingException("No target type is specified for xml node: " + nodeName
                    + (nodeName.equals(sourceElement.getNodeName()) ? "" : " (element <" + sourceElement.getNodeName() + ">)")); //NOSONAR
        }

        return readByDOMParser(sourceElement, config, targetType);
    }

    /**
     * Deserializes an object from the current position of an XML stream reader into the given target type.
     *
     * @param <T> the type of the target object
     * @param xmlReader the XML stream reader positioned at the element to deserialize
     * @param config the deserialization configuration
     * @param targetType the type of the object to create
     * @return the deserialized object of type {@code T}
     * @throws ParsingException if the XML nesting depth exceeds the allowed maximum, a type attribute is not allowed, an unmatched
     *         property is rejected, the element structure is invalid, the XML ends prematurely, or the target class cannot be parsed as an
     *         array, collection, map, or bean
     * @throws XMLStreamException if advancing {@code xmlReader} through element names, attributes or values encounters malformed XML or
     *         cannot read its underlying input
     */
    @Override
    protected <T> T readByStreamParser(final XMLStreamReader xmlReader, final XmlDeserConfig config, final Type<? extends T> targetType)
            throws ParsingException, XMLStreamException {
        enterXmlNesting();
        try {
            return readByStreamParserBody(xmlReader, config, null, null, targetType, true);
        } finally {
            exitXmlNesting();
        }
    }

    /**
     * Maximum permitted XML element-nesting depth. Defends against StackOverflowError on hostile input.
     * Equal to {@link #MAX_SERIALIZATION_DEPTH} (and to the JSON parser's limits), so whatever is written can be read back
     * with the StAX reader and a document rejected here could not have been written. The JDK's DOM and SAX parsers also
     * apply their own {@code jdk.xml.maxElementDepth} limit (100 elements by default on JDK 25), which can reject a
     * written document before this limit is reached. The previous 1000 levels was no real guard: a 900-level
     * list overflowed a 1 MB thread stack before the limit was reached.
     */
    private static final int MAX_XML_NESTING_DEPTH = MAX_SERIALIZATION_DEPTH;

    /** Per-thread XML nesting depth counter. */
    private static final ThreadLocal<int[]> XML_NESTING_DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    /**
     * @throws ParsingException if the XML nesting depth exceeds the configured maximum
     */
    private static void enterXmlNesting() throws ParsingException {
        final int[] depth = XML_NESTING_DEPTH.get();
        if (++depth[0] > MAX_XML_NESTING_DEPTH) {
            depth[0]--;
            throw new ParsingException("XML nesting depth exceeded " + MAX_XML_NESTING_DEPTH + " (defends against stack-overflow DoS)");
        }
    }

    private static void exitXmlNesting() {
        --XML_NESTING_DEPTH.get()[0];
    }

    /**
     * Deserializes an object from the current position of an XML stream reader, tracking XML
     * nesting depth to guard against stack-overflow on hostile input.
     * Ignored map and map-entity properties are consumed without resolving their type attributes
     * or converting their text to the configured value type.
     *
     * @param <T> the type of the target object
     * @param xmlReader the XML stream reader positioned at the element to deserialize
     * @param config the deserialization configuration
     * @param propInfo the property metadata for the value being read, or {@code null} at the root
     * @param propType the declared property type, or {@code null} if not applicable
     * @param targetType the type of the object to create
     * @return the deserialized object of type {@code T}
     * @throws ParsingException if the XML nesting depth exceeds the allowed maximum
     * @throws XMLStreamException if advancing {@code xmlReader} through element names, attributes or values encounters malformed XML or
     *         cannot read its underlying input
     */
    protected <T> T readByStreamParser(final XMLStreamReader xmlReader, final XmlDeserConfig config, PropInfo propInfo, Type<?> propType, Type<?> targetType)
            throws ParsingException, XMLStreamException {
        enterXmlNesting();
        try {
            return readByStreamParserBody(xmlReader, config, propInfo, propType, targetType, false);
        } finally {
            exitXmlNesting();
        }
    }

    /**
     * @throws ParsingException if a type attribute is not allowed, an unmatched property is rejected, element structure is invalid, the XML ends prematurely, or the target class cannot be parsed as an array, collection, map, or bean
     * @throws XMLStreamException if advancing the XML stream reader fails
     */
    @SuppressWarnings({ "null", "deprecation" })
    private <T> T readByStreamParserBody(final XMLStreamReader xmlReader, final XmlDeserConfig config, PropInfo propInfo, Type<?> propType, Type<?> targetType,
            final boolean isFirstCall) throws ParsingException, XMLStreamException {
        Type<?> declaredTargetType = targetType;
        Class<?> attributeClass = null;
        final boolean atStartElement = xmlReader.getEventType() == XMLStreamConstants.START_ELEMENT;
        final int rootAttrCount = atStartElement ? xmlReader.getAttributeCount() : 0;
        if (rootAttrCount > 0) {
            final Type<?> attributeType = resolvePresentTypeAttribute(getAttribute(xmlReader, XmlConstants.TYPE), targetType);
            if (attributeType != null) {
                attributeClass = attributeType.javaType();
                targetType = chooseDeclaredType(attributeType, targetType);
            }
        }
        if (targetType.javaType().equals(Object.class)) {
            targetType = mapEntityType;
        }

        final XmlDeserConfig configToUse = check(config);
        final boolean hasPropTypes = configToUse.hasValueTypes();

        // Named subtypes still apply to typed slots, e.g. <dog>/<cat> in a List<Animal>. Preserve an explicit
        // root target and the schema of a container wrapper. A key named "map" can have its own type without
        // replacing the <map> that encloses all the entries.
        if ((!isFirstCall || Object.class.equals(declaredTargetType.javaType())) && hasPropTypes && atStartElement) {
            final Type<?> configuredType = configuredStructuredType(configToUse, xmlReader.getLocalName(), declaredTargetType);
            if (configuredType != null) {
                targetType = configuredType;
                declaredTargetType = configuredType;
            }
        }

        if (rootAttrCount > 0 && Boolean.parseBoolean(getAttribute(xmlReader, XmlConstants.IS_NULL))) {
            // An explicit null - a nested value or the root of any type (bean, map, array, collection or scalar) - is null, not an
            // empty value, as on the Abacus readers. Type metadata was validated above before the payload is consumed, so
            // a null marker cannot bypass the configured type allowlist.
            skipXmlElement(xmlReader);
            return (T) targetType.defaultValue();
        }

        // Runtime metadata chooses construction without replacing the declared container's generic schema.
        final Class<?> targetClass = targetType.isMap() || targetType.isCollection() ? getConcreteClass(attributeClass, targetType.javaType())
                : targetType.javaType();
        final SerializationType serializationType = getDeserializationType(targetType);

        switch (serializationType) {
            case ENTITY: {
                final boolean ignoreUnmatchedProperty = configToUse.isIgnoreUnmatchedProperty();
                final Collection<String> ignored = configToUse.getIgnoredPropNames(targetClass);
                final BeanInfo beanInfo = ParserUtil.getBeanInfo(targetType.reflectType());
                final Object result = beanInfo.createBeanResult();

                // Each iteration consumes one entire property. The caller's property metadata describes the
                // enclosing bean, so it must never be used for indentation or an unmatched inner property.
                int event = nextElementEvent(xmlReader);
                while (event == XMLStreamConstants.START_ELEMENT) {
                    final String name = resolveElementName(xmlReader);
                    final PropInfo member = beanInfo.getPropInfo(name);

                    // An alias (including a case or naming-policy variant) can bind an ignored property.
                    if (ignored != null && (ignored.contains(name) || member != null && ignored.contains(member.name))) {
                        skipXmlElement(xmlReader);
                    } else if (member == null) {
                        if (!ignoreUnmatchedProperty) {
                            throw new ParsingException("Unknown property element: " + name + " for class: " + targetClass);
                        }
                        skipXmlElement(xmlReader);
                    } else {
                        final Object value = readStreamProperty(xmlReader, configToUse, name, member, member.jsonXmlType, targetClass, hasPropTypes, mapType);
                        if (member.jsonXmlExpose != JsonXmlField.Direction.SERIALIZE_ONLY) {
                            member.setPropValue(result, value);
                        }
                    }
                    event = nextElementEvent(xmlReader);
                }
                checkEndElement(event);
                return beanInfo.finishBeanResult(result);
            }

            case MAP:
            case MAP_ENTITY: {
                final Collection<String> ignored = configToUse.getIgnoredPropNames(Map.class);
                final Type<?> property = propType == null && propInfo != null ? propInfo.jsonXmlType : propType;
                final boolean isEntity = serializationType == SerializationType.MAP_ENTITY;
                final Type<?> keyType = isEntity ? strType : mapArgument(property, declaredTargetType, targetType, configToUse, 0);
                final Type<?> valueType = mapArgument(property, declaredTargetType, targetType, configToUse, 1);
                final MapEntity entity = isEntity ? new MapEntity(xmlReader.getLocalName()) : null;
                int event;
                if (isEntity) {
                    event = nextElementEvent(xmlReader);
                } else {
                    // Compact JSON must be the entire content. Even an ignored child rules it out. Detect it
                    // before constructing the destination so application-defined map constructors run only once.
                    final String text = readLeadingText(xmlReader, true);
                    event = xmlReader.getEventType();
                    if (event == XMLStreamConstants.END_ELEMENT && isCompactMapText(text)) {
                        return (T) readContainerText(text, compactMapSchema(isFirstCall, propType, keyType, valueType), targetClass, configToUse);
                    }
                }

                // Immutable maps use a mutable stand-in. An EnumMap needs its key class even when empty.
                final Tuple2<Function<Class<?>, Object>, Function<Object, Object>> creatorAndConverter = isEntity ? null
                        : mapCreatorAndConverter(targetClass, valueType, scalarOverrides(configToUse));
                final Map<Object, Object> map = isEntity ? null : createMap(targetClass, keyType, creatorAndConverter);

                while (event == XMLStreamConstants.START_ELEMENT) {
                    final String name = resolveElementName(xmlReader);
                    if (ignored != null && ignored.contains(name)) {
                        skipXmlElement(xmlReader);
                    } else {
                        final Object value = readStreamProperty(xmlReader, configToUse, name, null, valueType, targetClass, hasPropTypes,
                                isEntity ? mapEntityType : mapType);
                        if (isEntity) {
                            entity.set(name, value);
                        } else {
                            // A registered String codec may decode a different key from the XML element name.
                            map.put(keyType.valueOf(name), value);
                        }
                    }
                    event = nextElementEvent(xmlReader);
                }

                checkEndElement(event);
                return (T) (isEntity ? entity : creatorAndConverter == null ? map : creatorAndConverter._2.apply(map));
            }

            case ARRAY:
            case COLLECTION: {
                final boolean array = serializationType == SerializationType.ARRAY;
                final Type<?> configuredElement = configToUse.getElementType();
                final Type<?> destination = array ? openArrayDestination(declaredTargetType, targetType, configuredElement) : targetType;
                final Type<?> elementType;
                if (propInfo != null && propInfo.clazz.isArray() && propInfo.clazz.getComponentType() != Object.class) {
                    elementType = Type.of(propInfo.clazz.getComponentType());
                } else if (array) {
                    elementType = arrayChildType(declaredTargetType, targetType, destination, configuredElement);
                } else if (propType != null && propType.parameterTypes().size() == 1 && Collection.class.isAssignableFrom(propType.javaType())
                        && !propType.parameterTypes().get(0).isObject()) {
                    elementType = propType.parameterTypes().get(0);
                } else {
                    elementType = collectionChildType(declaredTargetType, targetType, configuredElement);
                }

                // Only text preceding the first child can be compact content. Once a child is found, any
                // surrounding text is stray and can be skipped without copying it into a String.
                final String text = readLeadingText(xmlReader, true);
                int event = xmlReader.getEventType();
                if (event == XMLStreamConstants.END_ELEMENT && text != null) {
                    final Object compact = array
                            ? readArrayText(text, destination, arrayComponentOverride(declaredTargetType, targetType, configuredElement), configToUse)
                            : readCollectionContent(propType == null && Strings.isBlank(text) ? "" : text, propType == null ? null : declaredTargetType,
                                    targetType, targetClass, elementType, configToUse);
                    if (compact != null) {
                        return (T) compact;
                    }
                }

                final Tuple2<Function<Class<?>, Object>, Function<Object, Object>> creatorAndConverter = array ? null
                        : collectionCreatorAndConverter(targetClass, true);
                final Collection<Object> result = array ? Objectory.createList()
                        : creatorAndConverter == null ? newReaderCollection(targetClass) : (Collection<Object>) creatorAndConverter._1.apply(targetClass);
                try {
                    while (event == XMLStreamConstants.START_ELEMENT) {
                        result.add(readStreamContainerItem(xmlReader, configToUse, declaredTargetType, elementType));
                        event = nextElementEvent(xmlReader);
                    }

                    checkEndElement(event);
                    return array ? collectionToArray(result, destination) : (T) (creatorAndConverter == null ? result : creatorAndConverter._2.apply(result));
                } finally {
                    if (array) {
                        Objectory.recycle((List<?>) result);
                    }
                }
            }

            default:
                throw new ParsingException("Unsupported class type: " + ClassUtil.getCanonicalClassName(targetClass)
                        + ". Only object array, collection, map and bean types are supported");
        }
    }

    // The reader enters on the property's START_ELEMENT and leaves on its matching END_ELEMENT. The XML
    // element name and the logical property name can differ for <property name="..."> documents.
    private Object readStreamProperty(final XMLStreamReader reader, final XmlDeserConfig config, final String name, final PropInfo member,
            final Type<?> valueType, final Class<?> ownerClass, final boolean hasPropTypes, final Type<?> objectType) throws XMLStreamException {
        final String elementName = reader.getLocalName();
        final boolean serializeOnly = member != null && member.jsonXmlExpose == JsonXmlField.Direction.SERIALIZE_ONLY;
        // Approval applies even when a declared/configured type takes precedence.
        final Type<?> attribute = resolvePresentTypeAttribute(getAttribute(reader, XmlConstants.TYPE), valueType);
        final boolean isNull = Boolean.parseBoolean(getAttribute(reader, XmlConstants.IS_NULL));
        Type<?> override = hasPropTypes ? config.getValueType(name) : null;
        if (member == null && hasPropTypes) {
            // A scalar per-key type on a declared list value names its element type.
            override = elementOverride(ownerClass, valueType, override);
        }

        // Retain the declaration as well as the metadata-refined schema. In particular the configured
        // component of an open Object[] types its items while the array itself keeps the declared class.
        final Type<?> declared = override != null ? override : valueType;
        final boolean useMetadata = override == null ? member == null || !ignoresTypeAttribute(valueType)
                : override.isMap() || override.isCollection() || override.isArray() || override.isObject();
        final Type<?> schema = useMetadata ? chooseDeclaredType(attribute, declared) : declared;
        final Type<?> destination;
        final Type<?> refined;
        if (isRefinableSlot(schema)) {
            final SlotSchema slot = refineSlot(declared, schema, config);
            destination = slot.destination();
            refined = slot.refined();
        } else {
            destination = refined = schema;
        }

        if (isNull) {
            skipXmlElement(reader);
            return serializeOnly ? null : destination.defaultValue();
        }

        final String text = readLeadingText(reader, false);
        if (reader.getEventType() == XMLStreamConstants.END_ELEMENT) {
            // Whitespace ending at the property end is scalar content, including a string of spaces.
            if (text == null) {
                return serializeOnly ? null : emptyElementValue(destination, attribute);
            }
            final Object value = member != null && member.hasFormat ? member.readPropValue(text) : readWrappedText(declared, refined, attribute, text, config);
            return value == null && !serializeOnly ? destination.defaultValue() : value;
        }

        // Whitespace before a child is indentation. Mixed content in a read-disabled property is skipped
        // through its own end so a nested element cannot be mistaken for the enclosing bean's next field.
        if (text != null && !text.isBlank()) {
            if (!serializeOnly) {
                throw new ParsingException("Mixed scalar and nested XML values are not supported");
            }
            do {
                skipXmlElement(reader);
            } while (nextElementEvent(reader) == XMLStreamConstants.START_ELEMENT);
            checkEndElement(reader.getEventType());
            return null;
        }

        final Object value;
        if (destination.isOptionalOrNullable() && destination.elementType() != null) {
            value = readWrappedStructuredValue(reader, config, declared, destination, attribute, objectType);
        } else if (destination.isObject()) {
            value = readUntypedChildren(reader, config, objectType);
        } else if (destination.isMap() || destination.isBean() || destination.isMapEntity()) {
            if (destination.isMap()) {
                checkMapWrapper(reader.getLocalName(), name);
            }
            value = readByStreamParser(reader, config, member, destination, propertyConstructionType(destination, attribute));
            if (nextElementEvent(reader) == XMLStreamConstants.START_ELEMENT) {
                throw new ParsingException("Only one child element is supported for property: " + name);
            }
        } else {
            value = readStreamContainerProperty(reader, config, destination, declared, refined, attribute);
        }

        if (reader.getEventType() != XMLStreamConstants.END_ELEMENT || !reader.getLocalName().equals(elementName)) {
            throw new ParsingException("Unknown parser error at element: " + describeCurrentEvent(reader));
        }
        return value;
    }

    private static Type<?> mapArgument(final Type<?> property, final Type<?> requested, final Type<?> target, final XmlDeserConfig config, final int index) {
        final Type<?> declared = mapSlot(property, index);
        return declared != null && !declared.isObject() ? declared : configuredMapArgument(requested, target, config, index);
    }

    private static Type<?> arrayChildType(final Type<?> declared, final Type<?> target, final Type<?> destination, final Type<?> configured) {
        if (declared != null && declared.isArray()) {
            // Configuration can override metadata on an open array. A reified component keeps precedence.
            final Type<?> item = arrayItemType(declared, target, configured);
            return item != null ? item : destination.elementType();
        }

        final Type<?> element = target.elementType();
        return configured != null && !configured.isObject() && (element == null || element.isObject()) ? configured : element;
    }

    private static Type<?> collectionChildType(final Type<?> declared, final Type<?> target, final Type<?> configured) {
        final Type<?> component = applicableElementType(configured, declared);
        return component != null ? component : target.elementType() == null ? objType : target.elementType();
    }

    private static Object readCollectionContent(final String text, final Type<?> declared, final Type<?> target, final Class<?> targetClass,
            final Type<?> elementType, final XmlDeserConfig config) {
        final Type<?> textElement = collectionTextElementType(declared, target, elementType);
        // The compact JSON parser treats some Unicode whitespace as content. A blank root is an empty
        // collection. A blank nested item keeps the backend's established behavior (see XmlParser).
        if (text.isEmpty() || targetClass != target.javaType() || !textElement.equals(target.elementType())) {
            return readCollectionText(text, target, targetClass, textElement, config);
        }
        if (textElement.javaType() == Object.class) {
            // Open elements still need the per-key value types on maps within the collection.
            return readCompactJson(Strings.strip(text), config, target);
        }
        return textElement.javaType() == String.class ? target.valueOf(text) : readCollectionText(text, target, targetClass, textElement, config);
    }

    /**
     * Returns the property name of the element the reader is positioned on: the {@code name} attribute when the
     * document was written with {@code tagByPropertyName=false} ({@code <property name="age">}), and the local
     * name otherwise. This is the convention the root-node lookup (see {@code read}) and the DOM reader already
     * use, so the StAX reader can read back what {@code XmlSerConfig.setTagByPropertyName(false)} writes. The
     * decision is per element here, while the DOM reader takes it per bean element - from whether that element
     * is the generic {@code <bean name="...">} form - and falls back to a child's own element name when the
     * child carries no {@code name} attribute: the two agree on every document either writer produces, but not
     * on a hand-written one that mixes the two shapes.
     *
     * @param xmlReader the stream reader positioned on a {@code START_ELEMENT} event
     * @return the resolved property name
     */
    private static String resolveElementName(final XMLStreamReader xmlReader) {
        if (xmlReader.getAttributeCount() > 0) {
            final String nameAttr = getAttribute(xmlReader, XmlConstants.NAME);

            if (Strings.isNotEmpty(nameAttr)) {
                return nameAttr;
            }
        }

        return xmlReader.getLocalName();
    }

    /**
     * Returns whether the element the reader is positioned on is an {@code <e>} scalar wrapper written by
     * {@link #writeElement} for a mixed array or collection.
     *
     * <p>A declared element type that is a bean, map or map entity wins, so a {@code List<E>} of a bean class
     * named {@code E} is still read as beans. When the declared element type is {@code Object} -- which is the
     * case the {@code <e>} wrapper exists for -- the name alone decides: a bean named {@code E} inside an
     * {@code Object}-typed mixed collection is read as its text. The name is all this can test - a stream reader
     * cannot look ahead to see whether the element has children - so {@link #isScalarEleNode} applies the same
     * rule on the DOM side rather than a stricter one the two backends would disagree on.</p>
     *
     * @param xmlReader the stream reader positioned on a {@code START_ELEMENT} event
     * @param eleType the declared element type of the enclosing array or collection, or {@code null}
     * @return {@code true} if the element is to be read as a scalar
     */
    private static boolean isScalarEleElement(final XMLStreamReader xmlReader, final Type<?> eleType) {
        return XmlConstants.E.equals(xmlReader.getLocalName()) && (eleType == null || !eleType.isBean() && !eleType.isMap() && !eleType.isMapEntity());
    }

    /**
     * Reads the element children of an array- or collection-typed property (or map / map-entity value) for the
     * ENTITY, MAP and MAP_ENTITY branches of {@link #readByStreamParserBody}, which held this code three times
     * inline. The reader must be positioned on the first child's start element and is left on the property's end
     * element. A null marker is a {@code null} item, an {@code <e>} wrapper a scalar, and a structured child is
     * read with the slot's element type - or, for an open element type, with the type its attribute, its
     * configured name or its element name gives it ({@link #structuredItemType(XMLStreamReader, XmlDeserConfig)}).
     * An {@code Optional}/{@code Nullable} element type is read as its payload type and each item wrapped again.
     * An array is gathered in a pooled list that is recycled before returning.
     *
     * @param xmlReader the reader positioned on the first child's start element
     * @param configToUse the effective deserialization configuration
     * @param propType the property's array or collection type (the slot's destination type)
     * @param declaredSlotType the property schema before metadata refinement
     * @param refinedPropType the schema with metadata and configuration applied
     * @param propAttributeType the property element's approved type attribute, or {@code null}
     * @return the array or collection
     * @throws ParsingException if a child cannot be read
     * @throws XMLStreamException if advancing the XML stream reader fails
     */
    @SuppressWarnings("deprecation")
    private Object readStreamContainerProperty(final XMLStreamReader xmlReader, final XmlDeserConfig configToUse, final Type<?> propType,
            final Type<?> declaredSlotType, final Type<?> refinedPropType, final Type<?> propAttributeType) throws ParsingException, XMLStreamException {
        final Type<?> constructionType = propertyConstructionType(propType, propAttributeType);
        final boolean pooledArrayList = propType.isArray();
        final Collection<Object> c = pooledArrayList ? Objectory.createList() : newPropCollection(constructionType);

        try {
            // An originally open array/collection slot lets global element configuration type
            // scalar children while the slot's own container/array class is constructed.
            final Type<?> slotComponent = containerItemType(declaredSlotType, refinedPropType, configToUse.getElementType());
            final Type<?> rawScalarEleType = slotComponent == null ? propType.elementType() : slotComponent;
            // An Optional/Nullable element type is read as its payload type and each item wrapped again.
            final Type<?> wrapperItemType = rawScalarEleType != null && rawScalarEleType.isOptionalOrNullable() && rawScalarEleType.elementType() != null
                    ? rawScalarEleType
                    : null;
            final Type<?> scalarEleType = wrapperItemType != null ? wrapperItemType.elementType() : rawScalarEleType;
            // Structured children take the effective component as well: an open slot's
            // configured container/bean component reads its <list>/<map>/<bean> children,
            // not the mapType fallback that read them as maps and lost their entries.
            final Type<?> effectiveStructuredComponent = wrapperItemType != null ? scalarEleType : slotComponent;
            final Type<?> propEleType = effectiveStructuredComponent != null && (isContainerType(effectiveStructuredComponent)
                    || effectiveStructuredComponent.isBean() || effectiveStructuredComponent.isMap() || effectiveStructuredComponent.isMapEntity())
                            ? effectiveStructuredComponent
                            : getPropEleType(propType);
            // A structured child of an open element type (Object, raw, scalar, interface) is typed by its own
            // attribute or by its name, as the writer records it (see structuredItemType).
            final boolean openEleType = hasOpenElementType(propType, effectiveStructuredComponent);

            do {
                if (isNullElement(xmlReader)) {
                    c.add(null);

                    skipXmlElement(xmlReader);
                } else if (isScalarEleElement(xmlReader, scalarEleType)) {
                    // <e> wrapper written by writeElement for a scalar element of a mixed array/collection value.
                    c.add(readScalarElement(xmlReader, wrapperItemType != null ? wrapperItemType : scalarEleType));
                } else {
                    // Pass itemType directly as propType so nested Map<K, V>, array, and collection items keep
                    // their own declared/configured schema instead of inheriting the outer container's propType.
                    // readByStreamParserBody applies named subtypes while preserving container wrappers.
                    final Type<?> itemType = openEleType ? structuredItemType(xmlReader, configToUse) : propEleType;
                    final Object item = readByStreamParser(xmlReader, itemConfig(configToUse, declaredSlotType, itemType), null, itemType, itemType);
                    c.add(wrapperItemType != null ? wrapOptional(wrapperItemType, item) : item);
                }
            } while (xmlReader.hasNext() && nextStructuralEvent(xmlReader) == XMLStreamConstants.START_ELEMENT);

            return pooledArrayList ? collectionToArray(c, propType) : finishPropCollection(c, constructionType);
        } finally {
            if (pooledArrayList) {
                Objectory.recycle((List<?>) c);
            }
        }
    }

    /**
     * Reads one element child of a root (or nested) array or collection element for the ARRAY and COLLECTION
     * branches of {@link #readByStreamParserBody}, which shared this code inline; the StAX counterpart of
     * {@link #readDomContainerItem}. The reader is positioned on the child's start element and left on its end
     * element. A null marker is {@code null}, an {@code <e>} wrapper a scalar, an item of an untyped
     * ({@code String}/{@code Object}) element type is read as its attribute, its configured name or its element
     * name says ({@link #structuredItemType(XMLStreamReader, XmlDeserConfig)}), and any other item with the
     * element type, subject to named overrides in {@link #readByStreamParserBody} except on declared
     * container wrappers. An {@code Optional}/{@code Nullable} element type is read as its payload
     * type and the item wrapped again.
     *
     * @param xmlReader the reader positioned on the child's start element
     * @param configToUse the effective deserialization configuration
     * @param declaredTargetType the declared type of the enclosing array or collection
     * @param eleType the element type of the enclosing array or collection
     * @return the item, {@code null} for a null marker
     * @throws ParsingException if the item cannot be read
     * @throws XMLStreamException if advancing the XML stream reader fails
     */
    private Object readStreamContainerItem(final XMLStreamReader xmlReader, final XmlDeserConfig configToUse, final Type<?> declaredTargetType,
            final Type<?> eleType) throws ParsingException, XMLStreamException {
        if (isNullElement(xmlReader)) {
            // Consume the complete payload, not just its next text/child event.
            skipXmlElement(xmlReader);
            return null;
        }
        final Type<?> wrapperItemType = eleType != null && eleType.isOptionalOrNullable() && eleType.elementType() != null ? eleType : null;
        final Type<?> effectiveEleType = wrapperItemType != null ? wrapperItemType.elementType() : eleType;
        if (isScalarEleElement(xmlReader, effectiveEleType)) {
            // <e> wrapper written by writeElement for a scalar element of a mixed array/collection.
            return readScalarElement(xmlReader, eleType);
        }
        final Object item;
        if (String.class == effectiveEleType.javaType() || Object.class == effectiveEleType.javaType()) {
            // An untyped item is read as its attribute or its name says (see structuredItemType).
            final Type<?> itemType = structuredItemType(xmlReader, configToUse);
            item = readByStreamParser(xmlReader, itemConfig(configToUse, declaredTargetType, itemType), null, itemType, itemType);
        } else {
            item = readByStreamParser(xmlReader, itemConfig(configToUse, declaredTargetType, effectiveEleType), null, effectiveEleType, effectiveEleType);
        }
        return wrapperItemType != null ? wrapOptional(wrapperItemType, item) : item;
    }

    /**
     * Reads an {@code <e>} scalar element and converts its text. An approved {@code type} attribute can refine
     * the declared element type. An unresolved {@code Object} element yields a String, as on the DOM backend.
     *
     * <p>An element without text is passed to the selected type as {@code ""}, not {@code null}. Its
     * {@code valueOf(String)} policy therefore determines the value or conversion exception, including for
     * custom handlers. The callers handle an explicit {@code isNull="true"} marker before reaching this method.</p>
     *
     * @param xmlReader the stream reader positioned on the element's {@code START_ELEMENT} event; it is left on
     *        the matching {@code END_ELEMENT}
     * @param eleType the declared element type, or {@code null}
     * @return the converted text; an element with no text is converted from the empty string, as in the DOM backend
     * @throws ParsingException if the element carries an unapproved type or the result is incompatible with the declared type
     * @throws XMLStreamException if advancing {@code xmlReader} through the scalar element encounters malformed XML or cannot read its
     *         underlying input
     */
    private Object readScalarElement(final XMLStreamReader xmlReader, final Type<?> eleType) throws ParsingException, XMLStreamException {
        final Type<?> attributeType = xmlReader.getAttributeCount() > 0 ? resolvePresentTypeAttribute(getAttribute(xmlReader, XmlConstants.TYPE), eleType)
                : null;
        final Type<?> valueType = scalarElementType(eleType, attributeType);

        String text = null;
        StringBuilder sb = null;

        for (int depth = 1; xmlReader.hasNext();) {
            final int event = xmlReader.next();

            if (event == XMLStreamConstants.START_ELEMENT) {
                depth++;
            } else if (event == XMLStreamConstants.END_ELEMENT) {
                if (--depth == 0) {
                    break;
                }
            } else if (isTextEvent(event)) {
                if (text == null) {
                    text = xmlReader.getText();
                } else {
                    if (sb == null) {
                        sb = new StringBuilder(text);
                    }

                    sb.append(xmlReader.getTextCharacters(), xmlReader.getTextStart(), xmlReader.getTextLength());
                }
            }
        }

        if (sb != null) {
            text = sb.toString();
        }

        return finishScalarElement(eleType, valueOfAdoptedText(valueType, attributeType, text == null ? Strings.EMPTY : text));
    }

    private static Type<?> scalarElementType(final Type<?> eleType, final Type<?> attributeType) {
        final Type<?> valueType = eleType != null && eleType.isOptionalOrNullable() && eleType.elementType() != null ? wrappedValueType(eleType, attributeType)
                : chooseDeclaredType(attributeType, eleType);
        return valueType == null || valueType.javaType() == Object.class ? strType : valueType;
    }

    private static Object finishScalarElement(final Type<?> eleType, final Object converted) {
        final Type<?> payload = optionalPayload(eleType);
        if (converted != null && payload != null) {
            // ClassUtil.wrap also maps int[] to Integer[]. Arrays already are references and must keep their component type.
            final Class<?> target = payload.javaType();
            if (!ClassUtil.wrapPrimitive(target).isInstance(converted)) {
                throw new ParsingException("Cannot convert XML element text to target type: " + payload.name());
            }
        }
        // Callers have handled explicit null markers. A codec's null result still belongs inside the declared wrapper.
        return payload == eleType ? converted : wrapOptional(eleType, converted);
    }

    /**
     * Describes the event the reader is positioned on for an error message. {@code getLocalName()} is only legal
     * on an element event, so it cannot be used unconditionally: on a text event it throws
     * {@link IllegalStateException} and hides the parsing error being reported.
     *
     * @param xmlReader the stream reader
     * @return a short description of the current event
     */
    private static String describeCurrentEvent(final XMLStreamReader xmlReader) {
        final int event = xmlReader.getEventType();

        if (event == XMLStreamConstants.START_ELEMENT || event == XMLStreamConstants.END_ELEMENT) {
            return xmlReader.getLocalName();
        }

        return isTextEvent(event) ? "text: " + xmlReader.getText() : "event type " + event;
    }

    /**
     * Resolves payload metadata against the wrapper's argument, retaining its nested generic constraints.
     * Even parameterized metadata must not replace specific declared arguments: {@code ArrayList<String>}
     * cannot turn a declared {@code List<Integer>} into a list of strings. Construction is resolved separately.
     *
     * @param wrapperType the declared Optional/Nullable type
     * @param attributeType the approved payload metadata, or {@code null}
     * @return the held value's parsing type
     */
    private static Type<?> wrappedValueType(final Type<?> wrapperType, final Type<?> attributeType) {
        final Type<?> declaredType = wrapperType.elementType();
        return chooseDeclaredType(attributeType != null && !attributeType.isOptionalOrNullable() ? attributeType : null, declaredType);
    }

    /**
     * Converts scalar or embedded JSON text while retaining a declared wrapper around the resolved payload.
     *
     * @param declaredSlot the property schema before metadata refinement, possibly a wrapper
     * @param type the declared or configured property type
     * @param attributeType the approved payload metadata, or {@code null}
     * @param text the property text
     * @param config the deserialization configuration: its element type fills open components, and its value types
     *        reach compact container text
     * @return the decoded property value
     */
    private static Object readWrappedText(final Type<?> declaredSlot, final Type<?> type, final Type<?> attributeType, final String text,
            final XmlDeserConfig config) {
        if (type.isOptionalOrNullable() && type.elementType() != null
                && (attributeType != null || type.elementType().isMap() || type.elementType().isCollection() || type.elementType().isArray())) {
            // An originally open Object payload keeps global element configuration ahead of the adopted component.
            final SlotSchema slotSchema = refineSlot(declaredSlot, wrappedValueType(type, attributeType), config);
            final Type<?> valueType = slotSchema.refined();
            if (valueType.isArray()) {
                // An open array slot converts only the elements; the array keeps its declared runtime class.
                return wrapOptional(type,
                        readArrayText(text, slotSchema.destination(), arrayComponentOverride(declaredSlot, valueType, config.getElementType()), config));
            }
            if (valueType.isMap() || valueType.isCollection()) {
                final Class<?> concreteClass = getConcreteClass(attributeType == null ? null : attributeType.javaType(), valueType.javaType());
                return wrapOptional(type, readContainerText(text, valueType, concreteClass, config));
            }
            return wrapOptional(type, valueOfAdoptedText(valueType, attributeType, text));
        }
        if (type.isArray()) {
            final Type<?> configuredElementType = config.getElementType();
            // An open array slot converts only the elements; the array keeps its declared runtime class.
            return readArrayText(text, openArrayDestination(declaredSlot, type, configuredElementType),
                    arrayComponentOverride(declaredSlot, type, configuredElementType), config);
        }
        if (type.isMap() || type.isCollection()) {
            // A parent attribute may already have supplied this container's implementation and schema; an originally
            // open Object slot keeps global element configuration ahead of the adopted component.
            final Type<?> schema = withSlotMapTypes(declaredSlot, withSlotComponent(declaredSlot, type, config.getElementType()), config);
            return readContainerText(text, schema, getConcreteClass(attributeType == null ? null : attributeType.javaType(), schema.javaType()), config);
        }
        return valueOfAdoptedText(type, attributeType, text);
    }

    /**
     * Resolves the construction hint carried by a property independently of its key/value/element schema.
     * The nested value need not repeat the property's runtime metadata.
     *
     * @param schema the declared or configured parsing schema
     * @param attributeType the approved property metadata, or {@code null}
     * @return the compatible container construction type, or the schema for other values
     */
    private static Type<?> propertyConstructionType(final Type<?> schema, final Type<?> attributeType) {
        if (attributeType != null && (schema.isMap() || schema.isCollection())) {
            final Class<?> concreteClass = getConcreteClass(attributeType.javaType(), schema.javaType());
            return concreteClass == schema.javaType() ? schema : Type.of(concreteClass);
        }
        return schema;
    }

    /**
     * Reads a present wrapped value from its first child through the end of the property wrapper.
     * Runtime metadata chooses the held shape; the declared Optional/Nullable is applied only after reading it.
     * An untyped Object payload is read as an unwrapped Object slot is ({@link #readUntypedChildren}): a single
     * child is the value, several children, or a container child, form a list of items read by their names.
     * Children inside a map or bean are consumed by that value's reader.
     * Text between or after direct children is ignored, matching the plain StAX and DOM readers; text inside
     * a child is still read as part of that value.
     *
     * @param reader the reader positioned on the first value child
     * @param config the effective deserialization configuration
     * @param declaredSlot the property schema before applying metadata and configuration
     * @param wrapperType the declared Optional/Nullable type
     * @param attributeType the validated property type attribute, or {@code null}
     * @param objectType the fallback for an untyped Object payload, excluding declared collection/array elements
     * @return the wrapped value
     * @throws XMLStreamException if advancing the reader fails
     * @throws ParsingException if a typed single value has extra children or the value cannot be read
     */
    @SuppressWarnings("deprecation")
    private Object readWrappedStructuredValue(final XMLStreamReader reader, final XmlDeserConfig config, final Type<?> declaredSlot, final Type<?> wrapperType,
            final Type<?> attributeType, final Type<?> objectType) throws XMLStreamException, ParsingException {
        // An originally open Object payload keeps global element configuration ahead of the adopted component, and an
        // open array payload keeps its declared runtime class (refineSlot decides both). Keep declaredSlot (unrefined)
        // so containerItemType and itemConfig distinguish open slots from declared nested container slots.
        final SlotSchema slotSchema = refineSlot(declaredSlot, wrappedValueType(wrapperType, attributeType), config.getElementType());
        final Type<?> valueType = slotSchema.refined();
        final Class<?> concreteClass = getConcreteClass(attributeType == null ? null : attributeType.javaType(), valueType.javaType());
        final Type<?> constructionType = valueType.isCollection() ? Type.of(concreteClass) : valueType;
        final Object value;

        if (valueType.isArray() || valueType.isCollection()) {
            final boolean pooledArrayList = valueType.isArray();
            final Collection<Object> elements = pooledArrayList ? Objectory.createList() : newPropCollection(constructionType);
            try {
                // An open array/collection payload lets global element configuration type the children while preserving
                // nested container elements (e.g. Optional<List<Object[]>>) and stripping single-level container elementType.
                final Type<?> slotComponent = containerItemType(declaredSlot, valueType, config.getElementType());
                final Type<?> elementType = slotComponent != null ? slotComponent : valueType.elementType() == null ? objType : valueType.elementType();
                final XmlDeserConfig childConfig = itemConfig(config, declaredSlot, elementType);
                // Collection/array elements use ordinary maps even in a MapEntity property, like the unwrapped readers.
                // The enclosing objectType applies only to a standalone untyped structured value.
                do {
                    elements.add(readWrappedElement(reader, childConfig, elementType, mapType));
                } while (reader.hasNext() && nextElementEvent(reader) == XMLStreamConstants.START_ELEMENT);
                value = pooledArrayList ? collectionToArray(elements, slotSchema.destination()) : finishPropCollection(elements, constructionType);
            } finally {
                if (pooledArrayList) {
                    Objectory.recycle((List<?>) elements);
                }
            }
        } else if (valueType.isObject()) {
            // An untyped Object payload is written as the value it holds: its children are read as the writer named
            // them, under the single-child rule of an unwrapped Object slot (see readUntypedChildren). Text between or
            // after the children is ignored, as before.
            Object first = null;
            boolean hasFirst = false;
            List<Object> items = null;
            boolean nestedValue = true;
            do {
                // A typed child is the value itself, as in readUntypedChildren; readWrappedElement reads it with its type.
                final Type<?> childAttributeType = resolvePresentTypeAttribute(getAttribute(reader, XmlConstants.TYPE));
                // A child whose name has a configured value type (XmlDeserConfig.setValueType) is the value itself too,
                // even when that type is a container: a single <items> child configured as List<Long> is the list,
                // not a one-element list holding it (the untyped <list>/<set>/<array> rule of readUntypedChildren).
                final Type<?> configuredChildType = config.hasValueTypes() ? configuredStructuredType(config, reader.getLocalName(), null) : null;
                nestedValue &= (childAttributeType != null && !childAttributeType.isObject()) || configuredChildType != null
                        || !isContainerType(untypedChildType(reader.getLocalName(), objectType));
                final Object item = readWrappedElement(reader, config, valueType, objectType);
                if (!hasFirst) {
                    first = item;
                    hasFirst = true;
                } else {
                    if (items == null) {
                        items = new ArrayList<>(4);
                        items.add(first);
                    }
                    items.add(item);
                }
            } while (reader.hasNext() && nextElementEvent(reader) == XMLStreamConstants.START_ELEMENT);
            // Use a mutable 1-element ArrayList (not N.asList, which returns ImmutableList) to match 0- and 2+-element lists.
            value = items != null ? items : (nestedValue ? first : singletonMutableList(first));
        } else {
            // A map's implementation can be carried by the property rather than the child map element.
            // Construct it directly: copying from a default map could already have collapsed distinct identity keys.
            if (valueType.isMap() && !isNullElement(reader)) {
                checkMapWrapper(reader.getLocalName(), wrapperType.name());
                value = readByStreamParser(reader, config, null, valueType, Type.of(concreteClass));
            } else {
                value = readWrappedElement(reader, config, valueType, objectType);
            }
            if (reader.hasNext() && nextElementEvent(reader) == XMLStreamConstants.START_ELEMENT) {
                throw new ParsingException("Only one child element is supported for a wrapped " + valueType.name());
            }
        }

        return wrapOptional(wrapperType, value);
    }

    /**
     * Reads one direct child of a wrapped value and leaves the reader on that child's end element.
     *
     * @param reader the reader positioned on the child element
     * @param config the effective deserialization configuration
     * @param elementType the declared child type
     * @param objectType the enclosing context's fallback for an untyped structured value
     * @return the decoded child value, including {@code null} for a null marker
     * @throws XMLStreamException if advancing the reader fails
     * @throws ParsingException if metadata is unapproved or the value cannot be read
     */
    private Object readWrappedElement(final XMLStreamReader reader, final XmlDeserConfig config, Type<?> elementType, final Type<?> objectType)
            throws XMLStreamException, ParsingException {
        if (isNullElement(reader)) {
            skipXmlElement(reader);
            return null;
        }
        final Type<?> wrapperType = elementType != null && elementType.isOptionalOrNullable() && elementType.elementType() != null ? elementType : null;
        final Type<?> baseType = wrapperType != null ? wrapperType.elementType() : elementType;
        if (isScalarEleElement(reader, baseType)) {
            return readScalarElement(reader, elementType);
        }
        Type<?> resolved = baseType;
        if (resolved.isObject()) {
            resolved = chooseDeclaredType(resolvePresentTypeAttribute(getAttribute(reader, XmlConstants.TYPE)), resolved);
            if (resolved.isObject()) {
                // An untyped child takes the value type configured for its name (XmlDeserConfig.setValueType) first;
                // otherwise it is read as the writer named it, another element taking the enclosing context's fallback.
                // Previously the configured type was not consulted here and a configured child became a map.
                final String childName = reader.getLocalName();
                final Type<?> configured = config.hasValueTypes() ? configuredStructuredType(config, childName, null) : null;
                resolved = configured != null ? configured : untypedChildType(childName, objectType);
            }
        }
        final Object item = readByStreamParser(reader, config, null, resolved, resolved);
        return wrapperType != null ? wrapOptional(wrapperType, item) : item;
    }

    /**
     * Reads a property or map entry without text. The writer distinguishes a present empty string
     * from an absent value by writing an explicit null marker for the latter.
     *
     * @param type the declared or configured value type
     * @param attributeType the payload type from the element, if present
     * @return the decoded empty token, including any declared wrappers, or the type's default value
     * @throws RuntimeException if an annotated enum codec rejects the empty token
     */
    private static Object emptyElementValue(final Type<?> type, final Type<?> attributeType) throws RuntimeException {
        // Metadata can select the value of an Optional<Object>. Inspect the innermost type, but
        // convert through the declared handler so nested optionals and holders survive the read.
        final boolean wrapped = type.isOptionalOrNullable() && type.elementType() != null;
        final Type<?> valueType = wrapped ? wrappedValueType(type, attributeType) : type;
        final Type<?> payload = scalarPayloadType(valueType);
        if (payload != null && (payload.isString() || payload.isCharSequence() || payload.javaType() == CharSequence.class || payload.isObject()
                || payload.javaType().isEnum() || (payload != type && payload.isPrimitive()))) {
            final Object value = valueType.valueOf(Strings.EMPTY);
            return wrapped ? wrapOptional(type, value) : value;
        }

        return type.defaultValue();
    }

    /**
     * Returns whether {@code type} carries a type argument or element type more specific than {@code Object}.
     *
     * <p>A type argument that is itself a generic container counts only when its own type arguments are concrete:
     * the runtime type attribute of an array of EnumMaps is {@code java.util.EnumMap[]}, whose only argument (its
     * element type) is the raw {@code EnumMap<Object, Object>}, and it must not be preferred over a declared
     * {@code EnumMap<TimeUnit, String>[]}.</p>
     *
     * @param type the type to inspect
     * @return {@code true} if the type describes its elements
     */
    private static boolean hasConcreteTypeParameters(final Type<?> type) {
        return hasConcreteTypeParameters(type, type.parameterTypes());
    }

    private static boolean hasConcreteTypeParameters(final Type<?> type, final List<Type<?>> parameters) {
        for (final Type<?> parameterType : parameters) {
            if (isConcreteTypeArgument(parameterType)) {
                return true;
            }
        }

        final Type<?> elementType = ParserUtil.distinctElementType(type, parameters);

        return elementType != null && isConcreteTypeArgument(elementType);
    }

    /**
     * Returns whether a type argument adds information: it is not {@code Object} and, when it is generic itself,
     * carries concrete arguments of its own (a raw {@code EnumMap<Object, Object>} or
     * {@code ImmutableList<Object>} argument adds nothing).
     *
     * @param typeArgument the type argument or element type to inspect
     * @return {@code true} if the argument is more specific than {@code Object}
     */
    private static boolean isConcreteTypeArgument(final Type<?> typeArgument) {
        if (typeArgument.isObject()) {
            return false;
        }
        final List<Type<?>> parameters = typeArgument.parameterTypes();
        return parameters.isEmpty() || hasConcreteTypeParameters(typeArgument, parameters);
    }

    /**
     * Chooses between a type resolved from a {@code type} attribute and the declared type.
     *
     * <p>The attribute wins only when it adds information. {@code getConcreteClass} answers a raw {@code Class},
     * so a declared {@code List<Inner>} whose element carries {@code type="ArrayList"} (or whose resolved
     * attribute has no type arguments) would be reduced to {@code List<Object>} and every element read as a map.
     * This method retains specific declared arguments, including when the metadata has conflicting arguments,
     * while allowing compatible metadata to refine individual Object slots in the declared parsing schema.
     * An unusable immutable implementation still supplies compatible arguments for a declared container's mutable fallback.
     * Readers resolve its compatible implementation class separately, including property containers whose items
     * are written directly inside the property element.</p>
     *
     * <p>The rule applies to the root element, to bean properties and to map values
     * on the StAX path as well: a map value written with type info carries its raw runtime type
     * ({@code type="java.util.EnumMap<Object, Object>"}), which must not replace a declared
     * {@code EnumMap<K, V>} or {@code ImmutableList<E>} value type.</p>
     *
     * @param attrType the type resolved from the {@code type} attribute, or {@code null} if there is none
     * @param declaredType the declared property, value or element type, or {@code null}
     * @return the type to read the value with
     */
    private static Type<?> chooseDeclaredType(final Type<?> attrType, final Type<?> declaredType) {
        if (attrType == declaredType || attrType == null || declaredType == null) {
            return attrType == null ? declaredType : attrType;
        }

        if (declaredType.isMap() || declaredType.isCollection() || declaredType.isArray() || declaredType.isObject()) {
            // A compatible immutable implementation still supplies usable arguments for the mutable fallback.
            // Refinement checks assignability; readers resolve the construction class independently.
            // An open Object declaration adopts the metadata, an uninstantiable container as an open mutable schema.
            return refineDeclaredSchema(declaredType, attrType);
        }

        if (getConcreteClass(attrType.javaType(), declaredType.javaType()) != attrType.javaType()) {
            return declaredType;
        }

        return hasConcreteTypeParameters(attrType) || !hasConcreteTypeParameters(declaredType) ? attrType : declaredType;
    }

    /**
     * Resolves the type to read a DOM value node with, keeping the type parameters the declared type or the
     * node's {@code type} attribute carries. See {@link #chooseDeclaredType}. Whether or not the node carries
     * an attribute, an originally open {@code Object} component slot honors the global element configuration.
     *
     * @param node the value node, which may carry a {@code type} attribute
     * @param declaredType the declared property, value or element type
     * @param config the deserialization configuration, whose global element and map types fill open slots
     * @return the type to read the node with
     * @throws ParsingException if the node carries a type attribute that is not allowed
     */
    private Type<?> resolveDeclaredType(final Node node, final Type<?> declaredType, final XmlDeserConfig config) throws ParsingException {
        return resolveDeclaredType(node, declaredType, config, false);
    }

    private Type<?> resolveDeclaredType(final Node node, final Type<?> declaredType, final XmlDeserConfig config, final boolean ignoreWrapperAttribute)
            throws ParsingException {
        Type<?> attrType = resolvePresentTypeAttribute(getDomAttribute(node, XmlConstants.TYPE), declaredType);
        if (ignoreWrapperAttribute && attrType != null && attrType.isOptionalOrNullable()) {
            attrType = null;
        }
        final Type<?> configuredElementType = config.getElementType();

        if (attrType == null) {
            // resolvePresentTypeAttribute above already rejected any non-blank unapproved type attribute.
            // An originally open Object component slot honors global element configuration even without a type attribute.
            return withSlotComponent(declaredType, declaredType, configuredElementType);
        }

        // An originally open Object slot keeps global element configuration ahead of the adopted component, and a
        // declared map slot's open arguments take the global map types ahead of the metadata's.
        return withSlotMapTypes(declaredType, withSlotComponent(declaredType, chooseDeclaredType(attrType, declaredType), configuredElementType), config);
    }

    /**
     * Deserializes an object from the given DOM node into the specified target type using DOM-based parsing.
     *
     * @param <T> the type of the target object
     * @param node the DOM node to deserialize; a {@link Document} is read as its document element
     * @param config the deserialization configuration (may be {@code null} for default behavior)
     * @param targetType the type of the object to create
     * @return the deserialized object of type {@code T}
     * @throws ParsingException if the XML structure doesn't match the target type
     */
    @Override
    protected <T> T readByDOMParser(final Node node, final XmlDeserConfig config, final Type<? extends T> targetType) throws ParsingException {
        return readByDOMParser(toElementNode(node), config, null, false, false, false, true, targetType);
    }

    /**
     * Deserializes an object from the given DOM node, tracking XML nesting depth to guard
     * against stack-overflow on hostile input.
     *
     * @param <T> the type of the target object
     * @param node the DOM node to deserialize
     * @param config the deserialization configuration
     * @param propType the declared property type for the value being read, or {@code null}
     * @param checkedAttr whether the node's type attribute has already been resolved by the caller
     * @param isTagByPropertyName whether elements are named after bean property names
     * @param ignoreTypeInfo whether to ignore any type attribute present on the node
     * @param isFirstCall whether this is the top-level (root) deserialization call
     * @param inputType the type of the object to create
     * @return the deserialized object of type {@code T}
     * @throws ParsingException if the XML nesting depth exceeds the allowed maximum or the
     *         XML structure doesn't match the target type
     */
    @SuppressWarnings("unchecked")
    protected <T> T readByDOMParser(final Node node, final XmlDeserConfig config, Type<?> propType, boolean checkedAttr, boolean isTagByPropertyName,
            boolean ignoreTypeInfo, final boolean isFirstCall, Type<? extends T> inputType) throws ParsingException {
        enterXmlNesting();
        try {
            return readByDOMParserBody(node, config, propType, checkedAttr, isTagByPropertyName, ignoreTypeInfo, isFirstCall, inputType);
        } finally {
            exitXmlNesting();
        }
    }

    /**
     * Performs the actual DOM-based deserialization for {@link #readByDOMParser}.
     *
     * <p>This method contains the recursive parsing body and is invoked by {@code readByDOMParser}
     * within its nesting-depth guard. The parameters mirror those of {@code readByDOMParser}.</p>
     *
     * @param <T> the type of the target object
     * @param node the XML DOM node to deserialize
     * @param config the XML deserialization configuration; may be {@code null} for default settings
     * @param propType the expected property type for this node
     * @param checkedAttr whether the node's type attribute has already been resolved by the caller
     * @param isTagByPropertyName whether elements are named after bean property names
     * @param ignoreTypeInfo whether to ignore any type attribute present on the node
     * @param isFirstCall whether this is the top-level (root) deserialization call
     * @param inputType the type of the object to create
     * @return the deserialized object of type {@code T}
     * @throws ParsingException if the XML structure doesn't match the target type
     * @see #readByDOMParser(Node, XmlDeserConfig, Type, boolean, boolean, boolean, boolean, Type)
     */
    protected <T> T readByDOMParserBody(final Node node, final XmlDeserConfig config, Type<?> propType, boolean checkedAttr, boolean isTagByPropertyName,
            boolean ignoreTypeInfo, final boolean isFirstCall, Type<? extends T> inputType) throws ParsingException {
        return readByDOMParserBody(node, config, propType, checkedAttr, isTagByPropertyName, ignoreTypeInfo, isFirstCall, inputType, null);
    }

    /**
     * Reads a DOM value with an optional construction class inherited from a wrapping property.
     * The caller owns the nesting-depth guard; the separate property schema supplies generic arguments.
     *
     * @param <T> the result type
     * @param node the DOM node to decode (non-element nodes yield {@code inputType}'s default value)
     * @param config the deserialization configuration
     * @param propType the declared property schema
     * @param checkedAttr whether enclosing attribute handling has been determined
     * @param isTagByPropertyName whether tags represent property names
     * @param ignoreTypeInfo whether ordinary child type metadata is ignored
     * @param isFirstCall whether this is the root read
     * @param inputType the enclosing input type
     * @param containerClass the validated implementation inherited from the property, or {@code null}
     * @return the decoded value, or {@code inputType.defaultValue()} ({@code null} when {@code inputType} is {@code null})
     *         when {@code node} is not an {@link Node#ELEMENT_NODE}
     */
    @SuppressWarnings({ "deprecation", "null" })
    private <T> T readByDOMParserBody(final Node node, final XmlDeserConfig config, Type<?> propType, boolean checkedAttr, boolean isTagByPropertyName,
            boolean ignoreTypeInfo, final boolean isFirstCall, Type<? extends T> inputType, final Class<?> containerClass) throws ParsingException {
        if (node.getNodeType() != Node.ELEMENT_NODE) {
            // Non-element DOM nodes (comments, text, processing instructions, empty document nodes) carry no XML element payload.
            return inputType == null ? null : inputType.defaultValue();
        }

        // True when an open Object root adopted a structured type attribute below: the declaration remembered for
        // element-type precedence stays Object, so global element configuration still overrides the adopted component.
        boolean objectRootAdopted = false;
        // Nested values use their property's exact class and type arguments.
        final Type<?> nodeMetadata = resolvePresentTypeAttribute(getDomAttribute(node, XmlConstants.TYPE),
                isFirstCall || propType == null ? inputType : propType);

        if (inputType.javaType().equals(Object.class)) {
            // A structured type attribute refines an open Object root before the MapEntity fallback, as the StAX
            // reader already does: an uninstantiable container contributes its arguments as an open mutable schema.
            if (nodeMetadata != null
                    && (nodeMetadata.isMap() || nodeMetadata.isCollection() || nodeMetadata.isArray() || nodeMetadata.isBean() || nodeMetadata.isMapEntity())) {
                final Type<?> adopted = chooseDeclaredType(nodeMetadata, objType);
                objectRootAdopted = adopted.javaType() != Object.class;
                inputType = (Type<T>) (objectRootAdopted ? adopted : mapEntityType);
            } else {
                inputType = (Type<T>) mapEntityType;
            }
        }

        final XmlDeserConfig configToUse = check(config);

        final boolean hasPropTypes = configToUse.hasValueTypes();
        Type<?> targetType = null;
        Class<?> targetClass = null;

        if (isFirstCall) {
            targetType = inputType;
            targetClass = targetType.javaType();
        } else {
            if (propType == null || propType.isString() || propType.isObject()) {
                String nodeName = null;
                if (checkedAttr) {
                    nodeName = isTagByPropertyName ? localName(node) : getDomAttribute(node, XmlConstants.NAME);
                } else {
                    final String nameAttr = getDomAttribute(node, XmlConstants.NAME);
                    nodeName = Strings.isNotEmpty(nameAttr) ? nameAttr : localName(node);
                }

                targetType = hasPropTypes ? configuredStructuredType(configToUse, nodeName, propType) : null;
            } else {
                targetType = propType;
            }

            if (targetType == null || targetType.isString() || targetType.isObject()) {
                targetType = listType;
            }

            targetClass = targetType == null ? null : targetType.javaType();
        }

        // An adopted Object root keeps Object as its declaration: element configuration still overrides the component.
        final Type<?> declaredTargetType = objectRootAdopted ? objType : targetType;
        if (containerClass != null) {
            targetClass = getConcreteClass(containerClass, targetClass);
        }
        if (Boolean.parseBoolean(getDomAttribute(node, XmlConstants.IS_NULL))) {
            // An explicit null root of any type (bean, map, array, collection or scalar) is null, as on the StAX and Abacus readers,
            // and so is a null-marked child selected inside an unmarked wrapper. Its type metadata was validated above.
            return (T) targetType.defaultValue();
        }
        if (!(checkedAttr && ignoreTypeInfo)) {
            if (targetType != null && targetType.isArray()) {
                // Match StAX: arrays refine via refineDeclaredSchema without calling getConcreteClass on raw array subtypes,
                // which would clobber generic component types or adopt uninstantiable container arrays.
                if (nodeMetadata != null) {
                    targetType = refineDeclaredSchema(targetType, nodeMetadata);
                }
                targetClass = targetType.javaType();
            } else {
                targetClass = getConcreteClass(nodeMetadata == null ? null : nodeMetadata.javaType(), targetClass);
                if (targetType != null && nodeMetadata != null && (targetType.isMap() || targetType.isCollection())) {
                    // Keep approved generic arguments even when construction falls back from a private immutable class.
                    targetType = refineDeclaredSchema(targetType, nodeMetadata);
                }
            }
        }

        if (targetType == null) {
            if (targetClass == null) {
                throw new ParsingException("Unable to determine target type for xml node: " + localName(node));
            }

            targetType = Type.of(targetClass);
        } else if (targetClass == null) {
            targetClass = targetType.javaType();
        } else if (!targetType.javaType().equals(targetClass)) {
            targetType = containerReadType(targetType, targetClass);
        }

        final SerializationType deserializationType = getDeserializationType(targetType);

        switch (deserializationType) {
            case ENTITY: {
                // Only the shape this parser writes with tagByPropertyName=false - <bean name="..."> holding
                // <property name="..."> elements (ParserUtil.XmlNameTag) - names properties by attribute. Taking
                // ANY `name` attribute for that mode read an ordinary <person name="John"><age>30</age></person>
                // in the generic shape. The mode belongs to the bean element rather than to the document, like
                // the StAX reader's per-element resolveElementName: decided once from an outer element, a bean
                // nested in a map entry (<p1>, which never carries the attribute) lost every property.
                isTagByPropertyName = !isGenericBeanElement(node);

                if (!checkedAttr) {
                    ignoreTypeInfo = nodeMetadata == null;
                }

                final boolean ignoreUnmatchedProperty = configToUse.isIgnoreUnmatchedProperty();
                final Collection<String> ignoredClassPropNames = configToUse.getIgnoredPropNames(targetClass);
                final BeanInfo beanInfo = ParserUtil.getBeanInfo(targetType.reflectType());
                final Object result = beanInfo.createBeanResult();

                // Sibling links rather than getChildNodes().item(i): on the JDK DOM an item(i) pass over a child list that the
                // caller (or a second read) also passes releases its NodeList cache twice, leaving the caller's document with a
                // cyclic cache pool on which every later interleaved child-list traversal is quadratic (see XmlUtil.isTextElement).
                for (Node propNode = node.getFirstChild(); propNode != null; propNode = propNode.getNextSibling()) {
                    if (propNode.getNodeType() != Node.ELEMENT_NODE) {
                        continue;
                    }

                    // Generic property tags can omit the name attribute. Fall back to the element's local name.
                    final String nameAttr = isTagByPropertyName ? null : getDomAttribute(propNode, XmlConstants.NAME);
                    final String propName = Strings.isEmpty(nameAttr) ? localName(propNode) : nameAttr;
                    final PropInfo propInfo = beanInfo.getPropInfo(propName);

                    // Same rule as the StAX reader: a case or naming-policy variant of an ignored property's name is ignored too.
                    if (ignoredClassPropNames != null
                            && (ignoredClassPropNames.contains(propName) || (propInfo != null && ignoredClassPropNames.contains(propInfo.name)))) {
                        continue;
                    }

                    if (propInfo == null) {
                        if (ignoreUnmatchedProperty) {
                            continue;
                        } else {
                            throw new ParsingException("Unknown property element: " + propName + " for class: " + targetClass.getCanonicalName());
                        }
                    }

                    propType = hasPropTypes ? configToUse.getValueType(propName) : null;
                    final Type<?> declaredSlotType = propType != null ? propType : propInfo.jsonXmlType;

                    if (propType == null) {
                        // A serializable property ignores its type attribute, except an array or collection of an abstract
                        // scalar (Number[]), whose metadata names the component the elements are read with.
                        if (ignoresTypeAttribute(propInfo.jsonXmlType) || (ignoreTypeInfo && !hasAbstractComponent(propInfo.jsonXmlType))) {
                            propType = propInfo.jsonXmlType;
                        } else {
                            propType = resolveDeclaredType(propNode, propInfo.jsonXmlType, configToUse);
                        }
                    }

                    // Named configuration is itself a declaration; its open Object component still honors global
                    // element configuration, as the StAX reader's declaredSlotType bake does, and array metadata must
                    // not close an originally open array slot either (see the StAX readers): refineSlot decides both.
                    if (isRefinableSlot(propType)) {
                        propType = refineSlot(declaredSlotType, propType, configToUse.getElementType()).destination();
                    }

                    final Object propValue = getPropValue(propNode, configToUse, propName, declaredSlotType, propType, propInfo, true, isTagByPropertyName,
                            ignoreTypeInfo, true, inputType, null, false);

                    if (propInfo.jsonXmlExpose != JsonXmlField.Direction.SERIALIZE_ONLY) {
                        propInfo.setPropValue(result, propValue);
                    }
                }

                return beanInfo.finishBeanResult(result);
            }

            case MAP:
            case MAP_ENTITY: {
                final Collection<String> ignored = configToUse.getIgnoredPropNames(Map.class);
                final Type<?> property = isFirstCall ? null : propType;
                final boolean isEntity = deserializationType == SerializationType.MAP_ENTITY;
                final Type<?> keyType = isEntity ? strType : mapArgument(property, declaredTargetType, targetType, configToUse, 0);
                final Type<?> valueType = mapArgument(property, declaredTargetType, targetType, configToUse, 1);

                if (!isEntity && XmlUtil.isTextElement(node)) {
                    final String text = XmlUtil.getTextContent(node);
                    if (isCompactMapText(text)) {
                        return (T) readContainerText(text, compactMapSchema(isFirstCall, targetType, keyType, valueType), targetClass, configToUse);
                    }
                }

                final MapEntity entity = isEntity ? new MapEntity(localName(node)) : null;
                final Tuple2<Function<Class<?>, Object>, Function<Object, Object>> creatorAndConverter = isEntity ? null
                        : mapCreatorAndConverter(targetClass, valueType, scalarOverrides(configToUse));
                final Map<Object, Object> map = isEntity ? null : createMap(targetClass, keyType, creatorAndConverter);

                // An untyped first entry (e.g. null) cannot decide whether all of its siblings carry
                // metadata. If no enclosing element decided, start using it at the first typed entry.
                final boolean typeInfoDecidedByEntries = !checkedAttr;
                for (Node propNode = node.getFirstChild(); propNode != null; propNode = propNode.getNextSibling()) {
                    if (propNode.getNodeType() != Node.ELEMENT_NODE) {
                        continue;
                    }

                    final String keyNameAttr = getDomAttribute(propNode, XmlConstants.NAME);
                    if (!checkedAttr) {
                        isTagByPropertyName = Strings.isEmpty(keyNameAttr);
                        ignoreTypeInfo = Strings.isEmpty(getDomAttribute(propNode, XmlConstants.TYPE));
                        checkedAttr = true;
                    } else if (typeInfoDecidedByEntries && ignoreTypeInfo && Strings.isNotEmpty(getDomAttribute(propNode, XmlConstants.TYPE))) {
                        ignoreTypeInfo = false;
                    }

                    // Map writers name entries after their keys. A bean being read as a map can instead
                    // use <property name="...">, including inside an enclosing bean.
                    final String name = Strings.isNotEmpty(keyNameAttr) ? keyNameAttr : localName(propNode);
                    if (ignored != null && ignored.contains(name)) {
                        continue;
                    }

                    final Type<?> override = hasPropTypes ? elementOverride(targetClass, valueType, configToUse.getValueType(name)) : null;
                    final Type<?> declared = override != null ? override : valueType;
                    Type<?> schema = override != null || ignoreTypeInfo ? declared : resolveDeclaredType(propNode, valueType, configToUse);
                    if (isRefinableSlot(schema)) {
                        schema = refineSlot(declared, schema, configToUse.getElementType()).destination();
                    }
                    final Object value = getPropValue(propNode, configToUse, name, declared, schema.javaType() == Object.class ? defaultValueType : schema,
                            null, true, isTagByPropertyName, ignoreTypeInfo, true, inputType, null, false);
                    if (isEntity) {
                        entity.set(name, value);
                    } else {
                        map.put(keyType.valueOf(name), value);
                    }
                }

                return (T) (isEntity ? entity : creatorAndConverter == null ? map : creatorAndConverter._2.apply(map));
            }

            case ARRAY:
            case COLLECTION: {
                final boolean array = deserializationType == SerializationType.ARRAY;
                final Type<?> configuredElement = configToUse.getElementType();
                final Type<?> destination = array ? openArrayDestination(declaredTargetType, targetType, configuredElement) : targetType;
                final Type<?> elementType;
                if (!isFirstCall && propType != null && (propType.isArray() || propType.isCollection()) && propType.elementType() != null
                        && !propType.elementType().isObject()) {
                    elementType = propType.elementType();
                } else {
                    elementType = array ? arrayChildType(declaredTargetType, targetType, destination, configuredElement)
                            : collectionChildType(declaredTargetType, targetType, configuredElement);
                }

                if (XmlUtil.isTextElement(node)) {
                    final String text = XmlUtil.getTextContent(node);
                    if (array) {
                        return Strings.isBlank(text) ? collectionToArray(Collections.emptyList(), destination)
                                : (T) readArrayText(text, destination, arrayComponentOverride(declaredTargetType, targetType, configuredElement), configToUse);
                    }
                    return (T) readCollectionContent(Strings.isBlank(text) ? "" : text, isFirstCall ? null : declaredTargetType, targetType, targetClass,
                            elementType, configToUse);
                }

                final Tuple2<Function<Class<?>, Object>, Function<Object, Object>> creatorAndConverter = array ? null
                        : collectionCreatorAndConverter(targetClass, true);
                final Collection<Object> result = array ? Objectory.createList()
                        : creatorAndConverter == null ? newReaderCollection(targetClass) : (Collection<Object>) creatorAndConverter._1.apply(targetClass);
                try {
                    final boolean typeInfoDecidedByElements = !checkedAttr;
                    for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
                        if (child.getNodeType() != Node.ELEMENT_NODE) {
                            continue;
                        }

                        if (!checkedAttr) {
                            isTagByPropertyName = Strings.isEmpty(getDomAttribute(child, XmlConstants.NAME));
                            ignoreTypeInfo = Strings.isEmpty(getDomAttribute(child, XmlConstants.TYPE));
                            checkedAttr = true;
                        } else if (typeInfoDecidedByElements && ignoreTypeInfo && Strings.isNotEmpty(getDomAttribute(child, XmlConstants.TYPE))) {
                            // As for maps, an untyped first element does not decide for its siblings.
                            ignoreTypeInfo = false;
                        }

                        result.add(readDomContainerItem(child, configToUse, declaredTargetType, elementType, hasPropTypes, isTagByPropertyName, ignoreTypeInfo,
                                inputType));
                    }

                    return array ? collectionToArray(result, destination) : (T) (creatorAndConverter == null ? result : creatorAndConverter._2.apply(result));
                } finally {
                    if (array) {
                        Objectory.recycle((List<?>) result);
                    }
                }
            }

            default:
                throw new ParsingException("Unsupported class type: " + ClassUtil.getCanonicalClassName(targetClass)
                        + ". Only object array, collection, map and bean types are supported");
        }
    }

    /**
     * Reads one element child of an array or collection element for the ARRAY and COLLECTION branches of
     * {@link #readByDOMParserBody}, which shared this code inline; the DOM counterpart of
     * {@link #readStreamContainerItem}. A null marker is {@code null}, an {@code <e>} wrapper a scalar
     * ({@link #isScalarEleNode}), and any other element is read with the type configured for its name
     * ({@link XmlDeserConfig#setValueType(String, Type)}) except on declared container wrappers,
     * otherwise with the declared element type refined by the
     * element's own type attribute, an untyped item by its name ({@link #untypedChildType}). An
     * {@code Optional}/{@code Nullable} element type is read as its payload type and the item wrapped again.
     *
     * @param eleNode the child element
     * @param configToUse the effective deserialization configuration
     * @param declaredTargetType the declared type of the enclosing array or collection
     * @param eleType the element type of the enclosing array or collection
     * @param hasPropTypes whether {@code configToUse} has value types configured by name
     * @param isTagByPropertyName whether elements are named after their properties
     * @param ignoreTypeInfo whether ordinary type attributes are ignored; a compatible {@code type} attribute on a slot whose
     *        declared type is abstract (or has an abstract component, such as {@code Number[]} or {@code List<Number>}) is still honoured
     * @param inputType the root input type
     * @return the item, {@code null} for a null marker
     * @throws ParsingException if the item cannot be read or carries a type attribute that is not allowed
     */
    private Object readDomContainerItem(final Node eleNode, final XmlDeserConfig configToUse, final Type<?> declaredTargetType, final Type<?> eleType,
            final boolean hasPropTypes, final boolean isTagByPropertyName, final boolean ignoreTypeInfo, final Type<?> inputType) throws ParsingException {
        if (isNullNode(eleNode)) {
            return null;
        }
        final Type<?> wrapperType = eleType != null && eleType.isOptionalOrNullable() && eleType.elementType() != null ? eleType : null;
        final Type<?> effectiveEleType = wrapperType != null ? wrapperType.elementType() : eleType;
        if (isScalarEleNode(eleNode, effectiveEleType)) {
            // <e> wrapper written by writeElement for a scalar element of a mixed array/collection: the same
            // test the StAX reader makes (isScalarEleElement), so both backends read it alike.
            return readScalarNode(eleNode, eleType);
        }

        final String elemLocalName = localName(eleNode);
        final String nameAttr = isTagByPropertyName ? null : getDomAttribute(eleNode, XmlConstants.NAME);
        final String propName = isTagByPropertyName || Strings.isEmpty(nameAttr) ? elemLocalName : nameAttr;
        // Strip a container-typed elementType before resolveDeclaredType so it is not applied twice to the item.
        final XmlDeserConfig childConfig = itemConfig(configToUse, declaredTargetType, effectiveEleType);
        // Match the StAX reader's named subtypes and declared container wrappers.
        Type<?> propType = hasPropTypes ? configuredStructuredType(configToUse, propName, effectiveEleType) : null;
        Type<?> declaredSlotType = propType != null ? propType : effectiveEleType;

        if (propType == null) {
            // keep the declared element type (with its type arguments) when the element's
            // attribute is the raw runtime type of the declared class, as the MAP branch does through
            // resolveDeclaredType: Type.of(concrete class) dropped the key enum of a declared EnumMap<K, V>
            // element and the element type of a declared ImmutableList<E> element.
            propType = ignoreTypeInfo ? effectiveEleType : resolveDeclaredType(eleNode, effectiveEleType, childConfig, wrapperType != null);
        }

        if (propType.javaType() == Object.class) {
            // An untyped item is read as its name says (see untypedChildType); a text-only element of another
            // name keeps its text.
            propType = XmlUtil.isTextElement(eleNode) && untypedChildType(elemLocalName, null) == null ? defaultValueType
                    : untypedChildType(elemLocalName, mapType);
            declaredSlotType = propType;
        }

        final Object item = getPropValue(eleNode, childConfig, propName, declaredSlotType, propType, null, true, isTagByPropertyName, ignoreTypeInfo, false,
                inputType, null, wrapperType != null);
        return wrapperType != null ? wrapOptional(wrapperType, item) : item;
    }

    /**
     * Returns whether {@code node} is the generic bean element {@code <bean name="...">} that
     * {@link XmlSerConfig#setTagByPropertyName(boolean) tagByPropertyName=false} writes (see
     * {@code ParserUtil.XmlNameTag}), whose children are {@code <property name="...">} elements rather than
     * elements named after the properties themselves. A bean element with any other name - including one that
     * merely carries a {@code name} attribute of its own, as a hand-written {@code <person name="John">} does -
     * is not that shape.
     *
     * @param node the bean element to inspect
     * @return {@code true} if {@code node} is a generic {@code <bean name="...">} element
     */
    private static boolean isGenericBeanElement(final Node node) {
        return XmlConstants.BEAN.equals(localName(node)) && Strings.isNotEmpty(getDomAttribute(node, XmlConstants.NAME));
    }

    /**
     * Returns whether {@code node} carries the {@code isNull="true"} marker written for a {@code null} element.
     *
     * @param node the node to inspect
     * @return {@code true} if the node stands for a {@code null} value
     * @throws ParsingException if the node is a {@code null} marker carrying a nonblank {@code type} attribute that is not allowed
     */
    private boolean isNullNode(final Node node) throws ParsingException {
        if (!Boolean.parseBoolean(getDomAttribute(node, XmlConstants.IS_NULL))) {
            return false;
        }
        resolvePresentTypeAttribute(getDomAttribute(node, XmlConstants.TYPE));
        return true;
    }

    private boolean isNullElement(final XMLStreamReader xmlReader) {
        if (xmlReader.getAttributeCount() == 0 || !Boolean.parseBoolean(getAttribute(xmlReader, XmlConstants.IS_NULL))) {
            return false;
        }
        // Null items skip value conversion, but must still validate any explicit type metadata.
        resolvePresentTypeAttribute(getAttribute(xmlReader, XmlConstants.TYPE));
        return true;
    }

    /**
     * Returns whether {@code node} is an {@code <e>} scalar wrapper written by {@link #writeElement} for a mixed
     * array or collection. A declared element type that is a bean, map or map entity rules it out, so a bean
     * class named {@code E} is still read as a bean when the element type says so.
     *
     * <p>This is the same rule as {@link #isScalarEleElement}, deliberately: whether the element has child
     * elements is something only the DOM reader can test, and one document must not read differently through the
     * two backends. {@link #writeElement} never wraps a structured value in {@code <e>}, so only a hand-written
     * {@code <e>} can have children, and it is then read as its text - which is what the class documentation
     * reserves the name {@code e} for. The name is the element's local name (see {@link #localName}).</p>
     *
     * @param node the child node of an array or collection element
     * @param eleType the declared element type of the enclosing array or collection, or {@code null}
     * @return {@code true} if the node is to be read as a scalar
     */
    private static boolean isScalarEleNode(final Node node, final Type<?> eleType) {
        return XmlConstants.E.equals(localName(node)) && (eleType == null || !eleType.isBean() && !eleType.isMap() && !eleType.isMapEntity());
    }

    /**
     * Reads an {@code <e>} scalar element and converts its text. An approved {@code type} attribute can refine
     * the declared element type. An unresolved {@code Object} element yields a String, as on the StAX backend.
     *
     * <p>Empty text is converted through the selected type's {@code valueOf("")}; a custom handler may reject it.
     * An explicit {@code isNull="true"} marker bypasses conversion in {@link #getPropValue(String, Type, PropInfo, Node, Type)}.</p>
     *
     * @param node the {@code <e>} element
     * @param eleType the declared element type, or {@code null}
     * @return the converted value
     * @throws ParsingException if the element carries an unapproved type or the result is incompatible with the declared type
     */
    private Object readScalarNode(final Node node, final Type<?> eleType) throws ParsingException {
        final Type<?> attributeType = resolvePresentTypeAttribute(getDomAttribute(node, XmlConstants.TYPE), eleType);
        final Type<?> valueType = scalarElementType(eleType, attributeType);
        return finishScalarElement(eleType, getPropValue(XmlConstants.E, valueType, null, node, attributeType));
    }

    private Object getPropValue(Node propNode, final XmlDeserConfig config, final String propName, Type<?> propType, final PropInfo propInfo,
            final boolean checkedAttr, final boolean isTagByPropertyName, final boolean ignoreTypeInfo, final boolean isProp, final Type<?> inputType) {
        return getPropValue(propNode, config, propName, propType, propType, propInfo, checkedAttr, isTagByPropertyName, ignoreTypeInfo, isProp, inputType, null,
                false);
    }

    /**
     * Reads a DOM property, optionally using a wrapper's resolved container class independently of its generic schema.
     * An explicit null marker bypasses both scalar and structured payload conversion after metadata approval. A blank
     * map, bean or {@code MapEntity} <i>item</i> ({@code isProp == false}) is the empty structured value the writer emitted; a
     * blank property wrapper is converted from its empty text.
     *
     * @param propNode the property element
     * @param config the effective deserialization configuration
     * @param propName the property name
     * @param declaredPropType the unrefined slot schema before metadata/element-type baking
     * @param propType the resolved parsing schema
     * @param propInfo the bean property metadata, or {@code null}
     * @param checkedAttr whether enclosing attribute handling has been determined
     * @param isTagByPropertyName whether tags represent property names
     * @param ignoreTypeInfo whether ordinary child type metadata is ignored
     * @param isProp whether the element is a property wrapper around a structured value
     * @param inputType the enclosing input type
     * @param containerClass the validated container implementation, or {@code null} to use the schema's class
     * @param ignoreWrapperAttribute whether Optional/Nullable type attributes on {@code propNode} should be ignored
     *        after approval because an enclosing caller already wraps the result
     * @return the decoded property value
     */
    private Object getPropValue(final Node propNode, final XmlDeserConfig config, final String propName, final Type<?> declaredPropType, Type<?> propType,
            final PropInfo propInfo, final boolean checkedAttr, final boolean isTagByPropertyName, final boolean ignoreTypeInfo, final boolean isProp,
            final Type<?> inputType, Class<?> containerClass, final boolean ignoreWrapperAttribute) {
        // Validate the wrapper too when a structured property is read through its child element.
        Type<?> attributeType = resolvePresentTypeAttribute(getDomAttribute(propNode, XmlConstants.TYPE),
                propType != null ? propType : (propInfo != null ? propInfo.jsonXmlType : null));
        if (Boolean.parseBoolean(getDomAttribute(propNode, XmlConstants.IS_NULL))) {
            return null; // every branch below can therefore assume an unmarked property
        }
        if (ignoreWrapperAttribute && attributeType != null && attributeType.isOptionalOrNullable()) {
            attributeType = null;
        }
        Type<?> refinedPropType = propType;
        final boolean allowTypeMetadata = !(checkedAttr && ignoreTypeInfo) || hasAbstractComponent(declaredPropType);
        if (allowTypeMetadata && (propType.isMap() || propType.isCollection() || propType.isArray() || propType.isObject())) {
            // An open slot, including an explicitly configured Object one, adopts the metadata's container schema, as
            // on the StAX reader.
            // A configured container can still leave individual Object slots open to refinement. Array metadata must
            // not close an originally open array slot, and never narrows a declared reference array: the refined
            // component types the elements while the slot's own declared array is constructed.
            // The node's own metadata refined the schema again: configuration keeps the open components it owns, for
            // the property's text and for its child elements alike (a nested <array> item of a List<Object[]> value
            // stays an Object[] of the configured elements, never the metadata's Long[]), the global map types fill a
            // declared map slot's open arguments ahead of the metadata's, and the slot's own declared array is
            // constructed. refineSlot decides all three together.
            final SlotSchema slotSchema = refineSlot(declaredPropType, chooseDeclaredType(attributeType, propType), config);
            refinedPropType = slotSchema.refined();
            propType = slotSchema.destination();
        }
        if (containerClass == null && attributeType != null && allowTypeMetadata && (propType.isMap() || propType.isCollection())) {
            containerClass = getConcreteClass(attributeType.javaType(), propType.javaType());
        }

        return getPropValueBody(propNode, config, propName, declaredPropType, propType, refinedPropType, propInfo, checkedAttr, isTagByPropertyName,
                ignoreTypeInfo, isProp, inputType, containerClass, attributeType);
    }

    @SuppressWarnings("deprecation")
    private Object getPropValueBody(Node propNode, final XmlDeserConfig config, final String propName, final Type<?> declaredPropType, Type<?> propType,
            final Type<?> refinedPropType, final PropInfo propInfo, final boolean checkedAttr, final boolean isTagByPropertyName, final boolean ignoreTypeInfo,
            final boolean isProp, final Type<?> inputType, final Class<?> containerClass, final Type<?> attributeType) {
        Object propValue = null;

        if (XmlUtil.isTextElement(propNode)) {
            if (propType.isOptionalOrNullable() && propType.elementType() != null
                    && (attributeType != null || propType.elementType().isMap() || propType.elementType().isCollection() || propType.elementType().isArray())
                    && (propInfo == null || !propInfo.hasFormat)) {
                propValue = readWrappedText(declaredPropType, refinedPropType, attributeType, XmlUtil.getTextContent(propNode), config);
            } else if (propType.isArray() && (propInfo == null || !propInfo.hasFormat)) {
                // An open array slot converts only the elements; the array keeps its declared runtime class.
                propValue = readArrayText(XmlUtil.getTextContent(propNode), propType,
                        arrayComponentOverride(declaredPropType, refinedPropType, config.getElementType()), config);
            } else if (!isProp && (propType.isMap() || propType.isBean() || propType.isMapEntity()) && Strings.isBlank(XmlUtil.getTextContent(propNode))) {
                // Bug fix: the writer emits an empty map, bean or MapEntity as an array/collection item without content.
                // This reader returned null (valueOf("")); MapEntity has its own type category and must retain its entity name too.
                // Such an item element is the value element itself, so read it as one; a blank property wrapper (isProp, as
                // <props/>) keeps the valueOf("") rule that every reader applies to properties.
                propValue = readStructuredNode(propNode, config, propType, checkedAttr, isTagByPropertyName, ignoreTypeInfo, inputType, containerClass);
            } else if ((containerClass != null || propType.isMap() || propType.isCollection()) && (propInfo == null || !propInfo.hasFormat)) {
                propValue = readContainerText(XmlUtil.getTextContent(propNode), propType, containerClass == null ? propType.javaType() : containerClass,
                        config);
            } else {
                propValue = getPropValue(propName, propType, propInfo, propNode, attributeType);
            }
        } else {
            if (propType.isOptionalOrNullable() && propType.elementType() != null) {
                // Unwrap into getPropValueBody directly with attributeType=null instead of re-entering getPropValue:
                // re-reading propNode's type="Optional" attribute caused infinite recursion / double-wrapping, and
                // discarding SlotSchema.refined() lost abstract-array narrowing (e.g. Optional<Number[]> with Long[]).
                final SlotSchema slotSchema = refineSlot(declaredPropType, wrappedValueType(propType, attributeType), config);
                final Type<?> valueType = slotSchema.destination();
                final Class<?> concreteClass = attributeType != null && !attributeType.isOptionalOrNullable() && (valueType.isMap() || valueType.isCollection())
                        ? getConcreteClass(attributeType.javaType(), valueType.javaType())
                        : null;
                final Object value = getPropValueBody(propNode, config, propName, optionalPayload(declaredPropType), valueType, slotSchema.refined(), null,
                        checkedAttr, isTagByPropertyName, ignoreTypeInfo, isProp, inputType, concreteClass, null);
                propValue = wrapOptional(propType, value);
            } else if (propType.isObject() && isProp) {
                // An open slot without metadata: its children are read as the writer named them (see readUntypedChildNodes).
                propValue = readUntypedChildNodes(propNode, config, propName, checkedAttr, isTagByPropertyName, ignoreTypeInfo, inputType,
                        inputType != null && inputType.isMapEntity() ? mapEntityType : mapType);
            } else if (propType.isMap() || propType.isBean() || propType.isMapEntity()) {
                if (isProp) {
                    // The isTextElement branch above handles all wrappers without an element child.
                    propNode = checkOneNode(propNode);

                    if (propType.isMap()) {
                        // The nested map's wrapper element; an entry in its place is a document without the wrapper.
                        checkMapWrapper(localName(propNode), propName);
                    }
                }

                propType = propType.isObject() ? (inputType.isMapEntity() ? inputType : mapType) : propType;

                propValue = readStructuredNode(propNode, config, propType, checkedAttr, isTagByPropertyName, ignoreTypeInfo, inputType, containerClass);
            } else {
                final Type<?> constructionType = containerClass != null && propType.isCollection() ? Type.of(containerClass) : propType;
                final boolean pooledArrayList = propType.isArray();
                final Collection<Object> coll = pooledArrayList ? Objectory.createList() : newPropCollection(constructionType);

                try {
                    // An originally open array/collection slot lets global element configuration type scalar children
                    // while the slot's own container/array class is constructed.
                    final Type<?> slotComponent = containerItemType(declaredPropType, refinedPropType, config.getElementType());
                    final Type<?> rawScalarEleType = slotComponent == null ? propType.elementType() : slotComponent;
                    // An Optional/Nullable element type is read as its payload type and each item wrapped again
                    // (as in the StAX reader's readStreamContainerProperty).
                    final Type<?> wrapperItemType = rawScalarEleType != null && rawScalarEleType.isOptionalOrNullable()
                            && rawScalarEleType.elementType() != null ? rawScalarEleType : null;
                    final Type<?> scalarEleType = wrapperItemType != null ? wrapperItemType.elementType() : rawScalarEleType;
                    // Structured children take the effective component as well, as in the StAX readers: an open slot's
                    // configured container/bean component reads its <list>/<map>/<bean> children, not the mapType fallback.
                    final Type<?> effectiveStructuredComponent = wrapperItemType != null ? scalarEleType : slotComponent;
                    final Type<?> propEleType = effectiveStructuredComponent != null && (isContainerType(effectiveStructuredComponent)
                            || effectiveStructuredComponent.isBean() || effectiveStructuredComponent.isMap() || effectiveStructuredComponent.isMapEntity())
                                    ? effectiveStructuredComponent
                                    : getPropEleType(propType);
                    // A structured child of an open element type (Object, raw, scalar, interface) is typed by its own attribute
                    // or by its name, as the writer records it (see structuredItemType).
                    final boolean openEleType = hasOpenElementType(propType, effectiveStructuredComponent);

                    // Sibling links, not NodeList.item(i), for the JDK DOM cache-pool reason given in readByDOMParserBody.
                    for (Node subPropNode = propNode.getFirstChild(); subPropNode != null; subPropNode = subPropNode.getNextSibling()) {
                        if (subPropNode.getNodeType() != Node.ELEMENT_NODE) {
                            continue;
                        }

                        if (isNullNode(subPropNode)) {
                            // <null isNull="true" /> keeps the element's position; reading it as the element type
                            // would fabricate an empty bean/map where the source had null.
                            coll.add(null);
                        } else if (isScalarEleNode(subPropNode, scalarEleType)) {
                            // <e> wrapper written by writeElement for a scalar element of a mixed array/collection;
                            // read through the generic element type it would be given as a map otherwise.
                            coll.add(readScalarNode(subPropNode, wrapperItemType != null ? wrapperItemType : scalarEleType));
                        } else {
                            // Deliberately no configured value-type lookup (XmlDeserConfig.setValueType) for a declared
                            // structured element type here: the DOM reader keeps the declared type for property items
                            // (<dog>/<cat> items of a List<Animal> property are plain Animal), while the StAX reader applies
                            // the configured type (see readByStreamParserBody). Both are the r129 results; unifying them
                            // is an owner decision. An open element type is looked up inside structuredItemType.
                            final Type<?> itemType = openEleType ? structuredItemType(subPropNode, config, ignoreTypeInfo) : propEleType;
                            final XmlDeserConfig childConfig = itemConfig(config, declaredPropType, itemType);
                            final Object item;

                            if (isContainerType(itemType)) {
                                // A nested array/collection element (List<List<Bean>>, Bean[][]) is read the way the root
                                // ARRAY/COLLECTION branches read theirs: its own children are its elements, and a raw runtime
                                // type attribute (type="ArrayList<Object>") does not replace the declared element type.
                                final Type<?> resolvedItemType = ignoreTypeInfo ? itemType : resolveDeclaredType(subPropNode, itemType, childConfig);
                                enterXmlNesting();
                                try {
                                    item = getPropValue(subPropNode, childConfig, propName, itemType, resolvedItemType, null, checkedAttr, isTagByPropertyName,
                                            ignoreTypeInfo, false, inputType, null, false);
                                } finally {
                                    exitXmlNesting();
                                }
                            } else {
                                item = readByDOMParser(subPropNode, childConfig, itemType, checkedAttr, isTagByPropertyName, ignoreTypeInfo, false, inputType);
                            }
                            coll.add(wrapperItemType != null ? wrapOptional(wrapperItemType, item) : item);
                        }
                    }

                    propValue = pooledArrayList ? collectionToArray(coll, propType) : finishPropCollection(coll, constructionType);
                } finally {
                    if (pooledArrayList) {
                        Objectory.recycle((List<?>) coll);
                    }
                }
            }
        }

        return propValue;
    }

    /**
     * Reads a map, bean or map-entity element as that structured value. A map takes {@code containerClass}, when one was
     * resolved from the enclosing property, before any key is inserted (identity maps included); an element without
     * children is the empty value of that structured type.
     *
     * @param node the map, bean or map-entity element
     * @param config the effective deserialization configuration
     * @param type the resolved map, bean or map-entity type
     * @param checkedAttr whether enclosing attribute handling has been determined
     * @param isTagByPropertyName whether tags represent property names
     * @param ignoreTypeInfo whether ordinary child type metadata is ignored
     * @param inputType the enclosing input type
     * @param containerClass the validated map implementation, or {@code null} to use the type's own class
     * @return the decoded map, bean or map entity
     * @throws ParsingException if the XML nesting depth exceeds the allowed maximum or the element cannot be read as {@code type}
     */
    private Object readStructuredNode(final Node node, final XmlDeserConfig config, final Type<?> type, final boolean checkedAttr,
            final boolean isTagByPropertyName, final boolean ignoreTypeInfo, final Type<?> inputType, final Class<?> containerClass) throws ParsingException {
        if (containerClass != null && type.isMap()) {
            // Apply the property's implementation before inserting keys, including identity-map keys.
            enterXmlNesting();
            try {
                return readByDOMParserBody(node, config, type, checkedAttr, isTagByPropertyName, ignoreTypeInfo, false, inputType, containerClass);
            } finally {
                exitXmlNesting();
            }
        }

        return readByDOMParser(node, config, type, checkedAttr, isTagByPropertyName, ignoreTypeInfo, false, inputType);
    }

    /**
     * Creates the collection that gathers the element children of a collection- or array-typed property.
     * An {@code Immutable*} property type gets the mutable stand-in registered in
     * {@code mapOfCreatorAndConverterForTargetType} (wrapped afterwards by {@link #finishPropCollection}), since
     * {@code N.newCollection} would hand back a plain {@code ArrayList}/{@code HashSet} the property cannot hold.
     *
     * @param propType the property's collection or array type
     * @return a new, empty, mutable collection
     */
    @SuppressWarnings({ "unchecked" })
    private static Collection<Object> newPropCollection(final Type<?> propType) {
        final Class<?> propClass = propType.javaType();

        if (!Collection.class.isAssignableFrom(propClass)) {
            return new ArrayList<>();
        }

        final Tuple2<Function<Class<?>, Object>, Function<Object, Object>> creatorAndConverter = collectionCreatorAndConverter(propClass, true);

        return creatorAndConverter != null ? (Collection<Object>) creatorAndConverter._1.apply(propClass) : newReaderCollection(propClass);
    }

    /**
     * Converts a collection filled by {@link #newPropCollection} to the property's type: the {@code Immutable*}
     * wrapper for an immutable property type, the collection itself otherwise.
     *
     * @param collection the filled collection
     * @param propType the property's collection type
     * @return the value to set on the property
     */
    private static Object finishPropCollection(final Collection<Object> collection, final Type<?> propType) {
        final Class<?> propClass = propType.javaType();
        final Tuple2<Function<Class<?>, Object>, Function<Object, Object>> creatorAndConverter = Collection.class.isAssignableFrom(propClass)
                ? collectionCreatorAndConverter(propClass, true)
                : null;

        return creatorAndConverter == null ? collection : creatorAndConverter._2.apply(collection);
    }

    /**
     * Determines the {@link SerializationType} to use when deserializing the given type.
     *
     * <p>For serializable object-array types this returns {@link SerializationType#ARRAY}, and
     * for serializable collection types it returns {@link SerializationType#COLLECTION};
     * otherwise the type's own serialization type is returned.</p>
     *
     * @param type the target type being deserialized
     * @return the serialization type to use for deserialization
     */
    protected SerializationType getDeserializationType(final Type<?> type) {
        SerializationType serializationType = type.serializationType();

        if (type.isSerializable()) {
            if (type.isObjectArray()) {
                serializationType = SerializationType.ARRAY;
            } else if (type.isCollection()) {
                serializationType = SerializationType.COLLECTION;
            }
        }

        return serializationType;
    }

    private Type<?> getPropEleType(final Type<?> propType) {
        // A nested object array or collection element type is kept as well: falling back to mapType read each inner
        // <list>/<array> element of a List<List<Bean>> or Bean[][] value as a map and silently lost its beans.
        // MapEntity is a distinct structured type: falling back to Map loses the entity name and cannot fill MapEntity[].
        // An Optional/Nullable element type counts as its payload type (optionalPayload); the caller wraps each item again.
        final Type<?> elem = optionalPayload(
                propType.javaType().isArray() ? propType.elementType() : (propType.parameterTypes().size() == 1 ? propType.parameterTypes().get(0) : null));
        if (elem != null && (elem.isBean() || elem.isMap() || elem.isMapEntity() || isContainerType(elem))) {
            return elem;
        }
        return mapType;
    }

    /**
     * Whether a collection or array property leaves its structured children untyped: no configured structured
     * component, and a declared element type that is {@code Object}, raw, scalar or an interface rather than a bean,
     * a map, a MapEntity or a container. An {@code Optional}/{@code Nullable} element type is judged by its payload type.
     *
     * @param propType the property's collection or array type
     * @param slotComponent the configured component of an open slot, or {@code null}
     * @return whether the structured children are typed by themselves
     */
    private static boolean hasOpenElementType(final Type<?> propType, final Type<?> slotComponent) {
        if (slotComponent != null && (isContainerType(slotComponent) || slotComponent.isBean() || slotComponent.isMap() || slotComponent.isMapEntity())) {
            return false;
        }

        final Type<?> eleType = optionalPayload(
                propType.javaType().isArray() ? propType.elementType() : propType.parameterTypes().size() == 1 ? propType.parameterTypes().get(0) : null);

        return eleType == null || !(eleType.isBean() || eleType.isMap() || eleType.isMapEntity() || isContainerType(eleType));
    }

    /**
     * Returns the type a structured child of an open list or array is read with: its own approved type attribute
     * when that names a bean (the standard writer records a typed item's class on the item itself), otherwise the
     * value type configured for its element name ({@link XmlDeserConfig#setValueType(String, Type)}), otherwise the
     * type its element name stands for ({@link #untypedChildType}), a map for any other name.
     *
     * @param xmlReader the reader positioned on the child's start element
     * @param config the effective deserialization configuration, whose value types are looked up by element name
     * @return the type to read the child with
     * @throws ParsingException if the type attribute names a class that is not allowed
     */
    private Type<?> structuredItemType(final XMLStreamReader xmlReader, final XmlDeserConfig config) throws ParsingException {
        return structuredItemType(resolvePresentTypeAttribute(getAttribute(xmlReader, XmlConstants.TYPE)), xmlReader.getLocalName(), config);
    }

    /**
     * DOM counterpart of {@link #structuredItemType(XMLStreamReader, XmlDeserConfig)}; the type attribute is approved
     * even when the document's type information is ignored, and the element is named by its local name
     * ({@link #localName}).
     *
     * @param node the child element
     * @param config the effective deserialization configuration, whose value types are looked up by element name
     * @param ignoreTypeInfo whether ordinary type attributes are ignored; a compatible {@code type} attribute on a slot whose
     *        declared type is abstract (or has an abstract component, such as {@code Number[]} or {@code List<Number>}) is still honoured
     * @return the type to read the child with
     * @throws ParsingException if the type attribute names a class that is not allowed
     */
    private Type<?> structuredItemType(final Node node, final XmlDeserConfig config, final boolean ignoreTypeInfo) throws ParsingException {
        final Type<?> attributeType = resolvePresentTypeAttribute(getDomAttribute(node, XmlConstants.TYPE));

        return structuredItemType(ignoreTypeInfo ? null : attributeType, localName(node), config);
    }

    private static Type<?> structuredItemType(final Type<?> attributeType, final String elementName, final XmlDeserConfig config) {
        // A bean's or MapEntity's class comes from the attribute. A container or map item is read as its name says, and the reader
        // applies the item's own attribute to that shape as it does for a declared element type: a runtime class such
        // as an immutable list's picks the construction, never the schema.
        if (attributeType != null && (attributeType.isBean() || attributeType.isMapEntity())) {
            return attributeType;
        }
        // The value type configured for the item's name (XmlDeserConfig.setValueType) comes before the name-based
        // default: previously an open List<Object>/Object[] item was never looked up here, so a configured <dog> item
        // was read as a map on the DOM backend (the StAX backend applied the configuration in readByStreamParserBody).
        final Type<?> configured = config != null && config.hasValueTypes() ? configuredStructuredType(config, elementName, null) : null;
        return configured != null ? configured : untypedChildType(elementName, mapType);
    }

    private static final Type<Object[]> objArrayType = Type.of(Object[].class);
    @SuppressWarnings("rawtypes")
    private static final Type<Set> setType = Type.of(Set.class);

    /**
     * Returns the type an untyped child of an open {@code Object} slot is read with, from the element name the
     * standard writer gives a nested container: a {@code <map>} is a map, a {@code <list>} or {@code <collection>}
     * a list, a {@code <set>} a set and an {@code <array>} an {@code Object[]}. Any other element takes the fallback.
     *
     * @param elementName the child's element name
     * @param fallbackType the type an element of another name is read with
     * @return the type to read the child with
     */
    private static Type<?> untypedChildType(final String elementName, final Type<?> fallbackType) {
        if (XmlConstants.MAP.equals(elementName)) {
            return mapType;
        } else if (XmlConstants.LIST.equals(elementName) || XmlConstants.COLLECTION.equals(elementName)) {
            return listType;
        } else if (XmlConstants.SET.equals(elementName)) {
            return setType;
        } else if (XmlConstants.ARRAY.equals(elementName)) {
            return objArrayType;
        }

        return fallbackType;
    }

    /**
     * Reads the element children of an open {@code Object} slot that carries no type information the way the
     * standard writer produces them. A single child is the slot's value: a {@code <map>} the nested map it was
     * written as, an {@code <e>} its scalar, a null marker {@code null}, an element of another name the fallback
     * type's value. Several children are the items of a list, each read by its own name
     * ({@link #untypedChildType}), an {@code <e>} as a scalar; a container child ({@code <list>}, {@code <set>},
     * {@code <array>}) without a type attribute, which the writer only produces for an item, is an item even on its
     * own. A child with a type attribute is the value the writer wrapped for a property declared {@code Object}: a
     * bean read with that class, a container or map read as its name says with the attribute applied.
     * A child whose element name has a configured value type ({@link XmlDeserConfig#setValueType(String, Type)}) is
     * read with that type unless its attribute names a bean, and a single such child is the slot's value even when
     * the configured type is a container.
     * The reader must be positioned on the first child's start element and is left on the slot's end element.
     *
     * @param xmlReader the reader
     * @param config the effective deserialization configuration
     * @param fallbackType the type an element of another name is read with
     * @return the nested value, or the list of items
     * @throws ParsingException if a child cannot be read
     * @throws XMLStreamException if advancing the XML stream reader fails
     */
    private Object readUntypedChildren(final XMLStreamReader xmlReader, final XmlDeserConfig config, final Type<?> fallbackType)
            throws ParsingException, XMLStreamException {
        Object first = null;
        boolean hasFirst = false;
        List<Object> items = null;
        // Whether a single child is the slot's value itself rather than its only item.
        boolean nestedValue = true;

        do {
            final String name = xmlReader.getLocalName();
            final Object item;

            if (isNullElement(xmlReader)) {
                item = null;
                skipXmlElement(xmlReader);
            } else if (XmlConstants.E.equals(name)) {
                item = readScalarElement(xmlReader, objType);
            } else {
                // The writer records a typed value's class on this wrapper child (a bean property declared Object), so a
                // typed child is the value itself: a bean's or MapEntity's class comes from the attribute, a container's from its name
                // and the reader applies the attribute to that shape.
                final Type<?> attributeType = resolvePresentTypeAttribute(getAttribute(xmlReader, XmlConstants.TYPE));
                final boolean typed = attributeType != null && !attributeType.isObject();
                // A value type configured for the child's name (XmlDeserConfig.setValueType) comes before the name-based
                // default, and a single configured child is the value itself even as a container (<items> configured as
                // List<Long> yields that list, not a one-element list of it) - the same rule as readUntypedChildNodes.
                final Type<?> configured = config.hasValueTypes() ? configuredStructuredType(config, name, null) : null;
                final Type<?> itemType = typed && (attributeType.isBean() || attributeType.isMapEntity()) ? attributeType
                        : (configured != null ? configured : untypedChildType(name, fallbackType));
                item = readByStreamParser(xmlReader, config, null, itemType, itemType);
                nestedValue &= typed || configured != null || !isContainerType(itemType);
            }

            if (!hasFirst) {
                first = item;
                hasFirst = true;
            } else {
                if (items == null) {
                    items = new ArrayList<>(4);
                    items.add(first);
                }
                items.add(item);
            }
        } while (xmlReader.hasNext() && nextStructuralEvent(xmlReader) == XMLStreamConstants.START_ELEMENT);

        // Use a mutable 1-element ArrayList (not N.asList, which returns ImmutableList) to match 0- and 2+-element lists.
        return items != null ? items : (nestedValue ? first : singletonMutableList(first));
    }

    /**
     * DOM counterpart of {@link #readUntypedChildren}: reads the element children of an open {@code Object} slot
     * that carries no type information the way the standard writer produces them, with the same configured value
     * type rule. A slot without element children is an empty list.
     *
     * @param slotNode the slot element
     * @param config the effective deserialization configuration
     * @param propName the property name, for nested container reads
     * @param checkedAttr whether an enclosing element already decided the use of type attributes
     * @param isTagByPropertyName whether elements are named after their properties
     * @param ignoreTypeInfo whether ordinary type attributes are ignored; a compatible {@code type} attribute on a slot whose
     *        declared type is abstract (or has an abstract component, such as {@code Number[]} or {@code List<Number>}) is still honoured
     * @param inputType the root input type
     * @param fallbackType the type an element of another name is read with
     * @return the nested value, or the list of items
     * @throws ParsingException if a child cannot be read
     */
    private Object readUntypedChildNodes(final Node slotNode, final XmlDeserConfig config, final String propName, final boolean checkedAttr,
            final boolean isTagByPropertyName, final boolean ignoreTypeInfo, final Type<?> inputType, final Type<?> fallbackType) throws ParsingException {
        Object first = null;
        boolean hasFirst = false;
        List<Object> items = null;
        // Whether a single child is the slot's value itself rather than its only item.
        boolean nestedValue = true;

        // Sibling links, not NodeList.item(i), for the JDK DOM cache-pool reason given in readByDOMParserBody.
        for (Node child = slotNode.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child.getNodeType() != Node.ELEMENT_NODE) {
                continue;
            }

            final String childName = localName(child);
            final Object item;

            if (isNullNode(child)) {
                item = null;
            } else if (XmlConstants.E.equals(childName)) {
                item = readScalarNode(child, objType);
            } else {
                // A typed child is the value itself, as on the StAX reader (see readUntypedChildren).
                final Type<?> attributeType = resolvePresentTypeAttribute(getDomAttribute(child, XmlConstants.TYPE));
                final boolean typed = !ignoreTypeInfo && attributeType != null && !attributeType.isObject();
                // A value type configured for the child's name (XmlDeserConfig.setValueType) comes before the name-based
                // default and makes a single child the value itself, as in readUntypedChildren; with ignoreTypeInfo the
                // child's own type attribute is not consulted, so the configured type is the only override.
                final Type<?> configured = config.hasValueTypes() ? configuredStructuredType(config, childName, null) : null;
                final Type<?> itemType = typed && (attributeType.isBean() || attributeType.isMapEntity()) ? attributeType
                        : (configured != null ? configured : untypedChildType(childName, fallbackType));

                if (isContainerType(itemType)) {
                    enterXmlNesting();
                    try {
                        item = getPropValue(child, config, propName, itemType, null, checkedAttr, isTagByPropertyName, ignoreTypeInfo, false, inputType);
                    } finally {
                        exitXmlNesting();
                    }
                } else {
                    item = readByDOMParser(child, config, itemType, checkedAttr, isTagByPropertyName, ignoreTypeInfo, false, inputType);
                }

                nestedValue &= typed || configured != null || !isContainerType(itemType);
            }

            if (!hasFirst) {
                first = item;
                hasFirst = true;
            } else {
                if (items == null) {
                    items = new ArrayList<>(4);
                    items.add(first);
                }
                items.add(item);
            }
        }

        if (!hasFirst) {
            return new ArrayList<>(0);
        }
        // Use a mutable 1-element ArrayList (not N.asList, which returns ImmutableList) to match 0- and 2+-element lists.
        return items != null ? items : (nestedValue ? first : singletonMutableList(first));
    }

    /**
     * Returns a new mutable one-element {@code ArrayList} for the single container item of an open {@code Object}
     * slot, the same list class the readers return for zero or several items ({@code N.asList} would be immutable).
     *
     * @param item the only item, may be {@code null}
     * @return a new mutable list holding {@code item}
     */
    private static List<Object> singletonMutableList(final Object item) {
        final List<Object> list = new ArrayList<>(1);
        list.add(item);
        return list;
    }

    // An object array or collection element type is itself read element by element, not as a bean or map.
    private static boolean isContainerType(final Type<?> type) {
        return type.isObjectArray() || type.isCollection();
    }
}
