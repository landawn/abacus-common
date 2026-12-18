package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.BiConsumer;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.annotation.JsonXmlField;
import com.landawn.abacus.type.Type;

public class JsonDeserConfigTest extends TestBase {

    private JsonDeserConfig config;

    @BeforeEach
    public void setUp() {
        config = new JsonDeserConfig();
    }

    // isIgnoreNullOrEmpty
    @Test
    public void testIsIgnoreNullOrEmpty() {
        Assertions.assertFalse(config.isIgnoreNullOrEmpty());
    }

    // setIgnoreNullOrEmpty
    @Test
    public void testIgnoreNullOrEmpty() {
        Assertions.assertFalse(config.isIgnoreNullOrEmpty());

        JsonDeserConfig result = config.setIgnoreNullOrEmpty(true);
        Assertions.assertSame(config, result);
        Assertions.assertTrue(config.isIgnoreNullOrEmpty());

        config.setIgnoreNullOrEmpty(false);
        Assertions.assertFalse(config.isIgnoreNullOrEmpty());
    }

    // copy
    @Test
    public void testCopy() {
        config.setIgnoreNullOrEmpty(true);
        config.setReadNullToEmpty(true);
        config.setMapInstanceType(java.util.LinkedHashMap.class);

        JsonDeserConfig copy = config.copy();
        assertNotNull(copy);
        assertNotSame(config, copy);
        assertTrue(copy.isIgnoreNullOrEmpty());
        assertTrue(copy.isReadNullToEmpty());
        assertEquals(java.util.LinkedHashMap.class, copy.getMapInstanceType());
    }

    // isReadNullToEmpty
    @Test
    public void testIsReadNullToEmpty() {
        Assertions.assertFalse(config.isReadNullToEmpty());
    }

    public record TextSlots(CharSequence text, List<CharSequence> items, CharSequence[] array, Map<String, CharSequence> values, Object open) {
    }

    @Test
    void charSequenceSlotsReadStringsForScalarTokensAndHonorNullSettings() {
        final JsonParser parser = ParserFactory.createJsonParser();
        final String source = "{\"text\":null,\"items\":[true,null,2],\"array\":[false,null,3],\"values\":{\"k\":null,\"n\":5},\"open\":6}";

        for (final boolean asEmpty : new boolean[] { false, true }) {
            final JsonDeserConfig cfg = JsonDeserConfig.create().setReadNullToEmpty(asEmpty);
            final String expectedNull = asEmpty ? "" : null;
            for (final TextSlots slots : List.of(parser.deserialize(source, cfg, TextSlots.class),
                    parser.deserialize(new StringReader(source), cfg, TextSlots.class))) {
                assertEquals(expectedNull, slots.text());
                assertEquals(Arrays.asList("true", expectedNull, "2"), slots.items());
                Assertions.assertArrayEquals(new CharSequence[] { "false", expectedNull, "3" }, slots.array());
                assertTrue(slots.values().containsKey("k"));
                assertEquals(expectedNull, slots.values().get("k"));
                assertEquals("5", slots.values().get("n"));
                assertEquals(6, slots.open());
            }
        }
    }

    @Test
    void textInterfaceDoesNotReplaceExplicitHandlersOrUntypedElements() {
        final JsonParser parser = ParserFactory.createJsonParser();
        final JsonDeserConfig cfg = JsonDeserConfig.create().setReadNullToEmpty(true);
        final String source = "[1,null,true]";
        assertEquals(Arrays.asList(1, null, true), parser.deserialize(source, cfg, List.class));
        assertEquals(List.of("1", "", "true"), parser.deserialize(source, cfg, Type.of("List<CharSequence>")));
        assertEquals(List.of("1", "", "true"), parser.deserialize(source, cfg.copy().setElementType(CharSequence.class), List.class));

        final List<CharSequence> explicit = parser.deserialize("[\"text\"]", cfg.setElementType(StringBuilder.class), Type.of("List<CharSequence>"));
        Assertions.assertInstanceOf(StringBuilder.class, explicit.getFirst());
        Assertions.assertNull(parser.deserialize(new StringReader(""), cfg, CharSequence.class));
    }

