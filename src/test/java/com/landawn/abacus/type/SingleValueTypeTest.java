package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.Reader;
import java.sql.Blob;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.function.Function;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.annotation.JsonXmlCreator;
import com.landawn.abacus.annotation.JsonXmlValue;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.Tuple.Tuple3;

public class SingleValueTypeTest extends TestBase {

    private TestSingleValueType singleValueType;

    public static final class ReaderValue {
        public Reader value;

        public ReaderValue(final Reader value) {
            this.value = value;
        }
    }

    public static final class RejectedValue {
        @JsonXmlValue
        public Reader value;

        @JsonXmlCreator
        public static RejectedValue of(final Reader reader) {
            throw new IllegalArgumentException("rejected");
        }
    }

    public static final class SkippedBlob {
        public Blob value;

        public static SkippedBlob of(final Blob value) {
            return null;
        }
    }

    @Test
    public void jdbcCreatorOwnsAReaderOnlyAfterSuccessfulConstruction() throws Exception {
        final ResultSet rs = mock(ResultSet.class);
        final Reader discarded = mock(Reader.class);
        final Reader accepted = mock(Reader.class);
        when(rs.getCharacterStream(1)).thenReturn(discarded, accepted);
        when(rs.wasNull()).thenReturn(true, false);
        final Type<ReaderValue> type = new ObjectType<>(ReaderValue.class);
        assertNull(type.get(rs, 1));
        verify(discarded).close();
        assertSame(accepted, type.get(rs, 1).value);
        verify(accepted, never()).close();
        accepted.close();
    }

    @Test
    public void jdbcNullCheckAndCreatorFailuresRetainTheOriginalException() throws Exception {
        final ResultSet rs = mock(ResultSet.class);
        final Reader unread = mock(Reader.class);
        final Reader rejected = mock(Reader.class);
        final SQLException failure = new SQLException("wasNull");
        final IOException closeFailure = new IOException("close");
        when(rs.getCharacterStream("value")).thenReturn(unread, rejected);
        when(rs.wasNull()).thenThrow(failure).thenReturn(false);
        doThrow(closeFailure).when(rejected).close();
        final Type<RejectedValue> type = new ObjectType<>(RejectedValue.class);
        assertSame(failure, assertThrows(SQLException.class, () -> type.get(rs, "value")));
        verify(unread).close();
        final IllegalArgumentException rejection = assertThrows(IllegalArgumentException.class, () -> type.get(rs, "value"));
        assertEquals("rejected", rejection.getMessage());
        assertArrayEquals(new Throwable[] { closeFailure }, rejection.getSuppressed());
        verify(rejected).close();
    }

    @Test
    public void jdbcLocatorIsFreedWhenAnInferredFactoryReturnsNull() throws Exception {
        final ResultSet rs = mock(ResultSet.class);
        final Blob value = mock(Blob.class);
        when(rs.getBlob("value")).thenReturn(value);
        assertNull(new ObjectType<>(SkippedBlob.class).get(rs, "value"));
        verify(value).free();
    }

    public static class BoxedBooleanGetterValue {
        private boolean value;

        public BoxedBooleanGetterValue(final boolean value) {
            this.value = value;
        }

        public Boolean getValue() {
            return value;
        }

        public boolean isFalse() {
            return !value;
        }
    }

    private static class TestSingleValueType extends SingleValueType<TestValue> {
        public TestSingleValueType() {
            super(TestValue.class);
        }
    }

    public static class TestValue {
        public String value;

        public TestValue(String value) {
            this.value = value;
        }

