package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.annotation.JsonXmlCreator;
import com.landawn.abacus.annotation.JsonXmlValue;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.type.TypeFactory;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.TypeReference;

@Tag("unit")
public class InheritedContainerTypeTest extends TestBase {
    private static final BigDecimal AMOUNT = new BigDecimal("1.2500");

    @Test
    public void javaArgumentsProjectToInheritedElementAndMapSlots() {
        assertEquals(List.of(AMOUNT), Type.of(Prices.class).valueOf("[1.2500]"));
        assertEquals(Map.of("fee", AMOUNT), Type.of(Fees.class).valueOf("{\"fee\":1.2500}"));

        final Type<Reversed<BigDecimal, Long>> reversed = new TypeReference<Reversed<BigDecimal, Long>>() {
        }.type();
        assertEquals(Map.of(7L, AMOUNT), reversed.valueOf("{\"7\":1.2500}"));
        // Explicit type names have always specified the map slots in key, value order.
        assertEquals(reversed.parameterTypes(), Type.of(Reversed.class.getCanonicalName() + "<Long, BigDecimal>").parameterTypes());
        assertEquals(List.of(List.of(AMOUNT)), new TypeReference<Rows<BigDecimal>>() {
        }.type().valueOf("[[1.2500]]"));
        assertEquals(Map.of("fee", AMOUNT), new TypeReference<Labels<BigDecimal>>() {
        }.type().valueOf("{\"fee\":1.2500}"));
    }

    @Test
    public void assignableClassesRetainIdentityEvenWhenTheHandlerInferredSlots() {
        final Prices prices = new Prices();
        prices.add(AMOUNT);
        final Fees fees = new Fees();
        fees.put("fee", AMOUNT);

        assertSame(prices, N.convert(prices, Prices.class));
        assertSame(fees, N.convert(fees, Type.of(Fees.class)));
        assertSame(prices, N.convert(prices, Type.of("JSON<" + Prices.class.getCanonicalName() + ">")));
        assertSame(fees, N.convert(fees, Type.of("XML<" + Fees.class.getCanonicalName() + ">")));

        final Prices[] array = { prices };
        assertSame(array, N.convert(array, Prices[].class));
        assertSame(fees, N.convert(List.of(fees), new TypeReference<List<? extends Fees>>() {
        }.type()).getFirst());
        final PriceIndex index = N.convert(Map.of(prices, fees), PriceIndex.class);
        assertSame(prices, index.keySet().iterator().next());
        assertSame(fees, index.get(prices));
    }

    @Test
    public void explicitFormatsOverrideARawSubclassDefault() {
        // The class supplies byte[] even without the format. Parsing through
        // the raw class would interpret those bytes as an ordinary JSON array.
        final Type<Attachments> list = Type.of(Attachments.class.getCanonicalName() + "<Base64Encoded>");
        final Attachments files = list.valueOf("[\"AQI=\"]");
        assertArrayEquals(new byte[] { 1, 2 }, files.getFirst());
        assertEquals("[\"AQI=\"]", list.stringOf(files));

        final Type<ByFlag> map = Type.of(ByFlag.class.getCanonicalName() + "<BooleanChar, Base64Encoded>");
        final ByFlag mapped = map.valueOf("{\"Y\":\"AQI=\"}");
        assertArrayEquals(new byte[] { 1, 2 }, mapped.get(true));
        assertEquals("{\"Y\": \"AQI=\"}", map.stringOf(mapped));
    }

    @Test
    public void explicitLowerBoundsDescribeAContainerWithoutNarrowingItsInput() {
        final String name = Buckets.class.getCanonicalName() + "<List<? super BigDecimal[]>>[]";
        final TypeReference<Buckets<BigDecimal>[]> declaration = new TypeReference<>() {
        };
        final Type<Buckets<BigDecimal>[]> explicit = Type.of(name);
        assertEquals(declaration.javaType(), explicit.reflectType());
        assertEquals(declaration.javaType(), declaration.type().reflectType());
        // The lower bound describes what can be added, not a read constraint.
        assertEquals(List.of("tea", 7), explicit.valueOf("[[[\"tea\",7]]]")[0].getFirst());
    }

