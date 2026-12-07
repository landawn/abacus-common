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

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Reader;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

import com.landawn.abacus.annotation.JsonXmlField;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.parser.ParserUtil.BeanInfo;
import com.landawn.abacus.parser.ParserUtil.PropInfo;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.type.Type.SerializationType;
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
import com.landawn.abacus.util.u;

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
 *   <li>An element with no text ({@code <s/>}, {@code <s></s>}) yields the empty String for a {@code String} or
 *       open {@code Object} property or map value on both backends (a {@code null} is written with the
 *       {@code isNull="true"} marker); for most other types it yields the type's default value ({@code null} for an
 *       {@code Integer}, {@code 0} for an {@code int}). The backends still differ for a property with a number
 *       format and for an {@code Optional}/{@code Nullable} property or map value whose element type is {@code String}
 *       or {@code Object}, which StAX reads as the empty wrapper, so {@code Optional.of("")} does not round-trip there
 *       (L16 in the package documentation), and for an
 *       {@code Object} property whose element carries a scalar {@code type} attribute while the root has none (L11).
 *       Scalar {@code <e>} wrappers inside arrays and collections are converted from
 *       the empty string on both backends, so an empty String element remains empty. Enum properties and map values
 *       also pass an empty token to their codec, allowing annotated enum values of {@code ""} to round-trip.
 *       An annotated enum whose codec rejects {@code ""} fails on an empty element; empty name-based enum
 *       tokens and explicit {@code isNull="true"} markers remain null.</li>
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
final class XmlParserImpl extends AbstractXmlParser {

    private final XmlParserType parserType;

    /**
     * Constructs a new XmlParserImpl with the specified parser type.
     *
     * @param parserType the type of XML parser to use (StAX or DOM)
     */
    XmlParserImpl(final XmlParserType parserType) {
        this.parserType = parserType;
    }

    /**
     * Constructs a new XmlParserImpl with the specified parser type and configurations.
     *
     * @param parserType the type of XML parser to use (StAX or DOM)
     * @param xsc the XML serialization configuration
     * @param xdc the XML deserialization configuration
     */
    XmlParserImpl(final XmlParserType parserType, final XmlSerConfig xsc, final XmlDeserConfig xdc) {
        super(xsc, xdc);
        this.parserType = parserType;
    }

