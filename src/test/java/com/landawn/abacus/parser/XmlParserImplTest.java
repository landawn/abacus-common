package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.Writer;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.xml.sax.helpers.AttributesImpl;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.annotation.JsonXmlField;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.type.AbstractStringType;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.BufferedXmlWriter;
import com.landawn.abacus.util.DateTimeFormat;
import com.landawn.abacus.util.MapEntity;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.NamingPolicy;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.Tuple;
import com.landawn.abacus.util.Tuple.Tuple2;
import com.landawn.abacus.util.TypeReference;
import com.landawn.abacus.util.u.Nullable;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalInt;

import lombok.Data;
import lombok.NoArgsConstructor;

public class XmlParserImplTest extends TestBase {

    @Test
    public void rawJsonPayloadPreservesMixedLineEndings() {
        final RawXmlBean bean = new RawXmlBean();
        bean.setPayload("{\r\n\"id\":1,\r\"name\":\"A&B\"\n}");

        for (final XmlParser parser : java.util.List.of(ParserFactory.createXmlStAXParser(), ParserFactory.createXmlDOMParser(),
                ParserFactory.createAbacusXmlStAXParser(), ParserFactory.createAbacusXmlDOMParser(), ParserFactory.createAbacusXmlSAXParser())) {
            Assertions.assertEquals(bean.getPayload(), parser.deserialize(parser.serialize(bean), RawXmlBean.class).getPayload());
        }
    }

    @Test
    public void plainXmlTypeNamesResolveLikeNestedTypeArguments() {
        for (final Class<?> type : List.of(java.time.MonthDay.class, java.time.Period.class, java.time.ZoneId.class, java.time.ZoneOffset.class,
                java.util.Locale.class, java.util.concurrent.atomic.AtomicReference.class, java.util.concurrent.CopyOnWriteArrayList.class,
                java.util.concurrent.CopyOnWriteArraySet.class, java.util.concurrent.PriorityBlockingQueue.class,
                java.util.concurrent.ConcurrentSkipListSet.class, java.util.Hashtable.class, java.util.WeakHashMap.class, java.util.Properties.class,
                java.util.concurrent.ConcurrentNavigableMap.class, java.util.concurrent.ConcurrentSkipListMap.class)) {
            final String name = type.getSimpleName();
            assertSame(type, staxParser.resolveTypeAttribute(name).javaType(), name);
            assertSame(type, staxParser.resolveTypeAttribute("List<" + name + ">").elementType().javaType(), name);
        }

        for (final XmlParser parser : List.of(staxParser, domParser, ParserFactory.createAbacusXmlStAXParser(), ParserFactory.createAbacusXmlDOMParser(),
                ParserFactory.createAbacusXmlSAXParser())) {
            final List<?> values = parser.deserialize("<list type=\"CopyOnWriteArrayList\"><e>text</e></list>", List.class);
            assertSame(java.util.concurrent.CopyOnWriteArrayList.class, values.getClass());
            assertEquals(List.of("text"), values);
        }
    }

    @Test
    public void compactXmlInputUsesTheTypesItChecked() {
        class Options extends XmlDeserConfig {
            @Override
            public <T> Type<T> getElementType() {
                final Type<T> type = super.getElementType();
                setElementType((Type<?>) null);
                return type;
            }

            @Override
            public <T> Type<T> getMapValueType() {
                final Type<T> type = super.getMapValueType();
                setMapValueType((Type<?>) null);
                return type;
            }
        }

        final XmlDeserConfig read = new Options().setElementType(Long.class).setMapValueType(String.class);
        final JsonDeserConfig compact = AbstractXmlParser.compactJsonConfig(read);
        assertSame(Long.class, compact.getElementType().javaType());
        assertSame(String.class, compact.getMapValueType().javaType());

        final Type<?> list = Type.of("List<Object[]>");
        final Object result = AbstractXmlParser.readContainerText("[[1]]", list, List.class, read.setElementType(Long.class));
        assertArrayEquals(new Object[] { 1L }, (Object[]) ((List<?>) result).get(0));

        final Type<?> map = Type.of("Map<String, Object>");
        final Type<?> refined = AbstractXmlParser.withSlotMapTypes(map, map, read.setMapValueType(Long.class));
        assertSame(Long.class, refined.parameterTypes().get(1).javaType());
    }

    @Test
    public void embeddedJsonKeepsTheOptionThatSelectedTheCustomConfig() {
        final XmlSerConfig write = new XmlSerConfig() {
            @Override
            public boolean isWriteLongAsString() {
                final boolean enabled = super.isWriteLongAsString();
                setWriteLongAsString(false);
                return enabled;
            }
        };
        assertTrue(staxParser.getJSC(write.setWriteLongAsString(true)).isWriteLongAsString());
    }

    @Test
    public void xmlBeanKeepsItsOpeningTagStyleAndIndentation() {
        for (final XmlParser parser : List.of(staxParser, ParserFactory.createAbacusXmlStAXParser())) {
            final XmlSerConfig config = new XmlSerConfig() {
                @Override
                public boolean isPrettyFormat() {
                    final boolean enabled = super.isPrettyFormat();
                    setPrettyFormat(true);
                    return enabled;
                }

                @Override
                public boolean isTagByPropertyName() {
                    final boolean enabled = super.isTagByPropertyName();
                    setTagByPropertyName(false);
                    return enabled;
                }
            };
            final TestBean bean = new TestBean("tea", 5);
            assertEquals(parser.serialize(bean), parser.serialize(bean, config));
        }
    }

    @com.landawn.abacus.annotation.AccessFieldByMethod
    public static class ChangingPrettyFormat {
        private final XmlSerConfig config = new XmlSerConfig();
        private TestBean child = new TestBean("tea", 5);

        public TestBean getChild() {
            config.setPrettyFormat(true);
            return child;
        }

        public void setChild(final TestBean child) {
            this.child = child;
        }
    }

    @Test
    public void getterChangingPrettyPrintCannotInsertNullTextInItsParent() {
        for (final XmlParser parser : List.of(staxParser, ParserFactory.createAbacusXmlStAXParser())) {
            final ChangingPrettyFormat bean = new ChangingPrettyFormat();
            for (final Object value : List.of(bean, List.of(bean, "tail"), new Object[] { bean, "tail" }, Map.of("value", bean))) {
                final String xml = parser.serialize(value, bean.config.setPrettyFormat(false));
                assertTrue(bean.config.isPrettyFormat(), xml);
                assertFalse(xml.contains("null"), xml);
            }
        }
    }

    @Test
    public void streamPropertyJoinsFragmentsSeparatedByCommentsOnAnUnfilteredReader() throws Exception {
        final String xml = "<testBean><name>one<!-- gap -->two<?test ok?>three</name><age>5</age></testBean>";
        for (final AbstractNativeXmlParser parser : List.of(staxParser, new AbacusXmlParserImpl(XmlParserType.StAX))) {
            final XMLStreamReader reader = XMLInputFactory.newFactory().createXMLStreamReader(new StringReader(xml));
            try {
                AbstractXmlParser.moveToRootElement(reader);
                final TestBean bean = parser.readByStreamParser(reader, new XmlDeserConfig(), Type.of(TestBean.class));
                assertEquals("onetwothree", bean.getName());
                assertEquals(5, bean.getAge());
                assertEquals(XMLStreamConstants.END_ELEMENT, reader.getEventType());
                assertEquals("testBean", reader.getLocalName());
            } finally {
                reader.close();
            }
        }
    }

    @Test
    public void ignoredMapEntriesStillCountAsChildrenWhenDecidingWhetherToReadCompactText() {
        final XmlDeserConfig config = new XmlDeserConfig().setIgnoredPropNames(Map.class, Set.of("ignored"));
        for (final XmlParser parser : List.of(staxParser, domParser)) {
            final String xml = "<map><ignored><nested>skip me</nested></ignored>{\"other\":5}</map>";
            assertEquals(Map.of(), parser.deserialize(xml, config, Map.class));
            assertEquals(Map.of("other", 5), parser.deserialize("<map>{\"other\":5}</map>", config, Map.class));
        }
    }

    @Test
    public void xmlChildrenUseTheConfiguredTypeThatSelectedTheSlot() {
        class Options extends XmlDeserConfig {
            @Override
            public <T> Type<T> getMapValueType() {
                final Type<T> type = super.getMapValueType();
                setMapValueType((Type<?>) null);
                return type;
            }

            @Override
            public <T> Type<T> getElementType() {
                final Type<T> type = super.getElementType();
                setElementType((Type<?>) null);
                return type;
            }
        }

        for (final XmlParser parser : List.of(staxParser, domParser, new AbacusXmlParserImpl(XmlParserType.StAX), new AbacusXmlParserImpl(XmlParserType.DOM),
                new AbacusXmlParserImpl(XmlParserType.SAX))) {
            final XmlDeserConfig config = new Options().setMapValueType(Long.class);
            final String map = parser instanceof AbacusXmlParserImpl ? "<map><entry><key>key</key><value>5</value></entry></map>" : "<map><key>5</key></map>";
            assertEquals(Map.of("key", 5L), parser.deserialize(map, config, Map.class));
            assertEquals(List.of(5L), parser.deserialize("<list><e>5</e></list>", config.setElementType(Long.class), List.class));
            assertArrayEquals(new Object[] { 5L }, parser.deserialize("<array><e>5</e></array>", config.setElementType(Long.class), Object[].class));
        }
    }

    @Test
    public void compactContainerReadsConstructOnlyTheReturnedValue() {
        final Type<CountingList> list = Type.of(CountingList.class);
        final Type<CountingMap> map = Type.of(CountingMap.class);
        for (final XmlParser parser : List.of(staxParser, domParser)) {
            CountingList.constructions.set(0);
            assertEquals(List.of(1, 2), parser.deserialize("<list>[1,2]</list>", list));
            assertEquals(1, CountingList.constructions.get());

            CountingMap.constructions.set(0);
            assertEquals(Map.of("a", 1), parser.deserialize("<map>{\"a\":1}</map>", map));
            assertEquals(1, CountingMap.constructions.get());
        }
    }

    public static final class CountingList extends ArrayList<Integer> {
        private static final long serialVersionUID = 1L;
        private static final AtomicInteger constructions = new AtomicInteger();

        public CountingList() {
            constructions.incrementAndGet();
        }
    }

    public static final class CountingMap extends LinkedHashMap<String, Integer> {
        private static final long serialVersionUID = 1L;
        private static final AtomicInteger constructions = new AtomicInteger();

        public CountingMap() {
            constructions.incrementAndGet();
        }
    }

    @Test
    public void nestedCopyOnWriteListConvertsElementsInPlace() {
        final java.util.List<Object> values = new java.util.concurrent.CopyOnWriteArrayList<>(java.util.List.of(1L, "2", 3));
        final Object[] container = { values };
        AbstractXmlParser.typeNestedOpenComponents(container, Type.of("List<Object>[]"), Type.of(Long.class));
        Assertions.assertSame(values, container[0]);
        Assertions.assertEquals(java.util.List.of(1L, 2L, 3L), values);
    }

    @Test
    public void staxFilterSetupKeepsPrimaryFailureWhenCloseFails() {
        final IllegalStateException closeFailure = new IllegalStateException("close");
        final javax.xml.stream.XMLStreamReader reader = new javax.xml.stream.util.StreamReaderDelegate() {
            @Override
            public void close() {
                throw closeFailure;
            }
        };
        final IllegalArgumentException failure = Assertions.assertThrows(IllegalArgumentException.class, () -> AbstractXmlParser.filterReader(reader, null));
        Assertions.assertArrayEquals(new Throwable[] { closeFailure }, failure.getSuppressed());
    }

    private static java.util.Set<Class<?>> approvedTypes() {
        final java.util.Set<Class<?>> types = new java.util.HashSet<>(java.util.Arrays.asList(XmlParserImplTest.class.getDeclaredClasses()));
        types.add(java.time.DayOfWeek.class);
        return types;
    }

    private XmlParserImpl staxParser;

    private XmlParserImpl domParser;

    @TempDir
    Path tempDir;

    @BeforeEach
    public void setUp() {
        staxParser = new XmlParserImpl(XmlParserType.StAX, null, null, approvedTypes());
        domParser = new XmlParserImpl(XmlParserType.DOM, null, null, approvedTypes());
    }

    @Data
    @NoArgsConstructor
    public static class TestBean {
        private String name;
        private int age;
        private boolean active;
        private List<String> tags;
        private Map<String, String> attributes;
        private TestBean nested;
        private List<TestBean> moreNested;

        @JsonXmlField(ignore = true)
        private String ignoredField;

        @JsonXmlField(name = "customName")
        private String renamedField;

        public TestBean(String name, int age) {
            this.name = name;
            this.age = age;
        }
    }

    @Data
    public static class RawXmlBean {
        private String name;

        @JsonXmlField(isJsonRawValue = true)
        private String payload;
    }

    @Data
    public static class CircularRefBean {
        private String name;
        private CircularRefBean reference;
    }

    public static class EmptyBean {
    }

    /** Review fixes 2026-09-06: a bean whose properties are all {@code null} by default (P5-01). */
    @Data
    public static class NullableOnlyBean {
        private String a;
        private String b;
    }

    /** Review fixes 2026-09-06: outer bean for the empty-nested-bean round trip (P5-01/P5-02). */
    @Data
    public static class OuterBean {
        private String name;
        private NullableOnlyBean inner;
        private List<NullableOnlyBean> inners;
        private Map<String, Integer> map;
        private List<String> strs;
        private String tail;
    }

    /** Review fixes 2026-09-06: mixed (bean + scalar) array and collection properties (P5-05). */
    @Data
    public static class MixedBean {
        private Object[] objs;
        private List<Object> los;
    }

    /** Review fixes 2026-09-06: a map property whose keys are not valid XML element names (P5-08). */
    @Data
    public static class MapKeyBean {
        private Map<Integer, String> byId;
    }

    /** Review fixes 2026-09-06: optional/nullable and tuple-like properties (T6-02). */
    @Data
    public static class OptionalBean {
        private Optional<String> os;
        private Optional<Integer> oi;
        private OptionalInt oi2;
        private Nullable<String> n;
        private Pair<String, Integer> p;
        private Tuple2<String, Integer> t;
    }

    @Data
    public static class PrimitiveBean {
        private byte byteVal;
        private short shortVal;
        private int intVal;
        private long longVal;
        private float floatVal;
        private double doubleVal;
        private boolean booleanVal;
        private char charVal;
    }

    @SuppressWarnings("unchecked")
    private static Type<Object> runtimeType(final Object value) {
        return (Type<Object>) (Type<?>) N.typeOf(value.getClass());
    }

