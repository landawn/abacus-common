package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Modifier;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.annotation.JsonXmlField;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.MapEntity;

@Tag("unit")
public class XmlContainerMetadataRegressionTest extends TestBase {
    @Test
    void metadataUsesTheActualDeclarationBeforeAndAfterApplicationLookup() throws Exception {
        final URL root = IndependentModel.class.getProtectionDomain().getCodeSource().getLocation();
        try (var loader = new URLClassLoader(new URL[] { root }, ClassLoader.getPlatformClassLoader())) {
            final Class<?> order = loader.loadClass(IndependentModel.Order.class.getName());
            final Class<?> item = loader.loadClass(IndependentModel.Item.class.getName());
            final String value = "{\"name\":\"tea\",\"label\":\"GREEN\"}";
            final Object original = Type.of(order)
                    .valueOf("{\"array\":[" + value + "],\"items\":[" + value + "],\"rows\":[" + value + "],\"byKey\":{\"a\":" + value + "}}");
            final Set<Class<?>> models = new HashSet<>();
            for (final Class<?> type : IndependentModel.class.getDeclaredClasses()) {
                models.add(loader.loadClass(type.getName()));
            }

            // All readers must see the unprimed registry first. The second pass
            // puts a different model with the same spelling in the global registry.
            final XmlSerConfig settings = new XmlSerConfig().setWriteTypeInfo(true);
            for (final boolean applicationFirst : List.of(false, true)) {
                if (applicationFirst) {
                    for (final Class<?> type : IndependentModel.class.getDeclaredClasses()) {
                        Type.of(type);
                    }
                }
                for (final Arguments pair : backends().toList()) {
                    final boolean abacus = (boolean) pair.get()[0];
                    final XmlParserType backend = (XmlParserType) pair.get()[1];
                    final XmlParser parser = abacus ? new AbacusXmlParserImpl(backend) : new XmlParserImpl(backend);
                    final String xml = parser.serialize(original, settings);
                    assertTrue(xml.contains(order.getCanonicalName()), xml);
                    assertTrue(xml.contains(item.getCanonicalName()), xml);
                    checkOrder(order, item, parser.deserialize(xml, order));
                    if (applicationFirst) {
                        final XmlParser explicit = abacus ? new AbacusXmlParserImpl(backend, null, null, models)
                                : new XmlParserImpl(backend, null, null, models);
                        checkOrder(order, item, explicit.deserialize(xml, order));
                        checkSubtype(loader, explicit, settings);
                    }
                }
            }
        }
    }

    public static final class ConfiguredSlots {
        public java.util.Optional<List<Object>> items;
        public java.util.Optional<Map<String, Object>> entries;
        public Map<String, List<Object>> groups;
        @JsonXmlField(type = "Map<BooleanChar, Object>")
        public Map<Boolean, Object> labels;
    }

    @ParameterizedTest
    @MethodSource("backends")
    void compactAndNestedKeysUseTheConfiguredClass(final boolean abacus, final XmlParserType backend) throws Exception {
        final XmlParser parser = abacus ? new AbacusXmlParserImpl(backend) : new XmlParserImpl(backend);
        final URL root = IndependentModel.class.getProtectionDomain().getCodeSource().getLocation();
        try (var loader = new URLClassLoader(new URL[] { root }, ClassLoader.getPlatformClassLoader())) {
            final Class<?> item = loader.loadClass(IndependentModel.Item.class.getName());
            final String value = "{\"name\":\"tea\"}";
            final String entry = "{\"x\":" + value + "}";
            final String group = "{\"x\":[" + value + "]}";
            final String bean = "<bean><items>[" + value + "]</items><entries>" + entry + "</entries><groups>" + group + "</groups><labels>{\"Y\":" + value
                    + "}</labels></bean>";

            for (final Class<?> expected : List.of(item, IndependentModel.Item.class, item)) {
                final XmlDeserConfig config = new XmlDeserConfig().setElementType(expected).setMapValueType(expected);
                final Map<?, ?> map = parser.deserialize("<map>" + entry + "</map>", config, Map.class);
                final ConfiguredSlots copy = parser.deserialize(bean, config, ConfiguredSlots.class);
                for (final Object actual : List.of(map.get("x"), copy.items.orElseThrow().getFirst(), copy.entries.orElseThrow().get("x"),
                        copy.groups.get("x").getFirst(), copy.labels.get(true))) {
                    assertSame(expected, actual.getClass());
                    assertEquals("tea", expected.getField("name").get(actual));
                }
            }
        }
    }

    @Test
    void combiningMetadataAndDeclarationsKeepsBothDefiningLoaders() throws Exception {
        final URL root = IndependentModel.class.getProtectionDomain().getCodeSource().getLocation();
        try (var first = new URLClassLoader(new URL[] { root }, ClassLoader.getPlatformClassLoader());
             var second = new URLClassLoader(new URL[] { root }, ClassLoader.getPlatformClassLoader())) {
            final Class<?> key = first.loadClass(IndependentModel.Item.class.getName());
            final Class<?> value = second.loadClass(key.getName());
            // A single name lookup cannot represent the two different classes in Map<Item, Item>.
            final Type<?> merged = AbstractXmlParser.refineDeclaredSchema(Type.ofMap(Object.class, value), Type.ofMap(key, Object.class));
            assertSame(key, merged.parameterTypes().getFirst().javaType());
            assertSame(value, merged.parameterTypes().getLast().javaType());

            final Type<?> array = AbstractXmlParser.refineDeclaredSchema(Type.of(Object[].class), Type.of(value.arrayType()));
            assertSame(value.arrayType(), array.javaType());
            assertSame(value, array.elementType().javaType());

            final Type<?> nested = AbstractXmlParser.refineDeclaredSchema(Type.of("java.util.Optional<List<Object>>"), Type.ofList(key));
            assertSame(key, nested.elementType().elementType().javaType());
        }
    }

    private static void checkOrder(final Class<?> order, final Class<?> item, final Object copy) throws ReflectiveOperationException {
        assertSame(order, copy.getClass());
        for (final Object element : List.of(((Object[]) order.getField("array").get(copy))[0], ((List<?>) order.getField("items").get(copy)).getFirst(),
                ((List<?>) order.getField("rows").get(copy)).getFirst(), ((Map<?, ?>) order.getField("byKey").get(copy)).get("a"))) {
            assertSame(item, element.getClass());
            assertEquals("tea", item.getField("name").get(element));
            assertEquals("GREEN", ((Enum<?>) item.getField("label").get(element)).name());
        }
    }

