package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.io.IOException;
import java.lang.reflect.ParameterizedType;
import java.math.BigDecimal;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.util.AbstractMap.SimpleEntry;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import javax.xml.datatype.DatatypeFactory;
import javax.xml.datatype.XMLGregorianCalendar;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.annotation.JsonXmlCreator;
import com.landawn.abacus.annotation.JsonXmlField;
import com.landawn.abacus.annotation.JsonXmlValue;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.parser.JsonParser;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.ParserFactory;
import com.landawn.abacus.parser.XmlParser;
import com.landawn.abacus.parser.XmlSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.BufferedXmlWriter;
import com.landawn.abacus.util.DateTimeFormat;
import com.landawn.abacus.util.Fraction;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.ImmutableList;
import com.landawn.abacus.util.ImmutableSet;
import com.landawn.abacus.util.Indexed;
import com.landawn.abacus.util.ListMultimap;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.MutableLong;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.Sheet;
import com.landawn.abacus.util.Timed;
import com.landawn.abacus.util.Tuple;
import com.landawn.abacus.util.Tuple.Tuple1;
import com.landawn.abacus.util.Tuple.Tuple2;
import com.landawn.abacus.util.TypeReference;
import com.landawn.abacus.util.u;

@Tag("unit")
public class TypeWave2AFixTest extends TestBase {

    // ==================== #14: Cyclic serializable CollectionType ====================

    public static final class TupleListWrapper {
        @JsonXmlValue
        public final List<Tuple2<Object, String>> items;

        private TupleListWrapper(final List<Tuple2<Object, String>> items) {
            this.items = items;
        }

        @JsonXmlCreator
        public static TupleListWrapper of(final List<Tuple2<Object, String>> items) {
            return new TupleListWrapper(items);
        }
    }

    public static class HolderBean {
        public Holder<List<u.Optional<Object>>> optList;
        public Holder<List<Pair<Object, String>>> pairList;
        public Holder<List<Tuple2<Object, String>>> tupleList;
        @JsonXmlField(isJsonRawValue = true)
        public TupleListWrapper rawTuples;
    }

    @Test
    public void testSerializableCollectionTypeTracksActiveCycles() throws IOException {
        final JsonSerConfig cyclicJson = JsonSerConfig.create().setCircularReferenceSupported(true);
        final XmlSerConfig cyclicXml = XmlSerConfig.create().setCircularReferenceSupported(true);

        // 1. List<Optional<Object>>
        final List<u.Optional<Object>> optList = new ArrayList<>();
        optList.add(u.Optional.of(optList));
        final Type<List<u.Optional<Object>>> optListType = Type.of("List<Optional<Object>>");
        assertTrue(optListType.isSerializable());
        assertEquals("[null]", N.toJson(optList, cyclicJson));
        assertEquals("[null]", serializeToJson(optListType, optList, cyclicJson));
        assertEquals("[null]", serializeToXml(optListType, optList, cyclicXml));
        assertThrows(ParsingException.class, () -> optListType.stringOf(optList));

        // 2. List<Nullable<Object>> and List<Holder<Object>>
        final List<u.Nullable<Object>> nullableList = new ArrayList<>();
        nullableList.add(u.Nullable.of(nullableList));
        assertEquals("[null]", serializeToJson(Type.of("List<Nullable<Object>>"), nullableList, cyclicJson));

        final List<Holder<Object>> holderList = new ArrayList<>();
        holderList.add(Holder.of(holderList));
        assertEquals("[null]", serializeToJson(Type.of("List<Holder<Object>>"), holderList, cyclicJson));

        // 3. List<Tuple1<Object>>, List<Tuple2<Object, String>>, List<Pair<Object, String>>, List<Indexed<Object>>, List<Timed<Object>>
        final List<Tuple1<Object>> t1List = new ArrayList<>();
        t1List.add(Tuple.of(t1List));
        assertEquals("[[null]]", serializeToJson(Type.of("List<Tuple1<Object>>"), t1List, cyclicJson));

        final List<Tuple2<Object, String>> t2List = new ArrayList<>();
        t2List.add(Tuple.of(t2List, "tail"));
        final Type<List<Tuple2<Object, String>>> t2ListType = Type.of("List<Tuple2<Object, String>>");
        assertEquals("[[null, \"tail\"]]", N.toJson(t2List, cyclicJson));
        assertEquals("[[null, \"tail\"]]", serializeToJson(t2ListType, t2List, cyclicJson));

        final List<Pair<Object, String>> pairList = new ArrayList<>();
        pairList.add(Pair.of(pairList, "tail"));
        final Type<List<Pair<Object, String>>> pairListType = Type.of("List<Pair<Object, String>>");
        assertEquals("[[null, \"tail\"]]", N.toJson(pairList, cyclicJson));
        assertEquals("[[null, \"tail\"]]", serializeToJson(pairListType, pairList, cyclicJson));

        final List<Indexed<Object>> idxList = new ArrayList<>();
        idxList.add(Indexed.of(idxList, 3));
        assertEquals("[[3, null]]", serializeToJson(Type.of("List<Indexed<Object>>"), idxList, cyclicJson));

        final List<Timed<Object>> timedList = new ArrayList<>();
        timedList.add(Timed.of(timedList, 9L));
        assertEquals("[[9, null]]", serializeToJson(Type.of("List<Timed<Object>>"), timedList, cyclicJson));

        // 4. Nested List<List<Optional<Object>>>
        final List<List<u.Optional<Object>>> nested = new ArrayList<>();
        final List<u.Optional<Object>> inner = new ArrayList<>();
        inner.add(u.Optional.of(nested));
        nested.add(inner);
        assertEquals("[[null]]", serializeToJson(Type.of("List<List<Optional<Object>>>"), nested, cyclicJson));

        // 5. Through bean Holder fields & @JsonXmlField(isJsonRawValue = true) in JSON and XML
        final HolderBean bean = new HolderBean();
        bean.optList = Holder.of(optList);
        bean.pairList = Holder.of(pairList);
        bean.tupleList = Holder.of(t2List);
        bean.rawTuples = TupleListWrapper.of(t2List);

        final String json = N.toJson(bean, cyclicJson);
        assertEquals("{\"optList\": [null], \"pairList\": [[null, \"tail\"]], \"tupleList\": [[null, \"tail\"]], \"rawTuples\": [[null, \"tail\"]]}", json);

        for (final XmlParser xmlParser : List.of(ParserFactory.createXmlParser(), ParserFactory.createAbacusXmlParser())) {
            final String xml = xmlParser.serialize(bean, cyclicXml);
            assertTrue(xml.contains("<optList>[null]</optList>"), xml);
            assertTrue(xml.contains("<pairList>[[null, &quot;tail&quot;]]</pairList>"), xml);
            assertTrue(xml.contains("<tupleList>[[null, &quot;tail&quot;]]</tupleList>"), xml);
            assertTrue(xml.contains("<rawTuples>[[null, \"tail\"]]</rawTuples>"), xml);
        }

        // 6. Scalar collections still honor null-substitution flags even with circularReferenceSupported=true
        final JsonSerConfig nullSubConfig = JsonSerConfig.create()
                .setCircularReferenceSupported(true)
                .setWriteNullNumberAsZero(true)
                .setWriteNullStringAsEmpty(true);
        assertEquals("[1, 0]", serializeToJson(Type.of("List<Integer>"), Arrays.asList(1, null), nullSubConfig));
        assertEquals("[\"a\", \"\"]", serializeToJson(Type.of("List<String>"), Arrays.asList("a", null), nullSubConfig));
    }

    // ==================== Pass-2 #1: Cyclic serializable ObjectArrayType ====================

    public static final class TupleArrayWrapper {
        @JsonXmlValue
        public final Tuple2<Object, String>[] items;

        private TupleArrayWrapper(final Tuple2<Object, String>[] items) {
            this.items = items;
        }

        @JsonXmlCreator
        public static TupleArrayWrapper of(final Tuple2<Object, String>[] items) {
            return new TupleArrayWrapper(items);
        }
    }

