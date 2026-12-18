package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.AbstractMap.SimpleImmutableEntry;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.annotation.JsonXmlField;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.ImmutableMap;
import com.landawn.abacus.util.IntFunctions;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.Suppliers;
import com.landawn.abacus.util.TypeReference;

import lombok.Data;

@SuppressWarnings({ "rawtypes", "unchecked" })
public class MapTypeTest extends TestBase {

    private MapType<String, Integer, Map<String, Integer>> mapType;
    private CharacterWriter characterWriter;

    @BeforeEach
    public void setUp() {
        mapType = (MapType<String, Integer, Map<String, Integer>>) createType("Map<String, Integer>");
        characterWriter = createCharacterWriter();
    }

    @Data
    public static class TestModel {

        public boolean a = true;
        public Test2 test2 = new Test2();

        @Data
        static class Test2 {
            public boolean b = true;
        }
    }

    @Test
    public void testDeclaringName() {
        String declaringName = mapType.declaringName();
        Assertions.assertNotNull(declaringName);
        Assertions.assertTrue(declaringName.contains("Map"));
    }

    @Test
    public void testClazz() {
        Class<Map<String, Integer>> clazz = mapType.javaType();
        Assertions.assertNotNull(clazz);
    }

    @Test
    public void testGetParameterTypes() {
        List<Type<?>> paramTypes = mapType.parameterTypes();
        Assertions.assertNotNull(paramTypes);
        assertEquals(2, paramTypes.size());
    }

    @Test
    public void declaredKeyAndValueAliasesSurviveNestedMapsAndLists() {
        final byte[] bytes = { 1, 2 };
        final Map<Boolean, byte[]> element = Map.of(true, bytes);

        for (final String name : List.of("Map", "ImmutableMap")) {
            final Type<Map<Boolean, List<Map<Boolean, byte[]>>>> nested = Type.of(name + "<BooleanInt, List<Map<BooleanChar, Base64Encoded>>>");
            final Map<Boolean, List<Map<Boolean, byte[]>>> map = Map.of(true, List.of(element, element));
            final String text = nested.stringOf(name.equals("Map") ? map : ImmutableMap.copyOf(map));
            assertEquals("{\"1\": [{\"Y\": \"AQI=\"}, {\"Y\": \"AQI=\"}]}", text);
            final List<Map<Boolean, byte[]>> restored = nested.valueOf(text).get(true);
            assertArrayEquals(bytes, restored.get(0).get(true));
            assertArrayEquals(bytes, restored.get(1).get(true));

            final Type<Map<byte[], Boolean>> keyType = Type.of(name + "<Base64Encoded, BooleanChar>");
            final String keyText = keyType.stringOf(name.equals("Map") ? Map.of(bytes, false) : ImmutableMap.of(bytes, false));
            assertEquals("{\"AQI=\": \"N\"}", keyText);
            assertArrayEquals(bytes, keyType.valueOf(keyText).keySet().iterator().next());
        }

        final Type<List<Map<Boolean, byte[]>>> list = Type.of("List<Map<BooleanChar, Base64Encoded>>");
        assertArrayEquals(bytes, list.valueOf(list.stringOf(List.of(element))).getFirst().get(true));

        final Type<Map<String, Map.Entry<Boolean, byte[]>>> entries = Type.of("Map<String, Map.Entry<BooleanChar, Base64Encoded>>");
        final String nestedEntry = entries.stringOf(Map.of("entry", new SimpleImmutableEntry<>(true, bytes)));
        assertEquals("{\"entry\": {\"Y\":\"AQI=\"}}", nestedEntry);
        assertArrayEquals(bytes, entries.valueOf(nestedEntry).get("entry").getValue());
    }

    public static class BaseValue {
        public int x = 1;
    }

    public static final class ExtendedValue extends BaseValue {
        public int y = 2;
    }

    private interface Code {
        String value();
    }

    private record TextCode(String value) implements Code {
    }

