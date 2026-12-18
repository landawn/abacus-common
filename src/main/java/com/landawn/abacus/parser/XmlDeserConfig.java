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

/**
 * Configuration class for XML deserialization settings.
 *
 * <p>This class extends {@link DeserializationConfig} as the concrete configuration type
 * for XML deserialization. It inherits all configuration options from its parent
 * class without adding XML-specific settings.</p>
 *
 * <p>Configured classes retain their defining class loaders when applied to nested containers
 * and compact JSON text. If two loaders define classes with the same name, supply the target
 * class or a resolved type to disambiguate them. A class name alone cannot identify its loader.</p>
 *
 * <h2>Collection and array elements</h2>
 * <p>At a root collection, a configured element type overrides the target collection's generic element type,
 * for both child-element and compact JSON-text representations. Nested property and map-value declarations
 * retain their explicit element constraints; configuration fills their open {@code Object} components.
 * A declared array component is reified, so it beats global element configuration for JSON text and for
 * child elements, at the root and on map values: a {@code Long[]} target reads its elements as {@code Long}
 * whatever {@code setElementType} says, and so does a primitive array that an open {@code Object} slot adopts from
 * metadata: {@code [1,1]} under {@code type="char[]"} is {@code {'1', '1'}}. Only an open {@code Object} component
 * uses the configured element type. For example, {@code setElementType(Long.class)} on an {@code Object[]} target
 * produces an {@code Object[]} containing {@code Long} values.</p>
 *
 * <p>The open component may be nested, as in {@code Object[][]}, {@code List<Object[]>} or
 * {@code Map<String, Object[]>}: with element configuration present, metadata such as {@code Long[][]} supplies
 * the container implementation but does not narrow the declared arrays, and the configured type reaches the
 * innermost elements of compact text as the text is parsed: a parameterized component such as {@code List<Long>}
 * keeps its own arguments at every level, and a String component keeps each token's text ({@code 1.2300} stays
 * {@code "1.2300"}). A configured container component ({@code List<Object>}, {@code Object[]}) types the slot's open
 * elements once: its own elements are never typed again ({@code [[1,2],[3]]} read as {@code Object[]} with a
 * {@code List<Object>} component holds the two lists, not lists of lists), while a declared container element
 * ({@code Object[]} in {@code Object[][]}) is read as that element with the configuration applied inside it, for
 * compact item text and child elements alike.</p>
 *
 * <p>Without element configuration, array metadata on an open slot is the only
 * component information and decides both the runtime class and the elements. A declared reference array that is not
 * open ({@code Number[]}, {@code Map<String, Object>[]}) keeps its array class on every backend, at the root as in a
 * property; metadata refines its elements only: a {@code Number[]} slot with {@code Long[]} metadata holds {@code Long}
 * elements, read from compact text and from child elements alike, and so does a {@code List<Number>} with
 * {@code ArrayList<Long>} metadata. Configured elements may themselves be parameterized containers or
 * beans.</p>
 *
 * <h2>Maps and per-key overrides</h2>
 * <p>Map implementation metadata must preserve the declared value shape. A list-valued implementation such as
 * Spring's {@code MultiValueMap} cannot hold a map's declared scalar, set or concrete-list values; such a
 * declaration, or such a global {@code setMapValueType}, keeps ordinary map construction on every backend, for
 * compact text as for child elements. In a declared map slot a declared key or value type wins over the global map
 * key and value types, which win over the arguments the slot's metadata supplies. At the
 * root, an explicit global map key or value type takes precedence over the requested type's own scalar, bean or open
 * arguments, while a requested container argument (an array, a collection or a map) keeps its shape and the global
 * type applies inside it, as it does below the root; a declared argument of a nested map keeps its precedence over the
 * global configuration. A root list's requested container element ({@code List<Object[]>}) is kept the same way, with
 * the configured element type reaching its open components. The global map key and value types
 * fill a map's open slots at any nesting level, inside compact text as inside child elements.
 * Compatible {@code List<V>} and open {@code Object} values keep both the specialized implementation and their
 * declared element types, for compact text and structured XML alike.</p>
 *
 * <p>Per-key {@code setValueType} configuration
 * is applied literally to any key by its text, inside compact text at any nesting level as well as to child
 * elements, and inside the compact text of a root array or list: an override of a present key that is not a
 * {@code List} (a scalar, or an explicit {@code Object}, which reads the value as open scalar text, or adopts the
 * value's own map metadata when it carries some) moves the map to ordinary construction and preserves the entries read
 * before it, even when the key's value is null; a {@code List} override keeps the implementation. Configuration for an
 * absent key does not change the implementation. A scalar per-key type on a
 * declared list, set or array value names its element type and keeps the declared container shape, for compact text and
 * child elements alike: {@code setValueType("k", String.class)} reads a {@code Map<String, List<Integer>>} entry written as
 * {@code <k>[1,2]</k>} or as {@code <k><e>1</e><e>2</e></k>} as {@code ["1", "2"]}, an {@code Integer[]} value as a
 * {@code String[]} and a {@code Set<Integer>} value as a {@code Set<String>}; a per-key container type ({@code String[]})
 * names the value's own type on every backend. A declared scalar or open
 * value keeps the configured type and reads its text literally. A list-valued implementation gets its {@code List}
 * values from the implementation rather than from the declaration, so there a scalar per-key type names the whole
 * value: scalar text moves the map to ordinary construction, while a JSON array or child elements read as a list of
 * the configured type and keep the implementation. List and array metadata that names a specialized map item
 * applies to child elements as it does to compact text.</p>
 *
 * <h2>Structured and untyped values</h2>
 * <p>In standard XML a nested map value is written inside a
 * {@code <map>} element; a value without that wrapper is rejected rather than misread. The children of an open
 * {@code Object} slot written without type information are read as the writer named them: a single child is the
 * value (a {@code <map>} the map, an {@code <e>} its text), while several children, or a nested container child,
 * form a list whose {@code <map>}, {@code <list>}, {@code <set>}, {@code <array>} and {@code <e>} items are a map,
 * a list, a set, an {@code Object[]} and a String. A single child with a type attribute is the value the writer
 * wrapped for a property declared {@code Object}, read with that type. An empty element is the empty string for a
 * String or open slot. A structured item of an open list or array ({@code List<Object>},
 * a raw list) is typed by its own type attribute when that names a bean, a map or a container, otherwise by its
 * element name in the same way. In Abacus XML, container metadata on the {@code <list>} or {@code <array>} element
 * alone types the items as wrapper metadata does, and a bean-shaped element in an open slot whose name resolves to
 * no bean class is read as a map of its properties, as the standard readers read it.</p>
 *
 * <p>The structural tags {@code <map>}, {@code <list>}, {@code <set>}, {@code <collection>} and {@code <array>}
 * preserve an existing container schema. A type configured for a key named {@code "map"} applies to that key
 * even inside a nested map, without replacing the map itself. For example, {@code setValueType("map", String.class)}
 * reads the two entries of {@code <list><map><n>1</n><map>2</map></map></list>} requested as
 * {@code List<Map<String, Long>>} as the Long {@code 1} and the String {@code "2"}. A structured type configured
 * for a tag can still supply a missing schema, such as a {@code Map<String, Integer>} for a {@code <map>} item
 * of an untyped list. An item wrapper {@code <e>} uses the item type. Real properties and map keys named
 * {@code "map"} or {@code "e"} continue to use their configured types.</p>
 *
 * <h2>Matching structured elements by name</h2>
 * <p>The standard parser returned by
 * {@link ParserFactory#createXmlParser()} uses StAX for XML text and streams. Passing an existing
 * {@link org.w3c.dom.Node} to {@link XmlParser#deserialize(org.w3c.dom.Node, XmlDeserConfig, Class)}
 * uses the DOM reader. The two readers apply types registered by {@link #setValueType(String, Class)},
 * {@link #setValueType(String, com.landawn.abacus.type.Type)}, {@link #setValueType(String, String)}
 * or {@link #setValueTypes(java.util.Map)} as follows.</p>
 * <ul>
 *   <li>Items of a root collection or array, and open ({@code Object}) slots - an {@code Object} or
 *       {@code Optional<Object>} property, the items of a {@code List<Object>} or {@code Object[]} at the root or in a
 *       property: both readers apply the configured type. With {@code setValueType("dog", Dog.class)}, the
 *       {@code <dog>} items of a root {@code List<Animal>} or {@code Animal[]} are read as {@code Dog} by both.</li>
 *   <li>Items of a bean property declared as a collection or array of a concrete element type (a
 *       {@code List<Animal>} or {@code Animal[]} property): the StAX reader reads each {@code <dog>} item as the
 *       configured {@code Dog}; the DOM reader keeps the declared element type and reads a plain {@code Animal}.</li>
 *   <li>A single bean-typed property holding a named child (an {@code Animal star} property written as
 *       {@code <star><dog>...</dog></star>}): the StAX reader reads the child as the configured {@code Dog}; the DOM
 *       reader does not look the child up by name and keeps the declared property type.</li>
 *   <li>An item of an open slot that carries both a {@code type} attribute naming a bean class and a configured
 *       name: on the StAX reader the configured type wins. The DOM reader lets the attribute win when it honours type
 *       attributes (the root element carries one) and uses the configured type when it ignores them (an untyped
 *       root).</li>
 *   <li>A configured name never replaces a root target more specific than {@code Object.class}. Both readers
 *       read {@code <dog>} as a {@code Dog} when asked for {@code Dog.class}, even with
 *       {@code setValueType("dog", Map.class)}. For an {@code Object.class} target the StAX reader consults
 *       the root name and the DOM reader skips that lookup. For example, given an untyped
 *       {@code <bean><name>Rex</name></bean>} and {@code setValueType("bean", Dog.class)}, the StAX reader
 *       returns a {@code Dog} and the DOM reader returns a {@code MapEntity}.</li>
 * </ul>
 * <p>Use the same input form for documents that depend on matching names below a typed property.
 * Both readers honor the configured name for an {@code Object} property without competing type information.</p>
 *
 * <p>The readers for {@link ParserFactory#createAbacusXmlParser() Abacus XML} consult the configured
 * root name only for an {@code Object.class} target. They use a nonempty {@code name} attribute when present, otherwise the
 * element name. Thus {@code <person>} and {@code <bean name="person">} both use the type configured for
 * {@code "person"}. A requested {@code Map<Integer, Long>} keeps its key and value types even when
 * {@code setValueType("map", String.class)} matches the root tag {@code <map>}. In a map with String keys,
 * an entry named {@code "map"} still receives its own configured value type.</p>
 *
 * <h2>Compact text and empty values</h2>
 * <p>The standard StAX and DOM readers use compact JSON for a map only when the map has no child
 * elements. If any child is present, even an ignored one, they discard surrounding text and read
 * entries from the children. They convert each entry name with the selected key type's
 * {@code valueOf(String)}, including custom converters for {@code String} keys.</p>
 *
 * <p>Compact JSON text accepts JSON string escapes and surrounding Unicode whitespace, for arrays, collections
 * and maps, at the root and inside properties, on every backend. A map written as compact text inside a list
 * element ({@code <e>{"a":[1,2]}</e>}) is read by every backend, and a map written as compact text at the root
 * ({@code <map>{"a":1}</map>}) is read with the root's key and value types, an explicit global type ahead of the
 * requested arguments, exactly as its child elements are. Primitive array elements use their scalar text
 * conversion after unescaping quoted tokens once; an unquoted {@code null} element becomes the primitive
 * default. Unicode whitespace between primitive tokens is also ignored. For example, {@code ["1", null, "65"]}
 * read as {@code char[]} yields {@code {'1', '\0', 'A'}}. Whitespace inside quoted string elements is preserved.</p>
 *
 * <p>A collection root with no items or only blank text ({@code <list/>}, {@code <list> </list>}) is an empty collection of
 * the requested type on every backend. A root of any type - bean, map, array, collection or scalar - marked {@code isNull="true"}
 * is {@code null} on every backend, whatever payload it carries, after its {@code type} attribute has been checked against
 * the type allowlist (a primitive target class such as {@code int.class} reads as its default value on the standard backends
 * and as {@code null} on the Abacus backends). A blank map, bean or {@code MapEntity} item of an array or collection ({@code <list><map></map></list>}, the standard
 * writer's empty structured item) is an empty value of that type on both standard backends; declared {@code MapEntity} elements also retain
 * their entity names and type in collection/array properties. A blank nested list or array item
 * written by hand ({@code <list><list/></list>}) is backend-specific on the standard parser (an empty container on its
 * StAX reader, {@code null} on its DOM reader); the writers emit {@code []} or {@code isNull="true"} for those.</p>
 *
 * <p>Choosing a map implementation, substituting empty values for nulls and skipping
 * null or empty values are JSON-specific options on {@link JsonDeserConfig}.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * XmlDeserConfig config = new XmlDeserConfig()
 *     .setIgnoreUnmatchedProperty(true)
 *     .setElementType(String.class)
 *     .setMapKeyType(String.class)
 *     .setMapValueType(Integer.class);
 * }</pre>
 *
 * @see DeserializationConfig
 * @see XmlParser
 */
public class XmlDeserConfig extends DeserializationConfig<XmlDeserConfig> {

    /**
     * Creates a new XmlDeserConfig with default settings.
     *
     * <p>Inherits all default settings from {@link DeserializationConfig}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlDeserConfig config = new XmlDeserConfig()
     *     .setIgnoreUnmatchedProperty(true)
     *     .setElementType(String.class);
     * }</pre>
     *
     */
    public XmlDeserConfig() {
        super();
    }

    /**
     * Creates a new XmlDeserConfig instance with default settings.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlDeserConfig config = XmlDeserConfig.create()
     *     .setMapKeyType(String.class)
     *     .setMapValueType(Integer.class);
     * }</pre>
     *
     * @return a new XmlDeserConfig instance
     */
    public static XmlDeserConfig create() {
        return new XmlDeserConfig();
    }

}
