package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.annotation.JsonXmlCreator;
import com.landawn.abacus.annotation.JsonXmlField;
import com.landawn.abacus.annotation.JsonXmlValue;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.u;

@Tag("unit")
class XmlEmbeddedPathTest {
    public static class Node {
        public String label;
        public Optional<List<Node>> children;
        public Pair<Node, String> link;
        public Holder<List<Node>> wrapped;
        public List<Pair<Node, String>> links;
        public Object open;

        @JsonXmlField(isJsonRawValue = true)
        public List<Node> raw;
    }

    private static final XmlSerConfig CYCLES = XmlSerConfig.create().setCircularReferenceSupported(true);

    private static List<XmlParser> writers() {
        return List.of(ParserFactory.createXmlParser(), ParserFactory.createAbacusXmlParser());
    }

    public static class MapViews {
        public com.landawn.abacus.util.ListMultimap<String, Object> values;
        @JsonXmlField(isJsonRawValue = true)
        public Object raw;
    }

    public static final class Value<T> {
        @JsonXmlValue
        private final T items;

        private Value(final T items) {
            this.items = items;
        }

        @JsonXmlCreator
        public static <T> Value<T> of(final T items) {
            return new Value<>(items);
        }
    }

    public static final class Children {
        @JsonXmlValue
        private final List<Object> items;

        private Children(final List<Object> items) {
            this.items = items;
        }

        @JsonXmlCreator
        public static Children of(final List<Object> items) {
            return new Children(items);
        }
    }

    public static class Payload {
        public Value<List<String>> strings;
        public Value<String[]> array;
        public Value<Pair<String, String>> pair;
        public Value<List<Long>> numbers;
        public Value<Optional<List<String>>> nested;
        public Children children;
        public Map.Entry<? extends Pair<u.Nullable<String>, String>, Integer> wildcard;
        @JsonXmlField(isJsonRawValue = true)
        public Object raw;
    }

    @Test
    void structuredXmlValuesKeepJsonSlotBoundaries() {
        final List<String> values = List.of("a,b", "<&> \"c\"", "null", "");
        final Payload root = new Payload();
        root.strings = Value.of(values);
        root.nested = Value.of(Optional.of(values));
        root.array = Value.of(values.toArray(String[]::new));
        root.numbers = Value.of(List.of(7L));
        root.pair = Value.of(Pair.of("a,b", "c,d"));

        for (final XmlParser parser : writers()) {
            for (final XmlSerConfig config : List.of(XmlSerConfig.create(), CYCLES.copy().setWriteLongAsString(true))) {
                final String xml = parser.serialize(root, config);
                final Payload restored = parser.deserialize(xml, Payload.class);
                assertEquals(values, restored.strings.items, xml);
                assertEquals(values, restored.nested.items.orElseThrow(), xml);
                assertArrayEquals(root.array.items, restored.array.items, xml);
                assertEquals(root.pair.items, restored.pair.items, xml);
                assertEquals(root.numbers.items, restored.numbers.items, xml);
                assertTrue(xml.contains(config.isWriteLongAsString() ? "<numbers>[&quot;7&quot;]</numbers>" : "<numbers>[7]</numbers>"), xml);
            }
        }
    }

    @Test
    void structuredXmlValuesShareTheParentPathInOrdinaryAndRawProperties() {
        final Payload parent = new Payload();
        parent.children = Children.of(List.of("left", parent, "right"));
        parent.raw = parent.children;
        for (final XmlParser parser : writers()) {
            assertThrows(ParsingException.class, () -> parser.serialize(parent));
            final String xml = parser.serialize(parent, CYCLES);
            assertTrue(xml.contains("<children>[&quot;left&quot;, null, &quot;right&quot;]</children>"), xml);
            assertTrue(xml.contains("<raw>[\"left\", null, \"right\"]</raw>"), xml);
        }
    }

    @Test
    void embeddedViewsAndValuesRejectPresentNullsEvenInsideQuotedJson() {
        final u.Nullable<String> presentNull = u.Nullable.of(null);
        final Children children = Children.of(List.of(presentNull));
        final var values = com.landawn.abacus.util.ListMultimap.of("v", presentNull);
        final var counts = com.landawn.abacus.util.Multiset.of(presentNull);
        final var compound = Map.of(Pair.of(presentNull, "k"), 1);

        for (final XmlParser parser : writers()) {
            for (final XmlSerConfig config : List.of(XmlSerConfig.create(), CYCLES)) {
                final Payload wildcard = new Payload();
                wildcard.wildcard = Map.entry(Pair.of(presentNull, "k"), 1);
                assertThrows(ParsingException.class, () -> parser.serialize(wildcard, config));

                for (final Object value : List.of(children, values, counts, List.of(values), List.of(counts), Holder.of(compound))) {
                    final Node node = new Node();
                    node.open = value;
                    assertThrows(ParsingException.class, () -> parser.serialize(node, config));

                    final Payload raw = new Payload();
                    raw.raw = value;
                    assertThrows(ParsingException.class, () -> parser.serialize(raw, config));
                }
            }
        }

        final Payload empty = new Payload();
        empty.raw = com.landawn.abacus.util.ListMultimap.of("v", u.Nullable.empty());
        for (final XmlParser parser : writers()) {
            assertTrue(parser.serialize(empty).contains("<raw>{\"v\": [null]}</raw>"));
        }
        // Ordinary JSON deliberately represents both states with null.
        final Payload raw = new Payload();
        raw.raw = values;
        assertEquals("{\"raw\": {\"v\": [null]}}", ParserFactory.createJsonParser().serialize(raw));
    }