    public static final class RecursiveDocument {
        @JsonXmlField(type = "XML<Map<String, Base64Encoded>>")
        public Map<String, Object> payload;
    }

    @Test
    public void embeddedDocumentRejectsAReferenceToItsOwnRootBeforeRetraversal() {
        for (final String format : List.of("JSON", "XML")) {
            final RecursiveDocument bean = new RecursiveDocument();
            final int[] visits = { 0 };
            bean.payload = new LinkedHashMap<>() {
                @Override
                public Set<Map.Entry<String, Object>> entrySet() {
                    if (++visits[0] > 1) {
                        throw new AssertionError("entered the same document twice");
                    }
                    return super.entrySet();
                }
            };
            final Type<Map<String, Object>> type = Type.of(format + "<Map<String, Base64Encoded>>");
            bean.payload.put("back", bean);
            assertThrows(ParsingException.class, () -> type.stringOf(bean.payload));
            assertEquals(1, visits[0]);

            visits[0] = 0;
            bean.payload.clear();
            bean.payload.put("bytes", new byte[] { 1, 2 });
            assertArrayEquals(new byte[] { 1, 2 }, (byte[]) type.valueOf(type.stringOf(bean.payload)).get("bytes"));
        }
    }

    @Test
    public void registeredInterfaceHandlerAppliesToCompatibleImplementationsAndUpperBounds() {
        TypeFactory.registerType("MapTypeTestCode", Code.class, code -> "@" + code.value(), text -> new TextCode(text.substring(1)));
        final Map<String, Code> codes = Map.of("k", new TextCode("text"));
        for (final String alias : List.of("MapTypeTestCode", "? extends MapTypeTestCode")) {
            final Type<Map<String, Code>> named = Type.of("Map<String, " + alias + ">");
            final String text = named.stringOf(codes);
            assertEquals("{\"k\": \"@text\"}", text);
            assertEquals(codes, named.valueOf(text));
            assertEquals("{\"k\": \"raw\"}", ((Type) named).stringOf(Map.of("k", "raw")));
        }
    }

    @Test
    public void embeddedDocumentsRespectDeclaredHandlersForRootAndNestedValues() {
        final byte[] bytes = { 0, -128, -10 };
        final Map<String, byte[]> payload = Map.of("key", bytes);
        for (final String format : List.of("JSON", "XML")) {
            final String name = format + "<Map<String, Base64Encoded>>";
            final Type<Map<String, byte[]>> document = Type.of(name);
            final String text = document.stringOf(payload);
            assertTrue(text.contains("AID2"), text);
            assertArrayEquals(bytes, document.valueOf(text).get("key"));

            final Type<Map<String, Map<String, byte[]>>> outer = Type.of("Map<String, " + name + ">");
            final String json = outer.stringOf(Map.of("document", payload));
            assertEquals(Utils.Json.PARSER.serialize(Map.of("document", text)), json);
            assertArrayEquals(bytes, outer.valueOf(json).get("document").get("key"));
        }
    }

    @Test
    public void openSlotsRawInputsAndBeanSubclassesRetainRuntimeWriters() {
        final Map<String, BaseValue> values = Map.of("k", new ExtendedValue());
        final String expected = Utils.Json.PARSER.serialize(values);
        assertTrue(expected.contains("\"y\": 2"));
        for (final String slot : List.of("Object", BaseValue.class.getName())) {
            assertEquals(expected, Type.of("Map<String, " + slot + ">").stringOf(values));
            assertEquals(expected, Type.of("Map.Entry<String, " + slot + ">").stringOf(values.entrySet().iterator().next()));
        }

        final Map<String, Object> raw = Map.of("raw", List.of(new byte[] { 1, 2 }, "text", 3));
        final String mixed = "{\"raw\": [\"AQI=\", \"text\", 3]}";
        assertEquals(mixed, Type.of("Map<BooleanChar, List<Base64Encoded>>").stringOf(raw));
        assertEquals(mixed, Type.of("Map.Entry<BooleanChar, List<Base64Encoded>>").stringOf(raw.entrySet().iterator().next()));
        assertEquals("{\"raw\": [[1, 2], \"text\", 3]}", Utils.Json.PARSER.serialize(raw));
    }

