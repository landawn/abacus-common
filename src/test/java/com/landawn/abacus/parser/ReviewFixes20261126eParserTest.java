package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.annotation.AccessFieldByMethod;
import com.landawn.abacus.exception.ParsingException;

// Review fixes 2026-11-26 (e):
// - B15a: an array slot Map<String, Object[]>[] whose type attribute names TreeMap<String, Long[]>[] reads its compact
//   text as TreeMap items with Long[] values again (r151: ParsingException "Can't parse: 1"; r148: as now).
// - B15b: with readNullToEmpty, a null EnumMap value nested in a map no longer takes the enclosing map's key type
//   (TimeUnit); its open key is resolved like a non-null value in the same slot.
// - B15c: ParserUtil.BeanInfo.setPropValue rethrows the original failure when a deferred set-reinsertion throws the
//   same Throwable instance (r151: IllegalArgumentException "Self-suppression not permitted").
public class ReviewFixes20261126eParserTest extends TestBase {

    // ---- B15a ----

    public static class MapArrayBean {
        private Map<String, Object[]>[] f;

        public Map<String, Object[]>[] getF() {
            return f;
        }

        public void setF(final Map<String, Object[]>[] f) {
            this.f = f;
        }
    }

    private static List<AbstractXmlParser> compactTextParsers() {
        final List<AbstractXmlParser> parsers = new ArrayList<>();
        for (final XmlParserType pt : XmlParserType.values()) {
            parsers.add(new AbacusXmlParserImpl(pt));
        }
        parsers.add(new XmlParserImpl(XmlParserType.StAX));
        return parsers;
    }

    private static final String MAP_ARRAY_XML = "<bean><f type=\"TreeMap&lt;String, Long[]&gt;[]\">[{\"a\": [1, 2]}]</f></bean>";

    @Test
    public void testMetadataRefinedMapArrayItemsReadFromCompactText() {
        for (final AbstractXmlParser p : compactTextParsers()) {
            final String name = p.getClass().getSimpleName();
            final MapArrayBean bean = p.deserialize(MAP_ARRAY_XML, XmlDeserConfig.create(), MapArrayBean.class);
            assertEquals(1, bean.getF().length, name);
            final Map<String, Object[]> item = bean.getF()[0];
            assertInstanceOf(TreeMap.class, item, name);
            final Object[] value = item.get("a");
            assertEquals(Long[].class, value.getClass(), name);
            assertArrayEquals(new Long[] { 1L, 2L }, value, name);
        }
    }

    @Test
    public void testConfiguredComponentStillTypesNestedOpenElementsOfMapArray() {
        // Unchanged: a configured element type types the open values inside the items (an Object[] of Long).
        for (final AbstractXmlParser p : compactTextParsers()) {
            final String name = p.getClass().getSimpleName();
            final MapArrayBean bean = p.deserialize(MAP_ARRAY_XML, XmlDeserConfig.create().setElementType(Long.class), MapArrayBean.class);
            assertEquals(1, bean.getF().length, name);
            final Object[] value = bean.getF()[0].get("a");
            assertEquals(Object[].class, value.getClass(), name);
            assertArrayEquals(new Object[] { 1L, 2L }, value, name);
        }
    }

    // ---- B15b ----

    public static class NestedEnumMapBean {
        public Map<TimeUnit, EnumMap<?, Integer>> m;
    }

    public static class DeclaredNestedEnumMapBean {
        public Map<TimeUnit, EnumMap<DayOfWeek, Integer>> m;
    }

    @Test
    public void testNullNestedEnumMapDoesNotTakeEnclosingMapKeyType() {
        final JsonParser p = ParserFactory.createJsonParser();
        for (final boolean userKeyType : new boolean[] { false, true }) {
            final JsonDeserConfig cfg = JsonDeserConfig.create().setReadNullToEmpty(true);
            if (userKeyType) {
                cfg.setMapKeyType(DayOfWeek.class);
            }
            final ParsingException nonNull = assertThrows(ParsingException.class,
                    () -> p.deserialize("{\"m\": {\"SECONDS\": {\"MONDAY\": 1}}}", cfg, NestedEnumMapBean.class));
            assertTrue(nonNull.getMessage().contains("EnumMap requires an enum key type"), nonNull.getMessage());
            // r151 built an EnumMap keyed by the enclosing map's TimeUnit for the null value.
            final ParsingException nullValue = assertThrows(ParsingException.class,
                    () -> p.deserialize("{\"m\": {\"SECONDS\": null}}", cfg, NestedEnumMapBean.class));
            assertEquals(nonNull.getMessage(), nullValue.getMessage());
        }
    }

    @Test
    public void testNullNestedEnumMapWithDeclaredKeyTypeIsEmpty() {
        final JsonParser p = ParserFactory.createJsonParser();
        final DeclaredNestedEnumMapBean bean = p.deserialize("{\"m\": {\"SECONDS\": null}}", JsonDeserConfig.create().setReadNullToEmpty(true),
                DeclaredNestedEnumMapBean.class);
        @SuppressWarnings({ "rawtypes", "unchecked" })
        final EnumMap<DayOfWeek, Integer> value = (EnumMap) bean.m.get(TimeUnit.SECONDS);
        assertTrue(value.isEmpty());
        value.put(DayOfWeek.MONDAY, 1);
        assertEquals(1, value.get(DayOfWeek.MONDAY));
    }

    // ---- B15c ----

    static final RuntimeException CACHED_FAILURE = new IllegalStateException("cached validation failure");

    @AccessFieldByMethod
    public static class Inner {
        private String name;

        public Inner() {
        }

        public Inner(final String name) {
            this.name = name;
        }

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
            if ("boom".equals(name)) {
                throw CACHED_FAILURE;
            }
        }
    }

    public static class Outer {
        private java.util.Set<Inner> items;

        public java.util.Set<Inner> getItems() {
            return items;
        }

        public void setItems(final java.util.Set<Inner> items) {
            this.items = items;
        }
    }

    @Test
    public void testSameCachedFailureFromDeferredReinsertIsRethrown() {
        final ConcurrentSkipListSet<Inner> set = new ConcurrentSkipListSet<>((a, b) -> {
            if ("boom".equals(a.name) || "boom".equals(b.name)) {
                throw CACHED_FAILURE;
            }
            return a.name.compareTo(b.name);
        });
        set.add(new Inner("a"));
        set.add(new Inner("b"));
        final Outer outer = new Outer();
        outer.setItems(set);
        final Throwable thrown = assertThrows(Throwable.class, () -> ParserUtil.getBeanInfo(Outer.class).setPropValue(outer, "items.name", "boom"));
        assertSame(CACHED_FAILURE, thrown);
    }
}
