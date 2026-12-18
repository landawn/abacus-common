package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.parser.JsonParser;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.parser.ParserFactory;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.Fraction;
import com.landawn.abacus.util.MutableByte;
import com.landawn.abacus.util.MutableDouble;
import com.landawn.abacus.util.MutableFloat;
import com.landawn.abacus.util.MutableInt;
import com.landawn.abacus.util.MutableLong;
import com.landawn.abacus.util.MutableShort;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.u.OptionalByte;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalFloat;
import com.landawn.abacus.util.u.OptionalInt;
import com.landawn.abacus.util.u.OptionalLong;
import com.landawn.abacus.util.u.OptionalShort;

public class NumberTypeTest extends TestBase {

    public static final class BoxedFactoryNumber extends Number {
        private final int value;

        private BoxedFactoryNumber(final int value) {
            this.value = value;
        }

        public static BoxedFactoryNumber of(final Integer value) {
            return new BoxedFactoryNumber(value);
        }

        @Override
        public int intValue() {
            return value;
        }

        @Override
        public long longValue() {
            return value;
        }

        @Override
        public float floatValue() {
            return value;
        }

        @Override
        public double doubleValue() {
            return value;
        }
    }

    @Test
    public void testFactoryAcceptsBoxedPrimitiveValue() {
        final NumberType<BoxedFactoryNumber> type = new NumberType<>(BoxedFactoryNumber.class);
        assertEquals(42, type.valueOf("42").intValue());
        assertEquals(Integer.MIN_VALUE, type.valueOf(Integer.toString(Integer.MIN_VALUE)).intValue());
        assertNull(type.valueOf((String) null));
    }

    @Test
    public void testCopyConstructorDoesNotRecursivelyResolveItsOwnType() {
        final Type<CopyConstructorNumber> type = Type.of(CopyConstructorNumber.class);
        assertEquals(CopyConstructorNumber.class, type.javaType());
        assertNull(type.valueOf((String) null));
        assertThrows(UnsupportedOperationException.class, () -> type.valueOf("12"));
    }

    @Test
    public void testCopyFactoryDoesNotRecursivelyResolveItsOwnType() {
        final Type<CopyFactoryNumber> type = Type.of(CopyFactoryNumber.class);
        assertEquals(CopyFactoryNumber.class, type.javaType());
        assertNull(type.valueOf((String) null));
        assertThrows(UnsupportedOperationException.class, () -> type.valueOf("12"));
    }

    @Test
    public void testNumericConstructorRemainsAvailableAlongsideCopyConstructor() {
        final Type<CopyAndLongConstructorNumber> type = Type.of(CopyAndLongConstructorNumber.class);
        assertEquals(123L, type.valueOf("123").longValue());
        assertEquals(Long.MIN_VALUE, type.valueOf(Long.toString(Long.MIN_VALUE)).longValue());
    }

    @Test
    public void testNumericFactoryRemainsAvailableAlongsideCopyFactory() {
        final Type<CopyAndLongFactoryNumber> type = Type.of(CopyAndLongFactoryNumber.class);
        assertEquals(123L, type.valueOf("123").longValue());
        assertEquals(Long.MIN_VALUE, type.valueOf(Long.toString(Long.MIN_VALUE)).longValue());
        assertEquals(Long.MAX_VALUE, type.valueOf(Long.toString(Long.MAX_VALUE)).longValue());
        assertNull(type.valueOf((String) null));
    }

    public abstract static class ReviewNumber extends Number {
        private final long value;

        protected ReviewNumber(final long value) {
            this.value = value;
        }

        @Override
        public int intValue() {
            return (int) value;
        }

        @Override
        public long longValue() {
            return value;
        }

        @Override
        public float floatValue() {
            return value;
        }

        @Override
        public double doubleValue() {
            return value;
        }
    }

    public static final class CopyConstructorNumber extends ReviewNumber {
        public CopyConstructorNumber(final CopyConstructorNumber value) {
            super(value.longValue());
        }
    }

    public static final class CopyFactoryNumber extends ReviewNumber {
        private CopyFactoryNumber(final long value) {
            super(value);
        }

        public static CopyFactoryNumber copy(final CopyFactoryNumber value) {
            return new CopyFactoryNumber(value.longValue());
        }
    }

    public static final class CopyAndLongConstructorNumber extends ReviewNumber {
        public CopyAndLongConstructorNumber(final CopyAndLongConstructorNumber value) {
            super(value.longValue());
        }

        public CopyAndLongConstructorNumber(final long value) {
            super(value);
        }
    }

    public static final class CopyAndLongFactoryNumber extends ReviewNumber {
        private CopyAndLongFactoryNumber(final long value) {
            super(value);
        }

        public static CopyAndLongFactoryNumber of(final CopyAndLongFactoryNumber value) {
            return new CopyAndLongFactoryNumber(value.longValue());
        }

        public static CopyAndLongFactoryNumber of(final long value) {
            return new CopyAndLongFactoryNumber(value);
        }
    }

    private NumberType<Integer> intNumberType;
    private NumberType<Double> doubleNumberType;
    private NumberType<Long> longNumberType;
    private CharacterWriter writer;
    private JsonXmlSerConfig<?> config;

    @BeforeEach
    public void setUp() {
        intNumberType = (NumberType<Integer>) createType(Integer.class);
        doubleNumberType = (NumberType<Double>) createType(Double.class);
        longNumberType = (NumberType<Long>) createType(Long.class);
        writer = createCharacterWriter();
        config = mock(JsonXmlSerConfig.class);
    }