    @Test
    public void multiValueMapSubclassesResolveTheirDeclaredArgumentsOnlyOnce() {
        final TypeReference<Amounts<BigDecimal>[]> declaration = new TypeReference<>() {
        };
        final Type<Amounts<BigDecimal>[]> type = declaration.type();
        assertEquals(declaration.javaType(), type.reflectType());
        assertEquals(List.of(AMOUNT), type.valueOf("[{\"tea\":[1.2500]}]")[0].get("tea"));
        assertEquals(declaration.javaType(), Type.of(type.name()).reflectType());

        final Type<Box<MultiResult<BigDecimal, Long>>> box = new TypeReference<Box<MultiResult<BigDecimal, Long>>>() {
        }.type();
        final Box<MultiResult<BigDecimal, Long>> parsed = box.valueOf("{\"7\":[1.2500]}");
        assertEquals(Map.of(7L, List.of(AMOUNT)), parsed.value);
        assertEquals(parsed.value, box.valueOf(box.stringOf(parsed)).value);

        final Daily daily = N.convert(Map.of("tea", List.of("1.2500")), Daily.class);
        assertEquals(List.of(AMOUNT), daily.get("tea"));
        assertSame(daily, N.convert(daily, Daily.class));
    }

    @Test
    public void wildcardFormatsOnAnOrdinaryMapApplyToAMultiValueMapBound() {
        final String name = Packed.class.getCanonicalName() + "<? extends Map<BooleanChar, List<Base64Encoded>>>";
        final Type<Packed<?>> type = Type.of(name);
        final Packed<?> packed = type.valueOf("{\"Y\":[\"AQI=\"]}");
        assertArrayEquals(new byte[] { 1, 2 }, packed.value.getFirst(true));
        assertEquals("{\"Y\": [\"AQI=\"]}", type.stringOf(packed));
    }

    @Test
    public void jsonReadsMultiValueMapAndListValuedMapDeclarations() {
        final JsonParser json = ParserFactory.createJsonParser();
        final String text = json.serialize(orderBook());
        verifyOrderBook(text, json.deserialize(text, OrderBook.class));
    }

    @ParameterizedTest
    @MethodSource("backends")
    public void xmlReadsMultiValueMapAndListValuedMapDeclarations(final boolean abacus, final XmlParserType backend) {
        final XmlParser parser = abacus ? new AbacusXmlParserImpl(backend) : new XmlParserImpl(backend);
        for (final boolean metadata : List.of(false, true)) {
            final String text = parser.serialize(orderBook(), new XmlSerConfig().setWriteTypeInfo(metadata));
            verifyOrderBook(text, parser.deserialize(text, OrderBook.class));
            if (metadata) {
                final String current = Daily.class.getCanonicalName() + "&lt;String, BigDecimal&gt;";
                assertTrue(text.contains(current), text);
                final String previous = text.replace(current, Daily.class.getCanonicalName() + "&lt;Object, Object&gt;");
                verifyOrderBook(previous, parser.deserialize(previous, OrderBook.class));
            }
        }
    }

    private static OrderBook orderBook() {
        final OrderBook book = new OrderBook();
        book.setValues(new Amounts<>());
        book.getValues().add("tea", AMOUNT);
        book.setDaily(new Daily());
        book.getDaily().add("tea", AMOUNT);
        book.setPending(new LinkedMultiValueMap<>());
        book.getPending().add("tea", AMOUNT);
        book.setByName(new LinkedMultiValueMap<>());
        book.getByName().put("tea", List.of(AMOUNT));
        return book;
    }

    private static void verifyOrderBook(final String text, final OrderBook actual) {
        assertEquals(List.of(AMOUNT), actual.getValues().get("tea"), text);
        assertEquals(List.of(AMOUNT), actual.getDaily().get("tea"), text);
        assertEquals(AMOUNT, actual.getPending().getFirst("tea"), text);
        assertEquals(List.of(AMOUNT), actual.getByName().get("tea"), text);
    }

