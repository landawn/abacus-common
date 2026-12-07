package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import javax.xml.datatype.DatatypeFactory;
import javax.xml.datatype.XMLGregorianCalendar;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.util.DateTimeFormat;
import com.landawn.abacus.util.N;

/**
 * Regression tests for the 2026-12-06 re-check of an external review of the working copy on r177.
 */
public class Recheck20261206TypeTest extends TestBase {

    /** Issue 5a: a getter returning an intersection-bounded T; every legal T is a Number. */
    public static class BoundedGetterBox {
        private Number value;

        private BoundedGetterBox(final Number value) {
            this.value = value;
        }

        public static BoundedGetterBox of(final Number value) {
            return new BoundedGetterBox(value);
        }

        @SuppressWarnings("unchecked")
        public <T extends Number & Comparable<T>> T getValue() {
            return (T) value;
        }
    }

    public static class GenericBase<T> {
        T held;

        public T getValue() {
            return held;
        }
    }

    /** Issue 5b: getValue() inherited from GenericBase<T>, with T = String. */
    public static class InheritedStringBox extends GenericBase<String> {
        private String value;

        private InheritedStringBox(final String value) {
            this.value = value;
            this.held = value;
        }

        public static InheritedStringBox of(final String value) {
            return new InheritedStringBox(value);
        }
    }

    /** The same shape with T = Integer: the inherited getter must still be rejected for the String field. */
    public static class InheritedMismatchBox extends GenericBase<Integer> {
        private String value;

        private InheritedMismatchBox(final String value) {
            this.value = value;
        }

        public static InheritedMismatchBox of(final String value) {
            return new InheritedMismatchBox(value);
        }
    }

    public static class Outer<X> {
        public class Inner {
        }
    }

    /** Issue 6: the owner type carries type arguments too. */
    public static class OwnerMismatchBox {
        private Outer<String>.Inner value;

        private OwnerMismatchBox(final Outer<String>.Inner value) {
            this.value = value;
        }

        public static OwnerMismatchBox of(final Outer<String>.Inner value) {
            return new OwnerMismatchBox(value);
        }

        public Outer<Integer>.Inner getValue() {
            return null;
        }

        public Outer<String>.Inner sameOwner() {
            return value;
        }
    }

    /** Second re-check of issue 5: a type-variable return erases to its first bound only. */
    public static class ComparableFieldBox {
        private Comparable<?> value;

        private ComparableFieldBox(final Comparable<?> value) {
            this.value = value;
        }

        public static ComparableFieldBox of(final Comparable<?> value) {
            return new ComparableFieldBox(value);
        }

        @SuppressWarnings("unchecked")
        public <T extends Number & Comparable<T>> T getValue() {
            return (T) value;
        }

        @SuppressWarnings("unchecked")
        public <T extends Number> T numberOnly() {
            return (T) value;
        }
    }

    @Test
    public void testTypeVariableReturnCheckedAgainstEveryBound() throws Exception {
        final java.lang.reflect.Field field = ComparableFieldBox.class.getDeclaredField("value");
        assertTrue(ValueTypeResolver.isGetterReturnCompatible(ComparableFieldBox.class, field, ComparableFieldBox.class.getMethod("getValue")));
        // A Number alone is not a Comparable.
        assertFalse(ValueTypeResolver.isGetterReturnCompatible(ComparableFieldBox.class, field, ComparableFieldBox.class.getMethod("numberOnly")));
    }

    /** Third re-check of issue 5: the array form of the type-variable return. */
    public static class ComparableArrayFieldBox {
        private Comparable<?>[] value;

        private ComparableArrayFieldBox(final Comparable<?>[] value) {
            this.value = value;
        }

        public static ComparableArrayFieldBox of(final Comparable<?>[] value) {
            return new ComparableArrayFieldBox(value);
        }

        @SuppressWarnings("unchecked")
        public <T extends Number & Comparable<T>> T[] getValue() {
            return (T[]) value;
        }

        @SuppressWarnings("unchecked")
        public <T extends Number> T[] numberOnly() {
            return (T[]) value;
        }

        public Integer[] boxed() {
            return null;
        }

        public int[] primitive() {
            return null;
        }
    }

    @Test
    public void testTypeVariableArrayReturnComparesComponentsFirst() throws Exception {
        final java.lang.reflect.Field field = ComparableArrayFieldBox.class.getDeclaredField("value");
        assertTrue(ValueTypeResolver.isGetterReturnCompatible(ComparableArrayFieldBox.class, field, ComparableArrayFieldBox.class.getMethod("getValue")));
        assertFalse(ValueTypeResolver.isGetterReturnCompatible(ComparableArrayFieldBox.class, field, ComparableArrayFieldBox.class.getMethod("numberOnly")));
        assertTrue(ValueTypeResolver.isGetterReturnCompatible(ComparableArrayFieldBox.class, field, ComparableArrayFieldBox.class.getMethod("boxed")));
        assertFalse(ValueTypeResolver.isGetterReturnCompatible(ComparableArrayFieldBox.class, field, ComparableArrayFieldBox.class.getMethod("primitive")));
    }

    /** Primitive arrays match only their own class. */
    public static class IntArrayFieldBox {
        private int[] value;

        private IntArrayFieldBox(final int[] value) {
            this.value = value;
        }