    private static final class TextFallback extends ReviewNumber {
        private final CopyConstructorNumber value;

        public TextFallback(final String text) {
            super(Long.parseLong(text) + 1);
            value = null;
        }

        public static TextFallback of(final CopyConstructorNumber value) {
            throw new AssertionError("The selected factory would require a copy without an input instance");
        }
    }

    private abstract static class NumberWithFactory extends ReviewNumber {
        NumberWithFactory(final long value) {
            super(value);
        }

        public static InheritedFactory valueOf(final String text) {
            return new InheritedFactory(Long.parseLong(text) + 1);
        }
    }

    private static final class InheritedFactory extends NumberWithFactory {
        public InheritedFactory(final long raw) {
            super(raw);
        }

        public static InheritedFactory parse(final String text) {
            return new InheritedFactory(Long.parseLong(text) - 1);
        }
    }

    @Test
    public void unusableFieldFactoryAllowsStringConstructor() {
        assertEquals(43, new NumberType<>(TextFallback.class).valueOf("42").intValue());
        assertEquals(43, Type.of(TextFallback.class).valueOf("42").intValue());
        assertThrows(NumberFormatException.class, () -> Type.of(TextFallback.class).valueOf("abc"));
        assertNull(Type.of(TextFallback.class).valueOf(""));
    }

    @Test
    public void inheritedStringFactoryHasItsNormalNamePriority() {
        assertEquals(43, Type.of(InheritedFactory.class).valueOf("42").intValue());
    }

    @Test
    public void directHandlersForNumericWrappersUseValueOf() {
        for (final Class<?> wrapper : new Class<?>[] { Byte.class, Short.class, Integer.class, Long.class, Float.class, Double.class }) {
            final Number value = new NumberType<>(wrapper).valueOf("-42");
            assertEquals(wrapper, value.getClass());
            assertEquals(-42, value.intValue());
        }
    }

    @Test
    public void missingDestinationIsRejectedBeforeInspectingNumberOptions() {
        assertThrows(NullPointerException.class, () -> Type.of(Number.class).serializeTo(null, null, config));
        assertThrows(NullPointerException.class, () -> Type.of(BigDecimal.class).serializeTo(null, BigDecimal.ONE, config));
        assertThrows(NullPointerException.class, () -> Type.of(Fraction.class).serializeTo(null, null, config));
        verifyNoInteractions(config);
    }

    private static final Class<?>[] INTEGER_WRAPPERS = { AtomicInteger.class, AtomicLong.class, MutableByte.class, MutableShort.class, MutableInt.class,
            MutableLong.class, OptionalByte.class, OptionalShort.class, OptionalInt.class, OptionalLong.class, java.util.OptionalInt.class,
            java.util.OptionalLong.class };

    @Test
    public void numericWritersRejectMissingDestinationsBeforeInvokingCallbacks() {
        final Number number = mock(Number.class);
        for (final Type<Number> handler : List.of(new ByteType(), new ShortType(), new IntegerType(), new LongType(), new FloatType(), new DoubleType())) {
            assertThrows(NullPointerException.class, () -> handler.serializeTo(null, number, config));
            assertThrows(NullPointerException.class, () -> handler.serializeTo(null, null, config));
            assertThrows(NullPointerException.class, () -> handler.appendTo(null, number));
        }

        for (final Class<?> wrapper : INTEGER_WRAPPERS) {
            assertThrows(NullPointerException.class, () -> Type.of(wrapper).serializeTo(null, null, config));
        }
        for (final Class<?> wrapper : List.of(MutableFloat.class, MutableDouble.class, OptionalFloat.class, OptionalDouble.class,
                java.util.OptionalDouble.class)) {
            assertThrows(NullPointerException.class, () -> Type.of(wrapper).serializeTo(null, null, config));
        }
        verifyNoInteractions(number, config);
    }

    @Test
    public void integralWrapperSlicesPreserveGrammarRangesAndSubclassOverrides() {
        for (final Class<?> wrapper : INTEGER_WRAPPERS) {
            final Type<?> type = Type.of(wrapper);

            for (final String text : List.of("-128", "+00000000000000000000000127", "0x3f", "-17L", "")) {
                final char[] buffer = ("[" + text + "]").toCharArray();
                assertEquals(String.valueOf(type.valueOf(text)), String.valueOf(type.valueOf(buffer, 1, text.length())), wrapper.getName());
            }

            assertThrows(NumberFormatException.class, () -> type.valueOf("x\u0661y".toCharArray(), 1, 1), wrapper.getName());
            assertThrows(NumberFormatException.class, () -> type.valueOf("x1Fy".toCharArray(), 1, 2), wrapper.getName());
            assertThrows(ArithmeticException.class, () -> type.valueOf("9223372036854775808".toCharArray(), 0, 19), wrapper.getName());
            assertThrows(IndexOutOfBoundsException.class, () -> type.valueOf(new char[1], 2, 0), wrapper.getName());
        }

        final MutableIntType custom = new MutableIntType() {
            @Override
            public MutableInt valueOf(final String text) {
                return MutableInt.of(Integer.parseInt(text) + 1);
            }
        };
        assertEquals(43, custom.valueOf("x42y".toCharArray(), 1, 2).value());
    }