    @Test
    public void explicitSlotsStillCopyAndInheritedSlotsStillConvertNewInstances() {
        final Prices prices = N.convert(List.of("1.2500"), Prices.class);
        final Fees fees = N.convert(Map.of("fee", "1.2500"), Fees.class);
        assertEquals(List.of(AMOUNT), prices);
        assertEquals(Map.of("fee", AMOUNT), fees);

        // A descriptor can have the same display name as the bare class's handler
        // and still be a request to normalize explicitly supplied parameters.
        final Prices copy = N.convert(prices, Type.<Prices> of(Prices.class.getCanonicalName() + "<BigDecimal>"));
        final Fees copiedFees = N.convert(fees, Type.<Fees> of(Fees.class.getCanonicalName() + "<String, BigDecimal>"));
        assertNotSame(prices, copy);
        assertNotSame(fees, copiedFees);
        assertEquals(prices, copy);
        assertEquals(fees, copiedFees);

        final Labels<Prices> labels = new Labels<>();
        labels.put("prices", prices);
        final Labels<Prices> converted = N.convert(labels, new TypeReference<Labels<Prices>>() {
        }.type());
        assertNotSame(labels, converted);
        assertSame(prices, converted.get("prices"));
    }

    @Test
    public void memberClassSlotsRetainArgumentsFromTheEnclosingType() {
        final Type<?> amounts = new TypeReference<Ledger<BigDecimal>.Amounts>() {
        }.type();
        assertEquals(Type.of(BigDecimal.class), amounts.elementType());

        final Type<?> entries = new TypeReference<Ledger<Long>.Entries<BigDecimal>>() {
        }.type();
        assertEquals(List.of(Type.of(Long.class), Type.of(BigDecimal.class)), entries.parameterTypes());
        assertEquals(Map.of(7L, AMOUNT), Type.of(Orders.class).valueOf("{\"7\":1.2500}"));
    }

    @Test
    public void creatorsReceiveTheDeclaredElementTypes() {
        final Type<Box<Labels<Rows<BigDecimal>>>> t = new TypeReference<Box<Labels<Rows<BigDecimal>>>>() {
        }.type();
        final Box<Labels<Rows<BigDecimal>>> decoded = t.valueOf("{\"fee\":[[1.2500]]}");
        assertEquals(AMOUNT, decoded.value.get("fee").get(0).get(0));
        assertEquals(decoded.value, t.valueOf(t.stringOf(decoded)).value);
        assertEquals("ok", new TypeReference<Coded<Codes<BigDecimal>>>() {
        }.type().valueOf("[\"ok\"]").value.get(0));
    }

    @Test
    public void reflectionPreservesArgumentsThatAreAbsentFromTheElementSlots() {
        final TypeReference<Codes<BigDecimal>[]> amounts = new TypeReference<>() {
        };
        final TypeReference<Codes<Long>[]> counts = new TypeReference<>() {
        };
        final TypeReference<Reversed<BigDecimal, String>[]> mappings = new TypeReference<>() {
        };
        final TypeReference<Inventory<Codes<BigDecimal>>> prices = new TypeReference<>() {
        };
        final TypeReference<Inventory<Codes<Long>>> totals = new TypeReference<>() {
        };
        final TypeReference<Inventory<Codes<BigDecimal>>[]> pricesArray = new TypeReference<>() {
        };
        final TypeReference<Inventory<Codes<Long>>[]> totalsArray = new TypeReference<>() {
        };

        // All four inventory types use a String element handler, regardless of the code domain.
        for (final TypeReference<?> declaration : List.of(amounts, counts, mappings, prices, totals, pricesArray, totalsArray)) {
            assertEquals(declaration.javaType(), declaration.type().reflectType());
            assertSame(declaration.type(), Type.of(declaration.javaType()));
        }
        assertEquals(totals.javaType(), totalsArray.type().elementType().reflectType());
        assertEquals("ok", counts.type().valueOf("[[\"ok\"]]")[0].get(0));
    }