    private static void checkSubtype(final ClassLoader loader, final XmlParser parser, final XmlSerConfig settings) throws ReflectiveOperationException {
        final Class<?> gift = loader.loadClass(IndependentModel.Gift.class.getName());
        final Class<?> custom = loader.loadClass(IndependentModel.Custom.class.getName());
        final Object original = gift.getConstructor().newInstance();
        final Object value = Type.of(custom).valueOf("{\"detail\":\"leaf\"}");
        gift.getField("item").set(original, value);
        gift.getField("open").set(original, value);
        final String xml = parser.serialize(original, settings);
        assertTrue(xml.contains(custom.getCanonicalName()), xml);
        final Object copy = parser.deserialize(xml, gift);
        for (final String field : List.of("item", "open")) {
            final Object actual = gift.getField(field).get(copy);
            assertSame(custom, actual.getClass(), xml);
            assertEquals("leaf", custom.getField("detail").get(actual), xml);
        }
    }

    static Stream<Arguments> backends() {
        return XmlWrappedObjectRegressionTest.backends();
    }

    static Stream<XmlParserType> xmlBackends() {
        return XmlWrappedObjectRegressionTest.xmlBackends();
    }

    static Stream<Arguments> wrappedContainerFallbackCases() {
        final Map<String, Object> values = new LinkedHashMap<>();
        values.put("empty List.of", List.of());
        values.put("singleton List.of", List.of("a"));
        values.put("two-element List.of", List.of("a", "b"));
        values.put("three-element List.of", List.of("a", "b", "c"));
        values.put("empty Map.of", Map.of());
        values.put("singleton Map.of", Map.of("a", "b"));
        values.put("two-entry Map.of", Map.of("a", "b", "c", "d"));
        values.put("empty Set.of", Set.of());
        values.put("singleton Set.of", Set.of("a"));
        values.put("two-element Set.of", Set.of("a", "b"));
        values.put("emptyList", Collections.emptyList());
        values.put("emptyMap", Collections.emptyMap());
        values.put("emptySet", Collections.emptySet());
        values.put("singletonList", Collections.singletonList("a"));
        values.put("singletonMap", Collections.singletonMap("a", "b"));
        values.put("singletonSet", Collections.singleton("a"));
        values.put("unmodifiable random-access list", Collections.unmodifiableList(new ArrayList<>(List.of("a", "b"))));
        values.put("unmodifiable sequential list", Collections.unmodifiableList(new LinkedList<>(List.of("a", "b"))));
        values.put("unmodifiable map", Collections.unmodifiableMap(new LinkedHashMap<>(Map.of("a", "b"))));
        values.put("unmodifiable set", Collections.unmodifiableSet(new LinkedHashSet<>(List.of("a", "b"))));
        values.put("unmodifiable sorted map", Collections.unmodifiableSortedMap(new TreeMap<>(Map.of("a", "b"))));
        values.put("unmodifiable sorted set", Collections.unmodifiableSortedSet(new TreeSet<>(List.of("a", "b"))));
        values.put("fixed-size list", java.util.Arrays.asList("a", "b"));

        final List<Arguments> cases = new ArrayList<>();
        for (final XmlParserType backend : XmlParserType.values()) {
            for (final XmlWrappedObjectRegressionTest.Wrapper wrapper : XmlWrappedObjectRegressionTest.Wrapper.values()) {
                values.forEach((name, value) -> cases.add(Arguments.of(backend, wrapper, name, value)));
            }
        }
        return cases.stream();
    }

    private static XmlParser parser(final boolean abacus, final XmlParserType backend) {
        return abacus ? new AbacusXmlParserImpl(backend, null, null, Set.of(IntegerList.class, IdentityIntegerSet.class))
                : new XmlParserImpl(backend, null, null, Set.of(IntegerList.class, IdentityIntegerSet.class));
    }

    public static final class HeldValues {
        public Holder<String> text;
        public Holder<String> literal;
        public Holder<Integer> number;
        public Holder<List<Integer>> items;
        public Holder<Map<String, Integer>> mapping;
        @JsonXmlField(type = "Holder<Base64Encoded>")
        public Holder<byte[]> bytes;
        @JsonXmlField(type = "Holder<BooleanChar>")
        public Holder<Boolean> flag;
        @JsonXmlField(type = "Holder<List<Base64Encoded>>")
        public Holder<List<byte[]>> encoded;
        @JsonXmlField(type = "Holder<Map<BooleanChar, Base64Encoded>>")
        public Holder<Map<Boolean, byte[]>> flags;
        @JsonXmlField(type = "Holder<BooleanChar[]>")
        public Holder<Boolean[]> array;
        public Holder<java.util.Optional<Integer>> optional;
        public Object open;
        @JsonXmlField(type = "List<Base64Encoded>")
        public Object openAlias;
    }

    @ParameterizedTest
    @MethodSource("backends")
    void heldNullsUseTheXmlMarkerAndLiteralNullRemainsText(final boolean abacus, final XmlParserType backend) {
        final XmlParser parser = abacus ? new AbacusXmlParserImpl(backend, null, null, Set.of(HeldValues.class))
                : new XmlParserImpl(backend, null, null, Set.of(HeldValues.class));
        final HeldValues input = new HeldValues();
        input.text = Holder.of(null);
        input.literal = Holder.of("null");
        input.number = Holder.of(null);
        input.items = Holder.of(null);
        input.mapping = Holder.of(null);
        input.bytes = Holder.of(null);
        input.flag = Holder.of(null);
        input.encoded = Holder.of(null);
        input.flags = Holder.of(null);
        input.array = Holder.of(null);
        input.optional = Holder.of(java.util.Optional.empty());
        input.open = Holder.of(null);
        final List<byte[]> encoded = List.of(new byte[] { 1, 2 });

        for (final boolean types : List.of(false, true)) {
            for (final boolean names : List.of(false, true)) {
                input.openAlias = types ? Holder.of(encoded) : java.util.Optional.of(encoded);
                final XmlSerConfig writer = XmlSerConfig.create()
                        .setTagByPropertyName(names)
                        .setWriteTypeInfo(types)
                        .setWriteNullBooleanAsFalse(types)
                        .setWriteNullNumberAsZero(types)
                        .setExclusion(names ? Exclusion.NULL : Exclusion.NONE);
                final String xml = parser.serialize(input, writer);
                assertTrue(xml.contains("isNull=\"true\""), xml);
                final HeldValues output = parser.deserialize(xml, HeldValues.class);

                assertEquals(Holder.of("null"), output.literal, xml);
                assertNull(output.open, xml);
                assertTrue(xml.contains("AQI="), xml);
                assertArrayEquals(encoded.get(0), (byte[]) ((List<?>) output.openAlias).get(0), xml);
                for (final Holder<?> held : java.util.Arrays.asList(output.text, output.number, output.items, output.mapping, output.bytes, output.flag,
                        output.encoded, output.flags, output.array, output.optional)) {
                    assertNotNull(held, xml);
                    assertNull(held.value(), xml);
                }
            }
        }
    }