    public static class ArrayHolderBean {
        public Holder<u.Optional<Object>[]> optArray;
        public Holder<Pair<Object, String>[]> pairArray;
        public Holder<Tuple2<Object, String>[]> tupleArray;
        @JsonXmlField(isJsonRawValue = true)
        public TupleArrayWrapper rawTuples;
    }

    @Test
    @SuppressWarnings("unchecked")
    public void testSerializableObjectArrayTypeTracksActiveCycles() throws IOException {
        final JsonSerConfig cyclicJson = JsonSerConfig.create().setCircularReferenceSupported(true);
        final XmlSerConfig cyclicXml = XmlSerConfig.create().setCircularReferenceSupported(true);

        // 1. Optional<Object>[]
        final u.Optional<Object>[] optArray = new u.Optional[1];
        optArray[0] = u.Optional.of(optArray);
        final Type<u.Optional<Object>[]> optArrayType = Type.of("Optional<Object>[]");
        assertTrue(optArrayType.isSerializable());
        assertEquals("[null]", N.toJson(optArray, cyclicJson));
        assertEquals("[null]", serializeToJson(optArrayType, optArray, cyclicJson));
        assertEquals("[null]", serializeToXml(optArrayType, optArray, cyclicXml));
        assertThrows(ParsingException.class, () -> optArrayType.stringOf(optArray));

        // A failed write must release the active path. Siblings can share a nested array.
        final Object[] shared = { 42 };
        optArray[0] = u.Optional.of(new Object[] { shared, shared });
        assertEquals("[[[42], [42]]]", optArrayType.stringOf(optArray));
        optArray[0] = u.Optional.of(optArray);

        // 2. Holder<Object>[]
        final Holder<Object>[] holderArray = new Holder[1];
        holderArray[0] = Holder.of(holderArray);
        final Type<Holder<Object>[]> holderArrayType = Type.of("Holder<Object>[]");
        assertTrue(holderArrayType.isSerializable());
        assertEquals("[null]", N.toJson(holderArray, cyclicJson));
        assertEquals("[null]", serializeToJson(holderArrayType, holderArray, cyclicJson));
        assertEquals("[null]", serializeToXml(holderArrayType, holderArray, cyclicXml));

        // 3. Tuple2<Object, String>[] and Pair<Object, String>[]
        final Tuple2<Object, String>[] t2Array = new Tuple2[1];
        t2Array[0] = Tuple.of(t2Array, "tail");
        final Type<Tuple2<Object, String>[]> t2ArrayType = Type.of("Tuple2<Object, String>[]");
        assertTrue(t2ArrayType.isSerializable());
        assertEquals("[[null, \"tail\"]]", N.toJson(t2Array, cyclicJson));
        assertEquals("[[null, \"tail\"]]", serializeToJson(t2ArrayType, t2Array, cyclicJson));
        assertEquals("[[null, &quot;tail&quot;]]", serializeToXml(t2ArrayType, t2Array, cyclicXml));

        final Pair<Object, String>[] pairArray = new Pair[1];
        pairArray[0] = Pair.of(pairArray, "tail");
        final Type<Pair<Object, String>[]> pairArrayType = Type.of("Pair<Object, String>[]");
        assertTrue(pairArrayType.isSerializable());
        assertEquals("[[null, \"tail\"]]", N.toJson(pairArray, cyclicJson));
        assertEquals("[[null, \"tail\"]]", serializeToJson(pairArrayType, pairArray, cyclicJson));
        assertEquals("[[null, &quot;tail&quot;]]", serializeToXml(pairArrayType, pairArray, cyclicXml));

        // 4. Through bean Holder fields & @JsonXmlField(isJsonRawValue = true) in JSON and XML
        final ArrayHolderBean bean = new ArrayHolderBean();
        bean.optArray = Holder.of(optArray);
        bean.pairArray = Holder.of(pairArray);
        bean.tupleArray = Holder.of(t2Array);
        bean.rawTuples = TupleArrayWrapper.of(t2Array);

        final String json = N.toJson(bean, cyclicJson);
        assertEquals("{\"optArray\": [null], \"pairArray\": [[null, \"tail\"]], \"tupleArray\": [[null, \"tail\"]], \"rawTuples\": [[null, \"tail\"]]}", json);

        for (final XmlParser xmlParser : List.of(ParserFactory.createXmlParser(), ParserFactory.createAbacusXmlParser())) {
            final String xml = xmlParser.serialize(bean, cyclicXml);
            assertTrue(xml.contains("<optArray>[null]</optArray>"), xml);
            assertTrue(xml.contains("<pairArray>[[null, &quot;tail&quot;]]</pairArray>"), xml);
            assertTrue(xml.contains("<tupleArray>[[null, &quot;tail&quot;]]</tupleArray>"), xml);
            assertTrue(xml.contains("<rawTuples>[[null, \"tail\"]]</rawTuples>"), xml);
        }

        // 5. Scalar object arrays still honor null-substitution flags with circularReferenceSupported=true
        final JsonSerConfig nullSubConfig = JsonSerConfig.create()
                .setCircularReferenceSupported(true)
                .setWriteNullNumberAsZero(true)
                .setWriteNullStringAsEmpty(true);
        assertEquals("[1, 0]", serializeToJson(Type.of(Integer[].class), new Integer[] { 1, null }, nullSubConfig));
        assertEquals("[\"a\", \"\"]", serializeToJson(Type.of(String[].class), new String[] { "a", null }, nullSubConfig));
    }

    // ==================== Pass-2 #5: ImmutableListType & ImmutableSetType writeRawJson ====================

    public static final class ImmutableTupleListWrapper {
        @JsonXmlValue
        public final ImmutableList<Tuple2<Object, String>> items;

        private ImmutableTupleListWrapper(final ImmutableList<Tuple2<Object, String>> items) {
            this.items = items;
        }

        @JsonXmlCreator
        public static ImmutableTupleListWrapper of(final ImmutableList<Tuple2<Object, String>> items) {
            return new ImmutableTupleListWrapper(items);
        }
    }

    public static final class ImmutableTupleSetWrapper {
        @JsonXmlValue
        public final ImmutableSet<Tuple2<Object, String>> items;

        private ImmutableTupleSetWrapper(final ImmutableSet<Tuple2<Object, String>> items) {
            this.items = items;
        }

        @JsonXmlCreator
        public static ImmutableTupleSetWrapper of(final ImmutableSet<Tuple2<Object, String>> items) {
            return new ImmutableTupleSetWrapper(items);
        }
    }

    public static final class ImmutableNullableListWrapper {
        @JsonXmlValue
        public final ImmutableList<u.Nullable<String>> items;

        private ImmutableNullableListWrapper(final ImmutableList<u.Nullable<String>> items) {
            this.items = items;
        }

        @JsonXmlCreator
        public static ImmutableNullableListWrapper of(final ImmutableList<u.Nullable<String>> items) {
            return new ImmutableNullableListWrapper(items);
        }
    }

    public static final class ImmutableNullableSetWrapper {
        @JsonXmlValue
        public final ImmutableSet<u.Nullable<String>> items;

        private ImmutableNullableSetWrapper(final ImmutableSet<u.Nullable<String>> items) {
            this.items = items;
        }

        @JsonXmlCreator
        public static ImmutableNullableSetWrapper of(final ImmutableSet<u.Nullable<String>> items) {
            return new ImmutableNullableSetWrapper(items);
        }
    }

    public static class RawImmutableBean {
        @JsonXmlField(isJsonRawValue = true)
        public ImmutableTupleListWrapper rawList;
        @JsonXmlField(isJsonRawValue = true)
        public ImmutableTupleSetWrapper rawSet;
    }

    public static class RawImmutableNullableListBean {
        @JsonXmlField(isJsonRawValue = true)
        public ImmutableNullableListWrapper rawList;
    }

    public static class RawImmutableNullableSetBean {
        @JsonXmlField(isJsonRawValue = true)
        public ImmutableNullableSetWrapper rawSet;
    }

