package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.AbstractMap.SimpleEntry;
import java.util.AbstractMap.SimpleImmutableEntry;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.ListMultimap;
import com.landawn.abacus.util.Multimap;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.SetMultimap;
import com.landawn.abacus.util.Sheet;

@Tag("unit")
public class JsonTypeWave2CFixTest extends TestBase {

    public interface Badge {
        String label();
    }

    public static final class SimpleBadge implements Badge {
        private final String label;

        public SimpleBadge(final String label) {
            this.label = label;
        }

        @Override
        public String label() {
            return label;
        }

        @Override
        public boolean equals(final Object o) {
            return o instanceof SimpleBadge other && Objects.equals(label, other.label);
        }

        @Override
        public int hashCode() {
            return Objects.hashCode(label);
        }
    }

    // ==================== #11 & #208: JSONType.stringOf named List/Object[], wildcard, Multimap subclass & non-container targets ====================

    @Test
    public void testJsonTypeStringOfNamedListAndObjectArrayAndWildcardContainers() {
        final byte[] b1 = { 1, 2 };
        final byte[] b2 = { 3, 4 };

        // Named List<Base64Encoded> and wildcard ? extends List<Base64Encoded>
        for (final String expr : List.of("JSON<List<Base64Encoded>>", "JSON<? extends List<Base64Encoded>>")) {
            final Type<List<byte[]>> listJson = Type.of(expr);
            final String text = listJson.stringOf(List.of(b1, b2));
            assertEquals("[\"AQI=\", \"AwQ=\"]", text, expr);
            final List<byte[]> restored = listJson.valueOf(text);
            assertEquals(2, restored.size(), expr);
            assertArrayEquals(b1, restored.get(0));
            assertArrayEquals(b2, restored.get(1));
        }

        // Named Base64Encoded[] and wildcard ? extends Base64Encoded[]
        for (final String expr : List.of("JSON<Base64Encoded[]>", "JSON<? extends Base64Encoded[]>")) {
            final Type<byte[][]> arrayJson = Type.of(expr);
            final String text = arrayJson.stringOf(new byte[][] { b1, b2 });
            assertEquals("[\"AQI=\", \"AwQ=\"]", text, expr);
            final byte[][] restored = arrayJson.valueOf(text);
            assertEquals(2, restored.length, expr);
            assertArrayEquals(b1, restored[0]);
            assertArrayEquals(b2, restored[1]);
        }

        // Wildcard Map<? extends Map<String, Base64Encoded>>
        final Type<Map<String, byte[]>> wildMapJson = Type.of("JSON<? extends Map<String, Base64Encoded>>");
        final String mapText = wildMapJson.stringOf(Map.of("k", b1));
        assertEquals("{\"k\": \"AQI=\"}", mapText);
        assertArrayEquals(b1, wildMapJson.valueOf(mapText).get("k"));
    }