    @Test
    public void narrowedWildcardFormatsFollowMapSlotsAndNestedElements() {
        final Type<Encoded<?>> mapping = Type.of(Encoded.class.getCanonicalName() + "<? extends Map<BooleanChar, Base64Encoded>>");
        final Encoded<?> decoded = mapping.valueOf("{\"Y\":\"AQI=\"}");
        assertArrayEquals(new byte[] { 1, 2 }, decoded.value.get(Boolean.TRUE));
        assertEquals("{\"Y\": \"AQI=\"}", mapping.stringOf(decoded));

        final Type<EncodedRows<?>> rows = Type.of(EncodedRows.class.getCanonicalName() + "<? extends List<List<Base64Encoded>>>");
        final EncodedRows<?> nested = rows.valueOf("[[\"AQI=\"]]");
        assertArrayEquals(new byte[] { 1, 2 }, nested.value.get(0).get(0));
        assertEquals("[[\"AQI=\"]]", rows.stringOf(nested));
    }

    @Test
    public void repeatedDeclarationsAreDistinctFromRepeatedInputArguments() {
        assertThrows(IllegalArgumentException.class, () -> new TypeReference<Recursive<String>>() {
        }.type());
        assertEquals(List.of(List.of(List.of(List.of(AMOUNT)))), new TypeReference<Rows<Rows<BigDecimal>>>() {
        }.type().valueOf("[[[[1.2500]]]]"));
    }

    @Test
    public void finiteTreesKeepWorkingWithRecursiveCollectionDeclarations() {
        final Tree tree = new Tree();
        tree.add(new Tree());
        final Type<Tree> handler = Type.of(Tree.class);
        assertEquals("[[]]", handler.stringOf(tree));
        assertEquals(tree, handler.valueOf("[[]]"));
        assertSame(handler, Type.of(Tree.class));

        final Sections sections = new Sections();
        sections.put("chapters", new Chapters());
        final Type<Sections> mapping = Type.of(Sections.class);
        assertEquals("{\"chapters\": []}", mapping.stringOf(sections));
        assertEquals(sections, mapping.valueOf(mapping.stringOf(sections)));
        final Chapters chapters = new Chapters();
        chapters.add(new Sections());
        assertEquals("[{}]", Type.of(Chapters.class).stringOf(chapters));
    }

    @Test
    public void xmlMetadataChecksClassParametersSeparatelyFromInheritedSlots() {
        final Type<?> prices = Type.of(Prices.class);
        final Type<?> fees = Type.of(Fees.class);
        final Type<?> rows = new TypeReference<Rows<Long>>() {
        }.type();
        final Type<?> labels = new TypeReference<Labels<Long>>() {
        }.type();

        // Fixed and generic subclasses can both have parameterized handlers.
        // The writer still needs a declaration for an application class's type arguments.
        for (int repeat = 0; repeat < 2; repeat++) {
            assertFalse(TypeFactory.needsDeclaredValueType(prices, true));
            assertTrue(TypeFactory.needsDeclaredValueType(labels, true));
            assertFalse(TypeFactory.needsDeclaredValueType(fees, true));
            assertTrue(TypeFactory.needsDeclaredValueType(rows, true));
            assertFalse(TypeFactory.needsDeclaredValueType(labels, false));
            assertFalse(TypeFactory.needsDeclaredValueType(rows, false));
        }
    }

    static Stream<Arguments> backends() {
        return XmlWrappedObjectRegressionTest.backends();
    }

    @ParameterizedTest
    @MethodSource("backends")
    public void xmlWritesTheDeclaredWrapperHandlers(final boolean abacus, final XmlParserType backend) {
        final XmlParser parser = abacus ? new AbacusXmlParserImpl(backend) : new XmlParserImpl(backend);
        for (final boolean metadata : List.of(false, true)) {
            final String text = parser.serialize(invoice(), new XmlSerConfig().setCircularReferenceSupported(true).setWriteTypeInfo(metadata));
            verify(text, parser.deserialize(text, Invoice.class));
        }
    }