        public static IntArrayFieldBox of(final int[] value) {
            return new IntArrayFieldBox(value);
        }

        public int[] getValue() {
            return value;
        }

        public Integer[] boxed() {
            return null;
        }

        public long[] wider() {
            return null;
        }
    }

    @Test
    public void testPrimitiveArrayReturnMatchesOnlyItsOwnClass() throws Exception {
        final java.lang.reflect.Field field = IntArrayFieldBox.class.getDeclaredField("value");
        assertTrue(ValueTypeResolver.isGetterReturnCompatible(IntArrayFieldBox.class, field, IntArrayFieldBox.class.getMethod("getValue")));
        assertFalse(ValueTypeResolver.isGetterReturnCompatible(IntArrayFieldBox.class, field, IntArrayFieldBox.class.getMethod("boxed")));
        assertFalse(ValueTypeResolver.isGetterReturnCompatible(IntArrayFieldBox.class, field, IntArrayFieldBox.class.getMethod("wider")));
    }

    /** Owner decision 2026-12-06: a raw getter for a parameterized field keeps its scalar codec, as in r177. */
    @SuppressWarnings("rawtypes")
    public static class RawGetterBox {
        private List<String> value;

        private RawGetterBox(final List<String> value) {
            this.value = value;
        }

        public static RawGetterBox of(final List<String> value) {
            return new RawGetterBox(value);
        }

        public List getValue() {
            return value;
        }
    }

    @Test
    public void testRawGetterStaysAccepted() throws Exception {
        assertTrue(ValueTypeResolver.isGetterReturnCompatible(RawGetterBox.class, RawGetterBox.class.getDeclaredField("value"),
                RawGetterBox.class.getMethod("getValue")));
    }

    @Test
    public void testIntersectionBoundGetterKeepsScalarCodec() throws Exception {
        assertTrue(ValueTypeResolver.isGetterReturnCompatible(BoundedGetterBox.class, BoundedGetterBox.class.getDeclaredField("value"),
                BoundedGetterBox.class.getMethod("getValue")));

        assertNotNull(SingleValueType.getCreatorAndValueExtractor(BoundedGetterBox.class)._1);
        final Type<BoundedGetterBox> type = TypeFactory.getType(BoundedGetterBox.class);
        assertTrue(type instanceof SingleValueType);
    }

    @Test
    public void testInheritedGenericGetterResolvedBeforeErasedCheck() throws Exception {
        assertTrue(ValueTypeResolver.isGetterReturnCompatible(InheritedStringBox.class, InheritedStringBox.class.getDeclaredField("value"),
                InheritedStringBox.class.getMethod("getValue")));
        assertFalse(ValueTypeResolver.isGetterReturnCompatible(InheritedMismatchBox.class, InheritedMismatchBox.class.getDeclaredField("value"),
                InheritedMismatchBox.class.getMethod("getValue")));

        final Type<InheritedStringBox> type = TypeFactory.getType(InheritedStringBox.class);
        assertTrue(type instanceof SingleValueType);
        assertEquals("abc", type.stringOf(InheritedStringBox.of("abc")));
        assertEquals("xyz", type.valueOf("xyz").getValue());
    }

    @Test
    public void testParameterizedOwnerIsCompared() throws Exception {
        assertFalse(ValueTypeResolver.isGetterReturnCompatible(OwnerMismatchBox.class, OwnerMismatchBox.class.getDeclaredField("value"),
                OwnerMismatchBox.class.getMethod("getValue")));
        assertTrue(ValueTypeResolver.isGetterReturnCompatible(OwnerMismatchBox.class, OwnerMismatchBox.class.getDeclaredField("value"),
                OwnerMismatchBox.class.getMethod("sameOwner")));
    }

    private static String quotedKey(final String json) {
        final int start = json.indexOf('"');
        final int end = json.indexOf("\":", start + 1);
        assertTrue(start >= 0 && end > start, json);
        return json.substring(start, end + 1);
    }

    /** Issue 7: an XMLGregorianCalendar key is written the same way in a Map and in a Map.Entry. */
    @Test
    public void testXmlGregorianCalendarKeyAgreesBetweenMapAndEntry() throws Exception {
        final XMLGregorianCalendar key = DatatypeFactory.newInstance().newXMLGregorianCalendar("2024-01-02T05:04:05.123+02:00");
        final Map<XMLGregorianCalendar, Integer> map = N.asMap(key, 1);
        final Map.Entry<XMLGregorianCalendar, Integer> entry = map.entrySet().iterator().next();

        for (final DateTimeFormat format : new DateTimeFormat[] { DateTimeFormat.ISO_8601_DATE_TIME, DateTimeFormat.ISO_8601_TIMESTAMP }) {
            final JsonSerConfig config = JsonSerConfig.create().setDateTimeFormat(format);
            // Nested: a top-level Map.Entry is written as raw text without the configuration, by design.
            final String mapJson = N.toJson(List.of(map), config);
            final String entryJson = N.toJson(List.of(entry), config);
            // Only the quoted key is compared (the map writer puts a space after the colon, the entry writer does not);
            // it ends at the first quote followed by a colon, not at the first colon, which is inside the timestamp.
            assertEquals(quotedKey(mapJson), quotedKey(entryJson), format.name());
            assertFalse(entryJson.contains("05:04:05.123+02:00"), entryJson);
        }
    }
}
