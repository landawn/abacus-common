/*
 * Copyright (C) 2026 HaiYang Li
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */

package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URL;
import java.net.URLClassLoader;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.TreeSet;

import javax.xml.datatype.DatatypeFactory;
import javax.xml.datatype.Duration;
import javax.xml.datatype.XMLGregorianCalendar;
import javax.xml.namespace.QName;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.util.StreamReaderDelegate;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.type.TypeFactory;
import com.landawn.abacus.type.XMLGregorianCalendarType;
import com.landawn.abacus.util.BufferedXmlWriter;
import com.landawn.abacus.util.DateTimeFormat;
import com.landawn.abacus.util.Dates;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.IdentityHashSet;
import com.landawn.abacus.util.MapEntity;
import com.landawn.abacus.util.NamingPolicy;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.u;

/**
 * Regression and coverage tests for Wave 2B XML parser fixes
 * (#4, #5, #6, #7, #8, #12, #13, #78, #89, #90, #165, #198, #223, #224, #240, #271, #355, #356, #361).
 */
@Tag("unit")
public class XmlParserWave2BFixTest extends TestBase {

    @BeforeAll
    static void registerDedicatedTypes() {
        TypeFactory.registerType(Wave2BMarked.class, v -> "M" + v.number(), s -> new Wave2BCode(decodePrefix(s, 'M')));
        TypeFactory.registerType(Wave2BCode.class, v -> "C" + v.number(), s -> new Wave2BCode(decodePrefix(s, 'C')));
        TypeFactory.registerType(Wave2BSale.class, v -> "S" + v.number(), s -> new Wave2BSale(decodePrefix(s, 'S')));
        TypeFactory.registerType("Wave2BNumAlias", Wave2BNumbered.class, v -> "N" + v.id(), s -> new Wave2BNumbered(decodePrefix(s, 'N')));
        TypeFactory.registerType(Wave2BNullKey.class, v -> null, s -> new Wave2BNullKey());
        TypeFactory.registerType(Wave2BCalKey.class, v -> "CAL:" + v.xmlText(), s -> {
            assertTrue(s.startsWith("CAL:"), s);
            return new Wave2BSubXmlCal(DatatypeFactory.newDefaultInstance().newXMLGregorianCalendar(s.substring(4)));
        });
        TypeFactory.registerType("Wave2BCustomTs", Timestamp.class, ts -> "CTS:" + ts.getTime() + ":" + ts.getNanos(), s -> {
            assertTrue(s.startsWith("CTS:"), s);
            final String[] parts = s.substring(4).split(":");
            final Timestamp ts = new Timestamp(Long.parseLong(parts[0]));
            ts.setNanos(Integer.parseInt(parts[1]));
            return ts;
        });
        TypeFactory.registerType("Wave2BCustomInstant", Instant.class, inst -> "CI:" + inst.getEpochSecond() + ":" + inst.getNano(), s -> {
            assertTrue(s.startsWith("CI:"), s);
            final String[] parts = s.substring(3).split(":");
            return Instant.ofEpochSecond(Long.parseLong(parts[0]), Long.parseLong(parts[1]));
        });
        TypeFactory.registerType("Wave2BCustomOffset", OffsetDateTime.class, odt -> "CO:" + odt.toString(), s -> {
            assertTrue(s.startsWith("CO:"), s);
            return OffsetDateTime.parse(s.substring(3));
        });

        // Pre-resolve concrete classes without overriding interface registrations.
        TypeFactory.getType(Wave2BSale.class);
        TypeFactory.getType(Wave2BRegular.class);
    }

    private static int decodePrefix(final String text, final char prefix) {
        assertTrue(text != null && !text.isEmpty() && text.charAt(0) == prefix, () -> "Expected prefix '" + prefix + "' in: " + text);
        return Integer.parseInt(text.substring(1));
    }

    private static List<XmlParser> allFiveBackends() {
        return List.of(new XmlParserImpl(XmlParserType.StAX), new XmlParserImpl(XmlParserType.DOM), new AbacusXmlParserImpl(XmlParserType.StAX),
                new AbacusXmlParserImpl(XmlParserType.DOM), new AbacusXmlParserImpl(XmlParserType.SAX));
    }

    private static List<AbacusXmlParserImpl> abacusBackends() {
        return List.of(new AbacusXmlParserImpl(XmlParserType.StAX), new AbacusXmlParserImpl(XmlParserType.DOM), new AbacusXmlParserImpl(XmlParserType.SAX));
    }

    private static List<XmlParserImpl> standardXmlBackends() {
        return List.of(new XmlParserImpl(XmlParserType.StAX), new XmlParserImpl(XmlParserType.DOM));
    }

    // ---- #4: AbacusXmlParserImpl.writeMap circular map key ignore filtering & multi-hop cycles ----

    @Test
    public void testAbacusWriteMapCircularKeysIgnoreFilteringAndMultiHopCycle() {
        final XmlParser parser = new AbacusXmlParserImpl(XmlParserType.StAX);

        // Multi-hop cyclic map key with circularReferenceSupported=true and non-null ignoredPropNames(Map.class)
        // must not trigger StackOverflowError via key.toString().
        final Map<Object, Object> a = new LinkedHashMap<>();
        final Map<Object, Object> b = new LinkedHashMap<>();
        a.put("sub", b);
        b.put(a, "back");

        final XmlSerConfig ignoreOther = XmlSerConfig.create().setCircularReferenceSupported(true).setIgnoredPropNames(Map.class, Set.of("other"));
        final String multiHopXml = parser.serialize(a, ignoreOther);
        assertTrue(multiHopXml.contains("<key isNull=\"true\" /><value>back</value>"), multiHopXml);

        // Multi-hop cyclic key filtered under "null" must be omitted cleanly without StackOverflowError.
        final XmlSerConfig ignoreNull = XmlSerConfig.create().setCircularReferenceSupported(true).setIgnoredPropNames(Map.class, Set.of("null"));
        final String multiHopIgnoredXml = parser.serialize(a, ignoreNull);
        assertFalse(multiHopIgnoredXml.contains("<key isNull=\"true\" />"), multiHopIgnoredXml);
        assertFalse(multiHopIgnoredXml.contains("back"), multiHopIgnoredXml);

        // Direct self-referential key must also filter under "null" (matching Holder.of(m) and deserialization).
        final Map<Object, Object> direct = new LinkedHashMap<>();
        direct.put(direct, "selfVal");
        direct.put("keep", "ok");

        final String directIgnoredXml = parser.serialize(direct, ignoreNull);
        assertFalse(directIgnoredXml.contains("<key isNull=\"true\" />"), directIgnoredXml);
        assertFalse(directIgnoredXml.contains("selfVal"), directIgnoredXml);
        assertTrue(directIgnoredXml.contains("<key>keep</key><value>ok</value>"), directIgnoredXml);

        // Consistency with Holder-wrapped self-referential key.
        final Map<Object, Object> holderDirect = new LinkedHashMap<>();
        holderDirect.put(Holder.of(holderDirect), "heldSelfVal");
        holderDirect.put("keep", "ok");
        final String holderIgnoredXml = parser.serialize(holderDirect, ignoreNull);
        assertEquals(directIgnoredXml, holderIgnoredXml);

        // When "null" is not ignored, direct self-referential key still emits <key isNull="true" />.
        final String directKeptXml = parser.serialize(direct, ignoreOther);
        assertTrue(directKeptXml.contains("<key isNull=\"true\" /><value>selfVal</value>"), directKeptXml);
    }

    // ---- #5: AbacusXmlParserImpl.writeWrappedContent subtype array in abstract-component array slots ----