    @Test
    public void typedContainersShareCycleTrackingAndRecoverAfterFailure() throws IOException {
        final String name = "Map<String, List<Map<BooleanChar, Base64Encoded>>>";
        final Type<Object> type = Type.of(name);
        final Map<String, Object> source = new LinkedHashMap<>();
        source.put("items", List.of(source));
        assertThrows(ParsingException.class, () -> type.stringOf(source));

        final Type<Object> entry = Type.of("Map.Entry<String, " + name + ">");
        final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();
        try {
            entry.serializeTo(writer, Map.entry("k", source), JsonSerConfig.create().setCircularReferenceSupported(true));
            assertEquals("{\"k\":{\"items\": [null]}}", writer.toString());
        } finally {
            Objectory.recycle(writer);
        }

        source.put("items", List.of(Map.of(true, new byte[] { 1, 2 })));
        assertEquals("{\"items\": [{\"Y\": \"AQI=\"}]}", type.stringOf(source));
    }

    @Test
    public void testSpringMultiValueMapExposesListAsMapValueType() {
        final Type<LinkedMultiValueMap<String, Integer>> type = createType(new TypeReference<LinkedMultiValueMap<String, Integer>>() {
        });

        // MultiValueMap<K, V> is a Map<K, List<V>>. parameterTypes() describes the MAP view, and
        // JsonParserImpl reads parameterTypes().get(1) to type map-valued bean properties, so the
        // value type must be List<Integer> -- reporting Integer here makes such properties
        // deserialize into raw HashMaps instead of the declared element type.
        assertEquals(String.class, type.parameterTypes().get(0).javaType());
        assertEquals(List.class, type.parameterTypes().get(1).javaType());
        assertEquals("List<Integer>", type.parameterTypes().get(1).name());

        final LinkedMultiValueMap<String, Integer> result = type.valueOf("{\"a\":[1,2]}");
        assertEquals(List.of(1, 2), result.get("a"));
    }

    @Test
    public void testSpringMultiValueMapInterfaceUsesConcreteImplementation() {
        final Type<MultiValueMap<String, Integer>> type = createType(new TypeReference<MultiValueMap<String, Integer>>() {
        });

        final MultiValueMap<String, Integer> populated = type.valueOf("{\"a\":[1,2]}");
        final MultiValueMap<String, Integer> empty = type.valueOf("{}");

        assertEquals(LinkedMultiValueMap.class, populated.getClass());
        assertEquals(List.of(1, 2), populated.get("a"));
        assertEquals(LinkedMultiValueMap.class, empty.getClass());
        assertTrue(empty.isEmpty());
    }

    @Test
    public void springInterfacePreservesDeclaredListElements() {
        final Type<MultiValueMap<Long, BigDecimal>> amounts = new TypeReference<MultiValueMap<Long, BigDecimal>>() {
        }.type();
        final BigDecimal value = new BigDecimal("1.2500");
        final MultiValueMap<Long, BigDecimal> result = amounts.valueOf("{\"7\":[1.2500]}");
        assertEquals(Map.of(7L, List.of(value)), result);
        assertEquals(result, amounts.valueOf(amounts.stringOf(result)));

        final Type<LinkedMultiValueMap<String, byte[]>> encoded = Type.of(LinkedMultiValueMap.class.getName() + "<String, Base64Encoded>");
        final LinkedMultiValueMap<String, byte[]> files = encoded.valueOf("{\"file\":[\"AQI=\"]}");
        assertArrayEquals(new byte[] { 1, 2 }, files.getFirst("file"));
        assertEquals("{\"file\": [\"AQI=\"]}", encoded.stringOf(files));
    }

