package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.ParsingException;

// Review fixes 2026-11-26: both XML parsers read at most MAX_SERIALIZATION_DEPTH (256) nested levels, the bound they
// write with, so whatever they write reads back and deeper input is rejected with ParsingException (r148 read 1000
// levels, where a deep list could overflow the thread stack before the limit was reached).
public class ReviewFixes20261126XmlDepthTest extends TestBase {

    private static List<Object> nestedList(final int levels) {
        final List<Object> root = new ArrayList<>();
        List<Object> cur = root;

        for (int i = 1; i < levels; i++) {
            final List<Object> next = new ArrayList<>();
            cur.add(next);
            cur = next;
        }

        cur.add("x");
        return root;
    }

    private static Map<String, Object> nestedMap(final int levels) {
        final Map<String, Object> root = new LinkedHashMap<>();
        Map<String, Object> cur = root;

        for (int i = 1; i < levels; i++) {
            final Map<String, Object> next = new LinkedHashMap<>();
            cur.put("k", next);
            cur = next;
        }

        cur.put("k", "x");
        return root;
    }

    private static int listDepth(Object value) {
        int depth = 0;

        while (value instanceof List) {
            depth++;
            value = ((List<?>) value).get(0);
        }

        return depth;
    }

    private static int mapDepth(Object value) {
        int depth = 0;

        while (value instanceof Map) {
            depth++;
            value = ((Map<?, ?>) value).get("k");
        }

        return depth;
    }

    // StAX only: a DOM read of more than 100 element levels is already rejected by the JDK's own default
    // jdk.xml.maxElementDepth (100), before the parsers' limit is reached.
    private static XmlParser[] parsers() {
        return new XmlParser[] { new XmlParserImpl(XmlParserType.StAX), new AbacusXmlParserImpl(XmlParserType.StAX) };
    }

    private static String label(final XmlParser parser) {
        return parser.getClass().getSimpleName();
    }

    // The read and write limits are the same constant in both parsers.
    @Test
    public void testReadLimitEqualsWriteLimit() throws Exception {
        assertEquals(256, XmlParserImpl.MAX_SERIALIZATION_DEPTH);
        assertEquals(256, AbacusXmlParserImpl.MAX_SERIALIZATION_DEPTH);

        for (final Class<?> cls : new Class<?>[] { XmlParserImpl.class, AbacusXmlParserImpl.class }) {
            final java.lang.reflect.Field field = cls.getDeclaredField("MAX_XML_NESTING_DEPTH");
            field.setAccessible(true);
            assertEquals(256, field.getInt(null), cls.getSimpleName());
        }
    }

    // Whatever the parsers write at the deepest allowed nesting reads back, for lists and maps.
    @Test
    public void testDeepestWritableValueReadsBack() {
        for (final XmlParser parser : parsers()) {
            final String listXml = parser.serialize(nestedList(256));
            assertEquals(256, listDepth(parser.deserialize(listXml, List.class)), label(parser));

            final String mapXml = parser.serialize(nestedMap(256));
            assertEquals(256, mapDepth(parser.deserialize(mapXml, Map.class)), label(parser));

            // One level more is rejected when writing.
            final ParsingException writeFailure = assertThrows(ParsingException.class, () -> parser.serialize(nestedList(257)), label(parser));
            assertTrue(writeFailure.getMessage().contains("Serialization nesting depth exceeded 256"), writeFailure.getMessage());
        }
    }

    // Input nested deeper than the write limit is rejected when reading (r148 accepted up to 1000 levels).
    @Test
    public void testReadRejectsInputDeeperThanWriteLimit() {
        final int levels = 300;
        final XmlParser[] writers = { new XmlParserImpl(XmlParserType.StAX), new AbacusXmlParserImpl(XmlParserType.StAX) };

        for (int w = 0; w < writers.length; w++) {
            // Build the 300-level text: the 1-level list this parser writes, wrapped in 299 more levels of the shape it
            // writes for a list element of a list.
            final String one = writers[w].serialize(nestedList(1));
            final String open = w == 0 ? "<list>" : "<list><e>";
            final String close = w == 0 ? "</list>" : "</e></list>";
            final StringBuilder sb = new StringBuilder();

            for (int i = 0; i < levels - 1; i++) {
                sb.append(open);
            }

            sb.append(one);

            for (int i = 0; i < levels - 1; i++) {
                sb.append(close);
            }

            final String xml = sb.toString();
            final XmlParser reader = writers[w];
            final ParsingException ex = assertThrows(ParsingException.class, () -> reader.deserialize(xml, List.class), label(reader));
            assertTrue(ex.getMessage().contains("XML nesting depth exceeded 256"), ex.getMessage());

            // The per-thread depth counter is restored after the failure: a shallow read still works.
            assertEquals(3, listDepth(reader.deserialize(reader.serialize(nestedList(3)), List.class)), label(reader));
        }
    }
}
