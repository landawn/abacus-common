package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.sql.NClob;
import java.time.DayOfWeek;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

import javax.sql.rowset.serial.SerialClob;
import javax.xml.datatype.DatatypeFactory;
import javax.xml.datatype.XMLGregorianCalendar;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.annotation.JsonXmlCreator;
import com.landawn.abacus.annotation.JsonXmlValue;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.DateTimeFormat;
import com.landawn.abacus.util.Objectory;

/**
 * Review 2026-11-26 (B16a-B16f, I3a, I3b): value-type resolution of handler arrays, primitive vs boxed arrays, local
 * class constructors, Number creator cycles, XMLGregorianCalendar quoting, char conversion of wide custom Numbers,
 * anonymous InputStream/NClob names and sql Date/Time/Timestamp from a Calendar.
 */
@SuppressWarnings({ "rawtypes", "unchecked", "serial" })
public class ReviewFixes20261126eTypeTest extends TestBase {

    // ---------------------------------------------------------------- B16a

    public static class LBox<T> {
        private final List<T[]> v;

        private LBox(final List<T[]> v) {
            this.v = v;
        }

        @JsonXmlCreator
        public static <T> LBox<T> of(final List<T[]> v) {
            return new LBox<>(v);
        }

        @JsonXmlValue
        public List<T[]> value() {
            return v;
        }
    }

    static class ListArrBox<T> {
        List<T[]> value;
        Map<String, T[]> map;
    }

    @Test
    public void testB16a_listOfHandlerArrayKeepsHandler() throws Exception {
        final Type<?> type = TypeFactory.getType(LBox.class.getName() + "<Password(MD5)>");
        final Type<Object> valueType = ((SingleValueType<?>) type).jsonValueType;

        assertInstanceOf(CollectionType.class, valueType);
        final Type<?> arrayType = valueType.elementType();
        assertInstanceOf(ObjectArrayType.class, arrayType);
        final PasswordType passwordType = assertInstanceOf(PasswordType.class, arrayType.elementType());
        assertEquals("MD5", passwordType.algorithm());

        final LBox<String> box = (LBox<String>) type.valueOf("[[\"a\", \"b\"]]");
        assertEquals(1, box.value().size());
        assertArrayEquals(new Object[] { "a", "b" }, box.value().get(0));
    }

    @Test
    public void testB16a_enumOrdinalArrayInsideList() throws Exception {
        final ValueTypeResolver resolver = new ValueTypeResolver(ListArrBox.class, List.of(TypeFactory.getType("java.time.DayOfWeek(ORDINAL)")));
        final Type<Object> valueType = resolver.valueType(ListArrBox.class.getDeclaredField("value").getGenericType());

        assertEquals("List<java.time.DayOfWeek(ORDINAL)[]>", valueType.name());
        final List<Object[]> list = (List<Object[]>) valueType.valueOf("[[1, 2]]");
        assertArrayEquals(new Object[] { DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY }, list.get(0));

        // no type-name syntax and no structural form for a map: the array reads as its Java type instead of failing
        final Type<Object> mapType = resolver.valueType(ListArrBox.class.getDeclaredField("map").getGenericType());
        assertEquals("java.time.DayOfWeek[]", mapType.parameterTypes().get(1).name());
        assertInstanceOf(EnumType.class, mapType.parameterTypes().get(1).elementType());
    }

    // ---------------------------------------------------------------- B16b

    public static class IntsBox {
        private final int[] v;

        private IntsBox(final int[] v) {
            this.v = v;
        }

        @JsonXmlCreator
        public static IntsBox of(final Integer[] v) {
            final int[] a = new int[v.length];
            for (int i = 0; i < a.length; i++) {
                a[i] = v[i];
            }
            return new IntsBox(a);
        }

        @JsonXmlValue
        public int[] value() {
            return v;
        }
    }

    public static class ArrBound<T extends List<? extends Object[]>> {
        private final T v;

        private ArrBound(final T v) {
            this.v = v;
        }

        @JsonXmlCreator
        public static <T extends List<? extends Object[]>> ArrBound<T> of(final T v) {
            return new ArrBound<>(v);
        }

        @JsonXmlValue
        public T value() {
            return v;
        }
    }

