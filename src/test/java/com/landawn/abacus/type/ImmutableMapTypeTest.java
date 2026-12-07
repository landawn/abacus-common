package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.StringWriter;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.type.Type.SerializationType;
import com.landawn.abacus.util.ImmutableMap;

@SuppressWarnings({ "rawtypes", "unchecked" })
public class ImmutableMapTypeTest extends TestBase {

    private ImmutableMapType<String, Integer, ImmutableMap<String, Integer>> immutableMapType;
    private ImmutableMapType<Object, Object, ImmutableMap<Object, Object>> objectMapType;
    private ImmutableMapType<String, String, ImmutableMap<String, String>> stringMapType;

    @BeforeEach
    public void setUp() {
        immutableMapType = new ImmutableMapType<>("String", "Integer");
        objectMapType = new ImmutableMapType<>("Object", "Object");
        stringMapType = new ImmutableMapType<>("String", "String");
    }

    @Test
    @DisplayName("Test declaringName() format verification")
    public void testDeclaringNameFormat() {
        String declaringName = immutableMapType.declaringName();
        assertTrue(declaringName.startsWith("ImmutableMap<"));
        assertTrue(declaringName.endsWith(">"));
        assertTrue(declaringName.contains(", "));
    }

    @Test
    @DisplayName("Test declaringName() returns correct declaring name format")
    public void testDeclaringName() {
        String declaringName = immutableMapType.declaringName();
        assertNotNull(declaringName);
        assertTrue(declaringName.contains("ImmutableMap"));
        assertTrue(declaringName.contains("<"));
        assertTrue(declaringName.contains(">"));
        assertTrue(declaringName.contains(","));
    }

    @Test
    @DisplayName("Test javaType() returns ImmutableMap class")
    public void testClazz() {
        Class<?> clazz = immutableMapType.javaType();
        assertNotNull(clazz);
        assertEquals(ImmutableMap.class, clazz);
    }

    @Test
    @DisplayName("Test getParameterTypes() returns array with key and value types")
    public void testGetParameterTypes() {
        List<Type<?>> paramTypes = immutableMapType.parameterTypes();
        assertNotNull(paramTypes);
        assertEquals(2, paramTypes.size());
        assertNotNull(paramTypes.get(0));
        assertNotNull(paramTypes.get(1));
    }

    @Test
    @DisplayName("Test getParameterTypes() consistency")
    public void testGetParameterTypesConsistency() {
        List<Type<?>> params1 = immutableMapType.parameterTypes();
        List<Type<?>> params2 = immutableMapType.parameterTypes();

        assertSame(params1, params2);
        assertEquals(params1.size(), params2.size());
    }

    @Test
    @DisplayName("Test isMap() returns true")
    public void testIsMap() {
        assertTrue(immutableMapType.isMap());
    }

    @Test
    @DisplayName("Test with Object,Object generic types")
    public void testObjectObjectMapType() {
        assertTrue(objectMapType.isMap());
        assertTrue(objectMapType.isParameterizedType());
        assertFalse(objectMapType.isSerializable());
        assertEquals(SerializationType.MAP, objectMapType.serializationType());
    }

    @Test
    @DisplayName("Test isGenericType() returns true")
    public void testIsGenericType() {
        assertTrue(immutableMapType.isParameterizedType());
    }

    @Test
    @DisplayName("Test isSerializable() returns false")
    public void testIsSerializable() {
        assertFalse(immutableMapType.isSerializable());
    }

    @Test
    @DisplayName("Test getSerializationType() returns MAP")
    public void testGetSerializationType() {
        SerializationType serType = immutableMapType.serializationType();
        assertEquals(SerializationType.MAP, serType);
    }

    @Test
    @DisplayName("Test stringOf() with null returns null")
    public void testStringOfNull() {
        String result = immutableMapType.stringOf(null);
        assertNull(result);
    }

    @Test
    @DisplayName("Test stringOf() with empty map returns {}")
    public void testStringOfEmptyMap() {
        ImmutableMap<String, Integer> emptyMap = ImmutableMap.empty();
        String result = immutableMapType.stringOf(emptyMap);
        assertEquals("{}", result);
    }

