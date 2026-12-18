package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.type.TypeFactory;
import com.landawn.abacus.util.BufferedXmlWriter;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.Pair;

@Tag("unit")
public class RegisteredContainerHandlerTest extends TestBase {
    @BeforeAll
    static void registerFormats() {
        TypeFactory.registerType(Marked.class, value -> "M" + value.number(), s -> new Code(decode(s, 'M')));
        TypeFactory.registerType(Code.class, value -> "C" + value.number(), s -> new Code(decode(s, 'C')));
        TypeFactory.registerType(Sale.class, value -> "S" + value.number(), s -> new Sale(decode(s, 'S')));
        TypeFactory.registerType("CatalogueOverride", Code.class, value -> "A" + value.number(), s -> new Code(decode(s, 'A')));
        TypeFactory.registerType("CatalogueNumber", Numbered.class, value -> "N" + value.id(), s -> new Numbered(decode(s, 'N')));
        TypeFactory.registerType("CatalogueTextKey", String.class, value -> "T" + value, s -> s.substring(1));
        TypeFactory.registerType(LegacyKey.class, value -> "new" + value.id(), text -> new LegacyKey(Integer.parseInt(text.substring(3))));
        TypeFactory.registerType("SimpleNameXmlKey", SimpleNameXmlKey.class, value -> "K" + value.id(), s -> new SimpleNameXmlKey(decode(s, 'K')));

        // Neither a cached concrete handler nor a cached class without a handler
        // should displace an interface format or an explicit property format.
        TypeFactory.getType(Sale.class);
        TypeFactory.getType(Regular.class);
    }

    private static int decode(final String text, final char prefix) {
        assertEquals(prefix, text.charAt(0), text);
        return Integer.parseInt(text.substring(1));
    }

    @Test
    public void jsonUsesTheFormatDeclaredForEachSlot() {
        final JsonParser parser = ParserFactory.createJsonParser();
        for (final boolean circular : List.of(false, true)) {
            final String text = parser.serialize(catalogue(), new JsonSerConfig().setCircularReferenceSupported(circular));
            verify(text, parser.deserialize(text, Catalogue.class), false);
        }
    }

    static Stream<Arguments> backends() {
        return XmlWrappedObjectRegressionTest.backends();
    }

    @ParameterizedTest
    @MethodSource("backends")
    public void xmlPreservesNativeMapTagsAndConcreteTypeInformation(final boolean abacus, final XmlParserType backend) {
        final XmlParser parser = abacus ? new AbacusXmlParserImpl(backend) : new XmlParserImpl(backend);
        for (final boolean metadata : List.of(false, true)) {
            final String text = parser.serialize(catalogue(), new XmlSerConfig().setWriteTypeInfo(metadata).setCircularReferenceSupported(true));
            assertTrue(text.contains(metadata ? "<codes type=\"Map&lt;" : "<codes><map>"), text);
            assertTrue(text.contains(abacus ? "<entry><key" : "<sale"), text);
            assertTrue(text.contains("<aliases>{"), text);
            assertTrue(text.contains(abacus && metadata ? "S61" : "C61"), text);
            assertTrue(text.contains("<versions><map"), text);
            assertTrue(text.contains("<promotions><map"), text);
            verify(text, parser.deserialize(text, Catalogue.class), metadata);
        }
    }

