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

import java.io.File;
import java.io.InputStream;
import java.io.Reader;
import java.util.Map;

import org.w3c.dom.Node;

import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.type.Type;

/**
 * Interface for XML parsing operations, extending the base {@link Parser} interface.
 * This interface provides XML-specific serialization and deserialization methods,
 * including support for DOM nodes and node class mappings.
 *
 * <p>Deserializing into an anonymous collection or map class throws {@link IllegalArgumentException} (see
 * {@link com.landawn.abacus.util.N#newInstance(Class) N.newInstance}); use a named class. Factories registered with Suppliers or
 * IntFunctions for such a concrete class are not used here. Serializing such a container is unaffected.</p>
 *
 * <p>The XmlParser supports:</p>
 * <ul>
 *   <li>Serialization of Java objects to XML format</li>
 *   <li>Deserialization of XML content from various sources (String, File, InputStream, Reader, DOM Node)</li>
 *   <li>Configuration-based customization of serialization/deserialization behavior</li>
 *   <li>DOM-based parsing with Node objects</li>
 *   <li>Dynamic type resolution using node class mappings</li>
 * </ul>
 *
 * <p>Whitespace inside scalar values is preserved, including whitespace-only text and CDATA
 * fragments. Indentation between nested elements is ignored by the structural readers.</p>
 *
 * <p>Native StAX and JAXB readers leave caller-supplied streams and readers open on success
 * or failure. StAX may read ahead past the root element. Native DOM and SAX readers consume
 * the document to its end and may close the source. A positive-length bulk read returning
 * zero is retried once. A second consecutive stall is reported as an I/O failure.</p>
 *
 * <p>A collection root with no items or only blank text, such as {@code <list/>}, is an empty collection
 * of the requested type on every reader. A root element of any type marked {@code isNull="true"} - a bean, map,
 * array, collection or scalar - is {@code null} on every reader, whatever payload it carries (except for a primitive target
 * class such as {@code int.class}: the readers of {@link ParserFactory#createXmlParser()} return its default value, {@code 0}
 * or {@code false}, those of {@link ParserFactory#createAbacusXmlParser()} {@code null}); a collection root marked so is
 * not an empty collection or a collection containing one null item. The marker's {@code type} attribute is still
 * checked against the configured type allowlist.</p>
 *
 * <p>Below the root, a blank map, bean or {@code MapEntity} item of an array or collection ({@code <list><map></map></list>}, the form in which
 * the standard writer emits an empty structured item) is an empty value of that type on both standard readers. Declared {@code MapEntity}
 * elements retain their entity names and type in root containers and collection/array properties. A blank nested
 * list or array item written by hand ({@code <list><list/></list>}, {@code <array><array/></array>}) is backend-specific on the
 * standard parser: its StAX reader reads an empty container, its DOM reader {@code null}. The writers emit an empty nested
 * list or array as {@code []} and a {@code null} one with {@code isNull="true"}; both read alike on every reader.</p>
 *
 * <p>The DOM and StAX readers convert an empty scalar {@code <e/>} wrapper in an array or collection through the
 * selected type's {@code valueOf("")}. This preserves an empty String and produces the type's default
 * for built-in numeric, boolean and character primitives and their boxed types ({@code 0}, {@code false} or
 * {@code '\0'} for a primitive, {@code null} for a boxed type). Types such as
 * {@code BigDecimal}, {@code Instant} and unannotated enums return {@code null}. A custom type may reject the empty
 * string; its conversion exception is propagated.
 * An explicit {@code isNull="true"} marker bypasses scalar conversion.</p>
 *
 * <p>For a String property or map value, {@code <name/>} and {@code <name></name>} both represent
 * {@code ""}. The native readers preserve that empty string inside an {@code Optional}, {@code Nullable}
 * or {@code Holder}, including when the payload type is {@code Object} and no more specific type is given.
 * For example, an empty {@code <name/>} reads as {@code Optional.of("")} for an {@code Optional<String>}
 * bean property. Use {@code isNull="true"} to indicate an absent value.</p>
 *
 * <p>For map values declared as {@code Optional}, {@code Nullable} or {@code Holder}, the
 * standard StAX reader converts an explicit {@code isNull="true"}
 * marker on the value to the type's default, such as {@code Optional.empty()} or a holder of
 * {@code null}. The standard DOM reader and all Abacus XML readers store {@code null} for that
 * marker. This distinction applies to XML elements. A map written as JSON text follows the
 * JSON reader's conversion rules.</p>
 *
 * <p>The standard DOM reader and all Abacus readers convert empty property text with the property's format
 * or {@code valueOf("")}. The standard StAX reader converts empty text for character sequences, open
 * {@code Object} values, enums and wrapped primitive payloads. It uses {@code defaultValue()} for other
 * types. For example, an empty numeric property with a {@code numberFormat} takes its default on the
 * standard StAX reader and raises {@link ParsingException} on the other readers.</p>
 *
 * <p>For bean properties and individual XML elements, the native writers use a null marker for a
 * {@link com.landawn.abacus.util.Holder} whose payload is absent. A declared holder property reads
 * the marker as a holder of {@code null}. A collection, array or map slot follows the same null
 * rules as an explicitly null item, so the holder itself may be absent. The text {@code "null"}
 * remains a string in a {@code Holder<String>}. When circular references are enabled, a holder
 * pointing to an enclosing object uses the same null marker as a direct reference. The Abacus XML
 * writer also uses the marker for absent key payloads and rejects multiple keys requiring it.</p>
 *
 * <p>For map keys, the Abacus XML writer uses {@link com.landawn.abacus.util.DateTimeFormat#LONG}
 * epoch milliseconds padded to at least five characters by default. To avoid merging keys, a submillisecond
 * {@code Timestamp} uses UTC text with six or nine fractional digits and a {@code +00:00} offset
 * (years 0001 through 9999). A submillisecond {@code Instant} and every {@code OffsetDateTime} and
 * {@code ZonedDateTime} use their ISO text to preserve precision, offset and zone. A complete
 * {@code XMLGregorianCalendar} date-time in years 0001 through 9999 with a numeric zone and a submillisecond
 * fraction uses its XML text, except for leap seconds. Fractions longer than nine digits are
 * shortened when removing trailing zeros brings them within nanosecond precision. Keys with
 * finer precision retain the entire fraction and require a reader supporting that extension.
 * Earlier readers reject more than nine fractional digits. Partial XML dates, leap seconds and
 * years outside this range still use epoch milliseconds and can lose precision.
 * Other date formats and ordinary
 * map values retain their configured precision. Supply the key type when reading or enable
 * {@link XmlSerConfig#setWriteTypeInfo(boolean)} when writing. Without either, scalar keys are read as
 * strings and equal spellings of different types can collapse into one entry.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * XmlParser parser = ParserFactory.createXmlParser();
 *
 * // Serialize object to XML
 * MyBean bean = new MyBean();
 * String xml = parser.serialize(bean);
 *
 * // Deserialize XML to object
 * MyBean restored = parser.deserialize(xml, MyBean.class);
 *
 * // Deserialize from DOM Node
 * try {
 *     Document doc = XmlUtil.createDOMParser().parse(xmlFile);
 *     MyBean fromNode = parser.deserialize(doc.getDocumentElement(), MyBean.class);
 * } catch (Exception e) {
 *     // Handle parsing exception
 * }
 *
 * // Deserialize with node type mappings
 * Map<String, Type<?>> nodeTypes = new HashMap<>();
 * nodeTypes.put("person", Type.of(Person.class));
 * nodeTypes.put("company", Type.of(Company.class));
 *
 * XmlDeserConfig config = new XmlDeserConfig().setIgnoreUnmatchedProperty(true);
 * try (InputStream xmlStream = new FileInputStream("data.xml")) {
 *     Object result = parser.deserialize(xmlStream, config, nodeTypes);
 * }
 * }</pre>
 *
 * @see Parser
 * @see XmlSerConfig
 * @see XmlDeserConfig
 */