    @Test
    public void testImmutableListAndSetWriteRawJsonTracksCyclesAndRejectsXmlPresentNull() {
        final JsonSerConfig cyclicJson = JsonSerConfig.create().setCircularReferenceSupported(true);
        final XmlSerConfig cyclicXml = XmlSerConfig.create().setCircularReferenceSupported(true);

        final List<Tuple2<Object, String>> backingList = new ArrayList<>();
        final ImmutableList<Tuple2<Object, String>> cyclicList = ImmutableList.wrap(backingList);
        backingList.add(Tuple.of(cyclicList, "tail"));

        final Set<Tuple2<Object, String>> backingSet = new LinkedHashSet<>();
        final ImmutableSet<Tuple2<Object, String>> cyclicSet = ImmutableSet.wrap(backingSet);
        backingSet.add(Tuple.of(cyclicSet, "tail"));

        final RawImmutableBean bean = new RawImmutableBean();
        bean.rawList = ImmutableTupleListWrapper.of(cyclicList);
        bean.rawSet = ImmutableTupleSetWrapper.of(cyclicSet);

        assertEquals("{\"rawList\": [[null, \"tail\"]], \"rawSet\": [[null, \"tail\"]]}", N.toJson(bean, cyclicJson));
        assertThrows(ParsingException.class, () -> N.toJson(bean));

        for (final XmlParser xmlParser : List.of(ParserFactory.createXmlParser(), ParserFactory.createAbacusXmlParser())) {
            final String xml = xmlParser.serialize(bean, cyclicXml);
            assertTrue(xml.contains("<rawList>[[null, \"tail\"]]</rawList>"), xml);
            assertTrue(xml.contains("<rawSet>[[null, \"tail\"]]</rawSet>"), xml);
        }

        // XML raw-JSON must reject present-null Nullable values inside ImmutableList and ImmutableSet.
        final RawImmutableNullableListBean nullableListBean = new RawImmutableNullableListBean();
        nullableListBean.rawList = ImmutableNullableListWrapper.of(ImmutableList.of(u.Nullable.of(null)));

        final RawImmutableNullableSetBean nullableSetBean = new RawImmutableNullableSetBean();
        nullableSetBean.rawSet = ImmutableNullableSetWrapper.of(ImmutableSet.of(u.Nullable.of(null)));

        for (final XmlParser xmlParser : List.of(ParserFactory.createXmlParser(), ParserFactory.createAbacusXmlParser())) {
            assertThrows(ParsingException.class, () -> xmlParser.serialize(nullableListBean));
            assertThrows(ParsingException.class, () -> xmlParser.serialize(nullableSetBean));
        }
    }

    // ==================== #15: Structured @JsonXmlValue enum keys under noStringQuotation() ====================

    public enum MapPayloadEnumKey {
        ALPHA;

        @JsonXmlValue
        public Map<String, Integer> payload() {
            return Map.of("k", 1);
        }

        @JsonXmlCreator
        public static MapPayloadEnumKey of(final Map<String, Integer> payload) {
            return Map.of("k", 1).equals(payload) ? ALPHA : null;
        }
    }

    public enum ArrayPayloadEnumKey {
        BETA;

        @JsonXmlValue
        public String[] parts() {
            return new String[] { "a\"b", "c\\d" };
        }

        @JsonXmlCreator
        public static ArrayPayloadEnumKey of(final String[] parts) {
            return Arrays.equals(BETA.parts(), parts) ? BETA : null;
        }
    }

    public enum PlainBracketAliasEnumKey {
        @JsonXmlField(name = "[x\\y]")
        BRACKETED, @JsonXmlField(name = "{p\\q}")
        BRACED
    }

    public enum ObjectPayloadEnumKey {
        MAP_KEY, BRACKETED_STRING_KEY;

        static int payloadCalls;

        @JsonXmlValue
        public Object payload() {
            payloadCalls++;
            return this == MAP_KEY ? Map.of("k", "a\"b\\c") : "[x\\y]";
        }

        @JsonXmlCreator
        public static ObjectPayloadEnumKey of(final Object value) {
            if (Map.of("k", "a\"b\\c").equals(value) || "{\"k\": \"a\\\"b\\\\c\"}".equals(value)) {
                return MAP_KEY;
            }
            if ("[x\\y]".equals(value)) {
                return BRACKETED_STRING_KEY;
            }
            return null;
        }
    }

    @Test
    @SuppressWarnings("deprecation")
    public void testSerializeEnumKeyStructuredValuesUnderNoStringQuotation() throws IOException {
        final JsonParser parser = ParserFactory.createJsonParser();
        final JsonSerConfig noQuote = JsonSerConfig.create().noStringQuotation();
        final JsonSerConfig noQuoteUnquotedKey = JsonSerConfig.create().noStringQuotation().setQuoteMapKey(false);

        // Structured Map @JsonXmlValue enum key must remain valid JSON under noStringQuotation()
        final Map<MapPayloadEnumKey, Integer> mapKeyMap = Map.of(MapPayloadEnumKey.ALPHA, 7);
        for (final JsonSerConfig cfg : List.of(noQuote, noQuoteUnquotedKey)) {
            final String json = parser.serialize(mapKeyMap, cfg);
            final Map<?, ?> parsedRaw = parser.deserialize(json, Map.class);
            assertEquals(1, parsedRaw.size(), json);
            assertEquals(7, parsedRaw.values().iterator().next(), json);
            assertEquals(mapKeyMap, parser.deserialize(json, new TypeReference<Map<MapPayloadEnumKey, Integer>>() {
            }.type()));

            final Type<Map.Entry<MapPayloadEnumKey, Integer>> entryType = Type.of(new TypeReference<Map.Entry<MapPayloadEnumKey, Integer>>() {
            });
            final String entryJson = serializeToJson(entryType, new SimpleEntry<>(MapPayloadEnumKey.ALPHA, 7), cfg);
            assertEquals(Map.entry(MapPayloadEnumKey.ALPHA, 7), entryType.valueOf(entryJson));
        }

        // Structured String[] @JsonXmlValue with quotes/backslashes must not lose an escape layer
        final Map<ArrayPayloadEnumKey, Integer> arrayKeyMap = Map.of(ArrayPayloadEnumKey.BETA, 9);
        final String arrayJson = parser.serialize(arrayKeyMap, noQuote);
        final Map<?, ?> parsedArrayRaw = parser.deserialize(arrayJson, Map.class);
        assertEquals(1, parsedArrayRaw.size(), arrayJson);
        assertEquals(9, parsedArrayRaw.values().iterator().next(), arrayJson);

        // Plain string enum alias starting with '[' or '{' and containing '\\' must NOT be double-escaped
        final Type<Map<PlainBracketAliasEnumKey, Integer>> plainType = Type.of(new TypeReference<Map<PlainBracketAliasEnumKey, Integer>>() {
        });
        for (final PlainBracketAliasEnumKey key : PlainBracketAliasEnumKey.values()) {
            final Map<PlainBracketAliasEnumKey, Integer> m = Map.of(key, 3);
            final String json = parser.serialize(m, noQuote);
            assertEquals(m, parser.deserialize(json, plainType), json);
        }

        // Object-typed @JsonXmlValue enum returning Map or bracketed String with '\' under noStringQuotation()
        final Type<Map<ObjectPayloadEnumKey, Integer>> objectEnumMapType = Type.of(new TypeReference<Map<ObjectPayloadEnumKey, Integer>>() {
        });
        final Type<Map.Entry<ObjectPayloadEnumKey, Integer>> objectEnumEntryType = Type.of(new TypeReference<Map.Entry<ObjectPayloadEnumKey, Integer>>() {
        });
        for (final JsonSerConfig cfg : List.of(noQuote, noQuoteUnquotedKey)) {
            final Map<ObjectPayloadEnumKey, Integer> mapPayload = Map.of(ObjectPayloadEnumKey.MAP_KEY, 11);
            ObjectPayloadEnumKey.payloadCalls = 0;
            final String mapJson = parser.serialize(mapPayload, cfg);
            assertEquals(1, ObjectPayloadEnumKey.payloadCalls, mapJson);
            final Map<?, ?> parsedMapRaw = parser.deserialize(mapJson, Map.class);
            assertEquals(1, parsedMapRaw.size(), mapJson);
            assertEquals(11, parsedMapRaw.values().iterator().next(), mapJson);
            assertEquals(mapPayload, parser.deserialize(mapJson, objectEnumMapType), mapJson);

            final String mapEntryJson = serializeToJson(objectEnumEntryType, new SimpleEntry<>(ObjectPayloadEnumKey.MAP_KEY, 11), cfg);
            assertEquals(Map.entry(ObjectPayloadEnumKey.MAP_KEY, 11), objectEnumEntryType.valueOf(mapEntryJson), mapEntryJson);

            final Map<ObjectPayloadEnumKey, Integer> strPayload = Map.of(ObjectPayloadEnumKey.BRACKETED_STRING_KEY, 13);
            ObjectPayloadEnumKey.payloadCalls = 0;
            final String strJson = parser.serialize(strPayload, cfg);
            assertEquals(1, ObjectPayloadEnumKey.payloadCalls, strJson);
            final Map<?, ?> parsedStrRaw = parser.deserialize(strJson, Map.class);
            assertEquals(Map.of("[x\\y]", 13), parsedStrRaw, strJson);
            assertEquals(strPayload, parser.deserialize(strJson, objectEnumMapType), strJson);

            final String strEntryJson = serializeToJson(objectEnumEntryType, new SimpleEntry<>(ObjectPayloadEnumKey.BRACKETED_STRING_KEY, 13), cfg);
            assertEquals(Map.entry(ObjectPayloadEnumKey.BRACKETED_STRING_KEY, 13), objectEnumEntryType.valueOf(strEntryJson), strEntryJson);
        }
    }