    @ParameterizedTest
    @MethodSource("backends")
    public void xmlUsesTheRootComponentsDeclaredByTheClass(final boolean abacus, final XmlParserType backend) {
        final XmlParser parser = abacus ? new AbacusXmlParserImpl(backend) : new XmlParserImpl(backend);
        final Code[] elements = { new Regular(91), new Sale(92) };
        final Groups groups = new Groups();
        groups.add(List.of(new Sale(93)));
        final History byCode = new History();
        byCode.put(new Sale(94), Holder.of(new Sale(95)));
        final Previews previews = new Previews();
        previews.add(Optional.of(new Sale(96)));

        for (final boolean metadata : List.of(false, true)) {
            final XmlSerConfig config = new XmlSerConfig().setWriteTypeInfo(metadata).setCircularReferenceSupported(true);
            final String array = parser.serialize(elements, config);
            assertTrue(array.contains("C91"), array);
            final Code[] copy = parser.deserialize(array, Code[].class);
            assertEquals(91, copy[0].number(), array);
            assertEquals(92, copy[1].number(), array);

            final String list = parser.serialize(groups, config);
            assertEquals(93, parser.deserialize(list, Groups.class).get(0).get(0).number(), list);

            final String map = parser.serialize(byCode, config);
            final History result = parser.deserialize(map, History.class);
            assertEquals(94, result.keySet().iterator().next().number(), map);
            assertEquals(95, result.values().iterator().next().value().number(), map);

            final String options = parser.serialize(previews, config);
            if (abacus) {
                assertTrue(options.contains("C96"), options);
            }
            final Previews restored = parser.deserialize(options, Previews.class);
            assertEquals(96, restored.get(0).orElseThrow().number(), options);
        }
    }

    @Test
    public void stringKeysAndValuesRespectDeclaredTextFormatsAfterOptionalUnwrapping() throws IOException {
        // Exercise the native map slot directly so the alias never changes the global String handler.
        for (final XmlParserType backend : XmlParserType.values()) {
            final AbacusXmlParserImpl parser = new AbacusXmlParserImpl(backend);
            for (final boolean optional : List.of(false, true)) {
                final String slot = optional ? "java.util.Optional<CatalogueTextKey>" : "CatalogueTextKey";
                final Type<?> target = Type.of("Map<" + slot + ", " + slot + ">");
                final Map<Object, Object> data = new LinkedHashMap<>();
                data.put(optional ? Optional.of("tea & milk") : "tea & milk", optional ? Optional.of("order") : "order");
                data.put(optional ? Optional.of("") : "", optional ? Optional.of("empty") : "empty");

                for (final boolean metadata : List.of(false, true)) {
                    final BufferedXmlWriter writer = Objectory.createBufferedXmlWriter();
                    try {
                        parser.writeMap(data, new XmlSerConfig().setWriteTypeInfo(metadata), null, null, Type.of(data.getClass()), writer, target);
                        final String xml = writer.toString();
                        assertTrue(xml.contains("<key>Ttea &amp; milk</key>"), xml);
                        assertTrue(xml.contains("<key>T</key>"), xml);
                        assertTrue(xml.contains("<value>Torder</value>"), xml);
                        assertEquals(data, parser.deserialize(xml, target), xml);
                    } finally {
                        Objectory.recycle(writer);
                    }
                }
            }
        }
    }

    @ParameterizedTest
    @MethodSource("backends")
    public void aliasesBoundToAClassAreNotWrittenAsTypeNames(final boolean abacus, final XmlParserType backend) {
        final XmlParser parser = abacus ? new AbacusXmlParserImpl(backend) : new XmlParserImpl(backend);
        final Numbered number = new Numbered(7);
        final NumberedOrder order = new NumberedOrder(number, Map.of(number, List.of(number)), Holder.of(number));

        for (final boolean metadata : List.of(false, true)) {
            final String xml = parser.serialize(order, new XmlSerConfig().setWriteTypeInfo(metadata));
            assertFalse(xml.contains("CatalogueNumber"), xml);
            assertTrue(xml.contains(abacus ? "<key>N7</key>" : "<N7"), xml);
            assertEquals(order, parser.deserialize(xml, NumberedOrder.class), xml);
        }

        final Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", number);
        data.put("short", new SimpleNameXmlKey(8));
        final String xml = parser.serialize(data, new XmlSerConfig().setWriteTypeInfo(true));
        assertTrue(xml.contains("type=\"" + Numbered.class.getCanonicalName() + "\""), xml);
        assertTrue(xml.contains("type=\"" + SimpleNameXmlKey.class.getCanonicalName() + "\""), xml);
        assertEquals(data, parser.deserialize(xml, Map.class), xml);
    }