    @ParameterizedTest
    @MethodSource("backends")
    void heldNullSlotsReadLikeExplicitMarkersWithoutDroppingNeighbours(final boolean abacus, final XmlParserType backend) {
        final XmlParser parser = parser(abacus, backend);
        final Type<Map<String, Holder<Integer>>> mapType = Type.of("Map<String, Holder<Integer>>");
        final Type<List<Holder<Integer>>> listType = Type.of("List<Holder<Integer>>");
        final Type<Holder<Integer>[]> arrayType = Type.of("Holder<Integer>[]");
        final Map<String, Holder<Integer>> values = new LinkedHashMap<>();
        values.put("absent", Holder.of(null));
        values.put("after", Holder.of(7));

        for (final boolean types : List.of(false, true)) {
            final XmlSerConfig writer = XmlSerConfig.create().setWriteTypeInfo(types);
            final String xml = parser.serialize(values, writer);
            final Map<String, Holder<Integer>> result = parser.deserialize(xml, mapType);
            assertTrue(result.containsKey("absent"), xml);
            // The standard StAX map reader uses the type default for a null marker. The other readers preserve null.
            assertEquals(!abacus && backend == XmlParserType.StAX ? Holder.of(null) : null, result.get("absent"), xml);
            assertEquals(Holder.of(7), result.get("after"), xml);

            final List<Holder<Integer>> list = parser.deserialize(parser.serialize(new ArrayList<>(values.values()), writer), listType);
            assertEquals(java.util.Arrays.asList(null, Holder.of(7)), list);
            final Holder<Integer>[] array = parser.deserialize(parser.serialize(values.values().toArray(Holder<?>[]::new), writer), arrayType);
            assertArrayEquals(new Holder<?>[] { null, Holder.of(7) }, array);
        }
    }

    @ParameterizedTest
    @MethodSource("backends")
    void heldParentsKeepTheirSlotAndAreNotSerializedAgain(final boolean abacus, final XmlParserType backend) {
        final XmlParser parser = parser(abacus, backend);
        final Map<String, Object> map = new LinkedHashMap<>();
        map.put("self", Holder.of(map));
        map.put("tail", 7);
        final List<Object> mixed = new ArrayList<>();
        mixed.add(Holder.of(null));
        mixed.add(Holder.of(mixed));
        mixed.add(Map.of("tail", 7)); // Force per-element XML on the standard writer.
        final XmlSerConfig writer = XmlSerConfig.create().setCircularReferenceSupported(true).setWriteTypeInfo(false);

        final String mapXml = parser.serialize(map, writer);
        final Map<String, Integer> result = parser.deserialize(mapXml, Type.of("Map<String, Integer>"));
        assertTrue(result.containsKey("self"), mapXml);
        assertNull(result.get("self"), mapXml);
        assertEquals(7, result.get("tail"), mapXml);

        final String listXml = parser.serialize(mixed, writer);
        final List<Map<String, Integer>> list = parser.deserialize(listXml, Type.of("List<Map<String, Integer>>"));
        assertEquals(java.util.Arrays.asList(null, null, Map.of("tail", 7)), list, listXml);
        assertThrows(ParsingException.class, () -> parser.serialize(map, XmlSerConfig.create().setCircularReferenceSupported(false)));
        final Holder<Object> cycle = Holder.of(null);
        cycle.setValue(cycle);
        assertThrows(ParsingException.class, () -> parser.serialize(Map.of("v", cycle), writer));
        assertThrows(ParsingException.class, () -> parser.serialize(Map.of("v", Holder.of(com.landawn.abacus.util.u.Nullable.of(null))), writer));
    }

    @ParameterizedTest
    @MethodSource("xmlBackends")
    void mapEntityHoldsAnActualNullInsteadOfTheWordNull(final XmlParserType backend) {
        final XmlParser parser = parser(false, backend);
        final MapEntity source = new MapEntity("Sample").set("n", Holder.of(null)).set("tail", "after");
        final String text = parser.serialize(source);
        assertTrue(text.contains("<n isNull=\"true\""), text);
        final MapEntity result = parser.deserialize(text, MapEntity.class);
        assertNull(result.get("n"), text);
        assertEquals("after", result.get("tail"), text);
    }

    @org.junit.jupiter.api.Test
    void abacusMapKeysDistinguishAbsentPayloadsFromTextAndRejectCollisions() {
        final Type<Map<Holder<String>, Integer>> target = Type.of("Map<Holder<String>, Integer>");
        final Map<Holder<String>, Integer> values = new LinkedHashMap<>();
        values.put(Holder.of(null), 1);
        values.put(Holder.of("null"), 2);
        final LinkedHashMap<Object, Integer> collisions = new LinkedHashMap<>();
        collisions.put(null, 1);
        collisions.put(Holder.of(null), 2);

        for (final XmlParserType backend : XmlParserType.values()) {
            final XmlParser parser = parser(true, backend);
            for (final boolean types : List.of(false, true)) {
                final XmlSerConfig writer = XmlSerConfig.create().setWriteTypeInfo(types);
                final String text = parser.serialize(values, writer);
                final Map<Holder<String>, Integer> result = parser.deserialize(text, target);
                assertEquals(2, result.size(), text);
                assertEquals(1, result.get(null), text);
                assertEquals(2, result.get(Holder.of("null")), text);
                assertThrows(ParsingException.class, () -> parser.serialize(collisions, writer));
                assertThrows(ParsingException.class, () -> parser.serialize(collisions.reversed(), writer));

                writer.setIgnoredPropNames(Map.class, Set.of("null"));
                assertEquals(Map.of(Holder.of("null"), 2), parser.deserialize(parser.serialize(values, writer), target));
                writer.setIgnoredPropNames(Map.class, Set.of("Holder[null]"));
                assertEquals(Collections.singletonMap(null, 1), parser.deserialize(parser.serialize(values, writer), target));
            }
        }
    }

    public static class ContainerProperties {
        public Object map;
        public Object e;
        public Map<String, Long> nested;
        public List<int[]> arrays;
    }

    public static class AliasedProperties<T> {
        @JsonXmlField(type = "Map<BooleanChar, Base64Encoded>")
        public Map<Boolean, T> entries;
        @JsonXmlField(type = "List<Map<BooleanChar, Base64Encoded>>")
        public List<Map<Boolean, T>> siblings;
        @JsonXmlField(type = "List<Base64Encoded>")
        public List<T> values;
    }

    public static final class AliasedRoot extends AliasedProperties<byte[]> {
        @JsonXmlField(type = "BooleanChar")
        public boolean enabled;
        @com.landawn.abacus.annotation.Type("Map<BooleanInt, Object>")
        public Map<Boolean, Object> links;
        @JsonXmlField(type = "java.util.Optional<Map<BooleanChar, Base64Encoded>>")
        public java.util.Optional<Map<Boolean, byte[]>> wrapped;
        @JsonXmlField(type = "Holder<Map<BooleanChar, Base64Encoded>>")
        public Holder<Map<Boolean, byte[]>> held;
        @JsonXmlField(type = "Map<BooleanChar, Base64Encoded>[]")
        public Map<Boolean, byte[]>[] array;
        public Map<String, Integer> ordinary;
    }