    @Test
    public void testAbacusSubtypeArrayInAbstractArraySlotsRoundTrip() {
        final AbstractArraySlotsBean bean = new AbstractArraySlotsBean();
        bean.listOfArrays = new Wave2BMarkedArrayList();
        bean.listOfArrays.add(new Wave2BCode[] { new Wave2BCode(1) });
        bean.listOfArrays.add(new Wave2BSale[] { new Wave2BSale(2) });
        bean.mapValArrays = new LinkedHashMap<>();
        bean.mapValArrays.put("code", new Wave2BCode[] { new Wave2BCode(3) });
        bean.mapValArrays.put("sale", new Wave2BSale[] { new Wave2BSale(4) });
        bean.mapKeyArrays = new LinkedHashMap<>();
        bean.mapKeyArrays.put(new Wave2BCode[] { new Wave2BCode(5) }, "five");
        bean.concreteCodeArrays = new LinkedHashMap<>();
        bean.concreteCodeArrays.put("sub", new Wave2BSale[] { new Wave2BSale(8) });

        final Wave2BMarked[][] rootMatrix = new Wave2BMarked[][] { new Wave2BCode[] { new Wave2BCode(6) }, new Wave2BSale[] { new Wave2BSale(7) } };

        for (final AbacusXmlParserImpl parser : abacusBackends()) {
            for (final boolean writeTypeInfo : List.of(true, false)) {
                final XmlSerConfig config = XmlSerConfig.create().setWriteTypeInfo(writeTypeInfo);
                final String xml = parser.serialize(bean, config);
                final String matrixXml = parser.serialize(rootMatrix, config);
                if (writeTypeInfo) {
                    assertTrue(xml.contains("Wave2BCode[]"), xml);
                    assertTrue(xml.contains("Wave2BSale[]"), xml);
                    assertTrue(xml.contains("C1"), xml);
                    assertTrue(xml.contains("S2"), xml);
                    assertTrue(xml.contains("C3"), xml);
                    assertTrue(xml.contains("S4"), xml);
                    assertTrue(xml.contains("C5"), xml);
                    assertTrue(xml.contains("C8"), xml);
                    assertTrue(matrixXml.contains("Wave2BCode[]"), matrixXml);
                    assertTrue(matrixXml.contains("Wave2BSale[]"), matrixXml);
                    assertTrue(matrixXml.contains("C6"), matrixXml);
                    assertTrue(matrixXml.contains("S7"), matrixXml);
                } else {
                    assertTrue(xml.contains("M1"), xml);
                    assertTrue(xml.contains("M2"), xml);
                    assertTrue(matrixXml.contains("M6"), matrixXml);
                    assertTrue(matrixXml.contains("M7"), matrixXml);
                }

                final AbstractArraySlotsBean restored = parser.deserialize(xml, AbstractArraySlotsBean.class);
                assertEquals(1, restored.listOfArrays.get(0)[0].number(), xml);
                assertEquals(2, restored.listOfArrays.get(1)[0].number(), xml);
                assertEquals(3, restored.mapValArrays.get("code")[0].number(), xml);
                assertEquals(4, restored.mapValArrays.get("sale")[0].number(), xml);
                assertEquals(5, restored.mapKeyArrays.keySet().iterator().next()[0].number(), xml);
                assertEquals("five", restored.mapKeyArrays.values().iterator().next(), xml);
                assertEquals(8, restored.concreteCodeArrays.get("sub")[0].number(), xml);

                final Wave2BMarked[][] restoredMatrix = parser.deserialize(matrixXml, Wave2BMarked[][].class);
                assertEquals(6, restoredMatrix[0][0].number(), matrixXml);
                assertEquals(7, restoredMatrix[1][0].number(), matrixXml);

                if (writeTypeInfo) {
                    assertInstanceOf(Wave2BSale.class, restored.listOfArrays.get(1)[0], xml);
                    assertInstanceOf(Wave2BSale.class, restored.mapValArrays.get("sale")[0], xml);
                    assertInstanceOf(Wave2BSale.class, restoredMatrix[1][0], matrixXml);
                }
            }
        }
    }

    // ---- #6: AbacusXmlParserImpl.rootTargetType ignores scalar container tag overrides on Object.class roots ----

    @Test
    public void testAbacusRootObjectWithScalarTagOverridePreservesContainerMetadata() {
        final XmlDeserConfig scalarOverrides = XmlDeserConfig.create()
                .setValueType("map", String.class)
                .setValueType("list", String.class)
                .setValueType("array", String.class);

        final String mapXml = "<map type=\"java.util.TreeMap\"><entry><key>b</key><value>2</value></entry><entry><key>a</key><value>1</value></entry></map>";
        final String listXml = "<list type=\"ArrayList&lt;Long&gt;\"><e>1</e><e>2</e></list>";
        final String arrayXml = "<array type=\"Long[]\"><e>1</e><e>2</e></array>";

        final XmlDeserConfig structuredOverrides = XmlDeserConfig.create()
                .setValueType("map", Type.of("Map<Integer, Long>"))
                .setValueType("array", Long[].class);
        final String plainMapXml = "<map><entry><key>7</key><value>9</value></entry></map>";
        final String plainArrayXml = "<array><e>3</e><e>4</e></array>";

        for (final AbacusXmlParserImpl parser : abacusBackends()) {
            final Object mapResult = parser.deserialize(mapXml, scalarOverrides, Object.class);
            assertInstanceOf(TreeMap.class, mapResult);
            assertEquals(List.of("a", "b"), new ArrayList<>(((Map<?, ?>) mapResult).keySet()));

            final Object listResult = parser.deserialize(listXml, scalarOverrides, Object.class);
            assertEquals(List.of(1L, 2L), listResult);

            final Object arrayResult = parser.deserialize(arrayXml, scalarOverrides, Object.class);
            assertInstanceOf(Long[].class, arrayResult);
            assertArrayEquals(new Long[] { 1L, 2L }, (Long[]) arrayResult);

            // Non-scalar overrides still apply to Object.class roots.
            final Object structuredMap = parser.deserialize(plainMapXml, structuredOverrides, Object.class);
            assertEquals(Map.of(7, 9L), structuredMap);

            final Object structuredArray = parser.deserialize(plainArrayXml, structuredOverrides, Object.class);
            assertInstanceOf(Long[].class, structuredArray);
            assertArrayEquals(new Long[] { 3L, 4L }, (Long[]) structuredArray);
        }
    }

    // ---- #7: AbstractXmlParser.holderPayload unwraps Holder under UpperBoundedWildcardType ----

    @Test
    public void testHolderPayloadUnwrapsUpperBoundedWildcardHolder() {
        final WildcardHolderBean bean = new WildcardHolderBean();
        bean.optHolder = Optional.of(Holder.of(null));
        bean.abacusOptHolder = u.Optional.of(Holder.of(null));
        bean.nullableHolder = u.Nullable.of(Holder.of(null));
        bean.nonNullHolder = Optional.of(Holder.of("hello"));
        bean.cyclicHolder = Optional.of(Holder.of(bean));

        final XmlSerConfig config = XmlSerConfig.create().setCircularReferenceSupported(true);

        for (final XmlParser parser : allFiveBackends()) {
            final String xml = parser.serialize(bean, config);
            assertTrue(xml.contains("<optHolder isNull=\"true\" />"), xml);
            assertTrue(xml.contains("<abacusOptHolder isNull=\"true\" />"), xml);
            assertTrue(xml.contains("<nullableHolder isNull=\"true\" />"), xml);
            assertTrue(xml.contains("<cyclicHolder isNull=\"true\" />"), xml);
            assertFalse(xml.contains("<optHolder>null</optHolder>"), xml);
            assertFalse(xml.contains("<abacusOptHolder>null</abacusOptHolder>"), xml);
            assertFalse(xml.contains("<nullableHolder>null</nullableHolder>"), xml);

            final WildcardHolderBean restored = parser.deserialize(xml, WildcardHolderBean.class);
            assertEquals(Optional.of(Holder.of("hello")), restored.nonNullHolder, xml);
            assertTrue(restored.optHolder == null || restored.optHolder.isEmpty() || restored.optHolder.get().value() == null, xml);
            assertTrue(restored.cyclicHolder == null || restored.cyclicHolder.isEmpty() || restored.cyclicHolder.get().value() == null, xml);
        }
    }

    // ---- #8: AbstractXmlParser.writeElementScalar unwraps UpperBoundedWildcardType for Holder and LONG epoch padding ----

    @Test
    public void testWriteElementScalarUnwrapsUpperBoundedWildcardTemporalAndHolder() throws IOException {
        final WildcardTemporalBean bean = new WildcardTemporalBean();
        bean.instant = Optional.of(Instant.ofEpochMilli(5));
        bean.date = Optional.of(new Date(0L));
        bean.offsetDateTime = Optional.of(Instant.ofEpochMilli(-1).atOffset(ZoneOffset.UTC));
        bean.xmlCalendar = Optional.of(Dates.createXMLGregorianCalendar(42L));
        bean.holderInstant = Optional.of(Holder.of(Instant.EPOCH));
        bean.holderPair = Optional.of(Holder.of(Pair.of("a,b", "c<d")));

        for (final XmlParser parser : allFiveBackends()) {
            final String xml = parser.serialize(bean);
            assertTrue(xml.contains("<instant>00005</instant>"), xml);
            assertTrue(xml.contains("<date>00000</date>"), xml);
            assertTrue(xml.contains("<offsetDateTime>-0001</offsetDateTime>"), xml);
            assertTrue(xml.contains("<xmlCalendar>00042</xmlCalendar>"), xml);
            assertTrue(xml.contains("<holderInstant>00000</holderInstant>"), xml);
            assertTrue(xml.contains("&quot;a,b&quot;"), xml);

            final WildcardTemporalBean restored = parser.deserialize(xml, WildcardTemporalBean.class);
            assertEquals(bean.instant, restored.instant, xml);
            assertEquals(bean.date, restored.date, xml);
            assertEquals(bean.offsetDateTime.orElseThrow().toInstant(), restored.offsetDateTime.orElseThrow().toInstant(), xml);
            assertEquals(bean.xmlCalendar, restored.xmlCalendar, xml);
            assertEquals(bean.holderInstant, restored.holderInstant, xml);
            assertEquals(bean.holderPair, restored.holderPair, xml);
        }

        // Exercise writeElementScalar directly with an UpperBoundedWildcardType wrapping Holder<Pair<String, String>>
        // and Holder<Instant> to verify the HolderType branch in writeElementScalar itself.
        final AbstractXmlParser directParser = new AbacusXmlParserImpl(XmlParserType.StAX);
        final Type<?> wildcardHolderPair = Type.of("JdkOptional<? extends Holder<Pair<String, String>>>").elementType();
        final Type<?> wildcardHolderInstant = Type.of("JdkOptional<? extends Holder<Instant>>").elementType();
        final BufferedXmlWriter pairWriter = Objectory.createBufferedXmlWriter();
        final BufferedXmlWriter instantWriter = Objectory.createBufferedXmlWriter();
        try {
            directParser.writeElementScalar(pairWriter, wildcardHolderPair, Holder.of(Pair.of("x,y", "z")), XmlSerConfig.create(), "Test", null, null);
            final String pairXml = pairWriter.toString();
            assertTrue(pairXml.contains("&quot;x,y&quot;"), pairXml);
            assertTrue(pairXml.contains("&quot;z&quot;"), pairXml);

            directParser.writeElementScalar(instantWriter, wildcardHolderInstant, Holder.of(Instant.ofEpochMilli(7)), XmlSerConfig.create(), "Test", null,
                    null);
            assertEquals("00007", instantWriter.toString());
        } finally {
            Objectory.recycle(pairWriter);
            Objectory.recycle(instantWriter);
        }
    }