public interface XmlParser extends Parser<XmlSerConfig, XmlDeserConfig> {

    /**
     * Deserializes an XML DOM node to an object of the specified type using a Type descriptor.
     *
     * <p>This method parses the provided DOM node and creates an instance of the target type,
     * populating its fields with values from the XML structure. The deserialization process
     * uses default configuration settings.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try {
     *     Document doc = XmlUtil.createDOMParser().parse(xmlFile);
     *     Type<MyBean> type = Type.of(MyBean.class);
     *     MyBean bean = parser.deserialize(doc.getDocumentElement(), type);
     * } catch (Exception e) {
     *     // Handle parsing exception
     * }
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the DOM node containing the XML data to deserialize (must not be {@code null})
     * @param targetType the Type descriptor of the object to create (must not be {@code null})
     * @return the deserialized object of type {@code T}
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is null.
     * @throws ParsingException if the XML structure does not match the target type
     * @throws UnsupportedOperationException if this parser does not support deserialization from a DOM {@code Node}
     */
    <T> T deserialize(Node source, Type<? extends T> targetType) throws IllegalArgumentException, ParsingException, UnsupportedOperationException;

    /**
     * Deserializes an XML DOM node to an object of the specified type using default deserialization configuration.
     *
     * <p>This method parses the provided DOM node and creates an instance of the target class,
     * populating its fields with values from the XML structure. The deserialization process
     * uses default configuration settings.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try {
     *     Document doc = XmlUtil.createDOMParser().parse(xmlFile);
     *     MyBean bean = parser.deserialize(doc.getDocumentElement(), MyBean.class);
     * } catch (Exception e) {
     *     // Handle parsing exception
     * }
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the DOM node containing the XML data to deserialize (must not be {@code null})
     * @param targetType the class of the object to create (must not be {@code null})
     * @return the deserialized object of type {@code T}
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is null.
     * @throws ParsingException if the XML structure does not match the target type
     * @throws UnsupportedOperationException if this parser does not support deserialization from a DOM {@code Node}
     */
    <T> T deserialize(Node source, Class<? extends T> targetType) throws IllegalArgumentException, ParsingException, UnsupportedOperationException;