    @ParameterizedTest
    @MethodSource("backends")
    public void xmlAppliesWrapperArgumentsInheritedByTheRootClass(final boolean abacus, final XmlParserType backend) {
        final XmlParser parser = abacus ? new AbacusXmlParserImpl(backend) : new XmlParserImpl(backend);
        final AmountHistory history = new AmountHistory();
        history.add(Box.of(List.of(AMOUNT)));
        final Invoices invoices = new Invoices();
        invoices.put("fee", history.get(0));

        for (final boolean metadata : List.of(false, true)) {
            final XmlSerConfig config = new XmlSerConfig().setWriteTypeInfo(metadata).setCircularReferenceSupported(true);
            final String list = parser.serialize(history, config);
            assertTrue(list.startsWith("<list>"), list);
            assertEquals(List.of(AMOUNT), parser.deserialize(list, AmountHistory.class).get(0).value, list);
            final String map = parser.serialize(invoices, config);
            assertTrue(map.startsWith("<map>"), map);
            assertEquals(List.of(AMOUNT), parser.deserialize(map, Invoices.class).get("fee").value, map);
        }
    }

    @ParameterizedTest
    @MethodSource("backends")
    public void xmlUsesDeclaredWrappersEvenWhenTheirArgumentsDoNotChangeTheFormat(final boolean abacus, final XmlParserType backend) {
        final XmlParser parser = abacus ? new AbacusXmlParserImpl(backend) : new XmlParserImpl(backend);
        final Categories categories = new Categories();
        categories.setValues(Map.of("label", Label.of("tea")));
        final Totals totals = new Totals();
        totals.setValues(List.of(Amount.of(AMOUNT)));

        for (final boolean metadata : List.of(false, true)) {
            final XmlSerConfig config = new XmlSerConfig().setWriteTypeInfo(metadata);
            final String labels = parser.serialize(categories, config);
            // An independent reader cannot rely on application type names
            // previously resolved in this writer's cache.
            assertTrue(labels.contains("<values><map"), labels);
            assertFalse(labels.contains(Label.class.getCanonicalName()), labels);
            assertTrue(labels.contains(metadata ? "<map type=\"" : "<map>"), labels);
            assertEquals("tea", parser.deserialize(labels, Categories.class).getValues().get("label").value, labels);

            final String amounts = parser.serialize(totals, config);
            assertTrue(amounts.contains("<values>[1.2500]</values>"), amounts);
            assertEquals(AMOUNT, parser.deserialize(amounts, Totals.class).getValues().get(0).value, amounts);
        }
    }

    @ParameterizedTest
    @MethodSource("backends")
    public void xmlUsesParameterizedBeanDeclarationsButKeepsClassNamesInOpenSlots(final boolean abacus, final XmlParserType backend) {
        final XmlParser parser = abacus ? new AbacusXmlParserImpl(backend) : new XmlParserImpl(backend);
        final XmlSerConfig config = new XmlSerConfig().setWriteTypeInfo(true);
        final Accounts accounts = new Accounts();
        final Inventory<Long> count = new Inventory<>();
        count.setValues(47L);
        accounts.setValues(Map.of("sale", count));
        final String text = parser.serialize(accounts, config);
        assertFalse(text.contains(Inventory.class.getCanonicalName()), text);
        assertEquals(47L, parser.deserialize(text, Accounts.class).getValues().get("sale").getValues(), text);

        final Catalogue prices = new Catalogue();
        prices.setValues(new Reversed<>());
        prices.getValues().put("sale", 47L);
        final String pricesText = parser.serialize(prices, config);
        assertFalse(pricesText.contains(Reversed.class.getCanonicalName()), pricesText);
        assertEquals(Map.of("sale", 47L), parser.deserialize(pricesText, Catalogue.class).getValues(), pricesText);

        final Inventory<String> label = new Inventory<>();
        label.setValues("tea");
        final Mixed mixed = new Mixed();
        mixed.setValues(Map.of("label", label));
        final Set<Class<?>> types = Set.of(Mixed.class, Inventory.class);
        final XmlParser reader = abacus ? new AbacusXmlParserImpl(backend, null, null, types) : new XmlParserImpl(backend, null, null, types);
        final String open = parser.serialize(mixed, config);
        assertTrue(open.contains("type=\"" + Inventory.class.getCanonicalName() + "\""), open);
        final Inventory<?> value = assertInstanceOf(Inventory.class, reader.deserialize(open, Mixed.class).getValues().get("label"), open);
        assertEquals("tea", value.getValues(), open);
    }