    @Test
    public void numericAppendsMatchStringOfAcrossDestinations() throws IOException {
        for (final Class<?> wrapper : INTEGER_WRAPPERS) {
            checkNumericAppend(Type.of(wrapper), "-125");
        }

        for (final Class<?> type : List.of(Byte.class, Short.class, Integer.class, Long.class)) {
            checkNumericAppend(Type.of(type), "127");
        }

        for (final Class<?> type : List.of(Float.class, Double.class, MutableFloat.class, MutableDouble.class, OptionalFloat.class, OptionalDouble.class,
                java.util.OptionalDouble.class)) {
            for (final String text : List.of("-0.0", "0.1", "NaN", "-Infinity", "1.1e-35", "1.1e220")) {
                checkNumericAppend(Type.of(type), text);
            }
        }
    }

    @Test
    public void decimalSlicesMatchJdkRoundingAndPreserveSignedZero() {
        for (final String text : List.of("0", "-0", "-0.", ".0", "-.0", "+.125", "0.1", "0.0000000001", "-0.00000000001", "16777216", "16777217", "16777217.5",
                "9007199254740992", "9007199254740993", "1.0000000596046447", "123456789012345678", " 1.0 ", ".5e2", "0x1.2p-4", "NaN")) {
            final char[] chars = ("x" + text + "y").toCharArray();
            final String single = Float.toString(Float.parseFloat(text));
            final String wide = Double.toString(Double.parseDouble(text));

            for (final Class<?> type : List.of(float.class, Float.class, MutableFloat.class, OptionalFloat.class)) {
                checkFloatingPoint(Type.of(type), text, chars, single);
            }
            for (final Class<?> type : List.of(double.class, Double.class, MutableDouble.class, OptionalDouble.class, java.util.OptionalDouble.class)) {
                checkFloatingPoint(Type.of(type), text, chars, wide);
            }
        }

        final AbstractDoubleType custom = new AbstractDoubleType("DecimalWithOffset") {
            @Override
            public Double valueOf(final String text) {
                return Double.valueOf(text) + 1;
            }
        };
        assertEquals(1.125, custom.valueOf("x.125y".toCharArray(), 1, 4).doubleValue());
    }

    private static <T> void checkFloatingPoint(final Type<T> type, final String text, final char[] chars, final String expected) {
        assertEquals(expected, type.stringOf(type.valueOf(text)), type.name());
        assertEquals(expected, type.stringOf(type.valueOf(chars, 1, text.length())), type.name());
    }

    @Test
    public void floatingPointHandlersRejectMissingDigitsAndRepeatedDecimalPoints() {
        for (final Class<?> cls : List.of(float.class, Float.class, MutableFloat.class, OptionalFloat.class, double.class, Double.class, MutableDouble.class,
                OptionalDouble.class, java.util.OptionalDouble.class)) {
            final Type<?> type = Type.of(cls);
            assertThrows(NumberFormatException.class, () -> type.valueOf("x-.y".toCharArray(), 1, 2), type.name());
            assertThrows(NumberFormatException.class, () -> type.valueOf("1..2"), type.name());
        }
    }

    private static <T> void checkNumericAppend(final Type<T> type, final String input) throws IOException {
        final T number = type.valueOf(input);
        final String expected = type.stringOf(number);
        final BufferedJsonWriter output = Objectory.createBufferedJsonWriter();

        try {
            for (final Appendable destination : List.of(new StringBuilder(), new StringBuffer(), new java.io.StringWriter(), output)) {
                type.appendTo(destination, number);
                assertEquals(expected, destination.toString(), type.name());
            }
        } finally {
            Objectory.recycle(output);
        }
    }

    @Test
    public void testNumberTypeWithTypeName() {
        NumberType<Number> numberType = (NumberType<Number>) createType("Number");
        assertNotNull(numberType);
        assertEquals(Number.class, numberType.javaType());
    }

    @Test
    public void testNumberTypeConstructorWithClass() {
        // Test creating NumberType via Class directly (uses reflection constructor)
        NumberType<Integer> intType = (NumberType<Integer>) createType(Integer.class);
        assertNotNull(intType);
        assertEquals(Integer.class, intType.javaType());
        assertEquals(Integer.valueOf(42), intType.valueOf("42"));
        assertEquals("42", intType.stringOf(42));
    }

    @Test
    public void testNumberTypeWithBigInteger() {
        NumberType<java.math.BigInteger> bigIntType = (NumberType<java.math.BigInteger>) createType(java.math.BigInteger.class);
        assertNotNull(bigIntType);
        java.math.BigInteger result = bigIntType.valueOf("12345678901234567890");
        assertEquals(new java.math.BigInteger("12345678901234567890"), result);
        assertEquals("12345678901234567890", bigIntType.stringOf(new java.math.BigInteger("12345678901234567890")));
    }

    @Test
    public void testIsNumber() {
        assertTrue(intNumberType.isNumber());
        assertTrue(doubleNumberType.isNumber());
        assertTrue(longNumberType.isNumber());
    }

    @Test
    public void testTypeCapabilitiesFollowRepresentedNumberClass() {
        NumberType<Number> numberType = (NumberType<Number>) createType("Number");

        assertFalse(numberType.isImmutable());
        assertFalse(numberType.isComparable());
        assertThrows(UnsupportedOperationException.class, () -> numberType.compare(1, 2));
        assertTrue(intNumberType.isImmutable());
        assertTrue(intNumberType.isComparable());
        assertTrue(new NumberType<>(java.math.BigInteger.class).isImmutable());
        assertFalse(new NumberType<>(java.util.concurrent.atomic.LongAdder.class).isImmutable());
    }