    /**
     * Deserializes an XML DOM node to an object of the specified type with custom deserialization configuration.
     *
     * <p>This method provides fine-grained control over the deserialization process through the configuration
     * parameter. The configuration can specify options such as ignoring unknown properties, handling {@code null} values,
     * and other deserialization behaviors.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlDeserConfig config = new XmlDeserConfig()
     *     .setIgnoreUnmatchedProperty(true);
     *
     * try {
     *     Document doc = XmlUtil.createDOMParser().parse(xmlFile);
     *     Type<MyBean> type = Type.of(MyBean.class);
     *     MyBean bean = parser.deserialize(doc.getDocumentElement(), config, type);
     * } catch (Exception e) {
     *     // Handle parsing exception
     * }
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the DOM node containing the XML data to deserialize (must not be {@code null})
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param targetType the Type descriptor of the object to create (must not be {@code null})
     * @return the deserialized object of type {@code T}
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is null.
     * @throws ParsingException if the XML structure does not match the target type
     * @throws UnsupportedOperationException if this parser does not support deserialization from a DOM {@code Node}
     */
    <T> T deserialize(Node source, XmlDeserConfig config, Type<? extends T> targetType)
            throws IllegalArgumentException, ParsingException, UnsupportedOperationException;

    /**
     * Deserializes an XML DOM node to an object of the specified type with custom deserialization configuration.
     *
     * <p>This method provides fine-grained control over the deserialization process through the configuration
     * parameter. The configuration can specify options such as ignoring unknown properties, handling {@code null} values,
     * and other deserialization behaviors.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlDeserConfig config = new XmlDeserConfig()
     *     .setIgnoreUnmatchedProperty(true);
     *
     * try {
     *     Document doc = XmlUtil.createDOMParser().parse(xmlFile);
     *     MyBean bean = parser.deserialize(doc.getDocumentElement(), config, MyBean.class);
     * } catch (Exception e) {
     *     // Handle parsing exception
     * }
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the DOM node containing the XML data to deserialize (must not be {@code null})
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param targetType the class of the object to create (must not be {@code null})
     * @return the deserialized object of type {@code T}
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is null.
     * @throws ParsingException if the XML structure does not match the target type
     * @throws UnsupportedOperationException if this parser does not support deserialization from a DOM {@code Node}
     */
    <T> T deserialize(Node source, XmlDeserConfig config, Class<? extends T> targetType)
            throws IllegalArgumentException, ParsingException, UnsupportedOperationException;