    @Test
    public void optionalMapFactoriesUseTheInterfaceLoaderAndKeepRegistrationsAvailable() throws Exception {
        // Isolate registrations from the application's Spring classes and other tests.
        final URL spring = MultiValueMap.class.getProtectionDomain().getCodeSource().getLocation();
        try (URLClassLoader loader = new URLClassLoader(new URL[] { spring }, ClassLoader.getPlatformClassLoader())) {
            final Class<Map> contract = (Class<Map>) loader.loadClass(MultiValueMap.class.getName()).asSubclass(Map.class);
            final Class<? extends Map> implementation = loader.loadClass(LinkedMultiValueMap.class.getName()).asSubclass(Map.class);
            assertNotSame(MultiValueMap.class, contract);
            assertSame(implementation, N.newMap(contract).getClass());
            assertSame(implementation, N.newMap(contract, 2).getClass());

            final Type<Map> handler = new MapType(contract, "String", "BigDecimal");
            assertSame(implementation, handler.valueOf("{}").getClass());
            final Map unsized = implementation.getConstructor().newInstance();
            final Map sized = implementation.getConstructor().newInstance();
            assertTrue(Suppliers.registerForMap(contract, () -> unsized));
            assertTrue(IntFunctions.registerForMap(contract, size -> {
                assertEquals(7, size);
                return sized;
            }));
            assertSame(sized, N.newMap(contract, 7));
            assertSame(unsized, handler.valueOf("{\"tea\":[1.2500]}"));
            assertEquals(List.of(new BigDecimal("1.2500")), unsized.get("tea"));
        }
    }

    @Test
    public void missingOptionalMapImplementationKeepsTheUsualAbstractMapFailure() throws Exception {
        final URL spring = MultiValueMap.class.getProtectionDomain().getCodeSource().getLocation();
        try (URLClassLoader loader = new URLClassLoader(new URL[] { spring }, ClassLoader.getPlatformClassLoader()) {
            @Override
            protected Class<?> findClass(final String name) throws ClassNotFoundException {
                if (name.equals(LinkedMultiValueMap.class.getName())) {
                    throw new ClassNotFoundException(name);
                }
                return super.findClass(name);
            }
        }) {
            final Class<? extends Map> contract = loader.loadClass(MultiValueMap.class.getName()).asSubclass(Map.class);
            assertThrows(IllegalArgumentException.class, () -> N.newMap(contract));
            assertThrows(IllegalArgumentException.class, () -> N.newMap(contract, 2));
        }
    }

    @Test
    public void testIsMap() {
        boolean isMap = mapType.isMap();
        Assertions.assertTrue(isMap);
    }

    @Test
    public void testIsGenericType() {
        boolean isGeneric = mapType.isParameterizedType();
        Assertions.assertTrue(isGeneric);
    }

    @Test
    public void testIsSerializable() {
        boolean isSerializable = mapType.isSerializable();
        Assertions.assertFalse(isSerializable);
    }

    @Test
    public void testGetSerializationType() {
        Type.SerializationType serType = mapType.serializationType();
        assertEquals(Type.SerializationType.MAP, serType);
    }

    @Test
    public void testStringOfNull() {
        String result = mapType.stringOf(null);
        Assertions.assertNull(result);
    }

    @Test
    public void testStringOfEmptyMap() {
        Map<String, Integer> emptyMap = new HashMap<>();
        String result = mapType.stringOf(emptyMap);
        assertEquals("{}", result);
    }

    @Test
    public void testStringOfNonEmptyMap() {
        Map<String, Integer> map = new HashMap<>();
        map.put("key1", 1);
        map.put("key2", 2);
        String result = mapType.stringOf(map);
        Assertions.assertNotNull(result);
        Assertions.assertTrue(result.contains("key1"));
        Assertions.assertTrue(result.contains("key2"));
    }

    @Test
    public void testValueOfNull() {
        Map<String, Integer> result = mapType.valueOf(null);
        Assertions.assertNull(result);
    }

