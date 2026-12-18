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

/**
 * Serialization and deserialization for JSON, XML, Avro, Kryo, and JAXB.
 *
 * <p>{@link ParserFactory} is the entry point. JSON is always available.
 * XML (standard and Abacus), Avro, Kryo, and JAXB are optional: call
 * {@code isXmlParserAvailable()}, {@code isAbacusXmlParserAvailable()},
 * {@code isAvroParserAvailable()}, {@code isKryoParserAvailable()}, or
 * {@code isJaxbParserAvailable()} before creating those parsers. Kryo classes can be
 * registered on the factory for stable IDs and custom serializers.</p>
 *
 * <h2>Contracts</h2>
 * <ul>
 *   <li>{@link Parser} &mdash; thread-safe serialize / deserialize to String, File, stream, and reader/writer.
 *       JSON and the standard/Abacus XML implementations honor {@link com.landawn.abacus.annotation.JsonXmlField} and
 *       {@link com.landawn.abacus.annotation.JsonXmlConfig}; other formats use their own mapping rules.</li>
 *   <li>{@link JsonParser} &mdash; JSON with {@code parse} (String convenience, including unbracketed
 *       array-like input), {@code deserialize} (String/File/stream/reader), {@code stream} for large
 *       arrays, and {@code parseInto} overloads that populate a caller-supplied array, collection, or map.</li>
 *   <li>{@link XmlParser} &mdash; XML including DOM {@link org.w3c.dom.Node} input. JAXB is exposed as
 *       an {@code XmlParser} from {@link ParserFactory#createJaxbParser()}.</li>
 *   <li>{@link AvroParser} / {@link KryoParser} &mdash; binary formats, created only when their
 *       libraries are present.</li>
 * </ul>
 *
 * <h2>Configuration</h2>
 * <p>{@link ParserConfig} is the shared base. {@link SerializationConfig} and
 * {@link DeserializationConfig} provide options for writing and reading. {@link JsonXmlSerConfig} is the JSON/XML
 * serialization branch. Concrete types are {@link JsonSerConfig}, {@link JsonDeserConfig},
 * {@link XmlSerConfig}, {@link XmlDeserConfig}, {@link AvroSerConfig}, {@link AvroDeserConfig},
 * {@link KryoSerConfig}, and {@link KryoDeserConfig}. {@link Exclusion} controls whether
 * {@code null} and default property values are omitted during serialization.</p>
 *
 * <p>{@link ParserUtil} exposes bean and property metadata ({@code BeanInfo}, {@code PropInfo}) used
 * by the parsers; it is marked {@link com.landawn.abacus.annotation.Internal}.
 * {@link XmlConstants} holds shared XML names.</p>
 *
 * <h2>Choosing an XML representation</h2>
 * <p>{@link ParserFactory#createXmlParser()} always writes each non-ignored map entry as an element
 * named after its key and throws {@link com.landawn.abacus.exception.ParsingException} if any key is
 * not a valid XML element name (NCName). {@link ParserFactory#createAbacusXmlParser()} writes separate
 * {@code <key>} and {@code <value>} elements, so a key can be any scalar (including numeric or
 * arbitrary text) or a structured value. Use the same format for reading and writing.</p>
 *
 * <pre>{@code
 * // Standard XML
 * <map><count>3</count></map>
 *
 * // Abacus XML
 * <map><entry><key>count</key><value>3</value></entry></map>
 * }</pre>
 *
 * <p>For either document, a target of {@code Map<String, Integer>} gives the integer {@code 3}.
 * Without a value type, element text such as {@code 3} normally becomes the string {@code "3"}.
 * In compact JSON text such as {@code <map>{"count":3}</map>}, an unquoted number retains its
 * JSON type. Supply concrete property and element types when these distinctions matter.</p>
 *
 * <ul>
 *   <li>A blank collection root such as {@code <list/>} represents an empty collection.
 *       Use {@code <list isNull="true"/>} for a null collection.</li>
 *   <li>For nested maps, declared key and value types take precedence over global settings.
 *       At the root, explicit global settings override non-container arguments (scalar, bean,
 *       {@link com.landawn.abacus.util.MapEntity}, or open {@code Object} arguments). A requested
 *       container argument (array, collection, or map) keeps its shape and the configuration
 *       applies inside it.</li>
 *   <li>Avoid mixed text and child elements in the same property. The XML readers may reject
 *       the input or discard the text.</li>
 *   <li>Open {@code Object} values may lose wrapper types, immutable implementations, or
 *       the distinction between a character and a single-character string on a round trip.</li>
 * </ul>
 *
 * <p>See {@link XmlDeserConfig} for type resolution and reader-specific behavior.
 * The project file {@code docs/xml_parser_limitation.txt} contains the historical
 * compatibility tables, sample documents, and regression test references.</p>
 *
 * @see ParserFactory
 * @see Parser
 * @see JsonParser
 * @see XmlParser
 */
package com.landawn.abacus.parser;