    // ==================== #166: MapEntryType Number-slot & Fraction key handling ====================

    @Test
    public void testMapEntryNumberSlotAndFractionKeys() throws IOException {
        final JsonParser parser = ParserFactory.createJsonParser();
        final Type<Map.Entry<Number, String>> numberEntryType = Type.of(new TypeReference<Map.Entry<Number, String>>() {
        });
        final Type<Map.Entry<? extends Number, String>> wildcardNumberEntryType = Type.of(new TypeReference<Map.Entry<? extends Number, String>>() {
        });
        final Type<Map.Entry<Fraction, String>> fractionEntryType = Type.of(new TypeReference<Map.Entry<Fraction, String>>() {
        });

        // 1. BigDecimal with writeBigDecimalAsPlain(true)
        final JsonSerConfig plainDecimal = JsonSerConfig.create().setWriteBigDecimalAsPlain(true);
        final BigDecimal scientific = new BigDecimal("1E+3");
        assertEquals("{\"1000\": \"x\"}", parser.serialize(Map.<Number, String> of(scientific, "x"), plainDecimal));
        assertEquals("{\"1000\":\"x\"}", serializeToJson(numberEntryType, new SimpleEntry<>(scientific, "x"), plainDecimal));
        assertEquals("{\"1000\":\"x\"}", serializeToJson(wildcardNumberEntryType, new SimpleEntry<>(scientific, "x"), plainDecimal));

        final JsonSerConfig plainDecimalUnquoted = plainDecimal.copy().setQuoteMapKey(false);
        assertEquals("{1000: \"x\"}", parser.serialize(Map.<Number, String> of(scientific, "x"), plainDecimalUnquoted));
        assertEquals("{1000:\"x\"}", serializeToJson(numberEntryType, new SimpleEntry<>(scientific, "x"), plainDecimalUnquoted));

        // 2. Long / AtomicLong / MutableLong with writeLongAsString(true) and quoteMapKey(false)
        final JsonSerConfig longAsStrUnquoted = JsonSerConfig.create().setWriteLongAsString(true).setQuoteMapKey(false);
        for (final Number longKey : List.of(5L, new AtomicLong(5L), MutableLong.of(5L))) {
            assertEquals("{\"5\": \"x\"}", parser.serialize(Map.<Number, String> of(longKey, "x"), longAsStrUnquoted));
            assertEquals("{\"5\":\"x\"}", serializeToJson(numberEntryType, new SimpleEntry<>(longKey, "x"), longAsStrUnquoted));
            assertEquals("{\"5\":\"x\"}", serializeToJson(wildcardNumberEntryType, new SimpleEntry<>(longKey, "x"), longAsStrUnquoted));
        }

        // 3. Fraction keys must ALWAYS be quoted even when quoteMapKey is false or config is null
        final Fraction half = Fraction.of(1, 2);
        final JsonSerConfig unquotedKeys = JsonSerConfig.create().setQuoteMapKey(false);
        assertEquals("{\"1/2\": \"x\"}", parser.serialize(Map.of(half, "x"), unquotedKeys));
        assertEquals("{\"1/2\": \"x\"}", parser.serialize(Map.<Number, String> of(half, "x"), unquotedKeys));
        assertEquals("{\"1/2\":\"x\"}", serializeToJson(fractionEntryType, new SimpleEntry<>(half, "x"), unquotedKeys));
        assertEquals("{\"1/2\":\"x\"}", serializeToJson(numberEntryType, new SimpleEntry<>(half, "x"), unquotedKeys));
        assertEquals("{\"1/2\":\"x\"}", serializeToJson(wildcardNumberEntryType, new SimpleEntry<>(half, "x"), unquotedKeys));
        assertEquals("{\"1/2\":x}", serializeToJson(fractionEntryType, new SimpleEntry<>(half, "x"), null));
    }

    // ==================== #16 & #95: ObjectArrayType 255-dim IAE & upperBound identity ====================

    @Test
    public void testObjectArrayType255DimensionOverflowThrowsIllegalArgumentException() throws ClassNotFoundException {
        final Class<?> max255DimIntArray = Class.forName("[".repeat(255) + "I");
        final Type<?> max255Type = TypeFactory.getType(max255DimIntArray);

        assertThrows(IllegalArgumentException.class, () -> new ObjectArrayType<>(max255Type));
        assertThrows(IllegalArgumentException.class, () -> TypeFactory.getType("Bytes" + "[]".repeat(255)));
        assertThrows(IllegalArgumentException.class, () -> TypeFactory.getType("Base64Encoded" + "[]".repeat(255)));
        assertThrows(IllegalArgumentException.class, () -> TypeFactory.getType("[".repeat(255) + "I[]"));
    }

    @Test
    public void testMaximumRankGenericArraysPreserveComponents() throws ClassNotFoundException {
        final ParameterizedType element = ReflectiveTypes.parameterized(List.class, new java.lang.reflect.Type[] { Double.class });
        java.lang.reflect.Type declaration = element;
        for (int i = 0; i < 255; i++) {
            declaration = ReflectiveTypes.array(declaration);
        }

        final Class<?> arrayClass = Class.forName("[".repeat(255) + "Ljava.util.List;");
        final Type<?> named = TypeFactory.getType("List<Double>" + " []".repeat(255));
        final Type<?> reflected = TypeFactory.getType(declaration);
        assertSame(reflected, TypeFactory.getType(declaration));
        final java.lang.reflect.Type invalid = ReflectiveTypes.array(declaration);
        assertThrows(IllegalArgumentException.class, () -> TypeFactory.getType(invalid));

        for (Type<?> type : List.of(named, reflected)) {
            assertSame(arrayClass, type.javaType());
            assertEquals(declaration, type.reflectType());
            for (int i = 0; i < 255; i++) {
                type = type.elementType();
            }
            assertSame(List.class, type.javaType());
            assertSame(Double.class, type.elementType().javaType());
        }
    }

    @Test
    public void testArrayRankCountsAliasDimensionsBeforePublishingComponents() {
        final String alias = "ByteArrayAlias" + System.nanoTime();
        TypeFactory.registerType(alias, byte[].class, Arrays::toString, value -> new byte[0]);

        assertThrows(IllegalArgumentException.class, () -> TypeFactory.getType(alias + "[]".repeat(255)));
        assertNull(TypeFactory.getTypeIfPresent(alias + "[]"));

        final Type<?> result = TypeFactory.getType(alias + "[][]");
        assertSame(byte[][][].class, result.javaType());
        assertSame(TypeFactory.getType(alias + "[]"), result.elementType());
        assertSame(TypeFactory.getType(alias), result.elementType().elementType());
    }