    private static final class FlagMap<T> extends LinkedHashMap<Boolean, T> {
        private static final long serialVersionUID = 1L;
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    private static AliasedRoot aliasedRoot() {
        final AliasedRoot bean = new AliasedRoot();
        final byte[] bytes = { 1, 2 };
        bean.entries = new FlagMap<>();
        bean.entries.put(true, bytes);
        bean.siblings = List.of(bean.entries, bean.entries);
        bean.values = List.of(bytes);
        bean.enabled = true;
        bean.links = Map.of(true, bean);
        bean.wrapped = java.util.Optional.of(bean.entries);
        bean.held = Holder.of(bean.entries);
        bean.array = new Map[] { bean.entries, bean.entries };
        bean.ordinary = new LinkedHashMap<>(Map.of("ordinaryKey", 7));
        return bean;
    }

    private static void assertAliasedRoot(final AliasedRoot bean, final String text) {
        final byte[] bytes = { 1, 2 };
        assertArrayEquals(bytes, bean.entries.get(true), text);
        assertEquals(2, bean.siblings.size(), text);
        for (final Map<Boolean, byte[]> sibling : bean.siblings) {
            assertArrayEquals(bytes, sibling.get(true), text);
        }
        assertArrayEquals(bytes, bean.values.get(0), text);
        assertTrue(bean.enabled, text);
        assertTrue(bean.links.containsKey(true), text);
        assertNull(bean.links.get(true), text);
        assertArrayEquals(bytes, bean.wrapped.orElseThrow().get(true), text);
        assertArrayEquals(bytes, bean.held.value().get(true), text);
        assertArrayEquals(bytes, bean.array[0].get(true), text);
        assertArrayEquals(bytes, bean.array[1].get(true), text);
        assertEquals(Map.of("ordinaryKey", 7), bean.ordinary, text);
    }

    @org.junit.jupiter.api.Test
    void jsonPreservesDeclaredAliasesWithinSubclassesAndRepeatedSiblings() {
        final JsonParser parser = ParserFactory.createJsonParser();
        final String json = parser.serialize(aliasedRoot(), JsonSerConfig.create().setCircularReferenceSupported(true));
        assertTrue(json.contains("\"Y\""), json);
        assertTrue(json.contains("\"1\""), json);
        assertTrue(json.contains("AQI="), json);
        assertAliasedRoot(parser.deserialize(json, AliasedRoot.class), json);
    }

    @ParameterizedTest
    @MethodSource("backends")
    void xmlAliasesStayInTheDeclaredSchemaAndShareTheEnclosingCyclePath(final boolean abacus, final XmlParserType backend) {
        final XmlParser parser = abacus ? new AbacusXmlParserImpl(backend, null, null, Set.of(AliasedRoot.class))
                : new XmlParserImpl(backend, null, null, Set.of(AliasedRoot.class));
        final AliasedRoot bean = aliasedRoot();

        for (final boolean writeTypes : new boolean[] { false, true }) {
            for (final boolean pretty : new boolean[] { false, true }) {
                for (final boolean named : new boolean[] { false, true }) {
                    final XmlSerConfig writer = XmlSerConfig.create()
                            .setWriteTypeInfo(writeTypes)
                            .setTagByPropertyName(named)
                            .setPrettyFormat(pretty)
                            .setCircularReferenceSupported(true);
                    final String xml = parser.serialize(bean, writer);
                    assertTrue(xml.contains("AQI="), xml);
                    assertFalse(xml.contains("Base64Encoded") || xml.contains("BooleanChar") || xml.contains("BooleanInt"), xml);
                    assertTrue(xml.contains("<map"), xml); // The ordinary unannotated map retains the native XML representation.
                    assertAliasedRoot(parser.deserialize(xml, AliasedRoot.class), xml);
                }
            }
        }
    }

    @ParameterizedTest
    @MethodSource("backends")
    void structuralNamesStillApplyToActualKeysAndProperties(final boolean abacus, final XmlParserType backend) {
        final XmlParser parser = abacus ? new AbacusXmlParserImpl(backend, null, null, Set.of(ContainerProperties.class))
                : new XmlParserImpl(backend, null, null, Set.of(ContainerProperties.class));
        final XmlDeserConfig config = XmlDeserConfig.create().setValueType("map", String.class).setValueType("e", Integer.class);
        final Map<String, Long> source = Map.of("n", 1L, "map", 2L, "e", 3L);
        final Map<String, Object> expected = Map.of("n", 1L, "map", "2", "e", 3);
        final ContainerProperties bean = new ContainerProperties();
        bean.map = 4L;
        bean.e = 5L;
        bean.nested = source;

        for (final boolean writeTypes : new boolean[] { false, true }) {
            final XmlSerConfig writer = XmlSerConfig.create().setWriteTypeInfo(writeTypes).setTagByPropertyName(!writeTypes);
            final String xml = parser.serialize(bean, writer);
            final ContainerProperties actual = parser.deserialize(xml, config, ContainerProperties.class);
            assertEquals("4", actual.map, xml);
            assertEquals(5, actual.e, xml);
            assertEquals(expected, actual.nested, xml);

            final String list = parser.serialize(List.of(source), writer);
            assertEquals(List.of(expected), parser.deserialize(list, config, Type.of("List<Map<String, Long>>")), list);

            final List<?> open = parser.deserialize(list, config, Type.of("List<Object>"));
            final Map<?, ?> openMap = assertInstanceOf(Map.class, open.get(0), list);
            assertEquals("2", openMap.get("map"), list);
            assertEquals(3, openMap.get("e"), list);

            final String map = parser.serialize(Map.of("v", java.util.Optional.of(source)), writer);
            assertEquals(Map.of("v", java.util.Optional.of(expected)),
                    parser.deserialize(map, config, Type.of("Map<String, java.util.Optional<Map<String, Long>>>")), map);
        }

        final String compact = "<list>[{\"n\":1,\"map\":2,\"e\":3}]</list>";
        assertEquals(List.of(expected), parser.deserialize(compact, config, Type.of("List<Map<String, Long>>")));
        assertEquals(List.of(7L), parser.deserialize("<list><e>7</e></list>", config, Type.of("List<Long>")));
    }