        @Override
        public String toString() {
            return value;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) {
                return true;
            }
            if (obj == null || getClass() != obj.getClass()) {
                return false;
            }
            TestValue that = (TestValue) obj;
            return value != null ? value.equals(that.value) : that.value == null;
        }
    }

    public static class FactoryAnnotatedValue {
        private final String value;

        private FactoryAnnotatedValue(String value) {
            this.value = value;
        }

        @JsonXmlCreator
        public static FactoryAnnotatedValue of(String value) {
            return new FactoryAnnotatedValue(value);
        }

        @JsonXmlValue
        public String getValue() {
            return value;
        }
    }

    public static class AnnotatedValue {
        private final String inner;

        private AnnotatedValue(final String inner) {
            this.inner = inner;
        }

        @JsonXmlValue
        public String getValue() {
            return inner;
        }

        @JsonXmlCreator
        public static AnnotatedValue of(final String s) {
            return new AnnotatedValue(s);
        }

        @Override
        public String toString() {
            return inner;
        }
    }

    private static class AnnotatedSingleValueType extends SingleValueType<AnnotatedValue> {
        public AnnotatedSingleValueType() {
            super(AnnotatedValue.class);
        }
    }

    public static class FieldAnnotatedValue {
        @JsonXmlValue
        public final String val;

        private FieldAnnotatedValue(final String val) {
            this.val = val;
        }

        @JsonXmlCreator
        public static FieldAnnotatedValue from(final String s) {
            return new FieldAnnotatedValue(s);
        }
    }

    private static class FieldAnnotatedSingleValueType extends SingleValueType<FieldAnnotatedValue> {
        public FieldAnnotatedSingleValueType() {
            super(FieldAnnotatedValue.class);
        }
    }

    public static class PublicFieldValue {
        public String value;

        public PublicFieldValue(final String value) {
            this.value = value;
        }
    }

    public static class BroaderConstructorValue {
        public String value;

        public BroaderConstructorValue(final CharSequence value) {
            this.value = value.toString();
        }
    }

    public static class BroaderFactoryValue {
        public String value;

        private BroaderFactoryValue(final String value) {
            this.value = value;
        }

        public static BroaderFactoryValue of(final CharSequence value) {
            return new BroaderFactoryValue(value.toString());
        }
    }

    public static class BoxedCreatorValue {
        private final int value;

        private BoxedCreatorValue(final int value) {
            this.value = value;
        }

        @JsonXmlValue
        public int value() {
            return value;
        }

        @JsonXmlCreator
        public static BoxedCreatorValue of(final Integer value) {
            return new BoxedCreatorValue(value);
        }
    }

    public static class InvalidValueMethod {
        @JsonXmlValue
        public String value(final String suffix) {
            return suffix;
        }

        @JsonXmlCreator
        public static InvalidValueMethod of(final String value) {
            return new InvalidValueMethod();
        }
    }

    public static class DuplicateValueMembers {
        @JsonXmlValue
        public String first;

        @JsonXmlValue
        public String second;

        @JsonXmlCreator
        public static DuplicateValueMembers of(final String value) {
            return new DuplicateValueMembers();
        }
    }

    public static class DuplicateCreatorMethods {
        @JsonXmlValue
        public String value() {
            return "value";
        }

        @JsonXmlCreator
        public static DuplicateCreatorMethods first(final String value) {
            return new DuplicateCreatorMethods();
        }

        @JsonXmlCreator
        public static DuplicateCreatorMethods second(final String value) {
            return new DuplicateCreatorMethods();
        }
    }

    public static class StaticValueField {
        @JsonXmlValue
        public static String value;

        @JsonXmlCreator
        public static StaticValueField of(final String value) {
            return new StaticValueField();
        }
    }

    public static class InstanceCreatorMethod {
        @JsonXmlValue
        public String value() {
            return "value";
        }

        @JsonXmlCreator
        public InstanceCreatorMethod create(final String value) {
            return new InstanceCreatorMethod();
        }
    }

    public static class JacksonDisabledCreatorMethod {
        private final String value;

        private JacksonDisabledCreatorMethod(final String value) {
            this.value = value;
        }

        @com.fasterxml.jackson.annotation.JsonValue
        public String value() {
            return value;
        }

        @com.fasterxml.jackson.annotation.JsonCreator
        public static JacksonDisabledCreatorMethod of(final String value) {
            return new JacksonDisabledCreatorMethod(value);
        }

        @com.fasterxml.jackson.annotation.JsonCreator(mode = com.fasterxml.jackson.annotation.JsonCreator.Mode.DISABLED)
        public static JacksonDisabledCreatorMethod disabled(final String value) {
            throw new AssertionError("Disabled creator must not be selected");
        }
    }

    public enum TestEnum {
        A, B, C
    }

    private static class EnumSingleValueType extends SingleValueType<TestEnum> {
        public EnumSingleValueType() {
            super(TestEnum.class);
        }
    }

    public static class UnrelatedStaticMethodValue {
        public String label;

        public static Integer parseSomethingUnrelated(final String s) {
            return s.length();
        }
    }

    public static class ObjectContractMethodValue {
        private String value;

        public ObjectContractMethodValue(final String value) {
            this.value = value;
        }

        @Override
        public String toString() {
            return "ObjectContractMethodValue[value=" + value + "]";
        }
    }

    public static class HashCodeContractMethodValue {
        private int value;

        public HashCodeContractMethodValue(final int value) {
            this.value = value;
        }

        @Override
        public int hashCode() {
            return value + 31;
        }
    }

    @BeforeEach
    public void setUp() {
        singleValueType = new TestSingleValueType();
    }

    @Test
    public void testFlagsStringOfAndValueOf() {
        assertEquals(TestValue.class, singleValueType.javaType());
        assertFalse(singleValueType.isParameterizedType());
        assertFalse(singleValueType.isObject());
        assertFalse(new EnumSingleValueType().isObject());
        assertTrue(singleValueType.isSerializable());
        assertTrue(new AnnotatedSingleValueType().isSerializable());
        assertNotNull(singleValueType.parameterTypes());

        assertEquals("test", singleValueType.stringOf(new TestValue("test")));
        assertNull(singleValueType.stringOf(null));
        assertEquals(new TestValue("test"), singleValueType.valueOf("test"));
        assertNull(singleValueType.valueOf(null));

        AnnotatedSingleValueType annotated = new AnnotatedSingleValueType();
        assertEquals("hello", annotated.stringOf(AnnotatedValue.of("hello")));
        assertNull(annotated.stringOf(null));
        AnnotatedValue created = annotated.valueOf("world");
        assertEquals("world", created.getValue());
        assertNull(annotated.valueOf(null));

        FieldAnnotatedSingleValueType fieldType = new FieldAnnotatedSingleValueType();
        assertEquals("fieldval", fieldType.stringOf(FieldAnnotatedValue.from("fieldval")));
        assertEquals("created", fieldType.valueOf("created").val);

        assertEquals("A", new EnumSingleValueType().stringOf(TestEnum.A));

        SingleValueType<BoxedCreatorValue> boxed = new SingleValueType<>(BoxedCreatorValue.class) {
        };
        assertEquals("42", boxed.stringOf(BoxedCreatorValue.of(42)));
        assertEquals(42, boxed.valueOf("42").value());
    }

    @Test
    public void testJdbcGetSet() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString(1)).thenReturn("test");
        when(rs.getString("column")).thenReturn("test");
        assertEquals(new TestValue("test"), singleValueType.get(rs, 1));
        assertEquals(new TestValue("test"), singleValueType.get(rs, "column"));

        AnnotatedSingleValueType annotated = new AnnotatedSingleValueType();
        when(rs.getString(1)).thenReturn("hello");
        when(rs.getString("col")).thenReturn("world");
        assertEquals("hello", annotated.get(rs, 1).getValue());
        assertEquals("world", annotated.get(rs, "col").getValue());

        when(rs.getString(1)).thenReturn(null);
        when(rs.getString("col")).thenReturn(null);
        assertNull(singleValueType.get(rs, 1));
        assertNull(singleValueType.get(rs, "col"));
        assertNull(annotated.get(rs, 1));
        assertNull(annotated.get(rs, "col"));

        SingleValueType<BoxedCreatorValue> primitive = new ObjectType<>(BoxedCreatorValue.class);
        ResultSet primitiveRs = mock(ResultSet.class);
        when(primitiveRs.getInt(1)).thenReturn(0);
        when(primitiveRs.getInt("col")).thenReturn(0);
        when(primitiveRs.wasNull()).thenReturn(true);
        assertNull(primitive.get(primitiveRs, 1));
        assertNull(primitive.get(primitiveRs, "col"));
        when(primitiveRs.wasNull()).thenReturn(false);
        assertEquals(0, primitive.get(primitiveRs, 1).value());
        assertEquals(0, primitive.get(primitiveRs, "col").value());
        when(primitiveRs.getInt(1)).thenReturn(42);
        when(primitiveRs.getInt("col")).thenReturn(42);
        assertEquals(42, primitive.get(primitiveRs, 1).value());
        assertEquals(42, primitive.get(primitiveRs, "col").value());

        PreparedStatement stmt = mock(PreparedStatement.class);
        CallableStatement callable = mock(CallableStatement.class);
        TestValue value = new TestValue("test");
        singleValueType.set(stmt, 1, value);
        singleValueType.set(callable, "param", value);
        singleValueType.set(stmt, 2, value, java.sql.Types.VARCHAR);
        singleValueType.set(callable, "param2", value, java.sql.Types.VARCHAR);
        verify(stmt).setString(1, "test");
        verify(callable).setString("param", "test");
        verify(stmt).setString(2, value.value);
        verify(callable).setString("param2", value.value);

        annotated.set(stmt, 1, null);
        annotated.set(callable, "param", null);
        annotated.set(stmt, 1, null, java.sql.Types.VARCHAR);
        annotated.set(callable, "param", null, java.sql.Types.VARCHAR);
        verify(stmt).setObject(1, null);
        verify(callable).setObject("param", null);
        verify(stmt).setObject(1, null, java.sql.Types.VARCHAR);
        verify(callable).setObject("param", null, java.sql.Types.VARCHAR);
    }

    @Test
    @SuppressWarnings("deprecation")
    public void testSerializeTo() throws IOException {
        CharacterWriter writer = createCharacterWriter();
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);
        TestValue value = new TestValue("test");
        singleValueType.serializeTo(writer, value, config);
        singleValueType.serializeTo(writer, null, config);
        when(config.getStringQuotation()).thenReturn('"');
        singleValueType.serializeTo(writer, value, config);

        AnnotatedSingleValueType annotated = new AnnotatedSingleValueType();
        annotated.serializeTo(writer, AnnotatedValue.of("hello"), config);
        annotated.serializeTo(writer, null, config);

        java.io.StringWriter output = new java.io.StringWriter();
        BufferedJsonWriter jsonWriter = Objectory.createBufferedJsonWriter(output);
        try {
            singleValueType.serializeTo(jsonWriter, new TestValue("can't"), JsonSerConfig.create().setStringQuotation('\''));
            jsonWriter.flush();
            assertEquals("'can\\'t'", output.toString());
        } finally {
            Objectory.recycle(jsonWriter);
        }
    }

    @Test
    public void testGetCreatorAndValueExtractor() {
        var boxed = SingleValueType.getCreatorAndValueExtractor(BoxedBooleanGetterValue.class);
        for (boolean value : new boolean[] { true, false }) {
            assertEquals(value, boxed._3.apply(new BoxedBooleanGetterValue(value)));
            assertEquals(value, boxed._3.apply(boxed._2.apply(Boolean.toString(value))));
        }

        for (boolean value : new boolean[] { true, false }) {
            org.apache.commons.lang3.mutable.MutableBoolean mutable = new org.apache.commons.lang3.mutable.MutableBoolean(value);
            String json = N.toJson(mutable);
            assertEquals(Boolean.toString(value), json);
            assertEquals(mutable, N.fromJson(json, org.apache.commons.lang3.mutable.MutableBoolean.class));
            assertEquals(value, mutable.booleanValue());
        }

        Tuple3<Type<Object>, Function<String, FactoryAnnotatedValue>, Function<FactoryAnnotatedValue, Object>> factory = SingleValueType
                .getCreatorAndValueExtractor(FactoryAnnotatedValue.class);
        assertNull(factory._1);
        assertNull(factory._2);
        assertNull(factory._3);

        Tuple3<Type<Object>, Function<String, PublicFieldValue>, Function<PublicFieldValue, Object>> publicField = SingleValueType
                .getCreatorAndValueExtractor(PublicFieldValue.class);
        assertEquals(String.class, publicField._1.javaType());
        assertEquals("field-value", publicField._3.apply(publicField._2.apply("field-value")));

        Tuple3<Type<Object>, Function<String, BroaderConstructorValue>, Function<BroaderConstructorValue, Object>> ctor = SingleValueType
                .getCreatorAndValueExtractor(BroaderConstructorValue.class);
        assertEquals(String.class, ctor._1.javaType());
        assertEquals("ctor-value", ctor._3.apply(ctor._2.apply("ctor-value")));

        Tuple3<Type<Object>, Function<String, BroaderFactoryValue>, Function<BroaderFactoryValue, Object>> factoryValue = SingleValueType
                .getCreatorAndValueExtractor(BroaderFactoryValue.class);
        assertEquals(String.class, factoryValue._1.javaType());
        assertEquals("factory-value", factoryValue._3.apply(factoryValue._2.apply("factory-value")));

        Tuple3<Type<Object>, Function<String, UnrelatedStaticMethodValue>, Function<UnrelatedStaticMethodValue, Object>> unrelated = SingleValueType
                .getCreatorAndValueExtractor(UnrelatedStaticMethodValue.class);
        assertNull(unrelated._1);
        assertNull(unrelated._2);
        assertNull(unrelated._3);

        Tuple3<Type<Object>, Function<String, ObjectContractMethodValue>, Function<ObjectContractMethodValue, Object>> objectContract = SingleValueType
                .getCreatorAndValueExtractor(ObjectContractMethodValue.class);
        assertNull(objectContract._1);
        assertNull(objectContract._2);
        assertNull(objectContract._3);

        Tuple3<Type<Object>, Function<String, HashCodeContractMethodValue>, Function<HashCodeContractMethodValue, Object>> hashCode = SingleValueType
                .getCreatorAndValueExtractor(HashCodeContractMethodValue.class);
        assertNull(hashCode._1);
        assertNull(hashCode._2);
        assertNull(hashCode._3);
    }

    @Test
    public void testInvalidAnnotationsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new SingleValueType<>(InvalidValueMethod.class) {
        });
        assertThrows(IllegalArgumentException.class, () -> new SingleValueType<>(DuplicateValueMembers.class) {
        });
        assertThrows(IllegalArgumentException.class, () -> new SingleValueType<>(DuplicateCreatorMethods.class) {
        });
        assertThrows(IllegalArgumentException.class, () -> new SingleValueType<>(StaticValueField.class) {
        });
        assertThrows(IllegalArgumentException.class, () -> new SingleValueType<>(InstanceCreatorMethod.class) {
        });

        SingleValueType<JacksonDisabledCreatorMethod> type = new SingleValueType<>(JacksonDisabledCreatorMethod.class) {
        };
        assertEquals("value", type.valueOf("value").value());
    }

    // ---- review fixes 2026-09-06, T2-02: transient/synthetic fields and unrelated getters are not the value ----

    /** Mirrors java.util.Locale: the only mutable field is a transient cache, plus an unrelated String getter. */
    public static class TransientCacheOnly {
        private transient String cached;

        public TransientCacheOnly(final String s) {
            cached = s;
        }

        public String getLanguage() {
            return "lang";
        }
    }

    /** A real value field next to a transient cache of the SAME type: the cache must not make the class ambiguous. */
    public static class ValueWithTransientCache {
        private int count;
        private transient int cachedDoubled;

        public ValueWithTransientCache(final int count) {
            this.count = count;
            cachedDoubled = count * 2;
        }

        public int getCount() {
            return count;
        }

        public int getCachedDoubled() {
            return cachedDoubled;
        }
    }

    /** Field 'count', but the only String/int getter is unrelated: must be object mode. */
    public static class UnrelatedGetterValue {
        private int count;

        public UnrelatedGetterValue(final int count) {
            this.count = count;
        }

        public int size() {
            return count * 2;
        }
    }

    public static class IsGetterValue {
        private boolean enabled;

        public IsGetterValue(final boolean enabled) {
            this.enabled = enabled;
        }

        public boolean isEnabled() {
            return enabled;
        }
    }

    public static class XxxValueGetterValue {
        private long amount;

        public XxxValueGetterValue(final long amount) {
            this.amount = amount;
        }

        public long amountValue() {
            return amount;
        }
    }

    @Test
    public void reviewFixes20260906_transientOnlyFieldIsNotASingleValue() {
        final var tuple = SingleValueType.getCreatorAndValueExtractor(TransientCacheOnly.class);

        assertNull(tuple._1);
        assertNull(tuple._2);
        assertNull(tuple._3);
    }

    @Test
    public void reviewFixes20260906_transientCacheDoesNotHideTheRealValueField() {
        final var tuple = SingleValueType.getCreatorAndValueExtractor(ValueWithTransientCache.class);

        // Before the fix both int fields matched the int constructor -> two candidates -> object mode (null tuple);
        // now the transient cache is skipped and 'count' with its derived getter is the value.
        assertNotNull(tuple._1);
        assertEquals(int.class, tuple._1.javaType());
        assertEquals(7, tuple._3.apply(new ValueWithTransientCache(7)));
        assertEquals(7, tuple._3.apply(tuple._2.apply("7")));
    }

    @Test
    public void reviewFixes20260906_unrelatedGetterIsNotTheValueAccessor() {
        // size() returns an int, but it is not named after 'count': object mode.
        final var tuple = SingleValueType.getCreatorAndValueExtractor(UnrelatedGetterValue.class);

        assertNull(tuple._1);
        assertNull(tuple._2);
        assertNull(tuple._3);
    }

    @Test
    public void reviewFixes20260906_fieldDerivedGetterNamesAreAccepted() {
        final var isTuple = SingleValueType.getCreatorAndValueExtractor(IsGetterValue.class);
        assertNotNull(isTuple._3);
        assertEquals(true, isTuple._3.apply(new IsGetterValue(true)));
        assertEquals(false, isTuple._3.apply(isTuple._2.apply("false")));

        final var xxxValueTuple = SingleValueType.getCreatorAndValueExtractor(XxxValueGetterValue.class);
        assertNotNull(xxxValueTuple._3);
        assertEquals(42L, xxxValueTuple._3.apply(new XxxValueGetterValue(42L)));
        assertEquals(42L, xxxValueTuple._3.apply(xxxValueTuple._2.apply("42")));
    }

    @Test
    public void reviewFixes20260906_localeAndInetAddressAreObjectModeNotSingleValue() {
        // java.util.Locale's only mutable field is the transient languageTag cache and getLanguage() is unrelated.
        // Before the fix Locale.FRANCE serialized as "fr" (country silently dropped).
        final var tuple = SingleValueType.getCreatorAndValueExtractor(java.util.Locale.class);
        assertNull(tuple._1);
        assertNull(tuple._2);
        assertNull(tuple._3);

        assertTrue(Type.of(java.util.Locale.class).isObject());
        assertEquals("fr_FR", Type.of(java.util.Locale.class).stringOf(java.util.Locale.FRANCE));
        assertTrue(Type.of(java.net.InetAddress.class).isObject());
    }

    public static class LocaleBean {
        private java.util.Locale loc;

        public java.util.Locale getLoc() {
            return loc;
        }

        public void setLoc(final java.util.Locale loc) {
            this.loc = loc;
        }
    }

    @Test
    public void reviewFixes20260906_localeBeanFieldFailsHardInsteadOfLosingTheCountry() {
        // Documented consequence of the fix (SingleValueType class javadoc): an object-mode JDK class in a bean
        // slot is rejected by the JSON serializer instead of being written as a lossy "fr". Replace this pin when a
        // dedicated Locale handler is registered in TypeFactory.
        final LocaleBean bean = new LocaleBean();
        bean.setLoc(java.util.Locale.FRANCE);

        assertThrows(com.landawn.abacus.exception.ParsingException.class, () -> com.landawn.abacus.util.N.toJson(bean));
    }

    // ---- review fixes 2026-09-06, T2-03 / T2-04: annotation pair rules and unwrapped creator exceptions ----

    public static class ThrowingCreatorValue {
        private final String value;

        private ThrowingCreatorValue(final String value) {
            this.value = value;
        }

        @JsonXmlCreator
        public static ThrowingCreatorValue of(final String value) {
            if (value.isEmpty()) {
                throw new IllegalArgumentException("empty not allowed");
            }

            return new ThrowingCreatorValue(value);
        }

        @JsonXmlValue
        public String value() {
            if ("boom".equals(value)) {
                throw new IllegalStateException("accessor failed");
            }

            return value;
        }
    }

    public static class LoneJacksonValueClass {
        private final String value = "v";

        @com.fasterxml.jackson.annotation.JsonValue
        public String value() {
            return value;
        }
    }

    public static class LoneCreatorClass {
        private final String value;

        private LoneCreatorClass(final String value) {
            this.value = value;
        }

        @JsonXmlCreator
        public static LoneCreatorClass of(final String value) {
            return new LoneCreatorClass(value);
        }
    }

    public enum LoneJsonXmlValueEnum {
        A(1);

        @JsonXmlValue
        private final int code;

        LoneJsonXmlValueEnum(final int code) {
            this.code = code;
        }
    }

    @Test
    public void reviewFixes20260906_creatorExceptionSurfacesUnwrapped() {
        final SingleValueType<ThrowingCreatorValue> type = new SingleValueType<>(ThrowingCreatorValue.class) {
        };

        // Before the fix: RuntimeException(InvocationTargetException) with a null message.
        final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> type.valueOf(""));
        assertEquals("empty not allowed", e.getMessage());

        final IllegalStateException e2 = assertThrows(IllegalStateException.class, () -> type.stringOf(ThrowingCreatorValue.of("boom")));
        assertEquals("accessor failed", e2.getMessage());
    }

    @Test
    public void reviewFixes20260906_lonePairMembersOnNonEnumsStillRejected() {
        // A lone Jackson @JsonValue is tolerated on an ENUM only; a class without a creator cannot be read back.
        assertThrows(IllegalArgumentException.class, () -> new SingleValueType<>(LoneJacksonValueClass.class) {
        });
        // A lone creator is always rejected.
        assertThrows(IllegalArgumentException.class, () -> new SingleValueType<>(LoneCreatorClass.class) {
        });
        // The framework's @JsonXmlValue documents the pair as mandatory, even on an enum.
        assertThrows(IllegalArgumentException.class, () -> Type.of(LoneJsonXmlValueEnum.class));
    }

    // ---- bug review 2026-09-27 G016 begin ----
    public static class G016BridgedJsonXmlValue implements java.util.function.Supplier<String> {
        private final String value;

        private G016BridgedJsonXmlValue(final String value) {
            this.value = value;
        }

        @JsonXmlValue
        @Override
        public String get() {
            return value;
        }

        @JsonXmlCreator
        public static G016BridgedJsonXmlValue of(final String value) {
            return new G016BridgedJsonXmlValue(value);
        }
    }

    public static class G016BridgedJacksonValue implements java.util.function.Supplier<String> {
        private final String value;

        private G016BridgedJacksonValue(final String value) {
            this.value = value;
        }

        @com.fasterxml.jackson.annotation.JsonValue
        @Override
        public String get() {
            return value;
        }

        @com.fasterxml.jackson.annotation.JsonCreator
        public static G016BridgedJacksonValue of(final String value) {
            return new G016BridgedJacksonValue(value);
        }
    }

    // G016-01: the compiler-generated bridge "Object get()" carries a copy of the @JsonValue annotation and was
    // counted as a second value member, so Type.of(..) threw "Multiple JsonValue members".
    @Test
    public void testConstructor_jsonValueOnOverridingMethodWithBridge() {
        final Type<G016BridgedJsonXmlValue> type = Type.of(G016BridgedJsonXmlValue.class);
        assertEquals("abc", type.stringOf(G016BridgedJsonXmlValue.of("abc")));
        assertEquals("xyz", type.valueOf("xyz").get());

        final Type<G016BridgedJacksonValue> jacksonType = Type.of(G016BridgedJacksonValue.class);
        assertEquals("abc", jacksonType.stringOf(G016BridgedJacksonValue.of("abc")));
        assertEquals("xyz", jacksonType.valueOf("xyz").get());
    }
    // ---- bug review 2026-09-27 G016 end ----

    // ---- bug review 2026-09-27 verify G118 begin ----
    public static class G118CovariantBase {
        public Object value() {
            return null;
        }
    }

    public static class G118CovariantValue extends G118CovariantBase {
        private final String value;

        private G118CovariantValue(final String value) {
            this.value = value;
        }

        @JsonXmlValue
        @Override
        public String value() {
            return value;
        }

        @JsonXmlCreator
        public static G118CovariantValue of(final String value) {
            return new G118CovariantValue(value);
        }
    }

    public enum G118SupplierEnum implements java.util.function.Supplier<String> {
        RED("r"), GREEN("g");

        private final String code;

        G118SupplierEnum(final String code) {
            this.code = code;
        }

        @com.fasterxml.jackson.annotation.JsonValue
        @Override
        public String get() {
            return code;
        }
    }

    // Package-private on purpose: javac gives the public subclass a visibility bridge "value()" carrying the annotation,
    // and that bridge is the only declared copy of the value member.
    static class G118HiddenValueBase {
        String value;

        @JsonXmlValue
        public String value() {
            return value;
        }
    }

    public static class G118VisibilityBridgeValue extends G118HiddenValueBase {
        @JsonXmlCreator
        public static G118VisibilityBridgeValue of(final String value) {
            final G118VisibilityBridgeValue result = new G118VisibilityBridgeValue();
            result.value = value;
            return result;
        }
    }

    public static class G118InstanceCreator implements Function<String, G118InstanceCreator> {
        @JsonXmlValue
        public String value() {
            return "v";
        }

        @JsonXmlCreator
        @Override
        public G118InstanceCreator apply(final String value) {
            return new G118InstanceCreator();
        }
    }

    // Covariant override of a NON-generic superclass method also gets an annotated bridge.
    @Test
    public void testConstructor_jsonValueOnCovariantOverride() {
        final Type<G118CovariantValue> type = Type.of(G118CovariantValue.class);
        assertEquals("abc", type.stringOf(G118CovariantValue.of("abc")));
        assertEquals("xyz", type.valueOf("xyz").value());
    }

    // EnumType shares the constructor: a lone Jackson @JsonValue on an enum implementing Supplier<String>.
    @Test
    public void testEnumType_jsonValueOnOverridingMethodWithBridge() {
        final Type<G118SupplierEnum> type = Type.of(G118SupplierEnum.class);
        assertEquals("g", type.stringOf(G118SupplierEnum.GREEN));
        assertEquals(G118SupplierEnum.RED, type.valueOf("r"));
        assertEquals("[\"g\",\"r\"]", N.toJson(N.asList(G118SupplierEnum.GREEN, G118SupplierEnum.RED)).replace(" ", ""));
    }

    // A visibility bridge (public method inherited from a package-private class) has no declared twin and must still count.
    @Test
    public void testConstructor_jsonValueOnVisibilityBridgeStillDetected() {
        final Type<G118VisibilityBridgeValue> type = Type.of(G118VisibilityBridgeValue.class);
        assertEquals("abc", type.stringOf(G118VisibilityBridgeValue.of("abc")));
        assertEquals("xyz", type.valueOf("xyz").value());
    }

    // The bridge of an annotated instance "creator" is skipped too, so the real signature error is reported.
    @Test
    public void testConstructor_instanceCreatorWithBridgeReportsStaticRequirement() {
        final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> Type.of(G118InstanceCreator.class));
        assertTrue(e.getMessage().contains("must be static"), e.getMessage());
    }
    // ---- bug review 2026-09-27 verify G118 end ----

    // ---- bug review 2026-09-30 G016 begin ----
    // Private on purpose: its public factory/accessor are unreachable reflectively from other packages without setAccessible.
    private static class G016PrivateId {
        private String value;

        private G016PrivateId(final String value) {
            this.value = value;
        }

        public static G016PrivateId of(final String value) {
            return new G016PrivateId(value);
        }

        public String value() {
            return value;
        }
    }

    // G016-01: auto-detected creator/accessor of a non-public class threw IllegalAccessException on stringOf/valueOf/toJson.
    @Test
    public void testAutoDetectedValue_nonPublicClass() {
        final Type<G016PrivateId> type = Type.of(G016PrivateId.class);
        assertFalse(type.isObject());
        assertEquals("abc", type.stringOf(G016PrivateId.of("abc")));
        assertEquals("xyz", type.valueOf("xyz").value());
        assertEquals("[\"abc\"]", N.toJson(N.asList(G016PrivateId.of("abc"))).replace(" ", ""));
    }
    // ---- bug review 2026-09-30 G016 end ----

    // ---- bug review 2026-09-30 verify G116 begin ----
    // Private on purpose: the auto-detected creator is its public constructor (no static factory). The constructor takes
    // a CharSequence so that the class is not classified as an all-arguments-constructor bean.
    private static class G116PrivateCtorId {
        private String value;

        public G116PrivateCtorId(final CharSequence value) {
            this.value = value.toString();
        }

        public String value() {
            return value;
        }
    }

    // G016-01: the constructor-creator branch of a non-public auto-detected single-value class (stringOf/valueOf/JSON round trip).
    @Test
    public void testAutoDetectedValue_nonPublicClassWithPublicConstructor() {
        final Type<G116PrivateCtorId> type = Type.of(G116PrivateCtorId.class);
        assertFalse(type.isObject());
        assertEquals("abc", type.stringOf(new G116PrivateCtorId("abc")));
        assertEquals("xyz", type.valueOf("xyz").value());
        assertEquals("q", N.fromJson("[\"q\"]", Type.ofList(G116PrivateCtorId.class)).get(0).value());
    }
    // ---- bug review 2026-09-30 verify G116 end ----

    // ---- bug review 2026-10-02 G016 begin ----
    // G016-01: object mode wrote a map/collection under a JsonSerConfig as raw JSON into an XML or CSV writer (unescaped
    // '<', '&', '"'), while List<Object>, Object[] and Tuple slots escape that text for the target format.
    @Test
    public void testSerializeTo_objectModeStructuredValueOnNonJsonWriterIsEscaped() throws IOException {
        final Type<Object> type = Type.of(Object.class);
        final java.util.Map<String, Object> map = new java.util.LinkedHashMap<>();
        map.put("a", "<b&c>");
        final java.util.List<Object> list = java.util.Arrays.asList(1, "x\"y");
        final JsonSerConfig jsc = JsonSerConfig.create();

        final com.landawn.abacus.util.BufferedXmlWriter xmlWriter = Objectory.createBufferedXmlWriter();
        try {
            type.serializeTo(xmlWriter, map, jsc);
            assertEquals("{&quot;a&quot;: &quot;&lt;b&amp;c&gt;&quot;}", xmlWriter.toString());
        } finally {
            Objectory.recycle(xmlWriter);
        }

        final com.landawn.abacus.util.BufferedCsvWriter csvWriter = Objectory.createBufferedCsvWriter();
        try {
            type.serializeTo(csvWriter, list, jsc);
            // same text as the List<Object> handler writes for the same values on the same writer
            final com.landawn.abacus.util.BufferedCsvWriter expected = Objectory.createBufferedCsvWriter();
            try {
                Type.<Object> of("List<Object>").serializeTo(expected, list, jsc);
                assertEquals(expected.toString(), csvWriter.toString());
            } finally {
                Objectory.recycle(expected);
            }
        } finally {
            Objectory.recycle(csvWriter);
        }

        // unchanged: a JSON writer still receives the structural JSON directly
        final BufferedJsonWriter jsonWriter = Objectory.createBufferedJsonWriter();
        try {
            type.serializeTo(jsonWriter, map, jsc);
            assertEquals("{\"a\": \"<b&c>\"}", jsonWriter.toString());
        } finally {
            Objectory.recycle(jsonWriter);
        }
    }
    // ---- bug review 2026-10-02 G016 end ----

    public static class Plain {
        private final int a;
        private final int b;

        public Plain(final int a, final int b) {
            this.a = a;
            this.b = b;
        }

        @Override
        public String toString() {
            return null;
        }

        int sum() {
            return a + b;
        }
    }

    public static class FieldValue {
        @JsonXmlValue
        public final String val;

        private FieldValue(final String val) {
            this.val = val;
        }

        @JsonXmlCreator
        public static FieldValue from(final String s) {
            return new FieldValue(s);
        }
    }

    public static class MethodValue {
        private final String inner;

        private MethodValue(final String inner) {
            this.inner = inner;
        }

        @JsonXmlValue
        public String getValue() {
            if ("boom".equals(inner)) {
                throw new IllegalStateException("boom");
            }
            return inner;
        }

        @JsonXmlCreator
        public static MethodValue of(final String s) {
            return new MethodValue(s);
        }
    }

    public static class CreatorWrongReturn {
        @JsonXmlValue
        public String getValue() {
            return "";
        }

        @JsonXmlCreator
        public static String of(final String s) {
            return s;
        }
    }

    public static class CreatorTwoParams {
        @JsonXmlValue
        public String getValue() {
            return "";
        }

        @JsonXmlCreator
        public static CreatorTwoParams of(final String s, final String t) {
            return new CreatorTwoParams();
        }
    }

    public static class TwoValueMethods {
        @JsonXmlValue
        public String getValue() {
            return "";
        }

        @JsonXmlValue
        public String getOther() {
            return "";
        }

        @JsonXmlCreator
        public static TwoValueMethods of(final String s) {
            return new TwoValueMethods();
        }
    }

    static <T> SingleValueType<T> typeOf(final Class<T> cls) {
        return new SingleValueType<>(cls) {
        };
    }

    @Test
    public void testObjectModeJdbc() throws Exception {
        final SingleValueType<Plain> type = typeOf(Plain.class);
        final Plain p = new Plain(1, 2);
        final ResultSet rs = mock(ResultSet.class);
        when(rs.getObject(1)).thenReturn(p);
        when(rs.getObject("c")).thenReturn(p);
        when(rs.getObject(2)).thenReturn(null);
        when(rs.getObject("d")).thenReturn(null);
        assertSame(p, type.get(rs, 1));
        assertSame(p, type.get(rs, "c"));
        assertNull(type.get(rs, 2));
        assertNull(type.get(rs, "d"));
        assertEquals(3, p.sum());

        final PreparedStatement ps = mock(PreparedStatement.class);
        type.set(ps, 1, p);
        verify(ps).setObject(1, p);
        type.set(ps, 2, p, Types.OTHER);
        verify(ps).setObject(2, p, Types.OTHER);

        final CallableStatement cs = mock(CallableStatement.class);
        type.set(cs, "x", p);
        verify(cs).setObject("x", p);
        type.set(cs, "y", p, Types.OTHER);
        verify(cs).setObject("y", p, Types.OTHER);
    }

    @Test
    public void testObjectModeWriteNullToString() throws Exception {
        final SingleValueType<Plain> type = typeOf(Plain.class);
        final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();
        try {
            type.serializeTo(writer, new Plain(1, 2), null);
            assertEquals("null", writer.toString());
        } finally {
            Objectory.recycle(writer);
        }
    }

    public static class Text {
        @Override
        public String toString() {
            return "t\"x";
        }
    }

    @Test
    public void testObjectModeWriteNoQuotation() throws Exception {
        final SingleValueType<Text> type = typeOf(Text.class);
        final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();
        try {
            type.serializeTo(writer, new Text(), JsonSerConfig.create().setStringQuotation((char) 0));
            assertTrue(writer.toString().startsWith("t"));
        } finally {
            Objectory.recycle(writer);
        }
    }

    @Test
    public void testFieldValueJdbcSet() throws Exception {
        final SingleValueType<FieldValue> type = typeOf(FieldValue.class);
        final FieldValue v = FieldValue.from("abc");

        final PreparedStatement ps = mock(PreparedStatement.class);
        type.set(ps, 1, v);
        verify(ps).setString(1, "abc");
        type.set(ps, 2, v, Types.VARCHAR);
        verify(ps).setString(2, "abc");

        final CallableStatement cs = mock(CallableStatement.class);
        type.set(cs, "n", v);
        verify(cs).setString("n", "abc");
        type.set(cs, "m", v, Types.VARCHAR);
        verify(cs).setString("m", "abc");
    }

    @Test
    public void testMethodValueJdbcSet() throws Exception {
        final SingleValueType<MethodValue> type = typeOf(MethodValue.class);
        final MethodValue v = MethodValue.of("abc");

        final PreparedStatement ps = mock(PreparedStatement.class);
        type.set(ps, 2, v, Types.VARCHAR);
        verify(ps).setString(2, "abc");

        final CallableStatement cs = mock(CallableStatement.class);
        type.set(cs, "n", v);
        verify(cs).setString("n", "abc");
        type.set(cs, "m", v, Types.VARCHAR);
        verify(cs).setString("m", "abc");

        final MethodValue bad = MethodValue.of("boom");
        assertThrows(IllegalStateException.class, () -> type.set(ps, 1, bad));
        assertThrows(IllegalStateException.class, () -> type.set(ps, 1, bad, Types.VARCHAR));
        assertThrows(IllegalStateException.class, () -> type.set(cs, "a", bad));
        assertThrows(IllegalStateException.class, () -> type.set(cs, "a", bad, Types.VARCHAR));
    }

    public static class AutoDetected {
        private String text;

        public AutoDetected(final String text) {
            this.text = text;
        }

        // public instance "of": rejected as factory (not static)
        public AutoDetected of(final String s) {
            return new AutoDetected(s);
        }

        public static AutoDetected parse(final String s) {
            return new AutoDetected(s);
        }

        // public "getValue" with an incompatible return type: rejected as accessor
        public int getValue() {
            return -1;
        }

        public String getText() {
            return text;
        }
    }

    @Test
    public void testAutoDetectSkipsUnsuitableNamedMembers() {
        final SingleValueType<AutoDetected> type = typeOf(AutoDetected.class);
        assertEquals("abc", type.stringOf(new AutoDetected("abc")));
        assertEquals("xyz", type.valueOf("xyz").getText());
        assertEquals(-1, new AutoDetected("a").getValue());
        assertEquals("q", new AutoDetected("a").of("q").getText());
    }

    @Test
    public void testSerializeToAccessorThrows() {
        final SingleValueType<MethodValue> type = typeOf(MethodValue.class);
        final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();
        try {
            assertThrows(IllegalStateException.class, () -> type.serializeTo(writer, MethodValue.of("boom"), null));
        } finally {
            Objectory.recycle(writer);
        }
    }

    @Test
    public void testInvalidAnnotationShapes() {
        assertThrows(IllegalArgumentException.class, () -> typeOf(CreatorWrongReturn.class));
        assertThrows(IllegalArgumentException.class, () -> typeOf(CreatorTwoParams.class));
        assertThrows(IllegalArgumentException.class, () -> typeOf(TwoValueMethods.class));
    }

    public static class SelfReturningJsonXmlValueMethod {
        @JsonXmlValue
        public SelfReturningJsonXmlValueMethod value() {
            return this;
        }

        @JsonXmlCreator
        public static SelfReturningJsonXmlValueMethod of(final SelfReturningJsonXmlValueMethod v) {
            return v;
        }
    }

    public static class SelfTypedJsonXmlValueField {
        @JsonXmlValue
        public SelfTypedJsonXmlValueField value;

        @JsonXmlCreator
        public static SelfTypedJsonXmlValueField of(final SelfTypedJsonXmlValueField v) {
            return v;
        }
    }

    public static class SelfReturningJacksonJsonValue {
        @com.fasterxml.jackson.annotation.JsonValue
        public SelfReturningJacksonJsonValue value() {
            return this;
        }

        @com.fasterxml.jackson.annotation.JsonCreator
        public static SelfReturningJacksonJsonValue of(final SelfReturningJacksonJsonValue v) {
            return v;
        }
    }

    public static abstract class AbstractConstructorOnlyValue {
        private String value;

        public AbstractConstructorOnlyValue(final String value) {
            this.value = value;
        }

        public String getValue() {
            return value;
        }
    }

    public static abstract class AbstractFactoryValue {
        private String value;

        public AbstractFactoryValue(final String value) {
            this.value = value;
        }

        public String getValue() {
            return value;
        }

        public static AbstractFactoryValue of(final String value) {
            return new AbstractFactoryValue(value) {
            };
        }
    }

    public static class GenericSingleBox<T> {
        private final T value;

        private GenericSingleBox(final T value) {
            this.value = value;
        }

        @JsonXmlValue
        public T value() {
            return value;
        }

        @JsonXmlCreator
        public static <T> GenericSingleBox<T> of(final T value) {
            return new GenericSingleBox<>(value);
        }
    }

    @Test
    public void testSelfReturningJsonValueMembersAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> typeOf(SelfReturningJsonXmlValueMethod.class));
        assertThrows(IllegalArgumentException.class, () -> typeOf(SelfTypedJsonXmlValueField.class));
        assertThrows(IllegalArgumentException.class, () -> typeOf(SelfReturningJacksonJsonValue.class));
    }

    @Test
    public void testAbstractClassExcludesConstructorButAllowsStaticFactory() {
        final Tuple3<Type<Object>, Function<String, AbstractConstructorOnlyValue>, Function<AbstractConstructorOnlyValue, Object>> noFactory = SingleValueType
                .getCreatorAndValueExtractor(AbstractConstructorOnlyValue.class);
        assertNull(noFactory._1);
        assertNull(noFactory._2);
        assertNull(noFactory._3);

        final SingleValueType<AbstractConstructorOnlyValue> ctorOnlyType = typeOf(AbstractConstructorOnlyValue.class);
        assertTrue(ctorOnlyType.isObject());

        final Tuple3<Type<Object>, Function<String, AbstractFactoryValue>, Function<AbstractFactoryValue, Object>> withFactory = SingleValueType
                .getCreatorAndValueExtractor(AbstractFactoryValue.class);
        assertNotNull(withFactory._1);
        assertNotNull(withFactory._2);
        assertNotNull(withFactory._3);

        final SingleValueType<AbstractFactoryValue> factoryType = typeOf(AbstractFactoryValue.class);
        final AbstractFactoryValue created = factoryType.valueOf("hello");
        assertNotNull(created);
        assertEquals("hello", created.getValue());
        assertEquals("hello", factoryType.stringOf(created));
    }

    @Test
    public void namedValueHandlersPreserveBase64AndJdbcRepresentations() throws SQLException {
        final String prefix = GenericSingleBox.class.getCanonicalName() + "<";
        for (final String format : new String[] { "Bytes", "Base64Encoded" }) {
            final Type<GenericSingleBox<byte[]>> handler = Type.of(prefix + format + ">");
            final GenericSingleBox<byte[]> box = handler.valueOf("AQI=");
            assertArrayEquals(new byte[] { 1, 2 }, box.value());
            assertEquals("AQI=", handler.stringOf(box));
            assertArrayEquals(box.value(), handler.valueOf(box).value());
            assertArrayEquals(box.value(), handler.valueOf(GenericSingleBox.of("AQI=")).value());
        }

        final Type<GenericSingleBox<java.sql.Time>> millis = Type.of(prefix + "MillisTime>");
        final PreparedStatement statement = mock(PreparedStatement.class);
        millis.set(statement, 1, GenericSingleBox.of(new java.sql.Time(4321)));
        verify(statement).setLong(1, 4321L);
        final ResultSet rs = mock(ResultSet.class);
        when(rs.getLong(2)).thenReturn(1234L);
        assertEquals(1234L, millis.get(rs, 2).value().getTime());
    }

    @Test
    public void nullWriterFailsBeforeExtractingAnAnnotatedValue() {
        final AnnotatedValue value = mock(AnnotatedValue.class);
        assertThrows(NullPointerException.class, () -> new AnnotatedSingleValueType().serializeTo(null, value, null));
        org.mockito.Mockito.verifyNoInteractions(value);
    }

    @Test
    public void testGenericSingleValueTypeDoesNotShortcutValueOfObject() {
        final Type<GenericSingleBox<Integer>> intBoxType = TypeFactory.getType(GenericSingleBox.class.getCanonicalName() + "<Integer>");
        final GenericSingleBox<String> stringBox = GenericSingleBox.of("42");

        final GenericSingleBox<Integer> converted = intBoxType.valueOf((Object) stringBox);
        assertNotSame(stringBox, converted);
        assertEquals(Integer.valueOf(42), converted.value());
        assertNull(intBoxType.valueOf((Object) null));

        assertThrows(NumberFormatException.class, () -> intBoxType.valueOf((Object) GenericSingleBox.of("not-an-int")));

        final SingleValueType<AnnotatedValue> nonGenericType = typeOf(AnnotatedValue.class);
        final AnnotatedValue direct = AnnotatedValue.of("keep");
        assertSame(direct, nonGenericType.valueOf((Object) direct));
        assertNull(nonGenericType.valueOf((Object) null));
    }

    public static class IntArrayVsObjectArrayMismatch {
        private final int[] ints;

        public IntArrayVsObjectArrayMismatch(final Integer[] boxed) {
            this.ints = new int[boxed.length];
            for (int i = 0; i < boxed.length; i++) {
                this.ints[i] = boxed[i];
            }
        }

        public int[] getValue() {
            return ints;
        }
    }

    public static class OuterWithNonStaticInner {
        public class NonStaticInner {
            public NonStaticInner() {
            }

            public OuterWithNonStaticInner getOuter() {
                return OuterWithNonStaticInner.this;
            }
        }
    }

    @Test
    public void testObjectTypeDispatchPrimitiveArrayMismatchAndNonStaticInner() throws Exception {
        // ObjectType delegates explicitly @JsonXmlValue-annotated types without infinite recursion
        final AnnotatedValue av = AnnotatedValue.of("hello");
        final Type<Object> objectType = TypeFactory.getType(Object.class);
        assertEquals("hello", objectType.stringOf(av));

        final com.landawn.abacus.util.BufferedJsonWriter writer = com.landawn.abacus.util.Objectory.createBufferedJsonWriter();
        try {
            objectType.serializeTo(writer, av, com.landawn.abacus.parser.JsonSerConfig.create());
            assertEquals("\"hello\"", writer.toString());
        } finally {
            com.landawn.abacus.util.Objectory.recycle(writer);
        }

        // int[] extractor must not match Integer[] constructor
        final Tuple3<Type<Object>, Function<String, IntArrayVsObjectArrayMismatch>, Function<IntArrayVsObjectArrayMismatch, Object>> mismatch = SingleValueType
                .getCreatorAndValueExtractor(IntArrayVsObjectArrayMismatch.class);
        assertNull(mismatch._1);

        // Non-static inner class's 0-arg ctor (which compiles to 1 synthetic enclosing-outer param) is excluded
        final Tuple3<Type<Object>, Function<String, OuterWithNonStaticInner.NonStaticInner>, Function<OuterWithNonStaticInner.NonStaticInner, Object>> inner = SingleValueType
                .getCreatorAndValueExtractor(OuterWithNonStaticInner.NonStaticInner.class);
        assertNull(inner._1);
    }

    public static class GenericDecoyGetterBox<T> {
        private T v;

        private GenericDecoyGetterBox(final T v) {
            this.v = v;
        }

        public static <T> GenericDecoyGetterBox<T> of(final T v) {
            return new GenericDecoyGetterBox<>(v);
        }

        public int getValue() {
            return 0;
        }

        public T v() {
            return v;
        }
    }

    public static class MismatchedParameterizedGetterBox {
        private java.util.List<String> items;

        private MismatchedParameterizedGetterBox(final java.util.List<String> items) {
            this.items = items;
        }

        public static MismatchedParameterizedGetterBox of(final java.util.List<String> items) {
            return new MismatchedParameterizedGetterBox(items);
        }

        public java.util.List<Integer> value() {
            return java.util.List.of(1);
        }
    }

    public static class UnrelatedStaticHelperBox {
        private String value;
        private int count;

        private UnrelatedStaticHelperBox(final String value) {
            this.value = value;
        }

        public static UnrelatedStaticHelperBox of(final String value) {
            return new UnrelatedStaticHelperBox(value);
        }

        public String getValue() {
            return value;
        }

        public int getCount() {
            return count;
        }

        public static boolean isValid(final int n) {
            return n >= 0;
        }
    }

    @Test
    public void testGenericGetterReturnCheckAndStaticHelperPreFilter() {
        final Type<GenericDecoyGetterBox<String>> genericBoxType = TypeFactory.getType(GenericDecoyGetterBox.class.getCanonicalName() + "<String>");
        assertTrue(genericBoxType instanceof SingleValueType);
        assertEquals("abc", genericBoxType.stringOf(GenericDecoyGetterBox.of("abc")));
        assertEquals("xyz", genericBoxType.valueOf("xyz").v());

        assertNull(SingleValueType.getCreatorAndValueExtractor(MismatchedParameterizedGetterBox.class)._1);

        final Type<UnrelatedStaticHelperBox> helperBoxType = TypeFactory.getType(UnrelatedStaticHelperBox.class);
        assertTrue(helperBoxType instanceof SingleValueType);
        assertEquals("ok", helperBoxType.stringOf(UnrelatedStaticHelperBox.of("ok")));
        assertEquals("ok", helperBoxType.valueOf("ok").getValue());
    }
}