    // ---- #12: Open/polymorphic concrete container subclasses never leak custom aliases or tuple names ----

    @Test
    public void testOpenAndPolymorphicContainerSubclassesDoNotLeakAliasesOrTuples() {
        final Wave2BNumberedList numList = new Wave2BNumberedList();
        numList.add(new Wave2BNumbered(7));

        final Wave2BNumberedMap numMap = new Wave2BNumberedMap();
        numMap.put("k", new Wave2BNumbered(8));

        final Wave2BPairList pairList = new Wave2BPairList();
        pairList.add(Pair.of("a,b", 9L));

        final XmlSerConfig typed = XmlSerConfig.create().setWriteTypeInfo(true);

        for (final XmlParser parser : allFiveBackends()) {
            // Open Map<String, Object> slot
            final Map<String, Object> openMap = new LinkedHashMap<>();
            openMap.put("list", numList);
            openMap.put("map", numMap);
            openMap.put("pairs", pairList);

            final String mapXml = parser.serialize(openMap, typed);
            assertFalse(mapXml.contains("Wave2BNumAlias"), mapXml);
            assertFalse(mapXml.contains("&lt;Pair"), mapXml);
            final Map<?, ?> restoredMap = parser.deserialize(mapXml, Map.class);
            assertInstanceOf(Wave2BNumberedList.class, restoredMap.get("list"), mapXml);
            assertEquals(numList, restoredMap.get("list"), mapXml);
            assertInstanceOf(Wave2BNumberedMap.class, restoredMap.get("map"), mapXml);
            assertEquals(numMap, restoredMap.get("map"), mapXml);
            assertInstanceOf(Wave2BPairList.class, restoredMap.get("pairs"), mapXml);
            assertEquals(pairList, restoredMap.get("pairs"), mapXml);

            // Open List<Object> slot
            final List<Object> openList = new ArrayList<>();
            openList.add(numList);
            openList.add(numMap);
            openList.add(pairList);

            final String listXml = parser.serialize(openList, typed);
            assertFalse(listXml.contains("Wave2BNumAlias"), listXml);
            assertFalse(listXml.contains("&lt;Pair"), listXml);
            final List<?> restoredList = parser.deserialize(listXml, List.class);
            assertInstanceOf(Wave2BNumberedList.class, restoredList.get(0), listXml);
            assertEquals(numList, restoredList.get(0), listXml);
            assertInstanceOf(Wave2BNumberedMap.class, restoredList.get(1), listXml);
            assertEquals(numMap, restoredList.get(1), listXml);
            assertInstanceOf(Wave2BPairList.class, restoredList.get(2), listXml);
            assertEquals(pairList, restoredList.get(2), listXml);

            // Open Object bean property
            final OpenObjectBean bean = new OpenObjectBean();
            bean.value = numList;
            final String beanListXml = parser.serialize(bean, typed);
            assertFalse(beanListXml.contains("Wave2BNumAlias"), beanListXml);
            assertEquals(numList, parser.deserialize(beanListXml, OpenObjectBean.class).value, beanListXml);

            bean.value = numMap;
            final String beanMapXml = parser.serialize(bean, typed);
            assertFalse(beanMapXml.contains("Wave2BNumAlias"), beanMapXml);
            assertEquals(numMap, parser.deserialize(beanMapXml, OpenObjectBean.class).value, beanMapXml);

            // Polymorphic Map<String, Map<String, Wave2BNumbered>> slot holding Wave2BNumberedMap
            final PolymorphicNumberedBean poly = new PolymorphicNumberedBean();
            poly.nested = new LinkedHashMap<>();
            poly.nested.put("entry", numMap);
            final String polyXml = parser.serialize(poly, typed);
            assertFalse(polyXml.contains("Wave2BNumAlias"), polyXml);
            final PolymorphicNumberedBean restoredPoly = parser.deserialize(polyXml, PolymorphicNumberedBean.class);
            assertInstanceOf(Wave2BNumberedMap.class, restoredPoly.nested.get("entry"), polyXml);
            assertEquals(numMap, restoredPoly.nested.get("entry"), polyXml);
        }

        // Standard XML MapEntity open slot
        for (final XmlParserImpl parser : standardXmlBackends()) {
            final MapEntity entity = MapEntity.builder("item").put("list", numList).put("pairs", pairList).build();
            final String entityXml = parser.serialize(entity, typed);
            assertFalse(entityXml.contains("Wave2BNumAlias"), entityXml);
            assertFalse(entityXml.contains("&lt;Pair"), entityXml);
            final MapEntity restoredEntity = parser.deserialize(entityXml, MapEntity.class);
            assertEquals(numList, restoredEntity.get("list"), entityXml);
            assertEquals(pairList, restoredEntity.get("pairs"), entityXml);
        }
    }

    // ---- #13: Standard XML writeValue agrees with emitted subtype attribute for covariant arrays/lists of abstract registered types ----

    @Test
    public void testStandardXmlCovariantArrayAndListOfAbstractRegisteredTypeInMap() {
        final StandardCovariantMapBean bean = new StandardCovariantMapBean();
        bean.arrays = new LinkedHashMap<>();
        bean.arrays.put("sale", new Wave2BSale[] { new Wave2BSale(2) });
        bean.arrays.put("code", new Wave2BCode[] { new Wave2BCode(3) });
        bean.lists = new LinkedHashMap<>();
        final Wave2BSaleList saleList = new Wave2BSaleList();
        saleList.add(new Wave2BSale(4));
        bean.lists.put("saleList", (List<Wave2BMarked>) (List<?>) saleList);
        bean.lists.put("plain", new ArrayList<>(List.of(new Wave2BSale(5), new Wave2BRegular(6))));

        for (final XmlParserImpl parser : standardXmlBackends()) {
            for (final boolean writeTypeInfo : List.of(true, false)) {
                final String xml = parser.serialize(bean, XmlSerConfig.create().setWriteTypeInfo(writeTypeInfo));
                if (writeTypeInfo) {
                    assertTrue(xml.contains("Wave2BSale[]"), xml);
                    assertTrue(xml.contains("S2"), xml);
                    assertTrue(xml.contains("C3"), xml);
                    assertTrue(xml.contains("S4"), xml);
                    // Plain ArrayList<Object> does not narrow Marked, so it retains Marked's wire format.
                    assertTrue(xml.contains("M5"), xml);
                    assertTrue(xml.contains("M6"), xml);
                } else {
                    assertTrue(xml.contains("M2"), xml);
                    assertTrue(xml.contains("M4"), xml);
                }

                final StandardCovariantMapBean restored = parser.deserialize(xml, StandardCovariantMapBean.class);
                assertEquals(2, restored.arrays.get("sale")[0].number(), xml);
                assertEquals(3, restored.arrays.get("code")[0].number(), xml);
                assertEquals(4, restored.lists.get("saleList").get(0).number(), xml);
                assertEquals(List.of(5, 6), restored.lists.get("plain").stream().map(Wave2BMarked::number).toList(), xml);

                if (writeTypeInfo) {
                    assertInstanceOf(Wave2BSale.class, restored.arrays.get("sale")[0], xml);
                    assertInstanceOf(Wave2BSaleList.class, restored.lists.get("saleList"), xml);
                    assertInstanceOf(Wave2BSale.class, restored.lists.get("saleList").get(0), xml);
                }
            }
        }
    }

    // ---- #78: Abacus DOM & SAX non-root open slots use configuredStructuredType (parity with StAX) ----