    @ParameterizedTest
    @MethodSource("backends")
    void namedContainerTypesOnlySupplyMissingSchemas(final boolean abacus, final XmlParserType backend) {
        final XmlParser parser = parser(abacus, backend);
        final XmlDeserConfig config = XmlDeserConfig.create()
                .setValueType("map", Type.of("TreeMap<String, Integer>"))
                .setValueType("list", Type.of("Set<Integer>"))
                .setValueType("set", Type.of("List<Integer>"))
                .setValueType("collection", String.class)
                .setValueType("array", String.class);

        final String maps = parser.serialize(List.of(Map.of("n", 1L)));
        final List<?> typed = parser.deserialize(maps, config, Type.of("List<HashMap<String, Long>>"));
        assertEquals(Map.of("n", 1L), assertInstanceOf(HashMap.class, typed.get(0)), maps);
        final List<?> open = parser.deserialize(maps, config, Type.of("List<Object>"));
        assertEquals(Map.of("n", 1), assertInstanceOf(TreeMap.class, open.get(0)), maps);

        final String lists = parser.serialize(List.of(List.of(2L, 2L, 1L)));
        assertEquals(List.of(List.of(2L, 2L, 1L)), parser.deserialize(lists, config, Type.of("List<ArrayList<Long>>")), lists);
        final String sets = parser.serialize(List.of(Set.of(1L, 2L)));
        assertEquals(List.of(Set.of(1L, 2L)), parser.deserialize(sets, config, Type.of("List<Set<Long>>")), sets);
        final String collection = abacus ? "<list><e><collection>[1]</collection></e></list>" : "<list><collection>[1]</collection></list>";
        assertEquals(List.of(List.of(1L)), parser.deserialize(collection, config, Type.of("List<List<Long>>")), collection);
        final String array = abacus ? "<list><e><array>[1]</array></e></list>" : "<list><array>[1]</array></list>";
        final List<Long[]> arrays = parser.deserialize(array, config, Type.of("List<Long[]>"));
        assertArrayEquals(new Long[] { 1L }, arrays.get(0), array);
    }

    @ParameterizedTest
    @MethodSource("xmlBackends")
    void scalarWrappersPreservePrimitiveArrays(final XmlParserType backend) {
        final XmlParser parser = parser(false, backend);
        for (final Object array : List.of(new boolean[] { true, false }, new byte[] { 1, 2 }, new short[] { 1, 2 }, new int[] { 1, 2 }, new long[] { 1, 2 },
                new float[] { 1, 2 }, new double[] { 1, 2 }, new char[] { 'a', 'b' }, new Integer[] { 1, 2 })) {
            final String type = array.getClass().getSimpleName();
            final String content = array instanceof char[] ? "[\"a\",\"b\"]" : array instanceof boolean[] ? "[true,false]" : "[1,2]";
            final String list = "<list><e type=\"" + type + "\">" + content + "</e></list>";
            final List<?> values = parser.deserialize(list, Type.of("List<" + type + ">"));
            assertEquals(array.getClass(), values.get(0).getClass(), list);
            assertArrayEquals(new Object[] { array }, values.toArray(), list);
            final String wrapper = "<list><e>" + content + "</e></list>";
            final List<java.util.Optional<?>> wrapped = parser.deserialize(wrapper, Type.of("List<java.util.Optional<" + type + ">>"));
            assertArrayEquals(new Object[] { array }, new Object[] { wrapped.get(0).orElseThrow() }, type);
        }

        final ContainerProperties bean = parser.deserialize("<bean><arrays><e>[1,2]</e><e>[]</e></arrays></bean>", ContainerProperties.class);
        assertArrayEquals(new int[] { 1, 2 }, bean.arrays.get(0));
        assertArrayEquals(new int[0], bean.arrays.get(1));
        final int[][] matrix = parser.deserialize("<array><e>[3,4]</e></array>", int[][].class);
        assertArrayEquals(new int[][] { { 3, 4 } }, matrix);
    }

    // Runtime implementation metadata must remain a hint when the reader cannot construct that implementation.
    @ParameterizedTest(name = "{0}, {1}, {2}")
    @MethodSource("wrappedContainerFallbackCases")
    void wrappedObjectRetainsMutableContainerFallback(final XmlParserType backend, final XmlWrappedObjectRegressionTest.Wrapper wrapper,
            final String description, final Object value) {
        final XmlParser parser = parser(true, backend);
        final Map<String, Object> source = new LinkedHashMap<>();
        source.put("k", wrapper.wrap(value));
        source.put("tail", wrapper.wrap("end"));
        final Type<Map<String, Object>> target = Type.of("LinkedHashMap<String, " + wrapper.typeName + "<Object>>");

        for (final boolean typeInfo : new boolean[] { false, true }) {
            final String xml = parser.serialize(source, XmlSerConfig.create().setWriteTypeInfo(typeInfo));
            final Map<String, Object> actual = parser.deserialize(xml, target);
            final Object held = wrapper.unwrap(actual.get("k"));
            if (value instanceof Map<?, ?> expected) {
                assertEquals(expected, assertInstanceOf(Map.class, held, xml), xml);
            } else {
                assertEquals(new ArrayList<>((Collection<?>) value), new ArrayList<>(assertInstanceOf(Collection.class, held, xml)), xml);
                // Approved metadata preserves the collection kind even when its immutable implementation
                // cannot be constructed. Without metadata the XML sequence retains its list fallback.
                if (typeInfo && value instanceof Set<?>) {
                    assertInstanceOf(LinkedHashSet.class, held, xml);
                } else {
                    assertInstanceOf(ArrayList.class, held, xml);
                }
                @SuppressWarnings("unchecked")
                final Collection<Object> mutable = (Collection<Object>) held;
                final Object marker = new Object();
                mutable.add(marker);
                mutable.remove(marker);
            }
            assertEquals(wrapper.wrap("end"), actual.get("tail"), xml);
        }
    }

    // Payload metadata may choose a compatible implementation, but its String argument cannot replace Integer.
    @ParameterizedTest
    @MethodSource("xmlBackends")
    void wrapperRetainsDeclaredArgumentsForTextAndElementForms(final XmlParserType backend) {
        final XmlParser parser = parser(false, backend);
        for (final XmlWrappedObjectRegressionTest.Wrapper wrapper : XmlWrappedObjectRegressionTest.Wrapper.values()) {
            final Type<Map<String, Object>> target = Type.of("Map<String, " + wrapper.typeName + "<List<Integer>>>");
            for (final String content : List.of("[1,2]", "<e>1</e><e>2</e>")) {
                final String xml = "<map><k type=\"LinkedList&lt;String&gt;\">" + content + "</k></map>";
                final Map<String, Object> actual = parser.deserialize(xml, target);
                final List<?> held = (List<?>) wrapper.unwrap(actual.get("k"));
                assertEquals(List.of(1, 2), held, xml);
                assertInstanceOf(LinkedList.class, held, xml);

                final XmlDeserConfig configured = XmlDeserConfig.create().setValueType("k", target.parameterTypes().get(1));
                final Map<?, ?> configuredResult = parser.deserialize(xml, configured, Map.class);
                assertEquals(wrapper.wrap(List.of(1, 2)), configuredResult.get("k"), xml);
                assertThrows(ParsingException.class, () -> parser.deserialize(xml.replace("String", "not.approved.Type"), target));
            }
        }
    }