    @Test
    public void test_isCsvQuoteRequired() {
        assertFalse(intNumberType.isCsvQuoteRequired());
        assertFalse(doubleNumberType.isCsvQuoteRequired());
        assertFalse(longNumberType.isCsvQuoteRequired());
    }

    @Test
    public void testClazz() {
        assertEquals(Integer.class, intNumberType.javaType());
        assertEquals(Double.class, doubleNumberType.javaType());
        assertEquals(Long.class, longNumberType.javaType());
    }

    @Test
    public void testValueOfWithValidString() {
        assertEquals(Integer.valueOf(123), intNumberType.valueOf("123"));
        assertEquals(Double.valueOf(123.45), doubleNumberType.valueOf("123.45"));
        assertEquals(Long.valueOf(9876543210L), longNumberType.valueOf("9876543210"));
    }

    @Test
    public void testSpecialNumberTypes() {
        NumberType<Float> floatType = (NumberType<Float>) createType(Float.class);
        assertEquals(Float.valueOf(3.14f), floatType.valueOf("3.14"));
        assertEquals("3.14", floatType.stringOf(3.14f));

        NumberType<Short> shortType = (NumberType<Short>) createType(Short.class);
        assertEquals(Short.valueOf((short) 100), shortType.valueOf("100"));
        assertEquals("100", shortType.stringOf((short) 100));

        NumberType<Byte> byteType = (NumberType<Byte>) createType(Byte.class);
        assertEquals(Byte.valueOf((byte) 50), byteType.valueOf("50"));
        assertEquals("50", byteType.stringOf((byte) 50));
    }

    @Test
    public void testValueOfWithNull() {
        assertNull(intNumberType.valueOf(null));
        assertNull(doubleNumberType.valueOf(null));
        assertNull(longNumberType.valueOf(null));
    }

    @Test
    public void testValueOfWithEmptyString() {
        assertNull(intNumberType.valueOf(""));
        assertNull(doubleNumberType.valueOf(""));
        assertNull(longNumberType.valueOf(""));
    }

    @Test
    public void testValueOfWithInvalidString() {
        assertThrows(NumberFormatException.class, () -> intNumberType.valueOf("abc"));
        assertThrows(NumberFormatException.class, () -> doubleNumberType.valueOf("xyz"));
        assertThrows(NumberFormatException.class, () -> longNumberType.valueOf("not-a-number"));
    }

    @Test
    public void testStringOfWithValue() {
        assertEquals("123", intNumberType.stringOf(123));
        assertEquals("123.45", doubleNumberType.stringOf(123.45));
        assertEquals("9876543210", longNumberType.stringOf(9876543210L));
    }

    @Test
    public void testStringOfWithNull() {
        assertNull(intNumberType.stringOf(null));
        assertNull(doubleNumberType.stringOf(null));
        assertNull(longNumberType.stringOf(null));
    }

    @Test
    public void testAppendToWithNull() throws IOException {
        StringBuilder sb = new StringBuilder();
        intNumberType.appendTo(sb, null);
        assertEquals("null", sb.toString());
    }

    @Test
    public void testAppendToWithValue() throws IOException {
        StringBuilder sb = new StringBuilder();
        intNumberType.appendTo(sb, 123);
        assertEquals("123", sb.toString());

        sb = new StringBuilder();
        doubleNumberType.appendTo(sb, 123.45);
        assertEquals("123.45", sb.toString());
    }

    @Test
    public void testDefaultNumberPreservesConfiguredRuntimeFormats() {
        final JsonParser parser = ParserFactory.createJsonParser();
        final JsonSerConfig config = JsonSerConfig.create().setWriteLongAsString(true).setWriteBigDecimalAsPlain(true).setWriteNullNumberAsZero(true);
        final Number[] values = { Long.MAX_VALUE, new AtomicLong(10L), MutableLong.of(-30L), new BigDecimal("4.2E+7"), 5, null };
        final String prefix = "\"9223372036854775807\", \"10\", \"-30\", 42000000, 5, ";
        final String content = prefix + "0";
        final String text = parser.serialize(values, config);

        assertEquals("[" + content + "]", text);
        assertEquals(content, parser.serialize(values, config.copy().setBracketRootValue(false)));
        assertEquals(Long.MAX_VALUE, parser.deserialize(text, Number[].class)[0]);
        assertEquals("[" + prefix + "null]", parser.serialize(Arrays.asList(values), config));
        assertEquals("{\"value\": \"9223372036854775807\"}", parser.serialize(new NumberSlot(Long.MAX_VALUE), config));
        assertEquals("{\"value\": 42000000}", parser.serialize(new NumberSlot(new BigDecimal("4.2E+7")), config));
        assertEquals("[9223372036854775807, 10, -30, 4.2E+7, 5, null]", parser.serialize(values));
    }

    public record NumberSlot(Number value) {
    }