    @ParameterizedTest
    @MethodSource("backends")
    public void xmlKeepsAContainerClassInAnObjectSlotWhileUsingItsInheritedHandlers(final boolean abacus, final XmlParserType backend) {
        final Set<Class<?>> types = Set.of(Inventory.class, AmountHistory.class, Invoices.class, Box.class);
        final XmlParser parser = abacus ? new AbacusXmlParserImpl(backend, null, null, types) : new XmlParserImpl(backend, null, null, types);
        final XmlSerConfig config = new XmlSerConfig().setWriteTypeInfo(true);
        final AmountHistory history = new AmountHistory();
        history.add(Box.of(List.of(AMOUNT)));
        final Invoices invoices = new Invoices();
        invoices.put("sale", history.get(0));

        final Inventory<Object> mixed = new Inventory<>();
        mixed.setValues(history);
        final String listText = parser.serialize(mixed, config);
        assertTrue(listText.contains(AmountHistory.class.getCanonicalName()), listText);
        final AmountHistory decoded = assertInstanceOf(AmountHistory.class, parser.deserialize(listText, Inventory.class).getValues(), listText);
        assertEquals(List.of(AMOUNT), decoded.get(0).value);

        mixed.setValues(invoices);
        final String mapText = parser.serialize(mixed, config);
        assertTrue(mapText.contains(Invoices.class.getCanonicalName()), mapText);
        final Invoices totals = assertInstanceOf(Invoices.class, parser.deserialize(mapText, Inventory.class).getValues(), mapText);
        assertEquals(List.of(AMOUNT), totals.get("sale").value);
    }

    @ParameterizedTest
    @MethodSource("backends")
    public void xmlReadsPreviousObjectSlotsAndReportsInheritedSlots(final boolean abacus, final XmlParserType backend) {
        final XmlParser parser = abacus ? new AbacusXmlParserImpl(backend) : new XmlParserImpl(backend);
        final Stock data = new Stock();
        data.setValues(new Names());
        data.getValues().add("tea");
        data.setNotes(new Notes());
        data.getNotes().put("tea", "green");

        final String text = parser.serialize(data, new XmlSerConfig().setWriteTypeInfo(true));
        final String listType = Names.class.getCanonicalName() + "&lt;String&gt;";
        final String mapType = Notes.class.getCanonicalName() + "&lt;String, String&gt;";
        assertTrue(text.contains("type=\"" + listType + "\""), text);
        assertTrue(text.contains("type=\"" + mapType + "\""), text);

        final String previous = text.replace(listType, Names.class.getCanonicalName() + "&lt;Object&gt;")
                .replace(mapType, Notes.class.getCanonicalName() + "&lt;Object, Object&gt;");
        for (final String document : List.of(previous, text)) {
            final Stock result = parser.deserialize(document, Stock.class);
            assertEquals(Names.class, result.getValues().getClass(), document);
            assertEquals(Notes.class, result.getNotes().getClass(), document);
            assertEquals(List.of("tea"), result.getValues(), document);
            assertEquals(Map.of("tea", "green"), result.getNotes(), document);
        }
    }

    @ParameterizedTest
    @MethodSource("backends")
    public void xmlReadsWildcardAndTupleSlotsFromTheirProperty(final boolean abacus, final XmlParserType backend) {
        final XmlParser parser = abacus ? new AbacusXmlParserImpl(backend) : new XmlParserImpl(backend);
        final XmlSerConfig config = new XmlSerConfig().setWriteTypeInfo(true);
        final Counts counts = new Counts();
        counts.setValues(List.of(41L));
        final String numbers = parser.serialize(counts, config);
        assertEquals(List.of(41L), parser.deserialize(numbers, Counts.class).getValues(), numbers);

        final Offers offers = new Offers();
        offers.setValues(Map.of("sale", Pair.of(51L, "tea")));
        final String pairs = parser.serialize(offers, config);
        final Pair<Long, String> offer = parser.deserialize(pairs, Offers.class).getValues().get("sale");
        assertEquals(51L, offer.left(), pairs);
        assertEquals("tea", offer.right(), pairs);
    }