    @Test
    public void testAbacusNonRootOpenSlotsIgnoreScalarContainerTagOverridesAcrossAllBackends() {
        final XmlDeserConfig scalarOverrides = XmlDeserConfig.create()
                .setValueType("array", String.class)
                .setValueType("list", String.class)
                .setValueType("map", String.class);

        final String nestedArrayXml = "<list><e><array type=\"Long[]\"><e>1</e><e>2</e></array></e></list>";
        final String nestedListXml = "<map><entry><key>k</key><value><list type=\"ArrayList&lt;Long&gt;\"><e>7</e></list></value></entry></map>";
        final String nestedMapXml = "<map><entry><key>k</key><value><map type=\"java.util.TreeMap\"><entry><key>b</key><value>2</value></entry><entry><key>a</key><value>1</value></entry></map></value></entry></map>";
        final String beanPropXml = "<openObjectBean type=\"" + OpenObjectBean.class.getCanonicalName()
                + "\"><value><array type=\"Long[]\"><e>9</e></array></value></openObjectBean>";

        final XmlDeserConfig nonScalarOverride = XmlDeserConfig.create().setValueType("map", Type.of("Map<Integer, Long>"));
        final String nestedPlainMapXml = "<list><e><map><entry><key>1</key><value>2</value></entry></map></e></list>";

        final Type<List<Object>> listObjType = Type.of("List<Object>");
        final Type<Map<String, Object>> mapObjType = Type.of("Map<String, Object>");

        for (final AbacusXmlParserImpl parser : abacusBackends()) {
            final List<Object> listOfArray = parser.deserialize(nestedArrayXml, scalarOverrides, listObjType);
            assertInstanceOf(Long[].class, listOfArray.get(0));
            assertArrayEquals(new Long[] { 1L, 2L }, (Long[]) listOfArray.get(0));

            final Map<String, Object> mapOfList = parser.deserialize(nestedListXml, scalarOverrides, mapObjType);
            assertEquals(List.of(7L), mapOfList.get("k"));

            final Map<String, Object> mapOfTree = parser.deserialize(nestedMapXml, scalarOverrides, mapObjType);
            assertInstanceOf(TreeMap.class, mapOfTree.get("k"));
            assertEquals(List.of("a", "b"), new ArrayList<>(((Map<?, ?>) mapOfTree.get("k")).keySet()));

            final OpenObjectBean openBean = parser.deserialize(beanPropXml, scalarOverrides, OpenObjectBean.class);
            assertInstanceOf(Long[].class, openBean.value);
            assertArrayEquals(new Long[] { 9L }, (Long[]) openBean.value);

            // Non-scalar container override still applies inside non-root open slots across all three backends.
            final List<Object> listOfTypedMap = parser.deserialize(nestedPlainMapXml, nonScalarOverride, listObjType);
            assertEquals(Map.of(1, 2L), listOfTypedMap.get(0));
        }
    }

    // ---- #89: AbacusXmlParserImpl.writeExactTemporalKey honors declared Holder element handler ----

    @Test
    public void testAbacusWriteExactTemporalKeyHonorsDeclaredHolderCustomHandler() throws IOException {
        final XMLGregorianCalendar submillisCal = DatatypeFactory.newDefaultInstance().newXMLGregorianCalendar("2000-02-29T12:00:00.003004Z");
        final Wave2BSubXmlCal customCal = new Wave2BSubXmlCal(submillisCal);

        // End-to-end bean round-trip where Map<Holder<Wave2BCalKey>, String> has a declared interface handler
        // while the runtime instance extends XMLGregorianCalendar (whose runtime Type is built-in XMLGregorianCalendarType).
        final CustomTemporalHolderBean bean = new CustomTemporalHolderBean();
        bean.byCalKey = new LinkedHashMap<>();
        bean.byCalKey.put(Holder.of(customCal), "v");

        for (final AbacusXmlParserImpl parser : abacusBackends()) {
            for (final boolean writeTypeInfo : List.of(false, true)) {
                final String xml = parser.serialize(bean, XmlSerConfig.create().setWriteTypeInfo(writeTypeInfo));
                assertTrue(xml.contains("CAL:2000-02-29T12:00:00.003004Z"), xml);
                final CustomTemporalHolderBean restored = parser.deserialize(xml, CustomTemporalHolderBean.class);
                assertEquals(bean.byCalKey, restored.byCalKey, xml);
            }
        }

        // Direct writeMap with declared named temporal handlers inside Holder and Holder<Optional<...>>.
        final Timestamp submillisTs = Timestamp.from(Instant.ofEpochSecond(1_700_000_000L, 123_456_789));
        final Instant submillisInstant = Instant.ofEpochSecond(1_700_000_000L, 654_321_987);
        final OffsetDateTime offsetDateTime = OffsetDateTime.of(2025, 6, 15, 10, 30, 0, 500_000_123, ZoneOffset.ofHours(2));

        final Type<Map<Holder<Timestamp>, String>> tsTarget = Type.of("Map<Holder<Wave2BCustomTs>, String>");
        final Type<Map<Holder<Optional<Instant>>, String>> optInstantTarget = Type.of("Map<Holder<JdkOptional<Wave2BCustomInstant>>, String>");
        final Type<Map<Holder<OffsetDateTime>, String>> odtTarget = Type.of("Map<Holder<Wave2BCustomOffset>, String>");

        final Map<Holder<Timestamp>, String> tsMap = Map.of(Holder.of(submillisTs), "ts");
        final Map<Holder<Optional<Instant>>, String> optInstantMap = Map.of(Holder.of(Optional.of(submillisInstant)), "inst");
        final Map<Holder<OffsetDateTime>, String> odtMap = Map.of(Holder.of(offsetDateTime), "odt");

        for (final AbacusXmlParserImpl parser : abacusBackends()) {
            final String tsXml = writeMapWithSchema(parser, tsMap, tsTarget);
            assertTrue(tsXml.contains("CTS:"), tsXml);
            assertEquals(tsMap, parser.deserialize(tsXml, tsTarget), tsXml);

            final String instXml = writeMapWithSchema(parser, optInstantMap, optInstantTarget);
            assertTrue(instXml.contains("CI:"), instXml);
            assertEquals(optInstantMap, parser.deserialize(instXml, optInstantTarget), instXml);

            final String odtXml = writeMapWithSchema(parser, odtMap, odtTarget);
            assertTrue(odtXml.contains("CO:"), odtXml);
            assertEquals(odtMap, parser.deserialize(odtXml, odtTarget), odtXml);
        }
    }

    private static String writeMapWithSchema(final AbacusXmlParserImpl parser, final Map<?, ?> data, final Type<?> schema) throws IOException {
        final BufferedXmlWriter writer = Objectory.createBufferedXmlWriter();
        try {
            parser.writeMap(data, XmlSerConfig.create(), null, null, Type.of(data.getClass()), writer, schema);
            return writer.toString();
        } finally {
            Objectory.recycle(writer);
        }
    }

    // ---- #90: AbstractNativeXmlParser.contentSlots preserves runtime container named handlers for wildcard/open containers ----

    @Test
    public void testContentSlotsPreservesRuntimeNamedHandlersForWildcardAndUntypedContainers() {
        final Wave2BGroups groups = new Wave2BGroups();
        groups.add(List.of(new Wave2BRegular(11)));

        final Wave2BHistory history = new Wave2BHistory();
        history.put(new Wave2BRegular(12), Holder.of(new Wave2BRegular(13)));

        final Wave2BStringCodeMap stringCodeMap = new Wave2BStringCodeMap();
        stringCodeMap.put("item", new Wave2BRegular(14));

        final Wave2BGroups nestedGroups = new Wave2BGroups();
        nestedGroups.add(List.of(new Wave2BRegular(16)));

        final Wave2BHistory namedKeyHistory = new Wave2BHistory();
        namedKeyHistory.put(new Wave2BRegular(17), Holder.of(new Wave2BRegular(18)));

        final Wave2BCodeCodeMap namedValueCodeMap = new Wave2BCodeCodeMap();
        namedValueCodeMap.put(new Wave2BRegular(19), new Wave2BRegular(20));

        final WildcardContainerBean bean = new WildcardContainerBean();
        bean.wildcardList = groups;
        bean.wildcardMap = history;
        bean.wildcardValueMap = stringCodeMap;
        bean.wildcardValueNamedKeyMap = namedKeyHistory;
        bean.wildcardKeyNamedValueMap = namedValueCodeMap;
        bean.nestedUntypedList = new LinkedHashMap<>();
        bean.nestedUntypedList.put(new Wave2BCode(15), (List<Object>) (List<?>) nestedGroups);

        for (final XmlParser parser : allFiveBackends()) {
            for (final boolean writeTypeInfo : List.of(false, true)) {
                final String xml = parser.serialize(bean, XmlSerConfig.create().setWriteTypeInfo(writeTypeInfo));
                assertTrue(xml.contains("C11"), xml);
                assertTrue(xml.contains("C12"), xml);
                assertTrue(xml.contains("C13"), xml);
                assertTrue(xml.contains("C14"), xml);
                assertTrue(xml.contains("C15"), xml);
                assertTrue(xml.contains("C16"), xml);
                assertTrue(xml.contains("C17"), xml);
                assertTrue(xml.contains("C18"), xml);
                assertTrue(xml.contains("C19"), xml);
                assertTrue(xml.contains("C20"), xml);
            }
        }
    }

    // ---- Pass-2 S2 #2: Native XML container writers align slot/compact writers with reader refineDeclaredSchema ----

