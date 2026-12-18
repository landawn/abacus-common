package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.Reader;
import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.math.BigDecimal;
import java.net.URL;
import java.net.URLClassLoader;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.esotericsoftware.kryo.DefaultSerializer;
import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.Serializer;
import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.io.Output;
import com.landawn.abacus.TestBase;
import com.landawn.abacus.annotation.JsonXmlCreator;
import com.landawn.abacus.annotation.JsonXmlField;
import com.landawn.abacus.annotation.JsonXmlValue;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.parser.ParserUtil.BeanInfo;
import com.landawn.abacus.parser.ParserUtil.PropInfo;
import com.landawn.abacus.type.MultimapType;
import com.landawn.abacus.type.ReflectiveTypes;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.type.TypeFactory;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.DateTimeFormat;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.IdentityHashSet;
import com.landawn.abacus.util.ImmutableList;
import com.landawn.abacus.util.ImmutableSet;
import com.landawn.abacus.util.ListMultimap;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.SetMultimap;
import com.landawn.abacus.util.Sheet;
import com.landawn.abacus.util.stream.Stream;

@Tag("unit")
public class ParserJsonUtilWave2CFixTest extends TestBase {

    private final JsonParserImpl parser = new JsonParserImpl();

    // ==================== #9: writeCollection nullHandler for serializable typed collections ====================

    public static class BooleanCharBean {
        @JsonXmlField(type = "List<BooleanChar>")
        public List<Boolean> directList;

        @JsonXmlField(type = "Map<String, List<BooleanChar>>")
        public Map<String, List<Boolean>> nestedListMap;

        @JsonXmlField(type = "Map<String, BooleanChar[]>")
        public Map<String, Boolean[]> nestedArrayMap;
    }

    @Test
    public void testWriteCollectionRetainsNullHandlerForSerializableTypedCollections() throws IOException {
        // 1. Unbracketed root serializable collections with null-substitution flags
        final List<Integer> nums = Arrays.asList(1, null, 3);
        final JsonSerConfig unbracketedNumZero = JsonSerConfig.create().setBracketRootValue(false).setWriteNullNumberAsZero(true);
        assertEquals("1, 0, 3", parser.serializeContainer(nums, Type.of("List<Integer>"), unbracketedNumZero));

        final List<String> strs = Arrays.asList("a", null, "b");
        final JsonSerConfig unbracketedStrEmpty = JsonSerConfig.create().setBracketRootValue(false).setWriteNullStringAsEmpty(true);
        assertEquals("\"a\", \"\", \"b\"", parser.serializeContainer(strs, Type.of("List<String>"), unbracketedStrEmpty));

        final List<Boolean> bools = Arrays.asList(true, null);
        final JsonSerConfig unbracketedBoolFalse = JsonSerConfig.create().setBracketRootValue(false).setWriteNullBooleanAsFalse(true);
        assertEquals("true, false", parser.serializeContainer(bools, Type.of("List<Boolean>"), unbracketedBoolFalse));

        // 2. Nested serializable collections inside Map (diverted through writerCategory -> writeCollection)
        final Type<Map<String, List<Integer>>> mapListInt = Type.of("Map<String, List<Integer>>");
        final JsonSerConfig numZero = JsonSerConfig.create().setWriteNullNumberAsZero(true);
        assertEquals("{\"k\": [1, 0]}", parser.serializeContainer(Map.of("k", Arrays.asList(1, null)), mapListInt, numZero));

        final Type<Map<String, List<String>>> mapListStr = Type.of("Map<String, List<String>>");
        final JsonSerConfig strEmpty = JsonSerConfig.create().setWriteNullStringAsEmpty(true);
        assertEquals("{\"k\": [\"a\", \"\"]}", parser.serializeContainer(Map.of("k", Arrays.asList("a", null)), mapListStr, strEmpty));

        final Type<Map<String, List<Boolean>>> mapListBool = Type.of("Map<String, List<Boolean>>");
        final JsonSerConfig boolFalse = JsonSerConfig.create().setWriteNullBooleanAsFalse(true);
        assertEquals("{\"k\": [true, false]}", parser.serializeContainer(Map.of("k", Arrays.asList(true, null)), mapListBool, boolFalse));

        final Type<Map<String, ImmutableList<Integer>>> mapImmList = Type.of("Map<String, ImmutableList<Integer>>");
        assertEquals("{\"k\": [1, 0]}", parser.serializeContainer(Map.of("k", ImmutableList.copyOf(Arrays.asList(1, null))), mapImmList, numZero));

        final Type<Map<String, ImmutableSet<Integer>>> mapImmSet = Type.of("Map<String, ImmutableSet<Integer>>");
        assertEquals("{\"k\": [1, 0]}", parser.serializeContainer(Map.of("k", ImmutableSet.copyOf(Arrays.asList(1, null))), mapImmSet, numZero));

        // 3. Named handler with non-null null-serialization (BooleanChar) agrees across direct List, Map<..., List<...>>, and Map<..., BooleanChar[]>
        final BooleanCharBean bean = new BooleanCharBean();
        bean.directList = Arrays.asList(true, null);
        bean.nestedListMap = Map.of("k", Arrays.asList(true, null));
        bean.nestedArrayMap = Map.of("k", new Boolean[] { true, null });
        final String json = parser.serialize(bean);
        assertTrue(json.contains("\"directList\": [\"Y\", \"N\"]"), json);
        assertTrue(json.contains("\"nestedListMap\": {\"k\": [\"Y\", \"N\"]}"), json);
        assertTrue(json.contains("\"nestedArrayMap\": {\"k\": [\"Y\", \"N\"]}"), json);
    }

    @Test
    @SuppressWarnings("unchecked")
    public void testWriteArrayRetainsNullHandlerAndCyclicTrackingForSerializableObjectArrays() {
        // 1. Nested serializable object arrays (diverted via writerCategory -> writeArray with isFirstCall=false)
        // retain null-substitution flags matching unbracketed root writes and writeCollection.
        final JsonSerConfig numZero = JsonSerConfig.create().setWriteNullNumberAsZero(true);
        assertEquals("{\"k\": [1, 0]}", parser.serializeContainer(Map.of("k", new Integer[] { 1, null }), Type.of("Map<String, Integer[]>"), numZero));
        assertEquals("[[1, 0]]", parser.serializeContainer(Collections.singletonList(new Integer[] { 1, null }), Type.of("List<Integer[]>"), numZero));

        final JsonSerConfig strEmpty = JsonSerConfig.create().setWriteNullStringAsEmpty(true);
        assertEquals("{\"k\": [\"a\", \"\"]}", parser.serializeContainer(Map.of("k", new String[] { "a", null }), Type.of("Map<String, String[]>"), strEmpty));

        final JsonSerConfig boolFalse = JsonSerConfig.create().setWriteNullBooleanAsFalse(true);
        assertEquals("{\"k\": [true, false]}",
                parser.serializeContainer(Map.of("k", new Boolean[] { true, null }), Type.of("Map<String, Boolean[]>"), boolFalse));

        // 2. Nested serializable object arrays of parameterized wrappers retain generic element handlers.
        assertEquals("{\"k\": [0, 0]}",
                parser.serializeContainer(Map.of("k", new Holder[] { Holder.of(null), null }), Type.of("Map<String, Holder<Integer>[]>"), numZero));

        // 3. Cyclic serializable ObjectArrayType (Holder<Object>[]) routes through writeArray with active cycle tracking.
        final Holder<Object>[] cyclic = new Holder[1];
        cyclic[0] = Holder.of(cyclic);
        final Type<Holder<Object>[]> holderArrayType = Type.of("Holder<Object>[]");
        assertEquals("[null]", parser.serializeContainer(cyclic, holderArrayType, JsonSerConfig.create().setCircularReferenceSupported(true)));
        assertThrows(ParsingException.class,
                () -> parser.serializeContainer(cyclic, holderArrayType, JsonSerConfig.create().setCircularReferenceSupported(false)));
    }

