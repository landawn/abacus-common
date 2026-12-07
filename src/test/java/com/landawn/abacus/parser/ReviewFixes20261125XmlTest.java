package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

// Review fixes 2026-11-25: nested Optional bean properties are unwrapped completely by both XML parsers, and
// AbacusXmlParserImpl writes a circular collection/array element as the null element (as XmlParserImpl does).
public class ReviewFixes20261125XmlTest extends TestBase {

    public static class NestedOptBean {
        private Optional<Optional<String>> value;
        private String tag;

        public Optional<Optional<String>> getValue() {
            return value;
        }

        public void setValue(final Optional<Optional<String>> value) {
            this.value = value;
        }

        public String getTag() {
            return tag;
        }

        public void setTag(final String tag) {
            this.tag = tag;
        }
    }

    public static class ListHolder {
        private List<Object> items;

        public List<Object> getItems() {
            return items;
        }

        public void setItems(final List<Object> items) {
            this.items = items;
        }
    }

    public static class ArrayHolder {
        private Object[] items;

        public Object[] getItems() {
            return items;
        }

        public void setItems(final Object[] items) {
            this.items = items;
        }
    }

    private static Set<Class<?>> approvedTypes() {
        return new HashSet<>(Arrays.asList(ReviewFixes20261125XmlTest.class.getDeclaredClasses()));
    }

    private static final Map<XmlParser, String> LABELS = new IdentityHashMap<>();

    private static List<XmlParser> allParsers() {
        final Set<Class<?>> types = approvedTypes();
        final List<XmlParser> parsers = new ArrayList<>();

        for (final XmlParserType parserType : new XmlParserType[] { XmlParserType.StAX, XmlParserType.DOM }) {
            final XmlParser parser = new XmlParserImpl(parserType, null, null, types);
            LABELS.put(parser, "XmlParserImpl/" + parserType);
            parsers.add(parser);
        }

        for (final XmlParserType parserType : new XmlParserType[] { XmlParserType.StAX, XmlParserType.DOM, XmlParserType.SAX }) {
            final XmlParser parser = new AbacusXmlParserImpl(parserType, null, null, types);
            LABELS.put(parser, "AbacusXmlParserImpl/" + parserType);
            parsers.add(parser);
        }

        return parsers;
    }

    private static String label(final XmlParser parser) {
        return LABELS.get(parser);
    }

    private static NestedOptBean nestedOptBean(final Optional<Optional<String>> value) {
        final NestedOptBean bean = new NestedOptBean();
        bean.setValue(value);
        bean.setTag("t");
        return bean;
    }

    // Unwraps every Optional layer of a read-back value.
    private static Object flatten(final Object value) {
        Object cur = value;

        while (cur instanceof Optional) {
            cur = ((Optional<?>) cur).orElse(null);
        }

        return cur;
    }

    @Test
    public void testNestedEmptyOptionalProperty_isSkippedByExclusionNull() {
        final XmlSerConfig excludeNull = XmlSerConfig.create().setExclusion(Exclusion.NULL);

        for (final XmlParser parser : allParsers()) {
            final String label = label(parser);
            final String nested = parser.serialize(nestedOptBean(Optional.of(Optional.empty())), excludeNull);

            assertEquals(parser.serialize(nestedOptBean(Optional.empty()), excludeNull), nested, label);
            assertFalse(nested.contains("value"), label + ": " + nested);

            final NestedOptBean back = parser.deserialize(nested, NestedOptBean.class);
            assertNull(flatten(back.getValue()), label + ": " + nested);
            assertEquals("t", back.getTag(), label);
        }
    }