    @Test
    public void testValueOfEmptyString() {
        Map<String, Integer> result = mapType.valueOf("");
        Assertions.assertNull(result);
    }

    @Test
    public void testValueOfEmptyObject() {
        Map<String, Integer> result = mapType.valueOf("{}");
        Assertions.assertNotNull(result);
        Assertions.assertTrue(result.isEmpty());
    }

    @Test
    public void testValueOfValidJson() {
        Map<String, Integer> result = mapType.valueOf("{\"key1\":1,\"key2\":2}");
        Assertions.assertNotNull(result);
        assertEquals(2, result.size());
        assertEquals(1, result.get("key1"));
        assertEquals(2, result.get("key2"));
        assertThrows(ParsingException.class, () -> mapType.valueOf("{invalid json}"));

        final String json = "{ \"test2\":{  }}";

        N.println(N.fromJson(json, TestModel.class));

        String str = "[, [\"123\", \"345\"]]";

        String[][] twoArray2 = N.fromJson(str, String[][].class);

        assertTrue(N.deepEquals(new String[][] { null, { "123", "345" } }, twoArray2));

    }

    @Test
    public void testAppendToWithNull() throws IOException {
        StringWriter writer = new StringWriter();
        mapType.appendTo(writer, null);
        assertEquals("null", writer.toString());
    }

    @Test
    public void testAppendToWithNonNull() throws IOException {
        StringWriter writer = new StringWriter();
        Map<String, Integer> map = new HashMap<>();
        map.put("key", 123);
        mapType.appendTo(writer, map);
        String result = writer.toString();
        Assertions.assertNotNull(result);
        Assertions.assertTrue(result.contains("key"));
        Assertions.assertTrue(result.contains("123"));
    }

    @Test
    public void testAppendToWithStringBuilder() throws IOException {
        StringBuilder sb = new StringBuilder();
        Map<String, Integer> map = new HashMap<>();
        map.put("key", 123);
        mapType.appendTo(sb, map);
        String result = sb.toString();
        Assertions.assertNotNull(result);
        Assertions.assertTrue(result.contains("key"));
        Assertions.assertTrue(result.contains("123"));
    }

    @Test
    public void testAppendTo_unquotedToStringForm() throws IOException {
        Map<String, Integer> map = new HashMap<>();
        map.put("k", 1);
        StringBuilder sb = new StringBuilder();
        mapType.appendTo(sb, map);
        // appendTo emits the plain, toString()-style form: keys/values are NOT quoted
        assertEquals("{k:1}", sb.toString());

        sb.setLength(0);
        mapType.appendTo(sb, new HashMap<>());
        assertEquals("{}", sb.toString());
    }

    @Test
    public void testSerializeTo_inheritedQuotedForm() throws IOException {
        // MapType does not override serializeTo; it inherits AbstractType's default, which writes
        // stringOf(map) as a quoted/escaped JSON string -- distinct from appendTo's unquoted toString form.
        Map<String, Integer> map = new HashMap<>();
        map.put("k", 1);
        com.landawn.abacus.util.BufferedJsonWriter writer = com.landawn.abacus.util.Objectory.createBufferedJsonWriter();
        mapType.serializeTo(writer, map, com.landawn.abacus.parser.JsonSerConfig.create());
        String json = writer.toString();
        com.landawn.abacus.util.Objectory.recycle(writer);

        org.junit.jupiter.api.Assertions.assertTrue(json.startsWith("\"") && json.endsWith("\""));
        org.junit.jupiter.api.Assertions.assertTrue(json.contains("k"));

        StringBuilder sb = new StringBuilder();
        mapType.appendTo(sb, map);
        org.junit.jupiter.api.Assertions.assertNotEquals(sb.toString(), json);
    }