    @ParameterizedTest
    @MethodSource("xmlBackends")
    void wrapperRetainsDeeperArgumentsAndMapImplementation(final XmlParserType backend) {
        final XmlParser parser = parser(false, backend);
        final String listXml = "<map><k type=\"LinkedList&lt;Map&lt;String, String&gt;&gt;\">[{\"x\":\"1\"}]</k></map>";
        final Map<String, java.util.Optional<List<Map<String, Integer>>>> listResult = parser.deserialize(listXml,
                Type.of("Map<String, java.util.Optional<List<Map<String, Integer>>>>"));
        assertEquals(List.of(Map.of("x", 1)), listResult.get("k").orElseThrow(), listXml);
        assertInstanceOf(LinkedList.class, listResult.get("k").orElseThrow(), listXml);

        final String mapXml = "<map><k type=\"TreeMap&lt;String, String&gt;\">{\"x\":\"1\"}</k></map>";
        final Map<String, java.util.Optional<Map<String, Integer>>> mapResult = parser.deserialize(mapXml,
                Type.of("Map<String, java.util.Optional<Map<String, Integer>>>"));
        assertEquals(Map.of("x", 1), mapResult.get("k").orElseThrow(), mapXml);
        assertInstanceOf(java.util.TreeMap.class, mapResult.get("k").orElseThrow(), mapXml);
    }

    // A JSON-text body must populate the same implementation that element-by-element reading would construct.
    @ParameterizedTest
    @MethodSource("backends")
    void textCollectionKeepsRuntimeClassAndElementSchema(final boolean abacus, final XmlParserType backend) {
        final XmlParser parser = parser(abacus, backend);
        for (final String body : List.of("[3,1,3]", "[]")) {
            final String xml = "<list type=\"LinkedList&lt;Object&gt;\">" + body + "</list>";
            final List<?> actual = parser.deserialize(xml, Type.of("List<Integer>"));
            assertEquals(body.equals("[]") ? List.of() : List.of(3, 1, 3), actual, xml);
            assertInstanceOf(LinkedList.class, actual, xml);
        }

        final LinkedList<Integer> source = new LinkedList<>(List.of(3, 1, 3));
        final String written = parser.serialize(source, XmlSerConfig.create().setWriteTypeInfo(true));
        final List<?> roundTrip = parser.deserialize(written, Type.of("List<Integer>"));
        assertEquals(source, roundTrip, written);
        assertInstanceOf(LinkedList.class, roundTrip, written);

        final String nested = "<list type=\"LinkedList&lt;Object&gt;\">[{\"x\":\"1\"}]</list>";
        final List<?> nestedResult = parser.deserialize(nested, Type.of("List<Map<String, Integer>>"));
        assertEquals(List.of(Map.of("x", 1)), nestedResult, nested);
        assertInstanceOf(LinkedList.class, nestedResult, nested);
    }

    @ParameterizedTest
    @MethodSource("backends")
    void textCollectionKeepsSortingAndDuplicateRemoval(final boolean abacus, final XmlParserType backend) {
        final XmlParser parser = parser(abacus, backend);
        final String xml = "<set type=\"TreeSet&lt;Object&gt;\">[3,1,3,2]</set>";
        final Collection<?> actual = parser.deserialize(xml, Type.of("Collection<Integer>"));
        assertInstanceOf(TreeSet.class, actual, xml);
        assertEquals(List.of(1, 2, 3), new ArrayList<>(actual), xml);
    }

    // This implementation has no type variables: the declared List<Integer> schema cannot be appended to its name.
    @ParameterizedTest
    @MethodSource("backends")
    void textCollectionSupportsFixedArgumentSubclass(final boolean abacus, final XmlParserType backend) {
        final XmlParser parser = parser(abacus, backend);
        final String xml = "<list type=\"" + IntegerList.class.getCanonicalName() + "\">[3,1,3]</list>";
        final List<?> actual = parser.deserialize(xml, Type.of("List<Integer>"));
        assertEquals(List.of(3, 1, 3), actual, xml);
        assertInstanceOf(IntegerList.class, actual, xml);
    }

    // Decoding through HashSet before copying would collapse these distinct, equal Integer instances.
    @ParameterizedTest
    @MethodSource("backends")
    void textCollectionUsesRuntimeMembershipWhileParsing(final boolean abacus, final XmlParserType backend) {
        final XmlParser parser = parser(abacus, backend);
        final String xml = "<set type=\"" + IdentityIntegerSet.class.getCanonicalName() + "\">[1000,1000]</set>";
        final Set<?> actual = parser.deserialize(xml, Type.of("Set<Integer>"));
        assertInstanceOf(IdentityIntegerSet.class, actual, xml);
        assertEquals(2, actual.size(), xml);
        actual.forEach(value -> assertEquals(1000, value));
    }

    @ParameterizedTest
    @MethodSource("xmlBackends")
    void wrappedCollectionUsesRuntimeMembershipWhileParsing(final XmlParserType backend) {
        final XmlParser parser = parser(false, backend);
        for (final String content : List.of("[1000,1000]", "<e>1000</e><e>1000</e>")) {
            final String xml = "<map><k type=\"" + IdentityIntegerSet.class.getCanonicalName() + "\">" + content + "</k></map>";
            final Map<String, java.util.Optional<Set<Integer>>> actual = parser.deserialize(xml, Type.of("Map<String, java.util.Optional<Set<Integer>>>"));
            final Set<Integer> held = actual.get("k").orElseThrow();
            assertInstanceOf(IdentityIntegerSet.class, held, xml);
            assertEquals(2, held.size(), xml);
        }
    }

    @ParameterizedTest
    @MethodSource("xmlBackends")
    void wrappedMapUsesRuntimeMembershipWhileParsing(final XmlParserType backend) {
        final XmlParser parser = parser(false, backend);
        for (final String content : List.of("{\"1000\":1,\"1000\":2}", "<map><property name=\"1000\">1</property><property name=\"1000\">2</property></map>")) {
            final String xml = "<map><k type=\"IdentityHashMap&lt;Integer,Integer&gt;\">" + content + "</k></map>";
            final Map<String, java.util.Optional<Map<Integer, Integer>>> actual = parser.deserialize(xml,
                    Type.of("Map<String, java.util.Optional<Map<Integer, Integer>>>"));
            final Map<Integer, Integer> held = actual.get("k").orElseThrow();
            assertInstanceOf(IdentityHashMap.class, held, xml);
            assertEquals(2, held.size(), xml);
            assertEquals(Set.of(1, 2), Set.copyOf(held.values()), xml);
        }
    }

    @ParameterizedTest
    @MethodSource("backends")
    void incompatibleAndUnapprovedCollectionMetadataKeepExistingRules(final boolean abacus, final XmlParserType backend) {
        final XmlParser parser = parser(abacus, backend);
        final String xml = "<list type=\"TreeSet&lt;Object&gt;\">[3,1,3]</list>";
        final List<?> actual = parser.deserialize(xml, Type.of("List<Integer>"));
        assertEquals(List.of(3, 1, 3), actual, xml);
        assertThrows(ParsingException.class, () -> parser.deserialize(xml.replace("TreeSet", "not.approved.Type"), Type.of("List<Integer>")));
    }

    public static class IntegerList extends LinkedList<Integer> {
        private static final long serialVersionUID = 1L;
    }

    public static class IdentityIntegerSet extends AbstractSet<Integer> {
        private final Set<Integer> values = Collections.newSetFromMap(new IdentityHashMap<>());