    /**
     * Deserializes XML from a file using node class mappings for dynamic type resolution.
     *
     * <p>This method enables polymorphic deserialization by mapping XML element names to types.
     * The root element's <i>name</i> attribute (or, when that attribute is absent or empty, its
     * local name) is looked up in the nodeTypes map to determine which class to instantiate
     * (nested elements are not resolved through the map). This is useful when the
     * target type cannot be determined statically.</p>
     *
     * <p><b>Note on the return type:</b> although the signature declares {@code <T> T}, the concrete runtime
     * type is selected from {@code nodeTypes} at parse time (there is no {@code Class<T>}/{@code Type<T>}
     * argument to drive the inference). The {@code <T>} merely saves the caller an explicit cast; callers
     * should treat the result as {@code Object} and only narrow it once the actual element type is known.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Type<?>> nodeTypes = new HashMap<>();
     * nodeTypes.put("customer", Type.of(Customer.class));
     * nodeTypes.put("invoice", Type.of(Invoice.class));
     *
     * File xmlFile = new File("data.xml");
     * Object result = parser.deserialize(xmlFile, config, nodeTypes);
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the file containing XML data to deserialize (must not be {@code null})
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param nodeTypes mapping of XML element names to their corresponding types (if {@code null} or empty, a {@link ParsingException} is thrown)
     * @return the deserialized object of type {@code T}
     * @throws IllegalArgumentException if {@code source} is null or is a directory that cannot be opened.
     * @throws UncheckedIOException if opening {@code source} fails, or the selected XML backend reports an {@code IOException} while
     *         reading the XML file
     * @throws ParsingException if no matching type is found in {@code nodeTypes}, the XML is malformed, or the root element
     *         cannot be read as the mapped type
     * @throws UnsupportedOperationException if this parser does not support node-typed deserialization
     */
    <T> T deserialize(File source, XmlDeserConfig config, Map<String, Type<?>> nodeTypes)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, UnsupportedOperationException;

    /**
     * Deserializes XML from an input stream using node class mappings for dynamic type resolution.
     *
     * <p>This method enables polymorphic deserialization by mapping XML element names to types.
     * The root element's <i>name</i> attribute (or, when that attribute is absent or empty, its
     * local name) is looked up in the nodeTypes map to determine which class to instantiate
     * (nested elements are not resolved through the map). This is useful when the
     * target type cannot be determined statically.</p>
     *
     * <p><b>Note on the return type:</b> although the signature declares {@code <T> T}, the concrete runtime
     * type is selected from {@code nodeTypes} at parse time (there is no {@code Class<T>}/{@code Type<T>}
     * argument to drive the inference). The {@code <T>} merely saves the caller an explicit cast; callers
     * should treat the result as {@code Object} and only narrow it once the actual element type is known.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Type<?>> nodeTypes = new HashMap<>();
     * nodeTypes.put("item", Type.of(Item.class));
     * nodeTypes.put("order", Type.of(Order.class));
     *
     * try (InputStream inputStream = new FileInputStream("data.xml")) {
     *     Object result = parser.deserialize(inputStream, config, nodeTypes);
     * }
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the input stream containing XML data to deserialize (must not be {@code null})
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param nodeTypes mapping of XML element names to their corresponding types (if {@code null} or empty, a {@link ParsingException} is thrown)
     * @return the deserialized object of type {@code T}
     * @throws IllegalArgumentException if {@code source} is {@code null}
     * @throws ParsingException if no matching type is found in {@code nodeTypes}, the XML is malformed, or the root element
     *         cannot be read as the mapped type
     * @throws UncheckedIOException if the selected XML backend reports an {@code IOException} while reading XML from {@code source}
     * @throws UnsupportedOperationException if this parser does not support node-typed deserialization
     */
    <T> T deserialize(InputStream source, XmlDeserConfig config, Map<String, Type<?>> nodeTypes)
            throws IllegalArgumentException, ParsingException, UncheckedIOException, UnsupportedOperationException;