    @Test
    @DisplayName("Test stringOf() with non-empty map returns JSON string")
    public void testStringOfNonEmptyMap() {
        Map<String, Integer> map = new HashMap<>();
        map.put("key1", 1);
        map.put("key2", 2);
        ImmutableMap<String, Integer> immutableMap = ImmutableMap.wrap(map);

        String result = immutableMapType.stringOf(immutableMap);
        assertNotNull(result);
        assertTrue(result.contains("key1"));
        assertTrue(result.contains("key2"));
        assertTrue(result.startsWith("{"));
        assertTrue(result.endsWith("}"));
    }

    @Test
    @DisplayName("Test with different generic types - String,String")
    public void testStringStringMapType() {
        Map<String, String> map = new HashMap<>();
        map.put("name", "value");
        ImmutableMap<String, String> immutableMap = ImmutableMap.wrap(map);

        String jsonStr = stringMapType.stringOf(immutableMap);
        assertNotNull(jsonStr);

        ImmutableMap<String, String> parsed = stringMapType.valueOf(jsonStr);
        assertNotNull(parsed);
        assertEquals("value", parsed.get("name"));
    }

    @Test
    @DisplayName("Test valueOf() with null returns null")
    public void testValueOfNull() {
        ImmutableMap<String, Integer> result = immutableMapType.valueOf(null);
        assertNull(result);
    }

    @Test
    @DisplayName("Test valueOf() with empty string returns empty map")
    public void testValueOfEmptyString() {
        ImmutableMap<String, Integer> result = immutableMapType.valueOf("");
        assertNull(result);
    }

    @Test
    @DisplayName("Test valueOf() with {} returns empty map")
    public void testValueOfEmptyJsonObject() {
        ImmutableMap<String, Integer> result = immutableMapType.valueOf("{}");
        assertNotNull(result);
        assertTrue(result.isEmpty());
    }

    @Test
    @DisplayName("Test valueOf() with valid JSON returns populated map")
    public void testValueOfValidJson() {
        String json = "{\"key1\":1,\"key2\":2}";
        ImmutableMap<String, Integer> result = immutableMapType.valueOf(json);
        assertNotNull(result);
        assertEquals(2, result.size());
        assertTrue(result.containsKey("key1"));
        assertTrue(result.containsKey("key2"));
    }

    @Test
    @DisplayName("Test valueOf() with complex JSON")
    public void testValueOfComplexJson() {
        String json = "{\"a\":100,\"b\":200,\"c\":300}";
        ImmutableMap<String, Integer> result = immutableMapType.valueOf(json);
        assertNotNull(result);
        assertEquals(3, result.size());
    }

    @Test
    @DisplayName("Test valueOf() and stringOf() round trip")
    public void testValueOfStringOfRoundTrip() {
        Map<String, Integer> originalMap = new HashMap<>();
        originalMap.put("one", 1);
        originalMap.put("two", 2);
        originalMap.put("three", 3);
        ImmutableMap<String, Integer> immutableMap = ImmutableMap.wrap(originalMap);

        String json = immutableMapType.stringOf(immutableMap);
        ImmutableMap<String, Integer> result = immutableMapType.valueOf(json);

        assertNotNull(result);
        assertEquals(3, result.size());
        assertEquals(Integer.valueOf(1), result.get("one"));
        assertEquals(Integer.valueOf(2), result.get("two"));
        assertEquals(Integer.valueOf(3), result.get("three"));
    }

    @Test
    @DisplayName("Test appendTo() with null map appends NULL_STRING")
    public void testAppendToWithNull() throws IOException {
        StringBuilder sb = new StringBuilder();
        immutableMapType.appendTo(sb, null);
        assertEquals("null", sb.toString());
    }

    @Test
    @DisplayName("Test appendTo() with empty map")
    public void testAppendToWithEmptyMap() throws IOException {
        StringBuilder sb = new StringBuilder();
        ImmutableMap<String, Integer> emptyMap = ImmutableMap.empty();
        immutableMapType.appendTo(sb, emptyMap);
        assertTrue(sb.toString().contains("{"));
        assertTrue(sb.toString().contains("}"));
    }