    /**
     * Constructs a new XmlParserImpl with the specified parser type, custom configurations,
     * and an explicit allowlist of application classes permitted in XML {@code type} attributes.
     *
     * @param parserType the XML parser type to use (DOM or StAX)
     * @param xsc the XML serialization configuration; may be {@code null} for defaults
     * @param xdc the XML deserialization configuration; may be {@code null} for defaults
     * @param allowedTypeClasses application classes permitted in XML {@code type} attributes; must not be {@code null} or contain {@code null}
     * @throws IllegalArgumentException if {@code allowedTypeClasses} is {@code null}
     * @throws NullPointerException if {@code allowedTypeClasses} contains a {@code null} element
     */
    XmlParserImpl(final XmlParserType parserType, final XmlSerConfig xsc, final XmlDeserConfig xdc, final java.util.Set<Class<?>> allowedTypeClasses)
            throws IllegalArgumentException, NullPointerException {
        super(xsc, xdc, allowedTypeClasses);
        this.parserType = parserType;
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation streams the XML output through a buffered writer, providing efficient
     * memory usage and good performance for objects of any size. The serialization process converts
     * Java objects to XML string format following the configured serialization settings.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlParser parser = new XmlParserImpl(XmlParserType.StAX);
     *
     * // Simple serialization
     * User user = new User("John", "Doe");
     * String xml = parser.serialize(user);
     *
     * // With configuration
     * XmlSerConfig config = new XmlSerConfig()
     *     .setPrettyFormat(true)
     *     .setWriteTypeInfo(false);
     * String prettyXml = parser.serialize(user, config);
     * }</pre>
     *
     * @param obj the object to serialize; may be {@code null}
     * @param config the serialization configuration (may be {@code null} for default behavior)
     * @return the XML string representation; returns empty string if {@code obj} is {@code null}
     * @throws ParsingException if the object type is not supported for serialization, if a map key, a
     *         {@code MapEntity} name or a bean property's custom name is not a valid XML element name, if a
     *         name or a value holds text that XML 1.0 cannot carry, or if more than
     *         {@link #MAX_SERIALIZATION_DEPTH} values are nested on one path (a circular reference)
     * @throws UncheckedIOException if a value serializer cannot read an underlying stream or reader while generating its XML
     *         representation
     */
    @Override
    public String serialize(final Object obj, final XmlSerConfig config) throws ParsingException, UncheckedIOException {
        if (obj == null) {
            return Strings.EMPTY;
        }

        final XmlSerConfig configToUse = check(config);
        final BufferedXmlWriter bw = Objectory.createBufferedXmlWriter();
        final IdentityHashSet<Object> serializedObjects = !configToUse.isCircularReferenceSupported() ? null : new IdentityHashSet<>();

        try {
            write(obj, configToUse, null, serializedObjects, bw, false);

            return bw.toString();
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            Objectory.recycle(bw);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation writes the XML output to a file. The file is created
     * if it doesn't exist, and the contents are flushed and properly closed after serialization.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlParser parser = new XmlParserImpl(XmlParserType.StAX);
     * User user = new User("Jane", "Smith");
     * File outputFile = new File("user.xml");
     *
     * XmlSerConfig config = new XmlSerConfig()
     *     .setPrettyFormat(true);
     * parser.serialize(user, config, outputFile);
     * }</pre>
     *
     * @param obj the object to serialize; may be {@code null}
     * @param config the serialization configuration (may be {@code null} for default behavior)
     * @param output the file to write the XML content to; must not be {@code null}
     * @throws IllegalArgumentException if {@code output} is {@code null} or a directory.
     * @throws ParsingException if the object type is not supported for serialization, if a map key, a
     *         {@code MapEntity} name or a bean property's custom name is not a valid XML element name, if a
     *         name or a value holds text that XML 1.0 cannot carry, or if more than
     *         {@link #MAX_SERIALIZATION_DEPTH} values are nested on one path (a circular reference)
     * @throws UncheckedIOException if creating, opening, writing, flushing or closing {@code output}, or reading a resource-backed value
     *         while producing XML, fails
     */
    @Override
    public void serialize(final Object obj, final XmlSerConfig config, final File output)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(output, cs.output);

        try {
            createNewFileIfNotExists(output);

            try (final Writer writer = IOUtil.newFileWriter(output)) {
                serialize(obj, config, writer);

                writer.flush();
            }
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation writes the XML output to an output stream. The stream
     * is flushed after serialization but is not closed, allowing the caller to manage the stream lifecycle.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlParser parser = new XmlParserImpl(XmlParserType.StAX);
     * User user = new User("Bob", "Johnson");
     *
     * try (OutputStream out = new FileOutputStream("user.xml")) {
     *     XmlSerConfig config = new XmlSerConfig()
     *         .setPrettyFormat(true);
     *     parser.serialize(user, config, out);
     * }
     * }</pre>
     *
     * @param obj the object to serialize; may be {@code null}
     * @param config the serialization configuration (may be {@code null} for default behavior)
     * @param output the output stream to write the XML content to; must not be {@code null}
     * @throws IllegalArgumentException if {@code output} is {@code null}.
     * @throws ParsingException if the object type is not supported for serialization, if a map key, a
     *         {@code MapEntity} name or a bean property's custom name is not a valid XML element name, if a
     *         name or a value holds text that XML 1.0 cannot carry, or if more than
     *         {@link #MAX_SERIALIZATION_DEPTH} values are nested on one path (a circular reference)
     * @throws UncheckedIOException if writing or flushing XML to {@code output}, or reading a resource-backed value during
     *         serialization, fails
     */
    @Override
    public void serialize(final Object obj, final XmlSerConfig config, final OutputStream output)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(output, cs.output);

        final XmlSerConfig configToUse = check(config);
        final BufferedXmlWriter bw = Objectory.createBufferedXmlWriter(output);
        final IdentityHashSet<Object> serializedObjects = !configToUse.isCircularReferenceSupported() ? null : new IdentityHashSet<>();
        Throwable primaryFailure = null;

        try {
            write(obj, configToUse, null, serializedObjects, bw, true);
        } catch (final IOException e) {
            final UncheckedIOException unchecked = new UncheckedIOException(e);
            primaryFailure = unchecked;
            throw unchecked;
        } catch (final Throwable t) {
            primaryFailure = t;
            throw t;
        } finally {
            try {
                // Keep Objectory.recycle(bw) in finally without letting a secondary flush failure mask primaryFailure.
                Objectory.recycle(bw);
            } catch (final Throwable recycleFailure) {
                if (primaryFailure != null) {
                    if (recycleFailure != primaryFailure) {
                        primaryFailure.addSuppressed(recycleFailure);
                    }
                } else {
                    throw recycleFailure;
                }
            }
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation writes the XML output to a writer. The writer
     * is flushed after serialization but is not closed, allowing the caller to manage the writer lifecycle.
     * If the provided writer is already a {@link BufferedXmlWriter}, it is used directly for optimal performance.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlParser parser = new XmlParserImpl(XmlParserType.StAX);
     * User user = new User("Alice", "Williams");
     *
     * StringWriter sw = new StringWriter();
     * XmlSerConfig config = new XmlSerConfig()
     *     .setPrettyFormat(true)
     *     .setWriteTypeInfo(true);
     * parser.serialize(user, config, sw);
     * String xml = sw.toString();
     * }</pre>
     *
     * @param obj the object to serialize; may be {@code null}
     * @param config the serialization configuration (may be {@code null} for default behavior)
     * @param output the writer to write the XML content to; must not be {@code null}
     * @throws IllegalArgumentException if {@code output} is {@code null}.
     * @throws ParsingException if the object type is not supported for serialization, if a map key, a
     *         {@code MapEntity} name or a bean property's custom name is not a valid XML element name, if a
     *         name or a value holds text that XML 1.0 cannot carry, or if more than
     *         {@link #MAX_SERIALIZATION_DEPTH} values are nested on one path (a circular reference)
     * @throws UncheckedIOException if writing or flushing XML to {@code output}, or reading a resource-backed value during
     *         serialization, fails
     */
    @Override
    public void serialize(final Object obj, final XmlSerConfig config, final Writer output)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(output, cs.output);

        final XmlSerConfig configToUse = check(config);
        final boolean isBufferedWriter = output instanceof BufferedXmlWriter;
        final BufferedXmlWriter bw = isBufferedWriter ? (BufferedXmlWriter) output : Objectory.createBufferedXmlWriter(output);
        final IdentityHashSet<Object> serializedObjects = !configToUse.isCircularReferenceSupported() ? null : new IdentityHashSet<>();
        Throwable primaryFailure = null;

        try {
            write(obj, configToUse, null, serializedObjects, bw, true);
        } catch (final IOException e) {
            final UncheckedIOException unchecked = new UncheckedIOException(e);
            primaryFailure = unchecked;
            throw unchecked;
        } catch (final Throwable t) {
            primaryFailure = t;
            throw t;
        } finally {
            if (!isBufferedWriter) {
                try {
                    // Keep Objectory.recycle(bw) in finally without letting a secondary flush failure mask primaryFailure.
                    Objectory.recycle(bw);
                } catch (final Throwable recycleFailure) {
                    if (primaryFailure != null) {
                        if (recycleFailure != primaryFailure) {
                            primaryFailure.addSuppressed(recycleFailure);
                        }
                    } else {
                        throw recycleFailure;
                    }
                }
            }
        }
    }

    /**
     * Maximum number of structured values (beans, maps, collections, arrays, {@code MapEntity}, ...) that may be
     * nested on one serialization path. The bound is a cycle heuristic for the default
     * {@code circularReferenceSupported=false} mode, which tracks no object identities: a graph deeper than this
     * is rejected with a {@link ParsingException} instead of unwinding in {@link StackOverflowError}.
     * 256 levels stay well inside a 512 KB thread stack.
     */
    static final int MAX_SERIALIZATION_DEPTH = 256;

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
    protected void write(final Object obj, final XmlSerConfig config, final String indentation, final IdentityHashSet<Object> serializedObjects,
            final BufferedXmlWriter bw, final boolean flush) throws ParsingException, IOException {
        final XmlSerConfig configToUse = check(config);

        if (obj == null) {
            IOUtil.write(Strings.EMPTY, bw);

            if (flush) {
                bw.flush();
            }

            return;
        }

        final Class<?> cls = obj.getClass();
        final Type<Object> type = Type.of(cls);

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
                    if (type.isObjectArray()) {
                        writeArray(obj, configToUse, indentation, serializedObjects, type, bw);
                    } else if (type.isCollection()) {
                        writeCollection((Collection<?>) obj, configToUse, indentation, serializedObjects, type, bw);
                    } else {
                        writeXmlScalar(bw, type, obj, configToUse, "Root value");
                    }

                    break;

                case ENTITY:
                    writeBean(obj, configToUse, indentation, serializedObjects, type, bw);

                    break;

                case MAP:
                    writeMap((Map<?, ?>) obj, configToUse, indentation, serializedObjects, type, bw);

                    break;

                case MAP_ENTITY:
                    writeMapEntity((MapEntity) obj, configToUse, indentation, serializedObjects, type, bw);

                    break;

                case ARRAY:
                    writeArray(obj, configToUse, indentation, serializedObjects, type, bw);

                    break;

                case COLLECTION:
                    writeCollection((Collection<?>) obj, configToUse, indentation, serializedObjects, type, bw);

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

    /**
     * Writes a bean object to XML, emitting the enclosing element and serializing each
     * serializable property.
     *
     * @param obj the bean to write
     * @param config the serialization configuration
     * @param indentation the current indentation string for pretty printing, or {@code null}
     * @param serializedObjects set of already serialized objects for circular reference detection, or {@code null}
     * @param type the type information for the bean
     * @param bw the buffered XML writer
     * @throws ParsingException if no serializable property is found in the bean class and {@code config.isFailOnEmptyBean()} is {@code true}; with
     *         the flag off such a bean is written as an empty element
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    protected void writeBean(final Object obj, final XmlSerConfig config, final String indentation, final IdentityHashSet<Object> serializedObjects,
            final Type<Object> type, final BufferedXmlWriter bw) throws ParsingException, IOException {
        //    if (hasCircularReference(obj, serializedObjects, config, bw)) {
        //        return;
        //    }

        final Class<?> cls = type.javaType();
        final BeanInfo beanInfo = ParserUtil.getBeanInfo(type.reflectType());

        // Gate on the flag only, exactly like JsonParserImpl.writeBean: the code below already emits the
        // start and end tags, so with the flag off an all-ignored bean is written as an empty element.
        if (N.isEmpty(beanInfo.jsonXmlSerializablePropInfos) && config.isFailOnEmptyBean()) {
            throw new ParsingException("No serializable property is found in class: " + ClassUtil.getCanonicalClassName(cls));
        }

        final boolean tagByPropertyName = config.isTagByPropertyName();
        final boolean writeTypeInfo = config.isWriteTypeInfo();
        final boolean isPrettyFormat = config.isPrettyFormat();
        final NamingPolicy jsonXmlNamingPolicy = config.getPropNamingPolicy() == null ? beanInfo.jsonXmlNamingPolicy : config.getPropNamingPolicy();
        final int nameTagIdx = jsonXmlNamingPolicy.ordinal();

        if (tagByPropertyName) {
            beanInfo.xmlNameTags[nameTagIdx].checkXmlName(true, "Class name");
        }

        if (isPrettyFormat && indentation != null) {
            bw.write(IOUtil.LINE_SEPARATOR_UNIX);
            bw.write(indentation);
        }

        if (tagByPropertyName) {
            if (writeTypeInfo) {
                bw.write(beanInfo.xmlNameTags[nameTagIdx].namedStartWithType);
            } else {
                bw.write(beanInfo.xmlNameTags[nameTagIdx].namedStart);
            }
        } else {
            if (writeTypeInfo) {
                bw.write(beanInfo.xmlNameTags[nameTagIdx].epStartWithType);
            } else {
                bw.write(beanInfo.xmlNameTags[nameTagIdx].epStart);
            }
        }

        final String propIndentation = isPrettyFormat ? ((indentation == null ? Strings.EMPTY : indentation) + config.getIndentation()) : null;

        writeProperties(obj, config, propIndentation, serializedObjects, type, beanInfo, bw);

        if (isPrettyFormat) {
            bw.write(IOUtil.LINE_SEPARATOR_UNIX);

            if (indentation != null) {
                bw.write(indentation);
            }
        }

        if (tagByPropertyName) {
            bw.write(beanInfo.xmlNameTags[nameTagIdx].namedEnd);
        } else {
            bw.write(beanInfo.xmlNameTags[nameTagIdx].epEnd);
        }
    }

    /**
     * Writes the serializable properties of a bean object to XML.
     *
     * <p>An {@code Optional}/{@code Nullable} property is written as the value it holds: an empty wrapper
     * produces the same {@code isNull="true"} element as a {@code null} property (and is dropped by
     * {@link Exclusion#NULL}), a present one produces its unwrapped value. An empty wrapper held by a property
     * declared {@code Object} is written as {@code null} the same way, so it reads back as {@code null}, as in a map; a
     * present one held there is written as its value. A tuple-like property
     * ({@code Pair}, {@code Triple}, {@code Tuple1..9}, {@code Indexed}, {@code Timed}, {@code Map.Entry}) is written as its
     * JSON text so that a comma inside a String slot stays inside that slot. Neither shape carries a
     * {@code type} attribute, because the element holds the unwrapped value rather than the wrapper.</p>
     *
     * <p>With {@code circularReferenceSupported}, a property value that is still being written further up (a circular
     * reference) is written as the {@code isNull="true"} element of a {@code null} property, so it reads back as
     * {@code null}; unlike a {@code null} property it is not dropped by {@link Exclusion#NULL}.</p>
     *
     * @param obj the bean whose properties are to be written
     * @param config the serialization configuration
     * @param propIndentation the indentation string applied to each property, or {@code null}
     * @param serializedObjects set of already serialized objects for circular reference detection, or {@code null}
     * @param type the type information for the bean
     * @param bw the buffered XML writer
     * @throws ParsingException if a property that is written has a custom name that {@code tagByPropertyName} would put in element-name position
     *         and that is not a valid XML element name, or that holds text XML 1.0 cannot carry (which no amount of attribute escaping can rescue),
     *         or if a property value holds such text
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    protected void writeProperties(final Object obj, final XmlSerConfig config, final String propIndentation, final IdentityHashSet<Object> serializedObjects,
            final Type<Object> type, final BufferedXmlWriter bw) throws ParsingException, IOException {
        writeProperties(obj, config, propIndentation, serializedObjects, type, ParserUtil.getBeanInfo(type.reflectType()), bw);
    }

    private void writeProperties(final Object obj, final XmlSerConfig config, final String propIndentation, final IdentityHashSet<Object> serializedObjects,
            final Type<Object> type, final BeanInfo beanInfo, final BufferedXmlWriter bw) throws ParsingException, IOException {
        final Class<?> cls = type.javaType();

        final Exclusion exclusion = getExclusion(config, beanInfo);

        final boolean ignoreNullProperty = (exclusion == Exclusion.NULL) || (exclusion == Exclusion.DEFAULT);
        final boolean ignoreDefaultProperty = (exclusion == Exclusion.DEFAULT);

        final Collection<String> ignoredClassPropNames = config.getIgnoredPropNames(cls);
        final boolean tagByPropertyName = config.isTagByPropertyName();
        final boolean writeTypeInfo = config.isWriteTypeInfo();
        final boolean isPrettyFormat = config.isPrettyFormat();
        final NamingPolicy jsonXmlNamingPolicy = config.getPropNamingPolicy() == null ? beanInfo.jsonXmlNamingPolicy : config.getPropNamingPolicy();
        final int nameTagIdx = jsonXmlNamingPolicy.ordinal();

        final String nextIndentation = isPrettyFormat ? ((propIndentation == null ? Strings.EMPTY : propIndentation) + config.getIndentation()) : null;
        final PropInfo[] propInfoList = config.isSkipTransientField() ? beanInfo.nonTransientSeriPropInfos : beanInfo.jsonXmlSerializablePropInfos;
        PropInfo propInfo = null;
        String propName = null;
        Object propValue = null;

        for (final PropInfo element : propInfoList) {
            propInfo = element;
            propName = propInfo.name;

            if (propInfo.jsonXmlExpose == JsonXmlField.Direction.DESERIALIZE_ONLY
                    || ((ignoredClassPropNames != null) && ignoredClassPropNames.contains(propName))) {
                continue;
            }

            propValue = propInfo.getPropValue(obj);

            // An empty Optional/Nullable is written like a null property (its own serializeTo would emit the JSON
            // literal "null", which the reader hands to the ELEMENT type: unreadable for anything but a String);
            // a present one is written as its unwrapped element.
            final boolean unwrapped = propValue != null && propInfo.jsonXmlType.isOptionalOrNullable();

            if (unwrapped) {
                propValue = unwrapOptional(propValue);

                // Unwrap nested wrappers completely, as writeMap/writeElement do: Optional.of(Optional.empty()) is
                // written like a null property, not as an empty element.
                while (propValue != null && Type.of(propValue.getClass()).isOptionalOrNullable()) {
                    propValue = unwrapOptional(propValue);
                }
            } else if (propValue != null && !propInfo.isJsonRawValue && !propInfo.hasFormat && mayHoldUndeclaredOptional(propInfo.jsonXmlType)
                    && isEmptyOptional(propValue)) {
                // An EMPTY wrapper held by a property declared Object (any type writeValue hands to write()) is written like
                // a null property as well: it reads back as null and is dropped by Exclusion.NULL, as writeMap writes the
                // same value in a map. It used to reach writeValue, whose empty element read back as "" (and, before that,
                // the wrapper's JSON literal null read back as the String "null"). A present wrapper keeps the writeValue
                // path; a present-null Nullable is rejected here with the ParsingException writeValue raised for it.
                propValue = null;
            }

            // The element carries the UNWRAPPED value (or the isNull marker), never the wrapper itself, so the
            // wrapper's own name must not be written as the type attribute: it describes the wrong shape and the
            // readers reject it ("XML type attribute is not allowed: JdkOptionalInt"). The declared property type
            // is what re-wraps the value on the way back. The same holds for a Pair/Triple/Tuple/Timed/Indexed/Map.Entry
            // property, which is written as its text form.
            final boolean writeTypeInfoForProp = writeTypeInfo && !propInfo.jsonXmlType.isOptionalOrNullable() && !isTupleLike(propInfo.jsonXmlType);

            if ((ignoreNullProperty && propValue == null) || (ignoreDefaultProperty && propValue != null && (propInfo.jsonXmlType != null)
                    && propInfo.jsonXmlType.isPrimitive() && propValue.equals(propInfo.jsonXmlType.defaultValue()))) {
                continue;
            }

            // A custom name (@JsonXmlField/@JSONField/@JsonProperty) is handed through verbatim, and with
            // tagByPropertyName it lands in element-name position, where XML has no escaping mechanism:
            // @JsonProperty("a b") wrote <a b>v</a b>, which no XML reader accepts. ParserUtil.XmlNameTag
            // escapes the name for the ep* (attribute) style and leaves this check to the writers, which alone
            // know which style is in use. Checked after the ignore/exclusion filters, exactly as for a map key,
            // so a property that is not written cannot make serialization fail. The ep* style is escaped, but
            // escaping cannot rescue a character XML 1.0 has no representation for: a name holding U+0001
            // wrote name="a&#x1;b", which this parser's own reader rejects ("Illegal character entity"), and
            // the same code unit in a property VALUE is already rejected by writeXmlScalar.
            propInfo.xmlNameTags[nameTagIdx].checkXmlName(tagByPropertyName, "Property name");

            // A circular reference (circularReferenceSupported: the value is still being written further up) is written
            // as the null property element, as writeElement writes it for a collection/array element and the JSON parser
            // writes null: writeValue would leave the element empty, which read back as "" instead of null, and an
            // unwrapped Optional/Nullable holding an enclosing ancestor would otherwise duplicate the ancestor in JSON.
            // Tested after the exclusion filter, which sees the non-null value, so the property is still written (as in JSON).
            final boolean isCircular = propValue != null && !propInfo.isJsonRawValue && !propInfo.hasFormat
                    && isCircularPropertyValue(propValue, unwrapped, propInfo.jsonXmlType, serializedObjects, config);

            if (isPrettyFormat) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                bw.write(propIndentation);
            }

            if (propValue == null || isCircular) {
                if (tagByPropertyName) {
                    if (writeTypeInfoForProp) {
                        bw.write(propInfo.xmlNameTags[nameTagIdx].namedNullWithType);
                    } else {
                        bw.write(propInfo.xmlNameTags[nameTagIdx].namedNull);
                    }
                } else {
                    if (writeTypeInfoForProp) {
                        bw.write(propInfo.xmlNameTags[nameTagIdx].epNullWithType);
                    } else {
                        bw.write(propInfo.xmlNameTags[nameTagIdx].epNull);
                    }
                }
            } else {
                if (tagByPropertyName) {
                    if (writeTypeInfoForProp) {
                        bw.write(propInfo.xmlNameTags[nameTagIdx].namedStartWithType);
                    } else {
                        bw.write(propInfo.xmlNameTags[nameTagIdx].namedStart);
                    }
                } else {
                    if (writeTypeInfoForProp) {
                        bw.write(propInfo.xmlNameTags[nameTagIdx].epStartWithType);
                    } else {
                        bw.write(propInfo.xmlNameTags[nameTagIdx].epStart);
                    }
                }

                if (propInfo.isJsonRawValue) {
                    // Raw JSON: write the serialized payload verbatim apart from the three markup characters,
                    // which writeEmbeddedRawJson entity-escapes so the document stays well-formed. strType.serializeTo
                    // would quote/escape everything and produce <metadata>"{\"k\":\"v\"}"</metadata>.
                    writeEmbeddedRawJson(bw, propValue, config);
                } else if (unwrapped) {
                    writeUnwrappedValue(bw, propInfo.jsonXmlType.elementType(), propValue, config, "Property", propName);
                } else if (propInfo.hasFormat) {
                    propInfo.writePropValue(bw, propValue, config);
                } else {
                    writeValue(propValue, config, isPrettyFormat, propIndentation, nextIndentation, serializedObjects, propInfo, propInfo.jsonXmlType, bw);
                }

                if (tagByPropertyName) {
                    bw.write(propInfo.xmlNameTags[nameTagIdx].namedEnd);
                } else {
                    bw.write(propInfo.xmlNameTags[nameTagIdx].epEnd);
                }
            }
        }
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
        //    if (hasCircularReference(m, serializedObjects, config, bw)) {
        //        return;
        //    }

        final Collection<String> ignoredClassPropNames = config.getIgnoredPropNames(Map.class);
        // final boolean ignoreNullProperty = (config.getExclusion() == Exclusion.NULL) || (config.getExclusion() == Exclusion.DEFAULT);
        final boolean writeTypeInfo = config.isWriteTypeInfo();
        final boolean isPrettyFormat = config.isPrettyFormat();

        if (isPrettyFormat && indentation != null) {
            bw.write(IOUtil.LINE_SEPARATOR_UNIX);
            bw.write(indentation);
        }

        if (writeTypeInfo) {
            bw.write(XmlConstants.START_MAP_ELE_WITH_TYPE);
            bw.write(type.xmlName());
            bw.write(XmlConstants.CLOSE_ATTR_AND_ELE);
        } else {
            bw.write(XmlConstants.MAP_ELE_START);
        }

        final String propIndentation = isPrettyFormat ? ((indentation == null ? Strings.EMPTY : indentation) + config.getIndentation()) : null;
        final String nextIndentation = isPrettyFormat ? (propIndentation + config.getIndentation()) : null;

        String strKey = null;
        Type<Object> valueType = null;
        Object key = null;
        Object value = null;

        for (final Map.Entry<Object, Object> entry : ((Map<Object, Object>) m).entrySet()) {
            key = entry.getKey();

            while (key != null && !(key instanceof String) && Type.of(key.getClass()).isOptionalOrNullable()) {
                // The same unwrapping the value gets below, and the one JsonParserImpl and
                // AbacusXmlParserImpl.writeMap already apply to a key: without it the wrapper's own toString
                // became the element name, so a present wrapper key failed ("Map key 'Optional[k]' is not a
                // valid XML element name") while an EMPTY one was written as <Optional.empty> and read back as
                // the String key "Optional.empty". Unwrapped before strKey so the ignored-name filter and the
                // element name both see the key the entry is actually written under.
                key = unwrapOptional(key);
            }

            strKey = key == null ? NULL_STRING : key.toString();

            // Filtered on the name the entry is actually written (and read back) under: a null key becomes the
            // element <null>, so it is ignored by the name "null", exactly as the reader filters it. Testing the
            // bare null key also called contains(null), which throws on a Set.of(..) - the very shape
            // ParserConfig.setIgnoredPropNames' own examples use.
            if (ignoredClassPropNames != null && ignoredClassPropNames.contains(strKey)) {
                continue;
            }

            // The key becomes the element name, and XML cannot escape a name: report it here rather than write a
            // document that neither backend can read back (<map><1>a</1></map>). Checked after the ignore filter
            // so an ignored entry with an unusable key does not throw.
            checkXmlElementName(strKey, "Map key");

            value = entry.getValue();
            valueType = value == null ? null : Type.of(value.getClass());

            while (valueType != null && valueType.isOptionalOrNullable()) {
                // As for a bean property (and as AbacusXmlParserImpl.writeMap does): an empty wrapper is written
                // as the isNull form, a present one as its unwrapped value with the unwrapped value's own type.
                // The wrapper's own name is not in the type-attribute allowlist, so writing it made the DOM
                // backend reject this parser's own output ("XML type attribute is not allowed: Nullable<Object>").
                value = unwrapOptional(value);
                valueType = value == null ? null : Type.of(value.getClass());
            }

            //    if (ignoreNullProperty && value == null) {
            //        continue;
            //    }

            if (isPrettyFormat) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                bw.write(propIndentation);
            }

            // A circular value (still being written further up) is written as the null entry, as writeElement writes a
            // circular collection/array element: writeValue would leave <key></key> empty, which read back as "".
            if (value == null || isCircularValue(value, valueType, serializedObjects, config)) {
                bw.write(SK._LESS_THAN);
                bw.write(strKey);
                bw.write(XmlConstants.IS_NULL_ATTR);
                bw.write(XmlConstants.END_ELEMENT);
            } else {
                bw.write(SK._LESS_THAN);
                bw.write(strKey);

                // Same suppression as writeProperties/writeElement: a tuple-like value is written as its JSON
                // text, so its own xmlName describes the wrong shape and is not an accepted type-attribute name -
                // writing it made the DOM backend reject this parser's own output.
                if (writeTypeInfo && !isTupleLike(valueType)) {
                    bw.write(XmlConstants.START_TYPE_ATTR);
                    bw.write(valueType.xmlName());
                    bw.write(XmlConstants.CLOSE_ATTR_AND_ELE);
                } else {
                    bw.write(SK._GREATER_THAN);
                }

                writeValue(value, config, isPrettyFormat, propIndentation, nextIndentation, serializedObjects, null, valueType, bw);

                bw.write(SK._LESS_THAN);
                bw.write(SK._SLASH);
                bw.write(strKey);
                bw.write(SK._GREATER_THAN);
            }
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
        //    if (hasCircularReference(mapEntity, serializedObjects, config, bw)) {
        //        return;
        //    }

        // The entity name goes into element-name position (both tags below), exactly like the property names
        // checked further down, and MapEntity accepts any String - including "" and "a b" - as its name.
        checkXmlElementName(mapEntity.entityName(), "MapEntity name");

        final NamingPolicy jsonXmlNamingPolicy = config.getPropNamingPolicy();
        final Collection<String> ignoredClassPropNames = config.getIgnoredPropNames(Map.class);
        // final boolean ignoreNullProperty = (config.getExclusion() == Exclusion.NULL) || (config.getExclusion() == Exclusion.DEFAULT);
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

        final String propIndentation = isPrettyFormat ? ((indentation == null ? Strings.EMPTY : indentation) + config.getIndentation()) : null;
        final String nextIndentation = isPrettyFormat ? (propIndentation + config.getIndentation()) : null;

        Object value = null;
        Type<Object> valueType = null;

        for (final Map.Entry<String, Object> entry : mapEntity.entrySet()) {
            String key = entry.getKey();
            if ((ignoredClassPropNames != null) && ignoredClassPropNames.contains(key)) {
                continue;
            }

            value = entry.getValue();
            valueType = value == null ? null : Type.of(value.getClass());

            while (valueType != null && valueType.isOptionalOrNullable()) {
                // Same as writeMap/writeProperties: an empty wrapper becomes the isNull form and a present one
                // its unwrapped value; the wrapper's own name is not an accepted type attribute.
                value = unwrapOptional(value);
                valueType = value == null ? null : Type.of(value.getClass());
            }

            //    if (ignoreNullProperty && value == null) {
            //        continue;
            //    }

            if (isPrettyFormat) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                bw.write(propIndentation);
            }

            key = jsonXmlNamingPolicy == null ? key : jsonXmlNamingPolicy.convert(key);

            // Checked AFTER the naming policy: the converted name is what lands in the document.
            checkXmlElementName(key, "MapEntity property name");

            // Same as writeMap: a circular value is written as the null entry, not as an empty element that read back as "".
            if (value == null || isCircularValue(value, valueType, serializedObjects, config)) {
                bw.write(SK._LESS_THAN);
                bw.write(key);
                bw.write(XmlConstants.IS_NULL_ATTR);
                bw.write(XmlConstants.END_ELEMENT);
            } else {
                bw.write(SK._LESS_THAN);
                bw.write(key);

                // Same suppression as writeProperties/writeElement: a tuple-like value is written as its JSON
                // text, so its own xmlName describes the wrong shape and is not an accepted type-attribute name -
                // writing it made the DOM backend reject this parser's own output.
                if (writeTypeInfo && !isTupleLike(valueType)) {
                    bw.write(XmlConstants.START_TYPE_ATTR);
                    bw.write(valueType.xmlName());
                    bw.write(XmlConstants.CLOSE_ATTR_AND_ELE);
                } else {
                    bw.write(SK._GREATER_THAN);
                }

                writeValue(value, config, isPrettyFormat, propIndentation, nextIndentation, serializedObjects, null, valueType, bw);

                bw.write(SK._LESS_THAN);
                bw.write(SK._SLASH);
                bw.write(key);
                bw.write(SK._GREATER_THAN);
            }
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
     * @throws ParsingException if the element holds text that XML 1.0 cannot carry
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    private void writeElement(final Object e, final XmlSerConfig config, final String indentation, final IdentityHashSet<Object> serializedObjects,
            final BufferedXmlWriter bw, final String what, final String propName) throws ParsingException, IOException {
        Object value = e;
        Type<Object> eleType = value == null ? null : Type.of(value.getClass());

        while (eleType != null && eleType.isOptionalOrNullable()) {
            // Unwrap before the null and structured tests, as AbacusXmlParserImpl.writeArray does. An absent
            // optional needs the explicit null marker: both DOM and StAX apply the selected type's empty-string
            // conversion to an empty <e>. A present value carries its own type and structure, not the wrapper's.
            value = unwrapOptional(value);
            eleType = value == null ? null : Type.of(value.getClass());
        }

        if (value != null && (!eleType.isSerializable() || eleType.isObjectArray() || eleType.isCollection())) {
            if (serializedObjects != null && config.isCircularReferenceSupported() && serializedObjects.contains(value)) {
                // A circular reference (the value is being written further up): write a null element, as the JSON parser
                // writes null, so the enclosing collection/array keeps its element count instead of losing the element.
                if (config.isPrettyFormat()) {
                    bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                    if (indentation != null) {
                        bw.write(indentation);
                    }
                }

                bw.write(XmlConstants.NULL_NULL_ELE);

                return;
            }

            // Structured values bring their own element (and their own pretty-format indentation).
            write(value, config, indentation, serializedObjects, bw, false);

            return;
        }

        if (config.isPrettyFormat()) {
            bw.write(IOUtil.LINE_SEPARATOR_UNIX);

            if (indentation != null) {
                bw.write(indentation);
            }
        }

        if (value == null) {
            bw.write(XmlConstants.NULL_NULL_ELE);

            return;
        }

        final boolean isTuple = isTupleLike(eleType);

        // A tuple-like element holds its JSON text, not a value of its own handler's shape, and its name is not in
        // the type-attribute allowlist: writing it would make the DOM reader reject this parser's own document.
        if (config.isWriteTypeInfo() && !isTuple) {
            bw.write(XmlConstants.START_E_ELE_WITH_TYPE);
            bw.write(eleType.xmlName());
            bw.write(XmlConstants.CLOSE_ATTR_AND_ELE);
        } else {
            bw.write(XmlConstants.E_ELE_START);
        }

        if (isTuple) {
            writeUnwrappedValue(bw, eleType, value, config, what, propName);
        } else {
            writeXmlScalar(bw, eleType, value, config, what, propName);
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
        //    if (hasCircularReference(obj, serializedObjects, config, bw)) {
        //        return;
        //    }

        final boolean writeTypeInfo = config.isWriteTypeInfo();
        final boolean isPrettyFormat = config.isPrettyFormat();

        if (isPrettyFormat && indentation != null) {
            bw.write(IOUtil.LINE_SEPARATOR_UNIX);
            bw.write(indentation);
        }

        if (writeTypeInfo) {
            bw.write(XmlConstants.START_ARRAY_ELE_WITH_TYPE);
            bw.write(type.xmlName());
            bw.write(XmlConstants.CLOSE_ATTR_AND_ELE);
        } else {
            bw.write(XmlConstants.ARRAY_ELE_START);
        }

        final String nextIndentation = isPrettyFormat ? ((indentation == null ? Strings.EMPTY : indentation) + config.getIndentation()) : null;
        final Object[] a = (Object[]) obj;
        final boolean isSerializableByJson = isSerializableByJson(a);

        if (isSerializableByJson) {
            // jsonParser.serialize(bw, a);

            writeEmbeddedJson(bw, a, config);
        } else {
            for (final Object e : a) {
                writeElement(e, config, nextIndentation, serializedObjects, bw, "Array element", null);
            }
        }

        if (isPrettyFormat && !isSerializableByJson) {
            bw.write(IOUtil.LINE_SEPARATOR_UNIX);

            if (indentation != null) {
                bw.write(indentation);
            }
        }

        bw.write(XmlConstants.ARRAY_ELE_END);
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
        //    if (hasCircularReference(c, serializedObjects, config, bw)) {
        //        return;
        //    }

        final boolean writeTypeInfo = config.isWriteTypeInfo();
        final boolean isPrettyFormat = config.isPrettyFormat();

        if (isPrettyFormat && indentation != null) {
            bw.write(IOUtil.LINE_SEPARATOR_UNIX);
            bw.write(indentation);
        }

        if (type.isList()) {
            if (writeTypeInfo) {
                bw.write(XmlConstants.START_LIST_ELE_WITH_TYPE);
                bw.write(type.xmlName());
                bw.write(XmlConstants.CLOSE_ATTR_AND_ELE);
            } else {
                bw.write(XmlConstants.LIST_ELE_START);
            }
        } else if (type.isSet()) {
            if (writeTypeInfo) {
                bw.write(XmlConstants.START_SET_ELE_WITH_TYPE);
                bw.write(type.xmlName());
                bw.write(XmlConstants.CLOSE_ATTR_AND_ELE);
            } else {
                bw.write(XmlConstants.SET_ELE_START);
            }
        } else {
            if (writeTypeInfo) {
                bw.write(XmlConstants.START_COLLECTION_ELE_WITH_TYPE);
                bw.write(type.xmlName());
                bw.write(XmlConstants.CLOSE_ATTR_AND_ELE);
            } else {
                bw.write(XmlConstants.COLLECTION_ELE_START);
            }
        }

        final String nextIndentation = isPrettyFormat ? ((indentation == null ? Strings.EMPTY : indentation) + config.getIndentation()) : null;
        final boolean isSerializableByJson = isSerializableByJson(c);

        if (isSerializableByJson) {
            // jsonParser.serialize(bw, c);

            writeEmbeddedJson(bw, c, config);
        } else {
            for (final Object e : c) {
                writeElement(e, config, nextIndentation, serializedObjects, bw, "Collection element", null);
            }
        }

        if (isPrettyFormat && !isSerializableByJson) {
            bw.write(IOUtil.LINE_SEPARATOR_UNIX);

            if (indentation != null) {
                bw.write(indentation);
            }
        }

        if (type.isList()) {
            bw.write(XmlConstants.LIST_ELE_END);
        } else if (type.isSet()) {
            bw.write(XmlConstants.SET_ELE_END);
        } else {
            bw.write(XmlConstants.COLLECTION_ELE_END);
        }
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
     * @throws ParsingException if the value holds text that XML 1.0 cannot carry
     * @throws IOException if writing or flushing the serialized content to {@code bw} fails
     */
    protected void writeValue(final Object value, final XmlSerConfig config, final boolean isPrettyFormat, final String propIndentation,
            final String nextIndentation, final IdentityHashSet<Object> serializedObjects, final PropInfo propInfo, final Type<Object> valueType,
            final BufferedXmlWriter bw) throws ParsingException, IOException {
        //    if (hasCircularReference(value, serializedObjects)) {
        //        return;
        //    }

        if (propInfo != null && propInfo.isJsonRawValue) {
            writeEmbeddedRawJson(bw, value, config);
        } else if (valueType.isSerializable()) {
            if (valueType.isObjectArray() || valueType.isCollection()) {
                // jsonParser.serialize(bw, value);

                writeEmbeddedJson(bw, value, config);
            } else if (valueType.isOptionalOrNullable() || isTupleLike(valueType)) {
                // The wrapper's own serializeTo would write the JSON literal "null" for an empty optional and
                // unquoted String slots for a tuple (a comma inside a slot then breaks the value); the unwrapped
                // element and the tuple's JSON text are what the matching valueOf reads back.
                final Object unwrapped = unwrapOptional(value);

                if (unwrapped != null) {
                    writeUnwrappedValue(bw, valueType.isOptionalOrNullable() ? valueType.elementType() : valueType, unwrapped, config, "Value",
                            propInfo == null ? null : propInfo.name);
                }
            } else {
                if (propInfo != null && propInfo.hasFormat) {
                    propInfo.writePropValue(bw, value, config);
                } else {
                    writeXmlScalar(bw, valueType, value, config, "Value", propInfo == null ? null : propInfo.name);
                }
            }
        } else if (valueType.isObjectArray()) {
            if (serializedObjects != null && hasCircularReference(value, valueType, serializedObjects, config)) {
                return;
            }

            try {
                final Object[] a = (Object[]) value;
                final boolean isSerializableByJson = isSerializableByJson(a);

                if (isSerializableByJson) {
                    // jsonParser.serialize(bw, a);

                    writeEmbeddedJson(bw, a, config);
                } else {
                    // The property name is formatted into the diagnostic only if an element fails validation.
                    for (final Object e : a) {
                        writeElement(e, config, nextIndentation, serializedObjects, bw, "Value", propInfo == null ? null : propInfo.name);
                    }

                    if (isPrettyFormat) {
                        bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                        bw.write(propIndentation);
                    }
                }
            } finally {
                if (serializedObjects != null) {
                    serializedObjects.remove(value);
                }
            }

        } else if (valueType.isCollection()) {
            if (serializedObjects != null && hasCircularReference(value, valueType, serializedObjects, config)) {
                return;
            }

            try {
                final Collection<?> c = (Collection<?>) value;
                final boolean isSerializableByJson = isSerializableByJson(c);

                if (isSerializableByJson) {
                    // jsonParser.serialize(bw, c);

                    writeEmbeddedJson(bw, c, config);
                } else {
                    // The property name is formatted into the diagnostic only if an element fails validation.
                    for (final Object e : c) {
                        writeElement(e, config, nextIndentation, serializedObjects, bw, "Value", propInfo == null ? null : propInfo.name);
                    }

                    if (isPrettyFormat) {
                        bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                        bw.write(propIndentation);
                    }
                }
            } finally {
                if (serializedObjects != null) {
                    serializedObjects.remove(value);
                }
            }

        } else {
            // An Object-typed property (or direct caller) holding a runtime Optional/Nullable or tuple-like value
            // must go through writeUnwrappedValue rather than write() -> writeXmlScalar: empty optionals stay empty,
            // present optionals keep XmlSerConfig settings, and tuple-like values keep JSON quoting and XML 1.0 checks.
            if (!valueType.isBean() && !valueType.isMap()) {
                final Type<?> runtimeType = Type.of(value.getClass());

                if (runtimeType.isOptionalOrNullable() || isTupleLike(runtimeType)) {
                    final Object unwrapped = unwrapOptional(value);

                    if (unwrapped != null) {
                        writeUnwrappedValue(bw, null, unwrapped, config, "Value", propInfo == null ? null : propInfo.name);
                    }

                    return;
                }
            }

            // A repeated object (circularReferenceSupported) is still held by an enclosing level, and write()
            // then emits nothing at all: tested before write(), which removes a completed value from the set.
            // writeProperties, writeMap and writeMapEntity write such a value as their null element before reaching
            // this method (see isCircularValue); only a direct caller still gets the empty element here.
            final boolean isRepeatedObject = serializedObjects != null && serializedObjects.contains(value);

            write(value, config, nextIndentation, serializedObjects, bw, false);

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

    // Whether writeValue(value, ..., valueType, ...) would write a repeated (circular) reference as an EMPTY element:
    // circular references are tracked (circularReferenceSupported), the value is still being written by an enclosing
    // level, and the type is not serializable, so writeValue hands the value to write() or to the element loop of its
    // array/collection branch, both of which emit nothing for it. Only tracked (structured) values are ever in the set.
    // A serializable type keeps its own (embedded JSON / scalar) path.
    static boolean isCircularValue(final Object value, final Type<?> valueType, final IdentityHashSet<Object> serializedObjects, final XmlSerConfig config) {
        return serializedObjects != null && config.isCircularReferenceSupported() && value != null && !valueType.isSerializable()
                && serializedObjects.contains(value);
    }

    static boolean isCircularPropertyValue(final Object propValue, final boolean unwrapped, final Type<?> declaredType,
            final IdentityHashSet<Object> serializedObjects, final XmlSerConfig config) {
        if (serializedObjects == null || !config.isCircularReferenceSupported() || propValue == null) {
            return false;
        }
        if (unwrapped) {
            return serializedObjects.contains(propValue) && !Type.of(propValue.getClass()).isSerializable();
        }
        if (mayHoldUndeclaredOptional(declaredType)) {
            Object target = propValue;
            while (target != null && Type.of(target.getClass()).isOptionalOrNullable()) {
                target = unwrapOptional(target);
            }
            return target != null && serializedObjects.contains(target) && !Type.of(target.getClass()).isSerializable();
        }
        return !declaredType.isSerializable() && serializedObjects.contains(propValue);
    }

    // Whether value is an Optional/Nullable wrapper (possibly nested) holding nothing; a present-null Nullable is
    // rejected by unwrapOptional, with the ParsingException write() raised for it.
    static boolean isEmptyOptional(final Object value) throws ParsingException {
        Object cur = value;
        boolean unwrapped = false;

        while (cur != null && Type.of(cur.getClass()).isOptionalOrNullable()) {
            cur = unwrapOptional(cur);
            unwrapped = true;
        }

        return unwrapped && cur == null;
    }

    // Whether a property declared as declaredType reaches the last branch of writeValue (written by write()), the only one
    // that receives a runtime Optional/Nullable its declared type does not unwrap: Object, for example. A bean or map
    // property cannot hold a wrapper, so the common nested-bean properties skip the per-value type lookup.
    static boolean mayHoldUndeclaredOptional(final Type<?> declaredType) {
        return !declaredType.isSerializable() && !declaredType.isObjectArray() && !declaredType.isCollection() && !declaredType.isBean()
                && !declaredType.isMap();
    }

    // Whether write(value, ...) writes the value as element text rather than as a nested element.
    private static boolean isBareScalar(final Object value) {
        final Type<Object> type = Type.of(value.getClass());

        return type.serializationType() == SerializationType.SERIALIZABLE && !type.isObjectArray() && !type.isCollection();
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
     * <p>This implementation uses StAX (Streaming API for XML) or DOM parsing depending on the parser type
     * configured during construction. StAX provides efficient streaming parsing with minimal memory overhead,
     * while DOM loads the entire document into memory for tree-based processing.</p>
     *
     * <p>The whole String must be one XML document: content after the root element other than whitespace,
     * comments and processing instructions (a second root element, text, a CDATA section) is rejected with a
     * {@link ParsingException} by both parser types.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlParser parser = new XmlParserImpl(XmlParserType.StAX);
     *
     * String xml = "<user><name>John</name><age>30</age></user>";
     * Type<User> userType = Type.of(User.class);
     * User user = parser.deserialize(xml, null, userType);
     *
     * // With configuration
     * XmlDeserConfig config = new XmlDeserConfig()
     *     .setIgnoreUnmatchedProperty(true);
     * User user2 = parser.deserialize(xml, config, userType);
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the XML string to deserialize; may be {@code null} or empty
     * @param config the deserialization configuration (may be {@code null} for default behavior)
     * @param targetType the Type descriptor of the object to create; must not be {@code null}
     * @return the deserialized object of type {@code T}; returns the target type's default value if {@code source} is {@code null} or empty
     * @throws IllegalArgumentException if {@code targetType} is {@code null}
     * @throws ParsingException if the XML structure doesn't match the target type or is malformed
     * @throws UncheckedIOException if the DOM backend or a delegated value reader reports an {@code IOException} while consuming the XML
     *         text
     */
    @Override
    public <T> T deserialize(final String source, final XmlDeserConfig config, final Type<? extends T> targetType)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(targetType, cs.targetType);

        if (Strings.isEmpty(source)) {
            return targetType.defaultValue();
        }

        final BufferedReader br = Objectory.createBufferedReader(source);

        try {
            return read(br, config, null, targetType, true);
        } finally {
            Objectory.recycle(br);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>This is a convenience method that delegates to {@link #deserialize(String, XmlDeserConfig, Type)}
     * after wrapping the target class in a Type descriptor.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlParser parser = new XmlParserImpl(XmlParserType.StAX);
     *
     * String xml = "<user><name>Jane</name><email>jane@example.com</email></user>";
     * User user = parser.deserialize(xml, null, User.class);
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the XML string to deserialize; may be {@code null} or empty
     * @param config the deserialization configuration (may be {@code null} for default behavior)
     * @param targetClass the class of the object to create; must not be {@code null}
     * @return the deserialized object of type {@code T}; returns the target type's default value if {@code source} is {@code null} or empty
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}
     * @throws ParsingException if the XML structure doesn't match the target type or is malformed
     * @throws UncheckedIOException if the DOM backend or a delegated value reader reports an {@code IOException} while consuming the XML
     *         text
     */
    @Override
    public <T> T deserialize(final String source, final XmlDeserConfig config, final Class<? extends T> targetClass)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        return deserialize(source, config, Type.of(targetClass));
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation reads XML from a file and parses it using StAX or DOM parsing. The file
     * is automatically opened, read, and closed. The parser type determines the parsing strategy. The file must
     * hold one XML document: content after the root element other than whitespace, comments and processing
     * instructions is rejected with a {@link ParsingException} by both parser types.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlParser parser = new XmlParserImpl(XmlParserType.StAX);
     *
     * File xmlFile = new File("user.xml");
     * Type<User> userType = Type.of(User.class);
     * User user = parser.deserialize(xmlFile, null, userType);
     *
     * // With configuration
     * XmlDeserConfig config = new XmlDeserConfig()
     *     .setIgnoreUnmatchedProperty(true);
     * User user2 = parser.deserialize(xmlFile, config, userType);
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the file containing XML data; must not be {@code null}
     * @param config the deserialization configuration (may be {@code null} for default behavior)
     * @param targetType the Type descriptor of the object to create; must not be {@code null}
     * @return the deserialized object of type {@code T}
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is {@code null}, or {@code source} is a directory
     * @throws UncheckedIOException if opening {@code source} fails, or the DOM or StAX backend reports an {@code IOException} while reading the
     *         XML file
     * @throws ParsingException if the XML structure doesn't match the target type or is malformed
     */
    @Override
    public <T> T deserialize(final File source, final XmlDeserConfig config, final Type<? extends T> targetType)
            throws IllegalArgumentException, UncheckedIOException, ParsingException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgument(!source.isDirectory(), "source must not be a directory: %s", source);
        N.checkArgNotNull(targetType, cs.targetType);

        // The XML readers buffer their input themselves: a BufferedInputStream here only adds a copy (review 2026-11-28).
        try (InputStream is = IOUtil.newFileInputStream(source)) {
            // Not deserialize(is, ...): a file is a whole document, so the StAX reader may also check the epilog.
            return read(is, config, null, targetType, true);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>This is a convenience method that delegates to {@link #deserialize(File, XmlDeserConfig, Type)}
     * after wrapping the target class in a Type descriptor.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlParser parser = new XmlParserImpl(XmlParserType.StAX);
     *
     * File xmlFile = new File("data.xml");
     * User user = parser.deserialize(xmlFile, null, User.class);
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the file containing XML data; must not be {@code null}
     * @param config the deserialization configuration (may be {@code null} for default behavior)
     * @param targetClass the class of the object to create; must not be {@code null}
     * @return the deserialized object of type {@code T}
     * @throws IllegalArgumentException if {@code source} or {@code targetClass} is {@code null}, or {@code source} is a directory
     * @throws UncheckedIOException if opening {@code source} fails, or the DOM or StAX backend reports an {@code IOException} while reading the
     *         XML file
     * @throws ParsingException if the XML structure doesn't match the target type or is malformed
     */
    @Override
    public <T> T deserialize(final File source, final XmlDeserConfig config, final Class<? extends T> targetClass)
            throws IllegalArgumentException, UncheckedIOException, ParsingException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgNotNull(targetClass, cs.targetClass);

        return deserialize(source, config, Type.of(targetClass));
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation reads XML from an input stream and parses it using StAX or DOM parsing.
     * With {@link XmlParserType#StAX} the stream is not closed and content after the root element is not
     * validated: parsing stops at the end of the root element, because the stream may be an open pipe or
     * socket. The stream is still read in blocks, so an unknown amount of what follows the root element has
     * been buffered when this method returns (often the whole rest of a small stream) and the stream is left
     * at an arbitrary position -- a following document cannot be read from it. {@link XmlParserType#DOM} hands
     * the stream to the JAXP parser, which reads it to the end, rejects content after the root element, and
     * closes the stream when the document ends.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlParser parser = new XmlParserImpl(XmlParserType.StAX);
     *
     * try (InputStream in = new FileInputStream("user.xml")) {
     *     Type<User> userType = Type.of(User.class);
     *     User user = parser.deserialize(in, null, userType);
     * }
     *
     * // With configuration
     * try (InputStream in = java.net.URI.create("http://api.example.com/user.xml").toURL().openStream()) {
     *     XmlDeserConfig config = new XmlDeserConfig()
     *         .setIgnoreUnmatchedProperty(true);
     *     User user = parser.deserialize(in, config, Type.of(User.class));
     * }
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the input stream containing XML data; must not be {@code null}
     * @param config the deserialization configuration (may be {@code null} for default behavior)
     * @param targetType the Type descriptor of the object to create; must not be {@code null}
     * @return the deserialized object of type {@code T}
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is {@code null}
     * @throws ParsingException if the XML structure doesn't match the target type or is malformed
     * @throws UncheckedIOException if the DOM or StAX backend reports an {@code IOException} while reading XML from {@code source}
     */
    @Override
    public <T> T deserialize(final InputStream source, final XmlDeserConfig config, final Type<? extends T> targetType)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgNotNull(targetType, cs.targetType);

        return read(source, config, null, targetType, false);
    }

    /**
     * {@inheritDoc}
     *
     * <p>This is a convenience method that delegates to {@link #deserialize(InputStream, XmlDeserConfig, Type)}
     * after wrapping the target class in a Type descriptor.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlParser parser = new XmlParserImpl(XmlParserType.StAX);
     *
     * try (InputStream in = new FileInputStream("data.xml")) {
     *     User user = parser.deserialize(in, null, User.class);
     * }
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the input stream containing XML data; must not be {@code null}
     * @param config the deserialization configuration (may be {@code null} for default behavior)
     * @param targetClass the class of the object to create; must not be {@code null}
     * @return the deserialized object of type {@code T}
     * @throws IllegalArgumentException if {@code source} or {@code targetClass} is {@code null}
     * @throws ParsingException if the XML structure doesn't match the target type or is malformed
     * @throws UncheckedIOException if the DOM or StAX backend reports an {@code IOException} while reading XML from {@code source}
     */
    @Override
    public <T> T deserialize(final InputStream source, final XmlDeserConfig config, final Class<? extends T> targetClass)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgNotNull(targetClass, cs.targetClass);

        return deserialize(source, config, Type.of(targetClass));
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation reads XML from a Reader using StAX or DOM parsing. With
     * {@link XmlParserType#StAX} the reader is used directly and not closed, and content after the root
     * element is not validated: parsing stops at the end of the root element, because the reader may be an open
     * pipe. The reader is still read in blocks, so an unknown amount of what follows the root element has been
     * buffered when this method returns (often the whole rest of a small reader) and the reader is left at an
     * arbitrary position -- a following document cannot be read from it. {@link XmlParserType#DOM} hands the
     * reader to the JAXP parser, which reads it to the end, rejects content after the root element, and closes
     * it when the document ends.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlParser parser = new XmlParserImpl(XmlParserType.StAX);
     *
     * try (Reader reader = new FileReader("user.xml")) {
     *     Type<User> userType = Type.of(User.class);
     *     User user = parser.deserialize(reader, null, userType);
     * }
     *
     * // From StringReader
     * String xml = "<user><name>Tom</name></user>";
     * Reader stringReader = new StringReader(xml);
     * User user = parser.deserialize(stringReader, null, Type.of(User.class));
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the reader containing XML data; must not be {@code null}
     * @param config the deserialization configuration (may be {@code null} for default behavior)
     * @param targetType the Type descriptor of the object to create; must not be {@code null}
     * @return the deserialized object of type {@code T}
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is {@code null}
     * @throws ParsingException if the XML structure doesn't match the target type or is malformed
     * @throws UncheckedIOException if the DOM or StAX backend reports an {@code IOException} while reading XML from {@code source}
     */
    @Override
    public <T> T deserialize(final Reader source, final XmlDeserConfig config, final Type<? extends T> targetType)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgNotNull(targetType, cs.targetType);

        // BufferedReader? will the target parser create the BufferedReader internally?
        return read(source, config, null, targetType, false);
    }

    /**
     * {@inheritDoc}
     *
     * <p>This is a convenience method that delegates to {@link #deserialize(Reader, XmlDeserConfig, Type)}
     * after wrapping the target class in a Type descriptor.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlParser parser = new XmlParserImpl(XmlParserType.StAX);
     *
     * try (Reader reader = new FileReader("data.xml")) {
     *     User user = parser.deserialize(reader, null, User.class);
     * }
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the reader containing XML data; must not be {@code null}
     * @param config the deserialization configuration (may be {@code null} for default behavior)
     * @param targetClass the class of the object to create; must not be {@code null}
     * @return the deserialized object of type {@code T}
     * @throws IllegalArgumentException if {@code source} or {@code targetClass} is {@code null}
     * @throws ParsingException if the XML structure doesn't match the target type or is malformed
     * @throws UncheckedIOException if the DOM or StAX backend reports an {@code IOException} while reading XML from {@code source}
     */
    @Override
    public <T> T deserialize(final Reader source, final XmlDeserConfig config, final Class<? extends T> targetClass)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgNotNull(targetClass, cs.targetClass);

        return deserialize(source, config, Type.of(targetClass));
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation uses DOM parsing to deserialize XML from a pre-parsed DOM node. This is useful
     * when working with XML that has already been loaded into a DOM tree, or when you need to deserialize
     * a specific portion of an XML document.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlParser parser = new XmlParserImpl(XmlParserType.DOM);
     *
     * // Parse XML to DOM
     * Document doc = XmlUtil.createDOMParser().parse(new File("user.xml"));
     *
     * // Deserialize from root node
     * Type<User> userType = Type.of(User.class);
     * User user = parser.deserialize(doc.getDocumentElement(), null, userType);
     *
     * // Deserialize from specific child node
     * Node childNode = doc.getElementsByTagName("address").item(0);
     * Address address = parser.deserialize(childNode, null, Type.of(Address.class));
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the DOM node containing XML data; must not be {@code null}. A {@link org.w3c.dom.Document}
     *        is read as its document element
     * @param config the deserialization configuration (may be {@code null} for default behavior)
     * @param targetType the Type descriptor of the object to create; must not be {@code null}
     * @return the deserialized object of type {@code T}
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is {@code null}
     * @throws ParsingException if the XML structure doesn't match the target type
     */
    @Override
    public <T> T deserialize(final Node source, final XmlDeserConfig config, final Type<? extends T> targetType)
            throws IllegalArgumentException, ParsingException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgNotNull(targetType, cs.targetType);

        return readByDOMParser(source, config, targetType);
    }

    /**
     * {@inheritDoc}
     *
     * <p>This is a convenience method that delegates to {@link #deserialize(Node, XmlDeserConfig, Type)}
     * after wrapping the target class in a Type descriptor.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlParser parser = new XmlParserImpl(XmlParserType.DOM);
     *
     * Document doc = XmlUtil.createDOMParser().parse(new File("user.xml"));
     *
     * User user = parser.deserialize(doc.getDocumentElement(), null, User.class);
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the DOM node containing XML data; must not be {@code null}. A {@link org.w3c.dom.Document}
     *        is read as its document element
     * @param config the deserialization configuration (may be {@code null} for default behavior)
     * @param targetClass the class of the object to create; must not be {@code null}
     * @return the deserialized object of type {@code T}
     * @throws IllegalArgumentException if {@code source} or {@code targetClass} is {@code null}
     * @throws ParsingException if the XML structure doesn't match the target type
     */
    @Override
    public <T> T deserialize(final Node source, final XmlDeserConfig config, final Class<? extends T> targetClass)
            throws IllegalArgumentException, ParsingException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgNotNull(targetClass, cs.targetClass);

        return deserialize(source, config, Type.of(targetClass));
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation reads XML from a file and uses node class mappings for dynamic type resolution.
     * This enables polymorphic deserialization where different XML elements map to different Java types.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlParser parser = new XmlParserImpl(XmlParserType.StAX);
     *
     * // Define node type mappings
     * Map<String, Type<?>> nodeTypes = new HashMap<>();
     * nodeTypes.put("customer", Type.of(Customer.class));
     * nodeTypes.put("supplier", Type.of(Supplier.class));
     * nodeTypes.put("product", Type.of(Product.class));
     *
     * File xmlFile = new File("entities.xml");
     * Object entity = parser.deserialize(xmlFile, null, nodeTypes);
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the file containing XML data; must not be {@code null}
     * @param config the deserialization configuration (may be {@code null} for default behavior)
     * @param nodeTypes mapping of XML element names to their corresponding types (if {@code null} or empty, a {@link ParsingException} is thrown)
     * @return the deserialized object of type {@code T}
     * @throws IllegalArgumentException if {@code source} is {@code null} or is a directory
     * @throws UncheckedIOException if opening {@code source} fails, or the DOM or StAX backend reports an {@code IOException} while reading the
     *         XML file
     * @throws ParsingException if no matching type is found in nodeTypes or XML is malformed
     */
    @Override
    public <T> T deserialize(final File source, final XmlDeserConfig config, final Map<String, Type<?>> nodeTypes)
            throws IllegalArgumentException, UncheckedIOException, ParsingException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgument(!source.isDirectory(), "source must not be a directory: %s", source);

        // The XML readers buffer their input themselves: a BufferedInputStream here only adds a copy (review 2026-11-28).
        try (InputStream is = IOUtil.newFileInputStream(source)) {
            // Not deserialize(is, ...): a file is a whole document, so the StAX reader may also check the epilog.
            return read(is, config, nodeTypes, null, true);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation reads XML from an input stream and uses node class mappings for dynamic type resolution.
     * With {@link XmlParserType#StAX} the stream is not closed and content after the root element is not
     * validated: parsing stops at the end of the root element, because the stream may be an open pipe or
     * socket. The stream is still read in blocks, so an unknown amount of what follows the root element has
     * been buffered when this method returns (often the whole rest of a small stream) and the stream is left
     * at an arbitrary position -- a following document cannot be read from it. {@link XmlParserType#DOM} hands
     * the stream to the JAXP parser, which reads it to the end, rejects content after the root element, and
     * closes the stream when the document ends.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlParser parser = new XmlParserImpl(XmlParserType.StAX);
     *
     * // Define node type mappings
     * Map<String, Type<?>> nodeTypes = new HashMap<>();
     * nodeTypes.put("order", Type.of(Order.class));
     * nodeTypes.put("invoice", Type.of(Invoice.class));
     *
     * try (InputStream in = new FileInputStream("document.xml")) {
     *     Object document = parser.deserialize(in, null, nodeTypes);
     * }
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the input stream containing XML data; must not be {@code null}
     * @param config the deserialization configuration (may be {@code null} for default behavior)
     * @param nodeTypes mapping of XML element names to their corresponding types (if {@code null} or empty, a {@link ParsingException} is thrown)
     * @return the deserialized object of type {@code T}
     * @throws IllegalArgumentException if {@code source} is {@code null}
     * @throws ParsingException if no matching type is found in nodeTypes or XML is malformed
     * @throws UncheckedIOException if the DOM or StAX backend reports an {@code IOException} while reading XML from {@code source}
     */
    @Override
    public <T> T deserialize(final InputStream source, final XmlDeserConfig config, final Map<String, Type<?>> nodeTypes)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(source, cs.source);

        return read(source, config, nodeTypes, null, false);
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation reads XML from a Reader and uses node class mappings for dynamic type resolution.
     * With {@link XmlParserType#StAX} the reader is used directly and not closed and content after the root
     * element is not validated, but it may already have been buffered, so the reader is left at an arbitrary
     * position; {@link XmlParserType#DOM} reads the reader to the end, rejects content after the root element,
     * and closes it.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlParser parser = new XmlParserImpl(XmlParserType.StAX);
     *
     * // Define node type mappings
     * Map<String, Type<?>> nodeTypes = new HashMap<>();
     * nodeTypes.put("employee", Type.of(Employee.class));
     * nodeTypes.put("contractor", Type.of(Contractor.class));
     *
     * try (Reader reader = new FileReader("workers.xml")) {
     *     Object worker = parser.deserialize(reader, null, nodeTypes);
     * }
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the reader containing XML data; must not be {@code null}
     * @param config the deserialization configuration (may be {@code null} for default behavior)
     * @param nodeTypes mapping of XML element names to their corresponding types (if {@code null} or empty, a {@link ParsingException} is thrown)
     * @return the deserialized object of type {@code T}
     * @throws IllegalArgumentException if {@code source} is {@code null}
     * @throws ParsingException if no matching type is found in nodeTypes or XML is malformed
     * @throws UncheckedIOException if the DOM or StAX backend reports an {@code IOException} while reading XML from {@code source}
     */
    @Override
    public <T> T deserialize(final Reader source, final XmlDeserConfig config, final Map<String, Type<?>> nodeTypes)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(source, cs.source);

        return read(source, config, nodeTypes, null, false);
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
     * Reads and deserializes XML from an input stream using either StAX or DOM parsing,
     * resolving the target type from {@code targetType} or, when that is {@code null}, by
     * looking up the root element name in {@code nodeTypes}.
     *
     * @param <T> the type of the target object
     * @param source the input stream containing XML data
     * @param config the deserialization configuration (may be {@code null} for default behavior)
     * @param nodeTypes mapping of XML element names to their corresponding types, used to
     *        resolve the target type when {@code targetType} is {@code null}
     * @param targetType the explicit target type, or {@code null} to resolve it via {@code nodeTypes}
     * @param boundedSource {@code true} when the source is a whole document this method owns (a String or a
     *        file), in which case the StAX parser type also verifies that nothing but whitespace, comments and
     *        processing instructions follows the root element; {@code false} for a caller-supplied stream that
     *        may stay open (for example, a pipe or socket) where epilog draining would block
     * @return the deserialized object of type {@code T}
     * @throws IllegalArgumentException if {@code source} is {@code null}
     * @throws ParsingException if no target type can be resolved, the parser type is unsupported,
     *         or the XML is malformed
     * @throws UncheckedIOException if reading XML from {@code source} fails with an {@code IOException}
     */
    @SuppressWarnings("unchecked")
    protected <T> T read(final InputStream source, final XmlDeserConfig config, final Map<String, Type<?>> nodeTypes, Type<? extends T> targetType,
            final boolean boundedSource) throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(source, cs.source);
        final XmlDeserConfig configToUse = check(config);

        switch (parserType) {
            case StAX:
                XMLStreamReader xmlReader = null;

                try {
                    xmlReader = createXMLStreamReader(source);

                    moveToRootElement(xmlReader);

                    if (targetType == null) {
                        String nodeName = xmlReader.getAttributeCount() > 0 ? getAttribute(xmlReader, XmlConstants.NAME) : null;

                        if (Strings.isEmpty(nodeName)) {
                            nodeName = xmlReader.getLocalName();
                        }

                        if (N.notEmpty(nodeTypes)) {
                            targetType = (Type<T>) nodeTypes.get(nodeName);
                        }

                        if (targetType == null) {
                            throw new ParsingException("No target type is specified for xml node: " + nodeName
                                    + (nodeName.equals(xmlReader.getLocalName()) ? "" : " (element <" + xmlReader.getLocalName() + ">)"));
                        }
                    }

                    final T staxResult = readByStreamParser(xmlReader, configToUse, targetType);

                    if (boundedSource) {
                        // A second root element or trailing text is an error for a whole document; a caller's open
                        // stream is deliberately not drained (see the deserialize(InputStream, ...) javadoc).
                        drainEpilog(xmlReader);
                    }

                    return staxResult;
                } catch (final XMLStreamException e) {
                    throw toParsingOrIoException(e);
                } finally {
                    if (xmlReader != null) {
                        try {
                            xmlReader.close();
                        } catch (final XMLStreamException e) {
                            // ignore
                        }
                    }
                }

            case DOM: //NOSONAR
                final DocumentBuilder docBuilder = XmlUtil.createContentParser();

                try {
                    final Document doc = docBuilder.parse(source);
                    final Node node = doc.getDocumentElement();

                    if (node == null) {
                        throw new ParsingException("No root element found in XML document");
                    }

                    if (targetType == null) {
                        String nodeName = getDomAttribute(node, XmlConstants.NAME);

                        if (Strings.isEmpty(nodeName)) {
                            nodeName = localName(node);
                        }

                        if (N.notEmpty(nodeTypes)) {
                            targetType = (Type<T>) nodeTypes.get(nodeName);
                        }

                        if (targetType == null) {
                            throw new ParsingException("No target type is specified for xml node: " + nodeName
                                    + (nodeName.equals(node.getNodeName()) ? "" : " (element <" + node.getNodeName() + ">)"));
                        }
                    }

                    return readByDOMParser(node, configToUse, targetType);
                } catch (final SAXException e) {
                    throw new ParsingException(e);
                } catch (final IOException e) {
                    throw new UncheckedIOException(e);
                } finally {
                    XmlUtil.recycleContentParser(docBuilder);
                }

            default:
                throw new ParsingException("Unsupported parser: " + parserType);
        }
    }

    /**
     * Reads and deserializes XML from a reader using either StAX or DOM parsing,
     * resolving the target type from {@code targetType} or, when that is {@code null}, by
     * looking up the root element name in {@code nodeTypes}.
     *
     * @param <T> the type of the target object
     * @param source the reader containing XML data
     * @param config the deserialization configuration (may be {@code null} for default behavior)
     * @param nodeTypes mapping of XML element names to their corresponding types, used to
     *        resolve the target type when {@code targetType} is {@code null}
     * @param targetType the explicit target type, or {@code null} to resolve it via {@code nodeTypes}
     * @param boundedSource {@code true} when the source is a whole document this method owns (a String or a
     *        file), in which case the StAX parser type also verifies that nothing but whitespace, comments and
     *        processing instructions follows the root element; {@code false} for a caller-supplied reader that
     *        may stay open (for example, a pipe or socket) where epilog draining would block
     * @return the deserialized object of type {@code T}
     * @throws IllegalArgumentException if {@code source} is {@code null}
     * @throws ParsingException if no target type can be resolved, the parser type is unsupported,
     *         or the XML is malformed
     * @throws UncheckedIOException if reading XML from {@code source} fails with an {@code IOException}
     */
    @SuppressWarnings("unchecked")
    protected <T> T read(final Reader source, final XmlDeserConfig config, final Map<String, Type<?>> nodeTypes, Type<? extends T> targetType,
            final boolean boundedSource) throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(source, cs.source);
        final XmlDeserConfig configToUse = check(config);

        switch (parserType) {
            case StAX:
                XMLStreamReader xmlReader = null;

                try {
                    xmlReader = createXMLStreamReader(source);

                    moveToRootElement(xmlReader);

                    if (targetType == null) {
                        String nodeName = xmlReader.getAttributeCount() > 0 ? getAttribute(xmlReader, XmlConstants.NAME) : null;

                        if (Strings.isEmpty(nodeName)) {
                            nodeName = xmlReader.getLocalName();
                        }

                        if (N.notEmpty(nodeTypes)) {
                            targetType = (Type<T>) nodeTypes.get(nodeName);
                        }

                        if (targetType == null) {
                            throw new ParsingException("No target type is specified for xml node: " + nodeName
                                    + (nodeName.equals(xmlReader.getLocalName()) ? "" : " (element <" + xmlReader.getLocalName() + ">)"));
                        }
                    }

                    final T staxResult = readByStreamParser(xmlReader, configToUse, targetType);

                    if (boundedSource) {
                        // A second root element or trailing text is an error for a whole document; a caller's open
                        // stream is deliberately not drained (see the deserialize(InputStream, ...) javadoc).
                        drainEpilog(xmlReader);
                    }

                    return staxResult;
                } catch (final XMLStreamException e) {
                    throw toParsingOrIoException(e);
                } finally {
                    if (xmlReader != null) {
                        try {
                            xmlReader.close();
                        } catch (final XMLStreamException e) {
                            // ignore
                        }
                    }
                }

            case DOM: //NOSONAR
                final DocumentBuilder docBuilder = XmlUtil.createContentParser();

                try {
                    final Document doc = docBuilder.parse(new InputSource(source));
                    final Node node = doc.getDocumentElement();

                    if (node == null) {
                        throw new ParsingException("No root element found in XML document");
                    }

                    if (targetType == null) {
                        String nodeName = getDomAttribute(node, XmlConstants.NAME);

                        if (Strings.isEmpty(nodeName)) {
                            nodeName = localName(node);
                        }

                        if (N.notEmpty(nodeTypes)) {
                            targetType = (Type<T>) nodeTypes.get(nodeName);
                        }

                        if (targetType == null) {
                            throw new ParsingException("No target type is specified for xml node: " + nodeName
                                    + (nodeName.equals(node.getNodeName()) ? "" : " (element <" + node.getNodeName() + ">)"));
                        }
                    }

                    return readByDOMParser(node, configToUse, targetType);
                } catch (final SAXException e) {
                    throw new ParsingException(e);
                } catch (final IOException e) {
                    throw new UncheckedIOException(e);
                } finally {
                    XmlUtil.recycleContentParser(docBuilder);
                }

            default:
                throw new ParsingException("Unsupported parser: " + parserType);
        }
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

        // A type configured for this element's name (XmlDeserConfig.setValueType(name, type)) replaces the slot's declared
        // type: every nested element is looked up, whatever its slot declares, so <dog>/<cat> items of a List<Animal>
        // (root or property) are read as the configured Dog/Cat. The root of the caller's own call is exempt unless
        // its target is the open Object: the lookup once replaced an explicit root target type (a bean root
        // <valueBean> read as the Map configured under the same name), which the caller's type must win.
        // Regression fix: this condition was also narrowed to slots declared null/String/Object, which dropped the
        // configured type for every typed nested slot and read root collection/array items differently from DOM.
        if ((!isFirstCall || Object.class.equals(declaredTargetType.javaType())) && hasPropTypes && atStartElement) {
            final Type<?> configuredType = configToUse.getValueType(xmlReader.getLocalName());
            if (configuredType != null) {
                targetType = configuredType;
                declaredTargetType = configuredType;
            }
        }

        if (rootAttrCount > 0 && Boolean.parseBoolean(getAttribute(xmlReader, XmlConstants.IS_NULL))) {
            // An explicit null - a nested value or the root of any type (bean, map, array, collection or scalar) - is null, not an
            // empty value, as on the Abacus readers. Type metadata was validated above before the payload is consumed, so
            // a null marker cannot bypass the configured type allowlist.
            consumeNullElement(xmlReader);
            return (T) targetType.defaultValue();
        }

        // Runtime metadata chooses construction without replacing the declared container's generic schema.
        final Class<?> targetClass = targetType.isMap() || targetType.isCollection() ? getConcreteClass(attributeClass, targetType.javaType())
                : targetType.javaType();
        final SerializationType serializationType = getDeserializationType(targetType);

        String propName = null;
        // The element's own name, which differs from the property name for a tagByPropertyName=false document
        // (<property name="contact">). Only read in the iteration that sets it, together with propName.
        String propElementName = null;
        Object propValue = null;
        Type<?> propAttributeType = null;
        String text = null;
        StringBuilder sb = null;
        boolean advanceEvent = true;
        boolean isNullValue = false;

        switch (serializationType) {
            case ENTITY: {
                // Start from a clean property tracker: the caller passes ITS OWN propInfo/propType down for the
                // MAP/MAP_ENTITY/ARRAY/COLLECTION key/value types, and a nested bean read would otherwise treat
                // this element's text (the indentation of a pretty-printed empty bean) as a value of the OUTER
                // property -- setPropValue then gets the nested instance and throws ClassCastException.
                propInfo = null;
                propType = null;

                final boolean ignoreUnmatchedProperty = configToUse.isIgnoreUnmatchedProperty();
                final Collection<String> ignoredClassPropNames = configToUse.getIgnoredPropNames(targetClass);
                final BeanInfo beanInfo = ParserUtil.getBeanInfo(targetType.reflectType());
                final Object result = beanInfo.createBeanResult();

                // The property schema before metadata refinement, remembered per property: an originally open
                // Object slot stays open to global element configuration (see readWrappedText below).
                Type<?> declaredSlotType = null;
                // The refined schema (metadata and configuration applied), set together with propType by refineSlot, whose
                // array runtime the slot's declared one may replace.
                Type<?> refinedPropType = null;

                for (int event = xmlReader.next(); xmlReader
                        .hasNext(); event = advanceEvent ? xmlReader.next() : xmlReader.getEventType(), advanceEvent = true) {
                    switch (event) {
                        case XMLStreamConstants.START_ELEMENT: {
                            // N.println(xmlReader.getLocalName());

                            if (propName == null) {
                                propElementName = xmlReader.getLocalName();
                                propName = resolveElementName(xmlReader);
                                propInfo = beanInfo.getPropInfo(propName);

                                // Ignored by the element name OR by the property it resolves to: getPropInfo also matches
                                // case and naming-policy variants (<firstname>, <first_name>), which bound an ignored property.
                                if (propName != null && ignoredClassPropNames != null
                                        && (ignoredClassPropNames.contains(propName) || (propInfo != null && ignoredClassPropNames.contains(propInfo.name)))) {
                                    // Clear propInfo so the ignored property's content is skipped the same way as an
                                    // unmatched property; otherwise the CHARACTERS handler would call valueOf on the
                                    // unresolved (null or stale) propType.
                                    propInfo = null;

                                    continue;
                                }

                                if (propInfo == null) {
                                    if (ignoreUnmatchedProperty) {
                                        continue;
                                    } else {
                                        throw new ParsingException("Unknown property element: " + propName + " for class: " + targetClass);
                                    }
                                }

                                // Approval applies even when a declared/configured type takes precedence.
                                final Type<?> attributeType = resolvePresentTypeAttribute(getAttribute(xmlReader, XmlConstants.TYPE), propInfo.jsonXmlType);
                                propAttributeType = attributeType;
                                isNullValue = Boolean.parseBoolean(getAttribute(xmlReader, XmlConstants.IS_NULL));
                                propType = hasPropTypes ? configToUse.getValueType(propName) : null;
                                declaredSlotType = propType != null ? propType : propInfo.jsonXmlType;

                                if (propType == null) {
                                    // A serializable property ignores its type attribute, except an array or collection of an
                                    // abstract scalar (Number[]), whose metadata names the component the elements are read with.
                                    propType = ignoresTypeAttribute(propInfo.jsonXmlType) ? propInfo.jsonXmlType
                                            : chooseDeclaredType(attributeType, propInfo.jsonXmlType);
                                } else if (propType.isMap() || propType.isCollection() || propType.isArray() || propType.isObject()) {
                                    propType = chooseDeclaredType(attributeType, propType);
                                }
                                // An originally open Object slot keeps global element configuration ahead of the
                                // component the metadata supplied, the global map types fill a declared map slot's open
                                // arguments ahead of the metadata's, and array metadata must not close an originally open
                                // array slot: the configured component types the elements while the slot's own declared
                                // runtime (Object[]) is constructed. refineSlot decides all three together.
                                if (isRefinableSlot(propType)) {
                                    final SlotSchema slotSchema = refineSlot(declaredSlotType, propType, configToUse);
                                    refinedPropType = slotSchema.refined();
                                    propType = slotSchema.destination();
                                } else {
                                    refinedPropType = propType;
                                }

                                if (isNullValue) {
                                    // Replay only this property's end: nested payload must not be parsed or
                                    // mistaken for the surrounding bean's next property.
                                    consumeNullElement(xmlReader);
                                    advanceEvent = false;
                                }

                            } else {
                                if (propInfo == null || (ignoredClassPropNames != null && ignoredClassPropNames.contains(propName))) {
                                    for (int startCount = 1, e = xmlReader.next();; e = xmlReader.next()) {
                                        startCount += (e == XMLStreamConstants.START_ELEMENT) ? 1 : (e == XMLStreamConstants.END_ELEMENT ? -1 : 0);

                                        if (startCount < 0 || !xmlReader.hasNext()) {
                                            break;
                                        }
                                    }
                                } else {
                                    // A present Optional/Nullable is written as the value it holds, so a structured value
                                    // arrives as nested elements: read them with the wrapper's element type and wrap the
                                    // result again (read with the wrapper type itself, they became an ArrayList).
                                    final Type<?> wrapperType = propType.isOptionalOrNullable() && propType.elementType() != null ? propType : null;

                                    if (wrapperType != null) {
                                        propValue = readWrappedStructuredValue(xmlReader, configToUse, declaredSlotType, wrapperType, propAttributeType,
                                                mapType);
                                    } else if (propType.isObject()) {
                                        // An open slot without metadata: its children are read as the writer named them (see readUntypedChildren).
                                        propValue = readUntypedChildren(xmlReader, configToUse, mapType);
                                    } else if (propType.isMap() || propType.isBean() || propType.isMapEntity()) {
                                        if (propType.isMap()) {
                                            // The nested map's wrapper element; an entry in its place is a document without the wrapper.
                                            checkMapWrapper(xmlReader.getLocalName(), propName);
                                        }
                                        propValue = readByStreamParser(xmlReader, configToUse, propInfo, propType,
                                                propertyConstructionType(propType, propAttributeType));

                                        // Review 2026-10-17: A single-value property must not silently discard a second child.
                                        if (nextElementEvent(xmlReader) == XMLStreamConstants.START_ELEMENT) {
                                            throw new ParsingException("Only one child element is supported for property: " + propName);
                                        }

                                    } else {
                                        propValue = readStreamContainerProperty(xmlReader, configToUse, propType, declaredSlotType, refinedPropType,
                                                propAttributeType);
                                    }
                                }

                                // Matched on the ELEMENT name: with tagByPropertyName=false the property name comes
                                // from the `name` attribute, so </property> would not equal propName.
                                if (xmlReader.getEventType() == XMLStreamConstants.END_ELEMENT && xmlReader.getLocalName().equals(propElementName)) {
                                    if (propInfo == null || propInfo.jsonXmlExpose == JsonXmlField.Direction.SERIALIZE_ONLY
                                            || (ignoredClassPropNames != null && ignoredClassPropNames.contains(propName))) {
                                        // ignore.
                                    } else {
                                        propInfo.setPropValue(result, propValue);
                                    }

                                    propName = null;
                                    propValue = null;
                                    propInfo = null;
                                } else {
                                    throw new ParsingException("Unknown parser error at element: " + describeCurrentEvent(xmlReader)); //NOSONAR
                                }
                            }

                            break;
                        }

                        case XMLStreamConstants.SPACE:
                        case XMLStreamConstants.CDATA:
                        case XMLStreamConstants.CHARACTERS: {
                            if (propInfo != null) {
                                text = xmlReader.getText();

                                if (text != null && isTextEvent(event = xmlReader.next())) {
                                    do {
                                        if (sb == null) {
                                            sb = new StringBuilder(text.length() * 2);
                                            sb.append(text);
                                        } else if (sb.isEmpty()) {
                                            sb.append(text);
                                        }

                                        sb.append(xmlReader.getTextCharacters(), xmlReader.getTextStart(), xmlReader.getTextLength());
                                    } while (isTextEvent(event = xmlReader.next()));

                                    // Always take the coalesced text and reset the buffer: an empty CDATA chunk adds no length, and a
                                    // buffer left non-empty made the next coalescing drop its own first chunk (x<![CDATA[]]> then y..z read "xz").
                                    if (sb != null) {
                                        text = sb.toString();
                                        sb.setLength(0);
                                    }
                                }

                                // Indentation before a nested value is structural. Replay its START_ELEMENT;
                                // whitespace ending at the property end is scalar content and must be kept.
                                if (event == XMLStreamConstants.START_ELEMENT) {
                                    if (text.isBlank()) {
                                        advanceEvent = false;
                                        break;
                                    }

                                    // A SERIALIZE_ONLY property is ignored when reading, so its mixed content is not rejected: with
                                    // propInfo cleared, the replayed START_ELEMENT skips the rest of the element as for an ignored
                                    // property. Its plain text is still decoded below, as before.
                                    if (propInfo.jsonXmlExpose == JsonXmlField.Direction.SERIALIZE_ONLY) {
                                        propInfo = null;
                                        advanceEvent = false;
                                        break;
                                    }

                                    // Non-blank text followed by a nested element is mixed content. Reading on stepped past that element's start,
                                    // took its end for this element's end and closed the enclosing bean or map early, silently dropping every
                                    // following property or entry. Rejected as the Abacus StAX reader rejects it.
                                    throw new ParsingException("Mixed scalar and nested XML values are not supported");
                                }

                                propValue = isNullValue ? null
                                        : (propInfo.hasFormat ? propInfo.readPropValue(text)
                                                : readWrappedText(declaredSlotType, refinedPropType, propAttributeType, text, configToUse));

                                if (event == XMLStreamConstants.END_ELEMENT) {
                                    if (propInfo.jsonXmlExpose == JsonXmlField.Direction.SERIALIZE_ONLY
                                            || (propName != null && ignoredClassPropNames != null && ignoredClassPropNames.contains(propName))) {
                                        // ignore;
                                    } else {
                                        propInfo.setPropValue(result, propValue == null ? propType.defaultValue() : propValue);
                                    }

                                    propName = null;
                                    propValue = null;
                                    propInfo = null;
                                }
                            }

                            break;
                        }

                        case XMLStreamConstants.END_ELEMENT: {
                            if (propName == null) {
                                return beanInfo.finishBeanResult(result);
                            } else {
                                if (propInfo == null || propInfo.jsonXmlExpose == JsonXmlField.Direction.SERIALIZE_ONLY
                                        || (ignoredClassPropNames != null && ignoredClassPropNames.contains(propName))) {
                                    // ignore;
                                } else {
                                    propInfo.setPropValue(result, propValue == null ? emptyElementValue(propType, isNullValue) : propValue);
                                }

                                propName = null;
                                propValue = null;
                                propInfo = null;
                            }

                            break;
                        }

                        default:
                            // continue;
                    }
                }

                throw new ParsingException("Unknown parser error: unexpected end of XML stream"); //NOSONAR
            }

            case MAP: {
                final Collection<String> ignoredClassPropNames = configToUse.getIgnoredPropNames(Map.class);
                Type<?> keyType = defaultKeyType;

                if (propType != null && propType.isMap() && propType.parameterTypes().size() == 2 && !propType.parameterTypes().get(0).isObject()) {
                    keyType = propType.parameterTypes().get(0);
                } else if (propType == null && propInfo != null && propInfo.jsonXmlType.isMap() && propInfo.jsonXmlType.parameterTypes().size() == 2
                        && !propInfo.jsonXmlType.parameterTypes().get(0).isObject()) {
                    keyType = propInfo.jsonXmlType.parameterTypes().get(0);
                } else {
                    if (configToUse.getMapKeyType() != null && !configToUse.getMapKeyType().isObject() && !keepsRequestedContainer(declaredTargetType, 0)) {
                        keyType = configToUse.getMapKeyType();
                    } else if (targetType.isMap() && !targetType.parameterTypes().get(0).isObject()) {
                        keyType = targetType.parameterTypes().get(0);
                    }
                }

                final boolean isStringKey = keyType.javaType() == String.class;
                Type<?> valueType = defaultValueType;

                if (propType != null && propType.isMap() && propType.parameterTypes().size() == 2 && !propType.parameterTypes().get(1).isObject()) {
                    valueType = propType.parameterTypes().get(1);
                } else if (propType == null && propInfo != null && propInfo.jsonXmlType.isMap() && propInfo.jsonXmlType.parameterTypes().size() == 2
                        && !propInfo.jsonXmlType.parameterTypes().get(1).isObject()) {
                    valueType = propInfo.jsonXmlType.parameterTypes().get(1);
                } else {
                    // A requested container value (Object[], List<Integer>) keeps its shape; the global type applies inside it.
                    if (configToUse.getMapValueType() != null && !configToUse.getMapValueType().isObject() && !keepsRequestedContainer(declaredTargetType, 1)) {
                        valueType = configToUse.getMapValueType();
                    } else if (targetType.isMap() && !targetType.parameterTypes().get(1).isObject()) {
                        valueType = targetType.parameterTypes().get(1);
                    }
                }

                // Immutable* targets are filled through a mutable stand-in and wrapped on return, and an EnumMap needs its
                // key enum, as in JsonParserImpl.readMap: N.newMap would hand back a plain HashMap/TreeMap for all of them.
                final Tuple2<Function<Class<?>, Object>, Function<Object, Object>> creatorAndConverter = mapCreatorAndConverter(targetClass, valueType,
                        scalarOverrides(configToUse));

                final Map<Object, Object> map = EnumMap.class.isAssignableFrom(targetClass) ? newEnumMap(targetClass, keyType, XmlDeserConfig.class)
                        : creatorAndConverter != null ? (Map<Object, Object>) creatorAndConverter._1.apply(targetClass) : newReaderMap(targetClass);

                // The value schema before metadata refinement: remembered per value element so an originally open
                // Object slot stays open to global element configuration (see readWrappedText below).
                Type<?> declaredSlotType = null;
                // The refined schema (metadata and configuration applied), set together with propType by refineSlot, whose
                // array runtime the slot's declared one may replace.
                Type<?> refinedPropType = null;

                for (int event = xmlReader.next(); xmlReader
                        .hasNext(); event = advanceEvent ? xmlReader.next() : xmlReader.getEventType(), advanceEvent = true) {
                    switch (event) {
                        case XMLStreamConstants.START_ELEMENT: {
                            // N.println(xmlReader.getLocalName());

                            if (propName == null) {
                                propElementName = xmlReader.getLocalName();
                                // Same rule as the ENTITY/MAP_ENTITY branches and as the DOM reader: writeMap
                                // never emits a `name` attribute, so this only changes a bean written with
                                // tagByPropertyName=false that is being read as a map (<property name="a">),
                                // whose keys were otherwise all the literal element name "property".
                                propName = resolveElementName(xmlReader);

                                if (ignoredClassPropNames != null && ignoredClassPropNames.contains(propName)) {
                                    continue;
                                }

                                // Approval applies even when a declared/configured type takes precedence.
                                final Type<?> attributeType = resolvePresentTypeAttribute(getAttribute(xmlReader, XmlConstants.TYPE), valueType);
                                propAttributeType = attributeType;
                                isNullValue = Boolean.parseBoolean(getAttribute(xmlReader, XmlConstants.IS_NULL));
                                // A scalar per-key type on a declared list value names its element type (elementOverride).
                                propType = hasPropTypes ? elementOverride(targetClass, valueType, configToUse.getValueType(propName)) : null;
                                declaredSlotType = propType != null ? propType : valueType;

                                if (propType == null) {
                                    // the declared value type wins over a RAW runtime type attribute
                                    // (writeTypeInfo records `type="java.util.EnumMap<Object, Object>"` / `type="ImmutableList<Object>"`
                                    // for a map value), as the ENTITY branch and the DOM reader already do. Taking the attribute
                                    // as-is dropped the key enum of a declared EnumMap<K, V> value ("EnumMap requires an enum key
                                    // type") and the element type of a declared ImmutableList<E> value (elements read as maps).
                                    propType = chooseDeclaredType(attributeType, valueType);
                                } else if (propType.isMap() || propType.isCollection() || propType.isArray() || propType.isObject()) {
                                    propType = chooseDeclaredType(attributeType, propType);
                                }
                                // An originally open Object slot keeps global element configuration ahead of the
                                // component the metadata supplied, the global map types fill a declared map slot's open
                                // arguments ahead of the metadata's, and array metadata must not close an originally open
                                // array slot: the configured component types the elements while the slot's own declared
                                // runtime (Object[]) is constructed. refineSlot decides all three together.
                                if (isRefinableSlot(propType)) {
                                    final SlotSchema slotSchema = refineSlot(declaredSlotType, propType, configToUse);
                                    refinedPropType = slotSchema.refined();
                                    propType = slotSchema.destination();
                                } else {
                                    refinedPropType = propType;
                                }
                                if (isNullValue) {
                                    consumeNullElement(xmlReader);
                                    advanceEvent = false;
                                }
                            } else {
                                if (ignoredClassPropNames != null && ignoredClassPropNames.contains(propName)) {
                                    for (int startCount = 1, e = xmlReader.next();; e = xmlReader.next()) {
                                        startCount += (e == XMLStreamConstants.START_ELEMENT) ? 1 : (e == XMLStreamConstants.END_ELEMENT ? -1 : 0);

                                        if (startCount < 0 || !xmlReader.hasNext()) {
                                            break;
                                        }
                                    }
                                } else {
                                    // writeMap writes a present Optional/Nullable value as the value it holds: see the ENTITY branch.
                                    final Type<?> wrapperType = propType.isOptionalOrNullable() && propType.elementType() != null ? propType : null;

                                    if (wrapperType != null) {
                                        propValue = readWrappedStructuredValue(xmlReader, configToUse, declaredSlotType, wrapperType, propAttributeType,
                                                mapType);
                                    } else if (propType.isObject()) {
                                        // An open slot without metadata: its children are read as the writer named them (see readUntypedChildren).
                                        propValue = readUntypedChildren(xmlReader, configToUse, mapType);
                                    } else if (propType.isMap() || propType.isBean() || propType.isMapEntity()) {
                                        if (propType.isMap()) {
                                            // The nested map's wrapper element; an entry in its place is a document without the wrapper.
                                            checkMapWrapper(xmlReader.getLocalName(), propName);
                                        }
                                        propValue = readByStreamParser(xmlReader, configToUse, null, propType,
                                                propertyConstructionType(propType, propAttributeType));

                                        // Review 2026-10-17: A single-value property must not silently discard a second child.
                                        if (nextElementEvent(xmlReader) == XMLStreamConstants.START_ELEMENT) {
                                            throw new ParsingException("Only one child element is supported for property: " + propName);
                                        }

                                    } else {
                                        propValue = readStreamContainerProperty(xmlReader, configToUse, propType, declaredSlotType, refinedPropType,
                                                propAttributeType);
                                    }
                                }

                                // Matched on the ELEMENT name: the key may have come from a `name` attribute.
                                if (xmlReader.getEventType() == XMLStreamConstants.END_ELEMENT && xmlReader.getLocalName().equals(propElementName)) {
                                    if (ignoredClassPropNames != null && ignoredClassPropNames.contains(propName)) {
                                        // ignore.
                                    } else {
                                        map.put(isStringKey ? propName : keyType.valueOf(propName), propValue);
                                    }

                                    propName = null;
                                    propValue = null;
                                } else {
                                    throw new ParsingException("Unknown parser error at element: " + describeCurrentEvent(xmlReader));
                                }

                            }

                            break;
                        }

                        case XMLStreamConstants.SPACE:
                        case XMLStreamConstants.CDATA:
                        case XMLStreamConstants.CHARACTERS: {
                            if (propName != null && ignoredClassPropNames != null && ignoredClassPropNames.contains(propName)) {
                                // Skip ignored text before value conversion, matching the DOM parser.
                                break;
                            }

                            text = xmlReader.getText();

                            if (text != null && isTextEvent(event = xmlReader.next())) {
                                do {
                                    if (sb == null) {
                                        sb = new StringBuilder(text.length() * 2);
                                        sb.append(text);
                                    } else if (sb.isEmpty()) {
                                        sb.append(text);
                                    }

                                    sb.append(xmlReader.getTextCharacters(), xmlReader.getTextStart(), xmlReader.getTextLength());
                                } while (isTextEvent(event = xmlReader.next()));

                                // Always take the coalesced text and reset the buffer: an empty CDATA chunk adds no length, and a
                                // buffer left non-empty made the next coalescing drop its own first chunk (x<![CDATA[]]> then y..z read "xz").
                                if (sb != null) {
                                    text = sb.toString();
                                    sb.setLength(0);
                                }
                            }

                            if (propName == null) {
                                // Text outside any entry element. JSON object text that is the whole content is the map itself
                                // in its compact form (<e>{"a":[1,2]}</e> inside a list, or the root), which the DOM reader and
                                // the Abacus readers decode as well, with the key and value types resolved above (at the root
                                // an explicit global type ahead of the requested arguments, as for child elements). Any other
                                // text is stray, as before: indentation and stray text are skipped, and the element event they
                                // precede is replayed.
                                if (map.isEmpty() && event == XMLStreamConstants.END_ELEMENT && isCompactMapText(text)) {
                                    // (propType is null at the root, so the resolved key and value types apply there.)
                                    return (T) readContainerText(text, compactMapSchema(false, propType, keyType, valueType), targetClass, configToUse);
                                }
                                if (text != null) {
                                    advanceEvent = false;
                                }
                                break;
                            }

                            // Indentation before a nested value is structural. Replay its START_ELEMENT;
                            // whitespace ending at the property end is scalar content and must be kept.
                            if (event == XMLStreamConstants.START_ELEMENT) {
                                if (text.isBlank()) {
                                    advanceEvent = false;
                                    break;
                                }

                                // Non-blank text followed by a nested element is mixed content. Reading on stepped past that element's start,
                                // took its end for this element's end and closed the enclosing bean or map early, silently dropping every
                                // following property or entry. Rejected as the Abacus StAX reader rejects it.
                                throw new ParsingException("Mixed scalar and nested XML values are not supported");
                            }

                            propValue = isNullValue ? null : readWrappedText(declaredSlotType, refinedPropType, propAttributeType, text, configToUse);

                            if (event == XMLStreamConstants.END_ELEMENT) {
                                if (ignoredClassPropNames != null && ignoredClassPropNames.contains(propName)) {
                                    // ignore;
                                } else {
                                    map.put(isStringKey ? propName : keyType.valueOf(propName), propValue == null ? propType.defaultValue() : propValue);
                                }

                                propName = null;
                                propValue = null;
                            }

                            break;
                        }

                        case XMLStreamConstants.END_ELEMENT: {
                            if (propName == null) {
                                return (T) (creatorAndConverter == null ? map : creatorAndConverter._2.apply(map));
                            } else {
                                if (ignoredClassPropNames != null && ignoredClassPropNames.contains(propName)) {
                                    // ignore;
                                } else {
                                    map.put(isStringKey ? propName : keyType.valueOf(propName),
                                            propValue == null ? emptyElementValue(propType, isNullValue) : propValue);
                                }

                                propName = null;
                                propValue = null;
                            }

                            break;
                        }

                        default:
                            // continue;
                    }
                }

                throw new ParsingException("Unknown parser error: unexpected end of XML stream");
            }

            case MAP_ENTITY: {
                final Collection<String> ignoredClassPropNames = configToUse.getIgnoredPropNames(Map.class);
                Type<?> valueType = defaultValueType;

                if (propType != null && propType.isMap() && propType.parameterTypes().size() == 2 && !propType.parameterTypes().get(1).isObject()) {
                    valueType = propType.parameterTypes().get(1);
                } else if (propType == null && propInfo != null && propInfo.jsonXmlType.isMap() && propInfo.jsonXmlType.parameterTypes().size() == 2
                        && !propInfo.jsonXmlType.parameterTypes().get(1).isObject()) {
                    valueType = propInfo.jsonXmlType.parameterTypes().get(1);
                } else {
                    // A requested container value (Object[], List<Integer>) keeps its shape; the global type applies inside it.
                    if (configToUse.getMapValueType() != null && !configToUse.getMapValueType().isObject() && !keepsRequestedContainer(declaredTargetType, 1)) {
                        valueType = configToUse.getMapValueType();
                    }
                }

                final MapEntity mapEntity = new MapEntity(xmlReader.getLocalName());

                // The value schema before metadata refinement, remembered per value element so an originally open
                // Object slot stays open to global element configuration (see readWrappedText below).
                Type<?> declaredSlotType = null;
                // The refined schema (metadata and configuration applied), set together with propType by refineSlot, whose
                // array runtime the slot's declared one may replace.
                Type<?> refinedPropType = null;

                for (int event = xmlReader.next(); xmlReader
                        .hasNext(); event = advanceEvent ? xmlReader.next() : xmlReader.getEventType(), advanceEvent = true) {
                    switch (event) {
                        case XMLStreamConstants.START_ELEMENT: {
                            // N.println(xmlReader.getLocalName());

                            if (propName == null) {
                                propElementName = xmlReader.getLocalName();
                                propName = resolveElementName(xmlReader);
                                if (ignoredClassPropNames != null && ignoredClassPropNames.contains(propName)) {
                                    continue;
                                }

                                // Approval applies even when a declared/configured type takes precedence.
                                final Type<?> attributeType = resolvePresentTypeAttribute(getAttribute(xmlReader, XmlConstants.TYPE), valueType);
                                propAttributeType = attributeType;
                                isNullValue = Boolean.parseBoolean(getAttribute(xmlReader, XmlConstants.IS_NULL));
                                // A scalar per-key type on a declared list value names its element type (elementOverride).
                                propType = hasPropTypes ? elementOverride(targetClass, valueType, configToUse.getValueType(propName)) : null;
                                declaredSlotType = propType != null ? propType : valueType;

                                if (propType == null) {
                                    // the declared value type wins over a RAW runtime type attribute
                                    // (writeTypeInfo records `type="java.util.EnumMap<Object, Object>"` / `type="ImmutableList<Object>"`
                                    // for a map value), as the ENTITY branch and the DOM reader already do. Taking the attribute
                                    // as-is dropped the key enum of a declared EnumMap<K, V> value ("EnumMap requires an enum key
                                    // type") and the element type of a declared ImmutableList<E> value (elements read as maps).
                                    propType = chooseDeclaredType(attributeType, valueType);
                                } else if (propType.isMap() || propType.isCollection() || propType.isArray() || propType.isObject()) {
                                    propType = chooseDeclaredType(attributeType, propType);
                                }
                                // An originally open Object slot keeps global element configuration ahead of the
                                // component the metadata supplied, the global map types fill a declared map slot's open
                                // arguments ahead of the metadata's, and array metadata must not close an originally open
                                // array slot: the configured component types the elements while the slot's own declared
                                // runtime (Object[]) is constructed. refineSlot decides all three together.
                                if (isRefinableSlot(propType)) {
                                    final SlotSchema slotSchema = refineSlot(declaredSlotType, propType, configToUse);
                                    refinedPropType = slotSchema.refined();
                                    propType = slotSchema.destination();
                                } else {
                                    refinedPropType = propType;
                                }
                                if (isNullValue) {
                                    consumeNullElement(xmlReader);
                                    advanceEvent = false;
                                }
                            } else {
                                if (ignoredClassPropNames != null && ignoredClassPropNames.contains(propName)) {
                                    for (int startCount = 1, e = xmlReader.next();; e = xmlReader.next()) {
                                        startCount += (e == XMLStreamConstants.START_ELEMENT) ? 1 : (e == XMLStreamConstants.END_ELEMENT ? -1 : 0);

                                        if (startCount < 0 || !xmlReader.hasNext()) {
                                            break;
                                        }
                                    }
                                } else {
                                    // writeMapEntity writes a present Optional/Nullable value as the value it holds: see the ENTITY branch.
                                    final Type<?> wrapperType = propType.isOptionalOrNullable() && propType.elementType() != null ? propType : null;

                                    if (wrapperType != null) {
                                        propValue = readWrappedStructuredValue(xmlReader, configToUse, declaredSlotType, wrapperType, propAttributeType,
                                                mapEntityType);
                                    } else if (propType.isObject()) {
                                        // An open slot without metadata: its children are read as the writer named them (see readUntypedChildren).
                                        propValue = readUntypedChildren(xmlReader, configToUse, mapEntityType);
                                    } else if (propType.isMap() || propType.isBean() || propType.isMapEntity()) {
                                        if (propType.isMap()) {
                                            // The nested map's wrapper element; an entry in its place is a document without the wrapper.
                                            checkMapWrapper(xmlReader.getLocalName(), propName);
                                        }
                                        propValue = readByStreamParser(xmlReader, configToUse, null, propType,
                                                propertyConstructionType(propType, propAttributeType));

                                        // Review 2026-10-17: A single-value property must not silently discard a second child.
                                        if (nextElementEvent(xmlReader) == XMLStreamConstants.START_ELEMENT) {
                                            throw new ParsingException("Only one child element is supported for property: " + propName);
                                        }

                                    } else {
                                        propValue = readStreamContainerProperty(xmlReader, configToUse, propType, declaredSlotType, refinedPropType,
                                                propAttributeType);
                                    }
                                }

                                // Matched on the ELEMENT name: with tagByPropertyName=false the property name comes
                                // from the `name` attribute, so </property> would not equal propName.
                                if (xmlReader.getEventType() == XMLStreamConstants.END_ELEMENT && xmlReader.getLocalName().equals(propElementName)) {
                                    if (ignoredClassPropNames != null && ignoredClassPropNames.contains(propName)) {
                                        // ignore.
                                    } else {
                                        mapEntity.set(propName, propValue);
                                    }

                                    propName = null;
                                    propValue = null;
                                } else {
                                    throw new ParsingException("Unknown parser error at element: " + describeCurrentEvent(xmlReader));
                                }

                            }

                            break;
                        }

                        case XMLStreamConstants.SPACE:
                        case XMLStreamConstants.CDATA:
                        case XMLStreamConstants.CHARACTERS: {
                            if (propName == null || (ignoredClassPropNames != null && ignoredClassPropNames.contains(propName))) {
                                // Skip stray or ignored text before value conversion, matching the DOM parser.
                                break;
                            }

                            text = xmlReader.getText();

                            if (text != null && isTextEvent(event = xmlReader.next())) {
                                do {
                                    if (sb == null) {
                                        sb = new StringBuilder(text.length() * 2);
                                        sb.append(text);
                                    } else if (sb.isEmpty()) {
                                        sb.append(text);
                                    }

                                    sb.append(xmlReader.getTextCharacters(), xmlReader.getTextStart(), xmlReader.getTextLength());
                                } while (isTextEvent(event = xmlReader.next()));

                                // Always take the coalesced text and reset the buffer: an empty CDATA chunk adds no length, and a
                                // buffer left non-empty made the next coalescing drop its own first chunk (x<![CDATA[]]> then y..z read "xz").
                                if (sb != null) {
                                    text = sb.toString();
                                    sb.setLength(0);
                                }
                            }

                            // Indentation before a nested value is structural. Replay its START_ELEMENT;
                            // whitespace ending at the property end is scalar content and must be kept.
                            if (event == XMLStreamConstants.START_ELEMENT) {
                                if (text.isBlank()) {
                                    advanceEvent = false;
                                    break;
                                }

                                // Non-blank text followed by a nested element is mixed content. Reading on stepped past that element's start,
                                // took its end for this element's end and closed the enclosing bean or map early, silently dropping every
                                // following property or entry. Rejected as the Abacus StAX reader rejects it.
                                throw new ParsingException("Mixed scalar and nested XML values are not supported");
                            }

                            propValue = isNullValue ? null : readWrappedText(declaredSlotType, refinedPropType, propAttributeType, text, configToUse);

                            if (event == XMLStreamConstants.END_ELEMENT) {
                                if (ignoredClassPropNames != null && ignoredClassPropNames.contains(propName)) {
                                    // ignore;
                                } else {
                                    mapEntity.set(propName, propValue == null ? propType.defaultValue() : propValue);
                                }

                                propName = null;
                                propValue = null;
                            }

                            break;
                        }

                        case XMLStreamConstants.END_ELEMENT: {
                            if (propName == null) {
                                return (T) mapEntity;
                            } else {
                                if (ignoredClassPropNames != null && ignoredClassPropNames.contains(propName)) {
                                    // ignore;
                                } else {
                                    mapEntity.set(propName, propValue == null ? emptyElementValue(propType, isNullValue) : propValue);
                                }

                                propName = null;
                                propValue = null;
                            }

                            break;
                        }

                        default:
                            // continue;
                    }
                }

                throw new ParsingException("Unknown parser error: unexpected end of XML stream");
            }

            case ARRAY: {
                final Type<?> destination = openArrayDestination(declaredTargetType, targetType, configToUse.getElementType());
                Type<?> eleType = null;

                if (propInfo != null && propInfo.clazz.isArray() && !Object.class.equals(propInfo.clazz.getComponentType())) {
                    eleType = Type.of(propInfo.clazz.getComponentType());
                } else if (declaredTargetType != null && declaredTargetType.isArray()) {
                    // An originally open Object[]/Object[][] lets global element configuration override array metadata,
                    // while a declared reified component (Long[]) retains precedence for JSON text and children alike.
                    final Type<?> item = arrayItemType(declaredTargetType, targetType, configToUse.getElementType());
                    eleType = item != null ? item : destination.elementType();
                } else if (targetType.isArray() && targetType.elementType() != null && !targetType.elementType().isObject()) {
                    eleType = targetType.elementType();
                } else {
                    // The configured component types the open elements once, never a configured item's own elements.
                    if (elementConfigurationApplies(configToUse, null)) {
                        eleType = configToUse.getElementType();
                    } else {
                        eleType = targetType.isArray() ? targetType.elementType() : strType;
                    }
                }

                final List<Object> list = Objectory.createList();

                try {
                    for (int event = xmlReader.next(); xmlReader
                            .hasNext(); event = advanceEvent ? xmlReader.next() : xmlReader.getEventType(), advanceEvent = true) {
                        switch (event) {
                            case XMLStreamConstants.START_ELEMENT: {
                                list.add(readStreamContainerItem(xmlReader, configToUse, declaredTargetType, eleType));

                                break;
                            }

                            // simple array with sample format <array>[1, 2,
                            // 3...]</array>
                            case XMLStreamConstants.SPACE:
                            case XMLStreamConstants.CDATA:
                            case XMLStreamConstants.CHARACTERS: {
                                if (xmlReader.isWhiteSpace()) {
                                    break;
                                }

                                text = xmlReader.getText();

                                if (text != null && isTextEvent(event = xmlReader.next())) {
                                    do {
                                        if (sb == null) {
                                            sb = new StringBuilder(text.length() * 2);
                                            sb.append(text);
                                        } else if (sb.isEmpty()) {
                                            sb.append(text);
                                        }

                                        sb.append(xmlReader.getTextCharacters(), xmlReader.getTextStart(), xmlReader.getTextLength());
                                    } while (isTextEvent(event = xmlReader.next()));

                                    // Always take the coalesced text and reset the buffer: an empty CDATA chunk adds no length, and a
                                    // buffer left non-empty made the next coalescing drop its own first chunk (x<![CDATA[]]> then y..z read "xz").
                                    if (sb != null) {
                                        text = sb.toString();
                                        sb.setLength(0);
                                    }
                                }

                                // The text is the compact form only when it is the whole content. Text next to child elements
                                // is ignored, as by the DOM reader: replay the child the text ran into (stepping past its start
                                // ended the array at that child's end and lost the following items), and keep the items read
                                // before trailing text.
                                if (event == XMLStreamConstants.START_ELEMENT) {
                                    advanceEvent = false;
                                    break;
                                }

                                if (list.isEmpty()) {
                                    // The declared array keeps its class under metadata and configuration, as a property's does;
                                    // the refined or configured component types the items (see readArrayText).
                                    propValue = readArrayText(text, destination,
                                            arrayComponentOverride(declaredTargetType, targetType, configToUse.getElementType()), configToUse);
                                }

                                if (event == XMLStreamConstants.END_ELEMENT) {
                                    if (propValue != null) {
                                        return (T) propValue;
                                    } else {
                                        return collectionToArray(list, destination);
                                    }
                                }

                                break;
                            }

                            case XMLStreamConstants.END_ELEMENT: {
                                if (propValue != null) {
                                    return (T) propValue;
                                } else {
                                    return collectionToArray(list, destination);
                                }
                            }

                            default:
                                // continue;
                        }
                    }

                } finally {
                    Objectory.recycle(list);
                }

                throw new ParsingException("Unknown parser error: unexpected end of XML stream");
            }

            case COLLECTION: {
                Type<?> eleType = defaultValueType;

                if (propInfo != null && propInfo.clazz.isArray() && !Object.class.equals(propInfo.clazz.getComponentType())) {
                    eleType = Type.of(propInfo.clazz.getComponentType());
                } else if (propType != null && propType.parameterTypes().size() == 1 && Collection.class.isAssignableFrom(propType.javaType())
                        && !propType.parameterTypes().get(0).isObject()) {
                    eleType = propType.parameterTypes().get(0);
                } else {
                    // The configured component types the open elements once (never a configured item's own elements), and a
                    // requested container element (List<Object[]> at the root) keeps its shape with the configuration inside it.
                    if (elementConfigurationApplies(configToUse, declaredTargetType)) {
                        eleType = configToUse.getElementType();
                    } else if (targetType.elementType() != null && !targetType.elementType().isObject()) {
                        eleType = targetType.elementType();
                    }
                }

                // Immutable* targets are filled through a mutable stand-in and wrapped on return, as in
                // JsonParserImpl.readCollection: N.newCollection would hand back a plain ArrayList/HashSet/TreeSet.
                final Tuple2<Function<Class<?>, Object>, Function<Object, Object>> creatorAndConverter = collectionCreatorAndConverter(targetClass, true);

                final Collection<Object> result = creatorAndConverter != null ? (Collection<Object>) creatorAndConverter._1.apply(targetClass)
                        : newReaderCollection(targetClass);

                for (int event = xmlReader.next(); xmlReader
                        .hasNext(); event = advanceEvent ? xmlReader.next() : xmlReader.getEventType(), advanceEvent = true) {
                    switch (event) {
                        case XMLStreamConstants.START_ELEMENT: {
                            result.add(readStreamContainerItem(xmlReader, configToUse, declaredTargetType, eleType));

                            break;
                        }

                        // simple list with sample format <list>[1, 2, 3...]</list>
                        case XMLStreamConstants.SPACE:
                        case XMLStreamConstants.CDATA:
                        case XMLStreamConstants.CHARACTERS: {
                            if (xmlReader.isWhiteSpace()) {
                                break;
                            }

                            text = xmlReader.getText();

                            if (text != null && isTextEvent(event = xmlReader.next())) {
                                do {
                                    if (sb == null) {
                                        sb = new StringBuilder(text.length() * 2);
                                        sb.append(text);
                                    } else if (sb.isEmpty()) {
                                        sb.append(text);
                                    }

                                    sb.append(xmlReader.getTextCharacters(), xmlReader.getTextStart(), xmlReader.getTextLength());
                                } while (isTextEvent(event = xmlReader.next()));

                                // Always take the coalesced text and reset the buffer: an empty CDATA chunk adds no length, and a
                                // buffer left non-empty made the next coalescing drop its own first chunk (x<![CDATA[]]> then y..z read "xz").
                                if (sb != null) {
                                    text = sb.toString();
                                    sb.setLength(0);
                                }
                            }

                            // The text is the compact form only when it is the whole content: text next to child elements is
                            // ignored, as in the ARRAY branch above.
                            if (event == XMLStreamConstants.START_ELEMENT) {
                                advanceEvent = false;
                                break;
                            }

                            if (result.isEmpty()) {
                                // Text must use the same implementation as child-element parsing, with the full element schema.
                                // Root configuration overrides the target collection's component, matching direct children.
                                // A nested declared slot still constrains its elements.
                                final Type<?> textElementType = collectionTextElementType(propType == null ? null : declaredTargetType, targetType, eleType);
                                final boolean isBlankRoot = propType == null && Strings.isBlank(text);
                                if (isBlankRoot || targetClass != targetType.javaType() || !textElementType.equals(targetType.elementType())) {
                                    // Root configuration can override the target component; nested slots keep explicit constraints. The
                                    // shared reader types the open components nested in the element (List<Object[]> with a configured Long).
                                    // Bug fix: XML blank detection includes Unicode whitespace that the compact JSON reader treats as content;
                                    // normalize a blank root to empty text.
                                    propValue = readCollectionText(isBlankRoot ? "" : text, targetType, targetClass, textElementType, configToUse);
                                } else if (textElementType.javaType() == Object.class) {
                                    // Open elements: the compact JSON reader, so the per-key value types reach the maps inside.
                                    propValue = readCompactJson(Strings.strip(text), configToUse, targetType);
                                } else if (textElementType.javaType() == String.class) {
                                    propValue = targetType.valueOf(text);
                                } else {
                                    propValue = readCollectionText(text, targetType, targetClass, textElementType, configToUse);
                                }
                            }

                            if (event == XMLStreamConstants.END_ELEMENT) {
                                if (propValue != null) {
                                    return (T) propValue;
                                } else {
                                    return (T) (creatorAndConverter == null ? result : creatorAndConverter._2.apply(result));
                                }
                            }

                            break;
                        }

                        case XMLStreamConstants.END_ELEMENT: {
                            if (propValue != null) {
                                return (T) propValue;
                            } else {
                                return (T) (creatorAndConverter == null ? result : creatorAndConverter._2.apply(result));
                            }
                        }

                        default:
                            // continue;
                    }
                }

                throw new ParsingException("Unknown parser error: unexpected end of XML stream");
            }

            default:
                throw new ParsingException("Unsupported class type: " + ClassUtil.getCanonicalClassName(targetClass)
                        + ". Only object array, collection, map and bean types are supported");
        }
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

                    consumeNullElement(xmlReader);
                } else if (isScalarEleElement(xmlReader, scalarEleType)) {
                    // <e> wrapper written by writeElement for a scalar element of a mixed array/collection value.
                    c.add(readScalarElement(xmlReader, wrapperItemType != null ? wrapperItemType : scalarEleType));
                } else {
                    // Pass itemType directly as propType so nested Map<K, V>, array, and collection items keep
                    // their own declared/configured schema instead of inheriting the outer container's propType.
                    // A type configured for the child's name replaces itemType inside readByStreamParserBody.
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
     * element type - which a type configured for the item's name still replaces in
     * {@link #readByStreamParserBody}. An {@code Optional}/{@code Nullable} element type is read as its payload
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
            consumeNullElement(xmlReader);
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
     * Reads an {@code <e>} scalar element and converts its text. The element's own {@code type} attribute wins
     * when it names an allowed type; otherwise {@code eleType} is used, and an {@code Object} element type
     * yields a String -- which is what the DOM backend returns for the same document.
     *
     * <p>An element without text is passed to the selected type as {@code ""}, not {@code null}. Its
     * {@code valueOf(String)} policy therefore determines the value or conversion exception, including for
     * custom handlers. The callers handle an explicit {@code isNull="true"} marker before reaching this method.</p>
     *
     * @param xmlReader the stream reader positioned on the element's {@code START_ELEMENT} event; it is left on
     *        the matching {@code END_ELEMENT}
     * @param eleType the declared element type, or {@code null}
     * @return the converted text; an element with no text is converted from the empty string, as in the DOM backend
     * @throws ParsingException if the element carries a nonblank {@code type} attribute that is not allowed
     * @throws XMLStreamException if advancing {@code xmlReader} through the scalar element encounters malformed XML or cannot read its
     *         underlying input
     */
    private Object readScalarElement(final XMLStreamReader xmlReader, final Type<?> eleType) throws ParsingException, XMLStreamException {
        final Type<?> attributeType = xmlReader.getAttributeCount() > 0 ? resolvePresentTypeAttribute(getAttribute(xmlReader, XmlConstants.TYPE)) : null;
        final Type<?> wrapperType = eleType != null && eleType.isOptionalOrNullable() && eleType.elementType() != null ? eleType : null;
        final Type<?> baseEleType = wrapperType != null ? wrapperType.elementType() : eleType;
        final Type<?> effectiveAttrType = wrapperType != null && attributeType != null && attributeType.isOptionalOrNullable() ? null : attributeType;
        Type<?> valueType = chooseDeclaredType(effectiveAttrType, baseEleType);

        if (valueType == null || Object.class.equals(valueType.javaType())) {
            valueType = strType;
        }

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

        final Object converted = valueOfAdoptedText(valueType, attributeType, text == null ? Strings.EMPTY : text);
        if (converted != null && baseEleType != null && !ClassUtil.wrap(baseEleType.javaType()).isInstance(converted)) {
            throw new ParsingException("Cannot convert XML element text to target type: " + baseEleType.name());
        }
        return wrapperType != null ? wrapOptional(wrapperType, converted) : converted;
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
        final Type<?> configuredElementType = config.getElementType();
        if (type.isOptionalOrNullable() && type.elementType() != null
                && (attributeType != null || type.elementType().isMap() || type.elementType().isCollection() || type.elementType().isArray())) {
            // An originally open Object payload keeps global element configuration ahead of the adopted component.
            final SlotSchema slotSchema = refineSlot(declaredSlot, wrappedValueType(type, attributeType), config);
            final Type<?> valueType = slotSchema.refined();
            if (valueType.isArray()) {
                // An open array slot converts only the elements; the array keeps its declared runtime class.
                return wrapOptional(type,
                        readArrayText(text, slotSchema.destination(), arrayComponentOverride(declaredSlot, valueType, configuredElementType), config));
            }
            if (valueType.isMap() || valueType.isCollection()) {
                final Class<?> concreteClass = getConcreteClass(attributeType == null ? null : attributeType.javaType(), valueType.javaType());
                return wrapOptional(type, readContainerText(text, valueType, concreteClass, config));
            }
            return wrapOptional(type, valueOfAdoptedText(valueType, attributeType, text));
        }
        if (type.isArray()) {
            // An open array slot converts only the elements; the array keeps its declared runtime class.
            return readArrayText(text, openArrayDestination(declaredSlot, type, configuredElementType),
                    arrayComponentOverride(declaredSlot, type, configuredElementType), config);
        }
        if (type.isMap() || type.isCollection()) {
            // A parent attribute may already have supplied this container's implementation and schema; an originally
            // open Object slot keeps global element configuration ahead of the adopted component.
            final Type<?> schema = withSlotMapTypes(declaredSlot, withSlotComponent(declaredSlot, type, configuredElementType), config);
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
                final Type<?> configuredChildType = config.hasValueTypes() ? config.getValueType(reader.getLocalName()) : null;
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
            }
            value = valueType.isMap() && !isNullElement(reader) ? readByStreamParser(reader, config, null, valueType, Type.of(concreteClass))
                    : readWrappedElement(reader, config, valueType, objectType);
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
            consumeNullElement(reader);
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
                final Type<?> configured = config.hasValueTypes() ? config.getValueType(childName) : null;
                resolved = configured != null ? configured : untypedChildType(childName, objectType);
            }
        }
        final Object item = readByStreamParser(reader, config, null, resolved, resolved);
        return wrapperType != null ? wrapOptional(wrapperType, item) : item;
    }

    /**
     * Resolves a StAX element without text. Enum codecs receive the empty token unless the element is
     * explicitly null, and a String or open {@code Object} slot holds the empty string the writers emit that way
     * (a null is written with its marker), as the DOM and Abacus readers read it; other types keep their
     * established empty-element defaults.
     *
     * @param type the declared or configured value type
     * @param isNullValue whether the element carries an explicit null marker
     * @return the decoded empty enum token, the empty string, or the type's default value
     * @throws RuntimeException if an annotated enum codec rejects the empty token
     */
    private static Object emptyElementValue(final Type<?> type, final boolean isNullValue) throws RuntimeException {
        // An annotated enum can own the empty token. Only an explicit null marker bypasses its codec;
        // other scalar types keep the StAX reader's established empty-element defaults.
        return !isNullValue && (type.javaType().isEnum() || type.isString() || type.isObject()) ? type.valueOf(Strings.EMPTY) : type.defaultValue();
    }

    /**
     * Checks whether the given StAX event carries element text. Non-coalescing StAX providers
     * (e.g. Woodstox) report CDATA sections as {@code CDATA} events rather than {@code CHARACTERS},
     * so both must be treated as text or CDATA content would be silently dropped.
     *
     * @param event the StAX event type
     * @return {@code true} if the event is {@code CHARACTERS}, {@code CDATA} or {@code SPACE}
     */
    private static boolean isTextEvent(final int event) {
        return event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA || event == XMLStreamConstants.SPACE;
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
        for (final Type<?> parameterType : type.parameterTypes()) {
            if (isConcreteTypeArgument(parameterType)) {
                return true;
            }
        }

        final Type<?> elementType = type.elementType();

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
        return !typeArgument.isObject() && (typeArgument.parameterTypes().isEmpty() || hasConcreteTypeParameters(typeArgument));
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
        if (attrType == null || declaredType == null) {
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
     * Returns the name the DOM reader matches an element by: its local name, without a namespace prefix, as the
     * StAX reader's {@code XMLStreamReader.getLocalName()} gives it. Bug fix: the DOM reader used
     * {@code Node.getNodeName()}, the qualified name, so a prefixed document
     * ({@code <p:valueBean xmlns:p="urn:demo"><p:value>..</p:value></p:valueBean>}) matched no property, map key,
     * {@code nodeTypes} entry or reserved element name ({@code <p:list>}, {@code <p:e>}) on the DOM backend while
     * the StAX backend read it. A node built without namespace support (DOM level 1) has no local name; its node
     * name is used then.
     *
     * @param node the element
     * @return the element's local name, or its node name if it has no local name
     */
    private static String localName(final Node node) {
        final String name = node.getLocalName();
        return name == null ? node.getNodeName() : name;
    }

    /**
     * Returns the value of the attribute {@code name} of {@code node} as {@code XmlUtil.getAttribute} does, without
     * that lookup for a {@code null} node or an element that has no attributes at all (the common case for a
     * document written without type information), where the result is {@code null}.
     *
     * @param node the element, or {@code null}
     * @param name the attribute name
     * @return the attribute value, or {@code null} if the node is {@code null} or has no such attribute
     */
    private static String getDomAttribute(final Node node, final String name) {
        return node != null && node.hasAttributes() ? XmlUtil.getAttribute(node, name) : null;
    }

    /**
     * Returns the element a caller-supplied node stands for: the document element of a {@link Document} - which
     * is what {@code DocumentBuilder.parse} hands back, and the node most callers pass - and the node itself
     * otherwise. Reading a {@code Document} as such matched no element and returned {@code null}.
     *
     * @param node the node handed to a {@code deserialize(Node, ..)} method
     * @return the element to read, or {@code node} itself when it is not a document with a document element
     */
    private static Node toElementNode(final Node node) {
        if (node instanceof final Document doc) {
            final Node docElement = doc.getDocumentElement();

            return docElement == null ? node : docElement;
        }

        return node;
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
    protected <T> T readByDOMParser(final Node node, final XmlDeserConfig config, final Type<? extends T> targetType) throws ParsingException {
        final XmlDeserConfig configToUse = check(config);

        return readByDOMParser(toElementNode(node), configToUse, configToUse.getElementType(), false, false, false, true, targetType);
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
        final Type<?> nodeMetadata = resolvePresentTypeAttribute(getDomAttribute(node, XmlConstants.TYPE), inputType);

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

                targetType = hasPropTypes ? configToUse.getValueType(nodeName, propType) : null;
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

        PropInfo propInfo = null;
        String propName = null;
        Node propNode = null;
        Object propValue = null;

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
                    checkedAttr = true;
                }

                final boolean ignoreUnmatchedProperty = configToUse.isIgnoreUnmatchedProperty();
                final Collection<String> ignoredClassPropNames = configToUse.getIgnoredPropNames(targetClass);
                final BeanInfo beanInfo = ParserUtil.getBeanInfo(targetType.reflectType());
                final Object result = beanInfo.createBeanResult();

                // Sibling links rather than getChildNodes().item(i): on the JDK DOM an item(i) pass over a child list that the
                // caller (or a second read) also passes releases its NodeList cache twice, leaving the caller's document with a
                // cyclic cache pool on which every later interleaved child-list traversal is quadratic (see XmlUtil.isTextElement).
                for (propNode = node.getFirstChild(); propNode != null; propNode = propNode.getNextSibling()) {
                    if (propNode.getNodeType() != Node.ELEMENT_NODE) {
                        continue;
                    }

                    // The `name` attribute only exists in documents written with tagByPropertyName=false, and the
                    // mode flag is decided from the OUTERMOST element, so a nested element can lack one. Fall back
                    // to the element's own name, as the MAP/MAP_ENTITY branches below and the StAX reader
                    // (resolveElementName) already do; a name that matches no property is still reported by the
                    // ignoreUnmatchedProperty handling below. The element's own name is its local name (see
                    // localName): a namespace prefix (<p:value>) is not part of the property name.
                    final String nameAttr = getDomAttribute(propNode, XmlConstants.NAME); //NOSONAR
                    propName = isTagByPropertyName || Strings.isEmpty(nameAttr) ? localName(propNode) : nameAttr;

                    propInfo = beanInfo.getPropInfo(propName);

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

                    //noinspection ConstantValue
                    propValue = getPropValue(propNode, configToUse, propName, declaredSlotType, propType, propInfo, checkedAttr, isTagByPropertyName,
                            ignoreTypeInfo, true, inputType, null, false);

                    if (propInfo.jsonXmlExpose != JsonXmlField.Direction.SERIALIZE_ONLY) {
                        propInfo.setPropValue(result, propValue);
                    }
                }

                return beanInfo.finishBeanResult(result);
            }

            case MAP: {
                if (isFirstCall) {
                    // At the root propType is the configured element type, not this map's declared type (see COLLECTION below):
                    // a Map<K, V> element type replaced the key/value types of the root map itself.
                    propType = null;
                }

                final Collection<String> ignoredClassPropNames = configToUse.getIgnoredPropNames(Map.class);
                Type<?> keyType = defaultKeyType;

                if (propType != null && propType.isMap() && !propType.parameterTypes().get(0).isObject()) {
                    keyType = propType.parameterTypes().get(0);
                } else {
                    if (configToUse.getMapKeyType() != null && !configToUse.getMapKeyType().isObject() && !keepsRequestedContainer(declaredTargetType, 0)) {
                        keyType = configToUse.getMapKeyType();
                    } else if (targetType.isMap() && !targetType.parameterTypes().get(0).isObject()) {
                        keyType = targetType.parameterTypes().get(0);
                    }
                }

                final boolean isStringKey = keyType.javaType() == String.class;

                Type<?> valueType = defaultValueType;

                if (propType != null && propType.isMap() && !propType.parameterTypes().get(1).isObject()) {
                    valueType = propType.parameterTypes().get(1);
                } else {
                    // A requested container value (Object[], List<Integer>) keeps its shape; the global type applies inside it.
                    if (configToUse.getMapValueType() != null && !configToUse.getMapValueType().isObject() && !keepsRequestedContainer(declaredTargetType, 1)) {
                        valueType = configToUse.getMapValueType();
                    } else if (targetType.isMap() && !targetType.parameterTypes().get(1).isObject()) {
                        valueType = targetType.parameterTypes().get(1);
                    }
                }

                final String compactText = XmlUtil.isTextElement(node) ? XmlUtil.getTextContent(node) : null;
                if (isCompactMapText(compactText)) {
                    // The compact JSON form of the map itself, as the StAX reader reads it, with the key and value types
                    // resolved above (at the root an explicit global type ahead of the requested arguments, as for entries).
                    return (T) readContainerText(compactText, compactMapSchema(isFirstCall, targetType, keyType, valueType), targetClass, configToUse);
                }

                // Same creation as the StAX reader above: Immutable* via a mutable stand-in, EnumMap keyed by its enum.
                final Tuple2<Function<Class<?>, Object>, Function<Object, Object>> creatorAndConverter = mapCreatorAndConverter(targetClass, valueType,
                        scalarOverrides(configToUse));

                final Map<Object, Object> mResult = EnumMap.class.isAssignableFrom(targetClass) ? newEnumMap(targetClass, keyType, XmlDeserConfig.class)
                        : creatorAndConverter != null ? (Map<Object, Object>) creatorAndConverter._1.apply(targetClass) : newReaderMap(targetClass);

                //noinspection DataFlowIssue
                propNode = null;
                propType = null;
                //noinspection DataFlowIssue
                propValue = null;

                // Whether the entries themselves decide if the document carries type information (no enclosing element did).
                final boolean typeInfoDecidedByEntries = !checkedAttr;

                // Sibling links, not NodeList.item(i), for the JDK DOM cache-pool reason given in the ENTITY branch.
                for (propNode = node.getFirstChild(); propNode != null; propNode = propNode.getNextSibling()) {
                    if (propNode.getNodeType() != Node.ELEMENT_NODE) {
                        continue;
                    }

                    if (!checkedAttr) {
                        isTagByPropertyName = Strings.isEmpty(getDomAttribute(propNode, XmlConstants.NAME));
                        ignoreTypeInfo = Strings.isEmpty(getDomAttribute(propNode, XmlConstants.TYPE));
                        checkedAttr = true;
                    } else if (typeInfoDecidedByEntries && ignoreTypeInfo && Strings.isNotEmpty(getDomAttribute(propNode, XmlConstants.TYPE))) {
                        // A null entry, and a tuple-like value written as its text, carries no type attribute even in a document
                        // written with type information, so an untyped FIRST entry cannot decide for its siblings: the first
                        // typed entry turns type information on for itself and the entries after it (as ARRAY/COLLECTION below).
                        ignoreTypeInfo = false;
                    }

                    // A map key is always the element's own name: writeMap/writeMapEntity never emit a `name`
                    // attribute, whatever tagByPropertyName says. Without this fallback an enclosing bean written
                    // with tagByPropertyName=false made every entry demand one ("Missing 'name' attribute: k").
                    final String keyNameAttr = getDomAttribute(propNode, XmlConstants.NAME);
                    propName = Strings.isNotEmpty(keyNameAttr) ? keyNameAttr : localName(propNode);

                    if (ignoredClassPropNames != null && ignoredClassPropNames.contains(propName)) {
                        continue;
                    }

                    // A scalar per-key type on a declared list value names its element type (elementOverride).
                    propType = hasPropTypes ? elementOverride(targetClass, valueType, configToUse.getValueType(propName)) : null;
                    final Type<?> declaredSlotType = propType != null ? propType : valueType;

                    if (propType == null) {
                        propType = ignoreTypeInfo ? valueType : resolveDeclaredType(propNode, valueType, configToUse);
                    }

                    // Named configuration is itself a declaration; its open Object component still honors global
                    // element configuration, as the StAX reader's declaredSlotType bake does, and array metadata must
                    // not close an originally open array slot either (see the StAX readers): refineSlot decides both.
                    if (isRefinableSlot(propType)) {
                        propType = refineSlot(declaredSlotType, propType, configToUse.getElementType()).destination();
                    }

                    if (propType.javaType() == Object.class) {
                        propType = defaultValueType;
                    }

                    //noinspection ConstantValue
                    propValue = getPropValue(propNode, configToUse, propName, declaredSlotType, propType, propInfo, checkedAttr, isTagByPropertyName,
                            ignoreTypeInfo, true, inputType, null, false);

                    mResult.put(isStringKey ? propName : keyType.valueOf(propName), propValue);
                }

                return (T) (creatorAndConverter == null ? mResult : creatorAndConverter._2.apply(mResult));
            }

            case MAP_ENTITY: {
                if (isFirstCall) {
                    // At the root propType is the configured element type, not this entity's declared type (see MAP above).
                    propType = null;
                }

                final Collection<String> ignoredClassPropNames = configToUse.getIgnoredPropNames(Map.class);
                Type<?> valueType = null;

                if (propType != null && propType.isMap() && !propType.parameterTypes().get(1).isObject()) {
                    valueType = propType.parameterTypes().get(1);
                } else {
                    // A requested container value (Object[], List<Integer>) keeps its shape; the global type applies inside it.
                    if (configToUse.getMapValueType() != null && !configToUse.getMapValueType().isObject() && !keepsRequestedContainer(declaredTargetType, 1)) {
                        valueType = configToUse.getMapValueType();
                    } else {
                        valueType = objType;
                    }
                }

                final MapEntity mResult = new MapEntity(localName(node));

                //noinspection DataFlowIssue
                propNode = null;
                propType = null;
                //noinspection DataFlowIssue
                propValue = null;

                final boolean typeInfoDecidedByEntries = !checkedAttr;

                // Sibling links, not NodeList.item(i), for the JDK DOM cache-pool reason given in the ENTITY branch.
                for (propNode = node.getFirstChild(); propNode != null; propNode = propNode.getNextSibling()) {
                    if (propNode.getNodeType() != Node.ELEMENT_NODE) {
                        continue;
                    }

                    if (!checkedAttr) {
                        isTagByPropertyName = Strings.isEmpty(getDomAttribute(propNode, XmlConstants.NAME));
                        ignoreTypeInfo = Strings.isEmpty(getDomAttribute(propNode, XmlConstants.TYPE));
                        checkedAttr = true;
                    } else if (typeInfoDecidedByEntries && ignoreTypeInfo && Strings.isNotEmpty(getDomAttribute(propNode, XmlConstants.TYPE))) {
                        // an untyped (null or tuple-like) first entry does not decide for its siblings - see MAP above
                        ignoreTypeInfo = false;
                    }

                    // A map key is always the element's own name: writeMap/writeMapEntity never emit a `name`
                    // attribute, whatever tagByPropertyName says. Without this fallback an enclosing bean written
                    // with tagByPropertyName=false made every entry demand one ("Missing 'name' attribute: k").
                    final String keyNameAttr = getDomAttribute(propNode, XmlConstants.NAME);
                    propName = Strings.isNotEmpty(keyNameAttr) ? keyNameAttr : localName(propNode);

                    if (ignoredClassPropNames != null && ignoredClassPropNames.contains(propName)) {
                        continue;
                    }

                    // A scalar per-key type on a declared list value names its element type (elementOverride).
                    propType = hasPropTypes ? elementOverride(targetClass, valueType, configToUse.getValueType(propName)) : null;
                    final Type<?> declaredSlotType = propType != null ? propType : valueType;

                    if (propType == null) {
                        propType = ignoreTypeInfo ? valueType : resolveDeclaredType(propNode, valueType, configToUse);
                    }

                    // Named configuration is itself a declaration; its open Object component still honors global
                    // element configuration, as the StAX reader's declaredSlotType bake does, and array metadata must
                    // not close an originally open array slot either (see the StAX readers): refineSlot decides both.
                    if (isRefinableSlot(propType)) {
                        propType = refineSlot(declaredSlotType, propType, configToUse.getElementType()).destination();
                    }

                    if (propType.javaType() == Object.class) {
                        propType = defaultValueType;
                    }

                    //noinspection ConstantValue
                    propValue = getPropValue(propNode, configToUse, propName, declaredSlotType, propType, propInfo, checkedAttr, isTagByPropertyName,
                            ignoreTypeInfo, true, inputType, null, false);

                    mResult.set(propName, propValue);
                }

                return (T) mResult;
            }

            case ARRAY: { //NOSONAR
                final Type<?> destination = openArrayDestination(declaredTargetType, targetType, configToUse.getElementType());
                Type<?> eleType = null;

                if (isFirstCall) {
                    // At the root propType is the configured element type, not this array's declared type (see COLLECTION below).
                    propType = null;
                }

                if (propType != null && (propType.isArray() || propType.isCollection()) && propType.elementType() != null
                        && !propType.elementType().isObject()) {
                    eleType = propType.elementType();
                } else if (declaredTargetType != null && declaredTargetType.isArray()) {
                    // An originally open Object[]/Object[][] lets global element configuration override array metadata,
                    // while a declared reified component (Long[]) retains precedence, as in the StAX reader.
                    final Type<?> item = arrayItemType(declaredTargetType, targetType, configToUse.getElementType());
                    eleType = item != null ? item : destination.elementType();
                } else if (targetType.isArray() && targetType.elementType() != null && !targetType.elementType().isObject()) {
                    eleType = targetType.elementType();
                } else {
                    // The configured component types the open elements once, never a configured item's own elements.
                    if (elementConfigurationApplies(configToUse, null)) {
                        eleType = configToUse.getElementType();
                    } else {
                        eleType = targetType.isCollection() || targetType.isArray() ? targetType.elementType() : objType;
                    }
                }

                if (XmlUtil.isTextElement(node)) {
                    // The declared array keeps its class under metadata and configuration, as a property's does; the refined
                    // or configured component types the items (see readArrayText). Blank text is an empty array of that
                    // class, as on the other readers.
                    final String text = XmlUtil.getTextContent(node);
                    if (Strings.isBlank(text)) {
                        return (T) collectionToArray(Collections.emptyList(), destination);
                    }
                    return (T) readArrayText(text, destination, arrayComponentOverride(declaredTargetType, targetType, configToUse.getElementType()),
                            configToUse);
                }

                final List<Object> c = Objectory.createList();

                try {
                    Node eleNode = null;
                    final boolean typeInfoDecidedByElements = !checkedAttr;

                    // Sibling links, not NodeList.item(i), for the JDK DOM cache-pool reason given in the ENTITY branch.
                    for (eleNode = node.getFirstChild(); eleNode != null; eleNode = eleNode.getNextSibling()) {
                        if (eleNode.getNodeType() != Node.ELEMENT_NODE) {
                            continue;
                        }

                        if (!checkedAttr) {
                            isTagByPropertyName = Strings.isEmpty(getDomAttribute(eleNode, XmlConstants.NAME));
                            ignoreTypeInfo = Strings.isEmpty(getDomAttribute(eleNode, XmlConstants.TYPE));
                            checkedAttr = true;
                        } else if (typeInfoDecidedByElements && ignoreTypeInfo && Strings.isNotEmpty(getDomAttribute(eleNode, XmlConstants.TYPE))) {
                            // an untyped first element (<null isNull="true" />, a tuple-like <e>) does not decide for its
                            // siblings - see MAP above: [null, bean] written with type information read the bean as a list
                            ignoreTypeInfo = false;
                        }

                        c.add(readDomContainerItem(eleNode, configToUse, declaredTargetType, eleType, hasPropTypes, propInfo, checkedAttr, isTagByPropertyName,
                                ignoreTypeInfo, inputType));
                    }

                    return collectionToArray(c, destination);
                } finally {
                    Objectory.recycle(c);
                }
            }

            case COLLECTION: {
                Type<?> eleType = null;

                if (isFirstCall) {
                    // At the root propType is the configured ELEMENT type (see readByDOMParser(Node, XmlDeserConfig, Type)), not
                    // this container's own declared type: using its element type read a List<Integer> element type one level
                    // too deep (<list><list>[1, 2]</list></list> failed with NumberFormatException). The StAX reader starts the
                    // root without it.
                    propType = null;
                }

                if (propType != null && (propType.isCollection() || propType.isArray()) && !propType.elementType().isObject()) {
                    eleType = propType.elementType();
                } else {
                    // The configured component types the open elements once (never a configured item's own elements), and a
                    // requested container element (List<Object[]> at the root) keeps its shape with the configuration inside it.
                    if (elementConfigurationApplies(configToUse, declaredTargetType)) {
                        eleType = configToUse.getElementType();
                    } else {
                        eleType = targetType.elementType() == null ? objType : targetType.elementType();
                    }
                }

                if (XmlUtil.isTextElement(node)) {
                    final String text = XmlUtil.getTextContent(node);
                    final Type<?> textElementType = collectionTextElementType(isFirstCall ? null : declaredTargetType, targetType, eleType);
                    final boolean isBlank = Strings.isBlank(text);
                    if (isBlank || targetClass != targetType.javaType() || !textElementType.equals(targetType.elementType())) {
                        // Only a collection element that is not a property value or a container item gets here - in practice
                        // the root. A blank one is an empty collection, as on every other reader, not the null that
                        // CollectionType.valueOf("") returns; explicit isNull markers have already been handled. Blank
                        // nested container items are read by getPropValue and remain reader-specific (see XmlParser).
                        // Construct the resolved class during parsing; a temporary default Set could already lose entries.
                        // Configuration refines open Object slots without replacing explicit element constraints. The shared
                        // reader types the open components nested in the element (List<Object[]> with a configured Long).
                        // Bug fix: the compact JSON reader treats some Unicode whitespace as content, so normalize blank text.
                        return (T) readCollectionText(isBlank ? "" : text, targetType, targetClass, textElementType, configToUse);
                    } else if (textElementType.javaType() == Object.class && Strings.isNotBlank(text)) {
                        // Open elements: the compact JSON reader, so the per-key value types reach the maps inside.
                        return (T) readCompactJson(Strings.strip(text), configToUse, targetType);
                    } else if (textElementType.javaType() == String.class || textElementType.javaType() == Object.class) {
                        return (T) targetType.valueOf(text);
                    } else {
                        return (T) readCollectionText(text, targetType, targetClass, textElementType, configToUse);
                    }
                }

                // Same creation as the StAX reader above: Immutable* targets via a mutable stand-in, wrapped on return.
                final Tuple2<Function<Class<?>, Object>, Function<Object, Object>> creatorAndConverter = collectionCreatorAndConverter(targetClass, true);

                final Collection<Object> result = creatorAndConverter != null ? (Collection<Object>) creatorAndConverter._1.apply(targetClass)
                        : newReaderCollection(targetClass);

                Node eleNode = null;
                final boolean typeInfoDecidedByElements = !checkedAttr;

                // Sibling links, not NodeList.item(i), for the JDK DOM cache-pool reason given in the ENTITY branch.
                for (eleNode = node.getFirstChild(); eleNode != null; eleNode = eleNode.getNextSibling()) {
                    if (eleNode.getNodeType() != Node.ELEMENT_NODE) {
                        continue;
                    }

                    if (!checkedAttr) {
                        isTagByPropertyName = Strings.isEmpty(getDomAttribute(eleNode, XmlConstants.NAME));
                        ignoreTypeInfo = Strings.isEmpty(getDomAttribute(eleNode, XmlConstants.TYPE));
                        checkedAttr = true;
                    } else if (typeInfoDecidedByElements && ignoreTypeInfo && Strings.isNotEmpty(getDomAttribute(eleNode, XmlConstants.TYPE))) {
                        // an untyped first element does not decide for its siblings - see the ARRAY branch above
                        ignoreTypeInfo = false;
                    }

                    result.add(readDomContainerItem(eleNode, configToUse, declaredTargetType, eleType, hasPropTypes, propInfo, checkedAttr, isTagByPropertyName,
                            ignoreTypeInfo, inputType));
                }

                return (T) (creatorAndConverter == null ? result : creatorAndConverter._2.apply(result));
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
     * ({@link XmlDeserConfig#setValueType(String, Type)}), otherwise with the declared element type refined by the
     * element's own type attribute, an untyped item by its name ({@link #untypedChildType}). An
     * {@code Optional}/{@code Nullable} element type is read as its payload type and the item wrapped again.
     *
     * @param eleNode the child element
     * @param configToUse the effective deserialization configuration
     * @param declaredTargetType the declared type of the enclosing array or collection
     * @param eleType the element type of the enclosing array or collection
     * @param hasPropTypes whether {@code configToUse} has value types configured by name
     * @param propInfo the property metadata the enclosing branch holds, passed through to the value reader
     * @param checkedAttr whether the use of name and type attributes has been decided
     * @param isTagByPropertyName whether elements are named after their properties
     * @param ignoreTypeInfo whether ordinary type attributes are ignored; a compatible {@code type} attribute on a slot whose
     *        declared type is abstract (or has an abstract component, such as {@code Number[]} or {@code List<Number>}) is still honoured
     * @param inputType the root input type
     * @return the item, {@code null} for a null marker
     * @throws ParsingException if the item cannot be read or carries a type attribute that is not allowed
     */
    private Object readDomContainerItem(final Node eleNode, final XmlDeserConfig configToUse, final Type<?> declaredTargetType, final Type<?> eleType,
            final boolean hasPropTypes, final PropInfo propInfo, final boolean checkedAttr, final boolean isTagByPropertyName, final boolean ignoreTypeInfo,
            final Type<?> inputType) throws ParsingException {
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
        // A type configured for the item's name (XmlDeserConfig.setValueType) wins over the declared element type,
        // as on the StAX reader (see readByStreamParserBody).
        Type<?> propType = hasPropTypes ? configToUse.getValueType(propName) : null;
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

        final Object item = getPropValue(eleNode, childConfig, propName, declaredSlotType, propType, propInfo, checkedAttr, isTagByPropertyName, ignoreTypeInfo,
                false, inputType, null, wrapperType != null);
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
     * Skips an approved null value's complete payload, leaving the reader on its matching end element.
     * A single event advance cannot distinguish that end from text or a nested child's boundary.
     *
     * @param reader the stream reader positioned on the null value's start element
     * @throws XMLStreamException if the payload is malformed or its underlying input cannot be read
     * @throws ParsingException if the stream ends before the matching end element
     */
    private static void consumeNullElement(final XMLStreamReader reader) throws XMLStreamException, ParsingException {
        int depth = 1;
        while (reader.hasNext()) {
            final int event = reader.next();
            if (event == XMLStreamConstants.START_ELEMENT) {
                depth++;
            } else if (event == XMLStreamConstants.END_ELEMENT && --depth == 0) {
                return;
            }
        }
        throw new ParsingException("Unexpected end of a null XML value");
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
     * Reads an {@code <e>} scalar element and converts its text. The element's own {@code type} attribute wins
     * when it names an allowed type; otherwise {@code eleType} is used, and an {@code Object} element type
     * yields a String.
     *
     * <p>Empty text is converted through the selected type's {@code valueOf("")}; a custom handler may reject it.
     * An explicit {@code isNull="true"} marker bypasses conversion in {@link #getPropValue(String, Type, PropInfo, Node, Type)}.</p>
     *
     * @param node the {@code <e>} element
     * @param eleType the declared element type, or {@code null}
     * @return the converted value
     * @throws ParsingException if the element carries a nonblank {@code type} attribute that is not allowed
     */
    private Object readScalarNode(final Node node, final Type<?> eleType) throws ParsingException {
        final Type<?> attributeType = resolvePresentTypeAttribute(getDomAttribute(node, XmlConstants.TYPE));
        final Type<?> wrapperType = eleType != null && eleType.isOptionalOrNullable() && eleType.elementType() != null ? eleType : null;
        final Type<?> baseEleType = wrapperType != null ? wrapperType.elementType() : eleType;
        final Type<?> effectiveAttrType = wrapperType != null && attributeType != null && attributeType.isOptionalOrNullable() ? null : attributeType;
        Type<?> valueType = chooseDeclaredType(effectiveAttrType, baseEleType);

        if (valueType == null || Object.class.equals(valueType.javaType())) {
            valueType = strType;
        }

        final Object converted = getPropValue(XmlConstants.E, valueType, null, node, attributeType);
        if (converted != null && baseEleType != null && !ClassUtil.wrap(baseEleType.javaType()).isInstance(converted)) {
            throw new ParsingException("Cannot convert XML element text to target type: " + baseEleType.name());
        }
        // Always wrap when wrapperType is set (matching StAX's readScalarElement): callers filter explicit
        // isNull="true" markers before reaching this method, so null here means an empty scalar <e></e>
        // that should become Optional/Nullable.empty() rather than bare null.
        return wrapperType != null ? wrapOptional(wrapperType, converted) : converted;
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
                    propNode = checkOneNode(propNode);

                    if (propType.isMap() && propNode != null) {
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

    // Wraps a value read with the element type of a declared java.util.Optional / u.Optional / u.Nullable type in that
    // wrapper again, without the lossy text round trip of the wrapper type's valueOf(Object).
    private static Object wrapOptional(final Type<?> wrapperType, final Object value) {
        final Class<?> wrapperClass = wrapperType.javaType();

        if (wrapperClass == java.util.Optional.class) {
            return java.util.Optional.ofNullable(value);
        } else if (wrapperClass == u.Optional.class) {
            return u.Optional.ofNullable(value);
        } else if (wrapperClass == u.Nullable.class) {
            return value == null ? u.Nullable.empty() : u.Nullable.of(value);
        }

        return wrapperType.valueOf(value);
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
        final Type<?> configured = config != null && config.hasValueTypes() ? config.getValueType(elementName) : null;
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
                consumeNullElement(xmlReader);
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
                final Type<?> configured = config.hasValueTypes() ? config.getValueType(name) : null;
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
                final Type<?> configured = config.hasValueTypes() ? config.getValueType(childName) : null;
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