    @Test
    public void testNestedArraysKeepBothIsolatedLoaders() throws Exception {
        try (var first = isolatedModelLoader();
             var second = isolatedModelLoader()) {
            final Class<?> key = first.loadClass(Wave2AIsolatedModel.Item.class.getName());
            final Class<?> value = second.loadClass(Wave2AIsolatedModel.Item.class.getName());
            final ParameterizedType map = ReflectiveTypes.parameterized(Map.class, new java.lang.reflect.Type[] { key, value });
            final java.lang.reflect.Type declaration = ReflectiveTypes.array(ReflectiveTypes.array(ReflectiveTypes.array(map)));
            final Type<?> array = TypeFactory.getType(declaration);
            final Type<?> component = array.elementType().elementType().elementType();

            assertSame(declaration, array.reflectType());
            assertSame(key, component.parameterTypes().get(0).javaType());
            assertSame(value, component.parameterTypes().get(1).javaType());
        }
    }

    @Test
    public void testObjectArrayTypeResolveReflectTypePreservesIsolatedWildcardBound() throws Exception {
        try (var loader = isolatedModelLoader()) {
            final Class<?> isolatedItem = loader.loadClass(Wave2AIsolatedModel.Item.class.getName());
            final String uniqueWildcardBoundName = Wave2AIsolatedModel.OnlyIsolated.class.getCanonicalName();
            assertNull(TypeFactory.getTypeIfPresent(uniqueWildcardBoundName));

            final Class<?> onlyIsolated = loader.loadClass(Wave2AIsolatedModel.OnlyIsolated.class.getName());
            final Type<?> wildcardType = TypeFactory.getType(ReflectiveTypes.wildcard(onlyIsolated, null));
            final Type<?> arrayType = TypeFactory.buildArrayType(wildcardType);

            assertSame(onlyIsolated.arrayType(), arrayType.javaType());
            assertSame(onlyIsolated.arrayType(), arrayType.reflectType());
            assertSame(onlyIsolated, arrayType.elementType().javaType());
            // Must not re-parse wildcard bound by name and leak into global typePool
            assertNull(TypeFactory.getTypeIfPresent(uniqueWildcardBoundName));

            final Type<?> listWildcard = TypeFactory
                    .getType(ReflectiveTypes.parameterized(List.class, new java.lang.reflect.Type[] { ReflectiveTypes.wildcard(isolatedItem, null) }));
            final Type<?> listArray = TypeFactory.buildArrayType(listWildcard);
            assertTrue(listArray.reflectType() instanceof java.lang.reflect.GenericArrayType);
            final ParameterizedType comp = (ParameterizedType) ((java.lang.reflect.GenericArrayType) listArray.reflectType()).getGenericComponentType();
            final java.lang.reflect.WildcardType arg = (java.lang.reflect.WildcardType) comp.getActualTypeArguments()[0];
            assertSame(isolatedItem, arg.getUpperBounds()[0]);

            // Lower-bounded wildcard ? super OnlyIsolated and List<? super IsolatedItem>
            final String lowerWildcardName = "? super " + uniqueWildcardBoundName;
            final Type<?> lowerWildcardType = TypeFactory.getType(ReflectiveTypes.wildcard(Object.class, onlyIsolated));
            final Type<?> lowerArrayType = TypeFactory.buildArrayType(lowerWildcardType);
            assertSame(Object[].class, lowerArrayType.javaType());
            assertSame(Object[].class, lowerArrayType.reflectType());
            assertSame(Object.class, lowerArrayType.elementType().javaType());
            assertNull(TypeFactory.getTypeIfPresent(uniqueWildcardBoundName));
            assertNull(TypeFactory.getTypeIfPresent(lowerWildcardName));

            final String listLowerName = "java.util.List<? super " + isolatedItem.getCanonicalName() + ">";
            final Type<?> listLowerWildcard = TypeFactory
                    .getType(ReflectiveTypes.parameterized(List.class, new java.lang.reflect.Type[] { ReflectiveTypes.wildcard(Object.class, isolatedItem) }));
            final Type<?> listLowerArray = TypeFactory.buildArrayType(listLowerWildcard);
            assertTrue(listLowerArray.reflectType() instanceof java.lang.reflect.GenericArrayType);
            final ParameterizedType lowerComp = (ParameterizedType) ((java.lang.reflect.GenericArrayType) listLowerArray.reflectType())
                    .getGenericComponentType();
            final java.lang.reflect.WildcardType lowerArg = (java.lang.reflect.WildcardType) lowerComp.getActualTypeArguments()[0];
            assertSame(Object.class, lowerArg.getUpperBounds()[0]);
            assertEquals(1, lowerArg.getLowerBounds().length);
            assertSame(isolatedItem, lowerArg.getLowerBounds()[0]);
            assertNull(TypeFactory.getTypeIfPresent(listLowerName));
            assertNull(TypeFactory.getTypeIfPresent("? super " + isolatedItem.getCanonicalName()));
        }
    }

    // ==================== #18: ClazzType in isNamedValueHandler ====================

    @Test
    public void testClazzTypeIsNamedValueHandlerAndRoundTripsInContainersAndWrappers() {
        final Type<Class<?>> clazzType = TypeFactory.getType("Clazz<Object>");
        assertTrue(TypeFactory.isNamedValueHandler(clazzType));
        assertTrue(TypeFactory.containsNamedValueHandler(TypeFactory.getType("List<Clazz<Object>>")));

        // JSON<Clazz<Object>>
        final Type<Class<?>> jsonClazz = TypeFactory.getType("JSON<Clazz<Object>>");
        final String jsonClazzText = jsonClazz.stringOf(String.class);
        assertEquals("java.lang.String", jsonClazzText);
        assertEquals(String.class, jsonClazz.valueOf(jsonClazzText));

        // JSON<Map<String, Clazz<Object>>>
        final Type<Map<String, Class<?>>> jsonMap = TypeFactory.getType("JSON<Map<String, Clazz<Object>>>");
        final Map<String, Class<?>> map = Map.<String, Class<?>> of("k", Integer.class);
        final String jsonMapText = jsonMap.stringOf(map);
        assertEquals(map, jsonMap.valueOf(jsonMapText), jsonMapText);

        // XML<Map<String, Clazz<Object>>> and XML<Map<Clazz<Object>, String>>
        final Type<Map<String, Class<?>>> xmlMap = TypeFactory.getType("XML<Map<String, Clazz<Object>>>");
        final String xmlMapText = xmlMap.stringOf(map);
        assertEquals(map, xmlMap.valueOf(xmlMapText), xmlMapText);

        final Type<Map<Class<?>, String>> xmlKeyMap = TypeFactory.getType("XML<Map<Clazz<Object>, String>>");
        final Map<Class<?>, String> keyMap = Map.<Class<?>, String> of(Integer.class, "v");
        final String xmlKeyMapText = xmlKeyMap.stringOf(keyMap);
        assertEquals(keyMap, xmlKeyMap.valueOf(xmlKeyMapText), xmlKeyMapText);

        // ListMultimap<String, Clazz<Object>>
        final Type<ListMultimap<String, Class<?>>> lmType = TypeFactory.getType("ListMultimap<String, Clazz<Object>>");
        final ListMultimap<String, Class<?>> lm = ListMultimap.<String, Class<?>> of("k", Integer.class);
        assertEquals(lm, lmType.valueOf(lmType.stringOf(lm)));

        // Multiset<Clazz<Object>>
        final Type<Multiset<Class<?>>> msType = TypeFactory.getType("Multiset<Clazz<Object>>");
        final Multiset<Class<?>> ms = Multiset.<Class<?>> of(String.class, Integer.class);
        assertEquals(ms, msType.valueOf(msType.stringOf(ms)));

        // Sheet<String, String, Clazz<Object>>
        final Type<Sheet<String, String, Class<?>>> sheetType = TypeFactory.getType("Sheet<String, String, Clazz<Object>>");
        final Sheet<String, String, Class<?>> sheet = new Sheet<>(List.of("r1"), List.of("c1"));
        sheet.set("r1", "c1", Long.class);
        assertEquals(Long.class, sheetType.valueOf(sheetType.stringOf(sheet)).get("r1", "c1"));

        // Clazz<Object>[]
        final Type<Class<?>[]> arrayType = TypeFactory.getType("Clazz<Object>[]");
        final Class<?>[] classes = new Class<?>[] { String.class, Integer.class };
        assertArrayEquals(classes, arrayType.valueOf(arrayType.stringOf(classes)));
    }