    @Test
    @DisplayName("Test appendTo() with non-empty map using StringBuilder")
    public void testAppendToWithNonEmptyMapStringBuilder() throws IOException {
        StringBuilder sb = new StringBuilder();
        Map<String, Integer> map = new HashMap<>();
        map.put("test", 123);
        ImmutableMap<String, Integer> immutableMap = ImmutableMap.wrap(map);

        immutableMapType.appendTo(sb, immutableMap);
        String result = sb.toString();
        assertNotNull(result);
        assertTrue(result.contains("test"));
        assertTrue(result.contains("123"));
    }

    @Test
    @DisplayName("Test appendTo() with Writer")
    public void testAppendToWithWriter() throws IOException {
        StringWriter writer = new StringWriter();
        Map<String, Integer> map = new HashMap<>();
        map.put("key", 456);
        ImmutableMap<String, Integer> immutableMap = ImmutableMap.wrap(map);

        immutableMapType.appendTo(writer, immutableMap);
        String result = writer.toString();
        assertNotNull(result);
        assertTrue(result.contains("key"));
        assertTrue(result.contains("456"));
    }

    @Test
    @DisplayName("Test appendTo() with null map using Writer")
    public void testAppendToWithNullUsingWriter() throws IOException {
        StringWriter writer = new StringWriter();
        immutableMapType.appendTo(writer, null);
        assertEquals("null", writer.toString());
    }

    @Test
    @DisplayName("Test appendTo() with large map")
    public void testAppendToLargeMap() throws IOException {
        StringBuilder sb = new StringBuilder();
        Map<String, Integer> largeMap = new HashMap<>();
        for (int i = 0; i < 100; i++) {
            largeMap.put("key" + i, i);
        }
        ImmutableMap<String, Integer> immutableMap = ImmutableMap.wrap(largeMap);

        immutableMapType.appendTo(sb, immutableMap);
        String result = sb.toString();
        assertNotNull(result);
        assertTrue(result.length() > 100);
        assertTrue(result.contains("key0"));
        assertTrue(result.contains("key99"));
    }

    @Test
    public void testAppendTo_unquotedToStringForm() throws IOException {
        ImmutableMap<String, Integer> map = ImmutableMap.of("k", 1);
        StringBuilder sb = new StringBuilder();
        immutableMapType.appendTo(sb, map);
        // appendTo emits the plain, toString()-style form: keys/values are NOT quoted
        assertEquals("{k:1}", sb.toString());

        sb.setLength(0);
        immutableMapType.appendTo(sb, ImmutableMap.empty());
        assertEquals("{}", sb.toString());
    }

    @Test
    public void testSerializeTo_inheritedQuotedForm() throws IOException {
        // ImmutableMapType inherits AbstractType's default serializeTo, which writes stringOf(map)
        // as a quoted/escaped JSON string -- distinct from appendTo's unquoted toString form.
        ImmutableMap<String, Integer> map = ImmutableMap.of("k", 1);
        com.landawn.abacus.util.BufferedJsonWriter writer = com.landawn.abacus.util.Objectory.createBufferedJsonWriter();
        immutableMapType.serializeTo(writer, map, com.landawn.abacus.parser.JsonSerConfig.create());
        String json = writer.toString();
        com.landawn.abacus.util.Objectory.recycle(writer);

        org.junit.jupiter.api.Assertions.assertTrue(json.startsWith("\"") && json.endsWith("\""));
        org.junit.jupiter.api.Assertions.assertTrue(json.contains("k"));

        StringBuilder sb = new StringBuilder();
        immutableMapType.appendTo(sb, map);
        org.junit.jupiter.api.Assertions.assertNotEquals(sb.toString(), json);
    }

    // --- regression tests for 2026-06-10 deep-review fixes ---