    @Test
    @SuppressWarnings("unchecked")
    public void testNativeXmlSubtypeContainerWritersAlignWithReaderSchemaRefinement() throws IOException {
        assertNull(AbstractNativeXmlParser.compactSequenceType(null, Type.of(Wave2BSale[].class), XmlSerConfig.create().setWriteTypeInfo(true)));

        // Shape 1: Nested subtype Collection (XmlParserImpl.writeCollectionContent compact JSON + AbacusXmlParserImpl)
        final Wave2BSaleList saleList22 = new Wave2BSaleList();
        saleList22.add(new Wave2BSale(22));
        final Wave2BMarkedGroups markedGroups = new Wave2BMarkedGroups();
        markedGroups.add(new ArrayList<>(List.of(new Wave2BSale(21))));
        markedGroups.add((List<Wave2BMarked>) (List<?>) saleList22);

        // Shape 2: Nested subtype Object[] (XmlParserImpl.writeArrayContent compact JSON + AbacusXmlParserImpl)
        final Wave2BSaleList saleList32 = new Wave2BSaleList();
        saleList32.add(new Wave2BSale(32));
        final Wave2BMarkedListArrayGroups listArrayGroups = new Wave2BMarkedListArrayGroups();
        listArrayGroups.add(new ArrayList[] { new ArrayList<>(List.of(new Wave2BSale(31))) });
        listArrayGroups.add((List<Wave2BMarked>[]) (List<?>[]) new Wave2BSaleList[] { saleList32 });

        // Shapes 3 & 4: Subtype Map (key/value), subtype Object[] of Maps, and subtype List of Maps
        final Wave2BCodeMap valueCodeMap = new Wave2BCodeMap();
        valueCodeMap.put("reg", new Wave2BRegular(11));
        valueCodeMap.put("sale", new Wave2BSale(12));

        final Wave2BCodeKeyMap keyCodeMap = new Wave2BCodeKeyMap();
        keyCodeMap.put(new Wave2BRegular(13), "reg");
        keyCodeMap.put(new Wave2BSale(14), "sale");

        final Wave2BCodeMap arrayCodeMap = new Wave2BCodeMap();
        arrayCodeMap.put("reg", new Wave2BRegular(15));

        final Wave2BCodePlainMapList plainMapList = new Wave2BCodePlainMapList();
        final Map<String, Wave2BCode> plainInnerMap = new LinkedHashMap<>();
        plainInnerMap.put("reg", new Wave2BRegular(16));
        plainMapList.add(plainInnerMap);

        final SubtypeContainerBean bean = new SubtypeContainerBean();
        bean.markedValueMap = (Map<String, Wave2BMarked>) (Map<?, ?>) valueCodeMap;
        bean.markedKeyMap = (Map<Wave2BMarked, String>) (Map<?, ?>) keyCodeMap;
        bean.mapArray = (Map<String, Wave2BMarked>[]) (Map<?, ?>[]) new Wave2BCodeMap[] { arrayCodeMap };
        bean.mapList = (List<Map<String, Wave2BMarked>>) (List<?>) plainMapList;

        for (final XmlParser parser : allFiveBackends()) {
            final boolean isAbacus = parser instanceof AbacusXmlParserImpl;
            for (final boolean writeTypeInfo : List.of(false, true)) {
                final XmlSerConfig config = XmlSerConfig.create().setWriteTypeInfo(writeTypeInfo);

                final String groupsXml = parser.serialize(markedGroups, config);
                if (writeTypeInfo) {
                    assertTrue(groupsXml.contains("S22"), groupsXml);
                } else {
                    assertTrue(groupsXml.contains("M22"), groupsXml);
                }
                final Wave2BMarkedGroups restoredGroups = parser.deserialize(groupsXml, Wave2BMarkedGroups.class);
                assertEquals(21, restoredGroups.get(0).get(0).number(), groupsXml);
                assertEquals(22, restoredGroups.get(1).get(0).number(), groupsXml);
                if (writeTypeInfo) {
                    assertInstanceOf(Wave2BSaleList.class, restoredGroups.get(1), groupsXml);
                    assertInstanceOf(Wave2BSale.class, restoredGroups.get(1).get(0), groupsXml);
                }

                final String arrayGroupsXml = parser.serialize(listArrayGroups, config);
                if (writeTypeInfo) {
                    assertTrue(arrayGroupsXml.contains("S32"), arrayGroupsXml);
                } else {
                    assertTrue(arrayGroupsXml.contains("M32"), arrayGroupsXml);
                }
                final Wave2BMarkedListArrayGroups restoredArrayGroups = parser.deserialize(arrayGroupsXml, Wave2BMarkedListArrayGroups.class);
                assertEquals(31, restoredArrayGroups.get(0)[0].get(0).number(), arrayGroupsXml);
                assertEquals(32, restoredArrayGroups.get(1)[0].get(0).number(), arrayGroupsXml);
                if (writeTypeInfo) {
                    assertInstanceOf(Wave2BSaleList.class, restoredArrayGroups.get(1)[0], arrayGroupsXml);
                    assertInstanceOf(Wave2BSale.class, restoredArrayGroups.get(1)[0].get(0), arrayGroupsXml);
                }

                final String beanXml = parser.serialize(bean, config);
                if (isAbacus && writeTypeInfo) {
                    assertTrue(beanXml.contains("C11"), beanXml);
                    assertTrue(beanXml.contains("S12"), beanXml);
                    assertTrue(beanXml.contains("C13"), beanXml);
                    assertTrue(beanXml.contains("S14"), beanXml);
                    assertTrue(beanXml.contains("C15"), beanXml);
                    assertTrue(beanXml.contains("C16"), beanXml);
                } else if (!writeTypeInfo) {
                    assertTrue(beanXml.contains("M11"), beanXml);
                    assertTrue(beanXml.contains("M13"), beanXml);
                    assertTrue(beanXml.contains("M15"), beanXml);
                    assertTrue(beanXml.contains("M16"), beanXml);
                }
                final SubtypeContainerBean restoredBean = parser.deserialize(beanXml, SubtypeContainerBean.class);
                assertEquals(11, restoredBean.markedValueMap.get("reg").number(), beanXml);
                assertEquals(12, restoredBean.markedValueMap.get("sale").number(), beanXml);
                assertEquals("reg", restoredBean.markedKeyMap.get(new Wave2BCode(13)), beanXml);
                assertEquals("sale", restoredBean.markedKeyMap.get(new Wave2BCode(14)), beanXml);
                assertEquals(15, restoredBean.mapArray[0].get("reg").number(), beanXml);
                assertEquals(16, restoredBean.mapList.get(0).get("reg").number(), beanXml);
                if (writeTypeInfo) {
                    assertInstanceOf(Wave2BCodeMap.class, restoredBean.markedValueMap, beanXml);
                    assertInstanceOf(Wave2BCodeKeyMap.class, restoredBean.markedKeyMap, beanXml);
                    assertInstanceOf(Wave2BSale.class, restoredBean.markedValueMap.get("sale"), beanXml);
                }
            }
        }

        // Direct AbacusXmlParserImpl.writeArray and writeCollection with narrower concrete runtime container subtypes
        final Wave2BCode[] directCodeArray = { new Wave2BRegular(41), new Wave2BSale(42) };
        final Wave2BCodeList directCodeList = new Wave2BCodeList();
        directCodeList.add(new Wave2BRegular(43));
        directCodeList.add(new Wave2BSale(44));
        final Type<List<Wave2BMarked>> markedListType = Type.of("List<" + Wave2BMarked.class.getCanonicalName() + ">");

        for (final AbacusXmlParserImpl parser : abacusBackends()) {
            for (final boolean writeTypeInfo : List.of(false, true)) {
                final XmlSerConfig config = XmlSerConfig.create().setWriteTypeInfo(writeTypeInfo);

                final BufferedXmlWriter arrayWriter = Objectory.createBufferedXmlWriter();
                final String arrayXml;
                try {
                    parser.writeArray(directCodeArray, config, null, null, Type.of(Wave2BCode[].class), arrayWriter, Type.of(Wave2BMarked[].class));
                    arrayXml = arrayWriter.toString();
                } finally {
                    Objectory.recycle(arrayWriter);
                }
                assertTrue(arrayXml.contains(writeTypeInfo ? "C41" : "M41"), arrayXml);
                assertTrue(arrayXml.contains(writeTypeInfo ? "S42" : "M42"), arrayXml);
                final Wave2BMarked[] restoredArray = parser.deserialize(arrayXml, Wave2BMarked[].class);
                assertEquals(41, restoredArray[0].number(), arrayXml);
                assertEquals(42, restoredArray[1].number(), arrayXml);
                if (writeTypeInfo) {
                    assertInstanceOf(Wave2BSale.class, restoredArray[1], arrayXml);
                }

                final BufferedXmlWriter listWriter = Objectory.createBufferedXmlWriter();
                final String listXml;
                try {
                    parser.writeCollection(directCodeList, config, null, null, Type.of(Wave2BCodeList.class), listWriter, markedListType);
                    listXml = listWriter.toString();
                } finally {
                    Objectory.recycle(listWriter);
                }
                assertTrue(listXml.contains(writeTypeInfo ? "C43" : "M43"), listXml);
                assertTrue(listXml.contains(writeTypeInfo ? "S44" : "M44"), listXml);
                final List<Wave2BMarked> restoredList = parser.deserialize(listXml, markedListType);
                assertEquals(43, restoredList.get(0).number(), listXml);
                assertEquals(44, restoredList.get(1).number(), listXml);
                if (writeTypeInfo) {
                    assertInstanceOf(Wave2BCodeList.class, restoredList, listXml);
                    assertInstanceOf(Wave2BSale.class, restoredList.get(1), listXml);
                }
            }
        }
    }

