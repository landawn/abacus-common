package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.AbstractList;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.landawn.abacus.annotation.AccessFieldByMethod;
import com.landawn.abacus.annotation.JsonXmlField;
import com.landawn.abacus.annotation.Type;

@Tag("unit")
@SuppressWarnings("deprecation")
class ParserMetadataPerformance20261030Test {
    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void recurringConversionsDoNotReturnToExceptionDrivenAssignment(final boolean asm) {
        final ParserUtil.PropInfo property = property(Value.class, asm);
        final Value bean = new Value();
        learnConversion(property, bean);
        final int learnedFailures = property.failureCountForSetProp;
        assertTrue(learnedFailures > 100);

        for (int i = 0; i < 1000; i++) {
            property.setPropValue(bean, "142");
            assertEquals(142, bean.value);
            assertEquals(learnedFailures, property.failureCountForSetProp,
                    "Converted success must not re-enable the raw assignment that throws for the same input type");
        }

        // A change to compatible boxed primitive input must still return to the ordinary assignment path.
        for (int i = 0; i < learnedFailures; i++) {
            property.setPropValue(bean, Integer.valueOf(43));
        }
        assertEquals(43, bean.value);
        assertEquals(0, property.failureCountForSetProp);
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void learnedConversionPreservesPrimitiveWideningAndGeneratedWrapperCasts(final boolean asm) {
        final ParserUtil.PropInfo property = property(Value.class, asm);
        final Value bean = new Value();
        learnConversion(property, bean);
        final int learnedFailures = property.failureCountForSetProp;
        property.setPropValue(bean, Short.valueOf((short) 7));
        assertEquals(7, bean.value);
        assertEquals(asm ? learnedFailures : learnedFailures - 1, property.failureCountForSetProp);

        // Generated access must widen Character just as reflection does, even for a digit.
        property.setPropValue(bean, Character.valueOf('A'));
        assertEquals(65, bean.value);
        property.setPropValue(bean, Character.valueOf('7'));
        assertEquals(55, bean.value);
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void rejectedSetterStillRunsOnceAndPropagatesItsOriginalFailure(final boolean asm) {
        final ParserUtil.PropInfo property = property(CheckedValue.class, asm);
        final CheckedValue bean = new CheckedValue();
        learnConversion(property, bean);
        bean.writes = 0;
        assertSame(bean.failure, assertThrows(IllegalArgumentException.class, () -> property.setPropValue(bean, "13")));
        assertEquals(1, bean.writes);
        assertEquals(142, bean.value);

        bean.writes = 0;
        assertSame(bean.failure, assertThrows(IllegalArgumentException.class, () -> property.setPropValue(bean, Integer.valueOf(13))));
        assertEquals(1, bean.writes);
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void setterRejectionSurvivesANarrowerConfiguredTypeAndABridge(final boolean asm) {
        final ParserUtil.PropInfo property = property(CheckedNumber.class, asm);
        final CheckedNumber bean = new CheckedNumber();
        assertSame(Number.class, property.setMethod.getParameterTypes()[0]);
        assertSame(Double.class, property.clazz);

        // An Integer reaches setValue(Number) directly. Converting it to Double would hide the rejection.
        assertSame(bean.failure, assertThrows(ClassCastException.class, () -> property.setPropValue(bean, 42)));
        assertEquals(1, bean.writes);
        assertEquals(0, property.failureCountForSetProp);

        // A String cannot reach that setter until the configured conversion runs.
        property.setPropValue(bean, "21.5");
        assertEquals(2, bean.writes);
        assertEquals(Double.valueOf(21.5), bean.value);

        learnConversion(property, bean);
        final int learnedFailures = property.failureCountForSetProp;
        assertTrue(learnedFailures > 100);
        bean.writes = 0;
        assertSame(bean.failure, assertThrows(ClassCastException.class, () -> property.setPropValue(bean, 42)));
        assertEquals(1, bean.writes);
        assertEquals(learnedFailures, property.failureCountForSetProp);
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void learnedConversionKeepsValuesTheFieldAlreadyAccepts(final boolean asm) {
        final ParserUtil.PropInfo property = property(NumberField.class, asm);
        final NumberField bean = new NumberField();
        final Integer number = 2048;
        property.setPropValue(bean, number);
        assertSame(number, bean.value);

        learnConversion(property, bean);
        assertTrue(property.failureCountForSetProp > 100);
        assertEquals(Double.valueOf(142), bean.value);
        property.setPropValue(bean, number);
        assertSame(number, bean.value);
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void floatToDoublePreservesEachAccessorsConversionAfterWarmup(final boolean asm) {
        assumeTrue(!asm || ASMUtil.isASMAvailable());
        final ParserUtil.BeanInfo metadata = ParserUtil.getBeanInfo(Doubles.class, asm);
        final Doubles bean = new Doubles();
        for (final int failures : new int[] { 0, 101 }) {
            for (final ParserUtil.PropInfo prop : metadata.propInfoList) {
                prop.failureCountForSetProp = failures;
                prop.setPropValue(bean, 0.1f);
            }
            // Reflective primitive writes widen. Generated writes and boxed targets require
            // conversion to Double, preserving the source float's canonical decimal value.
            final double expected = asm ? 0.1d : (double) 0.1f;
            assertEquals(expected, bean.value);
            assertEquals(expected, bean.viaSetter);
            assertEquals(Double.valueOf(0.1d), bean.boxed);
        }
        assertEquals(2, bean.writes);
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void missingGetterRejectsReadsWithoutExposingTheField(final boolean asm) {
        final ParserUtil.PropInfo property = property(MissingGetter.class, asm);
        final MissingGetter bean = new MissingGetter();
        final UnsupportedOperationException failure = assertThrows(UnsupportedOperationException.class, () -> property.getPropValue(bean));
        assertTrue(failure.getMessage().contains("value"));
        assertTrue(failure.getMessage().contains(MissingGetter.class.getSimpleName()));
        assertThrows(UnsupportedOperationException.class, () -> property.setPropValue(bean, "other"));
        assertEquals("hidden", bean.value);
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void omittedBuilderPropertySkipsRawValueSerialization(final boolean asm) {
        assumeTrue(!asm || ASMUtil.isASMAvailable());
        final ParserUtil.BeanInfo metadata = ParserUtil.getBeanInfo(RawBuilderBean.class, asm);
        final ParserUtil.PropInfo property = metadata.getPropInfo("value");
        assertTrue(property.isSkippedOnWrite());
        final Object builder = metadata.createBeanResult();
        property.setPropValue(builder, new AbstractList<String>() {
            @Override
            public String get(final int index) {
                throw new AssertionError("An omitted raw value must not be read");
            }

            @Override
            public int size() {
                return 1;
            }
        });
        metadata.setPropValue(builder, "number", 42);
        final RawBuilderBean bean = metadata.finishBeanResult(builder);
        assertEquals("{}", bean.value);
        assertEquals(42, bean.number);
    }

    @Test
    void configuredJsonConversionsKeepTheirResultsAfterWarmup() {
        final JsonParser parser = ParserFactory.createJsonParser();
        final JsonDeserConfig config = JsonDeserConfig.create().setValueType("value", String.class);
        final ParserUtil.PropInfo property = ParserUtil.getBeanInfo(JsonValue.class).getPropInfo("value");
        for (int i = 0; i < 200; i++) {
            assertEquals(142, parser.deserialize("{\"value\":\"142\"}", config, JsonValue.class).value);
        }
        final int learnedFailures = property.failureCountForSetProp;
        for (int i = 0; i < 1000; i++) {
            assertEquals(142, parser.deserialize("{\"value\":\"142\"}", config, JsonValue.class).value);
            assertEquals(learnedFailures, property.failureCountForSetProp);
        }
    }

    private static ParserUtil.PropInfo property(final Class<?> type, final boolean asm) {
        assumeTrue(!asm || ASMUtil.isASMAvailable());
        final ParserUtil.PropInfo property = ParserUtil.getBeanInfo(type, asm).getPropInfo("value");
        assertEquals(asm, property instanceof ParserUtil.ASMPropInfo);
        return property;
    }

    private static void learnConversion(final ParserUtil.PropInfo property, final Object bean) {
        for (int i = 0; i < 200; i++) {
            property.setPropValue(bean, "142");
        }
    }

    public static class Value {
        public int value;
    }

    public static class JsonValue {
        public int value;
    }

    public interface Setter<T> {
        void setValue(T value);
    }

    public static class NumberField {
        @Type(name = "Double")
        public Number value;
    }

    @AccessFieldByMethod
    public static class CheckedNumber implements Setter<Number> {
        @Type(name = "Double")
        private Number value;
        private int writes;
        private final ClassCastException failure = new ClassCastException("rejected");

        public Number getValue() {
            return value;
        }

        @Override
        public void setValue(final Number value) {
            writes++;
            if (value instanceof Integer) {
                throw failure;
            }
            this.value = value;
        }
    }

    public static class Doubles {
        public double value;
        public Double boxed;
        @AccessFieldByMethod
        private double viaSetter;
        private int writes;

        public double getViaSetter() {
            return viaSetter;
        }

        public void setViaSetter(final double value) {
            writes++;
            viaSetter = value;
        }
    }

    public static class MissingGetter {
        @AccessFieldByMethod
        public String value = "hidden";
        public int mutable;
    }

    public static class RawBuilderBean {
        @JsonXmlField(isJsonRawValue = true)
        private final String value;
        private final int number;

        private RawBuilderBean(final int number) {
            value = "{}";
            this.number = number;
        }

        public String getValue() {
            return value;
        }

        public int getNumber() {
            return number;
        }

        public static Builder builder() {
            return new Builder();
        }

        public static class Builder {
            private int number;

            public Builder setNumber(final int value) {
                number = value;
                return this;
            }

            public RawBuilderBean build() {
                return new RawBuilderBean(number);
            }
        }
    }

    @AccessFieldByMethod
    public static class CheckedValue {
        private int value;
        private int writes;
        private final IllegalArgumentException failure = new IllegalArgumentException("rejected");

        public int getValue() {
            return value;
        }

        public void setValue(final int value) {
            writes++;
            if (value == 13) {
                throw failure;
            }
            this.value = value;
        }
    }
}