    public record RawText(@JsonXmlField(isJsonRawValue = true) CharSequence property) {
    }

    @Test
    void structuredTextSlotsCaptureJsonInsteadOfStoringUntypedContainers() {
        final JsonParser parser = ParserFactory.createJsonParser();
        final JsonDeserConfig cfg = JsonDeserConfig.create().setValueType("k", CharSequence.class);
        final Map<?, ?> values = parser.deserialize("{\"k\":[1,true],\"other\":[2]}", cfg, Map.class);
        assertEquals("[1, true]", values.get("k"));
        assertEquals(List.of(2), values.get("other"));

        final List<java.util.Optional<CharSequence>> optionals = parser.deserialize("[{\"n\":1.00},[2]]", Type.of("List<java.util.Optional<CharSequence>>"));
        assertEquals("{\"n\": 1.00}", optionals.get(0).orElseThrow());
        assertEquals("[2]", optionals.get(1).orElseThrow());

        final RawText raw = parser.deserialize("{\"property\":{\"n\":1.00}}", RawText.class);
        assertEquals("{\"n\": 1.00}", raw.property());
        assertEquals("{\"property\": {\"n\": 1.00}}", parser.serialize(raw));
    }

    // setReadNullToEmpty
    @Test
    public void testReadNullToEmpty() {
        Assertions.assertFalse(config.isReadNullToEmpty());

        JsonDeserConfig result = config.setReadNullToEmpty(true);
        Assertions.assertSame(config, result);
        Assertions.assertTrue(config.isReadNullToEmpty());

        config.setReadNullToEmpty(false);
        Assertions.assertFalse(config.isReadNullToEmpty());
    }

    // getMapInstanceType
    @Test
    public void testGetMapInstanceType() {
        Assertions.assertEquals(HashMap.class, config.getMapInstanceType());
    }