    // ---- #165: XmlParserImpl readScalarElement & readScalarNode pass eleType to resolvePresentTypeAttribute ----

    @Test
    public void testStandardXmlScalarElementPassesExpectedTypeForIsolatedClassAndHighDimArray() throws Exception {
        // 17-dimensional array exceeds the 16-dimension untrusted DoS cap, so it is allowed only when expectedType matches.
        final String array17DName = "String" + "[]".repeat(17);
        final String array17DJson = "[".repeat(17) + "\"ok\"" + "]".repeat(17);
        final String list17DXml = "<list><e type=\"" + array17DName + "\">" + array17DJson + "</e></list>";
        final Type<List<?>> list17DType = Type.of("List<" + array17DName + ">");

        final String mismatched17DXml = "<list><e type=\"Long" + "[]".repeat(17) + "\">" + "[".repeat(17) + "1" + "]".repeat(17) + "</e></list>";

        for (final XmlParserImpl parser : standardXmlBackends()) {
            final List<?> decoded = parser.deserialize(list17DXml, list17DType);
            assertEquals(1, decoded.size());
            Object cursor = decoded.get(0);
            for (int d = 0; d < 17; d++) {
                assertNotNull(cursor);
                assertTrue(cursor.getClass().isArray());
                cursor = Array.get(cursor, 0);
            }
            assertEquals("ok", cursor);

            // Unmatched >16D type attribute must still be rejected.
            assertThrows(ParsingException.class, () -> parser.deserialize(mismatched17DXml, list17DType));
        }

        // Separately loaded enum class (never published in the global registry) must match via eleType.
        final URL root = Wave2BIsolatedModel.class.getProtectionDomain().getCodeSource().getLocation();
        try (URLClassLoader loader = new URLClassLoader(new URL[] { root }, ClassLoader.getPlatformClassLoader())) {
            final Class<?> isolatedStatus = loader.loadClass(Wave2BIsolatedModel.Status.class.getName());
            final Object expectedActive = isolatedStatus.getEnumConstants()[0];
            final Type<?> isolatedStatusType = Type.of(isolatedStatus);
            final Type<?> isolatedListType = Type.ofList(isolatedStatus);
            final String isolatedXml = "<list><e type=\"" + isolatedStatusType.xmlName() + "\">ACTIVE</e></list>";

            for (final XmlParserImpl parser : standardXmlBackends()) {
                final List<?> decoded = assertInstanceOf(List.class, parser.deserialize(isolatedXml, isolatedListType));
                assertEquals(List.of(expectedActive), decoded);
            }
        }
    }

    // ---- #198: Abacus XML Optional<Base> map value uses Base format even with writeTypeInfo=true ----

    @Test
    public void testAbacusXmlOptionalBaseMapValueUsesDeclaredBaseFormatEvenWithWriteTypeInfo() {
        final OptionalBaseMapValueBean bean = new OptionalBaseMapValueBean();
        bean.previews = Map.of("sale", Optional.of(new Wave2BSale(41)));

        for (final AbacusXmlParserImpl parser : abacusBackends()) {
            final String xml = parser.serialize(bean, XmlSerConfig.create().setWriteTypeInfo(true));
            assertTrue(xml.contains("C41"), xml);
            assertFalse(xml.contains("S41"), xml);
            final OptionalBaseMapValueBean restored = parser.deserialize(xml, OptionalBaseMapValueBean.class);
            assertEquals(41, restored.previews.get("sale").orElseThrow().number(), xml);
        }
    }

    // ---- #223: AbstractXmlParser.readTextFragments advances StAX cursor even when getText() returns null ----

    @Test
    public void testReadTextFragmentsAdvancesPastNullGetText() throws XMLStreamException {
        final StubTextStreamReader singleNull = new StubTextStreamReader(new int[] { XMLStreamConstants.CHARACTERS, XMLStreamConstants.END_ELEMENT },
                new String[] { null, null });
        assertNull(AbstractXmlParser.readTextFragments(singleNull));
        assertEquals(XMLStreamConstants.END_ELEMENT, singleNull.getEventType());

        final StubTextStreamReader nullThenCdata = new StubTextStreamReader(
                new int[] { XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA, XMLStreamConstants.END_ELEMENT }, new String[] { null, "tail", null });
        assertEquals("tail", AbstractXmlParser.readTextFragments(nullThenCdata));
        assertEquals(XMLStreamConstants.END_ELEMENT, nullThenCdata.getEventType());

        final StubTextStreamReader headEmptyTail = new StubTextStreamReader(
                new int[] { XMLStreamConstants.CHARACTERS, XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA, XMLStreamConstants.END_ELEMENT },
                new String[] { "head", "", "tail", null });
        assertEquals("headtail", AbstractXmlParser.readTextFragments(headEmptyTail));
        assertEquals(XMLStreamConstants.END_ELEMENT, headEmptyTail.getEventType());
    }

    // ---- #224: XmlParserImpl custom key handler returning null from stringOf throws ParsingException, not NPE ----

    @Test
    public void testStandardXmlNullReturningCustomKeyHandlerWithNullHostileIgnoredSetThrowsParsingException() {
        final XmlSerConfig config = XmlSerConfig.create().setIgnoredPropNames(Set.of("ignored"));
        final Map<Wave2BNullKey, String> rawMap = Map.of(new Wave2BNullKey(), "value");
        final NullKeyMapBean bean = new NullKeyMapBean();
        bean.entries = rawMap;

        for (final XmlParserImpl parser : standardXmlBackends()) {
            assertThrows(ParsingException.class, () -> parser.serialize(rawMap, config));
            assertThrows(ParsingException.class, () -> parser.serialize(bean, config));
        }
    }

    // ---- #240: Abacus DOM map key null and text decoding ----

    @Test
    public void testAbacusDomMapKeyNullAndTextDecoding() {
        final AbacusXmlParserImpl domParser = new AbacusXmlParserImpl(XmlParserType.DOM);
        final String xml = "<map><entry><key isNull=\"true\" /><value>nil</value></entry><entry><key>alpha</key><value>one</value></entry></map>";
        final Map<String, String> decoded = domParser.deserialize(xml, Type.ofMap(String.class, String.class));
        assertEquals(2, decoded.size());
        assertEquals("nil", decoded.get(null));
        assertEquals("one", decoded.get("alpha"));
    }

    // ---- #271: AbacusXmlParserImpl constructors reject null parserType with IllegalArgumentException ----

    @Test
    public void testAbacusXmlParserConstructorsRejectNullParserType() {
        assertThrows(IllegalArgumentException.class, () -> new AbacusXmlParserImpl(null));
        assertThrows(IllegalArgumentException.class, () -> new AbacusXmlParserImpl(null, null, null));
        assertThrows(IllegalArgumentException.class, () -> new AbacusXmlParserImpl(null, null, null, Set.of()));
        assertThrows(IllegalArgumentException.class, () -> new XmlParserImpl(null));
        assertThrows(IllegalArgumentException.class, () -> new XmlParserImpl(null, null, null));
        assertThrows(IllegalArgumentException.class, () -> new XmlParserImpl(null, null, null, Set.of()));
    }

    // ---- #355: preciseCalendarKey fallback guards in DateTimeFormat.LONG mode ----

    @Test
    public void testPreciseCalendarKeyFallbackGuardsInLongMode() {
        final DatatypeFactory factory = DatatypeFactory.newDefaultInstance();
        final AbacusXmlParserImpl parser = new AbacusXmlParserImpl(XmlParserType.StAX);

        // 1. Zoneless calendar with submillisecond fraction (timezone == FIELD_UNDEFINED)
        final XMLGregorianCalendar zoneless = factory.newXMLGregorianCalendar("2000-02-29T12:00:00.003004");
        assertFallbackToEpochMillis(parser, zoneless, "2000-02-29T");

        // 2. Partial time-only calendar with submillisecond fraction (year/month/day undefined)
        final XMLGregorianCalendar timeOnly = factory.newXMLGregorianCalendarTime(12, 0, 0, new BigDecimal("0.003004"), 0);
        assertFallbackToEpochMillis(parser, timeOnly, "12:00:00");

        // 3. Partial date-only calendar (hour/minute/second/fraction undefined)
        final XMLGregorianCalendar dateOnly = factory.newXMLGregorianCalendarDate(2000, 2, 29, 0);
        assertFallbackToEpochMillis(parser, dateOnly, "2000-02-29");

        // 4. Leap second (second == 60) with submillisecond fraction
        final XMLGregorianCalendar leapSecond = factory.newXMLGregorianCalendar("2016-12-31T23:59:60.003004Z");
        assertFallbackToEpochMillis(parser, leapSecond, "23:59:60");

        // 5. Year > 9999 with submillisecond fraction
        final XMLGregorianCalendar year10000 = factory.newXMLGregorianCalendar("10000-01-01T00:00:00.003004Z");
        assertFallbackToEpochMillis(parser, year10000, "10000-01-01");

        // 6. Year < 1 (negative/BCE year) with submillisecond fraction
        final XMLGregorianCalendar negativeYear = factory.newXMLGregorianCalendar("-0001-01-01T00:00:00.003004Z");
        assertFallbackToEpochMillis(parser, negativeYear, "-0001-01-01");

        // 7. Out-of-range year with non-null eon and submillisecond fraction falls back to toEpochMillis (throws IAE instead of writing lexical text)
        final XMLGregorianCalendar hugeEon = factory.newXMLGregorianCalendar("1000000000-01-01T00:00:00.003004Z");
        assertNotNull(hugeEon.getEon());
        assertThrows(IllegalArgumentException.class, () -> parser.serialize(Map.of(hugeEon, "v")));
    }