    /**
     * Deserializes XML from a reader using node class mappings for dynamic type resolution.
     *
     * <p>This method enables polymorphic deserialization by mapping XML element names to types.
     * The root element's <i>name</i> attribute (or, when that attribute is absent or empty, its
     * local name) is looked up in the nodeTypes map to determine which class to instantiate
     * (nested elements are not resolved through the map). This is useful when the
     * target type cannot be determined statically.</p>
     *
     * <p><b>Note on the return type:</b> although the signature declares {@code <T> T}, the concrete runtime
     * type is selected from {@code nodeTypes} at parse time (there is no {@code Class<T>}/{@code Type<T>}
     * argument to drive the inference). The {@code <T>} merely saves the caller an explicit cast; callers
     * should treat the result as {@code Object} and only narrow it once the actual element type is known.</p>
     *
     * <p>The reader-based approach allows for character encoding control and is suitable for text-based
     * XML sources where character encoding has already been handled by the Reader implementation.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Type<?>> nodeTypes = new HashMap<>();
     * nodeTypes.put("employee", Type.of(Employee.class));
     * nodeTypes.put("department", Type.of(Department.class));
     *
     * try (Reader reader = new FileReader("data.xml", StandardCharsets.UTF_8)) {
     *     Object result = parser.deserialize(reader, config, nodeTypes);
     * }
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the reader containing XML data to deserialize (must not be {@code null})
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param nodeTypes mapping of XML element names to their corresponding types (if {@code null} or empty, a {@link ParsingException} is thrown)
     * @return the deserialized object of type {@code T}
     * @throws IllegalArgumentException if {@code source} is {@code null}
     * @throws ParsingException if no matching type is found in {@code nodeTypes}, the XML is malformed, or the root element
     *         cannot be read as the mapped type
     * @throws UncheckedIOException if the selected XML backend reports an {@code IOException} while reading XML from {@code source}
     * @throws UnsupportedOperationException if this parser does not support node-typed deserialization
     */
    <T> T deserialize(Reader source, XmlDeserConfig config, Map<String, Type<?>> nodeTypes)
            throws IllegalArgumentException, ParsingException, UncheckedIOException, UnsupportedOperationException;

    /**
     * Deserializes an XML DOM node using node class mappings for dynamic type resolution.
     *
     * <p>This method enables polymorphic deserialization from DOM nodes by mapping XML element names
     * to types. The target class is determined by matching the node's <i>name</i> attribute or its local
     * name (falling back to the node name for a non-namespace-aware DOM node) to the provided class mappings. This is particularly useful when working with pre-parsed DOM trees
     * containing heterogeneous elements.</p>
     *
     * <p>The parser first attempts to match the node's <i>name</i> attribute against the {@code nodeTypes} map.
     * If the node has no <i>name</i> attribute (or it is empty), it falls back to matching the node's local name
     * (or node name for a non-namespace-aware DOM node).
     * This provides flexibility in XML structure design.</p>
     *
     * <p><b>Note on the return type:</b> although the signature declares {@code <T> T}, the concrete runtime
     * type is selected from {@code nodeTypes} at parse time (there is no {@code Class<T>}/{@code Type<T>}
     * argument to drive the inference). The {@code <T>} merely saves the caller an explicit cast; callers
     * should treat the result as {@code Object} and only narrow it once the actual element type is known.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Type<?>> nodeTypes = new HashMap<>();
     * nodeTypes.put("product", Type.of(Product.class));
     * nodeTypes.put("category", Type.of(Category.class));
     *
     * try {
     *     Document doc = XmlUtil.createDOMParser().parse(xmlFile);
     *     Object result = parser.deserialize(doc.getDocumentElement(), config, nodeTypes);
     * } catch (Exception e) {
     *     // Handle parsing exception
     * }
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param source the DOM node containing XML data to deserialize (must not be {@code null})
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param nodeTypes mapping of XML element names to their corresponding types (if {@code null} or empty, a {@link ParsingException} is thrown)
     * @return the deserialized object of type {@code T}
     * @throws IllegalArgumentException if {@code source} is null.
     * @throws ParsingException if no matching type is found in {@code nodeTypes}, the XML structure is invalid, or the root
     *         element cannot be read as the mapped type
     * @throws UnsupportedOperationException if this parser does not support node-typed deserialization
     */
    <T> T deserialize(Node source, XmlDeserConfig config, Map<String, Type<?>> nodeTypes)
            throws IllegalArgumentException, ParsingException, UnsupportedOperationException;
}