    @Test
    public void testB16b_primitiveArrayValueRejectsBoxedArrayCreator() {
        final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> TypeFactory.getType(IntsBox.class));
        assertTrue(e.getMessage().contains("incompatible"), e.getMessage());
    }

    @Test
    public void testB16b_primitiveArrayViolatesObjectArrayBound() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> TypeFactory.getType(ArrBound.class.getName() + "<List<int[]>>"));

        final ValueTypeResolver resolver = new ValueTypeResolver(ArrBound.class, List.of(TypeFactory.getType("List<int[]>")));
        final Method of = ArrBound.class.getMethod("of", List.class);
        assertThrows(IllegalArgumentException.class,
                () -> resolver.checkCreator(ArrBound.class.getDeclaredField("v").getGenericType(), of.getGenericParameterTypes()[0], of));

        // reference arrays still satisfy the bound
        final Type<?> ok = TypeFactory.getType(ArrBound.class.getName() + "<List<String[]>>");
        assertNotNull(ok);
    }

    // ---------------------------------------------------------------- B16c

    static Class<?> capturingLocal() {
        final String prefix = String.valueOf(System.nanoTime() > 0 ? "P" : "Q"); // not a constant: really captured

        class Local {
            private String v;

            public Local() {
                if (prefix == null) {
                    throw new IllegalStateException();
                }
            }

            public String value() {
                return v;
            }
        }

        return Local.class;
    }

    static Class<?> capturingLocalNumber() {
        final String prefix = String.valueOf(System.nanoTime() > 0 ? "P" : "Q");

        class LocalNumber extends Number {
            private final String captured;
            private int raw;

            public LocalNumber() {
                captured = prefix;
            }

            @Override
            public int intValue() {
                return raw;
            }

            @Override
            public long longValue() {
                return raw;
            }

            @Override
            public float floatValue() {
                return raw;
            }

            @Override
            public double doubleValue() {
                return raw;
            }

            @Override
            public String toString() {
                return captured;
            }
        }

        return LocalNumber.class;
    }

    // The variable is also read outside the constructor, so every compiler keeps it in a synthetic val$ field.
    static Class<?> capturingLocalWithField() {
        final String prefix = String.valueOf(System.nanoTime() > 0 ? "P" : "Q");

        class LocalWithField {
            private String v;

            public LocalWithField() {
            }

            public String value() {
                return prefix + v;
            }
        }

        return LocalWithField.class;
    }

    /**
     * Whether the class file records that the constructor's parameter is a captured variable: javac keeps every captured
     * variable in a synthetic {@code val$} field, and a compiler run with {@code -parameters} marks the parameter
     * synthetic. ECJ without {@code -parameters} (this project's Eclipse setting) records neither for a variable used
     * only by a constructor, and {@link SingleValueType} documents that such a parameter cannot be told apart from a
     * declared one.
     */
    private static boolean compilerRecordsCapture(final Class<?> cls) {
        for (final Field field : cls.getDeclaredFields()) {
            if (field.isSynthetic()) {
                return true;
            }
        }

        for (final Constructor<?> constructor : cls.getDeclaredConstructors()) {
            for (final Parameter parameter : constructor.getParameters()) {
                if (parameter.isSynthetic() || parameter.isImplicit()) {
                    return true;
                }
            }
        }

        return false;
    }

    static Class<?> nonCapturingLocal() {
        class Plain {
            private String v;

            public Plain(final String v) {
                this.v = v;
            }

            public String value() {
                return v;
            }
        }

        return Plain.class;
    }

    @Test
    public void testB16c_capturingLocalClassConstructorIsNoCreator() {
        final Class<?> cls = capturingLocal();
        assumeTrue(compilerRecordsCapture(cls), "constructor-only capture is not recorded by this compiler");
        assertNull(SingleValueType.getCreatorAndValueExtractor(cls)._2);

        final Object value = TypeFactory.getType(cls).valueOf("abc");
        assertFalse(cls.isInstance(value), String.valueOf(value));
    }

    @Test
    public void testB16c_capturingLocalNumberConstructorIsNoCreator() {
        final Class<?> cls = capturingLocalNumber();
        assumeTrue(compilerRecordsCapture(cls), "constructor-only capture is not recorded by this compiler");
        final Type<?> type = TypeFactory.getType(cls);
        assertInstanceOf(NumberType.class, type);
        // r151: the (String val$prefix) constructor built a number whose captured variable was the text "5"
        assertThrows(UnsupportedOperationException.class, () -> type.valueOf("5"));
    }

    // Detected with any compiler: the captured variable lives in a synthetic field.
    @Test
    public void testB16c_capturingLocalClassWithFieldIsNoCreator() {
        final Class<?> cls = capturingLocalWithField();
        assertTrue(compilerRecordsCapture(cls));
        assertNull(SingleValueType.getCreatorAndValueExtractor(cls)._2);

        final Object value = TypeFactory.getType(cls).valueOf("abc");
        assertFalse(cls.isInstance(value), String.valueOf(value));
    }

    @Test
    public void testB16c_nonCapturingStaticLocalClassKeepsConstructor() throws Exception {
        final Class<?> cls = nonCapturingLocal();

        final Object value = TypeFactory.getType(cls).valueOf("abc");
        assertTrue(cls.isInstance(value));
        assertEquals("abc", cls.getMethod("value").invoke(value));
    }

    // ---------------------------------------------------------------- B16d

    public static class A1 extends Number {
        private final B1 value;
        private final int raw;

        public A1(final B1 b) {
            value = b;
            raw = b.intValue();
        }

        public A1(final int i) {
            value = null;
            raw = i;
        }

        @Override
        public int intValue() {
            return raw;
        }

        @Override
        public long longValue() {
            return raw;
        }

        @Override
        public float floatValue() {
            return raw;
        }

        @Override
        public double doubleValue() {
            return raw;
        }
    }

    public static class B1 extends Number {
        private final A1 value;
        private final int raw;

        public B1(final A1 a) {
            value = a;
            raw = a.intValue();
        }

        public B1(final int i) {
            value = null;
            raw = i;
        }

        @Override
        public int intValue() {
            return raw;
        }

        @Override
        public long longValue() {
            return raw;
        }

        @Override
        public float floatValue() {
            return raw;
        }

        @Override
        public double doubleValue() {
            return raw;
        }
    }

    // C2 has an (int) constructor; D2 is constructible only from C2.
    public static class C2 extends Number {
        private final D2 value;
        private final int raw;

        public C2(final D2 d) {
            value = d;
            raw = d.intValue();
        }

        public C2(final int i) {
            value = null;
            raw = i;
        }

        @Override
        public int intValue() {
            return raw;
        }

        @Override
        public long longValue() {
            return raw;
        }

        @Override
        public float floatValue() {
            return raw;
        }

        @Override
        public double doubleValue() {
            return raw;
        }
    }

    public static class D2 extends Number {
        private final C2 value;

        public D2(final C2 c) {
            value = c;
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

    // E3 and F3 are constructible only from each other: no value can be created.
    public static class E3 extends Number {
        private final F3 value;

        public E3(final F3 f) {
            value = f;
        }

        @Override
        public int intValue() {
            return 0;
        }

        @Override
        public long longValue() {
            return 0;
        }

        @Override
        public float floatValue() {
            return 0;
        }

        @Override
        public double doubleValue() {
            return 0;
        }
    }

    public static class F3 extends Number {
        private final E3 value;

        public F3(final E3 e) {
            value = e;
        }

        @Override
        public int intValue() {
            return 0;
        }

        @Override
        public long longValue() {
            return 0;
        }

        @Override
        public float floatValue() {
            return 0;
        }

        @Override
        public double doubleValue() {
            return 0;
        }
    }

    @Test
    public void testB16d_numberCycleFallsBackToIntConstructors() {
        // the first resolution of A1 resolves B1 inside the cycle; neither cached handler may be poisoned
        assertEquals(5, ((Number) Type.of(A1.class).valueOf("5")).intValue());
        assertEquals(6, ((Number) Type.of(B1.class).valueOf("6")).intValue());
    }

    @Test
    public void testB16d_cycleMemberWithoutFallbackIsNotPoisoned() {
        // C2 resolves D2 inside the cycle; D2 has no other constructor and must use C2 once C2 is complete
        final C2 c = (C2) Type.of(C2.class).valueOf("7");
        assertEquals(7, c.intValue());
        final D2 d = (D2) Type.of(D2.class).valueOf("8");
        assertEquals(8, d.intValue());
    }

    @Test
    public void testB16d_unconstructibleCycleStillUnsupported() {
        assertThrows(UnsupportedOperationException.class, () -> Type.of(E3.class).valueOf("1"));
        assertThrows(UnsupportedOperationException.class, () -> Type.of(F3.class).valueOf("1"));
    }

    // ---------------------------------------------------------------- B16e

    @Test
    public void testB16e_xmlGregorianCalendarFailureLeavesNoDanglingQuote() throws Exception {
        final XMLGregorianCalendar big = DatatypeFactory.newInstance().newXMLGregorianCalendar("10000-01-02T03:04:05Z");
        final XMLGregorianCalendar hourOnly = DatatypeFactory.newInstance().newXMLGregorianCalendar();
        hourOnly.setYear(2020);
        hourOnly.setHour(3);
        final Type<XMLGregorianCalendar> type = Type.of(XMLGregorianCalendar.class);

        final Object[][] cases = { { big, DateTimeFormat.ISO_8601_DATE_TIME, IllegalArgumentException.class },
                { big, DateTimeFormat.ISO_8601_TIMESTAMP, IllegalArgumentException.class }, { hourOnly, null, IllegalStateException.class } };

        for (final Object[] c : cases) {
            final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();

            try {
                writer.write("[");
                final JsonSerConfig config = JsonSerConfig.create().setDateTimeFormat((DateTimeFormat) c[1]);
                assertThrows((Class<Throwable>) c[2], () -> type.serializeTo(writer, (XMLGregorianCalendar) c[0], config));
                assertEquals("[", writer.toString());
            } finally {
                Objectory.recycle(writer);
            }
        }

        // a valid value is still quoted
        final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();

        try {
            type.serializeTo(writer, DatatypeFactory.newInstance().newXMLGregorianCalendar("2020-01-02T03:04:05Z"),
                    JsonSerConfig.create().setDateTimeFormat(DateTimeFormat.ISO_8601_DATE_TIME));
            assertEquals("\"2020-01-02T03:04:05Z\"", writer.toString());
        } finally {
            Objectory.recycle(writer);
        }
    }

    // ---------------------------------------------------------------- B16f

    static final class Wide extends Number {
        final long v;

        Wide(final long v) {
            this.v = v;
        }

        @Override
        public int intValue() {
            return (int) v;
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
    public void testB16f_wideCustomNumberNearLongMaxIsOutOfCharRange() {
        final Type<Character> type = Type.of(char.class);

        for (final long v : new long[] { Long.MAX_VALUE - 511, Long.MAX_VALUE - 1, Long.MAX_VALUE, Long.MIN_VALUE }) {
            final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> type.valueOf(new Wide(v)));
            assertSame(IllegalArgumentException.class, e.getClass(), e.toString());
            assertEquals("Integer value out of char range: " + v, e.getMessage());
        }

        assertEquals('A', type.valueOf(new Wide(65)));
        // a floating value of exactly 2^63 is still outside the long range
        assertSame(NumberFormatException.class, assertThrows(IllegalArgumentException.class, () -> type.valueOf(0x1p63)).getClass());
    }

    // ---------------------------------------------------------------- I3a

    public abstract static class NClobBase extends SerialClob implements NClob {
        public NClobBase(final char[] ch) throws Exception {
            super(ch);
        }
    }

    @Test
    public void testI3a_anonymousInputStreamAndNClobNames() throws Exception {
        final Class<?> streamClass = new InputStream() {
            @Override
            public int read() {
                return -1;
            }
        }.getClass();
        final Class<?> nclobClass = new NClobBase(new char[1]) {
        }.getClass();

        assertEquals(streamClass.getName(), TypeFactory.getType(streamClass).name());
        assertEquals(nclobClass.getName(), TypeFactory.getType(nclobClass).name());
        assertEquals("ByteArrayInputStream", TypeFactory.getType(java.io.ByteArrayInputStream.class).name());
    }

    // ---------------------------------------------------------------- I3b

    @Test
    public void testI3b_sqlDateTypesFromCalendarOutsideIsoYears() {
        for (final int year : new int[] { 10000, -5, 2024 }) {
            final GregorianCalendar cal = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
            cal.clear();

            if (year > 0) {
                cal.set(year, Calendar.MARCH, 4, 5, 6, 7);
            } else {
                cal.set(Calendar.ERA, GregorianCalendar.BC);
                cal.set(-year, Calendar.MARCH, 4, 5, 6, 7);
            }

            cal.set(Calendar.MILLISECOND, 123);

            for (final Class<?> c : new Class<?>[] { java.sql.Date.class, java.sql.Time.class, java.sql.Timestamp.class }) {
                final Object value = Type.of(c).valueOf((Object) cal);
                assertInstanceOf(c, value);
                assertEquals(cal.getTimeInMillis(), ((java.util.Date) value).getTime(), year + " " + c.getName());
            }
        }
    }
}