    private static void assertFallbackToEpochMillis(final AbacusXmlParserImpl parser, final XMLGregorianCalendar cal, final String lexicalPrefix) {
        final String xml = parser.serialize(Map.of(cal, "v"));
        assertFalse(xml.contains(lexicalPrefix), xml);
        final long millis = XMLGregorianCalendarType.toEpochMillis(cal);
        final String expectedKey = formatPaddedEpochMillis(millis);
        assertEquals("<map><entry><key>" + expectedKey + "</key><value>v</value></entry></map>", xml);
    }

    private static String formatPaddedEpochMillis(final long millis) {
        if (millis > -1000 && millis < 10000) {
            return millis < 0 ? String.format("-%04d", -millis) : String.format("%05d", millis);
        }
        return Long.toString(millis);
    }

    // ---- #356: AbstractXmlParser.scalarPayload MAX_SERIALIZATION_DEPTH (256) boundary for deep non-cyclic Holder chains ----

    @Test
    public void testScalarPayloadMaxSerializationDepthBoundary() {
        final Holder<Object> depth256 = buildHolderChain(AbstractXmlParser.MAX_SERIALIZATION_DEPTH, "leaf");
        assertEquals("leaf", AbstractXmlParser.scalarPayload(depth256, "Value", null));

        final Holder<Object> depth257 = buildHolderChain(AbstractXmlParser.MAX_SERIALIZATION_DEPTH + 1, "leaf");
        final ParsingException directEx = assertThrows(ParsingException.class, () -> AbstractXmlParser.scalarPayload(depth257, "Value", null));
        assertTrue(directEx.getMessage().contains("Mutable container nesting depth exceeded " + AbstractXmlParser.MAX_SERIALIZATION_DEPTH),
                directEx.getMessage());

        for (final XmlParser parser : List.of(new XmlParserImpl(XmlParserType.StAX), new AbacusXmlParserImpl(XmlParserType.StAX))) {
            final String okXml = parser.serialize(Map.of("k", depth256));
            assertTrue(okXml.contains("leaf"), okXml);
            assertThrows(ParsingException.class, () -> parser.serialize(Map.of("k", depth257)));
        }
    }

    @SuppressWarnings("unchecked")
    private static Holder<Object> buildHolderChain(final int depth, final Object leaf) {
        Object current = leaf;
        for (int i = 0; i < depth; i++) {
            current = Holder.of(current);
        }
        return (Holder<Object>) current;
    }

    // ---- #361: XmlSerConfig equals/hashCode for inherited fields and non-plain ignoredPropNames collections ----

    @Test
    public void testXmlSerConfigEqualsAndHashCodeForInheritedFieldsAndNonPlainIgnoredNames() {
        // Non-plain ignoredPropNames collections: TreeSet with comparator, unmodifiable SortedSet, IdentityHashSet, IdentityHashMap with null entry
        final TreeSet<String> caseInsensitive = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        caseInsensitive.add("Secret");

        final XmlSerConfig sortedConfig = new XmlSerConfig().setIgnoredPropNames(caseInsensitive);
        assertConfigEquivalent(sortedConfig, sortedConfig.copy(), new XmlSerConfig().setIgnoredPropNames(Collections.unmodifiableSortedSet(caseInsensitive)));
        assertConfigDifferent(sortedConfig, new XmlSerConfig().setIgnoredPropNames(Set.of("secret")));

        final IdentityHashSet<String> identitySet = new IdentityHashSet<>(Set.of("secret"));
        final XmlSerConfig identitySetConfig = new XmlSerConfig().setIgnoredPropNames(identitySet);
        assertConfigEquivalent(identitySetConfig, identitySetConfig.copy());
        assertConfigDifferent(identitySetConfig, new XmlSerConfig().setIgnoredPropNames(Set.of("secret")));

        final IdentityHashMap<Class<?>, Set<String>> identityMap = new IdentityHashMap<>();
        identityMap.put(Object.class, caseInsensitive);
        identityMap.put(Long.class, null);

        final XmlSerConfig identityMapConfig = new XmlSerConfig().setIgnoredPropNames(identityMap);
        assertConfigEquivalent(identityMapConfig, identityMapConfig.copy(), identityMapConfig.copy().copy());
        assertConfigDifferent(identityMapConfig, new XmlSerConfig().setIgnoredPropNames(new HashMap<>(identityMap)));

        final XmlSerConfig unmodifiableMapConfig = new XmlSerConfig().setIgnoredPropNames(Collections.unmodifiableMap(identityMap));
        assertConfigEquivalent(unmodifiableMapConfig, unmodifiableMapConfig.copy(), sortedConfig.copy().setIgnoredPropNames(Long.class, null));

        // Every inherited JsonXmlSerConfig / SerializationConfig field must participate in equals/hashCode.
        final XmlSerConfig base = new XmlSerConfig();
        assertConfigDifferentAndRestored(base, new XmlSerConfig().setPrettyFormat(true), base.copy().setPrettyFormat(true));
        assertConfigDifferentAndRestored(base, new XmlSerConfig().setDateTimeFormat(DateTimeFormat.ISO_8601_DATE_TIME),
                base.copy().setDateTimeFormat(DateTimeFormat.ISO_8601_DATE_TIME));
        assertConfigDifferentAndRestored(base, new XmlSerConfig().setExclusion(Exclusion.NONE), base.copy().setExclusion(Exclusion.NONE));
        assertConfigDifferentAndRestored(base, new XmlSerConfig().setSkipTransientField(false), base.copy().setSkipTransientField(false));
        assertConfigDifferentAndRestored(base, new XmlSerConfig().setWriteLongAsString(true), base.copy().setWriteLongAsString(true));
        assertConfigDifferentAndRestored(base, new XmlSerConfig().setWriteNullStringAsEmpty(true), base.copy().setWriteNullStringAsEmpty(true));
        assertConfigDifferentAndRestored(base, new XmlSerConfig().setWriteNullNumberAsZero(true), base.copy().setWriteNullNumberAsZero(true));
        assertConfigDifferentAndRestored(base, new XmlSerConfig().setWriteNullBooleanAsFalse(true), base.copy().setWriteNullBooleanAsFalse(true));
        assertConfigDifferentAndRestored(base, new XmlSerConfig().setWriteBigDecimalAsPlain(true), base.copy().setWriteBigDecimalAsPlain(true));
        assertConfigDifferentAndRestored(base, new XmlSerConfig().setCircularReferenceSupported(true), base.copy().setCircularReferenceSupported(true));
        assertConfigDifferentAndRestored(base, new XmlSerConfig().setFailOnEmptyBean(false), base.copy().setFailOnEmptyBean(false));
        assertConfigDifferentAndRestored(base, new XmlSerConfig().setIndentation("  "), base.copy().setIndentation("  "));
        assertConfigDifferentAndRestored(base, new XmlSerConfig().setPropNamingPolicy(NamingPolicy.SNAKE_CASE),
                base.copy().setPropNamingPolicy(NamingPolicy.SNAKE_CASE));
    }

    private static void assertConfigEquivalent(final XmlSerConfig... configs) {
        for (final XmlSerConfig left : configs) {
            for (final XmlSerConfig right : configs) {
                assertEquals(left, right);
                assertEquals(left.hashCode(), right.hashCode());
            }
        }
    }

    private static void assertConfigDifferent(final XmlSerConfig left, final XmlSerConfig right) {
        assertNotEquals(left, right);
        assertNotEquals(right, left);
    }

    private static void assertConfigDifferentAndRestored(final XmlSerConfig base, final XmlSerConfig modified, final XmlSerConfig matching) {
        assertConfigDifferent(base, modified);
        assertConfigEquivalent(modified, matching);
    }

    // ---- Test model classes ----

    public interface Wave2BMarked {
        int number();
    }

    public static class Wave2BCode implements Wave2BMarked {
        private final int number;

        public Wave2BCode(final int number) {
            this.number = number;
        }

        @Override
        public int number() {
            return number;
        }

        @Override
        public boolean equals(final Object obj) {
            return obj instanceof Wave2BCode other && number == other.number;
        }

        @Override
        public int hashCode() {
            return Integer.hashCode(number);
        }
    }

    public static final class Wave2BSale extends Wave2BCode {
        public Wave2BSale(final int number) {
            super(number);
        }
    }

