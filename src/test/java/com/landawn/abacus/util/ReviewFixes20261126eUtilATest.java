package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.concurrent.LinkedBlockingQueue;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Regression tests for the 2026-11-26 external-review fixes in Strings, Beans, Maps, Dates and CsvUtil
 * (items B9, B10, I5b, B11, B17b, B17d).
 */
public class ReviewFixes20261126eUtilATest extends TestBase {

    /** toString() returns null. */
    static final class NullToString {
        @Override
        public String toString() {
            return null;
        }
    }

    public static class ConstantNamedBean {
        public static final String URL = "url";
        private String url;

        public String getURL() {
            return url;
        }

        public void setURL(final String u) {
            url = u;
        }
    }

    public record InnerRecord(String name) {
    }

    public static class OuterWithRecord {
        private InnerRecord inner;
        private String other;

        public InnerRecord getInner() {
            return inner;
        }

        public void setInner(final InnerRecord i) {
            inner = i;
        }

        public String getOther() {
            return other;
        }

        public void setOther(final String o) {
            other = o;
        }
    }

    // ---- B9

    @Test
    public void testB9_joinTrimRendersNullToStringAsNull() {
        final Object[] a = { new NullToString(), " x " };

        assertEquals("null,x", Strings.join(a, 0, 2, ",", true));
        assertEquals("null", Strings.join(new Object[] { new NullToString() }, 0, 1, ",", true));
        assertEquals("[null,x]", Strings.join(a, ",", "[", "]", true));
        assertEquals("null,x", Strings.join(Arrays.asList(a), 0, 2, ",", true));
        assertEquals("null,x", Strings.join(Arrays.asList(a).iterator(), ",", "", "", true));
        // the non-trim form already rendered "null"
        assertEquals("null, x ", Strings.join(a, 0, 2, ",", false));
    }

    @Test
    public void testB9_joinEntriesTrimRendersNullToStringAsNull() {
        final Map<Object, Object> m = new LinkedHashMap<>();
        m.put(new NullToString(), " v ");
        m.put(" k ", new NullToString());

        assertEquals("null=v,k=null", Strings.joinEntries(m, 0, 2, ",", true));
        assertEquals("null= v , k =null", Strings.joinEntries(m, 0, 2, ",", false));

        final List<Object> items = Arrays.asList(new NullToString(), " y ");
        assertEquals("null:y;y:null", Strings.joinEntries(items, ";", ":", "", "", true, e -> e, e -> e instanceof String ? new NullToString() : " y "));
        assertEquals("null:null", Strings.joinEntries(Collections.singletonList(new NullToString()), ";", ":", "", "", true, e -> e, e -> e));
    }

    // ---- B10

    @Test
    public void testB10_getPropNameByMethodIgnoresStaticConstant() throws Exception {
        assertEquals("url", Beans.getPropNameByMethod(ConstantNamedBean.class.getMethod("getURL")));
        assertEquals("url", Beans.getPropNameByMethod(ConstantNamedBean.class.getMethod("setURL", String.class)));
    }

    // ---- I5b

    @SuppressWarnings("deprecation")
    @Test
    public void testI5b_nestedImmutableBeanWritesThrowSameUoe() {
        final Map<String, Object> m = new HashMap<>();
        m.put("inner.name", "x");

        final String expected = assertThrows(UnsupportedOperationException.class, () -> Beans.mapToBean(m, Arrays.asList("inner.name"), OuterWithRecord.class))
                .getMessage();
        assertTrue(expected.startsWith("Cannot set nested property 'inner.name' on immutable bean"), expected);

        assertEquals(expected,
                assertThrows(UnsupportedOperationException.class, () -> Beans.setPropValue(new OuterWithRecord(), "inner.name", "x")).getMessage());
        assertEquals(expected,
                assertThrows(UnsupportedOperationException.class, () -> Beans.setPropValue(new OuterWithRecord(), "inner.name", "x", true)).getMessage());
        assertEquals(expected, assertThrows(UnsupportedOperationException.class, () -> Beans.mapToBean(m, OuterWithRecord.class)).getMessage());
        assertEquals(expected, assertThrows(UnsupportedOperationException.class, () -> Beans.mapToBean(m, false, OuterWithRecord.class)).getMessage());
        assertEquals(expected,
                assertThrows(UnsupportedOperationException.class, () -> Beans.mapsToBeans(Arrays.asList(m), OuterWithRecord.class)).getMessage());
        assertEquals(expected, assertThrows(UnsupportedOperationException.class, () -> Beans.clearProps(new OuterWithRecord(), "inner.name")).getMessage());
    }