    @Test
    public void testNumberFractionIsQuotedInJsonAndPlainWithoutConfig() throws IOException {
        final JsonParser parser = ParserFactory.createJsonParser();
        final Fraction half = Fraction.of(1, 2);
        final String text = parser.serialize(new Number[] { half });
        assertEquals("[\"1/2\"]", text);
        assertEquals("\"1/2\"", parser.serialize(new Number[] { half }, JsonSerConfig.create().setBracketRootValue(false)));
        assertEquals(half, parser.deserialize(text, Fraction[].class)[0]);

        final Type<Number> generic = Type.of(Number.class);
        final BufferedJsonWriter out = Objectory.createBufferedJsonWriter();
        try {
            generic.serializeTo(out, half, null);
            out.write(',');
            generic.serializeTo(out, 5L, null);
            out.write(',');
            generic.serializeTo(out, new BigDecimal("4.2E+7"), null);
            assertEquals("1/2,5,4.2E+7", out.toString());
        } finally {
            Objectory.recycle(out);
        }
    }

    private static final class DelegatingNumber extends ReviewNumber {
        private int calls;

        private DelegatingNumber(final long value) {
            super(value);
        }

        @Override
        public String toString() {
            return Long.toString(longValue());
        }
    }

    @Test
    public void testCustomNumberWriterCanDelegateToGenericNumber() {
        TypeFactory.registerType(DelegatingNumber.class, new NumberType<DelegatingNumber>(DelegatingNumber.class) {
            @Override
            public void serializeTo(final CharacterWriter out, final DelegatingNumber value, final JsonXmlSerConfig<?> cfg) throws IOException {
                if (++value.calls > 1) {
                    throw new IllegalStateException("Recursive dispatch to custom writer");
                }
                Type.of(Number.class).serializeTo(out, value, cfg);
            }
        });

        final DelegatingNumber value = new DelegatingNumber(7);
        assertEquals("[7]", ParserFactory.createJsonParser().serialize(new Object[] { value }, JsonSerConfig.create().setWriteLongAsString(true)));
        assertEquals(1, value.calls);
    }

    @Test
    public void testSerializeToWithNull() throws IOException {
        intNumberType.serializeTo(writer, null, config);
        verify(writer).write(new char[] { 'n', 'u', 'l', 'l' });
    }

    @Test
    public void testSerializeToWithNullAsZero() throws IOException {
        NumberType<java.math.BigInteger> genericNumberType = new NumberType<>(java.math.BigInteger.class);
        when(config.isWriteNullNumberAsZero()).thenReturn(true);

        genericNumberType.serializeTo(writer, null, config);

        verify(writer).write('0');
    }

    @Test
    public void testSerializeToWithValue() throws IOException {
        intNumberType.serializeTo(writer, 123, config);
        verify(writer).writeInt(123);

        doubleNumberType.serializeTo(writer, 123.45, config);
        verify(writer).write(123.45);
    }

    // ---- bug review 2026-09-30 G119 begin ----
    private static final class PrivateCtorNumber extends Number {
        private final int value;

        public PrivateCtorNumber(final String value) {
            this.value = Integer.parseInt(value);
        }

        @Override
        public int intValue() {
            return value;
        }

        @Override
        public long longValue() {
            return value;
        }

        @Override
        public float floatValue() {
            return value;
        }

        @Override
        public double doubleValue() {
            return value;
        }
    }

    private static final class PrivateFactoryNumber extends Number {
        private final long value;

        private PrivateFactoryNumber(final long value) {
            this.value = value;
        }

        public static PrivateFactoryNumber valueOf(final String value) {
            return new PrivateFactoryNumber(Long.parseLong(value));
        }

        @Override
        public int intValue() {
            return (int) value;
        }

        @Override
        public long longValue() {
            return value;
        }

        @Override
        public float floatValue() {
            return value;
        }

        @Override
        public double doubleValue() {
            return value;
        }
    }

    // G119-01: the auto-detected public constructor/factory of a non-public Number subclass must be callable
    @Test
    public void testValueOf_nonPublicNumberSubclass() {
        final Type<PrivateCtorNumber> ctorType = Type.of(PrivateCtorNumber.class);
        assertEquals(4, ctorType.valueOf("4").intValue());

        final Type<PrivateFactoryNumber> factoryType = Type.of(PrivateFactoryNumber.class);
        assertEquals(5L, factoryType.valueOf("5").longValue());
    }
    // ---- bug review 2026-09-30 G119 end ----

    // ---- deep review 2026-10-16 G018 begin ----
    public static final class G018NoNumericFieldNumber extends Number {
        private final String text;

        public G018NoNumericFieldNumber(final String text) {
            this.text = String.valueOf(Long.parseLong(text));
        }

        public static G018NoNumericFieldNumber of(final Number value) {
            throw new AssertionError("Number factory must not be selected");
        }

        @Override
        public int intValue() {
            return (int) longValue();
        }

        @Override
        public long longValue() {
            return Long.parseLong(text);
        }

        @Override
        public float floatValue() {
            return longValue();
        }

        @Override
        public double doubleValue() {
            return longValue();
        }
    }

    public static final class G018NumberAndLongConstructorNumber extends Number {
        private final int value;

        public G018NumberAndLongConstructorNumber(final Number value) {
            throw new AssertionError("Number constructor must not be selected");
        }

        public G018NumberAndLongConstructorNumber(final long value) {
            this.value = Math.toIntExact(value);
        }

        @Override
        public int intValue() {
            return value;
        }

        @Override
        public long longValue() {
            return value;
        }

        @Override
        public float floatValue() {
            return value;
        }

        @Override
        public double doubleValue() {
            return value;
        }
    }