    @Test
    void nestedJsonKeysRetainQuotingAndTheCurrentParent() {
        final Node root = new Node();
        root.open = Map.of(Pair.of(root, "a,b"), 1);
        final JsonParser json = ParserFactory.createJsonParser();
        final JsonSerConfig config = JsonSerConfig.create().setCircularReferenceSupported(true);
        assertEquals("{\"open\": {\"[null, \\\"a,b\\\"]\": 1}}", json.serialize(root, config));

        root.open = Map.of(Pair.of("plain", "a,b"), 1);
        assertEquals(json.serialize(root), json.serialize(root, config));
    }

    @Test
    void mapViewsRetainTheXmlPathInEscapedAndRawProperties() {
        final MapViews root = new MapViews();
        root.values = com.landawn.abacus.util.ListMultimap.of("owner", root);
        root.raw = root.values;

        for (final XmlParser parser : writers()) {
            assertThrows(ParsingException.class, () -> parser.serialize(root));
            final String xml = parser.serialize(root, CYCLES);
            assertTrue(xml.contains("<values>{&quot;owner&quot;: [null]}</values>"), xml);
            assertTrue(xml.contains("<raw>{\"owner\": [null]}</raw>"), xml);
        }

        root.values.clear();
        root.values.put("text", "<a & b>");
        for (final XmlParser parser : writers()) {
            assertEquals(parser.serialize(root), parser.serialize(root, CYCLES));
        }
    }

    @Test
    void compactChildrenShareOnlyTheCurrentXmlPath() {
        final Node root = new Node();
        root.label = "outer";
        final Node sibling = new Node();
        sibling.label = "inner";
        root.children = Optional.of(List.of(sibling, root, sibling));

        for (final XmlParser parser : List.of(new XmlParserImpl(XmlParserType.DOM), new XmlParserImpl(XmlParserType.StAX),
                new AbacusXmlParserImpl(XmlParserType.DOM), new AbacusXmlParserImpl(XmlParserType.StAX), new AbacusXmlParserImpl(XmlParserType.SAX))) {
            final String xml = parser.serialize(root, CYCLES);
            final List<Node> children = parser.deserialize(xml, Node.class).children.orElseThrow();
            assertEquals(3, children.size(), xml);
            assertEquals("inner", children.get(0).label, xml);
            assertNull(children.get(1), xml);
            assertEquals("inner", children.get(2).label, xml);
        }
    }

    @Test
    void tuplesRawValuesAndWrappersKeepTheirSlots() {
        for (final XmlParser parser : writers()) {
            final Node root = new Node();
            root.link = Pair.of(root, "x");
            assertEquals("<node><link>[null, &quot;x&quot;]</link></node>", parser.serialize(root, CYCLES));

            root.link = null;
            root.links = List.of(Pair.of(root, "x"));
            assertEquals("<node><links>[[null, &quot;x&quot;]]</links></node>", parser.serialize(root, CYCLES));

            root.links = null;
            root.wrapped = Holder.of(List.of(root));
            assertEquals("<node><wrapped>[null]</wrapped></node>", parser.serialize(root, CYCLES));

            root.wrapped = null;
            root.raw = List.of(root);
            assertEquals("<node><raw>[null]</raw></node>", parser.serialize(root, CYCLES));

            root.raw = null;
            root.open = Optional.of(Map.of("parent", root));
            assertEquals("<node><open>{&quot;parent&quot;: null}</open></node>", parser.serialize(root, CYCLES));
        }
    }

    @Test
    void compactSequenceDoesNotSuppressItself() {
        final List<Object> sequence = new ArrayList<>();
        sequence.add(Pair.of(sequence, "tail"));
        for (final XmlParser parser : writers()) {
            final String xml = parser.serialize(sequence, CYCLES);
            assertTrue(xml.contains("[null, &quot;tail&quot;]"), xml);
            assertEquals(xml.indexOf("tail"), xml.lastIndexOf("tail"), xml);

            final Map<String, Object> map = Map.of("item", Holder.of(sequence));
            final String wrapped = parser.serialize(map, CYCLES);
            assertTrue(wrapped.contains("[[null, &quot;tail&quot;]]"), wrapped);
        }
    }

    @Test
    void embeddedSuccessAndFailureRestoreAnOuterJsonWrite() {
        for (final XmlParser parser : writers()) {
            final List<Object> outer = new AbstractList<>() {
                private boolean visited;

                @Override
                public Object get(final int index) {
                    if (visited) {
                        throw new AssertionError("The active JSON list was visited twice");
                    }
                    visited = true;
                    final Node nested = new Node();
                    nested.open = Pair.of(1, "ok");
                    assertEquals("<node><open>[1, &quot;ok&quot;]</open></node>", parser.serialize(nested, CYCLES));
                    nested.open = Pair.of(1, u.Nullable.of(null));
                    assertThrows(ParsingException.class, () -> parser.serialize(nested, CYCLES));
                    return Pair.of(this, "end");
                }

                @Override
                public int size() {
                    return 1;
                }
            };

            final JsonSerConfig config = JsonSerConfig.create().setCircularReferenceSupported(true);
            assertEquals("[[null, \"end\"]]", ParserFactory.createJsonParser().serialize(outer, config));
        }
    }
}