    @Test
    public void testNestedEmptyOptionalProperty_writtenAsNullMarker() {
        final XmlSerConfig excludeNone = XmlSerConfig.create().setExclusion(Exclusion.NONE);

        for (final XmlParser parser : allParsers()) {
            final String label = label(parser);
            final String nested = parser.serialize(nestedOptBean(Optional.of(Optional.empty())), excludeNone);

            assertEquals(parser.serialize(nestedOptBean(Optional.empty()), excludeNone), nested, label);
            assertTrue(nested.contains("isNull=\"true\""), label + ": " + nested);

            final NestedOptBean back = parser.deserialize(nested, NestedOptBean.class);
            assertNull(flatten(back.getValue()), label + ": " + nested);
            assertEquals("t", back.getTag(), label);

            // A present nested value is written as the innermost value (this already worked; regression check).
            final String present = parser.serialize(nestedOptBean(Optional.of(Optional.of("v"))), excludeNone);
            assertTrue(present.contains(">v<"), label + ": " + present);
            assertFalse(present.contains("Optional"), label + ": " + present);

            final NestedOptBean presentBack = parser.deserialize(present, NestedOptBean.class);
            assertEquals("v", flatten(presentBack.getValue()), label + ": " + present);
            assertEquals("t", presentBack.getTag(), label);
        }
    }

    @Test
    public void testCircularListElement_readsBackAsNull() {
        final XmlSerConfig circular = XmlSerConfig.create().setCircularReferenceSupported(true);

        for (final XmlParser parser : allParsers()) {
            for (final XmlSerConfig config : new XmlSerConfig[] { circular, XmlSerConfig.create().setCircularReferenceSupported(true).setPrettyFormat(true) }) {
                final String label = label(parser) + " pretty=" + config.isPrettyFormat();
                final ListHolder holder = new ListHolder();
                final List<Object> items = new ArrayList<>();
                items.add("x");
                items.add(items);
                holder.setItems(items);

                final String xml = parser.serialize(holder, config);
                assertFalse(xml.contains("<e></e>"), label + ": " + xml);

                final ListHolder back = parser.deserialize(xml, ListHolder.class);
                assertEquals(2, back.getItems().size(), label + ": " + xml);
                assertEquals("x", back.getItems().get(0), label + ": " + xml);
                assertNull(back.getItems().get(1), label + ": " + xml);
            }
        }
    }

    @Test
    public void testCircularArrayElement_readsBackAsNull() {
        final XmlSerConfig circular = XmlSerConfig.create().setCircularReferenceSupported(true);

        for (final XmlParser parser : allParsers()) {
            for (final XmlSerConfig config : new XmlSerConfig[] { circular, XmlSerConfig.create().setCircularReferenceSupported(true).setPrettyFormat(true) }) {
                final String label = label(parser) + " pretty=" + config.isPrettyFormat();
                final ArrayHolder holder = new ArrayHolder();
                final Object[] items = new Object[2];
                items[0] = "x";
                items[1] = items;
                holder.setItems(items);

                final String xml = parser.serialize(holder, config);
                assertFalse(xml.contains("<e></e>"), label + ": " + xml);

                final ArrayHolder back = parser.deserialize(xml, ArrayHolder.class);
                assertEquals(2, back.getItems().length, label + ": " + xml);
                assertEquals("x", back.getItems()[0], label + ": " + xml);
                assertNull(back.getItems()[1], label + ": " + xml);
            }
        }
    }

    @Test
    public void testCircularRootListAndArray_readBackAsNull() {
        final XmlSerConfig circular = XmlSerConfig.create().setCircularReferenceSupported(true);

        for (final XmlParser parser : allParsers()) {
            final String label = label(parser);
            final List<Object> list = new ArrayList<>();
            list.add("x");
            list.add(list);

            final String listXml = parser.serialize(list, circular);
            final List<?> listBack = parser.deserialize(listXml, List.class);
            assertEquals(2, listBack.size(), label + ": " + listXml);
            assertEquals("x", listBack.get(0), label + ": " + listXml);
            assertNull(listBack.get(1), label + ": " + listXml);

            final Object[] array = new Object[2];
            array[0] = "x";
            array[1] = array;

            final String arrayXml = parser.serialize(array, circular);
            final Object[] arrayBack = parser.deserialize(arrayXml, Object[].class);
            assertEquals(2, arrayBack.length, label + ": " + arrayXml);
            assertEquals("x", arrayBack[0], label + ": " + arrayXml);
            assertNull(arrayBack[1], label + ": " + arrayXml);
        }
    }
}