    // ==================== #19: CLASS_IDENTITY search inspects ParameterizedType owners ====================

    public static class SharedOuter<T> {
        public class Inner {
            public T value;
        }

        public class GenericInner<U> {
            public T ownerValue;
            public U innerValue;
        }
    }

    @Test
    public void testResolvedContainerPreservesIsolatedParameterizedOwnerArguments() throws Exception {
        try (var loader = isolatedModelLoader()) {
            final Class<?> isolatedItem = loader.loadClass(Wave2AIsolatedModel.Item.class.getName());
            final ParameterizedType ownerType = ReflectiveTypes.parameterized(SharedOuter.class, new java.lang.reflect.Type[] { isolatedItem });
            final ParameterizedType innerDecl = ReflectiveTypes.parameterized(ownerType, SharedOuter.Inner.class, new java.lang.reflect.Type[0]);
            final ParameterizedType genericInnerDecl = ReflectiveTypes.parameterized(ownerType, SharedOuter.GenericInner.class,
                    new java.lang.reflect.Type[] { String.class });

            final Type<?> innerType = TypeFactory.getType(innerDecl);
            final Type<?> genericInnerType = TypeFactory.getType(genericInnerDecl);
            assertEquals(innerDecl, innerType.reflectType());
            assertEquals(genericInnerDecl, genericInnerType.reflectType());

            final String listName = "java.util.ArrayList<" + innerType.name() + ">";
            final Type<?> resolvedList = TypeFactory.resolvedContainer(ArrayList.class, listName, innerType, null);
            assertEquals(innerDecl, resolvedList.elementType().reflectType());
            assertNull(TypeFactory.getTypeIfPresent(listName));

            final String genericListName = "java.util.ArrayList<" + genericInnerType.name() + ">";
            final Type<?> resolvedGenericList = TypeFactory.resolvedContainer(ArrayList.class, genericListName, genericInnerType, null);
            assertEquals(genericInnerDecl, resolvedGenericList.elementType().reflectType());
            assertNull(TypeFactory.getTypeIfPresent(genericListName));
        }
    }

    // ==================== #167: Type<T> (TypeType) preserves TypeArguments ====================

    @Test
    public void testTypeTypePreservesIsolatedArgumentsWithoutPoolLeak() throws Exception {
        // Shared lookup still produces exact TypeType.class
        final Type<?> shared = TypeFactory.getType(new TypeReference<Type<List<String>>>() {
        }.javaType());
        assertEquals(TypeType.class, shared.getClass());
        assertEquals(List.class, shared.parameterTypes().get(0).javaType());

        try (var loader = isolatedModelLoader()) {
            final Class<?> isolatedItem = loader.loadClass(Wave2AIsolatedModel.Item.class.getName());
            final ParameterizedType typeOfIsolated = ReflectiveTypes.parameterized(Type.class, new java.lang.reflect.Type[] { isolatedItem });

            final Type<?> resolved = TypeFactory.getType(typeOfIsolated);
            assertSame(TypeType.class, resolved.getClass());
            assertSame(Type.class, resolved.javaType());
            assertEquals(1, resolved.parameterTypes().size());
            assertSame(isolatedItem, resolved.parameterTypes().get(0).javaType());
            assertNull(TypeFactory.getTypeIfPresent("Type<" + isolatedItem.getCanonicalName() + ">"));

            final Type<?> viaContainer = TypeFactory.resolvedContainer(Type.class, "Type<" + isolatedItem.getCanonicalName() + ">",
                    TypeFactory.getType(isolatedItem), null);
            assertSame(TypeType.class, viaContainer.getClass());
            assertSame(isolatedItem, viaContainer.parameterTypes().get(0).javaType());
            assertNull(TypeFactory.getTypeIfPresent("Type<" + isolatedItem.getCanonicalName() + ">"));
        }
    }

    // ==================== #225: resolvedContainer missing second slot throws IAE ====================

    @Test
    public void testResolvedContainerMissingSecondSlotThrowsIllegalArgumentException() throws Exception {
        try (var loader = isolatedModelLoader()) {
            final Class<?> isolatedItem = loader.loadClass(Wave2AIsolatedModel.Item.class.getName());
            final Type<?> isolatedType = TypeFactory.getType(isolatedItem);
            final String twoArgMapName = "Map<" + isolatedItem.getCanonicalName() + ", " + isolatedItem.getCanonicalName() + ">";

            assertThrows(IllegalArgumentException.class, () -> TypeFactory.resolvedContainer(Map.class, twoArgMapName, isolatedType, null));
        }
    }

    // ==================== #103 & #365: XMLGregorianCalendarType leap seconds, LONG overflow, extreme bounds ====================

