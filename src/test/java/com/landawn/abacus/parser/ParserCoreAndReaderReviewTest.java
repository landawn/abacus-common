package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.lang.reflect.TypeVariable;
import java.nio.charset.StandardCharsets;
import java.sql.Time;
import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumMap;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.annotation.JsonXmlConfig;
import com.landawn.abacus.annotation.JsonXmlField;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.Beans;
import com.landawn.abacus.util.ByteArrayOutputStream;
import com.landawn.abacus.util.Dataset;
import com.landawn.abacus.util.DateTimeFormat;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.NamingPolicy;
import com.landawn.abacus.util.RowDataset;
import com.landawn.abacus.util.Sheet;

@Tag("unit")
class ParserCoreAndReaderReviewTest extends TestBase {

    public enum Color {
        RED, GREEN, BLUE
    }

    public abstract static class BaseEnumMap<E extends Enum<E>, V> extends EnumMap<E, V> {
        protected BaseEnumMap(final Class<E> keyType) {
            super(keyType);
        }
    }

    public static class ColorEnumMap extends BaseEnumMap<Color, Integer> {
        public ColorEnumMap() {
            super(Color.class);
        }
    }

    static final class CustomJsonXmlSerConfig extends JsonXmlSerConfig<CustomJsonXmlSerConfig> {
    }

    public static class AnnotatedValueTypeHolder<T> {
        @JsonXmlField(type = "List<Integer>")
        private Object numbers;

        private T item;

        public Object getNumbers() {
            return numbers;
        }

        public void setNumbers(final Object numbers) {
            this.numbers = numbers;
        }

        public T getItem() {
            return item;
        }

        public void setItem(final T item) {
            this.item = item;
        }
    }

    public record PersonWithDerivedGetter(String first, String last) {
        public String getFull() {
            return first + " " + last;
        }
    }

    public static class SqlDateTimeFormattedBean {
        @JsonXmlField(dateFormat = "uuuu-MM-dd", timeZone = "UTC")
        private java.sql.Date birthDate;

        @JsonXmlField(dateFormat = "hh:mm a", timeZone = "UTC")
        private Time alarmTime;

        @JsonXmlField(dateFormat = "yyyy-MM-dd HH:mm:ss", timeZone = "UTC")
        private java.util.Calendar calendar;

        public java.sql.Date getBirthDate() {
            return birthDate;
        }

        public void setBirthDate(final java.sql.Date birthDate) {
            this.birthDate = birthDate;
        }

        public Time getAlarmTime() {
            return alarmTime;
        }

        public void setAlarmTime(final Time alarmTime) {
            this.alarmTime = alarmTime;
        }

        public java.util.Calendar getCalendar() {
            return calendar;
        }

        public void setCalendar(final java.util.Calendar calendar) {
            this.calendar = calendar;
        }
    }

    @JsonXmlConfig(namingPolicy = NamingPolicy.SNAKE_CASE)
    public static class ExplicitAliasWinsBean {
        private String firstName;

        @JsonXmlField(name = "first_name")
        private String overrideValue;

        public String getFirstName() {
            return firstName;
        }

        public void setFirstName(final String firstName) {
            this.firstName = firstName;
        }

        public String getOverrideValue() {
            return overrideValue;
        }

        public void setOverrideValue(final String overrideValue) {
            this.overrideValue = overrideValue;
        }
    }

    public enum WrongEnum {
        X
    }

    public static class DuplicateExplicitAliasBean {
        @JsonXmlField(aliases = { "dup" })
        private String a;

        @JsonXmlField(aliases = { "dup" })
        private String b;

        public String getA() {
            return a;
        }

        public void setA(final String a) {
            this.a = a;
        }

        public String getB() {
            return b;
        }

        public void setB(final String b) {
            this.b = b;
        }
    }

    public static class DuplicateExplicitNameBean {
        @JsonXmlField(name = "dup")
        private String a;

        @JsonXmlField(name = "dup")
        private String b;

        public String getA() {
            return a;
        }

        public void setA(final String a) {
            this.a = a;
        }

        public String getB() {
            return b;
        }

        public void setB(final String b) {
            this.b = b;
        }
    }

    public static class BoundedArrayBox<T extends Number> {
        private T[] values;

        public T[] getValues() {
            return values;
        }

        public void setValues(final T[] values) {
            this.values = values;
        }
    }

    @com.landawn.abacus.annotation.Entity
    public static class ReadOnlyAlpha {
        private String tag;

        public String getCode() {
            return "A";
        }

        public String getTag() {
            return tag;
        }

        public void setTag(final String tag) {
            this.tag = tag;
        }
    }

    @com.landawn.abacus.annotation.Entity
    public static class ReadOnlyBeta {
        private String tag;

        public String getCode() {
            return "B";
        }

        public String getTag() {
            return tag;
        }

        public void setTag(final String tag) {
            this.tag = tag;
        }
    }