    // ==================== #10: readMap CharSequence keys & propType values, readSheet CharSequence cells ====================

    public static class CharSequenceMapBean {
        public Map<CharSequence, CharSequence> entries;
        public Map.Entry<CharSequence, CharSequence> single;
    }

    @Test
    public void testReadMapAndReadSheetHandleCharSequenceTextInterface() throws IOException {
        // 1. Map<CharSequence, String> with unquoted scalar keys, structural keys, and null key + readNullToEmpty
        final Type<Map<CharSequence, String>> mapType = Type.of("Map<CharSequence, String>");
        final Map<CharSequence, String> parsed = parser.deserialize("{1: \"a\", true: \"b\", [1]: \"c\", {\"x\": 2}: \"d\"}", mapType);
        assertEquals("a", parsed.get("1"));
        assertEquals("b", parsed.get("true"));
        assertEquals("c", parsed.get("[1]"));
        assertEquals("d", parsed.get("{\"x\": 2}"));
        for (final CharSequence key : parsed.keySet()) {
            assertInstanceOf(String.class, key);
        }

        final Map<CharSequence, String> withNullToEmpty = parser.deserialize("{null: \"v\"}", JsonDeserConfig.create().setReadNullToEmpty(true), mapType);
        assertEquals("v", withNullToEmpty.get(""));
        assertTrue(withNullToEmpty.containsKey(""));

        // 2. Configured setMapKeyType(CharSequence.class) and setMapValueType(CharSequence.class)
        final JsonDeserConfig cfg = JsonDeserConfig.create().setMapKeyType(CharSequence.class).setMapValueType(CharSequence.class);
        final Map<Object, Object> cfgMap = parser.deserialize("{1: 2, true: [3]}", cfg, Map.class);
        assertEquals("2", cfgMap.get("1"));
        assertEquals("[3]", cfgMap.get("true"));
        assertInstanceOf(String.class, cfgMap.get("1"));
        assertInstanceOf(String.class, cfgMap.get("true"));

        // 3. Map.Entry<CharSequence, CharSequence> both top-level and nested in a bean
        final Type<Map.Entry<CharSequence, CharSequence>> entryType = Type.of("Map.Entry<CharSequence, CharSequence>");
        final Map.Entry<CharSequence, CharSequence> topEntry = parser.deserialize("{1: [2]}", entryType);
        assertEquals("1", topEntry.getKey());
        assertEquals("[2]", topEntry.getValue());
        assertInstanceOf(String.class, topEntry.getKey());
        assertInstanceOf(String.class, topEntry.getValue());

        final CharSequenceMapBean bean = parser.deserialize("{\"entries\": {1: true, [1]: {\"a\": 2}}, \"single\": {true: 99}}", CharSequenceMapBean.class);
        assertEquals("true", bean.entries.get("1"));
        assertEquals("{\"a\": 2}", bean.entries.get("[1]"));
        assertEquals("true", bean.single.getKey());
        assertEquals("99", bean.single.getValue());

        // 4. Direct readMap with propType = Map<CharSequence, CharSequence> and targetType = null
        final Type<Map<CharSequence, CharSequence>> propMapType = Type.of("Map<CharSequence, CharSequence>");
        final JsonStringReader jr = new JsonStringReader("{1: 2, [3]: {\"k\": 4}}", new char[256]);
        final Map<Object, Object> directMap = parser.readMap(jr, JsonDeserConfig.create(), propMapType, true, Map.class, null, null);
        assertEquals("2", directMap.get("1"));
        assertEquals("{\"k\": 4}", directMap.get("[3]"));
        for (final Map.Entry<Object, Object> e : directMap.entrySet()) {
            assertInstanceOf(String.class, e.getKey());
            assertInstanceOf(String.class, e.getValue());
        }

        // 5. Sheet<String, String, CharSequence> cell values resolve to String instead of Object
        final Type<Sheet<String, String, CharSequence>> sheetType = Type.of("Sheet<String, String, CharSequence>");
        final String sheetJson = "{\"rowKeySet\": [\"r1\", \"r2\", \"r3\", \"r4\"], \"columnKeySet\": [\"c1\"], "
                + "\"columns\": {\"c1\": [1, true, [2], {\"k\": 3}]}}";
        final Sheet<String, String, CharSequence> sheet = parser.deserialize(sheetJson, sheetType);
        assertEquals("1", sheet.get("r1", "c1"));
        assertEquals("true", sheet.get("r2", "c1"));
        assertEquals("[2]", sheet.get("r3", "c1"));
        assertEquals("{\"k\": 3}", sheet.get("r4", "c1"));
        for (final String r : List.of("r1", "r2", "r3", "r4")) {
            assertInstanceOf(String.class, sheet.get(r, "c1"));
        }
    }

    // ==================== #11 (parser side): containerElementType for UpperBoundedWildcardType & Multimap subclasses ====================