    @Test
    public void jsonWritesTheDeclaredWrapperHandlers() {
        final JsonParser parser = ParserFactory.createJsonParser();
        for (final boolean circular : List.of(false, true)) {
            final String text = parser.serialize(invoice(), new JsonSerConfig().setCircularReferenceSupported(circular));
            verify(text, parser.deserialize(text, Invoice.class));
        }
    }

    private static Invoice invoice() {
        final Invoice invoice = new Invoice();
        final Box<List<BigDecimal>> fee = Box.of(Arrays.asList(AMOUNT, null));
        invoice.setValues(Arrays.asList(fee, null, fee));
        invoice.setLabels(Map.of("fee", fee));
        invoice.setCodes(Map.of("new", new byte[] { 1, 2 }));
        return invoice;
    }

    private static void verify(final String text, final Invoice invoice) {
        assertTrue(text.contains("AQI="), text);
        assertArrayEquals(new byte[] { 1, 2 }, invoice.getCodes().get("new"), text);
        assertEquals(3, invoice.getValues().size(), text);
        assertNull(invoice.getValues().get(1), text);
        for (final Box<List<BigDecimal>> fee : List.of(invoice.getValues().get(0), invoice.getValues().get(2), invoice.getLabels().get("fee"))) {
            assertInstanceOf(BigDecimal.class, fee.value.get(0), text);
            assertEquals(Arrays.asList(AMOUNT, null), fee.value, text);
        }
    }

    public static class Inventory<T> {
        private T values;

        public T getValues() {
            return values;
        }

        public void setValues(final T values) {
            this.values = values;
        }
    }

    public static final class Invoice extends Inventory<List<Box<List<BigDecimal>>>> {
        private Map<String, Box<List<BigDecimal>>> labels;
        @com.landawn.abacus.annotation.Type(name = "Map<String, Base64Encoded>")
        private Map<String, byte[]> codes;

        public Map<String, Box<List<BigDecimal>>> getLabels() {
            return labels;
        }

        public void setLabels(final Map<String, Box<List<BigDecimal>>> labels) {
            this.labels = labels;
        }

        public Map<String, byte[]> getCodes() {
            return codes;
        }

        public void setCodes(final Map<String, byte[]> codes) {
            this.codes = codes;
        }
    }

    public static class Ledger<K> {
        public final class Amounts extends ArrayList<K> {
            private static final long serialVersionUID = 1L;
        }

        public class Entries<V> extends LinkedHashMap<K, V> {
            private static final long serialVersionUID = 1L;
        }
    }

    public static final class Orders extends Ledger<Long>.Entries<BigDecimal> {
        private static final long serialVersionUID = 1L;

        public Orders() {
            new Ledger<Long>().super();
        }
    }

    public static final class Attachments extends ArrayList<byte[]> {
        private static final long serialVersionUID = 1L;
    }

    public static final class ByFlag extends LinkedHashMap<Boolean, byte[]> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Buckets<T> extends ArrayList<List<? super T[]>> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Amounts<V> extends LinkedMultiValueMap<String, V> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Daily extends LinkedMultiValueMap<String, BigDecimal> {
        private static final long serialVersionUID = 1L;
    }

    public static final class MultiResult<V, K> extends LinkedMultiValueMap<K, V> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Packed<T extends MultiResult<byte[], Boolean>> {
        @JsonXmlValue
        private final T value;

        private Packed(final T value) {
            this.value = value;
        }

        @JsonXmlCreator
        public static <T extends MultiResult<byte[], Boolean>> Packed<T> of(final T value) {
            return new Packed<>(value);
        }
    }

    public static final class OrderBook extends Inventory<Amounts<BigDecimal>> {
        private Daily daily;
        private MultiValueMap<String, BigDecimal> pending;
        private Map<String, List<BigDecimal>> byName;

