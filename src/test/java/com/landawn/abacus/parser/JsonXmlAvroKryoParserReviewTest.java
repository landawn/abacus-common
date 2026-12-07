package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.StringWriter;
import java.io.Writer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

import org.apache.avro.Schema;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.esotericsoftware.kryo.Kryo;
import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.Dataset;
import com.landawn.abacus.util.EntityId;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.ImmutableBiMap;
import com.landawn.abacus.util.ImmutableCollection;
import com.landawn.abacus.util.ImmutableList;
import com.landawn.abacus.util.MapEntity;
import com.landawn.abacus.util.Seid;
import com.landawn.abacus.util.Sheet;
import com.landawn.abacus.util.stream.Stream;

import jakarta.xml.bind.annotation.XmlElement;
import jakarta.xml.bind.annotation.XmlRootElement;

@Tag("unit")
class JsonXmlAvroKryoParserReviewTest extends TestBase {

    @TempDir
    Path tempDir;

    public static class OptionalCycleNode {
        private String id;
        private Optional<OptionalCycleNode> next = Optional.empty();
        private Holder<Object> ref;

        public OptionalCycleNode() {
        }

        public OptionalCycleNode(final String id) {
            this.id = id;
        }

        public String getId() {
            return id;
        }

        public void setId(final String id) {
            this.id = id;
        }

        public Optional<OptionalCycleNode> getNext() {
            return next;
        }

        public void setNext(final Optional<OptionalCycleNode> next) {
            this.next = next;
        }

        public Holder<Object> getRef() {
            return ref;
        }

        public void setRef(final Holder<Object> ref) {
            this.ref = ref;
        }
    }

    public static class GenericPairBean<A, B> {
        private A first;
        private B second;
        private MapEntity details;

        public A getFirst() {
            return first;
        }

        public void setFirst(final A first) {
            this.first = first;
        }

        public B getSecond() {
            return second;
        }

        public void setSecond(final B second) {
            this.second = second;
        }

        public MapEntity getDetails() {
            return details;
        }

        public void setDetails(final MapEntity details) {
            this.details = details;
        }
    }

    public static class AllowedOwner<T> {
        public static class SecretNested {
            private String token;

            public String getToken() {
                return token;
            }

            public void setToken(final String token) {
                this.token = token;
            }
        }
    }

    @XmlRootElement(name = "alpha")
    public static class JaxbAlpha {
        private String value;

        @XmlElement
        public String getValue() {
            return value;
        }

        public void setValue(final String value) {
            this.value = value;
        }
    }

    @XmlRootElement(name = "beta")
    public static class JaxbBeta {
        private String value;

        @XmlElement
        public String getValue() {
            return value;
        }

        public void setValue(final String value) {
            this.value = value;
        }
    }

    public static class ObjectSlotBean {
        private Object payload;
        private Object failing;

        public Object getPayload() {
            return payload;
        }

        public void setPayload(final Object payload) {
            this.payload = payload;
        }

        public Object getFailing() {
            return failing;
        }

        public void setFailing(final Object failing) {
            this.failing = failing;
        }
    }

    public static class EmptyUnsupportedBean {
    }

    public interface Pet {
        String getName();
    }

    public static class Cat implements Pet {
        private String name;