    // G018-01: without a concrete numeric field, a static of(Number) factory hid the String constructor -> UOE
    @Test
    public void testValueOf_numberFactoryDoesNotHideStringConstructorWithoutNumericField() {
        final Type<G018NoNumericFieldNumber> type = Type.of(G018NoNumericFieldNumber.class);
        assertEquals(4200L, type.valueOf("4200").longValue());
        assertNull(type.valueOf(""));
    }

    // G018-01: a public (Number) constructor hid the usable (long) constructor -> UOE
    @Test
    public void testValueOf_numberConstructorDoesNotHideLongConstructor() {
        final Type<G018NumberAndLongConstructorNumber> type = Type.of(G018NumberAndLongConstructorNumber.class);
        assertEquals(4200, type.valueOf("4200").intValue());
        assertEquals(-7, type.valueOf("-7").intValue());
    }
    // ---- deep review 2026-10-16 G018 end ----

    // ---- deep review 2026-10-16 verify G118 begin ----
    public static final class G118NumberFieldNumber extends Number {
        private final Number value;

        public G118NumberFieldNumber(final String text) {
            this.value = Long.parseLong(text);
        }

        public static G118NumberFieldNumber of(final Number value) {
            throw new AssertionError("Number factory must not be selected");
        }

        @Override
        public int intValue() {
            return value.intValue();
        }

        @Override
        public long longValue() {
            return value.longValue();
        }

        @Override
        public float floatValue() {
            return value.floatValue();
        }

        @Override
        public double doubleValue() {
            return value.doubleValue();
        }
    }

    public static final class G118OnlyNumberCreatorsNumber extends ReviewNumber {
        public G118OnlyNumberCreatorsNumber(final Number value) {
            super(value.longValue());
        }

        public static G118OnlyNumberCreatorsNumber from(final Number value) {
            return new G118OnlyNumberCreatorsNumber(value);
        }
    }

    // G018-01: a backing field declared as Number (valueType Number, as with no numeric field) must not let of(Number) hide the String constructor
    @Test
    public void testValueOf_numberFactoryDoesNotHideStringConstructorWithNumberField() {
        final Type<G118NumberFieldNumber> type = Type.of(G118NumberFieldNumber.class);
        assertEquals(12L, type.valueOf("12").longValue());
        assertNull(type.valueOf(null));
    }

    // G018-01 neighbour: a class whose only creators take Number still cannot be built from text (UnsupportedOperationException), empty text is null
    @Test
    public void testValueOf_onlyNumberCreatorsStillUnsupported() {
        final Type<G118OnlyNumberCreatorsNumber> type = Type.of(G118OnlyNumberCreatorsNumber.class);
        assertThrows(UnsupportedOperationException.class, () -> type.valueOf("1"));
        assertNull(type.valueOf(""));
    }
    // ---- deep review 2026-10-16 verify G118 end ----

    // ---- deep review 2026-10-16 G144 begin ----

    /** No numeric field: a String constructor plus a factory in different units (cents). */
    public static final class G144TextUnitsNumber extends Number {
        private final String text;

        public G144TextUnitsNumber(final String text) {
            this.text = text;
        }

        public static G144TextUnitsNumber ofCents(final long cents) {
            return new G144TextUnitsNumber(String.valueOf(cents / 100));
        }

        @Override
        public int intValue() {
            return (int) longValue();
        }

        @Override
        public long longValue() {
            return Long.parseLong(text);
        }

        @Override
        public float floatValue() {
            return longValue();
        }

        @Override
        public double doubleValue() {
            return longValue();
        }
    }

    /** No numeric field and no public constructor: one numeric factory only. */
    public static final class G144SingleFactoryNumber extends Number {
        private final String text;

        private G144SingleFactoryNumber(final String text) {
            this.text = text;
        }

        public static G144SingleFactoryNumber ofCents(final long cents) {
            return new G144SingleFactoryNumber(String.valueOf(cents / 100));
        }

        @Override
        public int intValue() {
            return (int) longValue();
        }

        @Override
        public long longValue() {
            return Long.parseLong(text);
        }

        @Override
        public float floatValue() {
            return longValue();
        }

        @Override
        public double doubleValue() {
            return longValue();
        }
    }

    /** No numeric field and no public constructor: two numeric factories (ambiguous). */
    public static final class G144TwoFactoriesNumber extends Number {
        private final String text;

        private G144TwoFactoriesNumber(final String text) {
            this.text = text;
        }

        public static G144TwoFactoriesNumber ofCents(final long cents) {
            return new G144TwoFactoriesNumber(String.valueOf(cents / 100));
        }

        public static G144TwoFactoriesNumber ofUnits(final int units) {
            return new G144TwoFactoriesNumber(String.valueOf(units));
        }

        @Override
        public int intValue() {
            return (int) longValue();
        }

        @Override
        public long longValue() {
            return Long.parseLong(text);
        }

        @Override
        public float floatValue() {
            return longValue();
        }

        @Override
        public double doubleValue() {
            return longValue();
        }
    }

    /** A concrete numeric field: a factory of the field's type is preferred over the String constructor (unchanged). */
    public static final class G144LongFieldNumber extends Number {
        private final long cents;

        public G144LongFieldNumber(final String text) {
            this.cents = Long.parseLong(text) * 100;
        }

        private G144LongFieldNumber(final long cents) {
            this.cents = cents;
        }

        public static G144LongFieldNumber ofCents(final long cents) {
            return new G144LongFieldNumber(cents);
        }