    @Test
    public void testContainerElementTypeUnwrapsWildcardsAndPreservesMultimapSubclasses() {
        final Type<?> wildBase64 = Type.of("? extends Base64Encoded");
        final Type<Object> resolvedBase64 = ParserUtil.containerElementType(wildBase64, new byte[] { 1, 2 });
        assertEquals("Base64Encoded", resolvedBase64.name());
        assertEquals("AQI=", resolvedBase64.stringOf(new byte[] { 1, 2 }));

        final Type<?> wildBoolChar = Type.of("? extends BooleanChar");
        final Type<Object> resolvedBoolChar = ParserUtil.containerElementType(wildBoolChar, Boolean.TRUE);
        assertEquals("BooleanChar", resolvedBoolChar.name());
        assertEquals("Y", resolvedBoolChar.stringOf(Boolean.TRUE));

        final Type<?> wildListBase64 = Type.of("? extends List<Base64Encoded>");
        final Type<Object> resolvedList = ParserUtil.containerElementType(wildListBase64, List.of(new byte[] { 1, 2 }));
        assertEquals("List<Base64Encoded>", resolvedList.name());

        final Type<?> multimapType = Type.of("Multimap<BooleanChar, List<Base64Encoded>>");
        final ListMultimap<Boolean, byte[]> lm = N.newLinkedListMultimap();
        lm.put(true, new byte[] { 1, 2 });
        final Type<Object> resolvedFromListMultimap = ParserUtil.containerElementType(multimapType, lm);
        assertSame(multimapType, resolvedFromListMultimap);
        assertEquals("{\"Y\": [\"AQI=\"]}", resolvedFromListMultimap.stringOf(lm));

        final Type<?> setMultimapDeclared = Type.of("Multimap<BooleanChar, Set<Base64Encoded>>");
        final SetMultimap<Boolean, byte[]> sm = N.newLinkedSetMultimap();
        sm.put(false, new byte[] { 3, 4 });
        final Type<Object> resolvedFromSetMultimap = ParserUtil.containerElementType(setMultimapDeclared, sm);
        assertSame(setMultimapDeclared, resolvedFromSetMultimap);
        assertEquals("{\"N\": [\"AwQ=\"]}", resolvedFromSetMultimap.stringOf(sm));

        final Type<?> wildMultimap = Type.of("? extends Multimap<BooleanChar, List<Base64Encoded>>");
        final Type<Object> resolvedWildMultimap = ParserUtil.containerElementType(wildMultimap, lm);
        assertInstanceOf(MultimapType.class, resolvedWildMultimap);
        assertEquals("{\"Y\": [\"AQI=\"]}", resolvedWildMultimap.stringOf(lm));

        // Wildcard Sheet column/cell metadata uses unwrapped handler name
        final Type<Sheet<String, String, byte[]>> wildSheetType = Type.of("Sheet<String, String, ? extends Base64Encoded>");
        final Sheet<String, String, byte[]> sheet = Sheet.rows(List.of("r1"), List.of("c1"), new byte[][][] { { { 1, 2 } } });
        final String sheetJson = parser.serializeContainer(sheet, wildSheetType, JsonSerConfig.create().setWriteColumnType(true));
        assertTrue(sheetJson.contains("\"columnTypes\": [\"Base64Encoded\"]"), sheetJson);
        assertTrue(sheetJson.contains("\"AQI=\""), sheetJson);
    }

    // ==================== #79: PropInfo includes Sheet in container check for hasNamedJsonXmlHandler ====================

    public interface SheetToken {
        String code();
    }

    public static final class SimpleSheetToken implements SheetToken {
        private final String code;

        public SimpleSheetToken(final String code) {
            this.code = code;
        }

        @Override
        public String code() {
            return code;
        }

        @Override
        public boolean equals(final Object o) {
            return o instanceof SimpleSheetToken other && Objects.equals(code, other.code);
        }

        @Override
        public int hashCode() {
            return Objects.hashCode(code);
        }
    }

    public static final class GenericBox<T> {
        @JsonXmlValue
        public final T value;

        private GenericBox(final T value) {
            this.value = value;
        }

        @JsonXmlCreator
        public static <T> GenericBox<T> of(final T value) {
            return new GenericBox<>(value);
        }

        @Override
        public boolean equals(final Object o) {
            return o instanceof GenericBox<?> other && Objects.equals(value, other.value);
        }

        @Override
        public int hashCode() {
            return Objects.hashCode(value);
        }
    }

    public static class UnannotatedSheetBean {
        public Sheet<String, String, SheetToken> tokenSheet;
        public Sheet<String, String, GenericBox<List<Long>>> boxSheet;
    }

    @Test
    @SuppressWarnings("deprecation")
    public void testPropInfoRecognizesUnannotatedSheetPropertyNamedHandlers() throws Exception {
        final String alias = "Wave2CSheetToken_" + System.nanoTime();
        TypeFactory.registerType(alias, SheetToken.class, t -> t == null ? null : "TOK:" + t.code(),
                s -> s == null ? null : new SimpleSheetToken(s.substring(4)));
        try {
            ParserUtil.refreshBeanPropInfo(UnannotatedSheetBean.class);
            final BeanInfo beanInfo = ParserUtil.getBeanInfo(UnannotatedSheetBean.class);
            final PropInfo tokenProp = beanInfo.getPropInfo("tokenSheet");
            final PropInfo boxProp = beanInfo.getPropInfo("boxSheet");
            assertTrue(tokenProp.hasNamedJsonXmlHandler);
            assertTrue(boxProp.hasNamedJsonXmlHandler);

            final UnannotatedSheetBean bean = new UnannotatedSheetBean();
            bean.tokenSheet = Sheet.rows(List.of("r1"), List.of("c1"), new SheetToken[][] { { new SimpleSheetToken("abc") } });
            final Sheet<String, String, GenericBox<List<Long>>> boxSheet = new Sheet<>(List.of("r1"), List.of("c1"));
            boxSheet.set("r1", "c1", GenericBox.of(List.of(10L, 20L)));
            bean.boxSheet = boxSheet;

            final String json = parser.serialize(bean);
            assertTrue(json.contains("\"TOK:abc\""), json);
            assertTrue(json.contains("[10, 20]"), json);

            final UnannotatedSheetBean restored = parser.deserialize(json, UnannotatedSheetBean.class);
            assertEquals(new SimpleSheetToken("abc"), restored.tokenSheet.get("r1", "c1"));
            assertEquals(List.of(10L, 20L), restored.boxSheet.get("r1", "c1").value);
            assertInstanceOf(Long.class, restored.boxSheet.get("r1", "c1").value.get(0));

            // Declared GenericBox<List<Long>> preserves both columnTypes metadata and null-number substitution
            boxSheet.set("r1", "c1", GenericBox.of(Arrays.asList(10L, null)));
            final String withTypes = parser.serialize(bean, JsonSerConfig.create().setWriteColumnType(true).setWriteNullNumberAsZero(true));
            assertTrue(withTypes.contains("[10, 0]"), withTypes);
            assertTrue(withTypes.contains("GenericBox<java.util.List<Long>>"), withTypes);
        } finally {
            unregisterTypes(List.of(alias), SheetToken.class);
            ParserUtil.refreshBeanPropInfo(UnannotatedSheetBean.class);
        }
    }

    // ==================== #91: Sheet key fallback and column label respect custom BigDecimal/Date/Timestamp handlers ====================