        @Override
        public Iterator<Integer> iterator() {
            return values.iterator();
        }

        @Override
        public int size() {
            return values.size();
        }

        @Override
        public boolean add(final Integer value) {
            return values.add(value);
        }
    }

    // ---- deep review 2026-10-27 G140 begin ----

    // JDK containers outside the public API with a no-argument constructor that reflection reaches only with
    // --add-opens java.base/java.util, which this suite passes. Metadata naming them must take the readers' fallback
    // in every JVM instead of producing the immutable instance (or a second instance of a JDK singleton).
    static Stream<Arguments> nonPublicJdkContainerCases() {
        final Map<String, Object> values = new LinkedHashMap<>();
        values.put("emptyList", Collections.emptyList());
        values.put("emptySet", Collections.emptySet());
        values.put("emptyMap", Collections.emptyMap());
        values.put("emptySortedSet", Collections.emptySortedSet());
        values.put("emptyNavigableSet", Collections.emptyNavigableSet());
        values.put("emptySortedMap", Collections.emptySortedMap());
        values.put("emptyNavigableMap", Collections.emptyNavigableMap());

        return backends().flatMap(
                backend -> values.entrySet().stream().map(entry -> Arguments.of(backend.get()[0], backend.get()[1], entry.getKey(), entry.getValue())));
    }

    public static class NonPublicJdkContainerBean {
        private Object obj;
        private Collection<Object> coll;
        private List<Object> list;
        private Set<Object> set;
        private Map<String, Object> map;

        public Object getObj() {
            return obj;
        }

        public void setObj(final Object obj) {
            this.obj = obj;
        }

        public Collection<Object> getColl() {
            return coll;
        }

        public void setColl(final Collection<Object> coll) {
            this.coll = coll;
        }

        public List<Object> getList() {
            return list;
        }

        public void setList(final List<Object> list) {
            this.list = list;
        }

        public Set<Object> getSet() {
            return set;
        }

        public void setSet(final Set<Object> set) {
            this.set = set;
        }

        public Map<String, Object> getMap() {
            return map;
        }

        public void setMap(final Map<String, Object> map) {
            this.map = map;
        }
    }

    private static XmlParser nonPublicJdkContainerParser(final boolean abacus, final XmlParserType backend) {
        final Set<Class<?>> approved = Set.of(NonPublicJdkContainerBean.class);
        return abacus ? new AbacusXmlParserImpl(backend, null, null, approved) : new XmlParserImpl(backend, null, null, approved);
    }

    // The reader's own fallback: a mutable public container with the same content, never the JDK class the metadata names.
    @SuppressWarnings("unchecked")
    private static void assertMutableFallback(final Object expected, final Object actual, final String xml) {
        assertNotNull(actual, xml);
        assertTrue(Modifier.isPublic(actual.getClass().getModifiers()), () -> actual.getClass().getName() + " read from " + xml);
        if (expected instanceof Map<?, ?> expectedMap) {
            final Map<Object, Object> map = assertInstanceOf(Map.class, actual, xml);
            assertEquals(expectedMap, map, xml);
            map.put("marker", "v");
            map.remove("marker");
        } else {
            final Collection<Object> collection = assertInstanceOf(Collection.class, actual, xml);
            assertEquals(new ArrayList<>((Collection<?>) expected), new ArrayList<>(collection), xml);
            collection.add("marker");
            collection.remove("marker");
        }
    }

    // The writer records the runtime class: the root, an Object map value and every bean property must read it into the
    // fallback, as when java.util is not opened (r108 returned the Collections$Empty* instance under --add-opens).
    @ParameterizedTest(name = "{0}, {1}, {2}")
    @MethodSource("nonPublicJdkContainerCases")
    @SuppressWarnings("unchecked")
    void nonPublicJdkContainerMetadataTakesTheFallbackRegardlessOfAddOpens(final boolean abacus, final XmlParserType backend, final String description,
            final Object value) {
        final XmlParser parser = nonPublicJdkContainerParser(abacus, backend);
        final XmlSerConfig withTypes = XmlSerConfig.create().setWriteTypeInfo(true);
        final Class<?> declared = value instanceof Map ? Map.class : value instanceof Set ? Set.class : List.class;

        final String rootXml = parser.serialize(value, withTypes);
        assertTrue(rootXml.contains(value.getClass().getCanonicalName()), rootXml);
        assertMutableFallback(value, parser.deserialize(rootXml, declared), rootXml);
        assertMutableFallback(value, parser.deserialize(rootXml, Object.class), rootXml);

        final Map<String, Object> source = new LinkedHashMap<>();
        source.put("k", value);
        source.put("tail", "end");
        final String entryXml = parser.serialize(source, withTypes);
        final Map<String, Object> entry = parser.deserialize(entryXml, Type.of("LinkedHashMap<String, Object>"));
        assertMutableFallback(value, entry.get("k"), entryXml);
        assertEquals("end", entry.get("tail"), entryXml);

        final NonPublicJdkContainerBean bean = new NonPublicJdkContainerBean();
        bean.setObj(value);
        if (value instanceof Map) {
            bean.setMap((Map<String, Object>) value);
        } else {
            bean.setColl((Collection<Object>) value);
            if (value instanceof List) {
                bean.setList((List<Object>) value);
            } else {
                bean.setSet((Set<Object>) value);
            }
        }
        final String beanXml = parser.serialize(bean, withTypes);
        final NonPublicJdkContainerBean back = parser.deserialize(beanXml, NonPublicJdkContainerBean.class);
        assertMutableFallback(value, back.getObj(), beanXml);
        if (value instanceof Map) {
            assertMutableFallback(value, back.getMap(), beanXml);
        } else {
            assertMutableFallback(value, back.getColl(), beanXml);
            assertMutableFallback(value, value instanceof List ? back.getList() : back.getSet(), beanXml);
        }
    }

    // Metadata naming such a class for a non-empty value: under --add-opens r108 constructed the immutable instance and
    // failed with UnsupportedOperationException at the first element; the fallback reads the content.
    @ParameterizedTest
    @MethodSource("backends")
    void nonPublicJdkContainerMetadataWithContentIsReadIntoTheFallback(final boolean abacus, final XmlParserType backend) {
        final XmlParser parser = nonPublicJdkContainerParser(abacus, backend);
        for (final String body : List.of("[\"a\",\"b\"]", "<e>a</e><e>b</e>")) {
            final String listXml = "<list type=\"java.util.Collections$EmptyList\">" + body + "</list>";
            assertEquals(List.of("a", "b"), assertInstanceOf(ArrayList.class, parser.deserialize(listXml, List.class), listXml), listXml);
            assertEquals(List.of("a", "b"), assertInstanceOf(ArrayList.class, parser.deserialize(listXml, Object.class), listXml), listXml);

            final String setXml = "<list type=\"java.util.Collections.EmptySet\">" + body + "</list>";
            assertEquals(Set.of("a", "b"), assertInstanceOf(HashSet.class, parser.deserialize(setXml, Set.class), setXml), setXml);
            assertEquals(Set.of("a", "b"), assertInstanceOf(LinkedHashSet.class, parser.deserialize(setXml, Object.class), setXml), setXml);
        }

        final String mapXml = "<map type=\"java.util.Collections$EmptyMap\">{\"a\":\"b\"}</map>";
        assertEquals(Map.of("a", "b"), assertInstanceOf(HashMap.class, parser.deserialize(mapXml, Map.class), mapXml), mapXml);
        assertEquals(Map.of("a", "b"), assertInstanceOf(LinkedHashMap.class, parser.deserialize(mapXml, Object.class), mapXml), mapXml);
    }