        @Override
        public int intValue() {
            return (int) longValue();
        }

        @Override
        public long longValue() {
            return cents / 100;
        }

        @Override
        public float floatValue() {
            return longValue();
        }

        @Override
        public double doubleValue() {
            return longValue();
        }
    }

    // G144 (G018-02): without a numeric field, a numeric factory in different units no longer wins over the String constructor
    // ("4200" was read as ofCents(4200) = 42).
    @Test
    public void testValueOf_noNumericFieldPrefersStringConstructorOverUnitsFactory() {
        assertEquals(4200L, Type.of(G144TextUnitsNumber.class).valueOf("4200").longValue());
    }

    // G144: without a numeric field and with several numeric factories (and no constructor) the choice is ambiguous, so no
    // creator is selected, instead of one picked in reflection order.
    @Test
    public void testValueOf_noNumericFieldSeveralFactoriesIsUnsupported() {
        final Type<G144TwoFactoriesNumber> type = Type.of(G144TwoFactoriesNumber.class);
        assertThrows(UnsupportedOperationException.class, () -> type.valueOf("4200"));
        assertNull(type.valueOf(""));
    }

    // G144 neighbours (unchanged): a single numeric factory is still the last resort without a constructor, and with a
    // concrete numeric field a factory of the field's type is still preferred over the String constructor.
    @Test
    public void testValueOf_singleFactoryAndFieldTypedFactoryUnchanged() {
        assertEquals(42L, Type.of(G144SingleFactoryNumber.class).valueOf("4200").longValue());
        assertEquals(42L, Type.of(G144LongFieldNumber.class).valueOf("4200").longValue());
    }

    // ---- deep review 2026-10-16 G144 end ----

    // ---- deep review 2026-10-16 G154 begin ----

    /** Its numeric field is inherited (ReviewNumber.value); the class itself declares only a static numeric field. */
    public static final class G154InheritedFieldNumber extends ReviewNumber {
        private static final long serialVersionUID = 1L;

        public G154InheritedFieldNumber(final String text) {
            super(Long.parseLong(text));
        }

        public static G154InheritedFieldNumber ofCents(final long cents) {
            return new G154InheritedFieldNumber(String.valueOf(cents / 100));
        }
    }

    /** An abstract Number subclass without fields whose only creator is one static numeric factory. */
    public abstract static class G154AbstractFactoryNumber extends ReviewNumber {
        protected G154AbstractFactoryNumber(final long value) {
            super(value);
        }

        public static G154AbstractFactoryNumber of(final long value) {
            return new G154AbstractFactoryNumber(value) {
            };
        }
    }

    // G154 (verifies G144): a numeric field inherited from a superclass, or a static numeric field, does not enable step 2,
    // so the String constructor is used instead of the units factory (r89: ofCents(4200) = 42).
    @Test
    public void testValueOf_inheritedOrStaticNumericFieldPrefersStringConstructor() {
        final Type<G154InheritedFieldNumber> type = Type.of(G154InheritedFieldNumber.class);
        assertEquals(4200L, type.valueOf("4200").longValue());
        assertEquals(-7L, type.valueOf("-7").longValue());
        assertNull(type.valueOf(""));
    }

    // G154 neighbour (unchanged): an abstract Number subclass with a single static numeric factory still uses it.
    @Test
    public void testValueOf_abstractNumberWithSingleFactoryUnchanged() {
        final Type<G154AbstractFactoryNumber> type = Type.of(G154AbstractFactoryNumber.class);
        assertEquals(5L, type.valueOf("5").longValue());
        assertNull(type.valueOf(null));
    }

    // ---- deep review 2026-10-16 G154 end ----

    // ---- deep review 2026-11-02 G018 begin ----

    public static final class G018BoxedDoubleFieldNumber extends Number {
        private final Double value;

        // Declared first on purpose: the narrower constructor must not win over the field-typed (double) one.
        public G018BoxedDoubleFieldNumber(final float value) {
            this.value = (double) value;
        }

        public G018BoxedDoubleFieldNumber(final double value) {
            this.value = value;
        }

        @Override
        public int intValue() {
            return value.intValue();
        }

        @Override
        public long longValue() {
            return value.longValue();
        }

        @Override
        public float floatValue() {
            return value.floatValue();
        }

        @Override
        public double doubleValue() {
            return value;
        }
    }

    public static final class G018PrimitiveLongFieldNumber extends Number {
        private final long value;

        // Declared first on purpose: the int constructor must not win over the field-typed (Long) one.
        public G018PrimitiveLongFieldNumber(final int value) {
            this.value = value;
        }

        public G018PrimitiveLongFieldNumber(final Long value) {
            this.value = value;
        }

        @Override
        public int intValue() {
            return (int) value;
        }

        @Override
        public long longValue() {
            return value;
        }

        @Override
        public float floatValue() {
            return value;
        }

        @Override
        public double doubleValue() {
            return value;
        }
    }