    @Test
    public void testSheetKeyFallbackAndColumnNameRespectCustomDecimalDateAndTimestampHandlers() throws Exception {
        final long suffix = System.nanoTime();
        final String decAlias = "Wave2CCustomDec_" + suffix;
        final String dateAlias = "Wave2CCustomDate_" + suffix;
        final String tsAlias = "Wave2CCustomTs_" + suffix;

        TypeFactory.registerType(decAlias, BigDecimal.class, bd -> bd == null ? null : "BD:" + bd.toString(),
                s -> s == null ? null : new BigDecimal(s.substring(3)));
        TypeFactory.registerType(dateAlias, Date.class, d -> d == null ? null : "DT:" + d.getTime(),
                s -> s == null ? null : new Date(Long.parseLong(s.substring(3))));
        TypeFactory.registerType(tsAlias, Timestamp.class, ts -> ts == null ? null : "TS:" + ts.getTime() + "." + ts.getNanos(), s -> {
            if (s == null) {
                return null;
            }
            final String body = s.substring(3);
            final int dot = body.indexOf('.');
            final Timestamp ts = new Timestamp(Long.parseLong(body.substring(0, dot)));
            ts.setNanos(Integer.parseInt(body.substring(dot + 1)));
            return ts;
        });

        try {
            // 1. Custom named BigDecimal key handler under writeBigDecimalAsPlain=true
            final Type<Sheet<String, BigDecimal, Integer>> decSheetType = Type.of("Sheet<String, " + decAlias + ", Integer>");
            final BigDecimal d1 = new BigDecimal("1E+2");
            final BigDecimal d2 = new BigDecimal("100");
            final Sheet<String, BigDecimal, Integer> decSheet = Sheet.rows(List.of("r1"), List.of(d1, d2), new Integer[][] { { 1, 2 } });
            final JsonSerConfig plainCfg = JsonSerConfig.create().setWriteBigDecimalAsPlain(true).setWriteRowColumnKeyType(true);
            final String decJson = parser.serializeContainer(decSheet, decSheetType, plainCfg);
            assertTrue(decJson.contains("\"columnKeySet\": [\"BD:1E+2\", \"BD:100\"]"), decJson);
            assertTrue(decJson.contains("\"columns\": {\"BD:1E+2\": [1], \"BD:100\": [2]}"), decJson);
            final Sheet<String, BigDecimal, Integer> restoredDec = parser.deserialize(decJson, decSheetType);
            assertEquals(1, restoredDec.get("r1", d1));
            assertEquals(2, restoredDec.get("r1", d2));

            // 2. Custom named Date key handler with two dates differing by 1ms (default config AND ISO_8601_DATE_TIME)
            final Type<Sheet<String, Date, Integer>> dateSheetType = Type.of("Sheet<String, " + dateAlias + ", Integer>");
            final Date dt1 = new Date(1_700_000_000_001L);
            final Date dt2 = new Date(1_700_000_000_002L);
            final Sheet<String, Date, Integer> dateSheet = Sheet.rows(List.of("r1"), List.of(dt1, dt2), new Integer[][] { { 10, 20 } });
            for (final DateTimeFormat fmt : new DateTimeFormat[] { null, DateTimeFormat.ISO_8601_DATE_TIME, DateTimeFormat.LONG }) {
                final JsonSerConfig dateCfg = JsonSerConfig.create().setDateTimeFormat(fmt).setWriteRowColumnKeyType(true);
                final String dateJson = parser.serializeContainer(dateSheet, dateSheetType, dateCfg);
                assertTrue(dateJson.contains("\"columnKeyType\": \"" + dateAlias + "\""), dateJson);
                assertTrue(dateJson.contains("\"columnKeySet\": [\"DT:1700000000001\", \"DT:1700000000002\"]"), dateJson);
                assertTrue(dateJson.contains("\"columns\": {\"DT:1700000000001\": [10], \"DT:1700000000002\": [20]}"), dateJson);
                final Sheet<String, Date, Integer> restoredDate = parser.deserialize(dateJson, dateSheetType);
                assertEquals(10, restoredDate.get("r1", dt1));
                assertEquals(20, restoredDate.get("r1", dt2));
            }

            // 3. Custom named Timestamp key handler with sub-millisecond difference
            final Type<Sheet<String, Timestamp, Integer>> tsSheetType = Type.of("Sheet<String, " + tsAlias + ", Integer>");
            final Timestamp ts1 = new Timestamp(1_700_000_000_000L);
            ts1.setNanos(100);
            final Timestamp ts2 = new Timestamp(1_700_000_000_000L);
            ts2.setNanos(200);
            final Sheet<String, Timestamp, Integer> tsSheet = Sheet.rows(List.of("r1"), List.of(ts1, ts2), new Integer[][] { { 7, 8 } });
            final String tsJson = parser.serializeContainer(tsSheet, tsSheetType, JsonSerConfig.create().setWriteRowColumnKeyType(true));
            assertTrue(tsJson.contains("\"TS:1700000000000.100\""), tsJson);
            assertTrue(tsJson.contains("\"TS:1700000000000.200\""), tsJson);
            final Sheet<String, Timestamp, Integer> restoredTs = parser.deserialize(tsJson, tsSheetType);
            assertEquals(7, restoredTs.get("r1", ts1));
            assertEquals(8, restoredTs.get("r1", ts2));

            // 4. Built-in BigDecimal & Date collision fallback still triggers and round-trips
            final Sheet<String, BigDecimal, Integer> builtinDecSheet = Sheet.rows(List.of("r1"), List.of(d1, d2), new Integer[][] { { 1, 2 } });
            final String builtinDecJson = parser.serialize(builtinDecSheet,
                    JsonSerConfig.create().setWriteBigDecimalAsPlain(true).setWriteRowColumnKeyType(true));
            final Sheet<String, BigDecimal, Integer> restoredBuiltinDec = parser.deserialize(builtinDecJson, Type.of("Sheet<String, BigDecimal, Integer>"));
            assertEquals(1, restoredBuiltinDec.get("r1", d1));
            assertEquals(2, restoredBuiltinDec.get("r1", d2));

            final Sheet<String, Date, Integer> builtinDateSheet = Sheet.rows(List.of("r1"), List.of(dt1, dt2), new Integer[][] { { 3, 4 } });
            final String builtinDateJson = parser.serialize(builtinDateSheet, JsonSerConfig.create().setWriteRowColumnKeyType(true));
            final Sheet<String, Date, Integer> restoredBuiltinDate = parser.deserialize(builtinDateJson, Type.of("Sheet<String, JUDate, Integer>"));
            assertEquals(3, restoredBuiltinDate.get("r1", dt1));
            assertEquals(4, restoredBuiltinDate.get("r1", dt2));
        } finally {
            unregisterTypes(List.of(decAlias, dateAlias, tsAlias));
        }
    }

    // ==================== #92, #233, #358: ParserConfig copyStorage, ConfigMap.clear(), wrapped IdentityHashSet ====================

    @Test
    public void testCopyStoragePreservesAliasedKeysFromWrappedIdentityHashMap() {
        final String key1 = new String("item");
        final String key2 = new String("item");
        final IdentityHashMap<String, Type<?>> identity = new IdentityHashMap<>();
        identity.put(key1, Type.of(Integer.class));
        identity.put(key2, Type.of(Long.class));

        final JsonDeserConfig wrapped = new JsonDeserConfig().setValueTypes(Collections.unmodifiableMap(identity));
        final JsonDeserConfig copied = wrapped.copy();
        final JsonDeserConfig copiedTwice = copied.copy();

        assertEquals(wrapped, copied);
        assertEquals(copied, wrapped);
        assertEquals(wrapped.hashCode(), copied.hashCode());
        assertEquals(wrapped, copiedTwice);
        assertSame(Type.of(Integer.class), copied.getValueType(key1));
        assertSame(Type.of(Long.class), copied.getValueType(key2));
        assertNull(copied.getValueType(new String("item")));
    }