    // Non-public JDK implementations use the declared fallback. A missing fallback still reports why
    // the named class was not constructed. Public JDK, Abacus and application containers keep their class.
    @org.junit.jupiter.api.Test
    void sharedConstructionHelpersNeverConstructNonPublicJdkContainers() {
        for (final Object value : List.of(Collections.emptyList(), Collections.emptySet(), Collections.emptyMap(), Collections.emptyNavigableSet(),
                Collections.emptyNavigableMap(), new HashMap<>().keySet(), new HashMap<>().values())) {
            final Class<?> cls = value.getClass();
            final Class<?> declared = value instanceof Map ? Map.class : value instanceof Set ? Set.class : Collection.class;
            assertSame(declared, AbstractParser.getConcreteClass(cls, declared), cls.getName());
            assertSame(Object.class, AbstractParser.getConcreteClass(cls, Object.class), cls.getName());
            final Object created = AbstractParser.newPropInstance(declared, cls);
            assertTrue(Modifier.isPublic(created.getClass().getModifiers()), created.getClass().getName());
            final ParsingException missing = assertThrows(ParsingException.class, () -> AbstractParser.newPropInstance(null, cls), cls.getName());
            assertTrue(assertInstanceOf(IllegalArgumentException.class, missing.getCause()).getMessage().contains(cls.getName()));
        }

        for (final Class<?> cls : List.of(ArrayList.class, LinkedList.class, HashSet.class, LinkedHashSet.class, TreeSet.class, java.util.ArrayDeque.class,
                java.util.Vector.class, HashMap.class, LinkedHashMap.class, TreeMap.class, IdentityHashMap.class, java.util.concurrent.ConcurrentHashMap.class,
                java.util.concurrent.CopyOnWriteArrayList.class, IntegerList.class, IdentityIntegerSet.class)) {
            final Class<?> declared = Map.class.isAssignableFrom(cls) ? Map.class : Collection.class;
            assertSame(cls, AbstractParser.getConcreteClass(cls, declared), cls.getName());
            assertSame(cls, AbstractParser.newPropInstance(declared, cls).getClass(), cls.getName());
        }
    }

    @org.junit.jupiter.api.Test
    void routineJdkMetadataFallbackDoesNotAllocateAnExceptionPerItem() {
        final var bean = java.lang.management.ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(bean instanceof com.sun.management.ThreadMXBean);
        final var allocations = (com.sun.management.ThreadMXBean) bean;
        org.junit.jupiter.api.Assumptions.assumeTrue(allocations.isThreadAllocatedMemorySupported() && allocations.isThreadAllocatedMemoryEnabled());

        final Class<?> metadata = List.of(1).getClass();
        final Object[] results = new Object[128];
        for (int i = 0; i < results.length; i++) {
            results[i] = AbstractParser.newPropInstance(List.class, metadata);
        }

        final long before = allocations.getCurrentThreadAllocatedBytes();
        for (int i = 0; i < results.length; i++) {
            results[i] = AbstractParser.newPropInstance(List.class, metadata);
        }
        final long bytesPerList = (allocations.getCurrentThreadAllocatedBytes() - before) / results.length;

        for (final Object result : results) {
            assertInstanceOf(ArrayList.class, result);
        }
        // Leave room for the list and VM variation. Even with logging off, the old exception cost over 800 bytes.
        assertTrue(bytesPerList < 256, () -> "Allocated " + bytesPerList + " bytes per metadata fallback");
    }

    private static class PrivateApplicationList extends ArrayList<Object> {
        private static final long serialVersionUID = 1L;
    }

    @org.junit.jupiter.api.Test
    void nonPublicJdkContainerClassIsDecidedByModuleAndVisibilityNotByJvmFlags() {
        for (final Object value : List.of(Collections.emptyList(), Collections.emptySet(), Collections.emptyMap(), Collections.emptySortedSet(),
                Collections.emptyNavigableMap(), Collections.singletonList(1), Collections.singleton(1), Collections.singletonMap(1, 1),
                Collections.unmodifiableList(new ArrayList<>()), Collections.unmodifiableMap(new HashMap<>()), Collections.synchronizedList(new ArrayList<>()),
                Collections.checkedSet(new HashSet<>(), Object.class), Collections.nCopies(1, 1), List.of(), List.of(1), Set.of(1), Map.of(),
                java.util.Arrays.asList(1), new HashMap<>().keySet(), new HashMap<>().values(), new TreeMap<>().keySet())) {
            assertTrue(AbstractParser.isNonPublicJdkContainerClass(value.getClass()), value.getClass().getName());
        }

        for (final Class<?> cls : List.of(ArrayList.class, LinkedList.class, HashSet.class, LinkedHashSet.class, TreeSet.class, java.util.ArrayDeque.class,
                HashMap.class, LinkedHashMap.class, TreeMap.class, IdentityHashMap.class, java.util.Properties.class,
                java.util.concurrent.ConcurrentHashMap.class, java.util.concurrent.ConcurrentHashMap.newKeySet().getClass(),
                java.util.concurrent.CopyOnWriteArrayList.class, com.landawn.abacus.util.ImmutableList.of(1).getClass(), IntegerList.class,
                IdentityIntegerSet.class, PrivateApplicationList.class, new ArrayList<Object>() {
                    private static final long serialVersionUID = 1L;
                }.getClass(), List.class, java.util.AbstractList.class, String.class, Collections.class)) {
            assertFalse(AbstractParser.isNonPublicJdkContainerClass(cls), cls.getName());
        }
    }

    // ---- deep review 2026-10-27 G140 end ----
}

// Pure JDK model so a second defining loader can share the library without loading the test framework.
final class IndependentModel {
    public enum Label {
        GREEN
    }

    public static class Item {
        public String name;
        public Label label;
    }

    public static final class Custom extends Item {
        public String detail;
    }

    public static final class Gift {
        public Item item;
        public Object open;
    }

    public static final class Rows extends ArrayList<Item> {
        private static final long serialVersionUID = 1;
    }

    public static final class ByKey extends LinkedHashMap<String, Item> {
        private static final long serialVersionUID = 1;
    }

    public static final class Order {
        public Item[] array;
        public List<Item> items;
        public Rows rows;
        public ByKey byKey;
    }
}