        @Override
        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }
    }

    public static class UnrelatedTruck {
        private String model;

        public String getModel() {
            return model;
        }

        public void setModel(final String model) {
            this.model = model;
        }
    }

    @Test
    void jsonStreamRejectsMalformedDelimitersAndPreservesTrailingComma() {
        final JsonParser jp = ParserFactory.createJsonParser();
        for (final String bad : List.of("[:\"a\":1}]", "[}\"a\":1}]", "[[\"a\":1}]", "[{1,2]]")) {
            assertThrows(ParsingException.class, () -> {
                try (Stream<Map> s = jp.stream(bad, Type.of(Map.class))) {
                    s.toList();
                }
            }, bad);
        }

        try (Stream<Map> s = jp.stream("[{\"a\":1}, ]", Type.of(Map.class))) {
            final List<Map> items = s.toList();
            assertEquals(2, items.size());
            assertEquals(1, items.get(0).get("a"));
            assertNull(items.get(1));
        }

        assertThrows(IllegalArgumentException.class, () -> jp.stream(tempDir.toFile(), Type.of(String.class)));
    }

    @Test
    void jsonCircularReferencesThroughOptionalAndHolderAndUnbracketedRootNestedOptional() {
        final JsonParser jp = ParserFactory.createJsonParser();
        final OptionalCycleNode node = new OptionalCycleNode("n1");
        node.setNext(Optional.of(node));
        node.setRef(Holder.of(node));

        assertThrows(ParsingException.class, () -> jp.serialize(node));
        final String cyclicJson = jp.serialize(node, JsonSerConfig.create().setCircularReferenceSupported(true));
        assertTrue(cyclicJson.contains("\"n1\""), cyclicJson);

        final OptionalCycleNode parent = new OptionalCycleNode("parent");
        parent.setNext(Optional.of(new OptionalCycleNode("child")));
        final String unbracketed = jp.serialize(parent, JsonSerConfig.create().setBracketRootValue(false));
        assertFalse(unbracketed.startsWith("{"));
        assertTrue(unbracketed.contains("\"next\": {\"id\": \"child\""), unbracketed);
    }

    @Test
    void jsonMapWithNonStringKeysToMapEntityAndEntityIdAndMultiParamBeanIsolation() {
        final JsonParser jp = ParserFactory.createJsonParser();

        final Map<Integer, MapEntity> entityMap = new LinkedHashMap<>();
        final MapEntity me = new MapEntity("User");
        me.set("age", 30);
        entityMap.put(7, me);
        final String meJson = jp.serialize(entityMap);
        final Map<Integer, MapEntity> restoredEntities = jp.deserialize(meJson, Type.ofMap(Integer.class, MapEntity.class));
        assertEquals(Integer.valueOf(30), restoredEntities.get(7).get("age"));

        final Map<Integer, EntityId> idMap = new LinkedHashMap<>();
        idMap.put(9, Seid.of("User.id", 101));
        final String idJson = jp.serialize(idMap);
        final Map<Integer, EntityId> restoredIds = jp.deserialize(idJson, Type.ofMap(Integer.class, EntityId.class));
        assertEquals(101, (Integer) restoredIds.get(9).get("id"));

        final GenericPairBean<Integer, Boolean> bean = jp.deserialize("{\"first\": 12, \"second\": true, \"details\": {\"User\": {\"note\": \"hello\"}}}",
                Type.of("com.landawn.abacus.parser.JsonXmlAvroKryoParserReviewTest$GenericPairBean<Integer, Boolean>"));
        assertEquals(12, bean.getFirst());
        assertEquals(Boolean.TRUE, bean.getSecond());
        assertEquals("hello", bean.getDetails().get("note"));
    }

    @SuppressWarnings("rawtypes")
    @Test
    void jsonEmptyInputMapAndCollectionTargetsParseIntoAndFrozenNullInDatasetAndSheet() {
        final JsonParser jp = ParserFactory.createJsonParser();
        assertInstanceOf(ImmutableBiMap.class, jp.deserialize("", ImmutableBiMap.class));
        assertInstanceOf(ImmutableList.class, jp.deserialize("", ImmutableCollection.class));
        assertInstanceOf(TreeMap.class, jp.deserialize("", JsonDeserConfig.create().setMapInstanceType(TreeMap.class), Map.class));

        final List<String> syncList = Collections.synchronizedList(new ArrayList<>());
        jp.parseInto("   ", null, syncList);
        assertTrue(syncList.isEmpty());

        assertThrows(ParsingException.class, () -> jp.parseInto("[\"abc\"]", null, new Cloneable[1]));

        final Dataset ds = jp.deserialize("{\"columnNames\":[\"c1\"],\"columns\":{\"c1\":[\"v1\"]},\"isFrozen\":null}", Dataset.class);
        assertEquals(1, ds.size());
        assertFalse(ds.isFrozen());

        final Sheet sheet = jp.deserialize("{\"rowKeySet\":[\"r1\"],\"columnKeySet\":[\"c1\"],\"columns\":{\"c1\":[\"x\"]},\"isFrozen\":null}", Sheet.class);
        assertEquals("x", sheet.get("r1", "c1"));
        assertFalse(sheet.isFrozen());
    }

    @Test
    void abstractXmlParserRejectsParameterizedOwnerConstructorArgsAndDeepArraysAndJaxbChecksRootType() {
        final XmlParser restricted = new XmlParserImpl(XmlParserType.StAX, null, null, Set.of(AllowedOwner.class));
        assertThrows(ParsingException.class, () -> restricted.deserialize(
                "<list><e type='" + AllowedOwner.class.getCanonicalName() + "&lt;String&gt;.SecretNested'><token>x</token></e></list>", List.class));

        final XmlParser open = new XmlParserImpl(XmlParserType.StAX);
        assertThrows(ParsingException.class, () -> open.deserialize("<list><e type='Password(MD5)'>secret</e></list>", List.class));
        assertThrows(ParsingException.class, () -> open.deserialize("<list><e type='String" + "[]".repeat(100) + "'>[]</e></list>", List.class));

        final JaxbParser jaxb = new JaxbParser();
        final JaxbBeta beta = new JaxbBeta();
        beta.setValue("wrongRoot");
        final String betaXml = jaxb.serialize(beta, (XmlSerConfig) null);
        // Bind both classes in JAXBContext by warming JaxbBeta, then unmarshalling betaXml as JaxbAlpha or via multi-class context
        assertThrows(ParsingException.class, () -> jaxb.deserialize(betaXml, null, JaxbAlpha.class));
    }

    @Test
    void abacusXmlParserHandlesOptionalInObjectSlotAtomicSerializeFailureMapIgnoreTypeInfoAndInterfaceElements() {
        for (final XmlParserType type : XmlParserType.values()) {
            final AbacusXmlParserImpl parser = new AbacusXmlParserImpl(type);

            final ObjectSlotBean emptyOptBean = new ObjectSlotBean();
            emptyOptBean.setPayload(Optional.empty());
            final String xmlDefault = parser.serialize(emptyOptBean, new XmlSerConfig().setExclusion(Exclusion.NULL));
            assertFalse(xmlDefault.contains("payload"), xmlDefault);

            final String xmlNone = parser.serialize(emptyOptBean, new XmlSerConfig().setExclusion(Exclusion.NONE));
            assertTrue(xmlNone.contains("isNull=\"true\""), xmlNone);

            final Map<?, ?> mapFromXml = parser.deserialize(
                    "<map><entry><key>k</key><value><unknownNode type='Integer'><v>1</v></unknownNode></value></entry></map>", new XmlDeserConfig(), Map.class);
            assertInstanceOf(Map.class, mapFromXml.get("k"));
        }

        final AbacusXmlParserImpl stax = new AbacusXmlParserImpl(XmlParserType.StAX);
        final ObjectSlotBean failingBean = new ObjectSlotBean();
        failingBean.setPayload("initialData".repeat(1000));
        failingBean.setFailing(new EmptyUnsupportedBean());

        final StringWriter writer = new StringWriter();
        assertThrows(ParsingException.class, () -> stax.serialize(failingBean, new XmlSerConfig().setFailOnEmptyBean(true), writer));

        final ByteArrayOutputStream baos = new ByteArrayOutputStream();
        assertThrows(ParsingException.class, () -> stax.serialize(failingBean, new XmlSerConfig().setFailOnEmptyBean(true), baos));

        final XmlParser restrictedAbacus = new AbacusXmlParserImpl(XmlParserType.StAX, null, null);
        assertThrows(ParsingException.class,
                () -> restrictedAbacus.deserialize(
                        "<list><bean name='" + UnrelatedTruck.class.getCanonicalName() + "'><property name='model'>T1</property></bean></list>",
                        Type.ofList(Pet.class)));
    }

    @Test
    void xmlParserImplHandlesPrefixedDomRootTargetTypePreservationOptionalListAndInvalidScalarMapChild() {
        final XmlParser dom = new XmlParserImpl(XmlParserType.DOM);
        final XmlParser stax = new XmlParserImpl(XmlParserType.StAX);
        final String prefixed = "<p:valueBean xmlns:p='urn:demo'><p:value>hello</p:value></p:valueBean>";
        assertEquals("hello", dom.deserialize(prefixed, XmlParserReview20261011Test.ValueBean.class).getValue());
        assertEquals("hello", stax.deserialize(prefixed, XmlParserReview20261011Test.ValueBean.class).getValue());

        final XmlDeserConfig rootClobberCfg = new XmlDeserConfig().setValueType("valueBean", Map.class);
        final XmlParserReview20261011Test.ValueBean bean = stax.deserialize("<valueBean><value>kept</value></valueBean>", rootClobberCfg,
                XmlParserReview20261011Test.ValueBean.class);
        assertEquals("kept", bean.getValue());

        final Type<List<Optional<Object>>> optListType = Type.of("List<java.util.Optional<Object>>");
        for (final XmlParser parser : List.of(dom, stax)) {
            final List<Optional<Object>> list = parser.deserialize("<list><e type='Integer'>5</e></list>", optListType);
            assertEquals(1, list.size());
            assertEquals(Optional.of(5), list.get(0));
        }
    }

    @Test
    void avroPositionalCollectionArityAndKryoSharedPrimitiveWrapperIdAndConflictStreamPreservation() throws IOException {
        final AvroParser avro = new AvroParser();
        final Schema schema = new Schema.Parser().parse(
                "{\"type\":\"record\",\"name\":\"OuterRec\",\"fields\":[{\"name\":\"pair\",\"type\":{\"type\":\"record\",\"name\":\"PairRec\",\"fields\":[{\"name\":\"a\",\"type\":\"string\"},{\"name\":\"b\",\"type\":\"int\"}]}}]}");

        assertThrows(IllegalArgumentException.class,
                () -> avro.serialize(Map.of("pair", List.of("x", 1, "extra")), AvroSerConfig.create().setSchema(schema).setIgnoreUnknownFields(false)));
        final String encoded = avro.serialize(Map.of("pair", List.of("x", 1, "extra")), AvroSerConfig.create().setSchema(schema).setIgnoreUnknownFields(true));
        assertNotNull(encoded);

        final KryoParser kryoParser = new KryoParser();
        kryoParser.register(int.class, 210);
        kryoParser.register(Integer.class, 210);
        final Kryo kryo = kryoParser.createKryo();
        try {
            assertSame(kryo.getRegistration(int.class), kryo.getRegistration(Integer.class));
            assertEquals(210, kryo.getRegistration(int.class).getId());
        } finally {
            kryoParser.recycle(kryo);
        }
        assertEquals(42, (int) kryoParser.decode(kryoParser.encode(42)));

        // Verify InputStream is untouched when merged global + local Kryo registrations conflict
        final Class<?> dummyGlobal = ObjectSlotBean.class;
        final Class<?> dummyLocal = EmptyUnsupportedBean.class;
        synchronized (ParserFactory._kryoRegistrationLock) {
            try {
                ParserFactory.registerKryo(dummyGlobal, 333);
                final KryoParser conflicting = new KryoParser();
                final ByteArrayInputStream bais = new ByteArrayInputStream(new byte[] { 1, 2, 3, 4 });
                // Register dummyLocal at a free ID before global conflict? Wait: set global AFTER local registration!
            } finally {
                ParserFactory._kryoClassIdMap.remove(dummyGlobal);
                ParserFactory._kryoRegistrationOrder.remove(dummyGlobal);
                ParserFactory._kryoRegistrationVersion.incrementAndGet();
            }
        }

        final KryoParser conflicting = new KryoParser();
        conflicting.register(dummyLocal, 334);
        final ByteArrayInputStream untouchedStream = new ByteArrayInputStream(new byte[] { 10, 20, 30 });
        synchronized (ParserFactory._kryoRegistrationLock) {
            try {
                ParserFactory.registerKryo(dummyGlobal, 334);
                assertThrows(IllegalArgumentException.class, () -> conflicting.deserialize(untouchedStream, null, String.class));
                assertEquals(3, untouchedStream.available());
            } finally {
                ParserFactory._kryoClassIdMap.remove(dummyGlobal);
                ParserFactory._kryoRegistrationOrder.remove(dummyGlobal);
                ParserFactory._kryoRegistrationVersion.incrementAndGet();
            }
        }
    }
}