    @Test
    public void testConfigMapClearPreservesLookupPolicyForSharedAndUnsharedMaps() {
        // 1. TreeMap with custom comparator (case-insensitive)
        final TreeMap<String, Integer> tree = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        tree.put("Count", 1);
        tree.put("Total", 2);

        final Map<String, Integer> configTree = ParserConfig.copyConfigMap(tree);
        final Map<String, Integer> sharedSnapshot = ParserConfig.copyConfigMap(configTree);
        assertEquals(2, sharedSnapshot.size());

        // Clear shared ConfigMap: snapshot stays intact, cleared map retains case-insensitive comparator
        configTree.clear();
        assertTrue(configTree.isEmpty());
        assertEquals(2, sharedSnapshot.size());
        assertEquals(Integer.valueOf(1), sharedSnapshot.get("count"));

        configTree.put("Alpha", 42);
        assertEquals(Integer.valueOf(42), configTree.get("alpha"));
        assertEquals(Integer.valueOf(42), configTree.get("ALPHA"));

        // Clear unshared ConfigMap: still retains case-insensitive comparator
        configTree.clear();
        assertTrue(configTree.isEmpty());
        configTree.put("Beta", 99);
        assertEquals(Integer.valueOf(99), configTree.get("beta"));

        // 2. IdentityHashMap
        final String id1 = new String("key");
        final String id2 = new String("key");
        final IdentityHashMap<String, Integer> identity = new IdentityHashMap<>();
        identity.put(id1, 10);
        identity.put(id2, 20);

        final Map<String, Integer> configId = ParserConfig.copyConfigMap(identity);
        final Map<String, Integer> idSnapshot = ParserConfig.copyConfigMap(configId);
        configId.clear();

        assertTrue(configId.isEmpty());
        assertEquals(2, idSnapshot.size());
        assertEquals(Integer.valueOf(10), idSnapshot.get(id1));
        assertEquals(Integer.valueOf(20), idSnapshot.get(id2));

        final String id3 = new String("key");
        final String id4 = new String("key");
        configId.put(id3, 30);
        configId.put(id4, 40);
        assertEquals(2, configId.size());
        assertEquals(Integer.valueOf(30), configId.get(id3));
        assertEquals(Integer.valueOf(40), configId.get(id4));
        assertNull(configId.get(new String("key")));

        // Clear unshared IdentityHashMap-backed ConfigMap
        configId.clear();
        assertTrue(configId.isEmpty());
        configId.put(id1, 1);
        configId.put(id2, 2);
        assertEquals(2, configId.size());
    }

    @Test
    public void testOptionValuePreservesWrappedIdentityHashSetAliases() {
        final String s1 = new String("secret");
        final String s2 = new String("secret");
        final IdentityHashSet<String> ids = new IdentityHashSet<>();
        ids.add(s1);
        ids.add(s2);
        assertEquals(2, ids.size());

        final JsonSerConfig direct = new JsonSerConfig().setIgnoredPropNames(ids);
        final JsonSerConfig wrapped = new JsonSerConfig().setIgnoredPropNames(Collections.unmodifiableSet(ids));
        final JsonSerConfig plain = new JsonSerConfig().setIgnoredPropNames(Set.of("secret"));

        assertEquals(direct, wrapped);
        assertEquals(wrapped, direct);
        assertEquals(direct.hashCode(), wrapped.hashCode());
        assertNotEquals(wrapped, plain);
        assertNotEquals(plain, wrapped);

        final IdentityHashSet<String> otherIds = new IdentityHashSet<>();
        otherIds.add(s1);
        otherIds.add(new String("secret"));
        final JsonSerConfig otherWrapped = new JsonSerConfig().setIgnoredPropNames(Collections.unmodifiableSet(otherIds));
        assertNotEquals(wrapped, otherWrapped);
    }

    @Test
    public void testCopyStorageAndOptionValuePreserveSingleEntryWrappedIdentityMapAndSet() {
        // Single-entry wrapped IdentityHashMap (size cannot collapse during HashMap copy)
        final String key = new String("item");
        final IdentityHashMap<String, Type<?>> identity = new IdentityHashMap<>();
        identity.put(key, Type.of(Long.class));

        final JsonDeserConfig wrapped = new JsonDeserConfig().setValueTypes(Collections.unmodifiableMap(identity));
        assertSame(Type.of(Long.class), wrapped.getValueType(key));
        assertNull(wrapped.getValueType(new String("item")));

        final JsonDeserConfig copied = wrapped.copy();
        final JsonDeserConfig copiedTwice = copied.copy();
        assertSame(Type.of(Long.class), copied.getValueType(key));
        assertNull(copied.getValueType(new String("item")), "copy() must preserve identity lookup even for a single-entry wrapped IdentityHashMap");
        assertSame(Type.of(Long.class), copiedTwice.getValueType(key));
        assertNull(copiedTwice.getValueType(new String("item")));
        assertEquals(wrapped, copied);
        assertEquals(copied, wrapped);
        assertEquals(wrapped.hashCode(), copied.hashCode());

        final JsonDeserConfig plain = new JsonDeserConfig().setValueTypes(Map.of("item", Type.of(Long.class)));
        assertNotEquals(wrapped, plain);
        assertNotEquals(copied, plain);

        // Single-entry wrapped IdentityHashSet in ignoredPropNames
        final String secret = new String("secret");
        final IdentityHashSet<String> singleIdSet = new IdentityHashSet<>();
        singleIdSet.add(secret);

        final JsonSerConfig directSingle = new JsonSerConfig().setIgnoredPropNames(singleIdSet);
        final JsonSerConfig wrappedSingle = new JsonSerConfig().setIgnoredPropNames(Collections.unmodifiableSet(singleIdSet));
        final JsonSerConfig copiedSingle = wrappedSingle.copy();
        final JsonSerConfig plainSingle = new JsonSerConfig().setIgnoredPropNames(Set.of("secret"));

        assertEquals(directSingle, wrappedSingle);
        assertEquals(wrappedSingle, copiedSingle);
        assertEquals(directSingle.hashCode(), wrappedSingle.hashCode());
        assertEquals(wrappedSingle.hashCode(), copiedSingle.hashCode());
        assertNotEquals(wrappedSingle, plainSingle);
        assertNotEquals(copiedSingle, plainSingle);

        final IdentityHashSet<String> distinctRefSet = new IdentityHashSet<>();
        distinctRefSet.add(new String("secret"));
        assertNotEquals(wrappedSingle, new JsonSerConfig().setIgnoredPropNames(Collections.unmodifiableSet(distinctRefSet)));

        // Access-ordered LinkedHashMap order must not be disturbed by identity-lookup detection during copy/equals/hashCode
        final LinkedHashMap<String, Type<?>> accessOrdered = new LinkedHashMap<>(16, 0.75f, true);
        accessOrdered.put("first", Type.of(String.class));
        accessOrdered.put("second", Type.of(Integer.class));
        final JsonDeserConfig orderedCfg = new JsonDeserConfig().setValueTypes(Collections.unmodifiableMap(accessOrdered));
        final JsonDeserConfig orderedCopy = orderedCfg.copy();
        assertEquals(orderedCfg, orderedCopy);
        assertEquals(List.of("first", "second"), new ArrayList<>(accessOrdered.keySet()));
    }

    // ==================== #93, #149, #359: Isolated-classloader BeanInfo refresh(null), lock-free hit, mixed-loader uncached ====================

