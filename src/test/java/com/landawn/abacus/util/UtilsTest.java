package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URL;
import java.net.URLClassLoader;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.parser.ParserFactory;

public class UtilsTest extends TestBase {

    @Test
    public void jsonAndXmlHaveIndependentFirstUse() throws Exception {
        // Run with only the library and the JDK. A previous test may already have initialized every parser.
        final URL[] classes = { XmlUtil.class.getProtectionDomain().getCodeSource().getLocation(), N.class.getProtectionDomain().getCodeSource().getLocation(),
                ParserFactory.class.getProtectionDomain().getCodeSource().getLocation() };

        try (var loader = new URLClassLoader(classes, ClassLoader.getPlatformClassLoader()) {
            boolean hasParser(final String name) {
                return findLoadedClass("com.landawn.abacus.parser." + name) != null;
            }
        }) {
            final Class<?> api = Class.forName(N.class.getName(), true, loader);
            final var json = api.getMethod("toJson", Object.class);
            final var xml = api.getMethod("toXml", Object.class);
            final Map<String, Integer> value = Map.of("key", 42);

            assertEquals("", json.invoke(null, (Object) null));
            assertEquals("", xml.invoke(null, (Object) null));
            assertFalse(loader.hasParser("JsonParserImpl"));
            assertFalse(loader.hasParser("XmlParserImpl"));

            assertEquals("{\"key\":42}", ((String) json.invoke(null, value)).replace(" ", ""));
            assertTrue(loader.hasParser("JsonParserImpl"));
            assertFalse(loader.hasParser("XmlParserImpl"));

            // Previously the JVM had to resolve JAXBException just to load the DOM helpers.
            assertEquals("<key>42</key>", api.getMethod("formatXml", String.class).invoke(null, "<key>42</key>"));
            assertFalse(loader.hasParser("XmlParserImpl"));

            assertTrue(((String) xml.invoke(null, value)).contains("42"));
            assertTrue(loader.hasParser("XmlParserImpl"));

            assertFalse(loader.hasParser("AbacusXmlParserImpl"));
            assertFalse(loader.hasParser("ParserFactory$KryoAvailability"));

            final Class<?> beans = Class.forName(Beans.class.getName(), true, loader);
            final var deepCopy = beans.getMethod("deepCopyAs", Object.class, Class.class);
            final Object copy = deepCopy.invoke(null, value, LinkedHashMap.class);
            assertEquals(LinkedHashMap.class, copy.getClass());
            assertEquals(value, copy);
            assertTrue(loader.hasParser("AbacusXmlParserImpl"));
            assertFalse(loader.hasParser("ParserFactory$KryoAvailability"));
        }
    }

    @Test
    public void nullValuesKeepTheEmptyStringContract() {
        assertEquals("", N.toJson(null));
        assertEquals("", N.toJson(null, true));
        assertEquals("", N.toJson(null, Utils.Json.CONFIG));
        assertEquals("", N.toXml(null));
        assertEquals("", N.toXml(null, true));
        assertEquals("", N.toXml(null, Utils.XmlFormat.CONFIG));
    }

    @Test
    public void serializationDefaultsStaySeparateFromCopyAndPrettyPrinting() {
        assertTrue(Utils.Json.CONFIG.isQuotePropName());
        assertTrue(Utils.Json.CONFIG.isQuoteMapKey());
        assertFalse(Utils.Json.CONFIG.isPrettyFormat());
        assertTrue(Utils.Json.PRETTY_CONFIG.isPrettyFormat());
        assertTrue(Utils.Json.PRETTY_CONFIG.isQuotePropName());
        assertTrue(Utils.Json.PRETTY_CONFIG.isQuoteMapKey());
        assertFalse(Utils.XmlFormat.CONFIG.isPrettyFormat());
        assertFalse(Utils.XmlFormat.CONFIG.isWriteTypeInfo());
        assertTrue(Utils.XmlFormat.PRETTY_CONFIG.isPrettyFormat());
        assertFalse(Utils.XmlFormat.PRETTY_CONFIG.isWriteTypeInfo());
        assertTrue(Utils.AbacusXml.CLONE_CONFIG.isWriteTypeInfo());
        assertFalse(Utils.AbacusXml.CLONE_CONFIG.isPrettyFormat());

        assertNotNull(Utils.Json.PARSER);
        assertNotNull(Utils.Xml.PARSER);
        assertNotNull(Utils.AbacusXml.PARSER);
        assertEquals(ParserFactory.isKryoParserAvailable(), Utils.Kryo.PARSER != null);
    }
}