    @Test
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public void testJsonTypeStringOfNonContainerNamedTargetsWildcardsMultimapSubclassesAndRawValues() throws Exception {
        final byte[] bytes = { 1, 2 };

        // 1. Scalar named handlers and wildcard-bounded scalar named handlers
        for (final String expr : List.of("JSON<Base64Encoded>", "JSON<? extends Base64Encoded>")) {
            final Type<byte[]> t = Type.of(expr);
            final String text = t.stringOf(bytes);
            assertEquals("AQI=", text, expr);
            assertArrayEquals(bytes, t.valueOf(text));
        }

        for (final String expr : List.of("JSON<BooleanChar>", "JSON<? extends BooleanChar>")) {
            final Type<Boolean> t = Type.of(expr);
            assertEquals("Y", t.stringOf(Boolean.TRUE), expr);
            assertEquals("N", t.stringOf(Boolean.FALSE), expr);
            assertEquals(Boolean.TRUE, t.valueOf("Y"), expr);
            assertEquals(Boolean.FALSE, t.valueOf("N"), expr);
        }

        // 2. Holder<Base64Encoded> and wildcard ? extends Holder<Base64Encoded>
        for (final String expr : List.of("JSON<Holder<Base64Encoded>>", "JSON<? extends Holder<Base64Encoded>>")) {
            final Type<Holder<byte[]>> t = Type.of(expr);
            final String text = t.stringOf(Holder.of(bytes));
            assertEquals("AQI=", text, expr);
            assertArrayEquals(bytes, t.valueOf(text).value());
        }

        // 3. Map.Entry<BooleanChar, Base64Encoded> (SimpleEntry, SimpleImmutableEntry, Map.entry, and wildcard)
        for (final String expr : List.of("JSON<Map.Entry<BooleanChar, Base64Encoded>>", "JSON<? extends Map.Entry<BooleanChar, Base64Encoded>>")) {
            final Type<Map.Entry<Boolean, byte[]>> t = Type.of(expr);
            for (final Map.Entry<Boolean, byte[]> entry : List.<Map.Entry<Boolean, byte[]>> of(new SimpleEntry<>(true, bytes),
                    new SimpleImmutableEntry<>(true, bytes), Map.entry(true, bytes))) {
                final String text = t.stringOf(entry);
                assertEquals("{\"Y\": \"AQI=\"}", text, expr + " / " + entry.getClass().getSimpleName());
                final Map.Entry<Boolean, byte[]> restored = t.valueOf(text);
                assertEquals(Boolean.TRUE, restored.getKey());
                assertArrayEquals(bytes, restored.getValue());
            }
        }

        // 4. Multimap<BooleanChar, List<Base64Encoded>> backed by ListMultimap, and Multimap<BooleanChar, Set<Base64Encoded>> backed by SetMultimap
        final ListMultimap<Boolean, byte[]> listMultimap = N.newLinkedListMultimap();
        listMultimap.put(true, bytes);
        for (final String expr : List.of("JSON<Multimap<BooleanChar, List<Base64Encoded>>>", "JSON<? extends Multimap<BooleanChar, List<Base64Encoded>>>")) {
            final Type<Multimap<Boolean, byte[], List<byte[]>>> t = Type.of(expr);
            final String text = t.stringOf(listMultimap);
            assertEquals("{\"Y\": [\"AQI=\"]}", text, expr);
            final Multimap<Boolean, byte[], List<byte[]>> restored = t.valueOf(text);
            assertTrue(restored.containsKey(true));
            assertArrayEquals(bytes, restored.get(true).get(0));
        }

        final SetMultimap<Boolean, byte[]> setMultimap = N.newLinkedSetMultimap();
        setMultimap.put(false, bytes);
        for (final String expr : List.of("JSON<Multimap<BooleanChar, Set<Base64Encoded>>>", "JSON<? extends Multimap<BooleanChar, Set<Base64Encoded>>>")) {
            final Type<Multimap<Boolean, byte[], java.util.Set<byte[]>>> t = Type.of(expr);
            final String text = t.stringOf(setMultimap);
            assertEquals("{\"N\": [\"AQI=\"]}", text, expr);
            final Multimap<Boolean, byte[], java.util.Set<byte[]>> restored = t.valueOf(text);
            assertTrue(restored.containsKey(false));
            assertArrayEquals(bytes, restored.get(false).iterator().next());
        }

        // 5. Sheet<String, String, Base64Encoded> and wildcard ? extends Sheet<String, String, Base64Encoded>
        final Sheet<String, String, byte[]> sheet = Sheet.rows(List.of("r1"), List.of("c1"), new byte[][][] { { bytes } });
        for (final String expr : List.of("JSON<Sheet<String, String, Base64Encoded>>", "JSON<? extends Sheet<String, String, Base64Encoded>>")) {
            final Type<Sheet<String, String, byte[]>> t = Type.of(expr);
            final String text = t.stringOf(sheet);
            assertTrue(text.contains("\"AQI=\""), expr + " -> " + text);
            assertArrayEquals(bytes, t.valueOf(text).get("r1", "c1"));
        }

        // 6. Wildcard registered interface handler
        final String badgeAlias = "Wave2CBadge_" + System.nanoTime();
        TypeFactory.registerType(badgeAlias, Badge.class, b -> b == null ? null : "#" + b.label(), s -> s == null ? null : new SimpleBadge(s.substring(1)));
        try {
            final Type<Badge> wildBadge = Type.of("JSON<? extends " + badgeAlias + ">");
            final String badgeText = wildBadge.stringOf(new SimpleBadge("gold"));
            assertEquals("#gold", badgeText);
            assertEquals(new SimpleBadge("gold"), wildBadge.valueOf(badgeText));
        } finally {
            unregisterTypes(List.of(badgeAlias), Badge.class);
        }

        // 7. Incompatible raw values (!typeClass.isInstance(x)) fall back cleanly to runtime serializer
        assertEquals("plain", ((Type) Type.of("JSON<Map<String, Base64Encoded>>")).stringOf("plain"));
        assertEquals("plain", ((Type) Type.of("JSON<Base64Encoded>")).stringOf("plain"));
        assertEquals("plain", ((Type) Type.of("JSON<Multimap<BooleanChar, List<Base64Encoded>>>")).stringOf("plain"));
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