    @Test
    public void standardXmlUsesNamedStringKeysForEntriesAndCompactText() {
        final Type<Map<String, String>> target = Type.of("Map<CatalogueTextKey, CatalogueTextKey>");
        final Map<String, String> expected = Map.of("tea", "order");
        for (final XmlParserType backend : List.of(XmlParserType.StAX, XmlParserType.DOM)) {
            final XmlParser parser = new XmlParserImpl(backend);
            assertEquals(expected, parser.deserialize("<map><Ttea>Torder</Ttea></map>", target));
            assertEquals(expected, parser.deserialize("<map>{\"Ttea\":\"Torder\"}</map>", target));
        }
    }

    @Test
    public void standardXmlRootMapUsesTheRegisteredClassButKeepsOrdinaryNames() {
        final Map<LegacyKey, String> data = new LinkedHashMap<>();
        data.put(new LegacyKey(17), "order");
        final Type<Map<LegacyKey, String>> target = Type.of("Map<" + LegacyKey.class.getCanonicalName() + ", String>");
        final String oldText = "<map><old17>order</old17></map>";

        for (final XmlParserType backend : List.of(XmlParserType.StAX, XmlParserType.DOM)) {
            final XmlParser parser = new XmlParserImpl(backend);
            assertEquals(data, parser.deserialize(oldText, target));
            assertEquals("<map><plain>order</plain></map>", parser.serialize(Map.of(new PlainKey(), "order")));

            for (final boolean metadata : List.of(false, true)) {
                final XmlSerConfig config = new XmlSerConfig().setWriteTypeInfo(metadata);
                final String xml = parser.serialize(data, config);
                assertTrue(xml.contains("<new17"), xml);
                assertEquals(data, parser.deserialize(xml, target), xml);
                assertTrue(parser.serialize(Map.of(Optional.of(new LegacyKey(17)), "order"), config).contains("<new17"));
                assertFalse(parser.serialize(data, config.setIgnoredPropNames(Set.of("new17"))).contains("order"));
            }
        }
    }

    public record LegacyKey(int id) {
        @Override
        public String toString() {
            return "old" + id;
        }
    }

    public static final class PlainKey {
        @Override
        public String toString() {
            return "plain";
        }
    }

    @Test
    public void aNamedArrayAndAnOrdinaryClassArrayCanNeedDifferentMetadata() {
        // They have the same component class. Only the explicit descriptor contains the alias.
        assertTrue(TypeFactory.needsDeclaredValueType(Type.of("List<CatalogueNumber[]>"), true));
        assertTrue(TypeFactory.needsDeclaredValueType(Type.of("CatalogueNumber[][]"), true));
        assertFalse(TypeFactory.needsDeclaredValueType(Type.of(Numbered[].class), true));
    }

    public record SimpleNameXmlKey(int id) {
    }

    public record Numbered(int id) {
    }

    public record NumberedOrder(Numbered item, Map<Numbered, List<Numbered>> entries, Holder<Numbered> previous) {
    }

    private static Catalogue catalogue() {
        final Catalogue catalogue = new Catalogue();
        catalogue.setLabels(List.of(new Sale(11), new Regular(12)));
        catalogue.setCodes(Map.of("sale", new Sale(21), "regular", new Regular(22)));
        final Holder<List<Code>> history = Holder.of(List.of(new Sale(31), new Regular(32)));
        catalogue.setHistory(Map.of("first", history, "second", history));
        catalogue.setPreviews(Map.of("sale", Optional.of(new Sale(41)), "regular", Optional.of(new Regular(42))));
        catalogue.setAliases(Map.of("sale", new Sale(51)));
        catalogue.setByCode(Map.of(new Sale(61), "tea"));
        catalogue.setVersions(Map.of("sale", Holder.of(new Sale(71))));
        catalogue.setPromotions(Map.of("sale", Pair.of(new Sale(81), "tea")));
        return catalogue;
    }