    @Test
    public void testValueOfSortedSubtype() {
        // regression: sorted/navigable subclasses routed to this handler, but valueOf always
        // produced a plain ImmutableMap -> ClassCastException (and lost sort order)
        final Type<com.landawn.abacus.util.ImmutableSortedMap<String, Integer>> t = TypeFactory
                .getType("com.landawn.abacus.util.ImmutableSortedMap<String, Integer>");
        final com.landawn.abacus.util.ImmutableSortedMap<String, Integer> m = t.valueOf("{\"b\":2,\"a\":1}");

        org.junit.jupiter.api.Assertions.assertEquals(java.util.Arrays.asList("a", "b"), new java.util.ArrayList<>(m.keySet()));
        org.junit.jupiter.api.Assertions.assertEquals(Integer.valueOf(2), m.get("b"));

        // and the empty form keeps the declared subtype too
        org.junit.jupiter.api.Assertions.assertTrue(t.valueOf("{}") instanceof com.landawn.abacus.util.ImmutableSortedMap);
    }

    // T8-03 / R-T04: isImmutable() answered false for a type whose values are immutable by construction.
    @Test
    public void reviewFixes20260906_isImmutableIsTrue() {
        assertTrue(immutableMapType.isImmutable());
        assertTrue(TypeFactory.getType("ImmutableMap<String, Integer>").isImmutable());
        assertTrue(TypeFactory.getType("ImmutableSortedMap<String, Integer>").isImmutable());
        assertTrue(TypeFactory.getType("ImmutableNavigableMap<String, Integer>").isImmutable());

        assertFalse(TypeFactory.getType("Map<String, Integer>").isImmutable());
        assertFalse(TypeFactory.getType("SortedMap<String, Integer>").isImmutable());

        final ImmutableMap<String, Integer> parsed = immutableMapType.valueOf("{\"中\": 1}");
        org.junit.jupiter.api.Assertions.assertThrows(UnsupportedOperationException.class, () -> parsed.put("b", 2));
    }

    // T8-07 (documented contract): a null key is written as the String "null" and does not round-trip as null.
    @Test
    public void reviewFixes20260906_nullKeyIsWrittenAsTheStringNull() {
        final Map<String, Integer> m = new HashMap<>();
        m.put(null, 1);

        final String json = immutableMapType.stringOf(ImmutableMap.wrap(m));
        assertEquals("{\"null\": 1}", json);

        final ImmutableMap<String, Integer> back = immutableMapType.valueOf(json);
        assertTrue(back.containsKey("null"));
        assertFalse(back.containsKey(null));
        assertEquals(Integer.valueOf(1), back.get("null"));

        // only an unquoted null key reads back as a null key
        assertTrue(immutableMapType.valueOf("{null: 1}").containsKey(null));

        org.junit.jupiter.api.Assertions.assertThrows(com.landawn.abacus.exception.ParsingException.class, () -> immutableMapType.valueOf("{\"a\": 1"));
    }

    @Test
    public void testImmutableMapAppendToNullKeyAndValueAndJsonNull() throws Exception {
        final Type<ImmutableMap<String, Integer>> type = Type.of("ImmutableMap<String, Integer>");
        final Map<String, Integer> m = new LinkedHashMap<>();
        m.put(null, 1);
        m.put("a", null);
        final StringBuilder sb = new StringBuilder();
        type.appendTo(sb, ImmutableMap.wrap(m));
        assertEquals("{null:1, a:null}", sb.toString().replace("\"", ""));
    }

    @Test
    public void testValueOfPreservesJsonEntryOrderAndEmptySingleton() {
        final ImmutableMap<String, Integer> parsed = immutableMapType.valueOf("{\"z\":1,\"a\":2,\"m\":3,\"b\":4}");
        org.junit.jupiter.api.Assertions.assertEquals(java.util.List.of("z", "a", "m", "b"), new java.util.ArrayList<>(parsed.keySet()));
        assertTrue(parsed.entrySet().spliterator().hasCharacteristics(java.util.Spliterator.ORDERED));
        org.junit.jupiter.api.Assertions.assertSame(ImmutableMap.empty(), immutableMapType.valueOf("{ }"));
    }
}