    private static URLClassLoader isolatedBeanLoader() {
        final URL location = Wave2CIsolatedBeans.class.getProtectionDomain().getCodeSource().getLocation();
        final String prefix = Wave2CIsolatedBeans.class.getName();
        return new URLClassLoader(new URL[] { location }, Wave2CIsolatedBeans.class.getClassLoader()) {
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

    @Test
    @SuppressWarnings("deprecation")
    public void testRefreshBeanPropInfoNullIsSafeWithPopulatedIsolatedPools() throws Exception {
        try (var loader = isolatedBeanLoader()) {
            final Class<?> isolatedItem = loader.loadClass(Wave2CIsolatedBeans.Item.class.getName());
            final BeanInfo info = ParserUtil.getBeanInfo(isolatedItem);
            assertNotNull(info);
            // Populate lookup cache on the isolated BeanInfo
            assertNotNull(info.getPropInfo("label"));
            assertNull(info.getPropInfo("nonExistentProp"));

            assertDoesNotThrow(() -> ParserUtil.refreshBeanPropInfo(null));
            // Entry remains cached, and lookup still succeeds after cache clear
            assertSame(info, ParserUtil.getBeanInfo(isolatedItem));
            assertNotNull(info.getPropInfo("label"));
        }
    }

    @Test
    @Timeout(10)
    public void testGetBeanInfoIsolatedCacheHitDoesNotAcquireGlobalMonitor() throws Exception {
        final Field poolField = ParserUtil.class.getDeclaredField("beanInfoPool");
        poolField.setAccessible(true);
        final Object globalPoolLock = poolField.get(null);

        try (var loader = isolatedBeanLoader()) {
            final Class<?> isolatedItem = loader.loadClass(Wave2CIsolatedBeans.Item.class.getName());
            final BeanInfo expected = ParserUtil.getBeanInfo(isolatedItem);

            final CountDownLatch lockHeld = new CountDownLatch(1);
            final CountDownLatch releaseLock = new CountDownLatch(1);
            final ExecutorService executor = Executors.newSingleThreadExecutor();
            try {
                final Future<?> holder = executor.submit(() -> {
                    synchronized (globalPoolLock) {
                        lockHeld.countDown();
                        try {
                            releaseLock.await(5, TimeUnit.SECONDS);
                        } catch (final InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }
                });

                assertTrue(lockHeld.await(5, TimeUnit.SECONDS));
                // Must succeed immediately without waiting on globalPoolLock
                final BeanInfo hit = ParserUtil.getBeanInfo(isolatedItem);
                assertSame(expected, hit);

                releaseLock.countDown();
                holder.get(5, TimeUnit.SECONDS);
            } finally {
                releaseLock.countDown();
                executor.shutdownNow();
            }
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    public void testGetBeanInfoMixedClassLoadersReturnsWorkingUncachedBeanInfo() throws Exception {
        final Field poolField = ParserUtil.class.getDeclaredField("beanInfoPool");
        poolField.setAccessible(true);
        final Map<java.lang.reflect.Type, BeanInfo> globalPool = (Map<java.lang.reflect.Type, BeanInfo>) poolField.get(null);

        final Field isolatedField = ParserUtil.class.getDeclaredField("ISOLATED_POOLS");
        isolatedField.setAccessible(true);
        final ClassValue<Map<java.lang.reflect.Type, BeanInfo>> isolatedPools = (ClassValue<Map<java.lang.reflect.Type, BeanInfo>>) isolatedField.get(null);

        try (var groupLoader = isolatedBeanLoader();
             var itemLoader = isolatedBeanLoader()) {
            final Class<?> groupClass = groupLoader.loadClass(Wave2CIsolatedBeans.Group.class.getName());
            final Class<?> itemClass = itemLoader.loadClass(Wave2CIsolatedBeans.Item.class.getName());
            final ParameterizedType mixedType = new ParameterizedType() {
                @Override
                public java.lang.reflect.Type[] getActualTypeArguments() {
                    return new java.lang.reflect.Type[] { itemClass };
                }

                @Override
                public java.lang.reflect.Type getRawType() {
                    return groupClass;
                }

                @Override
                public java.lang.reflect.Type getOwnerType() {
                    return null;
                }
            };

            assertSame(void.class, ReflectiveTypes.cacheOwner(mixedType));

            final BeanInfo first = ParserUtil.getBeanInfo(mixedType);
            final BeanInfo second = ParserUtil.getBeanInfo(mixedType);

            assertNotSame(first, second);
            final PropInfo valueProp = first.getPropInfo("value");
            assertNotNull(valueProp);
            assertSame(itemClass, valueProp.clazz);

            // Functional check: set and get property on an instance
            final Object groupInstance = groupClass.getDeclaredConstructor().newInstance();
            final Object itemInstance = itemClass.getDeclaredConstructor().newInstance();
            first.setPropValue(groupInstance, "value", itemInstance);
            assertSame(itemInstance, first.getPropValue(groupInstance, "value"));

            // Neither global pool nor either isolated pool retains the mixed declaration
            assertFalse(globalPool.containsKey(mixedType));
            assertFalse(isolatedPools.get(groupClass).containsKey(mixedType));
            assertFalse(isolatedPools.get(itemClass).containsKey(mixedType));
        }
    }

    // ==================== #207: JsonArrayIterator.beginRead rejects reentrant & concurrent reads ====================

    @Test
    public void testJsonArrayIteratorRejectsReentrantReadAndCompletesOuterReadCleanly() {
        final AtomicReference<java.util.Iterator<Map<String, Object>>> iterRef = new AtomicReference<>();
        final AtomicBoolean reentrantChecked = new AtomicBoolean(false);
        final String[] chunks = { "[{\"a\": 1},", "{\"a\": 2}]" };
        final Reader reentrantReader = new Reader() {
            private int index;

            @Override
            public int read(final char[] cbuf, final int off, final int len) {
                if (index >= chunks.length) {
                    return -1;
                }
                final String chunk = chunks[index++];
                if (index == 2 && reentrantChecked.compareAndSet(false, true)) {
                    final var iter = iterRef.get();
                    final IllegalStateException hasNextEx = assertThrows(IllegalStateException.class, iter::hasNext);
                    assertTrue(hasNextEx.getMessage().contains("already in progress"), hasNextEx.getMessage());
                    final IllegalStateException nextEx = assertThrows(IllegalStateException.class, iter::next);
                    assertTrue(nextEx.getMessage().contains("already in progress"), nextEx.getMessage());
                }
                chunk.getChars(0, chunk.length(), cbuf, off);
                return chunk.length();
            }

            @Override
            public void close() {
                // no-op
            }
        };

        try (Stream<Map<String, Object>> stream = parser.stream(reentrantReader, true, Type.of("Map<String, Object>"))) {
            final var iter = stream.iterator();
            iterRef.set(iter);
            assertTrue(iter.hasNext());
            assertEquals(Map.of("a", 1), iter.next());
            assertTrue(iter.hasNext());
            assertEquals(Map.of("a", 2), iter.next());
            assertFalse(iter.hasNext());
            assertTrue(reentrantChecked.get());
        }
    }

    @Test
    @Timeout(10)
    public void testJsonArrayIteratorRejectsConcurrentReadAndCompletesOuterReadCleanly() throws Exception {
        final CountDownLatch insideRead = new CountDownLatch(1);
        final CountDownLatch allowResume = new CountDownLatch(1);
        final String[] chunks = { "[{\"a\": 1},", "{\"a\": 2}]" };
        final Reader blockingReader = new Reader() {
            private int index;

            @Override
            public int read(final char[] cbuf, final int off, final int len) {
                if (index >= chunks.length) {
                    return -1;
                }
                final String chunk = chunks[index++];
                if (index == 2) {
                    insideRead.countDown();
                    try {
                        allowResume.await(5, TimeUnit.SECONDS);
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                chunk.getChars(0, chunk.length(), cbuf, off);
                return chunk.length();
            }

            @Override
            public void close() {
                // no-op
            }
        };

        final ExecutorService executor = Executors.newSingleThreadExecutor();
        try (Stream<Map<String, Object>> stream = parser.stream(blockingReader, true, Type.of("Map<String, Object>"))) {
            final var iter = stream.iterator();
            assertTrue(iter.hasNext());
            assertEquals(Map.of("a", 1), iter.next());

            final Future<Map<String, Object>> outerNext = executor.submit(() -> {
                assertTrue(iter.hasNext());
                return iter.next();
            });

            assertTrue(insideRead.await(5, TimeUnit.SECONDS));
            final IllegalStateException hasNextEx = assertThrows(IllegalStateException.class, iter::hasNext);
            assertTrue(hasNextEx.getMessage().contains("already in progress"), hasNextEx.getMessage());
            final IllegalStateException nextEx = assertThrows(IllegalStateException.class, iter::next);
            assertTrue(nextEx.getMessage().contains("already in progress"), nextEx.getMessage());

            allowResume.countDown();
            assertEquals(Map.of("a", 2), outerNext.get(5, TimeUnit.SECONDS));
            assertFalse(iter.hasNext());
        } finally {
            allowResume.countDown();
            executor.shutdownNow();
        }
    }

    // ==================== #241: writeBean preserves CharSequence element declaration in nested containers under writeNullStringAsEmpty ====================

    public static class NestedCharSequenceBean {
        public List<List<CharSequence>> nestedList;
        public List<CharSequence>[] listArray;
        public List<CharSequence[]> arrayList;
        public CharSequence[][] matrix;
        public Map<String, List<CharSequence>> mapOfLists;
        public List<List<CharSequence>[]> listOfListArrays;
        public Map<String, List<CharSequence>[]> mapOfListArrays;
        @JsonXmlField(type = "Map<BooleanChar, List<CharSequence>[]>")
        public Map<Boolean, List<CharSequence>[]> namedKeyMapOfListArrays;
    }

    @Test
    @SuppressWarnings("unchecked")
    public void testWriteBeanPreservesNestedCharSequenceElementsUnderWriteNullStringAsEmpty() {
        final NestedCharSequenceBean bean = new NestedCharSequenceBean();
        bean.nestedList = List.of(Arrays.asList("a", null));
        bean.listArray = new ArrayList[] { new ArrayList<>(Arrays.asList("b", null)) };
        bean.arrayList = Collections.singletonList(new CharSequence[] { "c", null });
        bean.matrix = new CharSequence[][] { { "d", null } };
        bean.mapOfLists = Map.of("k", Arrays.asList("e", null));
        bean.listOfListArrays = Collections.singletonList((List<CharSequence>[]) new ArrayList[] { new ArrayList<>(Arrays.asList("b", null)) });
        bean.mapOfListArrays = Map.of("k", new ArrayList[] { new ArrayList<>(Arrays.asList("b", null)) });
        bean.namedKeyMapOfListArrays = Map.of(true, new ArrayList[] { new ArrayList<>(Arrays.asList("b", null)) });

        final String withFlag = parser.serialize(bean, JsonSerConfig.create().setWriteNullStringAsEmpty(true));
        assertTrue(withFlag.contains("\"nestedList\": [[\"a\", \"\"]]"), withFlag);
        assertTrue(withFlag.contains("\"listArray\": [[\"b\", \"\"]]"), withFlag);
        assertTrue(withFlag.contains("\"arrayList\": [[\"c\", \"\"]]"), withFlag);
        assertTrue(withFlag.contains("\"matrix\": [[\"d\", \"\"]]"), withFlag);
        assertTrue(withFlag.contains("\"mapOfLists\": {\"k\": [\"e\", \"\"]}"), withFlag);
        assertTrue(withFlag.contains("\"listOfListArrays\": [[[\"b\", \"\"]]]"), withFlag);
        assertTrue(withFlag.contains("\"mapOfListArrays\": {\"k\": [[\"b\", \"\"]]}"), withFlag);
        assertTrue(withFlag.contains("\"namedKeyMapOfListArrays\": {\"Y\": [[\"b\", \"\"]]}"), withFlag);

        final String withoutFlag = parser.serialize(bean, JsonSerConfig.create().setWriteNullStringAsEmpty(false));
        assertTrue(withoutFlag.contains("\"nestedList\": [[\"a\", null]]"), withoutFlag);
        assertTrue(withoutFlag.contains("\"listArray\": [[\"b\", null]]"), withoutFlag);
        assertTrue(withoutFlag.contains("\"arrayList\": [[\"c\", null]]"), withoutFlag);
        assertTrue(withoutFlag.contains("\"matrix\": [[\"d\", null]]"), withoutFlag);
        assertTrue(withoutFlag.contains("\"mapOfLists\": {\"k\": [\"e\", null]}"), withoutFlag);
        assertTrue(withoutFlag.contains("\"listOfListArrays\": [[[\"b\", null]]]"), withoutFlag);
        assertTrue(withoutFlag.contains("\"mapOfListArrays\": {\"k\": [[\"b\", null]]}"), withoutFlag);
        assertTrue(withoutFlag.contains("\"namedKeyMapOfListArrays\": {\"Y\": [[\"b\", null]]}"), withoutFlag);
    }

    // ==================== #357: KryoParser.hasCustomCopy @DefaultSerializer and parser-local override branches ====================

    public static final class DummyKryoSerializer extends Serializer<Object> {
        @Override
        public void write(final Kryo kryo, final Output output, final Object object) {
            // no-op
        }

        @Override
        public Object read(final Kryo kryo, final Input input, final Class<?> type) {
            return null;
        }
    }

    @DefaultSerializer(DummyKryoSerializer.class)
    public static final class AnnotatedCustomCopyTarget {
    }

    public static final class LocalSerializerTarget {
    }

    public static final class LocalSerializerWithIdTarget {
    }

    public static final class GlobalOverriddenTarget {
    }

    public static final class GlobalWithIdOverriddenTarget {
    }

    @Test
    public void testKryoHasCustomCopyDefaultSerializerLocalRegistrationsAndOverridePrecedence() {
        final KryoParser localParser = ParserFactory.createKryoParser();
        final KryoParser otherParser = ParserFactory.createKryoParser();
        final Serializer<Object> customSerializer = new DummyKryoSerializer();

        // 1. @DefaultSerializer branch
        assertTrue(localParser.hasCustomCopy(AnnotatedCustomCopyTarget.class));

        // 2. Parser-local serializer registration (without ID and with ID)
        assertFalse(localParser.hasCustomCopy(LocalSerializerTarget.class));
        localParser.register(LocalSerializerTarget.class, customSerializer);
        assertTrue(localParser.hasCustomCopy(LocalSerializerTarget.class));
        assertFalse(otherParser.hasCustomCopy(LocalSerializerTarget.class));

        assertFalse(localParser.hasCustomCopy(LocalSerializerWithIdTarget.class));
        localParser.register(LocalSerializerWithIdTarget.class, customSerializer, 1_983_101);
        assertTrue(localParser.hasCustomCopy(LocalSerializerWithIdTarget.class));
        assertFalse(otherParser.hasCustomCopy(LocalSerializerWithIdTarget.class));

        // 3. Global serializer overridden by parser-local default registration (without ID and with ID)
        synchronized (ParserFactory._kryoRegistrationLock) {
            try {
                ParserFactory.registerKryo(GlobalOverriddenTarget.class, customSerializer);
                ParserFactory.registerKryo(GlobalWithIdOverriddenTarget.class, customSerializer, 1_983_102);

                final KryoParser overridingParser = ParserFactory.createKryoParser();
                final KryoParser untouchedParser = ParserFactory.createKryoParser();
                assertTrue(overridingParser.hasCustomCopy(GlobalOverriddenTarget.class));
                assertTrue(overridingParser.hasCustomCopy(GlobalWithIdOverriddenTarget.class));

                overridingParser.register(GlobalOverriddenTarget.class);
                overridingParser.register(GlobalWithIdOverriddenTarget.class, 1_983_103);

                assertFalse(overridingParser.hasCustomCopy(GlobalOverriddenTarget.class));
                assertFalse(overridingParser.hasCustomCopy(GlobalWithIdOverriddenTarget.class));
                assertTrue(untouchedParser.hasCustomCopy(GlobalOverriddenTarget.class));
                assertTrue(untouchedParser.hasCustomCopy(GlobalWithIdOverriddenTarget.class));
            } finally {
                clearGlobalKryoRegistration(GlobalOverriddenTarget.class);
                clearGlobalKryoRegistration(GlobalWithIdOverriddenTarget.class);
                ParserFactory._kryoRegistrationVersion.incrementAndGet();
            }
        }
    }

    private static void clearGlobalKryoRegistration(final Class<?> type) {
        ParserFactory._kryoClassSet.remove(type);
        ParserFactory._kryoClassIdMap.remove(type);
        ParserFactory._kryoClassSerializerMap.remove(type);
        ParserFactory._kryoClassSerializerIdMap.remove(type);
        ParserFactory._kryoRegistrationOrder.remove(type);
    }

    // ==================== #360: BeanInfo.setPropValue rejects null read-only intermediate before child instantiation ====================

    public static class TrackedChild {
        static final AtomicInteger CONSTRUCTED = new AtomicInteger();
        private String name;

        public TrackedChild() {
            CONSTRUCTED.incrementAndGet();
        }

        TrackedChild(final String initialName) {
            this.name = initialName;
        }

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }
    }

    @com.landawn.abacus.annotation.Entity
    public static class ReadOnlyIntermediateParent {
        private final TrackedChild liveChild;
        private String tag;

        public ReadOnlyIntermediateParent() {
            this.liveChild = null;
        }

        public ReadOnlyIntermediateParent(final TrackedChild liveChild) {
            this.liveChild = liveChild;
        }

        public String getTag() {
            return tag;
        }

        public void setTag(final String tag) {
            this.tag = tag;
        }

        public TrackedChild getChild() {
            return liveChild;
        }

        public Set<TrackedChild> getChildSet() {
            return null;
        }

        public List<TrackedChild> getChildList() {
            return null;
        }
    }

    @Test
    public void testSetPropValueRejectsNullReadOnlyIntermediateBeforeConstructingChild() {
        final BeanInfo beanInfo = ParserUtil.getBeanInfo(ReadOnlyIntermediateParent.class);
        ParserUtil.getBeanInfo(TrackedChild.class); // Prime BeanInfo metadata before counting setPropValue allocations
        assertTrue(beanInfo.getPropInfo("child").isReadOnlyProperty);
        assertTrue(beanInfo.getPropInfo("childSet").isReadOnlyProperty);
        assertTrue(beanInfo.getPropInfo("childList").isReadOnlyProperty);

        TrackedChild.CONSTRUCTED.set(0);
        final ReadOnlyIntermediateParent emptyParent = new ReadOnlyIntermediateParent();
        for (final boolean ignoreUnmatched : new boolean[] { false, true }) {
            assertThrows(UnsupportedOperationException.class, () -> beanInfo.setPropValue(emptyParent, "child.name", "Alice", ignoreUnmatched));
            assertEquals(0, TrackedChild.CONSTRUCTED.get(), "Bean child constructor must not run for null read-only intermediate");

            assertThrows(UnsupportedOperationException.class, () -> beanInfo.setPropValue(emptyParent, "childSet.name", "Alice", ignoreUnmatched));
            assertEquals(0, TrackedChild.CONSTRUCTED.get(), "Set element constructor must not run for null read-only intermediate");

            assertThrows(UnsupportedOperationException.class, () -> beanInfo.setPropValue(emptyParent, "childList.name", "Alice", ignoreUnmatched));
            assertEquals(0, TrackedChild.CONSTRUCTED.get(), "List element constructor must not run for null read-only intermediate");
        }

        // Positive check: when the read-only intermediate is already non-null, leaf update succeeds
        final TrackedChild existing = new TrackedChild("initial");
        final ReadOnlyIntermediateParent populatedParent = new ReadOnlyIntermediateParent(existing);
        assertTrue(beanInfo.setPropValue(populatedParent, "child.name", "updated", false));
        assertEquals("updated", existing.getName());
        assertEquals(0, TrackedChild.CONSTRUCTED.get());
    }

    // ==================== Helpers ====================

    private static <T> String serializeToJson(final Type<T> type, final T value, final JsonXmlSerConfig<?> config) throws IOException {
        final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();
        try {
            type.serializeTo(writer, value, config);
            return writer.toString();
        } finally {
            Objectory.recycle(writer);
        }
    }

    @SuppressWarnings("unchecked")
    private static void unregisterTypes(final List<String> names, final Class<?>... classes) throws Exception {
        final Field poolField = TypeFactory.class.getDeclaredField("typePool");
        poolField.setAccessible(true);
        final Map<String, Type<?>> typePool = (Map<String, Type<?>>) poolField.get(null);

        final Field cacheField = TypeFactory.class.getDeclaredField("javaType2TypeCache");
        cacheField.setAccessible(true);
        final Map<java.lang.reflect.Type, Type<?>> classCache = (Map<java.lang.reflect.Type, Type<?>>) cacheField.get(null);

        for (final String name : names) {
            typePool.keySet().removeIf(k -> k.contains(name));
        }
        for (final Class<?> cls : classes) {
            classCache.remove(cls);
            typePool.remove(cls.getCanonicalName());
            typePool.remove(cls.getName());
        }
    }
}

final class Wave2CIsolatedBeans {
    public static class Item {
        private String label;

        public String getLabel() {
            return label;
        }

        public void setLabel(final String label) {
            this.label = label;
        }
    }

    public static class Group<T> {
        private T value;

        public T getValue() {
            return value;
        }

        public void setValue(final T value) {
            this.value = value;
        }
    }
}