    @Test
    void jsonXmlSerConfigEqualsHashCodeAndToStringIncludeAllDeclaredSettings() {
        final CustomJsonXmlSerConfig a = new CustomJsonXmlSerConfig();
        final CustomJsonXmlSerConfig b = new CustomJsonXmlSerConfig();
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());

        b.setWriteLongAsString(true);
        assertNotEquals(a, b);

        a.setWriteLongAsString(true)
                .setPrettyFormat(true)
                .setDateTimeFormat(DateTimeFormat.ISO_8601_DATE_TIME)
                .setWriteBigDecimalAsPlain(true)
                .setCircularReferenceSupported(true)
                .setPropNamingPolicy(NamingPolicy.SNAKE_CASE);
        b.setPrettyFormat(true)
                .setDateTimeFormat(DateTimeFormat.ISO_8601_DATE_TIME)
                .setWriteBigDecimalAsPlain(true)
                .setCircularReferenceSupported(true)
                .setPropNamingPolicy(NamingPolicy.SNAKE_CASE);
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        assertTrue(a.toString().contains("writeBigDecimalAsPlain=true"));
        assertTrue(a.toString().contains("propNamingPolicy=SNAKE_CASE"));
    }

    @Test
    void multiHopEnumMapSubclassResolvesKeyTypeThroughTypeVariableChain() {
        final JsonParser jp = ParserFactory.createJsonParser();
        final ColorEnumMap restored = jp.deserialize("{\"RED\": 10, \"BLUE\": 20}", JsonDeserConfig.create().setMapKeyType(Color.class), ColorEnumMap.class);
        assertEquals(2, restored.size());
        assertEquals(10, restored.get(Color.RED));
        assertEquals(20, restored.get(Color.BLUE));

        assertThrows(ParsingException.class, () -> jp.deserialize("{\"X\": 1}", JsonDeserConfig.create().setMapKeyType(WrongEnum.class), ColorEnumMap.class));
    }

    @Test
    void circularReferenceDetectionCoversSelfReferencingDatasetAndSheet() {
        final JsonParser jp = ParserFactory.createJsonParser();
        final List<Object> col = new ArrayList<>();
        col.add("placeholder");
        final Dataset ds = new RowDataset(List.of("self"), List.of(col));
        ds.set(0, 0, ds);

        assertThrows(ParsingException.class, () -> jp.serialize(ds));
        final String json = jp.serialize(ds, JsonSerConfig.create().setCircularReferenceSupported(true));
        assertTrue(json.contains("null"), json);

        final Sheet<String, String, Object> sheet = new Sheet<>(List.of("r1"), List.of("c1"));
        sheet.setRow("r1", List.of(sheet));
        assertThrows(ParsingException.class, () -> jp.serialize(sheet));
        final String sheetJson = jp.serialize(sheet, JsonSerConfig.create().setCircularReferenceSupported(true));
        assertTrue(sheetJson.contains("null"), sheetJson);
    }

    @Test
    void deserializationConfigHonorsJsonXmlTypeAndDisplaysParameterizedBeanType() {
        final JsonDeserConfig cfg = JsonDeserConfig.create()
                .setValueTypesByBeanClass(Type.of("com.landawn.abacus.parser.ParserCoreAndReaderReviewTest$AnnotatedValueTypeHolder<Long>").reflectType());
        assertEquals("List<Integer>", cfg.getValueType("numbers").name());
        assertEquals(Long.class, cfg.getValueType("item").javaType());
        assertTrue(cfg.toString().contains("AnnotatedValueTypeHolder<") && cfg.toString().contains("Long>"), cfg.toString());
    }

    @Test
    void binaryParserSupportStreamsMultiChunkAndPaddedTailBase64Losslessly() throws IOException {
        for (final int length : new int[] { 0, 1, 2, 3, 47, 48, 49, 50, 125 }) {
            final byte[] raw = new byte[length];
            for (int i = 0; i < length; i++) {
                raw[i] = (byte) (i * 37 + 11);
            }
            final ByteArrayOutputStream baos = new ByteArrayOutputStream(length);
            baos.write(raw);
            final StringWriter sw = new StringWriter();
            BinaryParserSupport.writeBase64(baos, sw);
            assertEquals(Base64.getEncoder().encodeToString(raw), sw.toString());
            assertArrayEquals(raw, Base64.getDecoder().decode(sw.toString().getBytes(StandardCharsets.ISO_8859_1)));
        }
    }

    @Test
    void recordWithDerivedGetterRoundTripsThroughJsonAndBeansMapConversion() {
        final PersonWithDerivedGetter person = new PersonWithDerivedGetter("Ada", "Lovelace");
        final String json = N.toJson(person);
        final PersonWithDerivedGetter fromJson = N.fromJson(json, PersonWithDerivedGetter.class);
        assertEquals(person, fromJson);

        final PersonWithDerivedGetter fromMap = Beans.mapToBean(Map.of("first", "Grace", "last", "Hopper", "full", "ignored"), PersonWithDerivedGetter.class);
        assertEquals(new PersonWithDerivedGetter("Grace", "Hopper"), fromMap);
    }

    @Test
    void sqlDateTimeAndGregorianCalendarFormatAndParseConsistently() {
        final SqlDateTimeFormattedBean bean = new SqlDateTimeFormattedBean();
        bean.setBirthDate(new java.sql.Date(java.time.Instant.parse("2024-05-19T00:00:00Z").toEpochMilli()));
        bean.setAlarmTime(new Time(13 * 3600_000L + 45 * 60_000L));
        final GregorianCalendar cal = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
        cal.clear();
        cal.set(2024, 4, 19, 13, 45, 30);
        bean.setCalendar(cal);

        final String json = N.toJson(bean);
        assertTrue(json.contains("\"2024-05-19\""), json);
        assertTrue(json.contains("\"01:45 PM\""), json);
        assertTrue(json.contains("\"2024-05-19 13:45:30\""), json);

        final SqlDateTimeFormattedBean restored = N.fromJson(json, SqlDateTimeFormattedBean.class);
        assertEquals(bean.getBirthDate().getTime(), restored.getBirthDate().getTime());
        assertEquals(bean.getAlarmTime().getTime(), restored.getAlarmTime().getTime());
        assertEquals(cal.getTimeInMillis(), restored.getCalendar().getTimeInMillis());
    }

    @Test
    void explicitJsonXmlFieldNameWinsOverDerivedNamingCollisionAndRejectsExplicitDuplicates() {
        final ExplicitAliasWinsBean restored = N.fromJson("{\"first_name\": \"explicit\", \"firstName\": \"original\"}", ExplicitAliasWinsBean.class);
        assertEquals("explicit", restored.getOverrideValue());
        assertEquals("original", restored.getFirstName());

        assertThrows(IllegalArgumentException.class, () -> ParserUtil.getBeanInfo(DuplicateExplicitAliasBean.class));
        assertThrows(IllegalArgumentException.class, () -> ParserUtil.getBeanInfo(DuplicateExplicitNameBean.class));
    }

    @Test
    void boundedGenericArrayPropertyAndPropInfoEqualityAndTypeVariableGuard() {
        final BoundedArrayBox<?> restored = N.fromJson("{\"values\": [1, 2]}", BoundedArrayBox.class);
        assertArrayEquals(new Number[] { 1, 2 }, restored.getValues());

        final ParserUtil.PropInfo alphaCode = ParserUtil.getBeanInfo(ReadOnlyAlpha.class).getPropInfo("code");
        final ParserUtil.PropInfo betaCode = ParserUtil.getBeanInfo(ReadOnlyBeta.class).getPropInfo("code");
        assertNotEquals(alphaCode, betaCode);

        final TypeVariable<?> tv = BoundedArrayBox.class.getTypeParameters()[0];
        assertThrows(IllegalArgumentException.class, () -> ParserUtil.getBeanInfo(tv, true));
    }

    @Test
    void unquotedEscapedLeadingWhitespacePreservesDecodedCharactersInStringAndStreamReaders() {
        final JsonParser jp = ParserFactory.createJsonParser();
        assertEquals(List.of("abc"), jp.deserialize("[\\u0020abc]", Type.ofList(String.class)));
        assertEquals(List.of("xyz"), jp.deserialize("[\\nxyz]", Type.ofList(String.class)));
        assertEquals(Map.of("k", 1), jp.deserialize("{\\u0020k: 1}", Type.ofMap(String.class, Integer.class)));

        final JsonReader streamReader = JsonStreamReader.parse(new StringReader("[\\u0020abc,\\nxyz]"), new char[4], new char[8]);
        try {
            assertEquals(JsonReader.START_BRACKET, streamReader.nextToken());
            assertEquals(JsonReader.COMMA, streamReader.nextToken());
            assertEquals("abc", streamReader.getText());
        } finally {
            streamReader.close();
        }

        assertEquals(List.of("abc", "xyz"), jp.deserialize(new StringReader("[\\u0020abc,\\nxyz]"), Type.ofList(String.class)));
    }

    @Test
    void streamReaderFailsCleanlyOnNonProgressingZeroReadReader() {
        final Reader stuckReader = new Reader() {
            int calls;

            @Override
            public int read(final char[] cbuf, final int off, final int len) {
                assertTrue(++calls <= 2);
                return 0;
            }

            @Override
            public void close() {
            }
        };
        final JsonParser jp = ParserFactory.createJsonParser();
        assertThrows(ParsingException.class, () -> jp.deserialize(stuckReader, List.class));
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    @Test
    void jsonDeserConfigRejectsNonMapRawClassAndPrimitiveJsonBufferHandlesNull() {
        assertThrows(IllegalArgumentException.class, () -> JsonDeserConfig.create().setMapInstanceType((Class) ArrayList.class));
        assertNull(PrimitiveJsonBuffer.createList(null));
    }
}