    private static Document document(final String xml) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes()));
    }

    // R4-01: an adopted type attribute naming a class whose codec cannot read text at all (Number) is a document error reported as
    // ParsingException naming the attribute on the standard StAX and DOM readers too (the StAX reader leaked the codec's
    // UnsupportedOperationException from its text path, the DOM reader through the shared property reader), at a bean property, a map
    // value and a list item; value errors of working codecs keep the codec's own exception, and a working codec still converts
    @Test
    public void testAdoptedTypeAttribute_unreadableCodecIsParsingExceptionOnBothBackends() {
        final String holderTag = "<r4OpenHolder type=\"" + R4OpenHolder.class.getCanonicalName() + "\">";
        final Type<R4OpenHolder> holderType = Type.of(R4OpenHolder.class);
        final Type<Map<String, Object>> stringMapType = Type.of("Map<String, Object>");
        final Type<List<Object>> listType = Type.of("List<Object>");
        final String expectedMessage = "XML type attribute 'Number' names java.lang.Number, whose values cannot be read from element text";
        final String[] documents = { holderTag + "<open type=\"Number\">5</open></r4OpenHolder>",
                "<map type=\"HashMap&lt;String, Object&gt;\"><k type=\"Number\">5</k></map>",
                "<list type=\"ArrayList&lt;Object&gt;\"><e type=\"Number\">5</e></list>" };
        final Type<?>[] types = { holderType, stringMapType, listType };

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final String label = parser == staxParser ? "StAX" : "DOM";
            for (int i = 0; i < documents.length; i++) {
                final String document = documents[i];
                final Type<?> type = types[i];
                final ParsingException e = Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(document, type), label + " " + document);
                Assertions.assertEquals(expectedMessage, e.getMessage(), label + " " + document);
                Assertions.assertInstanceOf(UnsupportedOperationException.class, e.getCause(), label + " " + document);
            }
            Assertions.assertThrows(NumberFormatException.class,
                    () -> parser.deserialize(holderTag + "<open type=\"Long\">x</open></r4OpenHolder>", holderType), label);
            Assertions.assertThrows(IllegalArgumentException.class,
                    () -> parser.deserialize(holderTag + "<open type=\"Timestamp\">5</open></r4OpenHolder>", holderType), label);
            Assertions.assertEquals(5L, parser.deserialize(holderTag + "<open type=\"Long\">5</open></r4OpenHolder>", holderType).getOpen(), label);
            Assertions.assertEquals("5", parser.deserialize(holderTag + "<open type=\"CharSequence\">5</open></r4OpenHolder>", holderType).getOpen(), label);
            Assertions.assertInstanceOf(java.util.Calendar.class,
                    parser.deserialize(holderTag + "<open type=\"Calendar\">2024-01-02T03:04:05Z</open></r4OpenHolder>", holderType).getOpen(), label);
        }
    }

    @Test
    public void testConstructor() {
        Assertions.assertNotNull(new XmlParserImpl(XmlParserType.StAX, null, null, approvedTypes()));
        Assertions.assertNotNull(new XmlParserImpl(XmlParserType.DOM, null, null, approvedTypes()));
        XmlSerConfig xsc = new XmlSerConfig();
        XmlDeserConfig xdc = new XmlDeserConfig();
        Assertions.assertNotNull(new XmlParserImpl(XmlParserType.StAX, xsc, xdc));
        Assertions.assertNotNull(new XmlParserImpl(XmlParserType.DOM, xsc, xdc));
    }

    // deserialize

    @Test
    public void testDeserialize() {
        Assertions.assertNull(staxParser.deserialize("", null, TestBean.class));
        Assertions.assertNull(domParser.deserialize("", null, TestBean.class));
        Assertions.assertNull(staxParser.deserialize((String) null, null, TestBean.class));
        Assertions.assertNull(domParser.deserialize((String) null, null, TestBean.class));

        String xml = "<TestBean><name>John</name><age>30</age><active>true</active></TestBean>";
        for (XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            TestBean result = parser.deserialize(xml, null, TestBean.class);
            Assertions.assertEquals("John", result.getName());
            Assertions.assertEquals(30, result.getAge());
            Assertions.assertTrue(result.isActive());
        }

        xml = "<TestBean><name>Jane</name><age>25</age>" + "<tags>[\"tag1\",\"tag2\",\"tag3\"]</tags>"
                + "<attributes><map><key1>value1</key1><key2>value2</key2></map></attributes></TestBean>";
        TestBean result = staxParser.deserialize(xml, null, TestBean.class);
        Assertions.assertEquals("Jane", result.getName());
        Assertions.assertEquals(3, result.getTags().size());
        Assertions.assertEquals("value1", result.getAttributes().get("key1"));

        result = domParser.deserialize(
                "<testBean><name>Parent</name><age>40</age><nested><testBean><name>Child</name><age>10</age></testBean></nested></testBean>", null,
                TestBean.class);
        Assertions.assertEquals("Parent", result.getName());
        Assertions.assertEquals("Child", result.getNested().getName());
        Assertions.assertEquals(10, result.getNested().getAge());

        Integer[] array = staxParser.deserialize("<array>[1,2,3,4,5]</array>", null, Integer[].class);
        Assertions.assertEquals(5, array.length);
        Assertions.assertEquals(1, array[0]);
        Assertions.assertEquals(5, array[4]);

        List<String> list = staxParser.deserialize("<list>[\"apple\",\"banana\",\"cherry\"]</list>", null, List.class);
        Assertions.assertEquals(3, list.size());
        Assertions.assertTrue(list.contains("apple"));

        Map<String, Integer> map = staxParser.deserialize("<map><one>1</one><two>2</two><three>3</three></map>", null, Map.class);
        Assertions.assertEquals("1", map.get("one"));
        Assertions.assertEquals("3", map.get("three"));

        MapEntity entity = staxParser.deserialize("<TestEntity><prop1>value1</prop1><prop2>123</prop2><prop3>true</prop3></TestEntity>", null, MapEntity.class);
        Assertions.assertEquals("TestEntity", entity.entityName());
        Assertions.assertEquals("value1", entity.get("prop1"));

        PrimitiveBean primitives = staxParser.deserialize("<PrimitiveBean>" + "<byteVal>127</byteVal>" + "<shortVal>32767</shortVal>"
                + "<intVal>2147483647</intVal>" + "<longVal>9223372036854775807</longVal>" + "<floatVal>3.14</floatVal>" + "<doubleVal>2.71828</doubleVal>"
                + "<booleanVal>true</booleanVal>" + "<charVal>A</charVal>" + "</PrimitiveBean>", null, PrimitiveBean.class);
        Assertions.assertEquals((byte) 127, primitives.getByteVal());
        Assertions.assertEquals(2147483647, primitives.getIntVal());
        Assertions.assertEquals(9223372036854775807L, primitives.getLongVal());
        Assertions.assertEquals(3.14f, primitives.getFloatVal(), 0.001);
        Assertions.assertEquals(2.71828, primitives.getDoubleVal(), 0.00001);
        Assertions.assertTrue(primitives.isBooleanVal());
        Assertions.assertEquals('A', primitives.getCharVal());

        result = staxParser.deserialize("<TestBean><name>TypeAnnot</name><age>99</age></TestBean>", null, TestBean.class);
        Assertions.assertEquals("TypeAnnot", result.getName());

        final String unmatchedXml = "<TestBean><name>John</name><age>30</age><unknownProp>value</unknownProp></TestBean>";
        Assertions.assertThrows(ParsingException.class,
                () -> staxParser.deserialize(unmatchedXml, XmlDeserConfig.create().setIgnoreUnmatchedProperty(false), TestBean.class));
        result = staxParser.deserialize(unmatchedXml, XmlDeserConfig.create().setIgnoreUnmatchedProperty(true), TestBean.class);
        Assertions.assertEquals("John", result.getName());

        Assertions.assertThrows(Exception.class, () -> staxParser.deserialize("<TestBean><name>Unclosed", null, TestBean.class));
        Assertions.assertThrows(Exception.class, () -> domParser.deserialize("<TestBean><name>Unclosed", null, TestBean.class));
        Assertions.assertThrows(ParsingException.class, () -> staxParser.deserialize("<AtomicInteger>123</AtomicInteger>", null, AtomicInteger.class));
    }

    // G134-01: a collection's type attribute (type="LinkedHashSet<Object>", "ArrayList<Object>") must not erase a declared Optional/Nullable
    // element type either, at the root or as a map value: the elements are written as the values they hold (<set>[1, 2]</set>), so
    // without the declared wrapper they came back unwrapped ([1, 2] instead of [Optional[1], Optional[2]]). An Optional<Object> argument
    // counts as information although its own argument is Object.
    @Test
    public void testDeserialize_collectionTypeAttributeKeepsDeclaredOptionalElements() {
        final XmlSerConfig typeInfo = XmlSerConfig.create().setWriteTypeInfo(true);
        final String setXml = staxParser.serialize(new java.util.LinkedHashSet<>(List.of(java.util.Optional.of(1), java.util.Optional.of(2))), typeInfo);
        final String listXml = staxParser.serialize(new ArrayList<>(List.of(java.util.Optional.of(5), java.util.Optional.of("s"))), typeInfo);
        final String valueXml = staxParser.serialize(g134Map("k", new ArrayList<>(List.of(java.util.Optional.of(5), java.util.Optional.of("s")))), typeInfo);

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final java.util.Set<Object> set = parser.deserialize(setXml, null, Type.of("Set<java.util.Optional<Object>>"));
            Assertions.assertEquals(java.util.Set.of(java.util.Optional.of(1), java.util.Optional.of(2)), set, g134Name(parser) + " " + setXml);
            Assertions.assertTrue(set instanceof java.util.LinkedHashSet, g134Name(parser) + " " + set.getClass().getName());

            Assertions.assertEquals(List.of(Nullable.of(5), Nullable.of("s")),
                    parser.deserialize(listXml, null, Type.of("List<" + G134_NULLABLE + "<Object>>")), g134Name(parser) + " " + listXml);
            Assertions.assertEquals(Map.of("k", List.of(java.util.Optional.of(5), java.util.Optional.of("s"))),
                    parser.deserialize(valueXml, null, Type.of("Map<String, List<java.util.Optional<Object>>>")), g134Name(parser) + " " + valueXml);
        }
    }

    // G114-04: DOM started the root with the configured element type as the declared type, so a List<Integer> element type
    // was applied one level too deep: <list><list>[1, 2]</list></list> failed with NumberFormatException (StAX reads [[1, 2]]).
    @Test
    public void testDeserialize_domRootConfiguredContainerElementType() {
        final XmlDeserConfig config = XmlDeserConfig.create().setElementType(Type.of("List<Integer>"));
        final String listXml = staxParser.serialize(List.of(List.of(1, 2)));
        final String arrayXml = staxParser.serialize(new Object[] { List.of(1, 2) });

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            Assertions.assertEquals(List.of(List.of(1, 2)), parser.deserialize(listXml, config, List.class), listXml);

            final Object[] array = parser.deserialize(arrayXml, config, Object[].class);
            Assertions.assertEquals(1, array.length, arrayXml);
            Assertions.assertEquals(List.of(1, 2), array[0], arrayXml);
        }
    }

    // G114-04/G115-02 completed for a MapEntity root (an Object or MapEntity target): DOM took the value type of a configured
    // Map<K, V> element type for the root entity's own properties, so "x" failed with NumberFormatException and "1" became 1.
    @Test
    public void testDeserialize_domRootMapEntityIgnoresConfiguredMapElementType() {
        final String xml = "<row><a>x</a><b>1</b></row>";
        final XmlDeserConfig config = XmlDeserConfig.create().setElementType(Type.of("Map<String, Integer>"));

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            for (final Class<?> targetClass : new Class<?>[] { Object.class, MapEntity.class }) {
                final MapEntity entity = (MapEntity) parser.deserialize(xml, config, targetClass);
                Assertions.assertEquals("row", entity.entityName(), xml);
                Assertions.assertEquals("x", entity.get("a"), xml);
                Assertions.assertEquals("1", entity.get("b"), xml);
            }
        }
    }

    // G114-04 completed for a map root: DOM took the key/value types of a configured Map<K, V> element type for the root map
    // itself, overriding even an explicitly typed target (<map><a>1</a></map> read "1" as Integer, or failed on key "a").
    @Test
    public void testDeserialize_domRootMapIgnoresConfiguredMapElementType() {
        final String xml = staxParser.serialize(new LinkedHashMap<>(Map.of("a", "1")));
        final XmlDeserConfig stringIntegerElements = XmlDeserConfig.create().setElementType(Type.of("Map<String, Integer>"));
        final XmlDeserConfig integerIntegerElements = XmlDeserConfig.create().setElementType(Type.of("Map<Integer, Integer>"));

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            Assertions.assertEquals(Map.of("a", "1"), parser.deserialize(xml, stringIntegerElements, Map.class), xml);
            Assertions.assertEquals(Map.of("a", "1"), parser.deserialize(xml, integerIntegerElements, Type.of("Map<String, String>")), xml);
            // unchanged: without a configured element type the declared key/value types apply
            Assertions.assertEquals(Map.of("a", 1), parser.deserialize(xml, Type.of("Map<String, Integer>")), xml);
        }
    }

    // Neighbours of the root fixes that must stay unchanged: a configured map value type still types the root entity's values,
    // and a non-container element type still types the elements of a root list/array.
    @Test
    public void testDeserialize_domRootStillAppliesMapValueTypeAndScalarElementType() {
        final String entityXml = "<row><b>1</b><c>2</c></row>";
        final XmlDeserConfig integerValues = XmlDeserConfig.create().setMapValueType(Integer.class);
        final String listXml = staxParser.serialize(List.of("1", "2"));
        final XmlDeserConfig integerElements = XmlDeserConfig.create().setElementType(Integer.class);

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final MapEntity entity = parser.deserialize(entityXml, integerValues, MapEntity.class);
            Assertions.assertEquals(Integer.valueOf(1), entity.get("b"), entityXml);
            Assertions.assertEquals(Integer.valueOf(2), entity.get("c"), entityXml);

            Assertions.assertEquals(List.of(1, 2), parser.deserialize(listXml, integerElements, List.class), listXml);
        }
    }

    // G126-01: DOM let an untyped FIRST element of a root array/collection - <null isNull="true" />, or a tuple-like <e> written as its
    // text - decide that the whole document carried no type information, so a typed bean or map after it was read as a list
    // ([null, bean] written with writeTypeInfo -> [null, [{}]]). The typed-first order was already read correctly (neighbour).
    @Test
    public void testDeserialize_domTypedElementAfterUntypedFirstElement() {
        final TestBean bean = new TestBean("x", 1);
        final Map<String, Object> map = new LinkedHashMap<>();
        map.put("n", null);
        map.put("y", 5);
        final XmlSerConfig typeInfo = XmlSerConfig.create().setWriteTypeInfo(true);

        final String listXml = staxParser.serialize(Arrays.asList(null, bean, map), typeInfo);
        Assertions.assertEquals(Arrays.asList(null, bean, map), domParser.deserialize(listXml, null, List.class), listXml);

        final String arrayXml = staxParser.serialize(new Object[] { Pair.of("a", "b"), bean }, typeInfo);
        Assertions.assertArrayEquals(new Object[] { "[\"a\", \"b\"]", bean }, domParser.deserialize(arrayXml, null, Object[].class), arrayXml);

        final String setXml = staxParser.serialize(new java.util.LinkedHashSet<>(Arrays.asList(null, bean)), typeInfo);
        Assertions.assertEquals(new java.util.LinkedHashSet<>(Arrays.asList(null, bean)), domParser.deserialize(setXml, null, java.util.Set.class), setXml);

        // neighbour: typed first element, unchanged
        final String typedFirstXml = staxParser.serialize(Arrays.asList(bean, null), typeInfo);
        Assertions.assertEquals(Arrays.asList(bean, null), domParser.deserialize(typedFirstXml, null, List.class), typedFirstXml);
    }

    // G126-01: the same for a root map whose first entry is a tuple-like value (written as text, without a type attribute): every later
    // value - and everything inside it - was read without its type on DOM ({p=Pair, c=42} -> c="42"); StAX read it correctly.
    @Test
    public void testDeserialize_domTypedMapValueAfterUntypedFirstEntry() {
        final Map<String, Object> inner = new LinkedHashMap<>();
        inner.put("n", null);
        inner.put("y", 5);
        final Map<String, Object> map = new LinkedHashMap<>();
        map.put("p", Pair.of("a", "b"));
        map.put("c", 42);
        map.put("m", inner);
        map.put("b", new TestBean("x", 1));

        final Map<String, Object> expected = new LinkedHashMap<>(map);
        expected.put("p", "[\"a\", \"b\"]");

        final String xml = staxParser.serialize(map, XmlSerConfig.create().setWriteTypeInfo(true));

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            Assertions.assertEquals(expected, parser.deserialize(xml, null, Map.class), xml);
        }
    }

    // G126-01 neighbours (unchanged): a bean element WITHOUT a type attribute still makes DOM ignore the type attributes below it (that
    // decision is made by the bean element, not by a sibling); with a type attribute on the bean element they are used.
    @Test
    public void testDeserialize_domTypeInfoDecidedByBeanElementUnchanged() {
        final String entries = "<attrs><map><n isNull=\"true\" /><a type=\"Integer\">1</a></map></attrs>";

        Assertions.assertEquals("1", domParser.deserialize("<g126AttrsBean>" + entries + "</g126AttrsBean>", null, G126AttrsBean.class).getAttrs().get("a"));
        Assertions.assertEquals(1,
                domParser
                        .deserialize("<g126AttrsBean type=\"" + G126AttrsBean.class.getCanonicalName() + "\">" + entries + "</g126AttrsBean>", null,
                                G126AttrsBean.class)
                        .getAttrs()
                        .get("a"));
    }

    // G134-01/02: explicitly parameterized wrapped values (Optional<List<Map<String, Long>>> and the other wrappers) keep their declared
    // element types with and without type information, under an interface and a concrete root type.
    @Test
    public void testDeserialize_explicitlyParameterizedOptionalMapValue() {
        final Map<String, Object> root = g134Map("k", java.util.Optional.of(new ArrayList<>(List.of(g134Map("x", 1), g134Map("y", 2)))));

        for (final XmlSerConfig config : new XmlSerConfig[] { XmlSerConfig.create(), XmlSerConfig.create().setWriteTypeInfo(true) }) {
            final String xml = staxParser.serialize(root, config);

            for (final String wrapper : new String[] { G134_JDK_OPTIONAL, G134_U_OPTIONAL, G134_NULLABLE }) {
                for (final String rootType : new String[] { "Map", "LinkedHashMap" }) {
                    final Type<Map<String, Object>> longType = Type.of(rootType + "<String, " + wrapper + "<List<Map<String, Long>>>>");
                    final Type<Map<String, Object>> intType = Type.of(rootType + "<String, " + wrapper + "<List<Map<String, Integer>>>>");

                    for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
                        Assertions.assertEquals(g134Wrap(wrapper, List.of(Map.of("x", 1L), Map.of("y", 2L))), parser.deserialize(xml, null, longType).get("k"),
                                parser + " " + longType.name() + " " + xml);
                        Assertions.assertEquals(g134Wrap(wrapper, List.of(Map.of("x", 1), Map.of("y", 2))), parser.deserialize(xml, null, intType).get("k"),
                                parser + " " + intType.name() + " " + xml);
                    }
                }
            }
        }
    }

    // G010-06: ignoredPropNames was matched against the element name only, so a case or naming-policy variant that
    // getPropInfo resolves to the ignored property (<firstname>, <first_name>) bound it anyway, on both backends.
    @Test
    public void testDeserialize_ignoredPropertyNotBoundThroughNameVariant() {
        final XmlDeserConfig config = XmlDeserConfig.create().setIgnoredPropNames(G010Person.class, java.util.Set.of("firstName"));
        final String[] documents = { "<g010Person><firstName>x</firstName><age>3</age></g010Person>",
                "<g010Person><firstname>x</firstname><age>3</age></g010Person>", "<g010Person><first_name>x</first_name><age>3</age></g010Person>",
                "<g010Person><FIRST_NAME>x</FIRST_NAME><age>3</age></g010Person>",
                "<bean name=\"g010Person\"><property name=\"first_name\">x</property><property name=\"age\">3</property></bean>" };

        for (final String xml : documents) {
            for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
                final String label = (parser == staxParser ? "StAX " : "DOM ") + xml;
                final G010Person person = parser.deserialize(xml, config, G010Person.class);

                Assertions.assertNull(person.getFirstName(), label);
                Assertions.assertEquals(3, person.getAge(), label);
            }
        }

        // Without the ignore list the variants still bind, so the test exercises the resolution path it guards.
        Assertions.assertEquals("x", staxParser.deserialize(documents[2], null, G010Person.class).getFirstName());
        Assertions.assertEquals("x", domParser.deserialize(documents[2], null, G010Person.class).getFirstName());
    }

    @Test
    public void testDeserialize_IOExceptionFromReader() {
        final java.io.Reader failingReader = new java.io.Reader() {
            @Override
            public int read(final char[] cbuf, final int off, final int len) throws IOException {
                throw new IOException("read failed");
            }

            @Override
            public void close() throws IOException {
            }
        };
        final com.landawn.abacus.exception.UncheckedIOException ex = Assertions.assertThrows(com.landawn.abacus.exception.UncheckedIOException.class,
                () -> staxParser.deserialize(failingReader, new XmlDeserConfig(), Map.class));
        Assertions.assertTrue(ex.getCause() instanceof IOException);
    }

    // G115-01 neighbour: Map.Entry text written before the fix (String slots unquoted) is read exactly as before, by both readers.
    @Test
    public void testDeserialize_mapEntryUnquotedTextOfOldOutputStillRead() {
        final String oldXml = "<g115EntryHolder><entry>{\"a\":b}</entry><intKeyEntry>{\"5\":x}</intKeyEntry>"
                + "<optionalEntry>{\"k\":v}</optionalEntry></g115EntryHolder>";

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final G115EntryHolder back = parser.deserialize(oldXml, null, G115EntryHolder.class);

            Assertions.assertEquals(Map.entry("a", "b"), back.getEntry());
            Assertions.assertEquals(Map.entry(5, "x"), back.getIntKeyEntry());
            Assertions.assertEquals(java.util.Optional.of(Map.entry("k", "v")), back.getOptionalEntry());
        }
    }

    // G010-01: a property (or map value) whose element type is itself a collection/array of beans lost every bean on read:
    // each inner <list>/<array> element was read as a map ([{"g010Item": {}}]) or failed with a ParsingException.
    @Test
    public void testDeserialize_nestedContainerOfBeansProperty_roundTrips() {
        final G010NestedContainerBean bean = new G010NestedContainerBean();
        final List<List<G010Item>> listOfLists = new ArrayList<>();
        listOfLists.add(new ArrayList<>(Arrays.asList(new G010Item("a", 1), new G010Item("b", 2))));
        listOfLists.add(new ArrayList<>());
        listOfLists.add(new ArrayList<>(Arrays.asList(new G010Item("c", 3))));
        bean.setListOfLists(listOfLists);
        bean.setArrayOfArrays(new G010Item[][] { { new G010Item("d", 4) }, { new G010Item("e", 5), new G010Item("f", 6) } });
        final List<G010Item[]> listOfArrays = new ArrayList<>();
        listOfArrays.add(new G010Item[] { new G010Item("g", 7), new G010Item("h", 8) });
        bean.setListOfArrays(listOfArrays);
        final Map<String, List<List<G010Item>>> mapOfListOfLists = new LinkedHashMap<>();
        mapOfListOfLists.put("k", new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList(new G010Item("i", 9))))));
        bean.setMapOfListOfLists(mapOfListOfLists);

        for (final boolean prettyFormat : new boolean[] { false, true }) {
            for (final boolean writeTypeInfo : new boolean[] { false, true }) {
                final String xml = staxParser.serialize(bean, XmlSerConfig.create().setPrettyFormat(prettyFormat).setWriteTypeInfo(writeTypeInfo));

                for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
                    final String label = (parser == staxParser ? "StAX" : "DOM") + " pretty=" + prettyFormat + " typeInfo=" + writeTypeInfo;
                    final G010NestedContainerBean result = parser.deserialize(xml, null, G010NestedContainerBean.class);

                    Assertions.assertEquals(listOfLists, result.getListOfLists(), label);
                    Assertions.assertTrue(Arrays.deepEquals(bean.getArrayOfArrays(), result.getArrayOfArrays()), label);
                    Assertions.assertEquals(1, result.getListOfArrays().size(), label);
                    Assertions.assertArrayEquals(listOfArrays.get(0), result.getListOfArrays().get(0), label);
                    Assertions.assertEquals(mapOfListOfLists, result.getMapOfListOfLists(), label);
                }
            }
        }
    }

    // G010-01: the same for a MapEntity value whose configured value type is a wrapper (MAP_ENTITY branches).
    @Test
    public void testDeserialize_optionalMapEntityValueHoldingStructuredValue() {
        final MapEntity entity = new MapEntity("acc");
        entity.set("b", java.util.Optional.of(new TestBean("x", 1)));
        entity.set("s", java.util.Optional.of("v"));

        final String xml = staxParser.serialize(entity);
        final XmlDeserConfig config = XmlDeserConfig.create().setValueType("b", Type.of(new TypeReference<java.util.Optional<TestBean>>() {
        })).setValueType("s", Type.of(new TypeReference<java.util.Optional<String>>() {
        }));

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final MapEntity back = parser.deserialize(xml, config, MapEntity.class);

            Assertions.assertEquals(java.util.Optional.of(new TestBean("x", 1)), back.get("b"), xml);
            // unchanged: a scalar value is element text, read by the wrapper type itself
            Assertions.assertEquals(java.util.Optional.of("v"), back.get("s"), xml);
        }
    }

    // G010-01: writeMap writes a present Optional/Nullable map value as the value it holds, so a bean, list or map arrives as nested
    // elements. Both backends read those with the wrapper type itself and stored an ArrayList in the map (of empty beans for a list).
    @Test
    public void testDeserialize_optionalMapValueHoldingStructuredValue() {
        final G010OptionalValueBean bean = new G010OptionalValueBean();
        bean.setBeans(new LinkedHashMap<>(Map.of("b", java.util.Optional.of(new TestBean("x", 1)))));
        bean.setLists(new LinkedHashMap<>(Map.of("l", Optional.of(new ArrayList<>(List.of(new TestBean("y", 2), new TestBean("z", 3)))))));
        bean.setMaps(new LinkedHashMap<>(Map.of("m", Nullable.of(new LinkedHashMap<>(Map.of("k", new TestBean("w", 4)))))));

        for (final boolean pretty : new boolean[] { false, true }) {
            final String xml = staxParser.serialize(bean, XmlSerConfig.create().setPrettyFormat(pretty));

            for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
                final G010OptionalValueBean back = parser.deserialize(xml, null, G010OptionalValueBean.class);

                Assertions.assertEquals(java.util.Optional.of(new TestBean("x", 1)), back.getBeans().get("b"), xml);
                Assertions.assertEquals(Optional.of(List.of(new TestBean("y", 2), new TestBean("z", 3))), back.getLists().get("l"), xml);
                Assertions.assertEquals(Nullable.of(Map.of("k", new TestBean("w", 4))), back.getMaps().get("m"), xml);
            }
        }
    }

    // G134-02: with type information the element of a present Optional/Nullable value carries the type attribute of the value it holds
    // (type="ArrayList<Object>", type="Integer"); it names no wrapper, so it was dropped: StAX read a list as its first map, DOM read a map
    // as a list, a scalar came back as its text. It is resolved against the wrapper's element type now and the whole value is read with it.
    // The concrete root type isolates this from G134-01; with the interface root type DOM needs both fixes.
    @Test
    public void testDeserialize_optionalMapValueReadWithItsOwnTypeAttribute() {
        // mutable values: an immutable JDK container is written with its own class name, which no reader can instantiate
        final List<Object> values = List.of(g134Map("x", 1), new ArrayList<>(List.of(g134Map("x", 1))),
                new ArrayList<>(List.of(g134Map("x", 1), g134Map("y", 2))), g134Map("x", 1, "y", 2), 5, "s", new ArrayList<>(List.of(1, 2)));
        final XmlSerConfig typeInfo = XmlSerConfig.create().setWriteTypeInfo(true);

        for (final String wrapper : new String[] { G134_JDK_OPTIONAL, G134_U_OPTIONAL, G134_NULLABLE }) {
            for (final Object value : values) {
                final String xml = staxParser.serialize(g134Map("k", g134Wrap(wrapper, value)), typeInfo);

                for (final String rootType : new String[] { "LinkedHashMap", "Map" }) {
                    final Type<Map<String, Object>> type = Type.of(rootType + "<String, " + wrapper + "<Object>>");

                    for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
                        Assertions.assertEquals(g134Wrap(wrapper, value), parser.deserialize(xml, null, type).get("k"), parser + " " + type.name() + " " + xml);
                    }
                }
            }
        }
    }

    // G134 neighbours (unchanged): an empty wrapper (the isNull marker: Optional.empty on StAX, null on DOM - the open G010-03 decision), a
    // configured value type taking precedence over the value's own type attribute (which is still approved), unapproved type attributes
    // rejected inside a wrapper, and the rule for the unwrapped Object slot: several children are a list of all of them on both readers
    // (2026-10-05: the StAX reader used to keep only the first child).
    @Test
    public void testDeserialize_optionalWrapperNeighboursUnchanged() {
        final Type<Map<String, Object>> type = Type.of("LinkedHashMap<String, java.util.Optional<Object>>");

        for (final XmlSerConfig config : new XmlSerConfig[] { XmlSerConfig.create(), XmlSerConfig.create().setWriteTypeInfo(true) }) {
            final Map<String, Object> root = new LinkedHashMap<>();
            root.put("k", java.util.Optional.empty());
            root.put("j", java.util.Optional.of("z"));
            final String xml = staxParser.serialize(root, config);

            for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
                final Map<String, Object> back = parser.deserialize(xml, null, type);

                Assertions.assertEquals(parser == staxParser ? java.util.Optional.empty() : null, back.get("k"), xml);
                Assertions.assertEquals(java.util.Optional.of("z"), back.get("j"), xml);
            }
        }

        final XmlDeserConfig configuredWrapper = XmlDeserConfig.create().setValueType("k", Type.of("java.util.Optional<String>"));
        final XmlDeserConfig configuredPlain = XmlDeserConfig.create().setValueType("k", Type.of("String"));

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final Map<String, Object> nullMarker = parser.deserialize("<map><k type=\"Integer\" isNull=\"true\" /></map>", null, type);
            Assertions.assertEquals(parser == staxParser ? java.util.Optional.empty() : null, nullMarker.get("k"));

            Assertions.assertEquals(java.util.Optional.of("5"), parser.deserialize("<map><k type=\"Integer\">5</k></map>", configuredWrapper, type).get("k"));
            Assertions.assertEquals("5", parser.deserialize("<map><k type=\"Integer\">5</k></map>", configuredPlain, type).get("k"));
            Assertions.assertThrows(ParsingException.class,
                    () -> parser.deserialize("<map><k type=\"not.approved.Type\">5</k></map>", configuredWrapper, type));

            for (final String rejected : new String[] { "<map><k type=\"not.approved.Type\">5</k></map>",
                    "<map><k type=\"java.lang.Runtime\"><map><x>1</x></map></k></map>", "<map><k><map type=\"not.approved.Type\"><x>1</x></map></k></map>" }) {
                Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(rejected, null, type), rejected);
            }

            final Map<String, Object> plain = parser.deserialize("<map><k><map><x>1</x></map><map><y>2</y></map></k></map>", null,
                    Type.of("Map<String, Object>"));
            Assertions.assertEquals(List.of(Map.of("x", "1"), Map.of("y", "2")), plain.get("k"), parser.toString());
        }
    }

    // G134-01: a root whose type attribute names a subclass with another parameter layout (G134StringKeyMap<V> extends HashMap<String, V>
    // is written as type="...G134StringKeyMap<Object, Object>"): the declared Map<String, X> is the schema the content is read with and the
    // subclass is only instantiated; no type argument is transplanted onto it.
    @Test
    public void testDeserialize_rootSubclassWithOtherParameterLayoutKeepsDeclaredSchema() {
        final XmlSerConfig typeInfo = XmlSerConfig.create().setWriteTypeInfo(true);
        final G134StringKeyMap<Object> lists = new G134StringKeyMap<>();
        lists.put("a", new ArrayList<>(List.of(1, 2)));
        final G134StringKeyMap<Object> optionals = new G134StringKeyMap<>();
        optionals.put("k", java.util.Optional.of(new ArrayList<>(List.of(g134Map("x", 1), g134Map("y", 2)))));
        final String listsXml = staxParser.serialize(lists, typeInfo);
        final String optionalsXml = staxParser.serialize(optionals, typeInfo);

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final Map<String, Object> longs = parser.deserialize(listsXml, null, Type.of("Map<String, List<Long>>"));
            Assertions.assertEquals(Map.of("a", List.of(1L, 2L)), longs, listsXml);
            final Map<String, Object> wrapped = parser.deserialize(optionalsXml, null, Type.of("Map<String, java.util.Optional<Object>>"));
            Assertions.assertEquals(Map.of("k", java.util.Optional.of(List.of(Map.of("x", 1), Map.of("y", 2)))), wrapped, optionalsXml);
            Assertions.assertTrue(longs instanceof G134StringKeyMap, g134Name(parser) + " " + longs.getClass().getName());
            Assertions.assertTrue(wrapped instanceof G134StringKeyMap, g134Name(parser) + " " + wrapped.getClass().getName());
        }
    }

    // G134-01: on DOM the root element's type attribute - the RAW runtime class, type="LinkedHashMap<Object, Object>" - replaced the
    // declared root type, so every type argument below the root was lost (Map<String, Optional<Object>> came back without its wrappers,
    // Map<String, List<Long>> with Integers, Map<String, Set<Integer>> with lists). The declared type stays the schema; the attribute's class
    // is still the instance both readers fill (TreeMap, LinkedList below). A raw declaration still takes the attribute's type (neighbour).
    @Test
    public void testDeserialize_rootTypeAttributeKeepsDeclaredTypeArguments() {
        final XmlSerConfig typeInfo = XmlSerConfig.create().setWriteTypeInfo(true);
        final String optionalXml = staxParser.serialize(g134Map("k", java.util.Optional.of("s"), "n", java.util.Optional.of(5)), typeInfo);
        final Map<String, Object> lists = new java.util.TreeMap<>(g134Map("a", new ArrayList<>(List.of(1, 2)), "b", new ArrayList<>(List.of(3))));
        final String listsXml = staxParser.serialize(lists, typeInfo);
        final String linkedListXml = staxParser.serialize(new java.util.LinkedList<>(List.of(g134Map("x", 1))), typeInfo);

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final Map<String, Object> optionals = parser.deserialize(optionalXml, null, Type.of("Map<String, java.util.Optional<Object>>"));
            Assertions.assertEquals(g134Map("k", java.util.Optional.of("s"), "n", java.util.Optional.of(5)), optionals, optionalXml);

            Assertions.assertEquals(g134Map("a", List.of(1, 2), "b", List.of(3)), parser.deserialize(listsXml, null, Type.of("Map<String, List<Integer>>")));
            final Map<String, Object> longs = parser.deserialize(listsXml, null, Type.of("Map<String, List<Long>>"));
            Assertions.assertEquals(g134Map("a", List.of(1L, 2L), "b", List.of(3L)), longs, listsXml);
            Assertions.assertEquals(g134Map("a", java.util.Set.of(1, 2), "b", java.util.Set.of(3)),
                    parser.deserialize(listsXml, null, Type.of("Map<String, Set<Integer>>")));
            final List<Object> linked = parser.deserialize(linkedListXml, null, Type.of("List<Map<String, Long>>"));
            Assertions.assertEquals(List.of(Map.of("x", 1L)), linked, linkedListXml);

            Assertions.assertTrue(optionals instanceof LinkedHashMap, g134Name(parser) + " " + optionals.getClass().getName());
            Assertions.assertTrue(longs instanceof java.util.TreeMap, g134Name(parser) + " " + longs.getClass().getName());
            Assertions.assertTrue(linked instanceof java.util.LinkedList, g134Name(parser) + " " + linked.getClass().getName());

            // neighbour (unchanged): a raw declaration takes the attribute's type
            final Map<?, ?> raw = parser.deserialize(listsXml, null, Map.class);
            Assertions.assertEquals(g134Map("a", List.of(1, 2), "b", List.of(3)), raw);
            Assertions.assertTrue(raw instanceof java.util.TreeMap, raw.getClass().getName());
        }
    }

    // G134-03: a present Optional/Nullable map value is written as the value it holds, a list of maps as one child element per item. Without
    // type information the StAX reader read only the FIRST child of a declared Optional<Object> value and silently dropped the others; all
    // of them are kept now, as a list. A single <map> child is the nested map on both readers (2026-10-05: the DOM reader used to wrap it in
    // a one-element list). Bean properties and MapEntity values share the code path. Every child read is a consumed value, so its type
    // attribute needs approval.
    @Test
    public void testDeserialize_untypedOptionalMapValueKeepsEverySibling() {
        for (final String wrapper : new String[] { G134_JDK_OPTIONAL, G134_U_OPTIONAL, G134_NULLABLE }) {
            final Map<String, Object> root = g134Map("k", g134Wrap(wrapper, List.of(Map.of("x", 1), Map.of("y", 2))), "j", g134Wrap(wrapper, Map.of("x", 1)));
            final String xml = staxParser.serialize(root);
            final Type<Map<String, Object>> type = Type.of("Map<String, " + wrapper + "<Object>>");

            for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
                final Map<String, Object> back = parser.deserialize(xml, null, type);

                Assertions.assertEquals(g134Wrap(wrapper, List.of(Map.of("x", "1"), Map.of("y", "2"))), back.get("k"), parser + " " + xml);
                Assertions.assertEquals(g134Wrap(wrapper, Map.of("x", "1")), back.get("j"), parser + " " + xml);
            }
        }

        final String beanXml = "<g134OptionalBean><any><map><x>1</x></map><map><y>2</y></map></any></g134OptionalBean>";
        final MapEntity entity = new MapEntity("e");
        entity.set("k", java.util.Optional.of(List.of(Map.of("x", 1), Map.of("y", 2))));
        final String entityXml = staxParser.serialize(entity);
        final XmlDeserConfig entityConfig = XmlDeserConfig.create().setValueType("k", Type.of("java.util.Optional<Object>"));
        final String rejectedSibling = "<map><k><map><x>1</x></map><map type=\"not.approved.Type\"><y>2</y></map></k></map>";

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            Assertions.assertEquals(java.util.Optional.of(List.of(Map.of("x", "1"), Map.of("y", "2"))),
                    parser.deserialize(beanXml, null, G134OptionalBean.class).getAny());
            // (each child is read as a single child of a MapEntity value is: a MapEntity on StAX, a map on DOM)
            final Object entityValue = parser.deserialize(entityXml, entityConfig, MapEntity.class).get("k");
            Assertions.assertEquals(2, ((List<?>) ((java.util.Optional<?>) entityValue).orElseThrow()).size(), entityXml + " -> " + entityValue);
            Assertions.assertThrows(ParsingException.class,
                    () -> parser.deserialize(rejectedSibling, null, Type.of("Map<String, java.util.Optional<Object>>")));
        }
    }

    // G119-01: with writeTypeInfo a java.time.Duration property is written with its handler's name (type="JdkDuration",
    // type="Map<String, JdkDuration>"), which both readers rejected - the same defect as the JdkOptional names of G115-02.
    @Test
    public void testDeserialize_writeTypeInfoJdkDurationTypeAttributeAccepted() {
        final G119DurationHolder bean = new G119DurationHolder();
        bean.setDuration(java.time.Duration.ofSeconds(90));
        bean.setDurations(new LinkedHashMap<>(Map.of("k", java.time.Duration.ofMillis(1500))));
        bean.setDurationList(new ArrayList<>(List.of(java.time.Duration.ofSeconds(2))));

        for (final XmlParserImpl parser : new XmlParserImpl[] { new XmlParserImpl(XmlParserType.StAX), new XmlParserImpl(XmlParserType.DOM), staxParser,
                domParser }) {
            final String xml = parser.serialize(bean, XmlSerConfig.create().setWriteTypeInfo(true));
            Assertions.assertTrue(xml.contains("type=\"JdkDuration\""), xml);
            Assertions.assertEquals(bean, parser.deserialize(xml, null, G119DurationHolder.class), xml);

            // neighbours: the output without type information reads as before; an unapproved name there is still rejected
            Assertions.assertEquals(bean, parser.deserialize(parser.serialize(bean), null, G119DurationHolder.class));
            final String unapproved = xml.replace("type=\"JdkDuration\"", "type=\"not.approved.Type\"");
            Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(unapproved, null, G119DurationHolder.class));
        }
    }

    // G115-02: with writeTypeInfo a property parameterized by a java.util optional type is written with the handler's name
    // (type="Map<String, JdkOptional<String>>"), which both readers rejected ("XML type attribute is not allowed"). The writer's
    // names for java.util.Optional/OptionalInt/OptionalLong/OptionalDouble - classes the readers already approve - are accepted.
    @Test
    public void testDeserialize_writeTypeInfoJdkOptionalTypeAttributeAccepted() {
        final G115JdkOptionalHolder bean = new G115JdkOptionalHolder();
        bean.setOptionals(new LinkedHashMap<>(Map.of("x", java.util.Optional.of("a,b"))));
        bean.setOptionalList(new ArrayList<>(List.of(java.util.Optional.of("c"))));
        bean.setOptionalInts(new LinkedHashMap<>(Map.of("i", java.util.OptionalInt.of(3))));
        bean.setOptionalDoubles(new LinkedHashMap<>(Map.of("d", java.util.OptionalDouble.of(1.5))));

        final XmlSerConfig typeInfo = XmlSerConfig.create().setWriteTypeInfo(true);

        for (final XmlParserImpl parser : new XmlParserImpl[] { new XmlParserImpl(XmlParserType.StAX), new XmlParserImpl(XmlParserType.DOM), staxParser,
                domParser }) {
            final String xml = parser.serialize(bean, typeInfo);
            Assertions.assertTrue(xml.contains("JdkOptional&lt;String&gt;"), xml);
            Assertions.assertEquals(bean, parser.deserialize(xml, null, G115JdkOptionalHolder.class), xml);

            // neighbour: an unapproved name in the same position is still rejected
            final String unapproved = xml.replace("JdkOptional&lt;String&gt;", "not.approved.Type");
            Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(unapproved, null, G115JdkOptionalHolder.class));
        }
    }

    @Test
    public void testDeserializeFromSources() throws Exception {
        String xml = "<TestBean><name>FileTest</name><age>25</age></TestBean>";
        File file = tempDir.resolve("input.xml").toFile();
        java.nio.file.Files.write(file.toPath(), xml.getBytes());
        for (XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            TestBean result = parser.deserialize(file, null, TestBean.class);
            Assertions.assertEquals("FileTest", result.getName());
            Assertions.assertEquals(25, result.getAge());
        }

        xml = "<TestBean><name>StreamTest</name><age>30</age></TestBean>";
        ByteArrayInputStream bais = new ByteArrayInputStream(xml.getBytes());
        TestBean result = staxParser.deserialize(bais, null, TestBean.class);
        Assertions.assertEquals("StreamTest", result.getName());
        bais.reset();
        result = domParser.deserialize(bais, null, TestBean.class);
        Assertions.assertEquals("StreamTest", result.getName());

        xml = "<TestBean><name>ReaderTest</name><age>35</age></TestBean>";
        result = staxParser.deserialize(new StringReader(xml), null, TestBean.class);
        Assertions.assertEquals("ReaderTest", result.getName());
        result = domParser.deserialize(new StringReader(xml), null, TestBean.class);
        Assertions.assertEquals("ReaderTest", result.getName());

        xml = "<TestBean><name>NodeTest</name><age>40</age></TestBean>";
        Node node = document(xml).getDocumentElement();
        result = staxParser.deserialize(node, null, TestBean.class);
        Assertions.assertEquals("NodeTest", result.getName());
        result = domParser.deserialize(node, null, TestBean.class);
        Assertions.assertEquals("NodeTest", result.getName());
    }

    @Test
    public void testDeserializeNodeClasses() throws Exception {
        String xml = "<bean><name>Test</name><age>25</age></bean>";
        Map<String, Type<?>> nodeClasses = new HashMap<>();
        nodeClasses.put("bean", Type.of(TestBean.class));

        TestBean result = staxParser.deserialize(new ByteArrayInputStream(xml.getBytes()), null, nodeClasses);
        Assertions.assertEquals("Test", result.getName());
        result = staxParser.deserialize(new StringReader(xml), null, nodeClasses);
        Assertions.assertEquals("Test", result.getName());
        result = staxParser.deserialize(document(xml).getDocumentElement(), null, nodeClasses);
        Assertions.assertEquals("Test", result.getName());

        Assertions.assertThrows(ParsingException.class,
                () -> staxParser.deserialize(new ByteArrayInputStream("<unknown><name>Test</name><age>25</age></unknown>".getBytes()), null, nodeClasses));
        final String beanXml = xml;
        Assertions.assertThrows(ParsingException.class, () -> staxParser.deserialize(new ByteArrayInputStream(beanXml.getBytes()), null, new HashMap<>()));

        xml = "<testBean><name>NodeClassTest</name><age>22</age></testBean>";
        Map<String, Type<?>> testBeanNodes = N.asMap("testBean", Type.of(TestBean.class));
        result = staxParser.deserialize(new ByteArrayInputStream(xml.getBytes()), null, testBeanNodes);
        Assertions.assertEquals("NodeClassTest", result.getName());
        result = staxParser.deserialize(new ByteArrayInputStream("<testBean><name>DomNodeClass</name><age>33</age></testBean>".getBytes()), null,
                testBeanNodes);
        Assertions.assertEquals("DomNodeClass", result.getName());
        result = staxParser.deserialize(new ByteArrayInputStream("<testBean><name>StaxNodeClass</name><age>36</age></testBean>".getBytes()), null,
                testBeanNodes);
        Assertions.assertEquals("StaxNodeClass", result.getName());
        result = domParser.deserialize(new ByteArrayInputStream("<testBean><name>DomNodeClass</name><age>33</age></testBean>".getBytes()), null, testBeanNodes);
        Assertions.assertEquals("DomNodeClass", result.getName());
        result = domParser.deserialize(new StringReader("<testBean><name>ReaderDomNode</name><age>44</age></testBean>"), null, testBeanNodes);
        Assertions.assertEquals("ReaderDomNode", result.getName());
    }

    @Test
    public void testDeserializeNodeTypesNullFileSourceNamesSourceParameter() {
        final Map<String, Type<?>> nodeTypes = Map.of("value", Type.of(String.class));

        for (final XmlParserType parserType : XmlParserType.values()) {
            final XmlParserImpl parser = new XmlParserImpl(parserType);
            final IllegalArgumentException e = Assertions.assertThrows(IllegalArgumentException.class, () -> parser.deserialize((File) null, null, nodeTypes));
            Assertions.assertEquals("'source' cannot be null", e.getMessage());
        }
    }

    @Test
    public void testDeserializeObject_UsesConfiguredRootValueType() throws Exception {
        String xml = "<bean><name>TypedRoot</name><age>42</age></bean>";
        XmlDeserConfig config = new XmlDeserConfig().setValueType("bean", TestBean.class);
        XMLStreamReader xmlReader = XMLInputFactory.newFactory().createXMLStreamReader(new StringReader(xml));
        while (xmlReader.hasNext() && xmlReader.getEventType() != XMLStreamConstants.START_ELEMENT) {
            xmlReader.next();
        }
        Object staxResult = staxParser.readByStreamParser(xmlReader, config, Type.of(Object.class));
        Object domResult = domParser.readByDOMParser(document(xml).getFirstChild(), config, Type.of(Object.class));
        Assertions.assertTrue(staxResult instanceof TestBean);
        Assertions.assertTrue(domResult instanceof MapEntity);
        Assertions.assertEquals("TypedRoot", ((TestBean) staxResult).getName());
        Assertions.assertEquals("42", ((MapEntity) domResult).get("age"));
    }

    @Test
    public void emptyScalarElementsHonorCustomTypeRejection() {
        final Type<String> rejectingEmptyType = new AbstractStringType("RejectEmptyXmlScalar") {
            @Override
            public String valueOf(final String str) {
                if (str != null && str.isEmpty()) {
                    throw new IllegalArgumentException("Empty XML scalar is not allowed");
                }

                return str;
            }
        };
        final XmlDeserConfig config = XmlDeserConfig.create().setElementType(rejectingEmptyType);

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            for (final String element : new String[] { "<e/>", "<e></e>", "<e><![CDATA[]]></e>" }) {
                final IllegalArgumentException listFailure = Assertions.assertThrows(IllegalArgumentException.class,
                        () -> parser.deserialize("<list>" + element + "</list>", config, List.class));
                Assertions.assertEquals("Empty XML scalar is not allowed", listFailure.getMessage());
                final IllegalArgumentException arrayFailure = Assertions.assertThrows(IllegalArgumentException.class,
                        () -> parser.deserialize("<array>" + element + "</array>", config, Object[].class));
                Assertions.assertEquals("Empty XML scalar is not allowed", arrayFailure.getMessage());
            }

            // Explicit null bypasses conversion; ordinary nonempty text still reaches the handler.
            Assertions.assertEquals(Arrays.asList(null, "ok"), parser.deserialize("<list><e isNull=\"true\"/><e>ok</e></list>", config, List.class));
            Assertions.assertArrayEquals(new Object[] { null, "ok" },
                    parser.deserialize("<array><e isNull=\"true\"/><e>ok</e></array>", config, Object[].class));
        }
    }

    @Test
    public void emptyScalarElementsRetainEmptyStringsAndTypeDefaults() {
        // Expected values are explicit: an empty element is not the same as an explicit null marker,
        // and different scalar handlers intentionally have different empty-string policies.
        final Object[][] scalarCases = { { BigDecimal.class, null, "12.50", new BigDecimal("12.50") },
                { BigInteger.class, null, "12345678901234567890", new BigInteger("12345678901234567890") }, { float.class, 0F, "1.25", 1.25F },
                { Float.class, null, "1.25", 1.25F }, { double.class, 0D, "1.25", 1.25D }, { Double.class, null, "1.25", 1.25D },
                { boolean.class, false, "true", true }, { Boolean.class, null, "true", true }, { char.class, '\0', "A", 'A' },
                { Character.class, null, "A", 'A' }, { Date.class, null, "10000", new Date(10000L) },
                { Instant.class, null, "2024-01-02T03:04:05Z", Instant.parse("2024-01-02T03:04:05Z") },
                { LocalDate.class, null, "2024-01-02", LocalDate.of(2024, 1, 2) }, { DayOfWeek.class, null, "MONDAY", DayOfWeek.MONDAY } };

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final String elements = "<e/><e></e><e type=\"String\"/><e isNull=\"true\"/>";
            Assertions.assertEquals(Arrays.asList("", "", "", null), parser.deserialize("<list>" + elements + "</list>", List.class));
            Assertions.assertArrayEquals(new String[] { "", "", "", null }, parser.deserialize("<array>" + elements + "</array>", String[].class));
            Assertions.assertEquals(Arrays.asList(0, 0L, null),
                    parser.deserialize("<list><e type=\"int\"/><e type=\"long\"/><e type=\"Integer\"/></list>", List.class));
            final TestBean bean = parser.deserialize("<TestBean><tags>" + elements + "</tags></TestBean>", TestBean.class);
            Assertions.assertEquals(Arrays.asList("", "", "", null), bean.getTags());

            // Map and MapEntity properties have their own scalar-element loops.
            final XmlDeserConfig config = XmlDeserConfig.create().setValueType("tags", "List<String>");
            final String nested = "<root><tags>" + elements + "</tags></root>";
            final Map<?, ?> map = parser.deserialize(nested, config, Map.class);
            Assertions.assertEquals(Arrays.asList("", "", "", null), map.get("tags"));
            final MapEntity entity = parser.deserialize(nested, config, MapEntity.class);
            Assertions.assertEquals(Arrays.asList("", "", "", null), entity.get("tags"));

            for (final Object[] scalarCase : scalarCases) {
                final Class<?> scalarClass = (Class<?>) scalarCase[0];
                final XmlDeserConfig scalarConfig = XmlDeserConfig.create().setElementType(scalarClass);
                final String scalarElements = "<e/><e></e><e><![CDATA[]]></e><e isNull=\"true\"/><e>" + scalarCase[2] + "</e>";
                final List<?> expected = Arrays.asList(scalarCase[1], scalarCase[1], scalarCase[1], null, scalarCase[3]);
                Assertions.assertEquals(expected, parser.deserialize("<list>" + scalarElements + "</list>", scalarConfig, List.class), scalarClass.getName());
                Assertions.assertArrayEquals(expected.toArray(), parser.deserialize("<array>" + scalarElements + "</array>", scalarConfig, Object[].class),
                        scalarClass.getName());
            }
        }
    }

    // G01-18: the DOM ENTITY branch threw when a child element had no `name` attribute, while the MAP and
    // MAP_ENTITY branches - and the whole StAX reader - fall back to the element's own name.
    @Test
    public void fixG01_domEntityFallsBackToTheElementNameLikeItsSiblings() {
        // The mode flag is taken from the OUTERMOST element, so this bean-style document puts a child without a
        // `name` attribute next to one that has it.
        final String mixed = "<bean name=\"testBean\"><name>A</name><property name=\"age\">3</property></bean>";

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final TestBean back = parser.deserialize(mixed, null, TestBean.class);

            Assertions.assertEquals("A", back.getName(), mixed);
            Assertions.assertEquals(3, back.getAge(), mixed);

            // a name attribute still wins over the element name when the document is written that way
            final TestBean named = parser.deserialize("<bean name=\"testBean\"><property name=\"name\">B</property></bean>", null, TestBean.class);
            Assertions.assertEquals("B", named.getName());

            // and an element that matches no property is still reported, not silently accepted
            final XmlDeserConfig strict = XmlDeserConfig.create().setIgnoreUnmatchedProperty(false);
            final ParsingException unknown = Assertions.assertThrows(ParsingException.class,
                    () -> parser.deserialize("<bean name=\"testBean\"><nosuch>x</nosuch></bean>", strict, TestBean.class));
            Assertions.assertTrue(unknown.getMessage().contains("nosuch"), unknown.getMessage());
        }
    }

    // G01-02: writeBean rejected a bean with no serializable property whatever failOnEmptyBean said, while the
    // JSON writer already honoured the flag.
    @Test
    public void fixG01_emptyBeanIsWrittenAsAnEmptyElementWhenFailOnEmptyBeanIsOff() {
        final XmlSerConfig lenient = XmlSerConfig.create().setFailOnEmptyBean(false);
        final AllPropsIgnoredBean bean = new AllPropsIgnoredBean();
        bean.setHidden("h");

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final String xml = parser.serialize(bean, lenient);
            Assertions.assertEquals("<allPropsIgnoredBean></allPropsIgnoredBean>", xml);

            final AllPropsIgnoredBean back = parser.deserialize(xml, null, AllPropsIgnoredBean.class);
            Assertions.assertNotNull(back, xml);
            Assertions.assertNull(back.getHidden(), xml);

            // the flag on (the default) still rejects it, with the empty-bean message
            final ParsingException ex = Assertions.assertThrows(ParsingException.class, () -> parser.serialize(bean));
            Assertions.assertTrue(ex.getMessage().startsWith("No serializable property is found in class:"), ex.getMessage());
            Assertions.assertThrows(ParsingException.class, () -> parser.serialize(bean, XmlSerConfig.create().setFailOnEmptyBean(true)));
        }
    }

    // G01-16: the MapEntity's own entity name goes into element-name position too, but only its property names
    // were checked, so new MapEntity("a b") emitted <a b>...</a b>.
    @Test
    public void fixG01_mapEntityNameIsCheckedAsAnXmlElementName() {
        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            for (final String badName : new String[] { "a b", "", "1bad", "a<b", "a&b", "x:y", ".dot", "-dash" }) {
                final MapEntity entity = new MapEntity(badName);
                entity.set("p", "v");

                final ParsingException failure = Assertions.assertThrows(ParsingException.class, () -> parser.serialize(entity), badName);
                Assertions.assertEquals("MapEntity name '" + badName + "' is not a valid XML element name", failure.getMessage());
            }

            // a valid name is untouched, and the property names keep their own check
            final MapEntity ok = new MapEntity("Sample");
            ok.set("p", "v");
            Assertions.assertEquals("<Sample><p>v</p></Sample>", parser.serialize(ok));
        }

        // A supplementary-plane character stays rejected on purpose: XML 1.0 fifth edition allows it in a name,
        // but the JDK readers this parser runs on implement the fourth-edition tables and cannot read such an
        // element back, which is exactly the unreadable document this check exists to prevent.
        final String supplementary = new String(Character.toChars(0x10400)) + "x";
        Assertions.assertThrows(ParsingException.class, () -> staxParser.serialize(N.asMap(supplementary, "v")));
        Assertions.assertThrows(ParsingException.class, () -> staxParser.serialize(new MapEntity(supplementary)));
    }

    // G01-17: writeMap/writeMapEntity emitted a tuple-like value's OWN type name under writeTypeInfo, unlike
    // writeProperties and writeElement - a name the shared allowlist rejects, so the DOM backend could not read
    // this parser's own output.
    @Test
    public void fixG01_tupleMapAndMapEntityValuesCarryNoTypeAttribute() {
        final XmlSerConfig typeInfo = XmlSerConfig.create().setWriteTypeInfo(true);

        // "plain" comes first on purpose: the DOM backend samples the FIRST child for the type-attribute mode, so
        // a leading element without one would make it skip every type attribute and hide the defect.
        final Map<String, Object> map = new LinkedHashMap<>();
        map.put("plain", "s");
        map.put("p", Pair.of("a,b", 1));
        map.put("t", Tuple.of(1, "x"));

        final String mapXml = staxParser.serialize(map, typeInfo);
        Assertions.assertFalse(mapXml.contains("type=\"Pair"), mapXml);
        Assertions.assertFalse(mapXml.contains("type=\"Tuple"), mapXml);
        Assertions.assertTrue(mapXml.contains("<plain type=\"String\">s</plain>"), mapXml);
        Assertions.assertTrue(mapXml.contains("<p>[&quot;a,b&quot;, 1]</p>"), mapXml);

        final MapEntity entity = new MapEntity("Account");
        entity.set("plain", "s");
        entity.set("p", Pair.of("a,b", 1));

        final String entityXml = staxParser.serialize(entity, typeInfo);
        Assertions.assertFalse(entityXml.contains("type=\"Pair"), entityXml);
        Assertions.assertTrue(entityXml.contains("<p>[&quot;a,b&quot;, 1]</p>"), entityXml);

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final Map<?, ?> backMap = parser.deserialize(mapXml, null, Map.class);
            Assertions.assertEquals("s", backMap.get("plain"), mapXml);
            Assertions.assertEquals("[\"a,b\", 1]", String.valueOf(backMap.get("p")), mapXml);

            final MapEntity backEntity = parser.deserialize(entityXml, null, MapEntity.class);
            // MapEntity.get is <T> T, so an un-witnessed call binds String.valueOf(char[]) rather than
            // String.valueOf(Object) and fails with a ClassCastException at run time.
            Assertions.assertEquals("[\"a,b\", 1]", String.valueOf(backEntity.<Object> get("p")), entityXml);
        }
    }

    // G04-85: DocumentBuilder.parse hands back a Document, which is not an element - deserialize(Node, ..) read
    // it as null (and the nodeTypes overload looked its target up under "#document").
    @Test
    public void fixG04_aDocumentIsReadAsItsDocumentElement() throws Exception {
        final Document doc = document("<testBean><name>NodeTest</name><age>40</age></testBean>");
        final Map<String, Type<?>> nodeTypes = N.asMap("testBean", Type.of(TestBean.class));

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final TestBean byType = parser.deserialize(doc, null, Type.of(TestBean.class));
            Assertions.assertEquals("NodeTest", byType.getName());
            Assertions.assertEquals(40, byType.getAge());

            final TestBean byClass = parser.deserialize(doc, null, TestBean.class);
            Assertions.assertEquals("NodeTest", byClass.getName());

            final TestBean byNodeTypes = parser.deserialize(doc, null, nodeTypes);
            Assertions.assertEquals("NodeTest", byNodeTypes.getName());

            // the document element itself still reads the same way
            final TestBean fromElement = parser.deserialize(doc.getDocumentElement(), null, nodeTypes);
            Assertions.assertEquals("NodeTest", fromElement.getName());
        }

        // a document without a document element has no element to read
        final Document noRoot = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
        Assertions.assertNull(domParser.deserialize(noRoot, null, TestBean.class));
    }

    // G04-86: a null map key is written as the element <null>, but the ignore filter tested the bare null key,
    // so setIgnoredPropNames(Map.class, N.asSet("null")) did not filter it while the reader did - and a Set that
    // rejects a null argument threw from contains(null).
    @Test
    public void fixG04_aNullMapKeyIsIgnoredUnderTheNameItIsWrittenWith() {
        final Map<Object, String> withNullKey = new LinkedHashMap<>();
        withNullKey.put(null, "v1");
        withNullKey.put("k", "v2");

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            Assertions.assertEquals("<map><null>v1</null><k>v2</k></map>", parser.serialize(withNullKey));

            // filtered under the name the reader gives it back as
            Assertions.assertEquals("<map><k>v2</k></map>", parser.serialize(withNullKey, new XmlSerConfig().setIgnoredPropNames(Map.class, N.asSet("null"))));

            // a Set that rejects a null argument - the shape ParserConfig's own javadoc uses - no longer throws
            Assertions.assertEquals("<map><null>v1</null></map>",
                    parser.serialize(withNullKey, new XmlSerConfig().setIgnoredPropNames(Map.class, java.util.Set.of("k"))));
        }
    }

    // G04-85: the shape belongs to the bean element, not to the document. Decided once from the outermost
    // element, a bean nested in a map entry inherited the mode from the entry element (<p1>), which never
    // carries a `name` attribute, and the DOM reader then keyed every <property name=".."> child as "property"
    // and dropped it - silently, since an unmatched property is ignored by default.
    @Test
    public void fixG04_beanNestedInAMapEntryKeepsItsPropertiesInTheGenericShape() {
        final Map<String, TestBean> map = new LinkedHashMap<>();
        map.put("p1", new TestBean("John", 30));

        final XmlDeserConfig asBeans = XmlDeserConfig.create().setMapValueType(TestBean.class);

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final String xml = parser.serialize(map, XmlSerConfig.create().setTagByPropertyName(false));
            Assertions.assertTrue(xml.contains("<bean name=\"testBean\">"), xml);

            final Map<String, TestBean> back = parser.deserialize(xml, asBeans, Map.class);
            Assertions.assertEquals("John", back.get("p1").getName(), xml);
            Assertions.assertEquals(30, back.get("p1").getAge(), xml);
        }
    }

    // Fix pass 2026-09-08 (G04)

    // G04-85: the DOM reader decided "properties are named by a `name` attribute" from ANY attribute on the bean
    // element, so an ordinary <person name="John"> document was read in the generic <bean name=".."> shape.
    @Test
    public void fixG04_domTakesTheGenericShapeFromTheBeanElementItself() {
        // a hand-written root that merely carries a `name` attribute: its children are named by their elements
        final TestBean handWritten = domParser.deserialize("<testBean name=\"John\"><age name=\"name\">30</age></testBean>", null, TestBean.class);
        Assertions.assertEquals(30, handWritten.getAge());
        Assertions.assertNull(handWritten.getName());

        final TestBean plain = domParser.deserialize("<testBean name=\"John\"><age>30</age></testBean>", null, TestBean.class);
        Assertions.assertEquals(30, plain.getAge());

        // the generic shape this parser writes is still read by the `name` attribute
        final TestBean generic = domParser.deserialize("<bean name=\"testBean\"><property name=\"age\">30</property></bean>", null, TestBean.class);
        Assertions.assertEquals(30, generic.getAge());

        // R02: this is the ONE document shape on which the two backends now answer differently, and the only
        // new test here that cannot loop over both. The StAX reader resolves each element's name on its own
        // (resolveElementName: a non-empty `name` attribute always wins), so it reads the child as the property
        // "name"; before this fix the DOM reader agreed, because it took the mode from any `name` attribute on
        // the ROOT. That divergence is deliberate and is documented on resolveElementName - "the two agree on
        // every document either writer produces, but not on a hand-written one that mixes the two shapes" -
        // and it is pinned here so a change to either backend has to face it.
        final TestBean viaStax = staxParser.deserialize("<testBean name=\"John\"><age name=\"name\">30</age></testBean>", null, TestBean.class);
        Assertions.assertEquals("30", viaStax.getName());
        Assertions.assertEquals(0, viaStax.getAge());

        // every shape either writer actually produces still reads alike through both backends
        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            Assertions.assertEquals(30, parser.<TestBean> deserialize("<testBean name=\"John\"><age>30</age></testBean>", null, TestBean.class).getAge());
            Assertions.assertEquals(30,
                    parser.<TestBean> deserialize("<bean name=\"testBean\"><property name=\"age\">30</property></bean>", null, TestBean.class).getAge());
        }
    }

    @Test
    public void testRootCollectionUsesGenericTargetElementType() {
        final Type<List<TestBean>> targetType = Type.of(new TypeReference<List<TestBean>>() {
        });
        final String xml = "<list><testBean><name>A</name><age>1</age></testBean><testBean><name>B</name><age>2</age></testBean></list>";
        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final List<TestBean> result = parser.deserialize(xml, null, targetType);
            Assertions.assertEquals(2, result.size());
            Assertions.assertEquals("A", result.get(0).getName());
            Assertions.assertEquals(1, result.get(0).getAge());
            Assertions.assertEquals("B", result.get(1).getName());
            Assertions.assertEquals(2, result.get(1).getAge());
        }
    }

    @Test
    public void testIgnoredMapTextIsNotConvertedToConfiguredValueType() {
        XmlDeserConfig config = XmlDeserConfig.create().setMapValueType(Integer.class).setIgnoredPropNames(Map.class, N.asSet("skip"));
        for (String xml : new String[] { "<map><skip>not-an-integer</skip><keep>7</keep></map>",
                "<map><keep>7</keep><skip type=\"not-a-java-type\"><![CDATA[invalid]]></skip></map>",
                "<map><skip type=\"not-a-java-type\"><nested>invalid</nested></skip><keep>7</keep></map>" }) {
            for (XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
                Assertions.assertEquals(Map.of("keep", 7), parser.deserialize(xml, config, Map.class));
                MapEntity entity = parser.deserialize(xml, config, MapEntity.class);
                Assertions.assertEquals(Integer.valueOf(7), entity.<Integer> get("keep"));
                Assertions.assertFalse(entity.containsKey("skip"));
            }
        }
    }

    @Test
    public void testIgnoredProps_EdgeCase() {
        XmlDeserConfig cfg = new XmlDeserConfig().setIgnoredPropNames(TestBean.class, N.asSet("name"));
        TestBean result = staxParser.deserialize("<testBean><name>abc</name><age>30</age></testBean>", cfg, TestBean.class);
        Assertions.assertNull(result.getName());
        Assertions.assertEquals(30, result.getAge());
        TestBean domResult = domParser.deserialize("<testBean><name>abc</name><age>30</age></testBean>", cfg, TestBean.class);
        Assertions.assertNull(domResult.getName());
        Assertions.assertEquals(30, domResult.getAge());

        result = staxParser.deserialize("<testBean><age>30</age><name>abc</name><renamedField>keep</renamedField></testBean>", cfg, TestBean.class);
        Assertions.assertNull(result.getName());
        Assertions.assertEquals(30, result.getAge());
    }

    // G12-01: isCompactMapText reads the first non-whitespace code unit in place instead of copying the stripped text; the
    // decision is pinned for the whitespace String.strip()/isBlank() skip, for the characters they do not skip, for lone
    // surrogates and for a supplementary first code point, and for blank and null text.
    @Test
    public void testIsCompactMapText_pinsFirstNonWhitespaceDecision() {
        final String[] compact = { "{", "{}", "{\"a\":1}", "{]", " {\"a\":1} ", "\n\t {\"a\":1}\r\n", "\u2003{\"a\":1}\u2003", "\u3000{", "\u2028{", "\u2029{",
                "\u1680{", "\u2000{", "\u2001{", "\u2002{", "\u2004{", "\u2005{", "\u2006{", "\u2008{", "\u2009{", "\u200A{", "\u205F{", "\u001C{", "\u001D{",
                "\u001E{", "\u001F{", "\u000B{", "\u000C{", " \t\n\u000B\u000C\r\u001C\u001D\u001E\u001F\u2003{", "{\uD83D\uDE00", "{\uD800" };
        for (int i = 0; i < compact.length; i++) {
            Assertions.assertTrue(AbstractXmlParser.isCompactMapText(compact[i]), "compact[" + i + "]");
        }

        final String[] stray = { null, "", " ", "\n\t\r", "\u2003", "\u3000 \u2028", "\u000B\u000C\u001C\u001D\u001E\u001F", "\u00A0{\"a\":1}", "\u2007{",
                "\u202F{", "\u0085{", "\u200B{", "\uFEFF{", "\u0000{", "[1]", " [1] ", "x{", "\"{\"", " \uD83D\uDE00{", "\uD83D\uDE00{", "\uD800{", "\uDC00{",
                "\uDBFF\uDFFF{", "}", "}{", " \u00A0 {", "\u2003\u00A0{", "null", "true" };
        for (int i = 0; i < stray.length; i++) {
            Assertions.assertFalse(AbstractXmlParser.isCompactMapText(stray[i]), "stray[" + i + "]");
        }
    }

    // G12-01: whitespace around compact map text (ASCII, Unicode spaces and line separators) still reads the same map at
    // the root and inside a nested map element on both backends; blank text is still an empty map, and a leading
    // no-break space, NEL or supplementary character (not whitespace to String.strip()) still keeps the text from being
    // read as a compact map (the map stays empty, as before).
    @Test
    public void testIsCompactMapText_whitespaceAroundCompactMapTextStillReads() {
        final Type<Map<String, Integer>> rootType = Type.of("Map<String, Integer>");
        final Type<Map<String, Map<String, Integer>>> nestedType = Type.of("Map<String, Map<String, Integer>>");

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            for (final String padding : new String[] { "", " ", "\n    ", "\t\t", "\r\n", "&#x2003;", "&#x3000;", "&#x2028;", "&#x2029;", " &#x1680;\n" }) {
                final String root = "<map>" + padding + "{\"a\":1}" + padding + "</map>";
                Assertions.assertEquals(Map.of("a", 1), parser.deserialize(root, null, rootType), root);

                final String nested = "<map><k><map>" + padding + "{\"a\":1}" + padding + "</map></k></map>";
                Assertions.assertEquals(Map.of("k", Map.of("a", 1)), parser.deserialize(nested, null, nestedType), nested);
            }

            for (final String blank : new String[] { "", " ", "\n", "&#x2003;", "&#x3000;&#x2028;" }) {
                final String root = "<map>" + blank + "</map>";
                Assertions.assertEquals(Map.of(), parser.deserialize(root, null, rootType), root);
            }

            for (final String stray : new String[] { "&#xA0;", "&#x85;", "&#x1F600;", "&#x2007;", "&#x202F;", "&#x200B;" }) {
                final String root = "<map>" + stray + "{\"a\":1}</map>";
                Assertions.assertEquals(Map.of(), parser.deserialize(root, null, rootType), root);
            }
        }
    }

    @Test
    public void testIsSerializableByJson() {
        Assertions.assertTrue(staxParser.isSerializableByJson(new Integer[] { 1, 2, 3 }));
        Assertions.assertTrue(staxParser.isSerializableByJson(new Object[] { "string", 123, true }));
        Assertions.assertFalse(staxParser.isSerializableByJson(new Object[] { new TestBean(), new TestBean() }));
        Assertions.assertTrue(staxParser.isSerializableByJson(Arrays.asList("a", "b", "c")));
        Assertions.assertFalse(staxParser.isSerializableByJson(Arrays.asList(new TestBean(), new TestBean())));
        Assertions.assertFalse(staxParser.isSerializableByJson(Arrays.asList("string", new TestBean())));
    }

    @Test
    public void testNullElements_EdgeCase() {
        List<TestBean> beans = new ArrayList<>();
        beans.add(new TestBean("a", 1));
        beans.add(null);
        beans.add(new TestBean("b", 2));
        List<TestBean> result = staxParser.deserialize(staxParser.serialize(beans), new XmlDeserConfig().setElementType(TestBean.class), List.class);
        Assertions.assertEquals(3, result.size());
        Assertions.assertEquals("a", result.get(0).getName());
        Assertions.assertNull(result.get(1));
        Assertions.assertEquals("b", result.get(2).getName());

        TestBean[] array = staxParser.deserialize(staxParser.serialize(new TestBean[] { new TestBean("a", 1), null, new TestBean("b", 2) }),
                new XmlDeserConfig().setElementType(TestBean.class), TestBean[].class);
        Assertions.assertEquals(3, array.length);
        Assertions.assertEquals("a", array[0].getName());
        Assertions.assertNull(array[1]);
        Assertions.assertEquals("b", array[2].getName());
    }

    // G11-01: the empty element of a property-less class is pinned on both backends for the first write (the name tags
    // are built) and the later ones (the tags are cached per class): root, list, map value and bean property, both tag
    // styles, with type info, pretty format, and every way of choosing the naming policy
    @Test
    public void testWriteEmptyObject_pinnedOutputPerBackendAndConfig() {
        final XmlSerConfig lenient = XmlSerConfig.create().setFailOnEmptyBean(false);
        final String typeName = Type.of(PerfReviewMarker.class).name();
        final PerfReviewMarkerHolder holder = new PerfReviewMarkerHolder();
        holder.setFirst(new PerfReviewMarker());
        holder.setTag("t");
        final Map<String, Object> map = new LinkedHashMap<>();
        map.put("m", new PerfReviewMarker());
        map.put("n", "v");

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final String label = parser == staxParser ? "StAX" : "DOM";
            for (int round = 0; round < 3; round++) {
                Assertions.assertEquals("<perfReviewMarker></perfReviewMarker>", parser.serialize(new PerfReviewMarker(), lenient), label);
                Assertions.assertEquals("<list><perfReviewMarker></perfReviewMarker><perfReviewMarker></perfReviewMarker></list>",
                        parser.serialize(N.asList(new PerfReviewMarker(), new PerfReviewMarker()), lenient), label);
                Assertions.assertEquals("<map><m><perfReviewMarker></perfReviewMarker></m><n>v</n></map>", parser.serialize(map, lenient), label);
                Assertions.assertEquals("<perfReviewMarkerHolder><first><perfReviewMarker></perfReviewMarker></first><tag>t</tag></perfReviewMarkerHolder>",
                        parser.serialize(holder, lenient), label);
                Assertions.assertEquals("<perfReviewMarker type=\"" + typeName + "\"></perfReviewMarker>",
                        parser.serialize(new PerfReviewMarker(), XmlSerConfig.create().setFailOnEmptyBean(false).setWriteTypeInfo(true)), label);
                Assertions.assertEquals("<bean name=\"perfReviewMarker\"></bean>",
                        parser.serialize(new PerfReviewMarker(), XmlSerConfig.create().setFailOnEmptyBean(false).setTagByPropertyName(false)), label);
                Assertions.assertEquals("<bean name=\"perfReviewMarker\" type=\"" + typeName + "\"></bean>", parser.serialize(new PerfReviewMarker(),
                        XmlSerConfig.create().setFailOnEmptyBean(false).setTagByPropertyName(false).setWriteTypeInfo(true)), label);
                Assertions.assertEquals("<list>\n    <perfReviewMarker></perfReviewMarker>\n    <perfReviewMarker></perfReviewMarker>\n</list>",
                        parser.serialize(N.asList(new PerfReviewMarker(), new PerfReviewMarker()),
                                XmlSerConfig.create().setFailOnEmptyBean(false).setPrettyFormat(true)),
                        label);
                Assertions.assertEquals(
                        "<perfReviewMarkerHolder>\n    <first>\n        <perfReviewMarker></perfReviewMarker>\n    </first>\n    <tag>t</tag>\n</perfReviewMarkerHolder>",
                        parser.serialize(holder, XmlSerConfig.create().setFailOnEmptyBean(false).setPrettyFormat(true)), label);
                // the naming policy of the configuration, of the annotation, and the configuration over the annotation
                Assertions.assertEquals("<PERF_REVIEW_MARKER></PERF_REVIEW_MARKER>", parser.serialize(new PerfReviewMarker(),
                        XmlSerConfig.create().setFailOnEmptyBean(false).setPropNamingPolicy(NamingPolicy.SCREAMING_SNAKE_CASE)), label);
                Assertions.assertEquals("<perf-review-marker></perf-review-marker>",
                        parser.serialize(new PerfReviewMarker(), XmlSerConfig.create().setFailOnEmptyBean(false).setPropNamingPolicy(NamingPolicy.KEBAB_CASE)),
                        label);
                Assertions.assertEquals("<PerfReviewMarker></PerfReviewMarker>", parser.serialize(new PerfReviewMarker(),
                        XmlSerConfig.create().setFailOnEmptyBean(false).setPropNamingPolicy(NamingPolicy.UPPER_CAMEL_CASE)), label);
                Assertions.assertEquals("<perf_review_annotated_marker></perf_review_annotated_marker>",
                        parser.serialize(new PerfReviewAnnotatedMarker(), lenient), label);
                Assertions.assertEquals("<PerfReviewAnnotatedMarker></PerfReviewAnnotatedMarker>", parser.serialize(new PerfReviewAnnotatedMarker(),
                        XmlSerConfig.create().setFailOnEmptyBean(false).setPropNamingPolicy(NamingPolicy.UPPER_CAMEL_CASE)), label);
                // the strict default still rejects the class, with the same message
                final ParsingException strict = Assertions.assertThrows(ParsingException.class, () -> parser.serialize(new PerfReviewMarker()));
                Assertions.assertTrue(strict.getMessage().startsWith("Unsupported class: "), strict.getMessage());
            }
        }
    }

    @Test
    public void testReadByDOMParser() throws Exception {
        TestBean bean = domParser.readByDOMParser(document("<TestBean><name>DOMBean</name><age>66</age></TestBean>").getDocumentElement(), new XmlDeserConfig(),
                Type.of(TestBean.class));
        Assertions.assertEquals("DOMBean", bean.getName());
        Assertions.assertEquals(66, bean.getAge());

        bean = domParser.deserialize("<TestBean><?before value?><name>DOMBean</name><!-- between --><age>66</age></TestBean>", TestBean.class);
        Assertions.assertEquals("DOMBean", bean.getName());
        Assertions.assertEquals(66, bean.getAge());

        // A <property> element without the `name` attribute falls back to its own element name (G01-18), so it
        // is an unmatched property: skipped by default, reported under setIgnoreUnmatchedProperty(false).
        final String namelessProperty = "<bean name=\"TestBean\"><property>DOMBean</property><property name=\"age\">66</property></bean>";
        bean = domParser.deserialize(namelessProperty, new XmlDeserConfig().setIgnoreUnmatchedProperty(true), TestBean.class);
        Assertions.assertNull(bean.getName());
        Assertions.assertEquals(66, bean.getAge());

        ParsingException exception = Assertions.assertThrows(ParsingException.class,
                () -> domParser.deserialize(namelessProperty, new XmlDeserConfig().setIgnoreUnmatchedProperty(false), TestBean.class));
        Assertions.assertTrue(exception.getMessage().contains("Unknown property element: property"), exception.getMessage());

        Map result = domParser.readByDOMParser(document("<map><alpha>1</alpha><beta>2</beta></map>").getDocumentElement(), new XmlDeserConfig(),
                Type.of(Map.class));
        Assertions.assertEquals("1", result.get("alpha"));
        Assertions.assertEquals("2", result.get("beta"));
    }

    @Test
    public void testReadByStreamParser() throws Exception {
        XMLStreamReader xmlReader = XMLInputFactory.newFactory()
                .createXMLStreamReader(new StringReader("<TestBean><name>StreamBean</name><age>55</age><active>true</active></TestBean>"));
        while (xmlReader.hasNext() && xmlReader.getEventType() != XMLStreamConstants.START_ELEMENT) {
            xmlReader.next();
        }
        TestBean bean = staxParser.readByStreamParser(xmlReader, new XmlDeserConfig(), Type.of(TestBean.class));
        Assertions.assertEquals("StreamBean", bean.getName());
        Assertions.assertEquals(55, bean.getAge());
        Assertions.assertTrue(bean.isActive());

        xmlReader = XMLInputFactory.newFactory().createXMLStreamReader(new StringReader("<map><key1>val1</key1><key2>val2</key2></map>"));
        while (xmlReader.hasNext() && xmlReader.getEventType() != XMLStreamConstants.START_ELEMENT) {
            xmlReader.next();
        }
        Map result = staxParser.readByStreamParser(xmlReader, new XmlDeserConfig(), Type.of(Map.class));
        Assertions.assertEquals("val1", result.get("key1"));
        Assertions.assertEquals("val2", result.get("key2"));
    }

    // G10-01: the readers skip refineSlot for scalar, bean and Object slots (it hands back the schema itself for them) and still
    // refine container, array and wrapper slots. Pins every slot kind on the bean-property, map-entry and MapEntity-entry
    // branches of both backends, with and without global element / map-type configuration and per-key value types.
    @Test
    public void testReadSlots_scalarAndRefinableSlotsOnEveryBranch() {
        final String beanXml = "<g10SlotBean>" + G10_SLOT_BODY + "</g10SlotBean>";
        final String mapXml = "<map>" + G10_SLOT_BODY + "</map>";
        final String entityXml = "<slot>" + G10_SLOT_BODY + "</slot>";
        final Type<Map<String, Object>> mapType = Type.of("Map<String, Object>");

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            // Bean properties: the global element type reaches the open list, array, map and wrapper slots only; a scalar, an
            // Object and a bean slot keep their text / their own reader, with and without per-key value types.
            for (final boolean global : new boolean[] { false, true }) {
                for (final XmlDeserConfig config : new XmlDeserConfig[] { global ? g10Global(XmlDeserConfig.create()) : null,
                        global ? g10Global(g10PerKeyConfig()) : g10PerKeyConfig() }) {
                    final G10SlotBean bean = parser.deserialize(beanXml, config, G10SlotBean.class);
                    Assertions.assertEquals("5", bean.getText(), parser.toString());
                    Assertions.assertEquals(7, bean.getNumber());
                    Assertions.assertEquals("9", bean.getOpen());
                    Assertions.assertEquals(global ? List.of(1L, 2L) : List.of(1, 2), bean.getOpenList());
                    Assertions.assertArrayEquals(global ? new Object[] { 3L } : new Object[] { 3 }, bean.getOpenArray());
                    Assertions.assertEquals(global ? Map.of("k", 4L) : Map.of("k", 4), bean.getOpenMap());
                    Assertions.assertEquals(java.util.Optional.of(global ? List.of(6L) : List.of(6)), bean.getWrappedList());
                    Assertions.assertEquals("c", bean.getChild().getName());
                    Assertions.assertEquals(List.of(8L), bean.getTypedList());
                }
            }

            // Map and MapEntity entries without configuration: every value is its text, a nested element a map / a MapEntity.
            final Map<String, Object> plain = parser.deserialize(mapXml, null, mapType);
            Assertions.assertEquals("5", plain.get("text"), parser.toString());
            Assertions.assertEquals("7", plain.get("number"));
            Assertions.assertEquals("9", plain.get("open"));
            Assertions.assertEquals("[1, 2]", plain.get("openList"));
            Assertions.assertEquals("[3]", plain.get("openArray"));
            Assertions.assertEquals("{\"k\": 4}", plain.get("openMap"));
            Assertions.assertEquals("[6]", plain.get("wrappedList"));
            Assertions.assertEquals(Map.of("name", "c"), plain.get("child"));
            Assertions.assertEquals("[8]", plain.get("typedList"));
            final MapEntity plainEntity = parser.deserialize(entityXml, null, MapEntity.class);
            Assertions.assertEquals("slot", plainEntity.entityName());
            Assertions.assertEquals("5", plainEntity.props().get("text"));
            Assertions.assertEquals("[1, 2]", plainEntity.props().get("openList"));
            final MapEntity childEntity = (MapEntity) plainEntity.props().get("child");
            Assertions.assertEquals("g10SlotChild", childEntity.entityName());
            Assertions.assertEquals("c", childEntity.props().get("name"));

            // A global map value type on untyped entries: scalar text converts, and container text does not fit a Long.
            Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize(mapXml, g10Global(XmlDeserConfig.create()), mapType));
            Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize(entityXml, g10Global(XmlDeserConfig.create()), MapEntity.class));

            // Per-key value types, alone and under the global types: a configured scalar key keeps its own type, an open scalar
            // key takes the global map value type, and the container, array, wrapper and bean keys read their payload.
            for (final boolean global : new boolean[] { false, true }) {
                final XmlDeserConfig config = global ? g10Global(g10PerKeyConfig()) : g10PerKeyConfig();
                final Map<String, Object> map = parser.deserialize(mapXml, config, mapType);
                final MapEntity entity = parser.deserialize(entityXml, config, MapEntity.class);
                Assertions.assertEquals("slot", entity.entityName());
                for (final Map<String, Object> values : List.of(map, entity.props())) {
                    Assertions.assertEquals(global ? 5L : "5", values.get("text"), parser.toString());
                    Assertions.assertEquals(7, values.get("number"));
                    Assertions.assertEquals(global ? 9L : "9", values.get("open"));
                    Assertions.assertEquals(global ? List.of(1L, 2L) : List.of(1, 2), values.get("openList"));
                    Assertions.assertArrayEquals(global ? new Object[] { 3L } : new Object[] { 3 }, (Object[]) values.get("openArray"));
                    Assertions.assertEquals(global ? Map.of("k", 4L) : Map.of("k", 4), values.get("openMap"));
                    Assertions.assertEquals(java.util.Optional.of(global ? List.of(6L) : List.of(6)), values.get("wrappedList"));
                    Assertions.assertEquals("c", ((G10SlotChild) values.get("child")).getName());
                    Assertions.assertEquals(List.of(8L), values.get("typedList"));
                }
            }
        }
    }

    /**
     * P5-12: a String or a file is one whole document, so a second root element or trailing text must be
     * reported. A caller-supplied stream may carry further documents and is deliberately not drained.
     */
    @Test
    public void reviewFixes20260906_contentAfterRootElementIsRejectedForBoundedSources() throws IOException {
        final String valid = "<testBean><name>a</name></testBean>";

        for (final String trailing : new String[] { "<testBean/>", "junk", "<![CDATA[x]]>" }) {
            final String xml = valid + trailing;

            for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
                Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(xml, null, TestBean.class), xml);

                final File file = tempDir.resolve("trailing" + trailing.hashCode() + ".xml").toFile();
                java.nio.file.Files.write(file.toPath(), xml.getBytes());
                Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(file, null, TestBean.class), xml);
            }
        }

        // Whitespace, comments and processing instructions are legal after the root element.
        for (final String trailing : new String[] { "   ", "<!-- c -->", "<?pi x?>", "\n" }) {
            for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
                Assertions.assertEquals("a", parser.deserialize(valid + trailing, null, TestBean.class).getName(), trailing);
            }
        }

        // A caller-supplied stream or reader is not VALIDATED past the root element, so the first document is
        // still returned. It is not left intact: the StAX reader buffers ahead, so these small sources are
        // read to EOF and a large one would be left mid-token -- a second document cannot be read from it.
        Assertions.assertEquals("a", staxParser.deserialize(new StringReader(valid + "<testBean/>"), null, TestBean.class).getName());
        Assertions.assertEquals("a", staxParser.deserialize(new ByteArrayInputStream((valid + "<testBean/>").getBytes()), null, TestBean.class).getName());
    }

    /**
     * P5-09: a named String property element with no text is the empty string on both backends (2026-10-06: StAX used
     * to yield the property default, null, while DOM and the Abacus readers read the empty string the writer emits for
     * one). Properties of other types keep their defaults; the scalar {@code <e>} wrappers inside arrays/collections
     * convert from the empty string on both backends as before.
     */
    @Test
    public void reviewFixes20260906_emptyElementConventionIsBackendSpecific() {
        for (final String xml : new String[] { "<testBean><name/></testBean>", "<testBean><name></name></testBean>",
                "<testBean><name isNull=\"false\"/></testBean>" }) {
            Assertions.assertEquals("", staxParser.deserialize(xml, null, TestBean.class).getName(), xml);
            Assertions.assertEquals("", domParser.deserialize(xml, null, TestBean.class).getName(), xml);
        }

        // The explicit null marker means null on both.
        final String nullMarker = "<testBean><name isNull=\"true\"/></testBean>";
        Assertions.assertNull(staxParser.deserialize(nullMarker, null, TestBean.class).getName());
        Assertions.assertNull(domParser.deserialize(nullMarker, null, TestBean.class).getName());
    }

    /**
     * P5-13: {@code writeTypeInfo=true} makes both writers emit {@code type="MapEntity"}, which the DOM backend
     * rejected as an unsafe type attribute -- it could not read this parser's own output.
     */
    @Test
    public void reviewFixes20260906_mapEntityTypeAttributeIsAccepted() {
        final MapEntity entity = new MapEntity("Account");
        entity.set("name", "x");
        entity.set("id", 1);
        entity.set("nul", null);

        for (final XmlParserImpl writer : new XmlParserImpl[] { staxParser, domParser }) {
            final String xml = writer.serialize(entity, XmlSerConfig.create().setWriteTypeInfo(true));
            Assertions.assertTrue(xml.contains("type=\"MapEntity\""), xml);

            for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
                final MapEntity back = parser.deserialize(xml, null, MapEntity.class);
                Assertions.assertEquals("Account", back.entityName(), xml);
                Assertions.assertEquals("x", back.get("name"), xml);
                // Compared as text: the DOM backend decides whether to honour type attributes from the FIRST
                // child element, which is the isNull marker here, so it converts the value with the map's
                // default value type. Unchanged by this fix.
                Assertions.assertEquals("1", String.valueOf((Object) back.get("id")), xml);
                Assertions.assertNull(back.get("nul"), xml);
            }
        }

        // G05-109: both spellings the writers emit are accepted by the shared allowlist itself now - the parser
        // no longer carries a two-name special case for MapEntity.
        for (final String typeAttr : new String[] { "MapEntity", "com.landawn.abacus.util.MapEntity" }) {
            final String xml = "<Account type=\"" + typeAttr + "\"><name>x</name></Account>";

            for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
                Assertions.assertEquals("x", parser.deserialize(xml, null, MapEntity.class).get("name"), xml);
            }
        }

        // A type attribute that is not on the allowlist is still rejected.
        Assertions.assertThrows(ParsingException.class,
                () -> domParser.deserialize("<Account type=\"com.example.NotRegistered\"><name>x</name></Account>", null, MapEntity.class));
    }

    /**
     * P5-08: a map key becomes an element name, and XML has no escaping in name position, so a key that is not
     * an NCName silently produced an unreadable document ({@code <map><1>a</1></map>}).
     */
    @Test
    public void reviewFixes20260906_mapKeysMustBeValidXmlNames() {
        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final ParsingException exception = Assertions.assertThrows(ParsingException.class, () -> parser.serialize(N.asMap(1, "a")));
            Assertions.assertEquals("Map key '1' is not a valid XML element name", exception.getMessage());

            for (final String badKey : new String[] { "a b", "", "a<b", "a&b", "1x", "x:y", ".dot", "-dash" }) {
                final ParsingException failure = Assertions.assertThrows(ParsingException.class, () -> parser.serialize(N.asMap(badKey, "v")), badKey);
                Assertions.assertEquals("Map key '" + badKey + "' is not a valid XML element name", failure.getMessage());
            }

            // As a bean property, too.
            final MapKeyBean bean = new MapKeyBean();
            bean.setById(N.asMap(1, "a"));
            Assertions.assertThrows(ParsingException.class, () -> parser.serialize(bean));

            // A MapEntity property name is validated after the naming policy has been applied.
            final MapEntity entity = new MapEntity("Sample");
            entity.set("1bad", "v");
            final ParsingException entityFailure = Assertions.assertThrows(ParsingException.class, () -> parser.serialize(entity));
            Assertions.assertEquals("MapEntity property name '1bad' is not a valid XML element name", entityFailure.getMessage());
        }

        // Valid NCNames keep working, including non-ASCII letters and a decomposed accent.
        final String unicodeKey = "un" + (char) 0x00EF + "code";
        final String combiningKey = "e" + (char) 0x0301 + "cole";
        final Map<String, String> ok = new java.util.LinkedHashMap<>();
        ok.put("_x", "1");
        ok.put("a-b", "2");
        ok.put("a.b", "3");
        ok.put("k9", "4");
        ok.put(unicodeKey, "5");
        ok.put(combiningKey, "6");

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final String xml = parser.serialize(ok);
            final Map<String, String> back = parser.deserialize(xml, null, Map.class);
            Assertions.assertEquals(ok, back, xml);
        }

        // A null key is written as <null> and read back as the String "null" (unchanged, deliberate).
        final Map<String, String> withNullKey = new java.util.HashMap<>();
        withNullKey.put(null, "v");
        final String nullKeyXml = staxParser.serialize(withNullKey);
        Assertions.assertEquals("<map><null>v</null></map>", nullKeyXml);
        Assertions.assertEquals("v", staxParser.deserialize(nullKeyXml, null, Map.class).get("null"));

        // An ignored key is filtered before the check, so it does not fail the whole document.
        final Map<Object, String> ignored = new java.util.LinkedHashMap<>();
        ignored.put("keep", "1");
        ignored.put("a b", "2");
        final String filtered = staxParser.serialize(ignored, new XmlSerConfig().setIgnoredPropNames(Map.class, N.asSet("a b")));
        Assertions.assertEquals("<map><keep>1</keep></map>", filtered);
    }

    /**
     * P5-05: scalar elements of a mixed (bean + scalar) array or collection used to be written as bare text, so
     * {@code "s"} and {@code 1} fused into the single token {@code s1} and were lost on read. They are wrapped
     * in {@code <e>} now.
     */
    @Test
    public void reviewFixes20260906_mixedArrayAndCollectionElementsAreDelimited() {
        final TestBean inner = new TestBean("i", 3);
        final MixedBean bean = new MixedBean();
        bean.setObjs(new Object[] { inner, "s", 1, null });
        bean.setLos(Arrays.asList(inner, "s", 2));

        for (final boolean pretty : new boolean[] { false, true }) {
            for (final XmlParserImpl writer : new XmlParserImpl[] { staxParser, domParser }) {
                final String xml = writer.serialize(bean, XmlSerConfig.create().setPrettyFormat(pretty));
                Assertions.assertTrue(xml.contains("<e>s</e>"), xml);
                Assertions.assertTrue(xml.contains("<e>1</e>"), xml);
                Assertions.assertFalse(xml.contains("s1"), xml);

                for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
                    final MixedBean back = parser.deserialize(xml, null, MixedBean.class);
                    Assertions.assertEquals(4, back.getObjs().length, xml);
                    Assertions.assertInstanceOf(Map.class, back.getObjs()[0], xml);
                    Assertions.assertEquals("i", ((Map<?, ?>) back.getObjs()[0]).get("name"), xml);
                    Assertions.assertEquals("s", back.getObjs()[1], xml);
                    Assertions.assertEquals("1", back.getObjs()[2], xml);
                    Assertions.assertNull(back.getObjs()[3], xml);
                    Assertions.assertEquals(3, back.getLos().size(), xml);
                    Assertions.assertEquals("s", back.getLos().get(1), xml);
                    Assertions.assertEquals("2", back.getLos().get(2), xml);
                }
            }
        }

        // With type information each <e> carries its own type, so the scalars keep their Java types.
        final String typedXml = staxParser.serialize(bean, XmlSerConfig.create().setWriteTypeInfo(true));
        Assertions.assertTrue(typedXml.contains("<e type=\"String\">s</e>"), typedXml);
        Assertions.assertTrue(typedXml.contains("<e type=\"Integer\">1</e>"), typedXml);
        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final MixedBean back = parser.deserialize(typedXml, null, MixedBean.class);
            Assertions.assertEquals("s", back.getObjs()[1], typedXml);
            Assertions.assertEquals(1, back.getObjs()[2], typedXml);
            Assertions.assertNull(back.getObjs()[3], typedXml);
        }

        // Root-level mixed array and collection.
        for (final boolean typeInfo : new boolean[] { false, true }) {
            final XmlSerConfig config = XmlSerConfig.create().setWriteTypeInfo(typeInfo);
            final String arrayXml = staxParser.serialize(new Object[] { inner, "s", 1, null }, config);
            final String listXml = staxParser.serialize(Arrays.asList(inner, "s", 2), config);

            for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
                final Object[] backArray = parser.deserialize(arrayXml, null, Object[].class);
                Assertions.assertEquals(4, backArray.length, arrayXml);
                Assertions.assertNotNull(backArray[0], arrayXml);
                Assertions.assertEquals("s", backArray[1], arrayXml);
                Assertions.assertEquals(typeInfo ? (Object) 1 : (Object) "1", backArray[2], arrayXml);
                Assertions.assertNull(backArray[3], arrayXml);

                final List<?> backList = parser.deserialize(listXml, null, List.class);
                Assertions.assertEquals(3, backList.size(), listXml);
                Assertions.assertEquals("s", backList.get(1), listXml);
                Assertions.assertEquals(typeInfo ? (Object) 2 : (Object) "2", backList.get(2), listXml);
            }
        }

        // An all-serializable collection is still written as one JSON payload, not as <e> elements.
        final String jsonXml = staxParser.serialize(Arrays.asList("a", "b"));
        Assertions.assertFalse(jsonXml.contains("<e>"), jsonXml);
        Assertions.assertEquals(Arrays.asList("a", "b"), staxParser.deserialize(jsonXml, null, List.class));

        // Hand-written <e> elements are read as scalars by both backends: as Strings without type information,
        // and as the named type with it.
        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final String untyped = "<list><e>s</e><e>2</e></list>";
            Assertions.assertEquals(Arrays.asList("s", "2"), parser.deserialize(untyped, null, List.class), untyped);

            final String typed = "<list><e type=\"String\">s</e><e type=\"Integer\">2</e></list>";
            Assertions.assertEquals(Arrays.asList("s", 2), parser.deserialize(typed, null, List.class), typed);
        }
    }

    /**
     * T6-02: an empty {@code Optional}/{@code Nullable} property was written as the text {@code null}, which no
     * numeric or bean element type can read back; a tuple-like property was written with unquoted String slots,
     * so a comma inside a slot broke the value.
     */
    @Test
    public void reviewFixes20260906_optionalAndTupleProperties() {
        final OptionalBean empty = new OptionalBean();
        empty.setOs(Optional.empty());
        empty.setOi(Optional.empty());
        empty.setOi2(OptionalInt.empty());
        empty.setN(Nullable.of(null));
        Assertions.assertThrows(ParsingException.class, () -> staxParser.serialize(empty));
        empty.setN(Nullable.empty());
        empty.setP(Pair.of("a,b", 1));
        empty.setT(Tuple.of("x,y", 2));

        final String emptyXml = staxParser.serialize(empty, XmlSerConfig.create().setExclusion(Exclusion.NONE));
        Assertions.assertTrue(emptyXml.contains("<os isNull=\"true\" />"), emptyXml);
        Assertions.assertTrue(emptyXml.contains("<oi isNull=\"true\" />"), emptyXml);
        Assertions.assertTrue(emptyXml.contains("<oi2 isNull=\"true\" />"), emptyXml);
        Assertions.assertTrue(emptyXml.contains("<n isNull=\"true\" />"), emptyXml);
        Assertions.assertFalse(emptyXml.contains(">null<"), emptyXml);

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final OptionalBean back = parser.deserialize(emptyXml, null, OptionalBean.class);
            Assertions.assertFalse(back.getOs().isPresent(), emptyXml);
            Assertions.assertFalse(back.getOi().isPresent(), emptyXml);
            Assertions.assertFalse(back.getOi2().isPresent(), emptyXml);
            Assertions.assertFalse(back.getN().isPresent(), emptyXml);
            Assertions.assertEquals(Pair.of("a,b", 1), back.getP(), emptyXml);
            Assertions.assertEquals(Tuple.of("x,y", 2), back.getT(), emptyXml);
        }

        // Exclusion.NULL drops an empty optional exactly like a null property.
        final String excluded = staxParser.serialize(empty);
        Assertions.assertFalse(excluded.contains("<os"), excluded);
        Assertions.assertFalse(excluded.contains("<oi2"), excluded);

        final OptionalBean present = new OptionalBean();
        present.setOs(Optional.of("null"));
        present.setOi(Optional.of(7));
        present.setOi2(OptionalInt.of(8));
        present.setN(Nullable.of("v"));
        present.setP(Pair.of("a,b", 1));
        present.setT(Tuple.of("x,y", 2));

        for (final boolean typeInfo : new boolean[] { false, true }) {
            final String xml = staxParser.serialize(present, XmlSerConfig.create().setExclusion(Exclusion.NONE).setWriteTypeInfo(typeInfo));
            Assertions.assertTrue(xml.contains("<os>null</os>"), xml);
            Assertions.assertTrue(xml.contains("<oi>7</oi>"), xml);

            for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
                final OptionalBean back = parser.deserialize(xml, null, OptionalBean.class);
                // The text "null" is a value here, not the empty marker: it must come back as a present Optional.
                Assertions.assertEquals("null", back.getOs().get(), xml);
                Assertions.assertEquals(7, back.getOi().get(), xml);
                Assertions.assertEquals(8, back.getOi2().get(), xml);
                Assertions.assertEquals("v", back.getN().get(), xml);
                Assertions.assertEquals("a,b", back.getP().left(), xml);
                Assertions.assertEquals(1, back.getP().right(), xml);
                Assertions.assertEquals("x,y", back.getT()._1, xml);
                Assertions.assertEquals(2, back.getT()._2, xml);
            }
        }
    }

    /**
     * P5-01: a pretty-printed bean holding a nested bean with no written property must round trip. The
     * whitespace between the nested start and end tags used to be treated as scalar text of the OUTER
     * property, so the outer PropInfo received the nested instance and threw ClassCastException.
     */
    @Test
    public void reviewFixes20260906_prettyEmptyNestedBeanRoundTrips() {
        final OuterBean original = newOuterBean();

        for (final Exclusion exclusion : new Exclusion[] { Exclusion.NULL, Exclusion.DEFAULT, Exclusion.NONE }) {
            for (final boolean pretty : new boolean[] { false, true }) {
                final XmlSerConfig config = XmlSerConfig.create().setPrettyFormat(pretty).setExclusion(exclusion);
                final String xml = staxParser.serialize(original, config);

                for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
                    final String label = exclusion + "/pretty=" + pretty + "/" + parser + " " + xml;
                    final OuterBean back = parser.deserialize(xml, null, OuterBean.class);
                    Assertions.assertEquals("n", back.getName(), label);
                    Assertions.assertNotNull(back.getInner(), label);
                    Assertions.assertNull(back.getInner().getA(), label);
                    Assertions.assertNull(back.getInner().getB(), label);
                    Assertions.assertEquals("t", back.getTail(), label);
                    Assertions.assertEquals(1, back.getInners().size(), label);
                    Assertions.assertEquals("x", back.getInners().get(0).getA(), label);
                    Assertions.assertEquals(1, back.getMap().get("k"), label);
                    Assertions.assertEquals(Arrays.asList("a", "b"), back.getStrs(), label);
                }
            }
        }

        // Hand-written equivalents of the whitespace-only nested element, plus a CDATA variant.
        for (final String body : new String[] { "<nullableOnlyBean>\n  </nullableOnlyBean>", "<nullableOnlyBean><![CDATA[  ]]></nullableOnlyBean>",
                "<nullableOnlyBean></nullableOnlyBean>", "<nullableOnlyBean/>" }) {
            final String xml = "<outerBean><name>n</name><inner>" + body + "</inner><tail>t</tail></outerBean>";

            for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
                final OuterBean back = parser.deserialize(xml, null, OuterBean.class);
                Assertions.assertNotNull(back.getInner(), body);
                Assertions.assertNull(back.getInner().getA(), body);
                Assertions.assertEquals("t", back.getTail(), body);
            }
        }

        // Text inside the nested bean element is not a property value; it is ignored, as the DOM backend does.
        final String junk = "<outerBean><name>n</name><inner><nullableOnlyBean>junk</nullableOnlyBean></inner><tail>t</tail></outerBean>";
        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final OuterBean back = parser.deserialize(junk, null, OuterBean.class);
            Assertions.assertNotNull(back.getInner());
            Assertions.assertEquals("t", back.getTail());
        }
    }

    /**
     * P5-10: a processing instruction is not character data, so the text around it must be coalesced. The StAX
     * reader stopped at the instruction and dropped everything before it.
     */
    @Test
    public void reviewFixes20260906_processingInstructionKeepsSurroundingText() {
        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            Assertions.assertEquals("ab", parser.deserialize("<testBean><name>a<?pi x?>b</name></testBean>", null, TestBean.class).getName());
            Assertions.assertEquals("ab", parser.deserialize("<testBean><name>a<!-- c -->b</name></testBean>", null, TestBean.class).getName());

            // ... and an instruction between two properties changes nothing.
            final TestBean between = parser.deserialize("<testBean><name>a</name><?pi x?><age>7</age></testBean>", null, TestBean.class);
            Assertions.assertEquals("a", between.getName());
            Assertions.assertEquals(7, between.getAge());

            final Map<?, ?> map = parser.deserialize("<map><k>a<?pi x?>b</k></map>", null, Map.class);
            Assertions.assertEquals("ab", map.get("k"));
        }
    }

    /**
     * P5-06: an {@code isJsonRawValue} payload was written without any escaping, so any JSON holding
     * {@code <}, {@code &} or {@code ]]>} produced a document neither backend could read.
     */
    @Test
    public void reviewFixes20260906_rawJsonPayloadStaysWellFormed() {
        final String euro = "{\"k\":\"" + (char) 0x20AC + "\"}";

        for (final String payload : new String[] { "{\"k\":\"v\"}", "{\"k\":\"a<b\"}", "{\"k\":\"a&b\"}", "{\"k\":\"]]>\"}", "{\"k\":\"&amp;\"}", euro }) {
            final RawXmlBean bean = new RawXmlBean();
            bean.setName("doc");
            bean.setPayload(payload);

            for (final XmlParserImpl writer : new XmlParserImpl[] { staxParser, domParser }) {
                final String xml = writer.serialize(bean);

                for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
                    Assertions.assertEquals(payload, parser.deserialize(xml, null, RawXmlBean.class).getPayload(), xml);
                }
            }
        }

        // Quotes stay verbatim (only the three markup characters are escaped).
        final RawXmlBean bean = new RawXmlBean();
        bean.setPayload("{\"k\":\"a<b&c\"}");
        final String xml = staxParser.serialize(bean);
        Assertions.assertTrue(xml.contains("{\"k\":\"a&lt;b&amp;c\"}"), xml);
        Assertions.assertFalse(xml.contains("&quot;"), xml);
    }

    /**
     * P5-15: a cyclic graph is rejected by the serialization depth guard instead of unwinding in a
     * StackOverflowError; a deep but finite graph still serializes.
     */
    @Test
    public void reviewFixes20260906_serializationDepthGuard() {
        CircularRefBean deep = new CircularRefBean();
        deep.setName("leaf");

        for (int i = 0; i < 100; i++) {
            final CircularRefBean parent = new CircularRefBean();
            parent.setName("level" + i);
            parent.setReference(deep);
            deep = parent;
        }

        Assertions.assertTrue(staxParser.serialize(deep).contains("leaf"));

        for (int i = 0; i < 200; i++) {
            final CircularRefBean parent = new CircularRefBean();
            parent.setName("level" + i);
            parent.setReference(deep);
            deep = parent;
        }

        final CircularRefBean tooDeep = deep;
        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final ParsingException exception = Assertions.assertThrows(ParsingException.class, () -> parser.serialize(tooDeep));
            Assertions.assertTrue(exception.getMessage().contains("Serialization nesting depth exceeded " + XmlParserImpl.MAX_SERIALIZATION_DEPTH),
                    exception.getMessage());
        }

        // The counter is per thread and released again, so the next serialization starts from zero.
        Assertions.assertTrue(staxParser.serialize(new TestBean("after", 1)).contains("after"));
    }

    /**
     * P5-02/P5-03: {@code tagByPropertyName=false} output must be readable again. The StAX reader ignored the
     * {@code name} attribute (every property was silently dropped) and the DOM reader demanded one on map
     * entries ("Missing 'name' attribute on XML element: k").
     */
    @Test
    public void reviewFixes20260906_tagByPropertyNameFalseRoundTrips() {
        final OuterBean original = newOuterBean();

        for (final boolean typeInfo : new boolean[] { false, true }) {
            for (final boolean pretty : new boolean[] { false, true }) {
                final XmlSerConfig config = XmlSerConfig.create().setTagByPropertyName(false).setWriteTypeInfo(typeInfo).setPrettyFormat(pretty);

                for (final XmlParserImpl writer : new XmlParserImpl[] { staxParser, domParser }) {
                    final String xml = writer.serialize(original, config);
                    Assertions.assertTrue(xml.contains("<property name=\"name\""), xml);

                    for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
                        final String label = "typeInfo=" + typeInfo + "/pretty=" + pretty + " " + xml;
                        final OuterBean back = parser.deserialize(xml, null, OuterBean.class);
                        Assertions.assertEquals("n", back.getName(), label);
                        Assertions.assertEquals("t", back.getTail(), label);
                        Assertions.assertNotNull(back.getInner(), label);
                        Assertions.assertEquals(1, back.getInners().size(), label);
                        Assertions.assertEquals("x", back.getInners().get(0).getA(), label);
                        Assertions.assertEquals(1, back.getMap().get("k"), label);
                        Assertions.assertEquals(Arrays.asList("a", "b"), back.getStrs(), label);
                    }
                }
            }
        }

        // An unmatched <property name="..."> element is still reported when unmatched properties are rejected.
        final String unknown = "<bean name=\"outerBean\"><property name=\"nope\">1</property></bean>";
        Assertions.assertThrows(ParsingException.class,
                () -> staxParser.deserialize(unknown, XmlDeserConfig.create().setIgnoreUnmatchedProperty(false), OuterBean.class));
        Assertions.assertNull(staxParser.deserialize(unknown, XmlDeserConfig.create().setIgnoreUnmatchedProperty(true), OuterBean.class).getName());

        // Untyped read: the map entity keeps the real property names, not the literal element name "property".
        final String xml = staxParser.serialize(original, XmlSerConfig.create().setTagByPropertyName(false));
        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final MapEntity entity = parser.deserialize(xml, null, MapEntity.class);
            Assertions.assertTrue(entity.containsKey("name"), entity.keySet().toString());
            Assertions.assertEquals("n", entity.get("name"));
            Assertions.assertFalse(entity.containsKey("property"), entity.keySet().toString());
        }
    }

    /**
     * P5-04: with {@code writeTypeInfo=true} the DOM backend read a {@code List<Bean>} property back as a list
     * of HashMaps, because the resolved {@code type} attribute was reduced to a raw Class.
     */
    @Test
    public void reviewFixes20260906_writeTypeInfoKeepsGenericElementTypes() {
        final TestBean original = new TestBean("outer", 1);
        final TestBean child = new TestBean("child", 2);
        original.setNested(child);
        original.setMoreNested(Arrays.asList(child));

        for (final boolean pretty : new boolean[] { false, true }) {
            final XmlSerConfig config = XmlSerConfig.create().setWriteTypeInfo(true).setPrettyFormat(pretty);

            for (final XmlParserImpl writer : new XmlParserImpl[] { staxParser, domParser }) {
                final String xml = writer.serialize(original, config);

                for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
                    final TestBean back = parser.deserialize(xml, null, TestBean.class);
                    Assertions.assertEquals(1, back.getMoreNested().size(), xml);
                    Assertions.assertEquals(TestBean.class, back.getMoreNested().get(0).getClass(), xml);
                    Assertions.assertEquals("child", back.getMoreNested().get(0).getName(), xml);
                    Assertions.assertEquals(2, back.getMoreNested().get(0).getAge(), xml);
                    Assertions.assertEquals("child", back.getNested().getName(), xml);
                }
            }
        }

        // A type attribute without type arguments must not replace the declared List<TestBean>.
        final String rawTypeXml = "<testBean><name>outer</name><moreNested type=\"ArrayList\">"
                + "<testBean><name>child</name><age>2</age></testBean></moreNested></testBean>";
        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final TestBean back = parser.deserialize(rawTypeXml, null, TestBean.class);
            Assertions.assertEquals(TestBean.class, back.getMoreNested().get(0).getClass());
            Assertions.assertEquals("child", back.getMoreNested().get(0).getName());
        }
    }

    /**
     * P5-07: text XML 1.0 cannot carry was written as a numeric character reference (or raw, for surrogates),
     * producing a document that no XML reader accepts. It is now rejected while serializing.
     */
    @Test
    public void reviewFixes20260906_xmlIllegalCharactersAreRejected() {
        final String[] illegal = { "ctl" + (char) 1 + "x", "nul" + (char) 0 + "x", "ff" + (char) 12 + "x", "lone" + (char) 0xD800 + "sur",
                "fffe" + (char) 0xFFFE, "ffff" + (char) 0xFFFF };

        for (final String value : illegal) {
            final TestBean bean = new TestBean(value, 1);

            for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
                final ParsingException exception = Assertions.assertThrows(ParsingException.class, () -> parser.serialize(bean));
                Assertions.assertTrue(exception.getMessage().startsWith("Property 'name' contains U+"), exception.getMessage());
                Assertions.assertTrue(exception.getMessage().endsWith("which cannot be represented in XML 1.0"), exception.getMessage());
            }
        }

        // Legal text still round trips, including the characters that look suspicious.
        final String[] legal = { "ok\t\n\r", "del" + (char) 0x7F, "nel" + (char) 0x85, "sep" + (char) 0x2028, "bom" + (char) 0xFEFF,
                "emoji" + new String(Character.toChars(0x1F600)), "plain" };

        for (final String value : legal) {
            final TestBean bean = new TestBean(value, 1);

            for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
                Assertions.assertEquals(value, parser.deserialize(parser.serialize(bean), null, TestBean.class).getName(), value);
            }
        }

        // A map value, an array element and a collection element are checked as well.
        Assertions.assertThrows(ParsingException.class, () -> staxParser.serialize(N.asMap("k", "v" + (char) 1)));
        Assertions.assertThrows(ParsingException.class, () -> staxParser.serialize(new Object[] { new TestBean("a", 1), "v" + (char) 1 }));
        Assertions.assertThrows(ParsingException.class, () -> staxParser.serialize(Arrays.asList(new TestBean("a", 1), "v" + (char) 1)));

        // An unset char has no XML representation when explicitly included by Exclusion.NONE.
        final PrimitiveBean primitives = new PrimitiveBean();
        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            Assertions.assertThrows(ParsingException.class, () -> parser.serialize(primitives, XmlSerConfig.create().setExclusion(Exclusion.NONE)));
        }
    }

    /**
     * Self-review R2 of T6-02 / P5-05: the same rule for an ARRAY or COLLECTION element of a mixed value. An
     * empty wrapper now produces the {@code <null isNull="true" />} marker both backends read as {@code null}
     * (it used to produce {@code <e></e>}: {@code null} on StAX, {@code ""} on DOM), and a present one carries
     * the UNWRAPPED value's type, so it survives a {@code writeTypeInfo} round trip.
     */
    @Test
    public void reviewFixes20260907_optionalCollectionElementsUseTheNullMarker() {
        final TestBean bean = new TestBean("b", 1);
        final MixedBean mixed = new MixedBean();
        mixed.setObjs(new Object[] { bean, Optional.empty(), Optional.of(7), Nullable.empty() });
        mixed.setLos(new ArrayList<>(Arrays.asList(bean, Optional.empty(), OptionalInt.of(9))));

        for (final boolean typeInfo : new boolean[] { false, true }) {
            final String xml = staxParser.serialize(mixed, XmlSerConfig.create().setWriteTypeInfo(typeInfo));

            Assertions.assertFalse(xml.contains("<e></e>"), xml);
            Assertions.assertFalse(xml.contains("Optional"), xml);
            Assertions.assertFalse(xml.contains("Nullable"), xml);
            Assertions.assertTrue(xml.contains("<null isNull=\"true\" />"), xml);

            for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
                final MixedBean back = parser.deserialize(xml, null, MixedBean.class);

                Assertions.assertEquals(4, back.getObjs().length, xml);
                Assertions.assertNull(back.getObjs()[1], xml);
                Assertions.assertEquals(typeInfo ? (Object) 7 : (Object) "7", back.getObjs()[2], xml);
                Assertions.assertNull(back.getObjs()[3], xml);

                Assertions.assertEquals(3, back.getLos().size(), xml);
                Assertions.assertNull(back.getLos().get(1), xml);
                Assertions.assertEquals(typeInfo ? (Object) 9 : (Object) "9", back.getLos().get(2), xml);
            }
        }
    }

    /**
     * Self-review R2 of P5-02: the StAX MAP branch resolved a key from the element's local name only, so a
     * {@code tagByPropertyName=false} document read into a {@code Map} (directly, or as an untyped nested value
     * of a mixed array or collection) came back with the literal key {@code "property"} for every entry, while
     * the DOM backend returned the real names.
     */
    @Test
    public void reviewFixes20260907_tagByPropertyNameFalseReadAsMap() {
        final OuterBean original = newOuterBean();
        final String xml = staxParser.serialize(original, XmlSerConfig.create().setTagByPropertyName(false));

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final Map<?, ?> back = parser.deserialize(xml, null, Map.class);

            Assertions.assertEquals("n", back.get("name"), back.keySet().toString());
            Assertions.assertEquals("t", back.get("tail"), back.keySet().toString());
            Assertions.assertFalse(back.containsKey("property"), back.keySet().toString());
        }

        // The same through the mixed array/collection path, where the element is read with the map type.
        final MixedBean mixed = new MixedBean();
        mixed.setObjs(new Object[] { newOuterBean(), "s" });
        final String mixedXml = staxParser.serialize(mixed, XmlSerConfig.create().setTagByPropertyName(false));

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final Object[] objs = parser.deserialize(mixedXml, null, MixedBean.class).getObjs();

            Assertions.assertEquals(2, objs.length, mixedXml);
            Assertions.assertEquals("n", ((Map<?, ?>) objs[0]).get("name"), mixedXml);
            Assertions.assertEquals("s", objs[1], mixedXml);
        }

        // A map written by this parser has no `name` attribute, so plain map reading is unchanged.
        final Map<String, Object> plain = new LinkedHashMap<>();
        plain.put("name", "v");
        plain.put("k2", "w");
        final String plainXml = staxParser.serialize(plain);

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final Map<?, ?> back = parser.deserialize(plainXml, null, Map.class);

            Assertions.assertEquals("v", back.get("name"), plainXml);
            Assertions.assertEquals("w", back.get("k2"), plainXml);
        }
    }

    /**
     * G05-108: the two backends applied different rules for recognising the {@code <e>} scalar wrapper - the DOM
     * reader also required the element to have no children, which a stream reader cannot test - so a hand-written
     * {@code <e>} with child elements read as text through StAX and as a nested container through DOM. The DOM
     * reader now applies the documented name-based rule everywhere the StAX reader does, including the root
     * array/collection path, which had no {@code <e>} handling of its own at all.
     */
    @Test
    public void reviewFixes20260908_scalarEleWrapperIsRecognisedAlikeByBothBackends() {
        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final String mixed = "<list><e><sub>1</sub></e></list>";
            Assertions.assertEquals(Arrays.asList("1"), parser.deserialize(mixed, null, List.class), mixed);

            final String mixedArray = "<array><e><sub>1</sub></e><e>2</e></array>";
            Assertions.assertArrayEquals(new Object[] { "1", "2" }, parser.deserialize(mixedArray, null, Object[].class), mixedArray);

            // a declared element type that is a bean, map or map entity still wins over the name
            final String beanElement = "<list><e><name>i</name></e></list>";
            final List<?> asBeans = parser.deserialize(beanElement, XmlDeserConfig.create().setElementType(TestBean.class), List.class);
            Assertions.assertEquals("i", ((TestBean) asBeans.get(0)).getName(), beanElement);

            // scalar wrappers keep reading as before, with and without a type attribute
            Assertions.assertEquals(Arrays.asList("s", "2"), parser.deserialize("<list><e>s</e><e>2</e></list>", null, List.class));
            Assertions.assertEquals(Arrays.asList("s", 2),
                    parser.deserialize("<list><e type=\"String\">s</e><e type=\"Integer\">2</e></list>", null, List.class));
            // ... including a primitive type name, which the DOM reader used to drop back to String
            Assertions.assertEquals(Arrays.asList(1, 2L), parser.deserialize("<list><e type=\"int\">1</e><e type=\"long\">2</e></list>", null, List.class));
            // the null marker still wins over the wrapper
            Assertions.assertEquals(Arrays.asList(null, "1"), parser.deserialize("<list><e isNull=\"true\"/><e>1</e></list>", null, List.class));
        }
    }

    // R02: the map-key / MapEntity element-name check was never extended to a bean property, although
    // ParserUtil.XmlNameTag escapes such a name only for the <property name=".."> style and its own comment
    // says the element-name check "belongs to the writers". @JsonProperty("a b") therefore wrote
    // <a b>v</a b>, exactly the document-no-reader-accepts this family of checks exists to prevent.
    @Test
    public void reviewR02_beanPropertyCustomNameIsCheckedAsAnXmlElementName() {
        final CustomXmlPropNameBean bean = new CustomXmlPropNameBean();
        bean.value = "v";

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final ParsingException failure = Assertions.assertThrows(ParsingException.class, () -> parser.serialize(bean));
            Assertions.assertEquals("Property name 'a b' is not a valid XML element name", failure.getMessage());

            // the generic <bean name=".."><property name=".."> shape puts the name in attribute position,
            // where XmlNameTag escapes it - that document is well-formed, so it must keep working
            Assertions.assertEquals("<bean name=\"customXmlPropNameBean\"><property name=\"a b\">v</property></bean>",
                    parser.serialize(bean, XmlSerConfig.create().setTagByPropertyName(false)));

            // the same holds for a name XmlNameTag CAN escape in attribute position: escaping is not
            // available in element-name position, so the two styles must answer differently
            // (ParserUtilTest.reviewFixes20260908_xmlNameTagEscapesTheAnnotationNameInAttributePosition
            // covers the attribute half of exactly this bean)
            final MarkupXmlPropNameBean markup = new MarkupXmlPropNameBean();
            markup.value = "v";
            Assertions.assertEquals("Property name 'a&b' is not a valid XML element name",
                    Assertions.assertThrows(ParsingException.class, () -> parser.serialize(markup)).getMessage());
            Assertions.assertEquals("<bean name=\"markupXmlPropNameBean\"><property name=\"a&amp;b\">v</property></bean>",
                    parser.serialize(markup, XmlSerConfig.create().setTagByPropertyName(false)));

            // a property that is not written cannot make serialization fail, as for an ignored map key
            Assertions.assertEquals("<customXmlPropNameBean></customXmlPropNameBean>",
                    parser.serialize(bean, XmlSerConfig.create().setIgnoredPropNames(CustomXmlPropNameBean.class, N.asSet("value"))));
            Assertions.assertEquals("<customXmlPropNameBean></customXmlPropNameBean>", parser.serialize(new CustomXmlPropNameBean()));

            // and an ordinary or valid custom name is written byte-for-byte as before
            final PlainCustomXmlPropNameBean plain = new PlainCustomXmlPropNameBean();
            plain.value = "v";
            Assertions.assertEquals("<plainCustomXmlPropNameBean><user_id>v</user_id></plainCustomXmlPropNameBean>", parser.serialize(plain));

            final TestBean ordinary = new TestBean();
            ordinary.setName("n");
            Assertions.assertTrue(parser.serialize(ordinary).contains("<name>n</name>"));
        }
    }

    // X03/R03-8, the second half: the element-name check above covers tagByPropertyName=true, but with
    // tagByPropertyName=false the name goes in ATTRIBUTE position, where XmlNameTag escapes it - and escaping a
    // character XML 1.0 has no representation for produces <property name="a&#x1;b">, which this parser's own
    // reader rejects with "Illegal character entity". An isolated surrogate went out raw. The same code unit in
    // a property VALUE was already rejected up front, so the two positions disagreed.
    @Test
    public void reviewX03_R03_8_attributeStyleRejectsAPropertyNameXmlCannotRepresent() {
        final XmlSerConfig generic = XmlSerConfig.create().setTagByPropertyName(false);

        final ControlCharXmlPropNameBean ctrl = new ControlCharXmlPropNameBean();
        ctrl.value = "v";
        final LoneSurrogateXmlPropNameBean surrogate = new LoneSurrogateXmlPropNameBean();
        surrogate.value = "v";

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            Assertions.assertEquals("Property name 'a" + (char) 1 + "b' contains U+0001, which cannot be represented in XML 1.0",
                    Assertions.assertThrows(ParsingException.class, () -> parser.serialize(ctrl, generic)).getMessage());
            Assertions.assertEquals("Property name 'a" + (char) 0xD800 + "b' contains U+D800, which cannot be represented in XML 1.0",
                    Assertions.assertThrows(ParsingException.class, () -> parser.serialize(surrogate, generic)).getMessage());

            // element-name position rejects the same two names, as it did before, with its own message
            Assertions.assertEquals("Property name 'a" + (char) 1 + "b' is not a valid XML element name",
                    Assertions.assertThrows(ParsingException.class, () -> parser.serialize(ctrl)).getMessage());
            Assertions.assertEquals("Property name 'a" + (char) 0xD800 + "b' is not a valid XML element name",
                    Assertions.assertThrows(ParsingException.class, () -> parser.serialize(surrogate)).getMessage());

            // a property that is not written still cannot make serialization fail
            Assertions.assertEquals("<bean name=\"controlCharXmlPropNameBean\"></bean>", parser.serialize(new ControlCharXmlPropNameBean(), generic));

            // and a name that only needs ESCAPING is still written, and still round-trips
            final MarkupXmlPropNameBean markup = new MarkupXmlPropNameBean();
            markup.value = "v";
            final String xml = parser.serialize(markup, generic);
            Assertions.assertEquals("<bean name=\"markupXmlPropNameBean\"><property name=\"a&amp;b\">v</property></bean>", xml);
            Assertions.assertEquals("v", parser.deserialize(xml, MarkupXmlPropNameBean.class).value);
        }
    }

    // X03/R03-9: writeMap took key.toString() for an Optional/Nullable key, so a PRESENT wrapper key failed
    // ("Map key 'Optional[k]' is not a valid XML element name") and an EMPTY one was written as the element
    // <Optional.empty>, which reads back as the String key "Optional.empty". JsonParserImpl and
    // AbacusXmlParserImpl.writeMap both unwrap a key; this writer was the one left out.
    @Test
    public void reviewX03_R03_9_wrapperMapKeyIsUnwrappedBeforeItBecomesTheElementName() {
        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            Assertions.assertEquals("<map><k>c</k></map>", parser.serialize(oneEntryMap(Optional.of("k"), "c")));
            Assertions.assertEquals("<map><k>c</k></map>", parser.serialize(oneEntryMap(Nullable.of("k"), "c")));
            Assertions.assertEquals("<map><k>c</k></map>", parser.serialize(oneEntryMap(java.util.Optional.of("k"), "c")));

            // an empty wrapper key is the null key, exactly as the value side treats an empty wrapper
            Assertions.assertEquals("<map><null>c</null></map>", parser.serialize(oneEntryMap(Optional.empty(), "c")));
            Assertions.assertEquals("<map><null>c</null></map>", parser.serialize(oneEntryMap(Nullable.empty(), "c")));
            Assertions.assertEquals("<map><null>c</null></map>", parser.serialize(oneEntryMap(java.util.Optional.empty(), "c")));

            // ... and the document reads back, which it could not before
            Assertions.assertEquals(oneEntryMap("k", "c"), parser.deserialize(parser.serialize(oneEntryMap(Optional.of("k"), "c")), Map.class));

            // the ignoredPropNames filter sees the key the entry is written under, not the wrapper's toString
            Assertions.assertEquals("<map></map>",
                    parser.serialize(oneEntryMap(Optional.of("k"), "c"), XmlSerConfig.create().setIgnoredPropNames(Map.class, N.asSet("k"))));
            Assertions.assertEquals("<map></map>",
                    parser.serialize(oneEntryMap(Optional.empty(), "c"), XmlSerConfig.create().setIgnoredPropNames(Map.class, N.asSet("null"))));

            // unchanged: a plain key, a null key, and a wrapper VALUE
            Assertions.assertEquals("<map><k>c</k></map>", parser.serialize(oneEntryMap("k", "c")));
            Assertions.assertEquals("<map><null>c</null></map>", parser.serialize(oneEntryMap(null, "c")));
            Assertions.assertEquals("<map><k>c</k></map>", parser.serialize(oneEntryMap("k", Optional.of("c"))));
            Assertions.assertEquals("<map><k isNull=\"true\" /></map>", parser.serialize(oneEntryMap("k", Optional.empty())));
        }
    }

    @Test
    public void testRootGenericTypesPreserveExplicitConfigAndNestedValues() {
        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final Type<List<Integer>> integers = Type.of("List<Integer>");
            Assertions.assertEquals(List.of(Map.of("name", "A")), parser.deserialize("<list><testBean><name>A</name></testBean></list>",
                    XmlDeserConfig.create().setElementType(Map.class), Type.of(new TypeReference<List<TestBean>>() {
                    })));
            Assertions.assertEquals(List.of(), parser.deserialize("<list/>", null, integers));

            final Type<Map<Integer, Integer>> mapType = Type.of("Map<Integer,Integer>");
            Assertions.assertEquals(Map.of(true, "2"), parser.deserialize("<map><true>2</true></map>",
                    XmlDeserConfig.create().setMapKeyType(Boolean.class).setMapValueType(String.class), mapType));

            final String xml = parser.serialize(Map.of("values", List.of("3", "4")), XmlSerConfig.create().setWriteTypeInfo(false));
            Assertions.assertEquals(Map.of("values", List.of(3, 4)), parser.deserialize(xml, null, Type.of("Map<String,List<Integer>>")));
        }
    }

    @Test
    public void testRootMapUsesGenericTargetKeyAndValueTypes() {
        final Type<Map<DayOfWeek, Integer>> targetType = Type.of(new TypeReference<Map<DayOfWeek, Integer>>() {
        });
        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            Assertions.assertEquals(Map.of(DayOfWeek.MONDAY, 7, DayOfWeek.FRIDAY, 9),
                    parser.deserialize("<map><MONDAY>7</MONDAY><FRIDAY>9</FRIDAY></map>", null, targetType));
        }
    }

    @Test
    public void testRoundTrip() {
        TestBean original = new TestBean("RoundTrip", 45);
        original.setActive(true);
        original.setTags(Arrays.asList("tag1", "tag2"));
        original.setAttributes(N.asMap("key", "value"));
        TestBean restored = staxParser.deserialize(staxParser.serialize(original), null, TestBean.class);
        Assertions.assertEquals(original.getName(), restored.getName());
        Assertions.assertEquals(original.getAge(), restored.getAge());
        Assertions.assertEquals(original.isActive(), restored.isActive());
        Assertions.assertEquals(original.getTags().size(), restored.getTags().size());
        Assertions.assertEquals("value", restored.getAttributes().get("key"));

        original = new TestBean("DOMTest", 55);
        original.setActive(false);
        restored = domParser.deserialize(domParser.serialize(original), null, TestBean.class);
        Assertions.assertEquals("DOMTest", restored.getName());
        Assertions.assertEquals(55, restored.getAge());
        Assertions.assertEquals(false, restored.isActive());

        original = new TestBean("DOMColl", 50);
        original.setTags(Arrays.asList("x", "y", "z"));
        restored = domParser.deserialize(domParser.serialize(original), null, TestBean.class);
        Assertions.assertEquals(3, restored.getTags().size());

        TestBean large = new TestBean("LargeData", 100);
        List<String> largeTags = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            largeTags.add("tag" + i);
        }
        large.setTags(largeTags);
        Map<String, String> largeAttrs = new HashMap<>();
        for (int i = 0; i < 100; i++) {
            largeAttrs.put("key" + i, "value" + i);
        }
        large.setAttributes(largeAttrs);
        String xml = staxParser.serialize(large);
        Assertions.assertTrue(xml.length() > 10000);
        restored = staxParser.deserialize(xml, null, TestBean.class);
        Assertions.assertEquals(1000, restored.getTags().size());
        Assertions.assertEquals(100, restored.getAttributes().size());
    }

    // serialize

    // G115-01: a Map.Entry value was written through MapEntryType with the XML configuration, i.e. with unquoted String slots
    // ({"a,b":c,d}), and N.fromXml failed on its own output; with writeTypeInfo its handler name became a type attribute the
    // readers reject. It is now written as JSON text like Pair/Tuple (the JSON round trip of the same bean always worked).
    @Test
    public void testSerialize_mapEntryPropertyRoundTrip() {
        final G115EntryHolder bean = new G115EntryHolder();
        bean.setEntry(new java.util.AbstractMap.SimpleEntry<>("a,b", "c,d"));
        bean.setIntKeyEntry(new java.util.AbstractMap.SimpleEntry<>(5, "x,y"));
        bean.setOptionalEntry(java.util.Optional.of(new java.util.AbstractMap.SimpleEntry<>("k", "v,w")));
        final Map<String, Map.Entry<String, String>> entries = new LinkedHashMap<>(Map.of("e", new java.util.AbstractMap.SimpleEntry<>("a b", "c,d")));
        final Type<Map<String, Map.Entry<String, String>>> entriesType = Type.of("Map<String, Map.Entry<String, String>>");

        final G115EntryHolder viaN = N.fromXml(N.toXml(bean), G115EntryHolder.class);
        Assertions.assertEquals(Map.entry("a,b", "c,d"), viaN.getEntry());
        Assertions.assertEquals(Map.entry(5, "x,y"), viaN.getIntKeyEntry());
        Assertions.assertEquals(java.util.Optional.of(Map.entry("k", "v,w")), viaN.getOptionalEntry());
        Assertions.assertEquals(Map.of("e", Map.entry("a b", "c,d")), N.fromXml(N.toXml(entries), entriesType));

        final XmlParserImpl defaultDom = new XmlParserImpl(XmlParserType.DOM);
        for (final XmlSerConfig config : new XmlSerConfig[] { XmlSerConfig.create(), XmlSerConfig.create().setWriteTypeInfo(true),
                XmlSerConfig.create().setPrettyFormat(true).setTagByPropertyName(false) }) {
            for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser, defaultDom }) {
                final String xml = parser.serialize(bean, config);
                final G115EntryHolder back = parser.deserialize(xml, null, G115EntryHolder.class);

                Assertions.assertEquals(Map.entry("a,b", "c,d"), back.getEntry(), xml);
                Assertions.assertEquals(Map.entry(5, "x,y"), back.getIntKeyEntry(), xml);
                Assertions.assertEquals(java.util.Optional.of(Map.entry("k", "v,w")), back.getOptionalEntry(), xml);

                // a typed root map is read without type information here (a root type attribute replaces the declared root type)
                final String entriesXml = parser.serialize(entries, config.isWriteTypeInfo() ? XmlSerConfig.create() : config);
                Assertions.assertEquals(Map.of("e", Map.entry("a b", "c,d")), parser.deserialize(entriesXml, null, entriesType), entriesXml);
            }
        }
    }

    // G010-01: with circularReferenceSupported a repeated object is written as a null element (an empty element before
    // the 2026-11-26 review fix, into which pretty format put the closing line break + indentation, so an Object-typed
    // value read back as that whitespace).
    @Test
    public void testSerialize_prettyCircularReferenceWritesNullElement() {
        final G010CircularObjectBean bean = new G010CircularObjectBean();
        bean.setName("n");
        bean.setSelf(bean);
        bean.setAttrs(new LinkedHashMap<>());
        bean.getAttrs().put("loop", bean.getAttrs());
        bean.getAttrs().put("k", "v");

        final XmlSerConfig compact = new XmlSerConfig().setCircularReferenceSupported(true);
        final XmlSerConfig pretty = new XmlSerConfig().setCircularReferenceSupported(true).setPrettyFormat(true);

        final String prettyXml = staxParser.serialize(bean, pretty);
        Assertions.assertEquals(
                "<g010CircularObjectBean>\n    <name>n</name>\n    <self isNull=\"true\" />\n    <attrs>\n        <map>\n            <loop isNull=\"true\" />\n"
                        + "            <k>v</k>\n        </map>\n    </attrs>\n</g010CircularObjectBean>",
                prettyXml);

        final String compactXml = staxParser.serialize(bean, compact);

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final G010CircularObjectBean fromCompact = parser.deserialize(compactXml, null, G010CircularObjectBean.class);
            final G010CircularObjectBean fromPretty = parser.deserialize(prettyXml, null, G010CircularObjectBean.class);

            Assertions.assertEquals(fromCompact.getSelf(), fromPretty.getSelf(), prettyXml);
            Assertions.assertEquals(fromCompact.getAttrs(), fromPretty.getAttrs(), prettyXml);
            Assertions.assertEquals("v", fromPretty.getAttrs().get("k"));
        }
    }

    // G010-01: pretty format appended the closing line break + indentation INSIDE the text of an Object property holding a scalar.
    @Test
    public void testSerialize_prettyFormatObjectPropertyHoldingScalar() {
        final XmlSerConfig pretty = new XmlSerConfig().setPrettyFormat(true);

        final PrettyObjectPropBean bean = new PrettyObjectPropBean();
        bean.setAny("abc");

        final String xml = staxParser.serialize(bean, pretty);
        Assertions.assertEquals("<prettyObjectPropBean>\n    <any>abc</any>\n</prettyObjectPropBean>", xml);

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            Assertions.assertEquals("abc", parser.deserialize(xml, null, PrettyObjectPropBean.class).getAny());
        }

        bean.setAny(5);
        Assertions.assertEquals("<prettyObjectPropBean>\n    <any>5</any>\n</prettyObjectPropBean>", staxParser.serialize(bean, pretty));

        // a structured value keeps its own element and the closing indentation
        final Map<String, Object> map = new LinkedHashMap<>();
        map.put("k", "v");
        bean.setAny(map);
        Assertions.assertEquals("<prettyObjectPropBean>\n    <any>\n        <map>\n            <k>v</k>\n        </map>\n    </any>\n</prettyObjectPropBean>",
                staxParser.serialize(bean, pretty));
    }

    // pretty format: an Object property reads back on StAX and DOM exactly as the compact form does, for scalars
    // (including surrounding blanks and the empty String) and for a structured value alike.
    @Test
    public void testSerialize_prettyObjectPropertyReadsLikeCompact() {
        final Map<String, Object> map = new LinkedHashMap<>();
        map.put("k", "v");
        final Object[] values = { " a b ", "", 5, true, DayOfWeek.MONDAY, LocalDate.of(2020, 1, 2), map };

        for (final Object value : values) {
            final PrettyObjectPropBean bean = new PrettyObjectPropBean();
            bean.setAny(value);

            final String compactXml = staxParser.serialize(bean, new XmlSerConfig());
            final String prettyXml = staxParser.serialize(bean, new XmlSerConfig().setPrettyFormat(true));

            for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
                final Object expected = parser.deserialize(compactXml, null, PrettyObjectPropBean.class).getAny();
                Assertions.assertEquals(expected, parser.deserialize(prettyXml, null, PrettyObjectPropBean.class).getAny(), prettyXml);
            }
        }
    }

    // G115-01 neighbours: the output of the tuple-like types that already round-tripped is unchanged.
    @Test
    public void testSerialize_tupleLikeOutputUnchangedByMapEntryFix() {
        final Map<String, Object> map = new LinkedHashMap<>();
        map.put("p", Pair.of("a,b", "c,d"));
        map.put("t", Tuple.of("a,b", "c,d"));

        Assertions.assertEquals("<map><p>[&quot;a,b&quot;, &quot;c,d&quot;]</p><t>[&quot;a,b&quot;, &quot;c,d&quot;]</t></map>", staxParser.serialize(map));
    }

    @Test
    public void testSerializeBean() {
        TestBean bean = new TestBean("John", 30);
        bean.setActive(true);
        String xml = staxParser.serialize(bean);
        Assertions.assertTrue(xml.contains("John") && xml.contains("30") && xml.contains("true"));

        bean.setTags(Arrays.asList("tag1", "tag2", "tag3"));
        bean.setAttributes(N.asMap("key1", "value1", "key2", "value2"));
        xml = staxParser.serialize(bean);
        Assertions.assertTrue(xml.contains("tag1") && xml.contains("tag3") && xml.contains("key1") && xml.contains("value1"));

        TestBean parent = new TestBean("Parent", 40);
        parent.setTags(Arrays.asList("tag1", "tag2"));
        parent.setNested(new TestBean("Child", 10));
        parent.setMoreNested(Arrays.asList(new TestBean("Child", 10), new TestBean("Child2", 10)));
        xml = staxParser.serialize(parent);
        Assertions.assertTrue(xml.contains("Parent") && xml.contains("Child"));

        bean.setIgnoredField("This should be ignored");
        bean.setRenamedField("Renamed Value");
        xml = staxParser.serialize(bean);
        Assertions.assertFalse(xml.contains("This should be ignored"));
        Assertions.assertTrue(xml.contains("customName") && xml.contains("Renamed Value"));

        PrimitiveBean primitives = new PrimitiveBean();
        primitives.setByteVal((byte) 127);
        primitives.setShortVal((short) 32767);
        primitives.setIntVal(2147483647);
        primitives.setLongVal(9223372036854775807L);
        primitives.setFloatVal(3.14f);
        primitives.setDoubleVal(2.71828);
        primitives.setBooleanVal(true);
        primitives.setCharVal('A');
        xml = staxParser.serialize(primitives);
        Assertions.assertTrue(xml.contains("127") && xml.contains("32767") && xml.contains("2147483647") && xml.contains("9223372036854775807")
                && xml.contains("3.14") && xml.contains("2.71828") && xml.contains("true") && xml.contains("A"));

        TestBean nulls = new TestBean();
        xml = staxParser.serialize(nulls);
        Assertions.assertNotNull(xml);
        xml = staxParser.serialize(nulls, new XmlSerConfig().setExclusion(Exclusion.NONE));
        Assertions.assertTrue(xml.contains("<tags"));
    }

    @Test
    public void testSerializeCollections() {
        int[] intArray = { 1, 2, 3, 4, 5 };
        Assertions.assertTrue(staxParser.serialize(intArray).contains("1") && staxParser.serialize(intArray).contains("5"));
        Assertions.assertTrue(domParser.serialize(intArray).contains("1") && domParser.serialize(intArray).contains("5"));
        String xml = staxParser.serialize(new String[] { "one", "two", "three" });
        Assertions.assertTrue(xml.contains("one") && xml.contains("two") && xml.contains("three"));
        xml = staxParser.serialize(Arrays.asList("apple", "banana", "cherry"));
        Assertions.assertTrue(xml.contains("apple") && xml.contains("banana") && xml.contains("cherry"));
        xml = staxParser.serialize(N.asMap("one", 1, "two", 2, "three", 3));
        Assertions.assertTrue(xml.contains("one") && xml.contains("two") && xml.contains("three"));

        final Map<Object, String> ignored = new HashMap<>();
        ignored.put(new StringBuilder("skip"), "hidden");
        ignored.put(new StringBuilder("keep"), "visible");
        xml = staxParser.serialize(ignored, new XmlSerConfig().setIgnoredPropNames(Map.class, N.asSet("skip")));
        Assertions.assertFalse(xml.contains("skip"), xml);
        Assertions.assertTrue(xml.contains("keep"), xml);

        MapEntity entity = new MapEntity("TestEntity");
        entity.set("prop1", "value1");
        entity.set("prop2", 123);
        entity.set("prop3", true);
        xml = staxParser.serialize(entity);
        Assertions.assertTrue(xml.contains("TestEntity") && xml.contains("prop1") && xml.contains("value1"));
    }

    @Test
    public void testSerializeConfig() {
        TestBean bean = new TestBean("Test", 20);
        Assertions.assertTrue(staxParser.serialize(bean, new XmlSerConfig().setPrettyFormat(true)).contains("\n"));
        Assertions.assertNotNull(staxParser.serialize(bean, new XmlSerConfig().setWriteTypeInfo(true)));
        Assertions.assertNotNull(staxParser.serialize(bean, new XmlSerConfig().setTagByPropertyName(true)));
        String xml = staxParser.serialize(bean, new XmlSerConfig().setPropNamingPolicy(NamingPolicy.SCREAMING_SNAKE_CASE));
        Assertions.assertTrue(xml.contains("NAME") || xml.contains("name"));

        CircularRefBean cycle = new CircularRefBean();
        cycle.setName("cycle");
        cycle.setReference(cycle);
        xml = new XmlParserImpl(XmlParserType.StAX, new XmlSerConfig().setCircularReferenceSupported(true), null).serialize(cycle);
        Assertions.assertTrue(xml.contains("cycle"));

        CircularRefBean bean1 = new CircularRefBean();
        bean1.setName("Bean1");
        CircularRefBean bean2 = new CircularRefBean();
        bean2.setName("Bean2");
        bean1.setReference(bean2);
        bean2.setReference(bean1);
        // review fix 2026-09-06 (P5-15): a cycle without circular-reference support is now reported as a
        // ParsingException by the serialization depth guard instead of unwinding in a StackOverflowError.
        final ParsingException cycleException = Assertions.assertThrows(ParsingException.class, () -> staxParser.serialize(bean1));
        Assertions.assertTrue(cycleException.getMessage().contains("Serialization nesting depth exceeded " + XmlParserImpl.MAX_SERIALIZATION_DEPTH),
                cycleException.getMessage());
        Assertions.assertNotNull(staxParser.serialize(bean1, new XmlSerConfig().setCircularReferenceSupported(true)));

        Assertions.assertThrows(ParsingException.class, () -> staxParser.serialize(new EmptyBean()));
        XmlSerConfig failOff = new XmlSerConfig().setFailOnEmptyBean(false);
        Assertions.assertEquals("<emptyBean></emptyBean>", staxParser.serialize(new EmptyBean(), failOff));
        Assertions.assertEquals("<emptyBean></emptyBean>", new XmlParserImpl(XmlParserType.StAX, failOff, null).serialize(new EmptyBean()));
    }

    @Test
    public void testSerializeJsonRawValueWritesPayloadVerbatim() {
        final RawXmlBean bean = new RawXmlBean();
        bean.setName("doc");
        bean.setPayload("{\"k\":\"v\"}");
        for (XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            String xml = parser.serialize(bean);
            Assertions.assertTrue(xml.contains("{\"k\":\"v\"}"), xml);
            Assertions.assertFalse(xml.contains("\\\"k\\\""), xml);
        }
    }

    @Test
    public void testSerializeNull() throws IOException {
        Assertions.assertEquals("", staxParser.serialize(null));
        Assertions.assertEquals("", domParser.serialize(null));

        final AtomicInteger flushCount = new AtomicInteger();
        final StringWriter writer = new StringWriter() {
            @Override
            public void flush() {
                flushCount.incrementAndGet();
            }
        };
        staxParser.serialize(null, null, writer);
        Assertions.assertEquals(1, flushCount.get());
    }

    @Test
    public void testSerializeToDestinations() throws IOException {
        TestBean bean = new TestBean("FileTest", 25);
        File file = tempDir.resolve("test.xml").toFile();
        staxParser.serialize(bean, null, file);
        String content = new String(java.nio.file.Files.readAllBytes(file.toPath()));
        Assertions.assertTrue(content.contains("FileTest") && content.contains("25"));

        File nested = tempDir.resolve("subdir/test.xml").toFile();
        staxParser.serialize(bean, null, nested);
        Assertions.assertTrue(nested.exists());

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        staxParser.serialize(new TestBean("StreamTest", 30), null, baos);
        Assertions.assertTrue(baos.toString().contains("StreamTest") && baos.toString().contains("30"));

        StringWriter writer = new StringWriter();
        staxParser.serialize(new TestBean("WriterTest", 35), null, writer);
        Assertions.assertTrue(writer.toString().contains("WriterTest") && writer.toString().contains("35"));

        BufferedXmlWriter bw = Objectory.createBufferedXmlWriter();
        try {
            staxParser.serialize(new TestBean("BufferedTest", 40), null, bw);
            Assertions.assertTrue(bw.toString().contains("BufferedTest") && bw.toString().contains("40"));
        } finally {
            Objectory.recycle(bw);
        }
    }

    /**
     * Self-review R2 of T6-02: an empty {@code Optional}/{@code Nullable} must produce the {@code isNull} form
     * and a present one its unwrapped value for MAP values and MAP ENTITY values too, not only for bean
     * properties. Before the fix a map value was written as an empty element ({@code <k></k>}, read back as
     * {@code null} on StAX and {@code ""} on DOM) and, with type information on, carried the WRAPPER's name in
     * the {@code type} attribute -- which this parser's own DOM backend rejects
     * ({@code XML type attribute is not allowed: Nullable<Object>}).
     */
    @Test
    public void reviewFixes20260907_optionalMapValuesUseTheIsNullForm() {
        // A present entry comes first on purpose: with an isNull element first the DOM backend samples it for the
        // whole map and then ignores every type attribute (a pre-existing quirk, reproducible with a plain null
        // value and unchanged by this fix), which would hide what is asserted here.
        final Map<String, Object> map = new LinkedHashMap<>();
        map.put("present", Optional.of("v"));
        map.put("empty", Optional.empty());
        map.put("emptyInt", OptionalInt.empty());
        map.put("presentInt", OptionalInt.of(3));
        map.put("nullableNull", Nullable.of(null));
        Assertions.assertThrows(ParsingException.class, () -> staxParser.serialize(map));
        map.put("nullableNull", Nullable.empty());

        for (final boolean typeInfo : new boolean[] { false, true }) {
            final String xml = staxParser.serialize(map, XmlSerConfig.create().setWriteTypeInfo(typeInfo));

            Assertions.assertTrue(xml.contains("<empty isNull=\"true\" />"), xml);
            Assertions.assertTrue(xml.contains("<emptyInt isNull=\"true\" />"), xml);
            Assertions.assertTrue(xml.contains("<nullableNull isNull=\"true\" />"), xml);
            Assertions.assertFalse(xml.contains("Optional"), xml);
            Assertions.assertFalse(xml.contains("Nullable"), xml);

            for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
                final Map<?, ?> back = parser.deserialize(xml, null, Map.class);

                Assertions.assertNull(back.get("empty"), xml);
                Assertions.assertNull(back.get("emptyInt"), xml);
                Assertions.assertNull(back.get("nullableNull"), xml);
                Assertions.assertEquals("v", back.get("present"), xml);
                Assertions.assertEquals(typeInfo ? (Object) 3 : (Object) "3", back.get("presentInt"), xml);
            }
        }

        final MapEntity mapEntity = new MapEntity("acc");
        mapEntity.set("present", Optional.of("v"));
        mapEntity.set("empty", Optional.empty());

        for (final boolean typeInfo : new boolean[] { false, true }) {
            final String xml = staxParser.serialize(mapEntity, XmlSerConfig.create().setWriteTypeInfo(typeInfo));

            Assertions.assertTrue(xml.contains("<empty isNull=\"true\" />"), xml);
            Assertions.assertFalse(xml.contains("Optional"), xml);

            for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
                final MapEntity back = parser.deserialize(xml, null, MapEntity.class);

                Assertions.assertNull(back.get("empty"), xml);
                Assertions.assertEquals("v", back.get("present"), xml);
            }
        }
    }

    @Test
    public void testSharedReferenceIsNotMisdetectedAsCycle() {
        final Map<String, Object> shared = N.asMap("name", "x");
        final Map<String, Object> root = new java.util.LinkedHashMap<>();
        root.put("a1", shared);
        root.put("a2", shared);
        final String xml = staxParser.serialize(root, new XmlSerConfig().setCircularReferenceSupported(true));
        Assertions.assertTrue(xml.contains("<a1><map><name>x</name></map></a1>"), xml);
        Assertions.assertTrue(xml.contains("<a2><map><name>x</name></map></a2>"), xml);
    }

    @Test
    public void testStaxDocumentWithoutRootElementReportsParsingException() {
        Assertions.assertThrows(ParsingException.class, () -> staxParser.deserialize("<?xml version=\"1.0\"?>", Map.class));
    }

    @Test
    public void testStaxEmptyCdataChunkDoesNotCorruptJsonListPayload() {
        final XmlParserImpl stax = new XmlParserImpl(XmlParserType.StAX);

        final List<Object> list = stax.deserialize("<list>[\"p\"<![CDATA[]]>]</list>", null, List.class);
        Assertions.assertEquals(Arrays.asList("p"), list);

        // The JSON text of the second list starts with its own first chunk, not with the previous list's text.
        final Map<String, Object> map = stax.deserialize("<map><a>x<![CDATA[]]></a><l type=\"List\">[\"p\"<![CDATA[]]>,\"q\"]</l></map>", null, Map.class);
        Assertions.assertEquals("x", map.get("a"));
        Assertions.assertEquals(Arrays.asList("p", "q"), map.get("l"));
    }

    @Test
    public void testStaxFragmentedValuesAfterIgnoredProperty() {
        final String xml = "<testBean><unknown>before<![CDATA[mid]]>after</unknown>"
                + "<name>a<![CDATA[b]]><![CDATA[]]>c&amp;d</name><age>4<![CDATA[2]]></age></testBean>";
        final XmlDeserConfig config = new XmlDeserConfig().setIgnoreUnmatchedProperty(true);

        for (final XmlParser parser : List.of(new XmlParserImpl(XmlParserType.StAX), new AbacusXmlParserImpl(XmlParserType.StAX))) {
            final TestBean bean = parser.deserialize(xml, config, TestBean.class);
            Assertions.assertEquals("abc&d", bean.getName());
            Assertions.assertEquals(42, bean.getAge());
        }
    }

    @Test
    public void testStaxEmptyCdataChunkDoesNotLeakTextIntoNextValue() {
        final XmlParserImpl stax = new XmlParserImpl(XmlParserType.StAX);
        final XmlParserImpl dom = new XmlParserImpl(XmlParserType.DOM);

        // An empty CDATA section after the first text chunk of one value must not corrupt the next value.
        final String beanXml = "<testBean><name>x<![CDATA[]]></name><renamedField>y<![CDATA[]]>z</renamedField></testBean>";
        final XmlParserImplTest.TestBean bean = stax.deserialize(beanXml, null, XmlParserImplTest.TestBean.class);
        Assertions.assertEquals("x", bean.getName());
        Assertions.assertEquals("yz", bean.getRenamedField());
        Assertions.assertEquals("yz", dom.deserialize(beanXml, null, XmlParserImplTest.TestBean.class).getRenamedField());

        final String mapXml = "<map><a>x<![CDATA[]]></a><b>y<![CDATA[]]>z</b></map>";
        final Map<String, Object> map = stax.deserialize(mapXml, null, Map.class);
        Assertions.assertEquals("x", map.get("a"));
        Assertions.assertEquals("yz", map.get("b"));
        Assertions.assertEquals(map, dom.deserialize(mapXml, null, Map.class));

        final MapEntity mapEntity = stax.deserialize("<ent><a>x<![CDATA[]]></a><b>y<![CDATA[]]>z</b></ent>", null, MapEntity.class);
        Assertions.assertEquals("yz", mapEntity.get("b"));
    }

    @Test
    public void testStrayTextAndCdata_EdgeCase() {
        Map<String, Object> result = staxParser.deserialize("<map><a>1</a>tail</map>", Map.class);
        Assertions.assertEquals(1, result.size());
        Assertions.assertEquals("1", result.get("a"));
        Assertions.assertTrue(staxParser.deserialize("<map>abc</map>", Map.class).isEmpty());

        MapEntity entity = staxParser.deserialize("<m><a>1</a>tail</m>", MapEntity.class);
        Assertions.assertEquals("1", entity.get("a"));
        Assertions.assertTrue(staxParser.deserialize("<x>abc</x>", MapEntity.class).keySet().isEmpty());

        String xml = "<testBean><name><![CDATA[John & Jane]]></name><age>5</age></testBean>";
        TestBean bean = staxParser.deserialize(xml, TestBean.class);
        Assertions.assertEquals("John & Jane", bean.getName());
        Assertions.assertEquals(5, bean.getAge());
        bean = domParser.deserialize(xml, TestBean.class);
        Assertions.assertEquals("John & Jane", bean.getName());
    }

    @Test
    public void testValueFormattingPropagatesToJsonBackedCollections() {
        final String xml = staxParser.serialize(Arrays.asList(new Date(0), new BigDecimal("1E+3")),
                new XmlSerConfig().setDateTimeFormat(DateTimeFormat.ISO_8601_DATE_TIME).setWriteBigDecimalAsPlain(true));
        Assertions.assertTrue(xml.contains("T"), xml);
        Assertions.assertFalse(xml.contains("[0,"), xml);
        Assertions.assertTrue(xml.contains("1000"), xml);
        Assertions.assertFalse(xml.contains("1E+3"), xml);
    }

    @Test
    public void testWrite() throws IOException {
        BufferedXmlWriter bw = Objectory.createBufferedXmlWriter();
        try {
            TestBean bean = new TestBean("WriteTest", 50);
            staxParser.writeBean(bean, XmlSerConfig.create(), null, null, runtimeType(bean), bw);
            Assertions.assertTrue(bw.toString().contains("WriteTest") && bw.toString().contains("50"));
        } finally {
            Objectory.recycle(bw);
        }

        bw = Objectory.createBufferedXmlWriter();
        try {
            TestBean bean = new TestBean("PropTest", 77);
            bean.setActive(true);
            staxParser.writeProperties(bean, XmlSerConfig.create().setPrettyFormat(true).setWriteTypeInfo(true), "  ", null, runtimeType(bean), bw);
            Assertions.assertTrue(bw.toString().contains("PropTest") && bw.toString().contains("77"));
        } finally {
            Objectory.recycle(bw);
        }

        bw = Objectory.createBufferedXmlWriter();
        try {
            TestBean bean = new TestBean("TagProp", 88);
            staxParser.writeProperties(bean, XmlSerConfig.create().setTagByPropertyName(true), null, null, runtimeType(bean), bw);
            Assertions.assertTrue(bw.toString().contains("TagProp") && bw.toString().contains("88"));
        } finally {
            Objectory.recycle(bw);
        }

        bw = Objectory.createBufferedXmlWriter();
        try {
            Map<String, String> map = N.asMap("key1", "value1", "key2", "value2");
            staxParser.writeMap(map, XmlSerConfig.create(), null, null, runtimeType(map), bw);
            Assertions.assertTrue(bw.toString().contains("key1") && bw.toString().contains("value2"));
        } finally {
            Objectory.recycle(bw);
        }

        bw = Objectory.createBufferedXmlWriter();
        try {
            MapEntity entity = new MapEntity("TestEntity");
            entity.set("prop1", "value1");
            entity.set("prop2", 123);
            staxParser.writeMapEntity(entity, XmlSerConfig.create(), null, null, runtimeType(entity), bw);
            Assertions.assertTrue(bw.toString().contains("TestEntity") && bw.toString().contains("value1"));
        } finally {
            Objectory.recycle(bw);
        }

        bw = Objectory.createBufferedXmlWriter();
        try {
            MapEntity entity = new MapEntity("PrettyEntity");
            entity.set("field1", "value1");
            entity.set("field2", null);
            staxParser.writeMapEntity(entity, XmlSerConfig.create().setPrettyFormat(true).setWriteTypeInfo(true), "  ", null, runtimeType(entity), bw);
            Assertions.assertTrue(bw.toString().contains("PrettyEntity") && bw.toString().contains("value1"));
        } finally {
            Objectory.recycle(bw);
        }

        bw = Objectory.createBufferedXmlWriter();
        try {
            String[] array = { "one", "two", "three" };
            staxParser.writeArray(array, XmlSerConfig.create(), null, null, runtimeType(array), bw);
            Assertions.assertTrue(bw.toString().contains("one") && bw.toString().contains("three"));
        } finally {
            Objectory.recycle(bw);
        }

        bw = Objectory.createBufferedXmlWriter();
        try {
            TestBean[] array = { new TestBean("X", 10), new TestBean("Y", 20) };
            staxParser.writeArray(array, XmlSerConfig.create(), null, null, runtimeType(array), bw);
            Assertions.assertNotNull(bw.toString());
        } finally {
            Objectory.recycle(bw);
        }

        bw = Objectory.createBufferedXmlWriter();
        try {
            List<String> list = Arrays.asList("apple", "banana", "cherry");
            staxParser.writeCollection(list, XmlSerConfig.create(), null, null, runtimeType(list), bw);
            Assertions.assertTrue(bw.toString().contains("apple") && bw.toString().contains("cherry"));
        } finally {
            Objectory.recycle(bw);
        }

        bw = Objectory.createBufferedXmlWriter();
        try {
            List<TestBean> list = Arrays.asList(new TestBean("A", 1), new TestBean("B", 2));
            staxParser.writeCollection(list, XmlSerConfig.create(), null, null, runtimeType(list), bw);
            Assertions.assertTrue(bw.toString().contains("A") || bw.toString().length() > 0);
        } finally {
            Objectory.recycle(bw);
        }
    }

    // G09-01: the XML and the XML-1.0 rejection messages of scalar elements inside element-by-element array/collection
    // properties, map values and roots are unchanged (the property name is formatted into the message only on failure).
    @Test
    public void testWriteElement_propertyValueAndRootMessagesPinned() {
        final PerfG09Child child = new PerfG09Child();
        child.setId("c1");

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final PerfG09Holder legal = new PerfG09Holder();
            legal.setName("h");
            legal.setItems(new ArrayList<>(Arrays.asList(child, "s", 5, null, Optional.empty(), Optional.of("o"), Pair.of("a,b", "c"))));
            legal.setValues(new Object[] { child, "s", 5, null, Optional.of(7) });
            Assertions.assertEquals("<perfG09Holder><name>h</name><items><perfG09Child><id>c1</id></perfG09Child><e>s</e><e>5</e><null isNull=\"true\" />"
                    + "<null isNull=\"true\" /><e>o</e><e>[&quot;a,b&quot;, &quot;c&quot;]</e></items><values><perfG09Child><id>c1</id></perfG09Child>"
                    + "<e>s</e><e>5</e><null isNull=\"true\" /><e>7</e></values></perfG09Holder>", parser.serialize(legal));

            final PerfG09Holder badList = new PerfG09Holder();
            badList.setItems(new ArrayList<>(Arrays.asList(child, "bad" + (char) 1)));
            Assertions.assertEquals("Property 'items' contains U+0001, which cannot be represented in XML 1.0",
                    Assertions.assertThrows(ParsingException.class, () -> parser.serialize(badList)).getMessage());

            final PerfG09Holder badArray = new PerfG09Holder();
            badArray.setValues(new Object[] { child, "bad" + (char) 2 });
            Assertions.assertEquals("Property 'values' contains U+0002, which cannot be represented in XML 1.0",
                    Assertions.assertThrows(ParsingException.class, () -> parser.serialize(badArray)).getMessage());

            // a present optional element is unwrapped first and then checked like a bare scalar element
            final PerfG09Holder badOptional = new PerfG09Holder();
            badOptional.setItems(new ArrayList<>(Arrays.asList(child, Optional.of("x" + (char) 0xFFFE))));
            Assertions.assertEquals("Property 'items' contains U+FFFE, which cannot be represented in XML 1.0",
                    Assertions.assertThrows(ParsingException.class, () -> parser.serialize(badOptional)).getMessage());

            final PerfG09Holder badSurrogate = new PerfG09Holder();
            badSurrogate.setValues(new Object[] { child, String.valueOf((char) 0xD800) });
            Assertions.assertEquals("Property 'values' contains U+D800, which cannot be represented in XML 1.0",
                    Assertions.assertThrows(ParsingException.class, () -> parser.serialize(badSurrogate)).getMessage());

            // a map value has no property: the message names it "Value"
            final Map<String, Object> map = new LinkedHashMap<>();
            map.put("k", new ArrayList<>(Arrays.asList(child, "bad" + (char) 3)));
            Assertions.assertEquals("Value contains U+0003, which cannot be represented in XML 1.0",
                    Assertions.assertThrows(ParsingException.class, () -> parser.serialize(map)).getMessage());
            map.put("k", new Object[] { child, "bad" + (char) 4 });
            Assertions.assertEquals("Value contains U+0004, which cannot be represented in XML 1.0",
                    Assertions.assertThrows(ParsingException.class, () -> parser.serialize(map)).getMessage());

            // a root collection or array element has neither
            Assertions.assertEquals("Collection element contains U+0005, which cannot be represented in XML 1.0",
                    Assertions.assertThrows(ParsingException.class, () -> parser.serialize(new ArrayList<>(Arrays.asList(child, "bad" + (char) 5))))
                            .getMessage());
            Assertions.assertEquals("Array element contains U+0006, which cannot be represented in XML 1.0",
                    Assertions.assertThrows(ParsingException.class, () -> parser.serialize(new Object[] { child, "bad" + (char) 6 })).getMessage());
            Assertions.assertEquals("<list><perfG09Child><id>c1</id></perfG09Child><e>s</e><e>o</e><e>[&quot;a,b&quot;, &quot;c&quot;]</e></list>",
                    parser.serialize(new ArrayList<>(Arrays.asList(child, "s", Optional.of("o"), Pair.of("a,b", "c")))));
        }
    }

    @Test
    public void testWriteEmptyObject_usesTheValidatedTagStyleAndName() throws IOException {
        final XmlSerConfig options = new XmlSerConfig() {
            @Override
            public NamingPolicy getPropNamingPolicy() {
                final NamingPolicy current = super.getPropNamingPolicy();
                setPropNamingPolicy(null);
                return current;
            }

            @Override
            public boolean isTagByPropertyName() {
                final boolean current = super.isTagByPropertyName();
                setTagByPropertyName(true);
                return current;
            }
        };
        options.setFailOnEmptyBean(false).setTagByPropertyName(false).setPropNamingPolicy(NamingPolicy.SNAKE_CASE);
        final Type<?> type = Type.of(PerfReviewMarker.class);
        Assertions.assertEquals("<bean name=\"perf_review_marker\"></bean>", r2WriteEmptyObject(type, options));
        Assertions.assertEquals("<perfReviewMarker></perfReviewMarker>", r2WriteEmptyObject(type, options));
    }

    // G11-01: two property-less classes written alternately each keep their own element name
    @Test
    public void testWriteEmptyObject_distinctClassesKeepTheirOwnTags() {
        final XmlSerConfig lenient = XmlSerConfig.create().setFailOnEmptyBean(false);

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final String label = parser == staxParser ? "StAX" : "DOM";
            for (int round = 0; round < 3; round++) {
                Assertions.assertEquals("<perfReviewMarker></perfReviewMarker>", parser.serialize(new PerfReviewMarker(), lenient), label);
                Assertions.assertEquals("<perfReviewOtherMarker></perfReviewOtherMarker>", parser.serialize(new PerfReviewOtherMarker(), lenient), label);
                Assertions.assertEquals("<list><perfReviewMarker></perfReviewMarker><perfReviewOtherMarker></perfReviewOtherMarker></list>",
                        parser.serialize(N.asList(new PerfReviewMarker(), new PerfReviewOtherMarker()), lenient), label);
            }
        }
    }

    // G11-01: an anonymous class has an empty simple name: the element-name check fails on every write (a cached tag
    // never suppresses the failure), while the attribute style still writes the empty name as before
    @Test
    public void testWriteEmptyObject_invalidNameIsRejectedOnEveryWrite() {
        final XmlSerConfig lenient = XmlSerConfig.create().setFailOnEmptyBean(false);
        final XmlSerConfig lenientAttributeStyle = XmlSerConfig.create().setFailOnEmptyBean(false).setTagByPropertyName(false);
        final Object anonymous = new Object() {
        };

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final String label = parser == staxParser ? "StAX" : "DOM";
            for (int round = 0; round < 3; round++) {
                final ParsingException ex = Assertions.assertThrows(ParsingException.class, () -> parser.serialize(anonymous, lenient), label);
                Assertions.assertEquals("Class name '' is not a valid XML element name", ex.getMessage(), label);
                final ParsingException nested = Assertions.assertThrows(ParsingException.class, () -> parser.serialize(N.asList(anonymous), lenient), label);
                Assertions.assertEquals("Class name '' is not a valid XML element name", nested.getMessage(), label);
                Assertions.assertEquals("<bean name=\"\"></bean>", parser.serialize(anonymous, lenientAttributeStyle), label);
            }
        }
    }

    // R2C-03: the per-class cache of a property-less class's name tags serves the class's own Type; another Type instance
    // describing the same class (a parameterized spelling, whose name differs) takes the rebuild branch and gets tags built
    // for its own name, as before the cache, without replacing the cached entry of the class's Type
    @Test
    public void testWriteEmptyObject_otherTypeInstanceOfSameClassRebuildsTags() throws IOException {
        final Type<?> raw = Type.of(PerfReviewMarker.class);
        final Type<?> spelled = Type.of(PerfReviewMarker.class.getCanonicalName() + "<String>");
        Assertions.assertNotSame(raw, spelled);
        Assertions.assertSame(raw.javaType(), spelled.javaType());
        Assertions.assertNotEquals(raw.name(), spelled.name());

        final XmlSerConfig typed = XmlSerConfig.create().setFailOnEmptyBean(false).setWriteTypeInfo(true);
        final XmlSerConfig named = XmlSerConfig.create().setFailOnEmptyBean(false).setWriteTypeInfo(true).setTagByPropertyName(false);
        final String rawTyped = r2WriteEmptyObject(raw, typed);
        final String rawNamed = r2WriteEmptyObject(raw, named);
        Assertions.assertEquals("<perfReviewMarker type=\"" + raw.name() + "\"></perfReviewMarker>", rawTyped);
        Assertions.assertTrue(rawNamed.contains("name=\"perfReviewMarker\"") && rawNamed.contains(raw.name()), rawNamed);

        final String escapedRawName = raw.name().replace("<", "&lt;").replace(">", "&gt;");
        final String escapedSpelledName = spelled.name().replace("<", "&lt;").replace(">", "&gt;");
        for (int round = 0; round < 3; round++) {
            Assertions.assertEquals(rawTyped.replace(escapedRawName, escapedSpelledName), r2WriteEmptyObject(spelled, typed), "round " + round);
            Assertions.assertEquals(rawNamed.replace(escapedRawName, escapedSpelledName), r2WriteEmptyObject(spelled, named), "round " + round);
            Assertions.assertEquals(rawTyped, r2WriteEmptyObject(raw, typed), "round " + round);
            Assertions.assertEquals(rawNamed, r2WriteEmptyObject(raw, named), "round " + round);
        }
    }

    // G113-02: the XML and the XML-1.0 rejection messages of present optional/tuple properties and map values are unchanged.
    @Test
    public void testWriteUnwrappedValue_propertyAndValueMessagesPinned() {
        final String bad = "a" + (char) 1 + "b";

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final PerfG113Bean legal = new PerfG113Bean();
            legal.setOs(Optional.of("v&<x"));
            legal.setN(Nullable.of("v&<x"));
            legal.setP(Pair.of("v&<x", 7));
            legal.setJo(java.util.Optional.of(new StringBuilder("v&<x")));
            Assertions.assertEquals(
                    "<perfG113Bean><os>v&amp;&lt;x</os><n>v&amp;&lt;x</n><p>[&quot;v&amp;&lt;x&quot;, 7]</p><jo>v&amp;&lt;x</jo></perfG113Bean>",
                    parser.serialize(legal));

            final PerfG113Bean optional = new PerfG113Bean();
            optional.setOs(Optional.of(bad));
            Assertions.assertEquals("Property 'os' contains U+0001, which cannot be represented in XML 1.0",
                    Assertions.assertThrows(ParsingException.class, () -> parser.serialize(optional)).getMessage());

            final PerfG113Bean nullable = new PerfG113Bean();
            nullable.setN(Nullable.of(bad));
            Assertions.assertEquals("Property 'n' contains U+0001, which cannot be represented in XML 1.0",
                    Assertions.assertThrows(ParsingException.class, () -> parser.serialize(nullable)).getMessage());

            final PerfG113Bean jdkOptional = new PerfG113Bean();
            jdkOptional.setJo(java.util.Optional.of(new StringBuilder(bad)));
            Assertions.assertEquals("Property 'jo' contains U+0001, which cannot be represented in XML 1.0",
                    Assertions.assertThrows(ParsingException.class, () -> parser.serialize(jdkOptional)).getMessage());

            // a tuple is written as JSON text, which escapes the control character
            final PerfG113Bean tuple = new PerfG113Bean();
            tuple.setP(Pair.of(bad, 1));
            Assertions.assertEquals("<perfG113Bean><p>[&quot;a\\u0001b&quot;, 1]</p></perfG113Bean>", parser.serialize(tuple));

            // a map value has no property: the message names it "Value"
            final Map<String, Object> map = new LinkedHashMap<>();
            map.put("k", Optional.of(bad));
            Assertions.assertEquals("Value contains U+0001, which cannot be represented in XML 1.0",
                    Assertions.assertThrows(ParsingException.class, () -> parser.serialize(map)).getMessage());
            map.put("k", Pair.of(bad, 1));
            Assertions.assertEquals("<map><k>[&quot;a\\u0001b&quot;, 1]</k></map>", parser.serialize(map));
        }
    }

    private static OuterBean newOuterBean() {
        final OuterBean bean = new OuterBean();
        bean.setName("n");
        bean.setInner(new NullableOnlyBean());
        final NullableOnlyBean filled = new NullableOnlyBean();
        filled.setA("x");
        bean.setInners(Arrays.asList(filled));
        bean.setMap(N.asMap("k", 1));
        bean.setStrs(Arrays.asList("a", "b"));
        bean.setTail("t");
        return bean;
    }

    // Fix pass 2026-09-08 (G01)

    /** A recognized bean (getter + setter) whose only property is excluded from serialization. */
    public static class AllPropsIgnoredBean {
        @JsonXmlField(ignore = true)
        private String hidden;

        public String getHidden() {
            return hidden;
        }

        public void setHidden(final String hidden) {
            this.hidden = hidden;
        }
    }

    // Review R02 of the 2026-09-08 fix pass

    /** A bean whose custom property name cannot be written in element-name position. */
    public static class CustomXmlPropNameBean {
        @JsonXmlField(name = "a b")
        public String value;
    }

    /** A bean whose custom property name is escapable in attribute position but not writable as an element name. */
    public static class MarkupXmlPropNameBean {
        @JsonXmlField(name = "a&b")
        public String value;
    }

    /** A bean whose custom property name needs no escaping and is a valid element name. */
    public static class PlainCustomXmlPropNameBean {
        @JsonXmlField(name = "user_id")
        public String value;
    }

    /** A custom property name that attribute escaping turns into a character reference XML 1.0 forbids. */
    public static class ControlCharXmlPropNameBean {
        @JsonXmlField(name = "a" + (char) 1 + "b")
        public String value;
    }

    /** A custom property name holding an isolated surrogate, which no XML document can carry. */
    public static class LoneSurrogateXmlPropNameBean {
        @JsonXmlField(name = "a" + (char) 0xD800 + "b")
        public String value;
    }

    private static Map<Object, Object> oneEntryMap(final Object key, final Object value) {
        final Map<Object, Object> map = new LinkedHashMap<>();
        map.put(key, value);
        return map;
    }

    @Data
    @NoArgsConstructor
    public static class G010Item {
        private String name;
        private int age;

        public G010Item(final String name, final int age) {
            this.name = name;
            this.age = age;
        }
    }

    @Data
    public static class G010NestedContainerBean {
        private List<List<G010Item>> listOfLists;
        private G010Item[][] arrayOfArrays;
        private List<G010Item[]> listOfArrays;
        private Map<String, List<List<G010Item>>> mapOfListOfLists;
    }

    @Data
    public static class G010Person {
        private String firstName;
        private int age;
    }

    /** G113-02: optional, nullable and tuple-like properties written through the propName-aware writeUnwrappedValue. */
    @Data
    public static class PerfG113Bean {
        private Optional<String> os;
        private Nullable<String> n;
        private Pair<String, Integer> p;
        private java.util.Optional<StringBuilder> jo;
    }

    /** G010-01: a property declared as Object, which is written through write(...) rather than as a scalar. */
    @Data
    public static class PrettyObjectPropBean {
        private Object any;
    }

    /** G010-01: a bean whose Object-typed property and Object-valued map can hold a repeated (circular) reference. */
    @Data
    public static class G010CircularObjectBean {
        private String name;
        private Object self;
        private Map<String, Object> attrs;
    }

    @Data
    public static class G010OptionalValueBean {
        private Map<String, java.util.Optional<TestBean>> beans;
        private Map<String, Optional<List<TestBean>>> lists;
        private Map<String, Nullable<Map<String, TestBean>>> maps;
    }

    @Data
    public static class G115EntryHolder {
        private Map.Entry<String, String> entry;
        private Map.Entry<Integer, String> intKeyEntry;
        private java.util.Optional<Map.Entry<String, String>> optionalEntry;
    }

    @Data
    public static class G115JdkOptionalHolder {
        private Map<String, java.util.Optional<String>> optionals;
        private List<java.util.Optional<String>> optionalList;
        private Map<String, java.util.OptionalInt> optionalInts;
        private Map<String, java.util.OptionalDouble> optionalDoubles;
    }

    @Data
    public static class G119DurationHolder {
        private java.time.Duration duration;
        private Map<String, java.time.Duration> durations;
        private List<java.time.Duration> durationList;
    }

    @Data
    public static class G126AttrsBean {
        private Map<String, Object> attrs;
    }

    @Data
    public static class G134OptionalBean {
        private java.util.Optional<Object> any;
    }

    // A map subclass with another parameter layout than Map<K, V>: its key type is fixed, its only parameter is the value type.
    public static class G134StringKeyMap<V> extends HashMap<String, V> {
        private static final long serialVersionUID = 1L;
    }

    private static final String G134_JDK_OPTIONAL = "java.util.Optional";

    private static final String G134_U_OPTIONAL = "com.landawn.abacus.util.u.Optional";

    private static final String G134_NULLABLE = "com.landawn.abacus.util.u.Nullable";

    // Wraps a value in the wrapper named by its type name (one of the three constants above).
    private static Object g134Wrap(final String wrapper, final Object value) {
        return G134_JDK_OPTIONAL.equals(wrapper) ? java.util.Optional.of(value) : G134_U_OPTIONAL.equals(wrapper) ? Optional.of(value) : Nullable.of(value);
    }

    private String g134Name(final XmlParserImpl parser) {
        return parser == staxParser ? "StAX" : "DOM";
    }

    private static Map<String, Object> g134Map(final Object... keysAndValues) {
        final Map<String, Object> map = new LinkedHashMap<>();

        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }

        return map;
    }

    /** G09-01: a bean element makes an array/collection property non-JSON, so it is written element by element. */
    @Data
    public static class PerfG09Child {
        private String id;
    }

    /** G09-01: collection and array properties taken through the element-by-element write path. */
    @Data
    public static class PerfG09Holder {
        private String name;
        private List<Object> items;
        private Object[] values;
    }

    /** G10-01: the nested bean of {@link G10SlotBean}. */
    @Data
    public static class G10SlotChild {
        private String name;
    }

    /** G10-01: one slot of every kind the readers refine differently (scalar, Object, list, array, map, wrapper, bean, typed list). */
    @Data
    public static class G10SlotBean {
        private String text;
        private int number;
        private Object open;
        private List<Object> openList;
        private Object[] openArray;
        private Map<String, Object> openMap;
        private java.util.Optional<List<Object>> wrappedList;
        private G10SlotChild child;
        private List<Long> typedList;
    }

    private static final String G10_SLOT_BODY = "<text>5</text><number>7</number><open>9</open><openList>[1, 2]</openList><openArray>[3]</openArray>"
            + "<openMap>{\"k\": 4}</openMap><wrappedList>[6]</wrappedList><child><g10SlotChild><name>c</name></g10SlotChild></child><typedList>[8]</typedList>";

    private static XmlDeserConfig g10PerKeyConfig() {
        return XmlDeserConfig.create()
                .setValueType("number", Type.of(Integer.class))
                .setValueType("openList", Type.of("List<Object>"))
                .setValueType("openArray", Type.of("Object[]"))
                .setValueType("openMap", Type.of("Map<String, Object>"))
                .setValueType("wrappedList", Type.of("java.util.Optional<List<Object>>"))
                .setValueType("child", Type.of(G10SlotChild.class))
                .setValueType("typedList", Type.of("List<Long>"));
    }

    private static XmlDeserConfig g10Global(final XmlDeserConfig config) {
        return config.setElementType(Type.of(Long.class)).setMapKeyType(Type.of(String.class)).setMapValueType(Type.of(Long.class));
    }

    /** G11-01: a property-less class (an ObjectType, not a bean) written by AbstractXmlParser.writeEmptyObject. */
    public static class PerfReviewMarker {
    }

    /** G11-01: a property-less class whose annotation selects the naming policy of its element name. */
    @com.landawn.abacus.annotation.JsonXmlConfig(namingPolicy = NamingPolicy.SNAKE_CASE)
    public static class PerfReviewAnnotatedMarker {
    }

    /** G11-01: a second property-less class, interleaved with the first one. */
    public static class PerfReviewOtherMarker {
    }

    /** G11-01: a bean holding property-less values. */
    public static class PerfReviewMarkerHolder {
        private PerfReviewMarker first;
        private PerfReviewMarker second;
        private String tag;

        public PerfReviewMarker getFirst() {
            return first;
        }

        public void setFirst(final PerfReviewMarker first) {
            this.first = first;
        }

        public PerfReviewMarker getSecond() {
            return second;
        }

        public void setSecond(final PerfReviewMarker second) {
            this.second = second;
        }

        public String getTag() {
            return tag;
        }

        public void setTag(final String tag) {
            this.tag = tag;
        }
    }

    private static String r2WriteEmptyObject(final Type<?> type, final XmlSerConfig config) throws IOException {
        final BufferedXmlWriter bw = Objectory.createBufferedXmlWriter();
        try {
            Assertions.assertTrue(AbstractXmlParser.writeEmptyObject(type, config, null, bw));
            return bw.toString();
        } finally {
            Objectory.recycle(bw);
        }
    }

    /** R4-01: a bean with an open property, written with its class name as the standard writer does. */
    public static class R4OpenHolder {
        private Object open;

        public Object getOpen() {
            return open;
        }

        public void setOpen(final Object open) {
            this.open = open;
        }
    }

    // ---- perf review 2026-10-07 round 4 R4 end ----

    // ---- deep review 2026-10-16 G153 begin ----

    // G153-03 (G145 coverage on the standard readers): the shared collectionToArray reads a null-marked element of a primitive array
    // property as the primitive default on both backends (r89: raw NullPointerException); wrapper arrays keep the null.
    @Test
    public void testDeserialize_nullMarkerInPrimitiveArrayPropertyReadsAsDefault() {
        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final G153PrimitiveArrays back = parser
                    .deserialize("<g153PrimitiveArrays><nums><e>1</e><e isNull=\"true\"/><e>3</e></nums><flags><e isNull=\"true\"/><e>true</e></flags>"
                            + "<boxed><e>1</e><e isNull=\"true\"/></boxed></g153PrimitiveArrays>", G153PrimitiveArrays.class);

            Assertions.assertArrayEquals(new int[] { 1, 0, 3 }, back.nums);
            Assertions.assertArrayEquals(new boolean[] { false, true }, back.flags);
            Assertions.assertArrayEquals(new Integer[] { 1, null }, back.boxed);
        }
    }

    public static class G153PrimitiveArrays {
        public int[] nums;
        public boolean[] flags;
        public Integer[] boxed;
    }

    // ---- deep review 2026-10-16 G153 end ----

    // ---- deep review 2026-10-27 G129 begin ----

    public static class G129Child {
        private String v;

        public String getV() {
            return v;
        }

        public void setV(final String v) {
            this.v = v;
        }
    }

    public static class G129Holder {
        private String name;
        private G129Child friend;
        private String after;

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }

        public G129Child getFriend() {
            return friend;
        }

        public void setFriend(final G129Child friend) {
            this.friend = friend;
        }

        public String getAfter() {
            return after;
        }

        public void setAfter(final String after) {
            this.after = after;
        }
    }

    // G129-01: StAX read a known property's text, stepped past the nested element that followed it, took that element's end
    // for the property's end and closed the bean there: r107 read name="ab" and lost after (or name="b" for ab<i>b</i>c).
    // Mixed content is now rejected, as by the Abacus StAX reader - also when the property is the bean's last one.
    @Test
    public void testDeserialize_stAXKnownPropertyMixedContentIsRejected() {
        for (final String xml : new String[] { "<g129Holder><name>ab<zqx/></name><after>z</after></g129Holder>",
                "<g129Holder><name>ab<i>b</i>c</name><after>z</after></g129Holder>", "<g129Holder><after>z</after><name>ab<zqx/></name></g129Holder>",
                "<g129Holder><name><![CDATA[ab]]><zqx/></name><after>z</after></g129Holder>" }) {
            final ParsingException e = Assertions.assertThrows(ParsingException.class, () -> staxParser.deserialize(xml, null, G129Holder.class), xml);
            Assertions.assertEquals("Mixed scalar and nested XML values are not supported", e.getMessage(), xml);
        }
    }

    // G129-01: the same in a map value and a MapEntity property: r107 StAX read <map><a>ab<zqx/></a><b>z</b></map> as {a=ab}
    // and silently lost b.
    @Test
    public void testDeserialize_stAXMapValueAndMapEntityMixedContentIsRejected() {
        final Type<Map<String, String>> mapType = Type.of("Map<String, String>");

        for (final String xml : new String[] { "<map><a>ab<zqx/></a><b>z</b></map>", "<map><a>ab<i>q</i>c</a><b>z</b></map>" }) {
            final ParsingException e = Assertions.assertThrows(ParsingException.class, () -> staxParser.deserialize(xml, null, mapType), xml);
            Assertions.assertEquals("Mixed scalar and nested XML values are not supported", e.getMessage(), xml);
        }

        final String entityXml = "<g129Holder><name>ab<zqx/></name><after>z</after></g129Holder>";
        final ParsingException e = Assertions.assertThrows(ParsingException.class, () -> staxParser.deserialize(entityXml, null, MapEntity.class));
        Assertions.assertEquals("Mixed scalar and nested XML values are not supported", e.getMessage());
    }

    // G129-01 neighbours: text around a comment or processing instruction, blank text before a nested value, and an unknown or
    // ignored property with mixed content (skipped whole) read as before on StAX; DOM keeps reading such content leniently.
    @Test
    public void testDeserialize_stAXMixedContentNeighboursUnchanged() {
        G129Holder holder = staxParser.deserialize("<g129Holder><name>ab<!-- c --></name><after>z</after></g129Holder>", null, G129Holder.class);
        Assertions.assertEquals("ab", holder.getName());
        Assertions.assertEquals("z", holder.getAfter());

        holder = staxParser.deserialize("<g129Holder><name>ab<?pi x?>cd</name><after>z</after></g129Holder>", null, G129Holder.class);
        Assertions.assertEquals("abcd", holder.getName());
        Assertions.assertEquals("z", holder.getAfter());

        holder = staxParser.deserialize("<g129Holder><desc>Some <i>b</i> text</desc><after>z</after></g129Holder>",
                new XmlDeserConfig().setIgnoreUnmatchedProperty(true), G129Holder.class);
        Assertions.assertNull(holder.getName());
        Assertions.assertEquals("z", holder.getAfter());

        holder = staxParser.deserialize("<g129Holder><name>Some <i>b</i> text</name><after>z</after></g129Holder>",
                new XmlDeserConfig().setIgnoredPropNames(G129Holder.class, java.util.Set.of("name")), G129Holder.class);
        Assertions.assertNull(holder.getName());
        Assertions.assertEquals("z", holder.getAfter());

        final Map<String, String> map = staxParser.deserialize("<map><a>ab</a><b>\n  </b></map>", null, Type.<Map<String, String>> of("Map<String, String>"));
        Assertions.assertEquals("ab", map.get("a"));

        holder = domParser.deserialize("<g129Holder><name>ab<zqx/></name><after>z</after></g129Holder>", null, G129Holder.class);
        Assertions.assertEquals("z", holder.getAfter());
    }

    // ---- deep review 2026-10-27 G129 end ----

    // ---- deep review 2026-10-27 verify G130 begin ----

    public static class G130Outer {
        private G129Holder inner;
        private String tail;

        public G129Holder getInner() {
            return inner;
        }

        public void setInner(final G129Holder inner) {
            this.inner = inner;
        }

        public String getTail() {
            return tail;
        }

        public void setTail(final String tail) {
            this.tail = tail;
        }
    }

    // G129-01 in the name-attribute form (tagByPropertyName=false) and in a nested bean: r107 StAX read name="ab" and lost after
    // in the first, and failed with an unrelated message ("Only one child element ...") in the second.
    @Test
    public void testDeserialize_stAXMixedContentRejectedInNameAttributeFormAndNestedBean() {
        final String attributeForm = "<bean name=\"g129Holder\"><property name=\"name\">ab<zqx/></property><property name=\"after\">z</property></bean>";
        ParsingException e = Assertions.assertThrows(ParsingException.class, () -> staxParser.deserialize(attributeForm, null, G129Holder.class));
        Assertions.assertEquals("Mixed scalar and nested XML values are not supported", e.getMessage());

        final String nested = "<g130Outer><inner><g129Holder><name>ab<zqx/></name><after>z</after></g129Holder></inner><tail>t</tail></g130Outer>";
        e = Assertions.assertThrows(ParsingException.class, () -> staxParser.deserialize(nested, null, G130Outer.class));
        Assertions.assertEquals("Mixed scalar and nested XML values are not supported", e.getMessage());

        // control: the same documents without the nested element read every property
        final G129Holder holder = staxParser.deserialize(attributeForm.replace("<zqx/>", ""), null, G129Holder.class);
        Assertions.assertEquals("ab", holder.getName());
        Assertions.assertEquals("z", holder.getAfter());

        final G130Outer outer = staxParser.deserialize(nested.replace("<zqx/>", ""), null, G130Outer.class);
        Assertions.assertEquals("ab", outer.getInner().getName());
        Assertions.assertEquals("z", outer.getInner().getAfter());
        Assertions.assertEquals("t", outer.getTail());
    }

    // G130-01: in a root or nested array/collection StAX stepped past the child element that followed text, ended the container at
    // that child's end and lost the following items and sibling containers; trailing text replaced the items read before it, and
    // text before Integer items failed with NumberFormatException. Text next to child elements is now ignored, as by DOM.
    @Test
    public void testDeserialize_stAXContainerTextNextToChildElementsIsIgnored() {
        final Type<List<String>> listType = Type.of("List<String>");
        final Type<List<List<String>>> nestedType = Type.of("List<List<String>>");

        for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
            final String name = parser == staxParser ? "StAX" : "DOM";

            Assertions.assertEquals(Arrays.asList("1", "2"), parser.deserialize("<list>x<e>1</e><e>2</e></list>", null, listType), name);
            Assertions.assertEquals(Arrays.asList("1", "2"), parser.deserialize("<list><e>1</e>x<e>2</e></list>", null, listType), name);
            Assertions.assertEquals(Arrays.asList("1", "2"), parser.deserialize("<list><e>1</e><e>2</e>x</list>", null, listType), name);
            Assertions.assertEquals(Arrays.asList(Arrays.asList("1", "2"), Arrays.asList("9")),
                    parser.deserialize("<list><list><e>1</e>x<e>2</e></list><list><e>9</e></list></list>", null, nestedType), name);
            Assertions.assertEquals(Arrays.asList(Arrays.asList("1", "2"), Arrays.asList("9")),
                    parser.deserialize("<list><list>x<e>1</e><e>2</e></list><list><e>9</e></list></list>", null, nestedType), name);
            Assertions.assertArrayEquals(new String[] { "1", "2" }, parser.deserialize("<array><e>1</e><e>2</e>x</array>", null, String[].class), name);
            Assertions.assertArrayEquals(new Integer[] { 1, 2 }, parser.deserialize("<array>x<e>1</e><e>2</e></array>", null, Integer[].class), name);
        }
    }

    // G130-01 neighbours: compact text that is the whole content, indentation around the children, an empty container and a
    // nested compact item read as before on StAX.
    @Test
    public void testDeserialize_stAXContainerCompactTextAndIndentationUnchanged() {
        final Type<List<Integer>> intListType = Type.of("List<Integer>");

        Assertions.assertEquals(Arrays.asList(1, 2), staxParser.deserialize("<list>[1, 2]</list>", null, intListType));
        Assertions.assertEquals(Arrays.asList(1, 2), staxParser.deserialize("<list>\n  <e>1</e>\n  <e>2</e>\n</list>", null, intListType));
        Assertions.assertEquals(new ArrayList<>(), staxParser.deserialize("<list></list>", null, intListType));
        Assertions.assertArrayEquals(new Integer[] { 1, 2 }, staxParser.deserialize("<array>[1, 2]</array>", null, Integer[].class));
        Assertions.assertArrayEquals(new Integer[] { 1, 2 }, staxParser.deserialize("<array>\n  <e>1</e>\n  <e>2</e>\n</array>", null, Integer[].class));
        Assertions.assertEquals(Arrays.asList(Arrays.asList("1", "2"), Arrays.asList("9")), staxParser
                .deserialize("<list><list>[\"1\", \"2\"]</list><list><e>9</e></list></list>", null, Type.<List<List<String>>> of("List<List<String>>")));
    }

    // ---- deep review 2026-10-27 verify G130 end ----

    // ---- deep review 2026-10-27 G131 begin ----

    public static class G131Holder {
        private String name;
        @JsonXmlField(direction = JsonXmlField.Direction.SERIALIZE_ONLY)
        private String computed;
        @JsonXmlField(direction = JsonXmlField.Direction.SERIALIZE_ONLY)
        private int count;
        private String after;

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }

        public String getComputed() {
            return computed;
        }

        public void setComputed(final String computed) {
            this.computed = computed;
        }

        public int getCount() {
            return count;
        }

        public void setCount(final int count) {
            this.count = count;
        }

        public String getAfter() {
            return after;
        }

        public void setAfter(final String after) {
            this.after = after;
        }
    }

    // G131: a SERIALIZE_ONLY property is ignored when reading, so its mixed content is skipped whole as for an ignored property.
    // r107 lost the following property (after=null) and r108 rejected it as mixed content; the DOM reader always read and dropped it.
    @Test
    public void testDeserialize_stAXSerializeOnlyPropertyMixedContentIsSkipped() {
        for (final String xml : new String[] { "<g131Holder><computed>ab<i>b</i>c</computed><after>z</after></g131Holder>",
                "<g131Holder><computed>ab<zqx/></computed><after>z</after></g131Holder>",
                "<g131Holder><computed><![CDATA[ab]]><zqx><q>1</q></zqx>c</computed><after>z</after></g131Holder>",
                "<g131Holder><after>z</after><computed>ab<i>b</i></computed></g131Holder>" }) {
            for (final XmlParser parser : new XmlParser[] { staxParser, domParser }) {
                final G131Holder holder = parser.deserialize(xml, null, G131Holder.class);
                Assertions.assertEquals("z", holder.getAfter(), xml);
                Assertions.assertNull(holder.getComputed(), xml);
                Assertions.assertNull(holder.getName(), xml);
            }
        }
    }

    // G131 neighbours: plain text of a SERIALIZE_ONLY property is still decoded (and discarded), and an ordinary property with
    // mixed content is still rejected on StAX.
    @Test
    public void testDeserialize_stAXSerializeOnlyNeighboursUnchanged() {
        final XmlDeserConfig config = new XmlDeserConfig().setValueType("computed", new AbstractStringType("RejectComputedEmptyXmlText") {
            @Override
            public String valueOf(final String str) {
                throw new IllegalArgumentException("Unexpected text " + str);
            }
        });
        final G131Holder empty = staxParser.deserialize("<g131Holder><computed/><after>z</after></g131Holder>", config, G131Holder.class);
        assertNull(empty.getComputed());
        assertEquals("z", empty.getAfter());

        final G131Holder plain = staxParser.deserialize("<g131Holder><computed>ab</computed><count>7</count><after>z</after></g131Holder>", null,
                G131Holder.class);
        Assertions.assertNull(plain.getComputed());
        Assertions.assertEquals(0, plain.getCount());
        Assertions.assertEquals("z", plain.getAfter());

        Assertions.assertThrows(NumberFormatException.class,
                () -> staxParser.deserialize("<g131Holder><count>abc</count><after>z</after></g131Holder>", null, G131Holder.class));

        final ParsingException e = Assertions.assertThrows(ParsingException.class,
                () -> staxParser.deserialize("<g131Holder><name>ab<i>b</i></name><after>z</after></g131Holder>", null, G131Holder.class));
        Assertions.assertEquals("Mixed scalar and nested XML values are not supported", e.getMessage());
    }

    // ---- deep review 2026-10-27 G131 end ----

    // ---- deep review 2026-10-27 G136 begin ----

    public static class G136EntryBean {
        private java.util.AbstractMap.SimpleEntry<String, Integer> entry;
        private List<java.util.AbstractMap.SimpleEntry<String, Integer>> entries;
        private Map<String, java.util.AbstractMap.SimpleEntry<String, Integer>> entryMap;
        private java.util.AbstractMap.SimpleImmutableEntry<String, Integer> immutableEntry;
        private List<Map.Entry<String, Integer>> mapEntries;
        private Map<String, Integer> map;
        private List<Map<String, Integer>> maps;

        public java.util.AbstractMap.SimpleEntry<String, Integer> getEntry() {
            return entry;
        }

        public void setEntry(final java.util.AbstractMap.SimpleEntry<String, Integer> entry) {
            this.entry = entry;
        }

        public List<java.util.AbstractMap.SimpleEntry<String, Integer>> getEntries() {
            return entries;
        }

        public void setEntries(final List<java.util.AbstractMap.SimpleEntry<String, Integer>> entries) {
            this.entries = entries;
        }

        public Map<String, java.util.AbstractMap.SimpleEntry<String, Integer>> getEntryMap() {
            return entryMap;
        }

        public void setEntryMap(final Map<String, java.util.AbstractMap.SimpleEntry<String, Integer>> entryMap) {
            this.entryMap = entryMap;
        }

        public java.util.AbstractMap.SimpleImmutableEntry<String, Integer> getImmutableEntry() {
            return immutableEntry;
        }

        public void setImmutableEntry(final java.util.AbstractMap.SimpleImmutableEntry<String, Integer> immutableEntry) {
            this.immutableEntry = immutableEntry;
        }

        public List<Map.Entry<String, Integer>> getMapEntries() {
            return mapEntries;
        }

        public void setMapEntries(final List<Map.Entry<String, Integer>> mapEntries) {
            this.mapEntries = mapEntries;
        }

        public Map<String, Integer> getMap() {
            return map;
        }

        public void setMap(final Map<String, Integer> map) {
            this.map = map;
        }

        public List<Map<String, Integer>> getMaps() {
            return maps;
        }

        public void setMaps(final List<Map<String, Integer>> maps) {
            this.maps = maps;
        }
    }

    // G009-06: an AbstractMap.SimpleEntry bean property, list element and map value read back as AbstractMap.SimpleEntry on both
    // backends. The direct property used to receive a java.util.HashMap$Node (IllegalArgumentException "Can not set
    // java.util.AbstractMap$SimpleEntry field ..."), and list elements were HashMap$Node instances in a SimpleEntry list.
    @Test
    public void testDeserialize_simpleEntryPropertyElementAndMapValueRoundTripG136() {
        final G136EntryBean bean = new G136EntryBean();
        bean.setEntry(new java.util.AbstractMap.SimpleEntry<>("a", 1));
        bean.setEntries(new ArrayList<>(List.of(new java.util.AbstractMap.SimpleEntry<>("b", 2))));
        bean.setEntryMap(new LinkedHashMap<>(Map.of("k", new java.util.AbstractMap.SimpleEntry<>("c", 3))));
        bean.setImmutableEntry(new java.util.AbstractMap.SimpleImmutableEntry<>("d", 4));
        bean.setMapEntries(new ArrayList<>(List.of(new java.util.AbstractMap.SimpleEntry<>("e", 5))));

        for (final XmlParserImpl xmlParser : new XmlParserImpl[] { new XmlParserImpl(XmlParserType.StAX), new XmlParserImpl(XmlParserType.DOM) }) {
            final G136EntryBean back = xmlParser.deserialize(xmlParser.serialize(bean), null, G136EntryBean.class);

            Assertions.assertEquals(bean.getEntry(), back.getEntry());
            Assertions.assertEquals(java.util.AbstractMap.SimpleEntry.class, back.getEntry().getClass());
            Assertions.assertEquals(bean.getEntries(), back.getEntries());
            Assertions.assertEquals(java.util.AbstractMap.SimpleEntry.class, ((Object) back.getEntries().get(0)).getClass());
            Assertions.assertEquals(bean.getEntryMap(), back.getEntryMap());
            Assertions.assertEquals(java.util.AbstractMap.SimpleEntry.class, ((Object) back.getEntryMap().get("k")).getClass());
            Assertions.assertEquals(bean.getImmutableEntry(), back.getImmutableEntry());
            Assertions.assertEquals(bean.getMapEntries(), back.getMapEntries());
        }
    }

    // G009-05: a Map.Entry list element is compact JSON read by the JSON reader; an object with two entries there now fails like
    // the direct Map.Entry property always did, instead of silently keeping the first entry.
    @Test
    public void testDeserialize_multiEntryObjectInMapEntryListElementFailsLikePropertyG136() {
        final G136EntryBean bean = new G136EntryBean();
        bean.setMapEntries(new ArrayList<>(List.of(new java.util.AbstractMap.SimpleEntry<>("m", 1))));
        final G136EntryBean property = new G136EntryBean();
        property.setEntry(new java.util.AbstractMap.SimpleEntry<>("m", 1));

        for (final XmlParserImpl xmlParser : new XmlParserImpl[] { new XmlParserImpl(XmlParserType.StAX), new XmlParserImpl(XmlParserType.DOM) }) {
            for (final G136EntryBean source : new G136EntryBean[] { bean, property }) {
                final String xml = xmlParser.serialize(source);
                final String twoEntries = xml.contains("m&quot;:1}") ? xml.replace("m&quot;:1}", "m&quot;:1, &quot;n&quot;:2}")
                        : xml.replace("m\":1}", "m\":1, \"n\":2}");
                Assertions.assertNotEquals(xml, twoEntries);

                final IllegalArgumentException e = Assertions.assertThrows(IllegalArgumentException.class,
                        () -> xmlParser.deserialize(twoEntries, null, G136EntryBean.class));
                Assertions.assertEquals("Map.Entry JSON must contain exactly one entry, but got: 2", e.getMessage());
            }
        }
    }

    // G009-04: compact text whose element is a JSON array in a List<Map> property fails like the same array in the Map property
    // itself (the compact text is read by the JSON reader). The list used to hold the ArrayList.
    @Test
    public void testDeserialize_jsonArrayInCompactMapListElementFailsLikeMapPropertyG136() {
        for (final XmlParserImpl xmlParser : new XmlParserImpl[] { new XmlParserImpl(XmlParserType.StAX), new XmlParserImpl(XmlParserType.DOM) }) {
            final String root = xmlParser.serialize(new G136EntryBean()).replaceAll("^<([A-Za-z0-9_]+).*$", "$1");
            final ParsingException expected = Assertions.assertThrows(ParsingException.class,
                    () -> xmlParser.deserialize("<" + root + "><map>[1, 2]</map></" + root + ">", null, G136EntryBean.class));

            final ParsingException e = Assertions.assertThrows(ParsingException.class,
                    () -> xmlParser.deserialize("<" + root + "><maps>[[1, 2]]</maps></" + root + ">", null, G136EntryBean.class));
            Assertions.assertEquals(expected.getMessage(), e.getMessage());

            final G136EntryBean bean = xmlParser.deserialize("<" + root + "><maps>[{&quot;a&quot;: 1}]</maps></" + root + ">", null, G136EntryBean.class);
            Assertions.assertEquals(List.of(Map.of("a", 1)), bean.getMaps());
        }
    }

    // ---- deep review 2026-10-27 G136 end ----

    // ---- deep review 2026-11-02 G118 begin ----

    // G118-01: a malformed XML declaration fails while the StAX reader is created (AbstractXmlParser.createXMLStreamReader);
    // it escaped as an UncheckedException instead of the documented ParsingException (DOM and every later StAX failure).
    @Test
    public void testDeserialize_malformedXmlDeclarationIsParsingExceptionG118() {
        final String[] docs = { "<?xml version=\"2.5\"?><map/>", "<?xml version='1.0' standalone='maybe'?><map/>", "<?xml ver" };

        for (final XmlParserType parserType : new XmlParserType[] { XmlParserType.StAX, XmlParserType.DOM }) {
            final XmlParserImpl parser = new XmlParserImpl(parserType);

            for (final String doc : docs) {
                final String label = parserType + " " + doc;

                Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(doc, null, Map.class), label + " (String)");
                Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(new StringReader(doc), null, Map.class), label + " (Reader)");
                Assertions.assertThrows(ParsingException.class,
                        () -> parser.deserialize(new ByteArrayInputStream(doc.getBytes(java.nio.charset.StandardCharsets.UTF_8)), null, Map.class),
                        label + " (InputStream)");
            }
        }

        // Unchanged: a well-formed declaration parses, and an I/O failure while the reader is created stays an UncheckedIOException.
        Assertions.assertEquals(Map.of("a", "1"),
                new XmlParserImpl(XmlParserType.StAX).deserialize("<?xml version=\"1.0\"?><map><a>1</a></map>", null, Map.class));

        final java.io.Reader failing = new java.io.Reader() {
            @Override
            public int read(final char[] cbuf, final int off, final int len) throws IOException {
                throw new IOException("boom");
            }

            @Override
            public void close() {
            }
        };

        final com.landawn.abacus.exception.UncheckedIOException e = Assertions.assertThrows(com.landawn.abacus.exception.UncheckedIOException.class,
                () -> new XmlParserImpl(XmlParserType.StAX).deserialize(failing, null, Map.class));
        Assertions.assertEquals("boom", e.getCause().getMessage());
    }

    // ---- deep review 2026-11-02 G118 end ----
    // ---- deep review 2026-11-02 G122 begin ----

    @Data
    @NoArgsConstructor
    public static class G122Bean {
        private String name;
        private int age;
        private List<String> tags;
        private Map<String, String> attrs;
        private G122Bean nested;
        private Object any;
    }

    private static G122Bean g122Bean() {
        final G122Bean inner = new G122Bean();
        inner.setName("inner");
        inner.setAge(2);

        final Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("k1", "v1");
        attrs.put("k2", "v2");

        final G122Bean bean = new G122Bean();
        bean.setName("outer");
        bean.setAge(1);
        bean.setTags(List.of("t1", "t2", "t3"));
        bean.setAttrs(attrs);
        bean.setNested(inner);
        return bean;
    }

    // G122-01 (pin): the DOM readers walk child elements through sibling links. A caller's Document read twice (pretty and
    // compact), with comments / processing instructions / whitespace between the children, reads the same values in the same
    // order on every rewritten loop (bean properties, map, map entity, array, collection, list property, Object slot).
    @Test
    public void testDeserializeNode_siblingWalkReadsEveryChildShapeG122() throws Exception {
        final XmlParserImpl parser = domParser;
        final G122Bean bean = g122Bean();

        for (final boolean pretty : new boolean[] { false, true }) {
            final String xml = parser.serialize(bean, XmlSerConfig.create().setPrettyFormat(pretty));
            final Node root = document(xml).getDocumentElement();

            Assertions.assertEquals(bean, parser.deserialize(root, G122Bean.class));
            // read again from the same caller-owned element: same result
            Assertions.assertEquals(bean, parser.deserialize(root, G122Bean.class));
        }

        // bean properties with comments / PIs between them; element-form list property; Object slot items
        final String beanXml = "<g122Bean>\n  <!-- c --><name>n1</name><?pi x?>\n  <age>7</age>\n"
                + "  <tags><!-- c --><e>t1</e> <e>t2</e><?pi y?><e>t3</e></tags>\n"
                + "  <attrs>\n    <!-- c -->\n    <map><k1>v1</k1><!-- c --><k2>v2</k2></map>\n  </attrs>\n"
                + "  <any><e>a</e><!-- c --><e>b</e>\n<e>c</e></any>\n</g122Bean>";
        final Node beanNode = document(beanXml).getDocumentElement();

        for (int i = 0; i < 2; i++) {
            final G122Bean read = parser.deserialize(beanNode, G122Bean.class);
            Assertions.assertEquals("n1", read.getName());
            Assertions.assertEquals(7, read.getAge());
            Assertions.assertEquals(List.of("t1", "t2", "t3"), read.getTags());
            Assertions.assertEquals(List.of("k1", "k2"), new ArrayList<>(read.getAttrs().keySet()));
            Assertions.assertEquals(List.of("v1", "v2"), new ArrayList<>(read.getAttrs().values()));
            Assertions.assertEquals(List.of("a", "b", "c"), read.getAny());
            Assertions.assertNull(read.getNested());
        }

        // root map and map entity: comments / PIs / whitespace between the entries, insertion order kept
        final Node mapNode = document("<map>\n<!-- c -->\n<k1>v1</k1><?pi z?>\n<k2>v2</k2><k3/>\n</map>").getDocumentElement();
        final Map<String, Object> map = parser.deserialize(mapNode, Map.class);
        Assertions.assertEquals(List.of("k1", "k2", "k3"), new ArrayList<>(map.keySet()));
        Assertions.assertEquals("v1", map.get("k1"));
        Assertions.assertEquals("v2", map.get("k2"));
        Assertions.assertEquals(map, parser.deserialize(mapNode, Map.class));

        final MapEntity mapEntity = parser.deserialize(mapNode, MapEntity.class);
        Assertions.assertEquals(List.of("k1", "k2", "k3"), new ArrayList<>(mapEntity.keySet()));
        Assertions.assertEquals("v2", mapEntity.get("k2"));

        // root array / collection in element form, with non-element children between the items
        final Node listNode = document("<list>\n<!-- c --><e>a</e>\n<?pi w?><e>b</e><e>c</e>\n</list>").getDocumentElement();
        Assertions.assertEquals(List.of("a", "b", "c"), parser.deserialize(listNode, List.class));
        Assertions.assertArrayEquals(new String[] { "a", "b", "c" }, parser.deserialize(listNode, String[].class));
        Assertions.assertEquals(List.of("a", "b", "c"), parser.deserialize(listNode, List.class));

        // the single-child check of a structured property wrapper still rejects a second child element
        final Node twoMaps = document("<g122Bean><attrs>\n<map><k1>v1</k1></map>\n<!-- c -->\n<map><k2>v2</k2></map>\n</attrs></g122Bean>")
                .getDocumentElement();
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(twoMaps, G122Bean.class));
    }

    // ---- deep review 2026-11-02 G122 end ----

    // ---- deep review 2026-11-02b G008 begin ----

    // G008-02: a type attribute that names an allowed class with arguments its type cannot take (Map<String>, String(1),
    // List<String, Integer>) is a document error: every backend reports a ParsingException, as for any other rejected
    // type attribute, instead of letting Type.of's IllegalArgumentException escape.
    @Test
    public void testDeserialize_typeAttributeWithUnusableArgumentsIsParsingException_r116() throws Exception {
        for (final String typeName : new String[] { "Map&lt;String&gt;", "String(1)", "List&lt;String, Integer&gt;" }) {
            final String xml = "<map><k type=\"" + typeName + "\">x</k></map>";

            for (final XmlParserType parserType : new XmlParserType[] { XmlParserType.DOM, XmlParserType.StAX }) {
                final XmlParserImpl xmlParser = new XmlParserImpl(parserType);
                Assertions.assertThrows(ParsingException.class, () -> xmlParser.deserialize(xml, Map.class), parserType + " " + typeName);
            }

            final Node node = document(xml).getDocumentElement();
            Assertions.assertThrows(ParsingException.class, () -> new XmlParserImpl(XmlParserType.DOM).deserialize(node, Map.class), typeName);

            final String abacusXml = "<map><entry><key>k</key><value type=\"" + typeName + "\">x</value></entry></map>";

            for (final XmlParserType parserType : XmlParserType.values()) {
                final AbacusXmlParserImpl abacusParser = new AbacusXmlParserImpl(parserType);
                Assertions.assertThrows(ParsingException.class, () -> abacusParser.deserialize(abacusXml, Map.class), parserType + " " + typeName);
            }
        }

        // Arguments the type can take still resolve.
        Assertions.assertEquals(Map.of("k", List.of("x")),
                new XmlParserImpl(XmlParserType.StAX).deserialize("<map><k type=\"List&lt;String&gt;\">x</k></map>", Map.class));
    }

    // ---- deep review 2026-11-02b G008 end ----
    // ---- deep review 2026-11-02b G012 begin ----

    @Data
    @NoArgsConstructor
    public static class G012ObjectSlotBean {
        private Object any;
        private String after;
    }

    // G012-01: an EMPTY Optional/Nullable held by a property declared Object was written as the JSON literal null
    // (<any>null</any>, the same bytes as the String "null") and read back as the String "null" on both backends.
    // Owner decision 2026-11-03 (G012-N, replacing the empty element that read back as ""): it is written exactly like a
    // null property - the isNull form, dropped by Exclusion.NULL - and reads back as null, as the same wrapper does as a
    // map value or in a property declared Optional.
    @Test
    public void testSerialize_emptyOptionalInObjectPropertyIsWrittenAsNull_r116() {
        final Object[] emptyWrappers = { Optional.empty(), Nullable.empty(), OptionalInt.empty(), java.util.Optional.empty(), java.util.OptionalLong.empty() };
        final XmlSerConfig[] configs = { XmlSerConfig.create(), XmlSerConfig.create().setPrettyFormat(true), XmlSerConfig.create().setWriteTypeInfo(true),
                XmlSerConfig.create().setTagByPropertyName(false), XmlSerConfig.create().setExclusion(Exclusion.NONE) };

        for (final Object wrapper : emptyWrappers) {
            for (final XmlSerConfig config : configs) {
                final G012ObjectSlotBean bean = new G012ObjectSlotBean();
                bean.setAny(wrapper);
                bean.setAfter("z");

                final String xml = staxParser.serialize(bean, config);
                final String label = wrapper + " " + config + " -> " + xml;
                Assertions.assertFalse(xml.contains(">null<"), label);

                // the same bytes as a null property under the same configuration
                final G012ObjectSlotBean nullBean = new G012ObjectSlotBean();
                nullBean.setAfter("z");
                Assertions.assertEquals(staxParser.serialize(nullBean, config), xml, label);

                for (final XmlParserImpl parser : new XmlParserImpl[] { staxParser, domParser }) {
                    final G012ObjectSlotBean back = parser.deserialize(xml, null, G012ObjectSlotBean.class);
                    Assertions.assertNull(back.getAny(), label);
                    Assertions.assertEquals("z", back.getAfter(), label);
                }
            }
        }

        final G012ObjectSlotBean bean = new G012ObjectSlotBean();
        bean.setAny(java.util.Optional.empty());
        final String noneXml = staxParser.serialize(bean, XmlSerConfig.create().setExclusion(Exclusion.NONE));
        Assertions.assertTrue(noneXml.contains("<any isNull=\"true\""), noneXml);
        Assertions.assertFalse(staxParser.serialize(bean, XmlSerConfig.create().setExclusion(Exclusion.NULL)).contains("<any"),
                staxParser.serialize(bean, XmlSerConfig.create().setExclusion(Exclusion.NULL)));

        // As a map value the same empty wrapper reads back as null too.
        final Map<String, Object> map = new java.util.LinkedHashMap<>();
        map.put("any", Optional.empty());
        map.put("after", "z");
        final Map<?, ?> mapBack = domParser.deserialize(staxParser.serialize(map), null, Map.class);
        Assertions.assertTrue(mapBack.containsKey("any"), String.valueOf(mapBack));
        Assertions.assertNull(mapBack.get("any"), String.valueOf(mapBack));

        // Unchanged: a present wrapper is written as its value, a genuine "null" String stays "null", and a present-null
        // Nullable is still rejected.
        bean.setAny(Optional.of("x"));
        Assertions.assertTrue(staxParser.serialize(bean).contains("<any>x</any>"), staxParser.serialize(bean));
        bean.setAny(java.util.Optional.of(5));
        Assertions.assertTrue(staxParser.serialize(bean).contains("<any>5</any>"), staxParser.serialize(bean));
        bean.setAny("null");
        Assertions.assertTrue(staxParser.serialize(bean).contains("<any>null</any>"), staxParser.serialize(bean));
        Assertions.assertEquals("null", domParser.deserialize(staxParser.serialize(bean), null, G012ObjectSlotBean.class).getAny());
        bean.setAny(Nullable.of(null));
        Assertions.assertThrows(ParsingException.class, () -> staxParser.serialize(bean));
    }

    // ---- deep review 2026-11-02b G012 end ----

    @TempDir
    Path tempDir2;

    private final XmlParserImpl stax2 = new XmlParserImpl(XmlParserType.StAX);
    private final XmlParserImpl dom2 = new XmlParserImpl(XmlParserType.DOM);

    public static class Chain {
        private Chain child;

        public Chain getChild() {
            return child;
        }

        public void setChild(final Chain child) {
            this.child = child;
        }
    }

    public static class Inner {
        private String name;

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }
    }

    public static class Outer {
        private String id;
        private Inner inner;
        private List<Inner> inners;
        private Map<String, Inner> innerMap;
        private Inner[] innerArray;
        private Object anything;

        public String getId() {
            return id;
        }

        public void setId(final String id) {
            this.id = id;
        }

        public Inner getInner() {
            return inner;
        }

        public void setInner(final Inner inner) {
            this.inner = inner;
        }

        public List<Inner> getInners() {
            return inners;
        }

        public void setInners(final List<Inner> inners) {
            this.inners = inners;
        }

        public Map<String, Inner> getInnerMap() {
            return innerMap;
        }

        public void setInnerMap(final Map<String, Inner> innerMap) {
            this.innerMap = innerMap;
        }

        public Inner[] getInnerArray() {
            return innerArray;
        }

        public void setInnerArray(final Inner[] innerArray) {
            this.innerArray = innerArray;
        }

        public Object getAnything() {
            return anything;
        }

        public void setAnything(final Object anything) {
            this.anything = anything;
        }
    }

    private static Outer sample() {
        final Outer o = new Outer();
        o.setId("o1");
        final Inner i = new Inner();
        i.setName("n1");
        o.setInner(i);
        o.setInners(new ArrayList<>(Arrays.asList(i, i)));
        final Map<String, Inner> m = new LinkedHashMap<>();
        m.put("k", i);
        o.setInnerMap(m);
        o.setInnerArray(new Inner[] { i });
        o.setAnything(Arrays.asList(1, 2));
        return o;
    }

    private static Map<String, Type<?>> outerNodeTypes() {
        final Map<String, Type<?>> nodeTypes = new LinkedHashMap<>();
        nodeTypes.put("outer", Type.of(Outer.class));
        return nodeTypes;
    }

    @Test
    public void testDeserializeFileWithNodeTypes() throws Exception {
        final File file = tempDir2.resolve("outer.xml").toFile();
        Files.write(file.toPath(), stax2.serialize(sample()).getBytes(StandardCharsets.UTF_8));
        final Outer o = stax2.deserialize(file, null, outerNodeTypes());
        assertEquals("o1", o.getId());
        assertEquals("n1", o.getInner().getName());
        assertEquals(2, o.getInners().size());
    }

    @Test
    public void testDeserializeNodeWithUnknownNodeType() throws Exception {
        final Document doc = DocumentBuilderFactory.newInstance()
                .newDocumentBuilder()
                .parse(new ByteArrayInputStream("<other><id>x</id></other>".getBytes(StandardCharsets.UTF_8)));
        assertThrows(ParsingException.class, () -> dom2.deserialize(doc.getDocumentElement(), null, outerNodeTypes()));
    }

    @Test
    public void testUnknownRootWithNodeTypes() {
        final String xml = "<other><id>x</id></other>";
        assertThrows(ParsingException.class, () -> dom2.deserialize(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), null, outerNodeTypes()));
        assertThrows(ParsingException.class, () -> dom2.deserialize(new StringReader(xml), null, outerNodeTypes()));
        assertThrows(ParsingException.class, () -> stax2.deserialize(new StringReader(xml), null, outerNodeTypes()));
    }

    @Test
    public void testKnownRootWithNodeTypesByReader() {
        final String xml = stax2.serialize(sample());
        final Outer viaDom = dom2.deserialize(new StringReader(xml), null, outerNodeTypes());
        assertEquals("o1", viaDom.getId());
        final Outer viaStax = stax2.deserialize(new StringReader(xml), null, outerNodeTypes());
        assertEquals("n1", viaStax.getInner().getName());
    }

    @Test
    public void testNestingDepthExceeded() throws Exception {
        final StringBuilder sb = new StringBuilder();
        final int levels = 1100;
        sb.append("<chain>");
        for (int i = 0; i < levels; i++) {
            sb.append("<child><chain>");
        }
        for (int i = 0; i < levels; i++) {
            sb.append("</chain></child>");
        }
        sb.append("</chain>");
        final String xml = sb.toString();

        // Cold (interpreted) frames of the recursive reader can overflow a default-size stack before the depth
        // limit trips, so run on a thread whose stack is big enough for the depth limit to be what stops the parse.
        final Throwable[] failure = new Throwable[1];
        final Thread worker = new Thread(null, () -> {
            try {
                // the XML parsers' own element-depth limits reject the document
                assertThrows(ParsingException.class, () -> stax2.deserialize(xml, null, Chain.class));
                assertThrows(ParsingException.class, () -> dom2.deserialize(xml, null, Chain.class));

                // the depth counter is restored: a shallow document still parses on the same thread
                final Chain c = dom2.deserialize("<chain><child><chain></chain></child></chain>", null, Chain.class);
                assertTrue(c.getChild() != null);
            } catch (final Throwable e) {
                failure[0] = e;
            }
        }, "deep-xml-parse", 256L * 1024 * 1024);
        worker.start();
        worker.join();

        if (failure[0] instanceof Error) {
            throw (Error) failure[0];
        } else if (failure[0] != null) {
            throw (Exception) failure[0];
        }
    }

    @Test
    public void testSecondChildOfSingleValuePropertyRejected() {
        final String xml = "<outer><inner><inner><name>a</name></inner><inner><name>b</name></inner></inner></outer>";
        final ParsingException e = assertThrows(ParsingException.class, () -> stax2.deserialize(xml, null, Outer.class));
        assertTrue(e.getMessage().contains("Only one child element"), e.getMessage());
    }

    @Test
    public void testUnmatchedPropertyIgnored() {
        final String xml = "<outer><zzz><a>1</a><b><c>2</c></b></zzz><id>x</id></outer>";
        final Outer o = stax2.deserialize(xml, XmlDeserConfig.create().setIgnoreUnmatchedProperty(true), Outer.class);
        assertEquals("x", o.getId());
        assertNull(o.getInner());
    }

    @Test
    public void testMapEntityIgnoredPropNames() {
        final MapEntity me = new MapEntity("ent");
        me.set("a", 1);
        me.set("b", 2);
        final String xml = stax2.serialize(me, XmlSerConfig.create().setIgnoredPropNames(Map.class, N.asSet("a")));
        assertEquals("<ent><b>2</b></ent>", xml);
    }

    @Test
    public void testSerializeNonListNonSetCollectionOfBeans() {
        final Inner i = new Inner();
        i.setName("q");
        final ArrayDeque<Inner> deque = new ArrayDeque<>(Collections.singletonList(i));
        final String xml = stax2.serialize(deque);
        assertTrue(xml.startsWith("<collection>"), xml);
        assertTrue(xml.contains("<name>q</name>"), xml);
        assertFalse(xml.contains("<list>"), xml);
    }

    @Test
    public void testMalformedStructuresRejectedByStaxReader() {
        assertThrows(ParsingException.class, () -> stax2.deserialize("<outer><id>x<y/></id></outer>", null, Outer.class));
        final Type<Map<String, Inner>> mapType = Type.ofMap(String.class, Inner.class);
        assertThrows(ParsingException.class,
                () -> stax2.deserialize("<map><k><inner><name>a</name></inner><inner><name>b</name></inner></k></map>", null, mapType));
        assertThrows(ParsingException.class, () -> stax2.deserialize("<map><k>v<y/></k></map>", null, Type.ofMap(String.class, String.class)));
    }

    @Test
    public void testMapEntityUnknownChildHandling() {
        final MapEntity me = stax2.deserialize("<ent><a>1</a><b><c>2</c></b></ent>", null, MapEntity.class);
        assertEquals("ent", me.entityName());
        assertEquals("1", String.valueOf((Object) me.get("a")));
    }

    private final AbstractXmlParser parser2 = new XmlParserImpl(XmlParserType.StAX);

    @Test
    public void testListValuedMapGuardDelegates() {
        final Map<Object, Object> backing = new HashMap<>();
        final AbstractXmlParser.ListValuedMapGuard guard = new AbstractXmlParser.ListValuedMapGuard(backing);
        final Map<Object, Object> src = new LinkedHashMap<>();
        src.put("a", List.of(1));
        src.put("b", List.of(2));
        guard.putAll(src);

        assertEquals(2, guard.size());
        assertFalse(guard.isEmpty());
        assertTrue(guard.containsKey("a"));
        assertTrue(guard.containsValue(List.of(2)));
        assertEquals(List.of(1), guard.get("a"));
        assertEquals(Set.of("a", "b"), guard.keySet());
        assertEquals(2, guard.values().size());
        assertEquals(2, guard.entrySet().size());
        assertTrue(guard.equals(guard));
        assertTrue(guard.equals(src));
        assertEquals(src.hashCode(), guard.hashCode());
        assertEquals(backing.toString(), guard.toString());
        assertSame(backing, guard.unwrap());

        assertEquals(List.of(1), guard.remove("a"));
        guard.clear();
        assertTrue(guard.isEmpty());
    }

    @Test
    public void testListValuedMapGuardSwitchesOnScalar() {
        final Map<Object, Object> backing = new HashMap<>();
        final AbstractXmlParser.ListValuedMapGuard guard = new AbstractXmlParser.ListValuedMapGuard(backing);
        guard.put("a", List.of(1));
        guard.put("b", "scalar");
        assertTrue(guard.unwrap() instanceof LinkedHashMap);
        assertEquals("scalar", guard.unwrap().get("b"));
        guard.put("c", "x");
        assertEquals(3, guard.unwrap().size());
        assertFalse(backing.containsKey("b"));
    }

    @Test
    public void testEscapeEmbeddedJson() {
        assertNull(AbstractXmlParser.escapeEmbeddedJson(null));
        assertEquals("abc", AbstractXmlParser.escapeEmbeddedJson("abc"));
        final String pair = "😀";
        assertEquals("\\ufffe" + pair + "z", AbstractXmlParser.escapeEmbeddedJson("￾" + pair + "z"));
        assertEquals("a\\ud800b", AbstractXmlParser.escapeEmbeddedJson("a\uD800b"));
    }

    @Test
    public void testSerializeEmbeddedJsonOptional() {
        assertEquals("\"a\"", parser2.serializeEmbeddedJson(java.util.Optional.of("a"), null));
        assertEquals("[1, 2]", parser2.serializeEmbeddedJson(List.of(1, 2), null));
    }

    @Test
    public void testWriteEmbeddedJsonVariants() throws Exception {
        assertEquals("&quot;a&quot;", writeEmbedded(java.util.Optional.of("a"), null, false));
        assertEquals("abc", writeEmbedded("abc", null, false));
        final XmlSerConfig quoted = new XmlSerConfig().setStringQuotation('\'');
        assertEquals("'[1, 2]'", writeEmbedded(new ArrayList<>(List.of(1, 2)), quoted, false));
        assertEquals("[1, 2]", writeEmbedded(new ArrayList<>(List.of(1, 2)), null, true));
    }

    private String writeEmbedded(final Object value, final XmlSerConfig config, final boolean raw) throws Exception {
        final BufferedXmlWriter bw = Objectory.createBufferedXmlWriter();
        try {
            if (raw) {
                parser2.writeEmbeddedRawJson(bw, value, config);
            } else {
                parser2.writeEmbeddedJson(bw, value, config);
            }
            return bw.toString();
        } finally {
            Objectory.recycle(bw);
        }
    }

    private static Writer newEmbeddedJsonWriter(final BufferedXmlWriter bw, final boolean raw) throws Exception {
        for (final Class<?> cls : AbstractXmlParser.class.getDeclaredClasses()) {
            if (cls.getSimpleName().equals("EmbeddedJsonWriter")) {
                final Constructor<?> c = cls.getDeclaredConstructor(BufferedXmlWriter.class, boolean.class);
                c.setAccessible(true);
                return (Writer) c.newInstance(bw, raw);
            }
        }
        throw new IllegalStateException();
    }

    private static void finish(final Writer w) throws Exception {
        final Method m = w.getClass().getDeclaredMethod("finish");
        m.setAccessible(true);
        m.invoke(w);
    }

    @Test
    public void testEmbeddedJsonWriterSurrogatesAcrossWrites() throws Exception {
        final BufferedXmlWriter bw = Objectory.createBufferedXmlWriter();
        try {
            final Writer w = newEmbeddedJsonWriter(bw, false);
            w.write('a');
            w.write("x\uD83D", 0, 2);
            w.write(new char[] { '\uDE00', 'b' }, 0, 2);
            w.write("\uD800", 0, 1);
            w.write("c", 0, 1);
            w.write("", 0, 0);
            w.write("\uD800", 0, 1);
            finish(w);
            w.flush();
            w.close();
            assertEquals("ax😀b\\ud800c\\ud800", bw.toString());
        } finally {
            Objectory.recycle(bw);
        }
    }

    @Test
    public void testEmbeddedJsonWriterRaw() throws Exception {
        final BufferedXmlWriter bw = Objectory.createBufferedXmlWriter();
        try {
            final Writer w = newEmbeddedJsonWriter(bw, true);
            w.write("a<b", 0, 3);
            w.write(new char[] { 'c', '&', 'd' }, 0, 3);
            w.write("￾", 0, 1);
            assertEquals("a&lt;bc&amp;d\\ufffe", bw.toString());
            assertThrows(ParsingException.class, () -> w.write("\u0001", 0, 1));
        } finally {
            Objectory.recycle(bw);
        }
    }

    @Test
    public void testConcreteClassFromAttributesAndReader() throws Exception {
        assertSame(List.class, parser2.getConcreteClass((org.xml.sax.Attributes) null, List.class));
        assertNull(parser2.getAttributeTypeClass((org.xml.sax.Attributes) null));
        final AttributesImpl attrs = new AttributesImpl();
        attrs.addAttribute("", "type", "type", "CDATA", "ArrayList");
        assertSame(ArrayList.class, parser2.getConcreteClass(attrs, List.class));

        final XMLInputFactory factory = XMLInputFactory.newInstance();
        final XMLStreamReader noAttrs = factory.createXMLStreamReader(new StringReader("<a/>"));
        AbstractXmlParser.moveToRootElement(noAttrs);
        AbstractXmlParser.moveToRootElement(noAttrs);
        assertSame(List.class, parser2.getConcreteClass(noAttrs, List.class));
        assertNull(parser2.getAttributeTypeClass(noAttrs));

        final XMLStreamReader withAttrs = factory.createXMLStreamReader(new StringReader("<a type=\"ArrayList\"/>"));
        AbstractXmlParser.moveToRootElement(withAttrs);
        assertSame(ArrayList.class, parser2.getConcreteClass(withAttrs, List.class));
        assertSame(ArrayList.class, parser2.getAttributeTypeClass(withAttrs));
    }

    @Test
    public void testStaticHelpersAcceptNull() throws Exception {
        AbstractXmlParser.checkXmlText(null, "x");
        final BufferedXmlWriter bw = Objectory.createBufferedXmlWriter();
        try {
            AbstractXmlParser.writeRawJson(bw, null);
            assertEquals("", bw.toString());
            AbstractXmlParser.writeRawJson(bw, "a<b");
            assertEquals("a&lt;b", bw.toString());
        } finally {
            Objectory.recycle(bw);
        }
    }

    @Test
    public void testJaxbNodeTypesUnsupported(@TempDir final Path tempDir) {
        final JaxbParser jaxb = new JaxbParser();
        assertThrows(UnsupportedOperationException.class, () -> jaxb.deserialize(tempDir.resolve("unused.xml").toFile(), null, Map.of()));
    }

    @Test
    public void testApprovedSimpleNameType() {
        final AbstractXmlParser p = new XmlParserImpl(XmlParserType.StAX, null, null, Set.of(String.class));
        assertNotNull(p.resolveTypeAttribute("String"));
    }

    @Test
    public void testCheckXmlAttributeNameSurrogatePair() {
        AbstractXmlParser.checkXmlAttributeName("a😀b".toCharArray(), "Property name");
        assertThrows(ParsingException.class, () -> AbstractXmlParser.checkXmlAttributeName("a\u0001".toCharArray(), "Property name"));
    }

    @Test
    public void testWriteXmlScalarOptionalCharSequence() throws Exception {
        final BufferedXmlWriter bw = Objectory.createBufferedXmlWriter();
        try {
            final Type<Object> type = Type.of(java.util.Optional.class);
            AbstractXmlParser.writeXmlScalar(bw, type, java.util.Optional.of("ab"), null, "Property", "p");
            assertTrue(bw.toString().contains("ab"));
            assertThrows(ParsingException.class, () -> AbstractXmlParser.writeXmlScalar(bw, type, java.util.Optional.of("a\u0001"), null, "Property", "p"));
        } finally {
            Objectory.recycle(bw);
        }
    }

    @Test
    public void testMapCreatorAndConverterTwoArg() {
        assertNull(AbstractXmlParser.mapCreatorAndConverter(LinkedHashMap.class, null));
        assertNull(AbstractXmlParser.mapCreatorAndConverter(LinkedHashMap.class, null, null));
    }

    @Test
    public void testConcreteClassNullNode() throws Exception {
        assertSame(List.class, parser2.getConcreteClass((org.w3c.dom.Node) null, List.class));
    }

    @Test
    public void testMalformedTypeAttributeRejected() {
        assertNull(parser2.resolveTypeAttribute("List<String"));
    }

    public static class EmptySerializeFailBean {
    }

    @Data
    public static class AtomicFailSerializeBean {
        private String payload;
        private EmptySerializeFailBean failing;
    }

    @Data
    public static class OptionalContainerItemsBean {
        private List<java.util.Optional<Integer>> jdkOptInts;
        private List<Optional<TestBean>> abacusOptBeans;
        private java.util.Optional<Integer>[] jdkOptIntArray;
        private List<Nullable<Integer>> nullableInts;
    }

    @Data
    public static class UntypedSingleListSlotBean {
        private Object slot;
        private java.util.Optional<Object> wrappedSlot;
    }

    @Test
    public void testSerializeFailureStillRecyclesPooledWriterInFinally() {
        final AtomicFailSerializeBean failingBean = new AtomicFailSerializeBean();
        failingBean.setPayload("bufferedPrefix".repeat(100));
        failingBean.setFailing(new EmptySerializeFailBean());
        final XmlSerConfig failConfig = new XmlSerConfig().setFailOnEmptyBean(true);

        // Drain the entire FIFO BufferedXmlWriter pool (capacity 64) so it is deterministically empty
        // regardless of how many writers prior tests left pooled, then seed exactly one known instance.
        final List<BufferedXmlWriter> drained = new ArrayList<>(72);
        try {
            for (int i = 0; i < 72; i++) {
                drained.add(Objectory.createBufferedXmlWriter());
            }
            // Release one writer back into the empty pool and verify both Writer and OutputStream overloads return it in finally.
            final BufferedXmlWriter expected = drained.remove(drained.size() - 1);
            Objectory.recycle(expected);

            final StringWriter sw = new StringWriter();
            assertThrows(ParsingException.class, () -> staxParser.serialize(failingBean, failConfig, sw));
            final BufferedXmlWriter afterWriterFailure = Objectory.createBufferedXmlWriter();
            assertSame(expected, afterWriterFailure);
            Objectory.recycle(afterWriterFailure);

            final ByteArrayOutputStream baos = new ByteArrayOutputStream();
            assertThrows(ParsingException.class, () -> staxParser.serialize(failingBean, failConfig, baos));
            final BufferedXmlWriter afterStreamFailure = Objectory.createBufferedXmlWriter();
            assertSame(expected, afterStreamFailure);
            Objectory.recycle(afterStreamFailure);
        } finally {
            for (final BufferedXmlWriter w : drained) {
                Objectory.recycle(w);
            }
        }
    }

    @Test
    public void testOptionalAndNullableContainerItemEdgeCasesStaxAndDom() {
        final Type<List<java.util.Optional<Integer>>> jdkOptIntListType = new TypeReference<List<java.util.Optional<Integer>>>() {
        }.type();
        final Type<List<java.util.Optional<Object>>> jdkOptObjListType = new TypeReference<List<java.util.Optional<Object>>>() {
        }.type();
        final Type<List<Optional<Integer>>> abacusOptIntListType = new TypeReference<List<Optional<Integer>>>() {
        }.type();
        final Type<List<Nullable<Integer>>> nullableIntListType = new TypeReference<List<Nullable<Integer>>>() {
        }.type();
        final Type<List<java.util.Optional<TestBean>>> jdkOptBeanListType = new TypeReference<List<java.util.Optional<TestBean>>>() {
        }.type();

        for (final XmlParserImpl parser : Arrays.asList(staxParser, domParser)) {
            // Empty scalar <e></e> and <e/> must become Optional.empty() on BOTH StAX and DOM, while isNull="true" stays null.
            final List<java.util.Optional<Integer>> optInts = parser.deserialize("<list><e>5</e><e></e><e/><e isNull=\"true\"/></list>", jdkOptIntListType);
            assertEquals(Arrays.asList(java.util.Optional.of(5), java.util.Optional.empty(), java.util.Optional.empty(), null), optInts);

            // Typed empty scalar <e type="Integer"></e> into List<Optional<Object>>.
            final List<java.util.Optional<Object>> optObjs = parser.deserialize("<list><e type=\"Integer\">5</e><e type=\"Integer\"></e></list>",
                    jdkOptObjListType);
            assertEquals(Arrays.asList(java.util.Optional.of(5), java.util.Optional.empty()), optObjs);

            // u.Optional and u.Nullable empty scalar elements.
            final List<Optional<Integer>> abacusOptInts = parser.deserialize("<list><e>7</e><e></e></list>", abacusOptIntListType);
            assertEquals(Arrays.asList(Optional.of(7), Optional.empty()), abacusOptInts);

            final List<Nullable<Integer>> nullableInts = parser.deserialize("<list><e>9</e><e></e></list>", nullableIntListType);
            assertEquals(Arrays.asList(Nullable.of(9), Nullable.empty()), nullableInts);

            // Structured Optional<Bean> items.
            final List<java.util.Optional<TestBean>> optBeans = parser
                    .deserialize("<list><testBean><name>alice</name><age>30</age></testBean><testBean isNull=\"true\"/></list>", jdkOptBeanListType);
            assertEquals(2, optBeans.size());
            assertTrue(optBeans.get(0).isPresent());
            assertEquals("alice", optBeans.get(0).get().getName());
            assertEquals(30, optBeans.get(0).get().getAge());
            assertNull(optBeans.get(1));

            // Element-by-element bean properties (List<Optional<Integer>>, List<u.Optional<TestBean>>, Optional<Integer>[], List<Nullable<Integer>>).
            final String propsXml = "<optionalContainerItemsBean>" + "<jdkOptInts><e>1</e><e></e><e isNull=\"true\"/></jdkOptInts>"
                    + "<abacusOptBeans><testBean><name>bob</name><age>42</age></testBean><testBean isNull=\"true\"/></abacusOptBeans>"
                    + "<jdkOptIntArray><e>11</e><e></e></jdkOptIntArray>" + "<nullableInts><e>3</e><e></e></nullableInts>" + "</optionalContainerItemsBean>";
            final OptionalContainerItemsBean props = parser.deserialize(propsXml, OptionalContainerItemsBean.class);
            assertEquals(Arrays.asList(java.util.Optional.of(1), java.util.Optional.empty(), null), props.getJdkOptInts());
            assertEquals(2, props.getAbacusOptBeans().size());
            assertEquals("bob", props.getAbacusOptBeans().get(0).get().getName());
            assertNull(props.getAbacusOptBeans().get(1));
            assertEquals(2, props.getJdkOptIntArray().length);
            assertEquals(java.util.Optional.of(11), props.getJdkOptIntArray()[0]);
            assertEquals(java.util.Optional.empty(), props.getJdkOptIntArray()[1]);
            assertEquals(Arrays.asList(Nullable.of(3), Nullable.empty()), props.getNullableInts());
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    public void testSingleUntypedContainerChildReturnsMutableList() {
        final String slotXml = "<untypedSingleListSlotBean><slot><list><e>a</e></list></slot></untypedSingleListSlotBean>";
        final String wrappedXml = "<untypedSingleListSlotBean><wrappedSlot><list><e>a</e></list></wrappedSlot></untypedSingleListSlotBean>";

        for (final XmlParserImpl parser : Arrays.asList(staxParser, domParser)) {
            final UntypedSingleListSlotBean fromSlot = parser.deserialize(slotXml, UntypedSingleListSlotBean.class);
            assertTrue(fromSlot.getSlot() instanceof List);
            final List<Object> slotList = (List<Object>) fromSlot.getSlot();
            assertEquals(1, slotList.size());
            assertEquals(Arrays.asList("a"), slotList.get(0));
            // Must be mutable (ArrayList), not ImmutableList from N.asList(first).
            slotList.add("mutated");
            assertEquals(2, slotList.size());

            final UntypedSingleListSlotBean fromWrapped = parser.deserialize(wrappedXml, UntypedSingleListSlotBean.class);
            assertTrue(fromWrapped.getWrappedSlot().isPresent());
            assertTrue(fromWrapped.getWrappedSlot().get() instanceof List);
            final List<Object> wrappedList = (List<Object>) fromWrapped.getWrappedSlot().get();
            assertEquals(1, wrappedList.size());
            assertEquals(Arrays.asList("a"), wrappedList.get(0));
            // Must be mutable (ArrayList), not ImmutableList from N.asList(first).
            wrappedList.add("mutated");
            assertEquals(2, wrappedList.size());
        }
    }

    @Test
    public void testDeepNestingDepthLimitWithCircularReferenceSupportedAndCleanup() {
        // Build an acyclic nested list chain deeper than MAX_SERIALIZATION_DEPTH.
        final List<Object> root = new ArrayList<>();
        List<Object> current = root;
        for (int i = 0; i <= XmlParserImpl.MAX_SERIALIZATION_DEPTH + 2; i++) {
            final List<Object> next = new ArrayList<>();
            current.add(next);
            current = next;
        }

        final XmlSerConfig circularCfg = new XmlSerConfig().setCircularReferenceSupported(true);
        final ParsingException ex = assertThrows(ParsingException.class, () -> staxParser.serialize(root, circularCfg));
        assertTrue(ex.getMessage().contains("nesting is too deep"), ex.getMessage());
        assertFalse(ex.getMessage().contains("probably circular"), ex.getMessage());

        // Serialization depth ThreadLocal must be cleaned up after failure so subsequent serializations succeed.
        final String okXml = staxParser.serialize(new TestBean("recovered", 1), circularCfg);
        assertTrue(okXml.contains("recovered"), okXml);
    }

    @Test
    public void testReadByDOMParserBodyReturnsDefaultValueForNonElementNode() throws Exception {
        final Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
        final Node commentNode = doc.createComment("not-an-element");

        assertEquals(Integer.valueOf(0), domParser.deserialize(commentNode, null, int.class));
        assertEquals(Boolean.FALSE, domParser.deserialize(commentNode, null, boolean.class));
        assertNull(domParser.deserialize(commentNode, null, String.class));
        assertNull(domParser.readByDOMParserBody(commentNode, null, null, false, false, false, true, null));
    }

    public static final class Wave3XmlHolder {
        private java.util.Optional<String> optStr;
        private java.util.Optional<Object> optObj;
        private java.util.Optional<Number[]> optNums;
        private java.util.Optional<List<Object[]>> optNestedArr;
        private java.util.Optional<List<Object>> optNestedList;
        private List<Map<String, Integer>> mapList;
        private Map<String, Integer> scores;
        private Map<String, Object> openMap;
        private List<Object> items;
        private Object data;

        public java.util.Optional<String> getOptStr() {
            return optStr;
        }

        public void setOptStr(final java.util.Optional<String> optStr) {
            this.optStr = optStr;
        }

        public java.util.Optional<Object> getOptObj() {
            return optObj;
        }

        public void setOptObj(final java.util.Optional<Object> optObj) {
            this.optObj = optObj;
        }

        public java.util.Optional<Number[]> getOptNums() {
            return optNums;
        }

        public void setOptNums(final java.util.Optional<Number[]> optNums) {
            this.optNums = optNums;
        }

        public java.util.Optional<List<Object[]>> getOptNestedArr() {
            return optNestedArr;
        }

        public void setOptNestedArr(final java.util.Optional<List<Object[]>> optNestedArr) {
            this.optNestedArr = optNestedArr;
        }

        public java.util.Optional<List<Object>> getOptNestedList() {
            return optNestedList;
        }

        public void setOptNestedList(final java.util.Optional<List<Object>> optNestedList) {
            this.optNestedList = optNestedList;
        }

        public List<Map<String, Integer>> getMapList() {
            return mapList;
        }

        public void setMapList(final List<Map<String, Integer>> mapList) {
            this.mapList = mapList;
        }

        public Map<String, Integer> getScores() {
            return scores;
        }

        public void setScores(final Map<String, Integer> scores) {
            this.scores = scores;
        }

        public Map<String, Object> getOpenMap() {
            return openMap;
        }

        public void setOpenMap(final Map<String, Object> openMap) {
            this.openMap = openMap;
        }

        public List<Object> getItems() {
            return items;
        }

        public void setItems(final List<Object> items) {
            this.items = items;
        }

        public Object getData() {
            return data;
        }

        public void setData(final Object data) {
            this.data = data;
        }
    }

    @Test
    public void testWave3XmlOptionalWhitespaceAndAdoptedTextConversion() {
        final String xml = "<wave3XmlHolder><optStr type=\"String\">  hello  </optStr></wave3XmlHolder>";
        assertEquals(java.util.Optional.of("  hello  "), staxParser.deserialize(xml, Wave3XmlHolder.class).getOptStr());
        assertEquals(java.util.Optional.of("  hello  "), domParser.deserialize(xml, Wave3XmlHolder.class).getOptStr());

        final String abstractNumXml = "<wave3XmlHolder><optObj type=\"Number\">123</optObj></wave3XmlHolder>";
        assertThrows(ParsingException.class, () -> staxParser.deserialize(abstractNumXml, Wave3XmlHolder.class));
        assertThrows(ParsingException.class, () -> domParser.deserialize(abstractNumXml, Wave3XmlHolder.class));
    }

    @Test
    public void testWave3XmlMapListAndSetValueTypeParity() {
        final String mapListXml = "<wave3XmlHolder><mapList><map><a>1</a></map></mapList></wave3XmlHolder>";
        final XmlDeserConfig longMapValCfg = XmlDeserConfig.create().setMapValueType(Long.class);
        assertEquals(Integer.valueOf(1), staxParser.deserialize(mapListXml, longMapValCfg, Wave3XmlHolder.class).getMapList().get(0).get("a"));
        assertEquals(Integer.valueOf(1), domParser.deserialize(mapListXml, longMapValCfg, Wave3XmlHolder.class).getMapList().get(0).get("a"));

        final String scoresXml = "<wave3XmlHolder><scores><map><a>10</a></map></scores></wave3XmlHolder>";
        final XmlDeserConfig overrideCfg = XmlDeserConfig.create().setValueType("scores", Type.of("Map<String, Long>"));
        assertEquals(Long.valueOf(10L), staxParser.deserialize(scoresXml, overrideCfg, Wave3XmlHolder.class).getScores().get("a"));
        assertEquals(Long.valueOf(10L), domParser.deserialize(scoresXml, overrideCfg, Wave3XmlHolder.class).getScores().get("a"));
    }

    @Test
    public void testWave3XmlOptionalNestedContainersAndContainerElementType() {
        final String nestedArrXml = "<wave3XmlHolder><optNestedArr><array><e>1</e><e>2</e></array></optNestedArr></wave3XmlHolder>";
        final XmlDeserConfig longEleCfg = XmlDeserConfig.create().setElementType(Long.class);
        for (final XmlParserImpl p : new XmlParserImpl[] { staxParser, domParser }) {
            final Wave3XmlHolder h = p.deserialize(nestedArrXml, longEleCfg, Wave3XmlHolder.class);
            assertTrue(h.getOptNestedArr().isPresent());
            assertArrayEquals(new Object[] { 1L, 2L }, h.getOptNestedArr().get().get(0));
        }

        final String nestedListXml = "<wave3XmlHolder><optNestedList><list><e>1</e><e>2</e></list></optNestedList></wave3XmlHolder>";
        final XmlDeserConfig listEleCfg = XmlDeserConfig.create().setElementType(Type.of("List<Object>"));
        for (final XmlParserImpl p : new XmlParserImpl[] { staxParser, domParser }) {
            final Wave3XmlHolder h = p.deserialize(nestedListXml, listEleCfg, Wave3XmlHolder.class);
            assertTrue(h.getOptNestedList().isPresent());
            assertEquals(List.of(List.of("1", "2")), h.getOptNestedList().get());
        }

        final String domBeanListXml = "<wave3XmlHolder><items><list>[1, 2]</list></items></wave3XmlHolder>";
        assertEquals(List.of(List.of(1, 2)), domParser.deserialize(domBeanListXml, listEleCfg, Wave3XmlHolder.class).getItems());

        final String domRootListXml = "<list type=\"ArrayList\"><list type=\"ArrayList\">[1, 2]</list></list>";
        assertEquals(List.of(List.of(1, 2)), domParser.deserialize(domRootListXml, listEleCfg, List.class));
    }

    @Test
    public void testWave3XmlCircularCollectionAndObjectPropertyTupleValidation() {
        final List<Object> cyclicList = new ArrayList<>();
        cyclicList.add("x");
        cyclicList.add(cyclicList);
        final Wave3XmlHolder h = new Wave3XmlHolder();
        h.setItems(cyclicList);

        final XmlSerConfig circCfg = XmlSerConfig.create().setCircularReferenceSupported(true);
        final String xml = staxParser.serialize(h, circCfg);
        assertEquals(1, xml.split("<e>x</e>", -1).length - 1, xml);

        final Wave3XmlHolder tupleHolder = new Wave3XmlHolder();
        tupleHolder.setData(com.landawn.abacus.util.Pair.of("a,b", "c,d"));
        final String tupleXml = staxParser.serialize(tupleHolder);
        assertTrue(tupleXml.contains("&quot;a,b&quot;"), tupleXml);
        assertEquals(com.landawn.abacus.util.Pair.of("a,b", "c,d"),
                com.landawn.abacus.type.Type.of("Pair<String, String>").valueOf(staxParser.deserialize(tupleXml, Wave3XmlHolder.class).getData().toString()));

        final Wave3XmlHolder ctrlTupleHolder = new Wave3XmlHolder();
        ctrlTupleHolder.setData(com.landawn.abacus.util.Pair.of("a\u0001b", "ok"));
        final String ctrlTupleXml = staxParser.serialize(ctrlTupleHolder);
        assertEquals(com.landawn.abacus.util.Pair.of("a\u0001b", "ok"), com.landawn.abacus.type.Type.of("Pair<String, String>")
                .valueOf(staxParser.deserialize(ctrlTupleXml, Wave3XmlHolder.class).getData().toString()));

        final Wave3XmlHolder illegalTupleHolder = new Wave3XmlHolder();
        illegalTupleHolder.setData(com.landawn.abacus.util.Pair.of(com.landawn.abacus.util.u.Nullable.of(null), "ok"));
        assertThrows(ParsingException.class, () -> staxParser.serialize(illegalTupleHolder));
    }

    @Test
    public void testWave3XmlOpenArraySetElementTypeAndNestedOptionals() {
        final String openArrXml = "<array type=\"Integer[]\"><e>1</e><e>2</e></array>";
        final XmlDeserConfig longEleCfg = XmlDeserConfig.create().setElementType(Long.class);
        assertArrayEquals(new Object[] { 1L, 2L }, staxParser.deserialize(openArrXml, longEleCfg, Object[].class));
        assertArrayEquals(new Object[] { 1L, 2L }, domParser.deserialize(openArrXml, longEleCfg, Object[].class));

        final Map<String, Object> nestedOptMap = new LinkedHashMap<>();
        nestedOptMap.put("k", java.util.Optional.of(com.landawn.abacus.util.u.Nullable.of("v")));
        nestedOptMap.put("e", java.util.Optional.of(java.util.Optional.empty()));
        final String nestedOptXml = staxParser.serialize(nestedOptMap, XmlSerConfig.create().setWriteTypeInfo(true));
        for (final XmlParserImpl p : new XmlParserImpl[] { staxParser, domParser }) {
            @SuppressWarnings("unchecked")
            final Map<String, Object> restored = p.deserialize(nestedOptXml, Map.class);
            assertEquals("v", restored.get("k"));
            assertNull(restored.get("e"));
        }
    }

    @Test
    public void testWave3DomOptionalNoRecursionNoDoubleWrapAndNumberArrayRefinement() {
        // Must not StackOverflowError on type="Optional" / type="JdkOptional" with child elements.
        @SuppressWarnings("unchecked")
        final Map<String, Object> m = domParser.deserialize("<map><k type=\"Optional\"><a/></k><j type=\"JdkOptional\"><a/></j></map>", Map.class);
        assertTrue(m.get("k") instanceof com.landawn.abacus.util.u.Optional);
        assertTrue(m.get("j") instanceof java.util.Optional);

        // Must not double-wrap List<Optional<Object>> with type="Optional<String>".
        final List<java.util.Optional<Object>> list = domParser.deserialize(
                "<list type=\"ArrayList\"><item type=\"Optional&lt;String&gt;\">hello</item></list>",
                new com.landawn.abacus.util.TypeReference<List<java.util.Optional<Object>>>() {
                }.type());
        assertEquals(List.of(java.util.Optional.of("hello")), list);

        // Must preserve SlotSchema.refined() (Long[]) on Optional<Number[]> when ignoreTypeInfo=true.
        final Wave3XmlHolder numsHolder = domParser
                .deserialize("<wave3XmlHolder><optNums type=\"Long[]\"><e>1</e><null isNull=\"true\"/></optNums></wave3XmlHolder>", Wave3XmlHolder.class);
        assertTrue(numsHolder.getOptNums().isPresent());
        assertArrayEquals(new Number[] { 1L, null }, numsHolder.getOptNums().get());
    }

    @Test
    public void testWave3DomNestingDepthOpenObjectRootAndScalarUntypedChildren() throws Exception {
        // Build an in-memory 1100-deep DOM tree (the guard allows MAX_SERIALIZATION_DEPTH = 256 levels) to bypass JAXP's depth cap and
        // test readByDOMParser's guard directly.
        final Document deepDoc = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
        org.w3c.dom.Element root = deepDoc.createElement("list");
        deepDoc.appendChild(root);
        org.w3c.dom.Element cur = root;
        for (int i = 0; i < 1100; i++) {
            final org.w3c.dom.Element child = deepDoc.createElement("list");
            cur.appendChild(child);
            cur = child;
        }
        final ParsingException ex = assertThrows(ParsingException.class, () -> domParser.deserialize(deepDoc.getDocumentElement(), List.class));
        assertTrue(ex.getMessage().contains("nesting depth"), ex.getMessage());

        // DOM open Object root adopts bean type attribute matching StAX.
        final String beanXml = staxParser.serialize(new TestBean("rex", 3), XmlSerConfig.create().setWriteTypeInfo(true));
        final Object domObj = domParser.deserialize(beanXml, Object.class);
        assertTrue(domObj instanceof TestBean, String.valueOf(domObj));

        // DOM compact JSON map inside open Map<String, Object> preserves metadata-refined Long value type.
        final String compactMapXml = "<wave3XmlHolder type=\"" + Wave3XmlHolder.class.getName()
                + "\"><openMap><map type=\"HashMap&lt;String, Long&gt;\">{\"a\": 1}</map></openMap></wave3XmlHolder>";
        assertEquals(Long.valueOf(1L), domParser.deserialize(compactMapXml, Wave3XmlHolder.class).getOpenMap().get("a"));

        // <e type="Integer"> inside open Object slot honors scalar type attribute on both StAX and DOM.
        final String scalarUntypedXml = "<wave3XmlHolder><data><e type=\"Integer\">42</e><e type=\"Boolean\">true</e></data></wave3XmlHolder>";
        assertEquals(List.of(42, true), staxParser.deserialize(scalarUntypedXml, Wave3XmlHolder.class).getData());
        assertEquals(List.of(42, true), domParser.deserialize(scalarUntypedXml, Wave3XmlHolder.class).getData());

        // MapEntity inside List<Object> keeps MapEntity type and entity name on both StAX and DOM.
        final com.landawn.abacus.util.MapEntity user = new com.landawn.abacus.util.MapEntity("user").set("name", "Alice");
        final String meListXml = staxParser.serialize(List.of(user), XmlSerConfig.create().setWriteTypeInfo(true));
        for (final XmlParserImpl p : new XmlParserImpl[] { staxParser, domParser }) {
            final List<?> restored = p.deserialize(meListXml, List.class);
            assertTrue(restored.get(0) instanceof com.landawn.abacus.util.MapEntity);
            assertEquals("user", ((com.landawn.abacus.util.MapEntity) restored.get(0)).entityName());
        }
    }

    public static class UntypedAbstractComponentBean {
        private Number[] nums;
        private List<Number> numList;

        public Number[] getNums() {
            return nums;
        }

        public void setNums(final Number[] nums) {
            this.nums = nums;
        }

        public List<Number> getNumList() {
            return numList;
        }

        public void setNumList(final List<Number> numList) {
            this.numList = numList;
        }
    }

    @Test
    public void testAbstractComponentRefinementUnderIgnoreTypeInfoAndIoContracts() {
        final String childFormXml = "<untypedAbstractComponentBean><nums type=\"Long[]\"><e>1</e><e>2</e></nums>"
                + "<numList type=\"ArrayList&lt;Long&gt;\"><e>3</e></numList></untypedAbstractComponentBean>";
        final String compactFormXml = "<untypedAbstractComponentBean><nums type=\"Long[]\">[1, 2]</nums>"
                + "<numList type=\"ArrayList&lt;Long&gt;\">[3]</numList></untypedAbstractComponentBean>";
        final Map<String, Type<?>> nodeTypes = Map.of("testBean", Type.of(TestBean.class));

        for (final XmlParserImpl p : new XmlParserImpl[] { staxParser, domParser }) {
            final UntypedAbstractComponentBean fromChild = p.deserialize(childFormXml, UntypedAbstractComponentBean.class);
            assertArrayEquals(new Number[] { 1L, 2L }, fromChild.getNums());
            assertEquals(List.<Number> of(3L), fromChild.getNumList());

            final UntypedAbstractComponentBean fromCompact = p.deserialize(compactFormXml, UntypedAbstractComponentBean.class);
            assertArrayEquals(new Number[] { 1L, 2L }, fromCompact.getNums());
            assertEquals(List.<Number> of(3L), fromCompact.getNumList());

            assertThrows(IllegalArgumentException.class, () -> p.deserialize((java.io.Reader) null, null, nodeTypes));
            assertThrows(IllegalArgumentException.class, () -> p.deserialize((java.io.InputStream) null, null, nodeTypes));

            final java.io.Reader failingReader = new java.io.Reader() {
                private boolean headerSent;
                private final char[] prefix = ("<testBean><name>" + "a".repeat(9000)).toCharArray();
                private int pos;

                @Override
                public int read(final char[] cbuf, final int off, final int len) throws IOException {
                    if (!headerSent) {
                        final int n = Math.min(len, prefix.length - pos);
                        System.arraycopy(prefix, pos, cbuf, off, n);
                        pos += n;
                        if (pos == prefix.length) {
                            headerSent = true;
                        }
                        return n;
                    }
                    throw new IOException("mid-stream failure");
                }

                @Override
                public void close() {
                }
            };
            assertThrows(com.landawn.abacus.exception.UncheckedIOException.class, () -> p.deserialize(failingReader, TestBean.class));
        }

        final Writer failingWriter = new Writer() {
            @Override
            public void write(final char[] cbuf, final int off, final int len) throws IOException {
                throw new IOException("writer closed");
            }

            @Override
            public void flush() throws IOException {
                throw new IOException("writer closed");
            }

            @Override
            public void close() {
            }
        };
        final ParsingException primary = assertThrows(ParsingException.class,
                () -> staxParser.serialize(Map.of("ok", "1", "bad", "\u0000"), null, failingWriter));
        assertEquals(1, primary.getSuppressed().length);
        Assertions.assertInstanceOf(com.landawn.abacus.exception.UncheckedIOException.class, primary.getSuppressed()[0]);
    }

    public static class MapValueAbstractComponentBean {
        private Map<String, List<Number>> mapNums;

        public Map<String, List<Number>> getMapNums() {
            return mapNums;
        }

        public void setMapNums(final Map<String, List<Number>> mapNums) {
            this.mapNums = mapNums;
        }
    }

    @Test
    public void testMapValueAbstractComponentAndStreamFileFailureContracts() throws IOException {
        // A Map<String, List<Number>> slot honours a compatible type attribute even though the untyped root ignores type
        // information, on DOM as on StAX (DOM used to read the value list as Integers).
        final String mapXml = "<mapValueAbstractComponentBean><mapNums type=\"HashMap&lt;String, ArrayList&lt;Long&gt;&gt;\">{\"a\": [1]}"
                + "</mapNums></mapValueAbstractComponentBean>";
        final Map<String, Type<?>> nodeTypes = Map.of("testBean", Type.of(TestBean.class));
        final byte[] malformedUtf8 = concat("<testBean><name>".getBytes(java.nio.charset.StandardCharsets.UTF_8), new byte[] { (byte) 0xC3, (byte) 0x28 },
                "</name></testBean>".getBytes(java.nio.charset.StandardCharsets.UTF_8));

        for (final XmlParserImpl p : new XmlParserImpl[] { staxParser, domParser }) {
            assertEquals(List.<Number> of(1L), p.deserialize(mapXml, MapValueAbstractComponentBean.class).getMapNums().get("a"));

            // An I/O failure in the middle of an InputStream surfaces as UncheckedIOException, not ParsingException.
            final java.io.InputStream failingStream = new java.io.InputStream() {
                private final byte[] prefix = ("<testBean><name>" + "a".repeat(9000)).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                private int pos;

                @Override
                public int read() throws IOException {
                    if (pos < prefix.length) {
                        return prefix[pos++] & 0xFF;
                    }

                    throw new IOException("mid-stream failure");
                }
            };
            assertThrows(com.landawn.abacus.exception.UncheckedIOException.class, () -> p.deserialize(failingStream, TestBean.class));

            // Malformed bytes are a parsing failure, not an I/O failure.
            assertThrows(ParsingException.class, () -> p.deserialize(new java.io.ByteArrayInputStream(malformedUtf8), TestBean.class));

            assertThrows(IllegalArgumentException.class, () -> p.deserialize(tempDir.toFile(), null, nodeTypes));
        }

        // A write failure on an OutputStream target: the primary failure propagates and the flush failure is suppressed.
        final java.io.OutputStream failingOut = new java.io.OutputStream() {
            @Override
            public void write(final int b) throws IOException {
                throw new IOException("stream closed");
            }
        };
        final ParsingException primary = assertThrows(ParsingException.class, () -> staxParser.serialize(Map.of("ok", "1", "bad", "\u0000"), null, failingOut));
        assertEquals(1, primary.getSuppressed().length);
        Assertions.assertInstanceOf(com.landawn.abacus.exception.UncheckedIOException.class, primary.getSuppressed()[0]);
    }

    private static byte[] concat(final byte[]... parts) {
        final java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();

        for (final byte[] part : parts) {
            out.writeBytes(part);
        }

        return out.toByteArray();
    }

    public static class MapKeyAbstractComponentBean {
        private Map<Number, String> keyed;

        public Map<Number, String> getKeyed() {
            return keyed;
        }

        public void setKeyed(final Map<Number, String> keyed) {
            this.keyed = keyed;
        }
    }

    public static class ListKeyAbstractComponentBean {
        private Map<List<Number>, String> keyed;

        public Map<List<Number>, String> getKeyed() {
            return keyed;
        }

        public void setKeyed(final Map<List<Number>, String> keyed) {
            this.keyed = keyed;
        }
    }

    @Test
    public void testNestedMapKeyAbstractComponentHonoursTypeAttributeOnEveryReader() {
        // Map<List<Number>, String>: the key's own component is abstract, so DOM reads [1] as a List<Long> too (it used to
        // read a List<Integer>, and map.get(List.of(1L)) missed).
        final String xml = "<listKeyAbstractComponentBean><keyed type=\"HashMap&lt;List&lt;Long&gt;, String&gt;\">{\"[1]\": \"a\"}</keyed>"
                + "</listKeyAbstractComponentBean>";

        for (final XmlParserImpl p : new XmlParserImpl[] { staxParser, domParser }) {
            final Map<List<Number>, String> keyed = p.deserialize(xml, ListKeyAbstractComponentBean.class).getKeyed();
            assertEquals("a", keyed.get(List.of(1L)));
            Assertions.assertInstanceOf(Long.class, keyed.keySet().iterator().next().get(0));
        }
    }

    @Test
    public void testMapKeyAbstractComponentHonoursTypeAttributeOnEveryReader() {
        // An abstract map key (Number) is read from text too, so with type information otherwise ignored (untyped root) a
        // compatible type attribute is honoured by DOM as by StAX (DOM used to read the key as an Integer).
        final String xml = "<mapKeyAbstractComponentBean><keyed type=\"HashMap&lt;Long, String&gt;\">{\"1\": \"a\"}</keyed>" + "</mapKeyAbstractComponentBean>";

        for (final XmlParserImpl p : new XmlParserImpl[] { staxParser, domParser }) {
            final Map<Number, String> keyed = p.deserialize(xml, MapKeyAbstractComponentBean.class).getKeyed();
            assertEquals(Map.<Number, String> of(1L, "a"), keyed);
            Assertions.assertInstanceOf(Long.class, keyed.keySet().iterator().next());
        }
    }

    @Test
    public void testMalformedUtf8AnywhereBeforeOrInsideTheRootIsAParsingFailureOnEveryReader() {
        // In the XML declaration, the prolog, the root start tag or the content: always ParsingException, never an
        // UncheckedIOException (already so in r162; pinned for all readers).
        final byte[][] docs = malformedUtf8Placements("X<testBean/>", "<?xml version=\"1.0X\" encoding=\"UTF-8\"?><testBean/>",
                "<?xml version=\"1.0\" encoding=\"UTF-8X\"?><testBean/>", "<?xml version=\"1.0\" encoding=\"UTF-8\"?><!-- X --><testBean/>",
                "<testBean name=\"X\"/>", "<testXBean/>", "<testBean><name>X</name></testBean>");

        for (final XmlParserImpl p : new XmlParserImpl[] { staxParser, domParser }) {
            for (final byte[] doc : docs) {
                assertThrows(ParsingException.class, () -> p.deserialize(new java.io.ByteArrayInputStream(doc), TestBean.class),
                        new String(doc, java.nio.charset.StandardCharsets.ISO_8859_1));
            }
        }
    }

    /** Each template with its 'X' replaced by the malformed UTF-8 pair C3 28. */
    private static byte[][] malformedUtf8Placements(final String... templates) {
        final byte[][] result = new byte[templates.length][];

        for (int t = 0; t < templates.length; t++) {
            final byte[] tmpl = templates[t].getBytes(java.nio.charset.StandardCharsets.UTF_8);
            final java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();

            for (final byte b : tmpl) {
                if (b == 'X') {
                    out.write(0xC3);
                    out.write(0x28);
                } else {
                    out.write(b);
                }
            }

            result[t] = out.toByteArray();
        }

        return result;
    }

    public static class CircularOptionalNode {
        public String label;
        public java.util.Optional<CircularOptionalNode> self = java.util.Optional.empty();
        public Object anySelf;
    }

    public static class AllowlistBuiltInWrappersBean {
        public Map<String, com.landawn.abacus.util.u.Nullable<String>> nullableMap;
        public Map<String, com.landawn.abacus.util.u.OptionalBoolean> optBoolMap;
        public Map<String, com.landawn.abacus.util.u.OptionalChar> optCharMap;
        public Map<String, com.landawn.abacus.util.u.OptionalByte> optByteMap;
        public Map<String, com.landawn.abacus.util.u.OptionalShort> optShortMap;
        public Map<String, com.landawn.abacus.util.u.OptionalFloat> optFloatMap;
        public List<com.landawn.abacus.util.Holder<String>> holders;
    }

    @Test
    public void testCircularOptionalPropertyAllowlistBuiltInWrappersAndNewPropInstance() {
        // S09-01: Circular Optional<Bean> and undeclared Optional<Bean> in Object property emit isNull="true" instead of recursing/duplicating.
        final CircularOptionalNode node = new CircularOptionalNode();
        node.label = "root";
        node.self = java.util.Optional.of(node);
        node.anySelf = java.util.Optional.of(node);

        for (final XmlParserImpl p : new XmlParserImpl[] { staxParser, domParser }) {
            final String xml = p.serialize(node, XmlSerConfig.create().setCircularReferenceSupported(true));
            final CircularOptionalNode restored = p.deserialize(xml, CircularOptionalNode.class);
            assertEquals("root", restored.label);
            assertTrue(restored.self.isEmpty(), xml);
            assertNull(restored.anySelf, xml);
        }

        // S09-02: Allowlist-configured XML parser round-trips Nullable, OptionalBoolean..OptionalFloat, and Holder type attributes.
        final XmlParser restricted = ParserFactory.createXmlParser(null, null, Set.of(AllowlistBuiltInWrappersBean.class));
        final AllowlistBuiltInWrappersBean wBean = new AllowlistBuiltInWrappersBean();
        wBean.nullableMap = Map.of("a", com.landawn.abacus.util.u.Nullable.of("x"));
        wBean.optBoolMap = Map.of("b", com.landawn.abacus.util.u.OptionalBoolean.of(true));
        wBean.optCharMap = Map.of("c", com.landawn.abacus.util.u.OptionalChar.of('Q'));
        wBean.optByteMap = Map.of("d", com.landawn.abacus.util.u.OptionalByte.of((byte) 7));
        wBean.optShortMap = Map.of("e", com.landawn.abacus.util.u.OptionalShort.of((short) 8));
        wBean.optFloatMap = Map.of("f", com.landawn.abacus.util.u.OptionalFloat.of(1.5f));
        wBean.holders = List.of(com.landawn.abacus.util.Holder.of("held"));

        final String typedXml = restricted.serialize(wBean, XmlSerConfig.create().setWriteTypeInfo(true));
        final AllowlistBuiltInWrappersBean wRestored = restricted.deserialize(typedXml, AllowlistBuiltInWrappersBean.class);
        assertEquals(com.landawn.abacus.util.u.Nullable.of("x"), wRestored.nullableMap.get("a"));
        assertEquals(com.landawn.abacus.util.u.OptionalBoolean.of(true), wRestored.optBoolMap.get("b"));
        assertEquals("held", wRestored.holders.get(0).value());

        // S09-04: newPropInstance checks and prefers approved subtype attribute and rejects disallowed type attribute even for concrete propClass.
        final org.xml.sax.helpers.AttributesImpl linkedAttrs = new org.xml.sax.helpers.AttributesImpl();
        linkedAttrs.addAttribute("", "type", "type", "CDATA", "LinkedHashMap");
        Assertions.assertInstanceOf(java.util.LinkedHashMap.class, staxParser.newPropInstance(java.util.HashMap.class, linkedAttrs));

        final org.xml.sax.helpers.AttributesImpl badAttrs = new org.xml.sax.helpers.AttributesImpl();
        badAttrs.addAttribute("", "type", "type", "CDATA", "com.untrusted.NotApproved");
        assertThrows(ParsingException.class, () -> ((XmlParserImpl) restricted).newPropInstance(java.util.ArrayList.class, badAttrs));
    }
}