    // setMapInstanceType
    @Test
    public void testSetMapInstanceType() {
        JsonDeserConfig result = config.setMapInstanceType(java.util.LinkedHashMap.class);
        Assertions.assertSame(config, result);
        Assertions.assertEquals(java.util.LinkedHashMap.class, config.getMapInstanceType());

        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            config.setMapInstanceType(null);
        });
    }

    // setPropHandler
    @Test
    public void testSetPropHandler() {
        BiConsumer<Collection<Object>, Object> handler = (collection, element) -> {
            collection.add(element);
        };

        JsonDeserConfig result = config.setPropHandler("testProp", handler);
        Assertions.assertSame(config, result);
        Assertions.assertEquals(handler, config.getPropHandler("testProp"));

        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            config.setPropHandler(null, handler);
        });

        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            config.setPropHandler("", handler);
        });

        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            config.setPropHandler("prop", null);
        });
    }

    // getPropHandler
    @Test
    public void testGetPropHandler() {
        Assertions.assertNull(config.getPropHandler("nonExistent"));

        BiConsumer<Collection<?>, Object> handler = (collection, element) -> {
        };
        config.setPropHandler("test", handler);
        Assertions.assertEquals(handler, config.getPropHandler("test"));

        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            config.getPropHandler("");
        });
    }

    // hashCode
    @Test
    public void test_hashCode() {
        JsonDeserConfig config1 = new JsonDeserConfig();
        JsonDeserConfig config2 = new JsonDeserConfig();

        assertEquals(config1.hashCode(), config2.hashCode());

        config2.setIgnoreNullOrEmpty(true);
        assertNotEquals(config1.hashCode(), config2.hashCode());
    }

    @Test
    public void testHashCode() {
        JsonDeserConfig config1 = new JsonDeserConfig();
        JsonDeserConfig config2 = new JsonDeserConfig();

        Assertions.assertEquals(config1.hashCode(), config2.hashCode());

        config1.setIgnoreNullOrEmpty(true);
        Assertions.assertNotEquals(config1.hashCode(), config2.hashCode());
    }

    // equals
    @Test
    public void test_equals() {
        JsonDeserConfig config1 = new JsonDeserConfig();
        JsonDeserConfig config2 = new JsonDeserConfig();

        assertTrue(config1.equals(config1));
        assertTrue(config1.equals(config2));
        assertTrue(config2.equals(config1));

        config2.setIgnoreNullOrEmpty(true);
        assertFalse(config1.equals(config2));

        config2.setIgnoreNullOrEmpty(false);
        assertTrue(config1.equals(config2));

        config2.setReadNullToEmpty(true);
        assertFalse(config1.equals(config2));

        assertFalse(config1.equals(null));
        assertFalse(config1.equals("not a config"));
    }

    @Test
    public void testEquals() {
        JsonDeserConfig config1 = new JsonDeserConfig();
        JsonDeserConfig config2 = new JsonDeserConfig();

        Assertions.assertEquals(config1, config1);
        Assertions.assertEquals(config1, config2);
        Assertions.assertNotEquals(config1, null);
        Assertions.assertNotEquals(config1, "string");

        config1.setIgnoreNullOrEmpty(true);
        Assertions.assertNotEquals(config1, config2);

        config2.setIgnoreNullOrEmpty(true);
        Assertions.assertEquals(config1, config2);
    }

    // toString
    @Test
    public void test_toString() {
        JsonDeserConfig config = new JsonDeserConfig();
        String str = config.toString();
        assertNotNull(str);
        assertTrue(str.contains("ignoreNullOrEmpty"));
        assertTrue(str.contains("readNullToEmpty"));
        assertTrue(str.contains("mapInstanceType"));
    }

    @Test
    public void testToString() {
        String str = config.toString();
        Assertions.assertNotNull(str);
        Assertions.assertTrue(str.contains("ignoreNullOrEmpty="));
        Assertions.assertTrue(str.contains("readNullToEmpty="));
        Assertions.assertTrue(str.contains("mapInstanceType="));
    }

    // combined config tests
    @Test
    public void testJDCOf() {
        JsonDeserConfig config1 = JsonDeserConfig.create().setElementType(String.class);
        Assertions.assertEquals(String.class, config1.getElementType().javaType());

        JsonDeserConfig config2 = JsonDeserConfig.create().setMapKeyType(String.class).setMapValueType(Integer.class);
        Assertions.assertEquals(String.class, config2.getMapKeyType().javaType());
        Assertions.assertEquals(Integer.class, config2.getMapValueType().javaType());

        Map<Class<?>, Set<String>> ignoredProps = new HashMap<>();
        JsonDeserConfig config3 = JsonDeserConfig.create().setIgnoreUnmatchedProperty(true).setIgnoredPropNames(ignoredProps);
        Assertions.assertTrue(config3.isIgnoreUnmatchedProperty());

        JsonDeserConfig config4 = JsonDeserConfig.create().setElementType(String.class).setIgnoreUnmatchedProperty(true).setIgnoredPropNames(ignoredProps);
        Assertions.assertEquals(String.class, config4.getElementType().javaType());
        Assertions.assertTrue(config4.isIgnoreUnmatchedProperty());

        JsonDeserConfig config5 = JsonDeserConfig.create()
                .setMapKeyType(String.class)
                .setMapValueType(Integer.class)
                .setIgnoreUnmatchedProperty(true)
                .setIgnoredPropNames(ignoredProps);
        Assertions.assertEquals(String.class, config5.getMapKeyType().javaType());
        Assertions.assertEquals(Integer.class, config5.getMapValueType().javaType());
        Assertions.assertTrue(config5.isIgnoreUnmatchedProperty());

        JsonDeserConfig config6 = JsonDeserConfig.create()
                .setElementType(ArrayList.class)
                .setMapKeyType(String.class)
                .setMapValueType(Integer.class)
                .setIgnoreUnmatchedProperty(true)
                .setIgnoredPropNames(ignoredProps);
        Assertions.assertEquals(ArrayList.class, config6.getElementType().javaType());
        Assertions.assertEquals(String.class, config6.getMapKeyType().javaType());
        Assertions.assertEquals(Integer.class, config6.getMapValueType().javaType());
        Assertions.assertTrue(config6.isIgnoreUnmatchedProperty());
    }

    // create
    @Test
    public void testJDCCreate() {
        JsonDeserConfig config = JsonDeserConfig.create();
        Assertions.assertNotNull(config);
        Assertions.assertFalse(config.isIgnoreNullOrEmpty());
        Assertions.assertFalse(config.isReadNullToEmpty());
    }

    // setIgnoreUnmatchedProperty / isIgnoreUnmatchedProperty
    @Test
    public void testIgnoreUnmatchedProperty() {
        assertTrue(config.isIgnoreUnmatchedProperty());

        config.setIgnoreUnmatchedProperty(false);
        assertFalse(config.isIgnoreUnmatchedProperty());

        config.setIgnoreUnmatchedProperty(true);
        assertTrue(config.isIgnoreUnmatchedProperty());
    }

    // setElementType / getElementType
    @Test
    public void testElementType() {
        Assertions.assertNull(config.getElementType());

        config.setElementType(String.class);
        assertNotNull(config.getElementType());
        assertEquals(String.class, config.getElementType().javaType());
    }

    // setMapKeyType / getMapKeyType and setMapValueType / getMapValueType
    @Test
    public void testMapKeyValueType() {
        Assertions.assertNull(config.getMapKeyType());
        Assertions.assertNull(config.getMapValueType());

        config.setMapKeyType(String.class);
        config.setMapValueType(Integer.class);
        assertEquals(String.class, config.getMapKeyType().javaType());
        assertEquals(Integer.class, config.getMapValueType().javaType());
    }

    // ---------------------------------------------------------------------------------------------
    // Review fixes 2026-09-06 (P8-08 copy() clones the handler map; P8-09 javadoc pin)
    // ---------------------------------------------------------------------------------------------

    @Test
    public void reviewFixes20260906_copy_propHandlerMapIsNotSharedWithTheOriginal() {
        final BiConsumer<Collection<Object>, Object> h1 = (c, e) -> c.add(e);
        final BiConsumer<Collection<Object>, Object> h2 = (c, e) -> c.add(String.valueOf(e));
        config.setPropHandler("h1", h1);

        final JsonDeserConfig copy = config.copy();
        assertNotSame(config, copy);
        assertEquals(config, copy);
        assertEquals(config.hashCode(), copy.hashCode());
        // the handler instances are shared, the map is not
        Assertions.assertSame(h1, copy.getPropHandler("h1"));

        copy.setPropHandler("h2", h2);
        Assertions.assertNull(config.getPropHandler("h2"));
        Assertions.assertSame(h2, copy.getPropHandler("h2"));
        assertNotEquals(config, copy);

        config.setPropHandler("h3", h2);
        Assertions.assertNull(copy.getPropHandler("h3"));
        Assertions.assertSame(h2, config.getPropHandler("h3"));
    }

    @Test
    public void reviewFixes20260906_copy_valueTypeMapIsNotSharedWithTheOriginal() {
        config.setValueType("x", String.class);

        final JsonDeserConfig copy = config.copy();
        assertEquals(config, copy);
        copy.setValueType("y", Integer.class);

        Assertions.assertNull(config.getValueType("y"));
        assertEquals(Integer.class, copy.getValueType("y").javaType());
        assertEquals(String.class, copy.getValueType("x").javaType());
        assertNotEquals(config, copy);
    }

    @Test
    public void reviewFixes20260906_copy_withoutHandlers_copyStaysIndependent() {
        final JsonDeserConfig copy = config.copy();
        copy.setPropHandler("h", (c, e) -> c.add(e));
        Assertions.assertNull(config.getPropHandler("h"));
        assertNotNull(copy.getPropHandler("h"));
        // the copy is a real JsonDeserConfig (covariant override) with all JSON-specific fields carried over
        config.setIgnoreNullOrEmpty(true).setReadNullToEmpty(true).setMapInstanceType(LinkedHashMap.class);
        final JsonDeserConfig copy2 = config.copy();
        assertTrue(copy2.isIgnoreNullOrEmpty());
        assertTrue(copy2.isReadNullToEmpty());
        assertEquals(LinkedHashMap.class, copy2.getMapInstanceType());
        assertEquals(config, copy2);
    }

    @Test
    public void reviewFixes20260906_mapInstanceType_interfaceResolvedAtDeserializationTime_concreteTargetWins() {
        final JsonParser jp = ParserFactory.createJsonParser();
        final String json = "{\"b\":1,\"a\":2}";

        // interface / abstract arguments are accepted here and resolved by Suppliers.ofMap when the map is created
        assertEquals(SortedMap.class, new JsonDeserConfig().setMapInstanceType(SortedMap.class).getMapInstanceType());
        assertEquals(TreeMap.class, jp.deserialize(json, new JsonDeserConfig().setMapInstanceType(SortedMap.class), Map.class).getClass());
        assertEquals(HashMap.class, jp.deserialize(json, new JsonDeserConfig().setMapInstanceType(Map.class), Map.class).getClass());
        assertEquals(TreeMap.class, jp.deserialize(json, new JsonDeserConfig().setMapInstanceType(TreeMap.class), Map.class).getClass());
        assertEquals(LinkedHashMap.class, jp.deserialize(json, new JsonDeserConfig().setMapInstanceType(LinkedHashMap.class), Map.class).getClass());

        // a concrete declared target type is instantiated as declared; the setting is ignored for it
        assertEquals(HashMap.class, jp.deserialize(json, new JsonDeserConfig().setMapInstanceType(TreeMap.class), HashMap.class).getClass());
        assertEquals(HashMap.class, jp.deserialize(json, new JsonDeserConfig().setMapInstanceType(SortedMap.class), HashMap.class).getClass());

        // null is still the only value rejected by the setter
        Assertions.assertThrows(IllegalArgumentException.class, () -> new JsonDeserConfig().setMapInstanceType(null));
    }

    /**
     * A subclass that narrows equality the way {@code AvroDeserConfig}/{@code KryoDeserConfig} do over
     * {@code DeserializationConfig}: {@code instanceof <OwnType> && super.equals(obj)}.
     */
    static class NarrowingJsonDeserConfig extends JsonDeserConfig {
        @Override
        public boolean equals(final Object obj) {
            return this == obj || (obj instanceof NarrowingJsonDeserConfig && super.equals(obj));
        }

        @Override
        public int hashCode() {
            return super.hashCode();
        }
    }

    @Test
    public void reviewFixes20260908_equalsIsSymmetricAgainstASubclassThatNarrowsEquality() {
        final JsonDeserConfig base = new JsonDeserConfig();
        final NarrowingJsonDeserConfig sub = new NarrowingJsonDeserConfig();

        // Same settings, different classes. With the old `obj instanceof JsonDeserConfig` test base.equals(sub)
        // was true while sub.equals(base) was false - the very asymmetry DeserializationConfig#equals documents
        // its exact-class rule to prevent, and the one JsonSerConfig/XmlSerConfig were already corrected for.
        assertEquals(base.equals(sub), sub.equals(base));
        assertFalse(base.equals(sub));
        assertFalse(sub.equals(base));

        // Unchanged for everything else.
        assertTrue(base.equals(new JsonDeserConfig()));
        assertTrue(sub.equals(new NarrowingJsonDeserConfig()));
        assertEquals(base.hashCode(), new JsonDeserConfig().hashCode());
        assertFalse(base.equals(null));
        assertFalse(base.equals("not a config"));
    }
}