    private static void verify(final String text, final Catalogue actual, final boolean metadata) {
        for (final String token : List.of("M11", "M12", metadata ? "S21" : "C21", "C22", "C31", "C32", "C42", "A51", "C71", "C81")) {
            assertTrue(text.contains(token), text);
        }
        assertFalse(text.contains("S31"), text);
        if (metadata) {
            assertInstanceOf(Sale.class, actual.getCodes().get("sale"), text);
        }

        assertEquals(List.of(11, 12), actual.getLabels().stream().map(Marked::number).toList(), text);
        assertEquals(21, actual.getCodes().get("sale").number(), text);
        assertEquals(22, actual.getCodes().get("regular").number(), text);
        for (final String key : List.of("first", "second")) {
            assertEquals(List.of(31, 32), actual.getHistory().get(key).value().stream().map(Code::number).toList(), text);
        }
        assertEquals(41, actual.getPreviews().get("sale").orElseThrow().number(), text);
        assertEquals(42, actual.getPreviews().get("regular").orElseThrow().number(), text);
        assertEquals(51, actual.getAliases().get("sale").number(), text);
        assertEquals(61, actual.getByCode().keySet().iterator().next().number(), text);
        assertEquals("tea", actual.getByCode().values().iterator().next(), text);
        assertEquals(71, actual.getVersions().get("sale").value().number(), text);
        assertEquals(81, actual.getPromotions().get("sale").left().number(), text);
        assertEquals("tea", actual.getPromotions().get("sale").right(), text);
    }

    public interface Marked {
        int number();
    }

    public static class Code implements Marked {
        private final int number;

        public Code(final int number) {
            this.number = number;
        }

        @Override
        public int number() {
            return number;
        }
    }

    public static final class Sale extends Code {
        public Sale(final int number) {
            super(number);
        }
    }

    public static final class Regular extends Code {
        public Regular(final int number) {
            super(number);
        }
    }

    public static final class Groups extends ArrayList<List<Code>> {
        private static final long serialVersionUID = 1L;
    }

    public static final class History extends LinkedHashMap<Code, Holder<Code>> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Previews extends ArrayList<Optional<Code>> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Catalogue {
        private List<Marked> labels;
        private Map<String, Code> codes;
        private Map<String, Holder<List<Code>>> history;
        private Map<String, Optional<Code>> previews;
        @com.landawn.abacus.annotation.Type(name = "Map<String, CatalogueOverride>")
        private Map<String, Code> aliases;
        private Map<Code, String> byCode;
        private Map<String, ? extends Holder<? extends Code>> versions;
        private Map<String, Pair<Code, String>> promotions;

        public List<Marked> getLabels() {
            return labels;
        }

        public void setLabels(final List<Marked> labels) {
            this.labels = labels;
        }

        public Map<String, Code> getCodes() {
            return codes;
        }

        public void setCodes(final Map<String, Code> codes) {
            this.codes = codes;
        }

        public Map<String, Holder<List<Code>>> getHistory() {
            return history;
        }

        public void setHistory(final Map<String, Holder<List<Code>>> history) {
            this.history = history;
        }

        public Map<String, Optional<Code>> getPreviews() {
            return previews;
        }

        public void setPreviews(final Map<String, Optional<Code>> previews) {
            this.previews = previews;
        }

        public Map<String, Code> getAliases() {
            return aliases;
        }

        public void setAliases(final Map<String, Code> aliases) {
            this.aliases = aliases;
        }

        public Map<Code, String> getByCode() {
            return byCode;
        }

        public void setByCode(final Map<Code, String> byCode) {
            this.byCode = byCode;
        }

        public Map<String, ? extends Holder<? extends Code>> getVersions() {
            return versions;
        }

        public void setVersions(final Map<String, ? extends Holder<? extends Code>> versions) {
            this.versions = versions;
        }

        public Map<String, Pair<Code, String>> getPromotions() {
            return promotions;
        }

        public void setPromotions(final Map<String, Pair<Code, String>> promotions) {
            this.promotions = promotions;
        }
    }
}