    public static final class Wave2BRegular extends Wave2BCode {
        public Wave2BRegular(final int number) {
            super(number);
        }
    }

    public record Wave2BNumbered(int id) {
    }

    public static final class Wave2BNumberedList extends ArrayList<Wave2BNumbered> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Wave2BNumberedMap extends LinkedHashMap<String, Wave2BNumbered> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Wave2BPairList extends ArrayList<Pair<String, Long>> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Wave2BSaleList extends ArrayList<Wave2BSale> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Wave2BCodeList extends ArrayList<Wave2BCode> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Wave2BCodeCodeMap extends LinkedHashMap<Wave2BCode, Wave2BCode> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Wave2BCodeMap extends LinkedHashMap<String, Wave2BCode> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Wave2BCodeKeyMap extends LinkedHashMap<Wave2BCode, String> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Wave2BCodePlainMapList extends ArrayList<Map<String, Wave2BCode>> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Wave2BMarkedGroups extends ArrayList<List<Wave2BMarked>> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Wave2BMarkedListArrayGroups extends ArrayList<List<Wave2BMarked>[]> {
        private static final long serialVersionUID = 1L;
    }

    public static final class SubtypeContainerBean {
        public Map<String, Wave2BMarked> markedValueMap;
        public Map<Wave2BMarked, String> markedKeyMap;
        public Map<String, Wave2BMarked>[] mapArray;
        public List<Map<String, Wave2BMarked>> mapList;
    }

    public static final class Wave2BGroups extends ArrayList<List<Wave2BCode>> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Wave2BHistory extends LinkedHashMap<Wave2BCode, Holder<Wave2BCode>> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Wave2BStringCodeMap extends LinkedHashMap<String, Wave2BCode> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Wave2BNullKey {
    }

    public static final class Wave2BMarkedArrayList extends ArrayList<Wave2BMarked[]> {
        private static final long serialVersionUID = 1L;
    }

    public static final class AbstractArraySlotsBean {
        public Wave2BMarkedArrayList listOfArrays;
        public Map<String, Wave2BMarked[]> mapValArrays;
        public Map<Wave2BMarked[], String> mapKeyArrays;
        public Map<String, Wave2BCode[]> concreteCodeArrays;
    }

    public static final class StandardCovariantMapBean {
        public Map<String, Wave2BMarked[]> arrays;
        public Map<String, List<Wave2BMarked>> lists;
    }

    public static final class WildcardHolderBean {
        public Optional<? extends Holder<String>> optHolder;
        public u.Optional<? extends Holder<String>> abacusOptHolder;
        public u.Nullable<? extends Holder<String>> nullableHolder;
        public Optional<? extends Holder<String>> nonNullHolder;
        public Optional<? extends Holder<WildcardHolderBean>> cyclicHolder;
    }

    public static final class WildcardTemporalBean {
        public Optional<? extends Instant> instant;
        public Optional<? extends Date> date;
        public Optional<? extends OffsetDateTime> offsetDateTime;
        public Optional<? extends XMLGregorianCalendar> xmlCalendar;
        public Optional<? extends Holder<Instant>> holderInstant;
        public Optional<? extends Holder<Pair<String, String>>> holderPair;
    }

    public static final class OpenObjectBean {
        public Object value;
    }

    public static final class PolymorphicNumberedBean {
        public Map<String, Map<String, Wave2BNumbered>> nested;
    }

    public static final class WildcardContainerBean {
        public List<?> wildcardList;
        public Map<?, ?> wildcardMap;
        public Map<String, ?> wildcardValueMap;
        public Map<Wave2BCode, ?> wildcardValueNamedKeyMap;
        public Map<?, Wave2BCode> wildcardKeyNamedValueMap;
        public Map<Wave2BCode, List<Object>> nestedUntypedList;
    }

    public static final class OptionalBaseMapValueBean {
        public Map<String, Optional<Wave2BCode>> previews;
    }

    public static final class NullKeyMapBean {
        public Map<Wave2BNullKey, String> entries;
    }

    public interface Wave2BCalKey {
        String xmlText();
    }

    public static final class CustomTemporalHolderBean {
        public Map<Holder<Wave2BCalKey>, String> byCalKey;
    }

    /**
     * Subclass of {@link XMLGregorianCalendar} implementing {@link Wave2BCalKey} without its own registered
     * handler, so {@code Type.of(Wave2BSubXmlCal.class)} resolves to the built-in {@code XMLGregorianCalendarType}.
     */
    public static final class Wave2BSubXmlCal extends XMLGregorianCalendar implements Wave2BCalKey {
        private final XMLGregorianCalendar delegate;

        public Wave2BSubXmlCal(final XMLGregorianCalendar delegate) {
            this.delegate = Objects.requireNonNull(delegate);
        }

        @Override
        public String xmlText() {
            return delegate.toXMLFormat();
        }

        @Override
        public void clear() {
            delegate.clear();
        }

        @Override
        public void reset() {
            delegate.reset();
        }

        @Override
        public void setYear(final BigInteger year) {
            delegate.setYear(year);
        }

        @Override
        public void setYear(final int year) {
            delegate.setYear(year);
        }

        @Override
        public void setMonth(final int month) {
            delegate.setMonth(month);
        }

        @Override
        public void setDay(final int day) {
            delegate.setDay(day);
        }

        @Override
        public void setTimezone(final int offset) {
            delegate.setTimezone(offset);
        }

        @Override
        public void setHour(final int hour) {
            delegate.setHour(hour);
        }

        @Override
        public void setMinute(final int minute) {
            delegate.setMinute(minute);
        }

        @Override
        public void setSecond(final int second) {
            delegate.setSecond(second);
        }

        @Override
        public void setMillisecond(final int millisecond) {
            delegate.setMillisecond(millisecond);
        }

        @Override
        public void setFractionalSecond(final BigDecimal fractional) {
            delegate.setFractionalSecond(fractional);
        }

        @Override
        public BigInteger getEon() {
            return delegate.getEon();
        }

        @Override
        public int getYear() {
            return delegate.getYear();
        }

        @Override
        public BigInteger getEonAndYear() {
            return delegate.getEonAndYear();
        }

        @Override
        public int getMonth() {
            return delegate.getMonth();
        }

        @Override
        public int getDay() {
            return delegate.getDay();
        }

        @Override
        public int getTimezone() {
            return delegate.getTimezone();
        }

        @Override
        public int getHour() {
            return delegate.getHour();
        }

        @Override
        public int getMinute() {
            return delegate.getMinute();
        }

        @Override
        public int getSecond() {
            return delegate.getSecond();
        }

        @Override
        public BigDecimal getFractionalSecond() {
            return delegate.getFractionalSecond();
        }

        @Override
        public int compare(final XMLGregorianCalendar xmlGregorianCalendar) {
            return delegate.compare(xmlGregorianCalendar);
        }

        @Override
        public XMLGregorianCalendar normalize() {
            return delegate.normalize();
        }

        @Override
        public String toXMLFormat() {
            return delegate.toXMLFormat();
        }

        @Override
        public QName getXMLSchemaType() {
            return delegate.getXMLSchemaType();
        }

        @Override
        public boolean isValid() {
            return delegate.isValid();
        }

        @Override
        public void add(final Duration duration) {
            delegate.add(duration);
        }

        @Override
        public GregorianCalendar toGregorianCalendar() {
            return delegate.toGregorianCalendar();
        }

        @Override
        public GregorianCalendar toGregorianCalendar(final TimeZone timezone, final Locale aLocale, final XMLGregorianCalendar defaults) {
            return delegate.toGregorianCalendar(timezone, aLocale, defaults);
        }

        @Override
        public TimeZone getTimeZone(final int defaultZoneoffset) {
            return delegate.getTimeZone(defaultZoneoffset);
        }

        @Override
        public boolean equals(final Object obj) {
            return obj instanceof Wave2BSubXmlCal other && delegate.equals(other.delegate);
        }

        @Override
        public int hashCode() {
            return delegate.hashCode();
        }

        @Override
        public Object clone() {
            return new Wave2BSubXmlCal((XMLGregorianCalendar) delegate.clone());
        }
    }

    private static final class StubTextStreamReader extends StreamReaderDelegate {
        private final int[] events;
        private final String[] texts;
        private int index;

        StubTextStreamReader(final int[] events, final String[] texts) {
            this.events = events;
            this.texts = texts;
        }

        @Override
        public int getEventType() {
            return events[index];
        }

        @Override
        public int next() throws XMLStreamException {
            if (index + 1 >= events.length) {
                throw new XMLStreamException("No more events");
            }
            return events[++index];
        }

        @Override
        public String getText() {
            return texts[index];
        }

        @Override
        public char[] getTextCharacters() {
            final String text = texts[index];
            return text == null ? new char[0] : text.toCharArray();
        }

        @Override
        public int getTextStart() {
            return 0;
        }

        @Override
        public int getTextLength() {
            final String text = texts[index];
            return text == null ? 0 : text.length();
        }
    }
}

/**
 * Pure JDK model loaded in an isolated {@link URLClassLoader} so it never collides with global type registrations.
 */
final class Wave2BIsolatedModel {
    public enum Status {
        ACTIVE, INACTIVE
    }
}