        public Daily getDaily() {
            return daily;
        }

        public void setDaily(final Daily daily) {
            this.daily = daily;
        }

        public MultiValueMap<String, BigDecimal> getPending() {
            return pending;
        }

        public void setPending(final MultiValueMap<String, BigDecimal> pending) {
            this.pending = pending;
        }

        public Map<String, List<BigDecimal>> getByName() {
            return byName;
        }

        public void setByName(final Map<String, List<BigDecimal>> byName) {
            this.byName = byName;
        }
    }

    public static final class Prices extends ArrayList<BigDecimal> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Fees extends LinkedHashMap<String, BigDecimal> {
        private static final long serialVersionUID = 1L;
    }

    public static final class PriceIndex extends LinkedHashMap<Prices, Fees> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Labels<V> extends LinkedHashMap<String, V> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Reversed<V, K> extends LinkedHashMap<K, V> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Rows<V> extends ArrayList<List<V>> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Codes<T> extends ArrayList<String> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Recursive<T> extends ArrayList<Recursive<T[]>> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Tree extends ArrayList<Tree> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Sections extends LinkedHashMap<String, Chapters> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Chapters extends ArrayList<Sections> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Box<T> {
        @JsonXmlValue
        private final T value;

        private Box(final T value) {
            this.value = value;
        }

        @JsonXmlCreator
        public static <T> Box<T> of(final T value) {
            return new Box<>(value);
        }
    }

    public static final class AmountHistory extends ArrayList<Box<List<BigDecimal>>> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Invoices extends LinkedHashMap<String, Box<List<BigDecimal>>> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Names extends ArrayList<String> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Notes extends LinkedHashMap<String, String> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Stock extends Inventory<Names> {
        private Notes notes;

        public Notes getNotes() {
            return notes;
        }

        public void setNotes(final Notes notes) {
            this.notes = notes;
        }
    }

    public static final class Accounts extends Inventory<Map<String, Inventory<Long>>> {
    }

    public static final class Catalogue extends Inventory<Reversed<Long, String>> {
    }

    public static final class Mixed extends Inventory<Map<String, Object>> {
    }

    public static final class Counts extends Inventory<List<? extends Long>> {
    }

    public static final class Offers extends Inventory<Map<String, Pair<Long, String>>> {
    }

    public static final class Categories extends Inventory<Map<String, Label<Long>>> {
    }

    public static final class Totals extends Inventory<List<Amount<BigDecimal>>> {
    }

    public static final class Label<T> {
        @JsonXmlValue
        private final String value;

        private Label(final String value) {
            this.value = value;
        }

        @JsonXmlCreator
        public static <T> Label<T> of(final String value) {
            return new Label<>(value);
        }
    }

    public static final class Amount<T extends BigDecimal> {
        @JsonXmlValue
        private final T value;

        private Amount(final T value) {
            this.value = value;
        }

        @JsonXmlCreator
        public static <T extends BigDecimal> Amount<T> of(final T value) {
            return new Amount<>(value);
        }
    }

    public static final class Coded<T extends Codes<BigDecimal>> {
        @JsonXmlValue
        private final T value;

        private Coded(final T value) {
            this.value = value;
        }

        @JsonXmlCreator
        public static <T extends Codes<BigDecimal>> Coded<T> of(final T value) {
            return new Coded<>(value);
        }
    }

    public static final class Encoded<T extends Reversed<byte[], Boolean>> {
        @JsonXmlValue
        private final T value;

        private Encoded(final T value) {
            this.value = value;
        }

        @JsonXmlCreator
        public static <T extends Reversed<byte[], Boolean>> Encoded<T> of(final T value) {
            return new Encoded<>(value);
        }
    }

    public static final class EncodedRows<T extends Rows<byte[]>> {
        @JsonXmlValue
        private final T value;

        private EncodedRows(final T value) {
            this.value = value;
        }

        @JsonXmlCreator
        public static <T extends Rows<byte[]>> EncodedRows<T> of(final T value) {
            return new EncodedRows<>(value);
        }
    }
}