    @Test
    public void testXmlGregorianCalendarExtremeYearsLeapSecondsLongSerializeAndJdbcSet() throws Exception {
        final DatatypeFactory factory = DatatypeFactory.newInstance();
        final Type<XMLGregorianCalendar> type = TypeFactory.getType(XMLGregorianCalendar.class);
        final JsonSerConfig longConfig = JsonSerConfig.create().setDateTimeFormat(DateTimeFormat.LONG);

        // #103: Valid in-range XML leap seconds on Dec 31 for extreme AD and BC years
        final XMLGregorianCalendar adLeap = factory.newXMLGregorianCalendar("291000000-12-31T23:59:60Z");
        final XMLGregorianCalendar bcLeap = factory.newXMLGregorianCalendar("-291000000-12-31T23:59:60Z");
        assertTrue(adLeap.isValid());
        assertTrue(bcLeap.isValid());
        assertEquals(adLeap.toGregorianCalendar().getTimeInMillis(), XMLGregorianCalendarType.toEpochMillis(adLeap));
        assertEquals(bcLeap.toGregorianCalendar().getTimeInMillis(), XMLGregorianCalendarType.toEpochMillis(bcLeap));
        assertEquals(Long.toString(adLeap.toGregorianCalendar().getTimeInMillis()), serializeToJson(type, adLeap, longConfig));
        assertEquals(Long.toString(bcLeap.toGregorianCalendar().getTimeInMillis()), serializeToJson(type, bcLeap, longConfig));

        // Out-of-range leap second still rejected
        final XMLGregorianCalendar overflowLeap = factory.newXMLGregorianCalendar("300000000-12-31T23:59:60Z");
        assertThrows(IllegalArgumentException.class, () -> XMLGregorianCalendarType.toEpochMillis(overflowLeap));

        // Valid in-range XML end-of-day 24:00:00 on Dec 31 for extreme AD and BC years
        final XMLGregorianCalendar adEndOfDay = factory.newXMLGregorianCalendar("291000000-12-31T24:00:00Z");
        final XMLGregorianCalendar bcEndOfDay = factory.newXMLGregorianCalendar("-291000000-12-31T24:00:00Z");
        assertTrue(adEndOfDay.isValid());
        assertTrue(bcEndOfDay.isValid());
        assertEquals(adEndOfDay.toGregorianCalendar().getTimeInMillis(), XMLGregorianCalendarType.toEpochMillis(adEndOfDay));
        assertEquals(bcEndOfDay.toGregorianCalendar().getTimeInMillis(), XMLGregorianCalendarType.toEpochMillis(bcEndOfDay));
        assertEquals(Long.toString(adEndOfDay.toGregorianCalendar().getTimeInMillis()), serializeToJson(type, adEndOfDay, longConfig));
        assertEquals(Long.toString(bcEndOfDay.toGregorianCalendar().getTimeInMillis()), serializeToJson(type, bcEndOfDay, longConfig));

        // Out-of-range end-of-day 24:00:00 still rejected
        final XMLGregorianCalendar overflowEndOfDay = factory.newXMLGregorianCalendar("300000000-12-31T24:00:00Z");
        assertThrows(IllegalArgumentException.class, () -> XMLGregorianCalendarType.toEpochMillis(overflowEndOfDay));
        assertThrows(IllegalArgumentException.class, () -> serializeToJson(type, overflowEndOfDay, longConfig));

        // #365: Exact representable extreme boundaries beyond +/-290_000_000 (including BC sign branch)
        final XMLGregorianCalendar maxValid = factory.newXMLGregorianCalendar("292278994-08-17T07:12:55.807Z");
        final XMLGregorianCalendar maxOverflow = factory.newXMLGregorianCalendar("292278994-08-17T07:12:55.808Z");
        final XMLGregorianCalendar minValid = factory.newXMLGregorianCalendar("-292275056-05-16T16:47:04.192Z");
        final XMLGregorianCalendar minOverflow = factory.newXMLGregorianCalendar("-292275056-05-16T16:47:04.191Z");

        assertEquals(Long.MAX_VALUE, XMLGregorianCalendarType.toEpochMillis(maxValid));
        assertEquals(Long.toString(Long.MAX_VALUE), serializeToJson(type, maxValid, longConfig));
        assertThrows(IllegalArgumentException.class, () -> XMLGregorianCalendarType.toEpochMillis(maxOverflow));
        assertThrows(IllegalArgumentException.class, () -> serializeToJson(type, maxOverflow, longConfig));

        assertEquals(Long.MIN_VALUE, XMLGregorianCalendarType.toEpochMillis(minValid));
        assertEquals(Long.toString(Long.MIN_VALUE), serializeToJson(type, minValid, longConfig));
        assertThrows(IllegalArgumentException.class, () -> XMLGregorianCalendarType.toEpochMillis(minOverflow));
        assertThrows(IllegalArgumentException.class, () -> serializeToJson(type, minOverflow, longConfig));

        // Out-of-range years rejected by serializeTo(..., LONG)
        for (final String year : List.of("9999999999", "-9999999999", "300000000", "-300000000")) {
            final XMLGregorianCalendar cal = factory.newXMLGregorianCalendar(year + "-01-01T00:00:00Z");
            assertThrows(IllegalArgumentException.class, () -> serializeToJson(type, cal, longConfig), year);
        }

        // set(...) rejects Long.MIN_VALUE via Utils.toTimestamp while toEpochMillis / serializeTo(..., LONG) accepts it
        final PreparedStatement ps = mock(PreparedStatement.class);
        final CallableStatement cs = mock(CallableStatement.class);
        assertThrows(IllegalArgumentException.class, () -> type.set(ps, 1, minValid));
        assertThrows(IllegalArgumentException.class, () -> type.set(cs, "ts", minValid));
        verifyNoInteractions(ps, cs);
    }

    // ==================== #17, #19, #20, #97, #98, #167 (Global collision subprocess probe) ====================