    @SuppressWarnings("deprecation")
    @Test
    public void testI5b_tolerantModesStillIgnoreUnknownDottedNames() {
        final Map<String, Object> m = new HashMap<>();
        m.put("bogus.name", "x");
        m.put("other", "o");

        assertEquals("o", Beans.mapToBean(m, OuterWithRecord.class).getOther());
        assertEquals(false, Beans.setPropValue(new OuterWithRecord(), "bogus.name", "x", true));
        assertThrows(IllegalArgumentException.class, () -> Beans.setPropValue(new OuterWithRecord(), "bogus.name", "x", false));
    }

    // ---- B11

    @Test
    public void testB11_filteredBiMapKeepsSupplierMapKinds() {
        final BiMap<String, Integer> bm = new BiMap<>(() -> Collections.synchronizedMap(new TreeMap<>(String.CASE_INSENSITIVE_ORDER)), HashMap::new);
        bm.put("a", 1);
        bm.put("B", 2);

        final Map<String, Integer> r = Maps.filter(bm, (k, v) -> true);
        assertTrue(r instanceof BiMap, r.getClass().getName());

        final BiMap<String, Integer> rb = (BiMap<String, Integer>) r;
        // the result's own key map is case-insensitive like its suppliers, so put("A", ..) replaces "a"
        rb.put("A", 3);
        assertEquals(2, rb.size());
        assertEquals(3, rb.get("a"));

        final BiMap<String, Integer> copy = rb.copy();
        assertEquals(rb.size(), copy.size());
        assertEquals(rb, copy);

        rb.replaceAll((k, v) -> v + 10);
        assertEquals(13, rb.get("A"));
        assertEquals(12, rb.get("b"));
    }

    // ---- B17b

    @Test
    public void testB17b_twoDoubledQuotesKeepZone() {
        final TimeZone fallback = TimeZone.getTimeZone("UTC");
        final Calendar control = Dates.parseToCalendar("2024-01-02'10 PST", "yyyy-MM-dd''HH z", fallback);
        final Calendar c = Dates.parseToCalendar("2024-01-02''10 PST", "yyyy-MM-dd''''HH z", fallback);

        assertNotEquals("UTC", control.getTimeZone().getID());
        assertEquals(control.getTimeZone().getID(), c.getTimeZone().getID());
        assertEquals(control.getTimeInMillis(), c.getTimeInMillis());
        assertEquals(10, c.get(Calendar.HOUR_OF_DAY));
    }

    // ---- B17d

    @SuppressWarnings({ "rawtypes", "unchecked" })
    @Test
    public void testB17d_emptySelectionIntoCapacityCheckedQueues() {
        for (final Class<?> cls : new Class<?>[] { PriorityQueue.class, LinkedBlockingQueue.class, ArrayList.class }) {
            final List<Collection<?>> rows = CsvUtil.stream(new StringReader("a,b\n1,2\n3,4\n"), Collections.<String> emptyList(), (Class) cls, true).toList();

            assertEquals(2, rows.size(), cls.getName());

            for (final Collection<?> row : rows) {
                assertTrue(cls.isInstance(row), cls.getName());
                assertTrue(row.isEmpty(), cls.getName());
            }
        }
    }
}