    // T8-07 (documented contract): a null key is written as the String "null"; it reads back as that String for a
    // String key type and fails for a numeric key type.
    @Test
    public void reviewFixes20260906_nullKeyIsWrittenAsTheStringNull() {
        final Map<String, Integer> m = new HashMap<>();
        m.put(null, 1);

        final String json = mapType.stringOf(m);
        assertEquals("{\"null\": 1}", json);

        final Map<String, Integer> back = mapType.valueOf(json);
        assertTrue(back.containsKey("null"));
        Assertions.assertFalse(back.containsKey(null));
        assertEquals(Integer.valueOf(1), back.get("null"));

        // only an unquoted null key reads back as a null key
        assertTrue(mapType.valueOf("{null: 1}").containsKey(null));

        final MapType<Integer, Integer, Map<Integer, Integer>> intKeyType = (MapType<Integer, Integer, Map<Integer, Integer>>) createType(
                "Map<Integer, Integer>");
        final Map<Integer, Integer> mi = new HashMap<>();
        mi.put(null, 1);
        assertEquals("{\"null\": 1}", intKeyType.stringOf(mi));
        assertThrows(NumberFormatException.class, () -> intKeyType.valueOf(intKeyType.stringOf(mi)));
    }

    // T8-12 / T8-14 (documented failure modes of valueOf)
    @Test
    public void reviewFixes20260906_valueOfDocumentedFailureModes() {
        assertThrows(ParsingException.class, () -> mapType.valueOf("{\"a\": 1"));
        // P2-12: a structural mismatch is reported as ParsingException (it used to escape as a raw ClassCastException).
        assertThrows(ParsingException.class, () -> mapType.valueOf("[]"));
        Assertions.assertNull(mapType.valueOf("   "));
        assertTrue(mapType.valueOf("{}").isEmpty());
    }

    // ---- bug review 2026-10-02 G114 begin ----

    // G114-04: valueOf("{}") short-cut to N.newMap(EnumMap.class), which returns a HashMap (EnumMap has no no-arg
    // constructor), while every other text gives an EnumMap; the JSON empty-source / readNullToEmpty paths and
    // N.convert reach the same shortcut.
    @Test
    public void testValueOf_emptyObjectEnumMapIsEnumMap() {
        final Type<java.util.EnumMap<java.time.DayOfWeek, Integer>> type = Type.of("java.util.EnumMap<java.time.DayOfWeek, Integer>");

        final Map<java.time.DayOfWeek, Integer> empty = type.valueOf("{}");
        assertEquals(java.util.EnumMap.class, empty.getClass());
        assertTrue(empty.isEmpty());
        assertEquals(java.util.EnumMap.class, type.valueOf(" {}").getClass());

        assertEquals(java.util.EnumMap.class, N.fromJson("", type).getClass());
        assertEquals(java.util.EnumMap.class, N.convert("{}", type).getClass());
        final List<java.util.EnumMap<java.time.DayOfWeek, Integer>> list = N.fromJson("[null]",
                com.landawn.abacus.parser.JsonDeserConfig.create().setReadNullToEmpty(true),
                Type.<List<java.util.EnumMap<java.time.DayOfWeek, Integer>>> of("List<java.util.EnumMap<java.time.DayOfWeek, Integer>>"));
        assertEquals(java.util.EnumMap.class, list.get(0).getClass());

        // other map classes keep the shortcut
        assertEquals(HashMap.class, Type.of("HashMap<String, Integer>").valueOf("{}").getClass());
        assertEquals(java.util.LinkedHashMap.class, Type.of("LinkedHashMap<String, Integer>").valueOf("{}").getClass());
    }

    // ---- bug review 2026-10-02 G114 end ----

    @Test
    public void testMapAppendToNullKeyAndValue() throws Exception {
        final Type<Map<String, Integer>> type = Type.of("Map<String, Integer>");
        final Map<String, Integer> m = new LinkedHashMap<>();
        m.put(null, 1);
        m.put("a", null);
        final StringBuilder sb = new StringBuilder();
        type.appendTo(sb, m);
        assertEquals("{null:1, a:null}", sb.toString().replace("\"", ""));
    }
}