    @Test
    public void testGlobalRegistrationCollisionsDoNotPolluteTypePoolOrLoseIdentity(@TempDir final Path dir) throws Exception {
        final String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        final Path log = dir.resolve("wave2a-probe.log");
        final Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx160m", "-cp", classpath,
                CollisionProbe.class.getName()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(process.waitFor(30, TimeUnit.SECONDS), "Collision probe timed out");
            assertEquals(0, process.exitValue(), Files.readString(log));
        } finally {
            process.destroyForcibly();
        }
    }

    public static final class CollisionProbe {
        public static void main(final String[] args) throws Exception {
            try (var loader = isolatedModelLoader()) {
                // --- Test #17: Type.ofList / ofMap / ofListOfMap do not pollute typePool on collision ---
                final Class<?> childArray = loader.loadClass(Wave2AIsolatedModel.ArrayTarget.class.getName()).arrayType();
                TypeFactory.registerType(childArray.getCanonicalName(), childArray, v -> "batch", s -> null);

                final String twoDimName = Wave2AIsolatedModel.ArrayTarget[][].class.getCanonicalName();
                final String listTwoDimName = "List<" + twoDimName + ">";
                final String mapTwoDimName = "Map<java.lang.String, " + twoDimName + ">";
                final String listOfMapName = "List<Map<java.lang.String, " + twoDimName + ">>";

                assertSame(Wave2AIsolatedModel.ArrayTarget[][].class, Type.ofList(Wave2AIsolatedModel.ArrayTarget[][].class).elementType().javaType());
                assertSame(Wave2AIsolatedModel.ArrayTarget[][].class,
                        Type.ofMap(String.class, Wave2AIsolatedModel.ArrayTarget[][].class).parameterTypes().get(1).javaType());
                assertSame(Wave2AIsolatedModel.ArrayTarget[][].class,
                        Type.ofListOfMap(String.class, Wave2AIsolatedModel.ArrayTarget[][].class).elementType().parameterTypes().get(1).javaType());

                assertNull(TypeFactory.getTypeIfPresent(twoDimName), "typePool polluted with " + twoDimName);
                assertNull(TypeFactory.getTypeIfPresent(listTwoDimName), "typePool polluted with " + listTwoDimName);
                assertNull(TypeFactory.getTypeIfPresent(mapTwoDimName), "typePool polluted with " + mapTwoDimName);
                assertNull(TypeFactory.getTypeIfPresent(listOfMapName), "typePool polluted with " + listOfMapName);

                // --- Test #98 & #97: getType(Item[].class) does not hijack "pkg.Item[]"; getType("pkg.Item[]") uses registered PluginItem ---
                final Class<?> pluginItem = loader.loadClass(Wave2AIsolatedModel.Item.class.getName());
                TypeFactory.registerType("PluginWave2AItem", pluginItem, v -> "plugin", s -> null);
                final String itemName = Wave2AIsolatedModel.Item.class.getCanonicalName();
                final String itemArrayName = itemName + "[]";
                final String item2DName = itemName + "[][]";

                assertSame(pluginItem, TypeFactory.getType(itemName).javaType());
                // #98: Class lookup for parent Item[].class must keep parent Item[] and NOT publish to global typePool
                final Type<?> parentArrayType = TypeFactory.getType(Wave2AIsolatedModel.Item[].class);
                assertSame(Wave2AIsolatedModel.Item[].class, parentArrayType.javaType());
                assertSame(Wave2AIsolatedModel.Item.class, parentArrayType.elementType().javaType());
                assertNull(TypeFactory.getTypeIfPresent(itemArrayName), "getType(Item[].class) polluted typePool with " + itemArrayName);

                // #97: Name lookup getType("pkg.Item[]") and getType("pkg.Item[][]") must resolve to registered PluginItem[]
                final Type<?> namedArrayType = TypeFactory.getType(itemArrayName);
                assertSame(pluginItem.arrayType(), namedArrayType.javaType());
                assertSame(pluginItem, namedArrayType.elementType().javaType());
                final Type<?> named2DType = TypeFactory.getType(item2DName);
                assertSame(pluginItem.arrayType().arrayType(), named2DType.javaType());
                assertSame(pluginItem, named2DType.elementType().elementType().javaType());

                // Parent class lookup still returns parent Item[]
                assertSame(Wave2AIsolatedModel.Item[].class, TypeFactory.getType(Wave2AIsolatedModel.Item[].class).javaType());

                // --- Test #19 with colliding owner argument ---
                final ParameterizedType collidingOwner = ReflectiveTypes.parameterized(SharedOuter.class,
                        new java.lang.reflect.Type[] { Wave2AIsolatedModel.Item.class });
                final ParameterizedType collidingInner = ReflectiveTypes.parameterized(collidingOwner, SharedOuter.Inner.class, new java.lang.reflect.Type[0]);
                final Type<?> innerHandler = TypeFactory.getType(collidingInner);
                final String collidingListName = "java.util.ArrayList<" + innerHandler.name() + ">";
                final Type<?> resolvedInnerList = TypeFactory.resolvedContainer(ArrayList.class, collidingListName, innerHandler, null);
                assertEquals(collidingInner, resolvedInnerList.elementType().reflectType());
                assertNull(TypeFactory.getTypeIfPresent(collidingListName));

                // --- Test #167 with colliding Type<Item> ---
                final ParameterizedType typeOfParentItem = ReflectiveTypes.parameterized(Type.class,
                        new java.lang.reflect.Type[] { Wave2AIsolatedModel.Item.class });
                final Type<?> typeHandler = TypeFactory.getType(typeOfParentItem);
                assertSame(Wave2AIsolatedModel.Item.class, typeHandler.parameterTypes().get(0).javaType());

                // --- Test #20 with colliding Item in narrowed wildcard with format handlers ---
                final Type<Wave2AIsolatedModel.MapBox<LinkedHashMap<Boolean, Wave2AIsolatedModel.Item>>> narrowedMap = TypeFactory
                        .getType(Wave2AIsolatedModel.MapBox.class.getCanonicalName() + "<? extends Map<BooleanChar, ?>>");
                final Wave2AIsolatedModel.MapBox<LinkedHashMap<Boolean, Wave2AIsolatedModel.Item>> decodedMap = narrowedMap
                        .valueOf("{\"Y\":{\"label\":\"tea\"}}");
                assertNotNull(decodedMap.entries.get(Boolean.TRUE));
                assertSame(Wave2AIsolatedModel.Item.class, decodedMap.entries.get(Boolean.TRUE).getClass());
                assertEquals("tea", decodedMap.entries.get(Boolean.TRUE).label);
                assertTrue(narrowedMap.stringOf(decodedMap).contains("\"Y\""));

                final Type<Wave2AIsolatedModel.ItemBox<Wave2AIsolatedModel.Item>> narrowedJson = TypeFactory
                        .getType(Wave2AIsolatedModel.ItemBox.class.getCanonicalName() + "<? extends JSON<?>>");
                assertSame(JSONType.class, ((SingleValueType<?>) narrowedJson).wrappedType.getClass());
                final Wave2AIsolatedModel.ItemBox<Wave2AIsolatedModel.Item> decodedJson = narrowedJson.valueOf("{\"label\":\"coffee\"}");
                assertSame(Wave2AIsolatedModel.Item.class, decodedJson.item.getClass());
                assertEquals("coffee", decodedJson.item.label);
                assertTrue(narrowedJson.stringOf(decodedJson).contains("coffee"));

                final Type<Wave2AIsolatedModel.ItemBox<Wave2AIsolatedModel.Item>> narrowedXml = TypeFactory
                        .getType(Wave2AIsolatedModel.ItemBox.class.getCanonicalName() + "<? extends XML<?>>");
                assertSame(XMLType.class, ((SingleValueType<?>) narrowedXml).wrappedType.getClass());
                final Wave2AIsolatedModel.ItemBox<Wave2AIsolatedModel.Item> decodedXml = narrowedXml.valueOf("<item><label>matcha</label></item>");
                assertSame(Wave2AIsolatedModel.Item.class, decodedXml.item.getClass());
                assertEquals("matcha", decodedXml.item.label);
                assertTrue(narrowedXml.stringOf(decodedXml).contains("<label>matcha</label>"));

                // Colliding List<? super Item>[] preserves parent Item lower bound
                final Type<?> collidingListLower = TypeFactory.getType(ReflectiveTypes.parameterized(List.class,
                        new java.lang.reflect.Type[] { ReflectiveTypes.wildcard(Object.class, Wave2AIsolatedModel.Item.class) }));
                final Type<?> collidingListLowerArray = TypeFactory.buildArrayType(collidingListLower);
                final ParameterizedType collidingComp = (ParameterizedType) ((java.lang.reflect.GenericArrayType) collidingListLowerArray.reflectType())
                        .getGenericComponentType();
                final java.lang.reflect.WildcardType collidingLowerArg = (java.lang.reflect.WildcardType) collidingComp.getActualTypeArguments()[0];
                assertSame(Wave2AIsolatedModel.Item.class, collidingLowerArg.getLowerBounds()[0]);
            }
        }
    }

    static URLClassLoader isolatedModelLoader() {
        final URL location = Wave2AIsolatedModel.class.getProtectionDomain().getCodeSource().getLocation();
        final String prefix = Wave2AIsolatedModel.class.getName();
        return new URLClassLoader(new URL[] { location }, Wave2AIsolatedModel.class.getClassLoader()) {
            @Override
            protected Class<?> loadClass(final String name, final boolean resolve) throws ClassNotFoundException {
                if (!prefix.equals(name) && !name.startsWith(prefix + "$")) {
                    return super.loadClass(name, resolve);
                }
                synchronized (getClassLoadingLock(name)) {
                    Class<?> found = findLoadedClass(name);
                    if (found == null) {
                        found = findClass(name);
                    }
                    if (resolve) {
                        resolveClass(found);
                    }
                    return found;
                }
            }
        };
    }

    private static <T> String serializeToJson(final Type<T> type, final T value, final com.landawn.abacus.parser.JsonXmlSerConfig<?> config)
            throws IOException {
        final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();
        try {
            type.serializeTo(writer, value, config);
            return writer.toString();
        } finally {
            Objectory.recycle(writer);
        }
    }

    private static <T> String serializeToXml(final Type<T> type, final T value, final com.landawn.abacus.parser.JsonXmlSerConfig<?> config) throws IOException {
        final BufferedXmlWriter writer = Objectory.createBufferedXmlWriter();
        try {
            type.serializeTo(writer, value, config);
            return writer.toString();
        } finally {
            Objectory.recycle(writer);
        }
    }
}

final class Wave2AIsolatedModel {
    public static class Item {
        public String label;
    }

    public static class OnlyIsolated {
        public String name;
    }

    public static class ClazzOnlyIsolated {
        public String name;
    }

    public static class ArrayTarget {
        public String tag;
    }

    public static final class ClassListBox<X extends Class<List<ClazzOnlyIsolated>>> {
        @JsonXmlValue
        public final X type;

        private ClassListBox(final X type) {
            this.type = type;
        }

        @JsonXmlCreator
        public static <X extends Class<List<ClazzOnlyIsolated>>> ClassListBox<X> of(final X type) {
            return new ClassListBox<>(type);
        }
    }

    public static final class ClassItemBox<X extends Class<Item>> {
        @JsonXmlValue
        public final X type;

        private ClassItemBox(final X type) {
            this.type = type;
        }

        @JsonXmlCreator
        public static <X extends Class<Item>> ClassItemBox<X> of(final X type) {
            return new ClassItemBox<>(type);
        }
    }

    public static final class ChainedMapBox<A extends Item, B extends LinkedHashMap<Boolean, List<A>>> {
        @JsonXmlValue
        public final B entries;

        private ChainedMapBox(final B entries) {
            this.entries = entries;
        }

        @JsonXmlCreator
        public static <A extends Item, B extends LinkedHashMap<Boolean, List<A>>> ChainedMapBox<A, B> of(final B entries) {
            return new ChainedMapBox<>(entries);
        }
    }

    public static final class MapBox<X extends LinkedHashMap<Boolean, Item>> {
        @JsonXmlValue
        public final X entries;

        private MapBox(final X entries) {
            this.entries = entries;
        }

        @JsonXmlCreator
        public static <X extends LinkedHashMap<Boolean, Item>> MapBox<X> of(final X entries) {
            return new MapBox<>(entries);
        }
    }

    public static final class ItemBox<X extends Item> {
        @JsonXmlValue
        public final X item;

        private ItemBox(final X item) {
            this.item = item;
        }

        @JsonXmlCreator
        public static <X extends Item> ItemBox<X> of(final X item) {
            return new ItemBox<>(item);
        }
    }
}