    // G018-01: the field-typed constructor is matched with primitive/wrapper equivalence (as step 2 does for factories);
    // base picked the first numeric constructor: (float) -> 0.10000000149011612, (int) -> ArithmeticException.
    @Test
    public void testValueOf_constructorMatchesFieldTypeAcrossPrimitiveAndWrapper() {
        final Type<G018BoxedDoubleFieldNumber> doubleType = Type.of(G018BoxedDoubleFieldNumber.class);
        assertEquals(0.1d, doubleType.valueOf("0.1").doubleValue());
        assertEquals(Double.MAX_VALUE, doubleType.valueOf(Double.toString(Double.MAX_VALUE)).doubleValue());
        assertNull(doubleType.valueOf(""));

        final Type<G018PrimitiveLongFieldNumber> longType = Type.of(G018PrimitiveLongFieldNumber.class);
        assertEquals(3_000_000_000L, longType.valueOf("3000000000").longValue());
        assertEquals(Long.MIN_VALUE, longType.valueOf(Long.toString(Long.MIN_VALUE)).longValue());
        assertNull(longType.valueOf(null));
    }

    // ---- deep review 2026-11-02 G018 end ----

    /** A Number whose public {@code valueOf(String)} is an instance method, so it is not usable as a factory. */
    public static class InstanceValueOfNumber extends Number {
        private static final long serialVersionUID = 1L;
        private final long value;

        public InstanceValueOfNumber(final String s) {
            value = Long.parseLong(s);
        }

        public InstanceValueOfNumber valueOf(final String s) {
            return new InstanceValueOfNumber(s);
        }

        @Override
        public int intValue() {
            return (int) value;
        }

        @Override
        public long longValue() {
            return value;
        }

        @Override
        public float floatValue() {
            return value;
        }

        @Override
        public double doubleValue() {
            return value;
        }
    }

    @Test
    public void testNumberTypeSkipsInstanceFactoryAndUsesConstructor() {
        final NumberType<InstanceValueOfNumber> type = new NumberType<>(InstanceValueOfNumber.class);
        final InstanceValueOfNumber n = type.valueOf("42");
        assertNotNull(n);
        assertEquals(42L, n.longValue());
    }

    /** Abstract Number subclass with public single-arg constructors AND a unique static numeric factory fallback. */
    public abstract static class AbstractPublicCtorWithFactoryNumber extends ReviewNumber {
        public AbstractPublicCtorWithFactoryNumber(final String text) {
            super(Long.parseLong(text));
        }

        public AbstractPublicCtorWithFactoryNumber(final long value) {
            super(value);
        }

        public static AbstractPublicCtorWithFactoryNumber fromLong(final long value) {
            return new AbstractPublicCtorWithFactoryNumber(value) {
            };
        }
    }

    /** Abstract Number subclass with a public String constructor and no static factory. */
    public abstract static class AbstractPublicStringCtorOnlyNumber extends ReviewNumber {
        public AbstractPublicStringCtorOnlyNumber(final String text) {
            super(Long.parseLong(text));
        }
    }

    /** Abstract Number subclass with a public numeric constructor and no static factory. */
    public abstract static class AbstractPublicLongCtorOnlyNumber extends ReviewNumber {
        public AbstractPublicLongCtorOnlyNumber(final long value) {
            super(value);
        }
    }

    @Test
    public void testAbstractNumberSubclassWithPublicConstructorSkipsConstructorLookup() {
        final Type<AbstractPublicCtorWithFactoryNumber> withFactory = Type.of(AbstractPublicCtorWithFactoryNumber.class);
        assertEquals(42L, withFactory.valueOf("42").longValue());
        assertEquals(-9L, withFactory.valueOf("-9").longValue());
        assertNull(withFactory.valueOf((String) null));
        assertNull(withFactory.valueOf(""));

        final Type<AbstractPublicStringCtorOnlyNumber> stringCtorOnly = Type.of(AbstractPublicStringCtorOnlyNumber.class);
        assertThrows(UnsupportedOperationException.class, () -> stringCtorOnly.valueOf("42"));
        assertNull(stringCtorOnly.valueOf((String) null));
        assertNull(stringCtorOnly.valueOf(""));

        final Type<AbstractPublicLongCtorOnlyNumber> longCtorOnly = Type.of(AbstractPublicLongCtorOnlyNumber.class);
        assertThrows(UnsupportedOperationException.class, () -> longCtorOnly.valueOf("42"));
        assertNull(longCtorOnly.valueOf((String) null));
        assertNull(longCtorOnly.valueOf(""));
    }

    public static final class NoToStringOverrideNumber extends Number {
        private static final long serialVersionUID = 1L;
        private final int v;

        private NoToStringOverrideNumber(final int v) {
            this.v = v;
        }

        public static NoToStringOverrideNumber of(final int v) {
            return new NoToStringOverrideNumber(v);
        }

        @Override
        public int intValue() {
            return v;
        }

        @Override
        public long longValue() {
            return v;
        }

        @Override
        public float floatValue() {
            return v;
        }

        @Override
        public double doubleValue() {
            return v;
        }
    }

    @Test
    public void testValueOfObjectPassThroughWhenAlreadyMatchingNumberType() {
        assertEquals(42, Type.of(Number.class).valueOf((Object) Integer.valueOf(42)));
        assertNull(Type.of(Number.class).valueOf((Object) null));

        final java.util.concurrent.atomic.LongAdder adder = new java.util.concurrent.atomic.LongAdder();
        adder.add(7L);
        org.junit.jupiter.api.Assertions.assertSame(adder, Type.of(java.util.concurrent.atomic.LongAdder.class).valueOf((Object) adder));

        final NoToStringOverrideNumber custom = NoToStringOverrideNumber.of(42);
        org.junit.jupiter.api.Assertions.assertSame(custom, Type.of(NoToStringOverrideNumber.class).valueOf((Object) custom));
    }
}
