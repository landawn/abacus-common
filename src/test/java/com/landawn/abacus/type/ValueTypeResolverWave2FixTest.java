package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.annotation.JsonXmlCreator;
import com.landawn.abacus.annotation.JsonXmlValue;
import com.landawn.abacus.util.TypeReference;

@Tag("unit")
public class ValueTypeResolverWave2FixTest extends TestBase {

    // ==================== #20: Narrowed wildcard keeps format handlers on isolated bounds ====================

    @Test
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public void testNarrowedWildcardKeepsFormatHandlersOnIsolatedBounds() throws Exception {
        try (var loader = TypeWave2AFixTest.isolatedModelLoader()) {
            final Class<?> item = loader.loadClass(Wave2AIsolatedModel.Item.class.getName());
            final Class<?> mapBox = loader.loadClass(Wave2AIsolatedModel.MapBox.class.getName());
            final Class<?> itemBox = loader.loadClass(Wave2AIsolatedModel.ItemBox.class.getName());

            // MapBox<? extends Map<BooleanChar, ?>> over isolated LinkedHashMap<Boolean, Item>
            final Type<?> mapBoxType = new ObjectType(mapBox.getCanonicalName() + "<? extends Map<BooleanChar, ?>>", mapBox);
            final Object decodedMapBox = mapBoxType.valueOf("{\"Y\":{\"label\":\"oolong\"}}");
            final Map<?, ?> entries = (Map<?, ?>) mapBox.getField("entries").get(decodedMapBox);
            assertNotNull(entries.get(Boolean.TRUE));
            assertSame(item, entries.get(Boolean.TRUE).getClass());
            assertEquals("oolong", item.getField("label").get(entries.get(Boolean.TRUE)));
            assertTrue(((Type) mapBoxType).stringOf(decodedMapBox).contains("\"Y\""));

            // ItemBox<? extends JSON<?>> over isolated Item
            final Type<?> jsonBoxType = new ObjectType(itemBox.getCanonicalName() + "<? extends JSON<?>>", itemBox);
            assertTrue(((SingleValueType<?>) jsonBoxType).wrappedType instanceof JSONType<?>);
            final Object decodedJsonBox = jsonBoxType.valueOf("{\"label\":\"sencha\"}");
            final Object jsonItem = itemBox.getField("item").get(decodedJsonBox);
            assertSame(item, jsonItem.getClass());
            assertEquals("sencha", item.getField("label").get(jsonItem));

            // ItemBox<? extends XML<?>> over isolated Item
            final Type<?> xmlBoxType = new ObjectType(itemBox.getCanonicalName() + "<? extends XML<?>>", itemBox);
            assertSame(XMLType.class, ((SingleValueType<?>) xmlBoxType).wrappedType.getClass());
            final Object decodedXmlBox = xmlBoxType.valueOf("<item><label>gyokuro</label></item>");
            final Object xmlItem = itemBox.getField("item").get(decodedXmlBox);
            assertSame(item, xmlItem.getClass());
            assertEquals("gyokuro", item.getField("label").get(xmlItem));
        }
    }

    // ==================== Pass-2 #2 & #3: ClazzType identity & chained bound TypeVariable substitution ====================

    @Test
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public void testOverlayTypePreservesClazzIdentityAndSubstitutesChainedBoundsOnIsolatedClasses() throws Exception {
        try (var loader = TypeWave2AFixTest.isolatedModelLoader()) {
            final Class<?> isolatedItem = loader.loadClass(Wave2AIsolatedModel.Item.class.getName());
            final Class<?> clazzTarget = loader.loadClass(Wave2AIsolatedModel.ClazzOnlyIsolated.class.getName());
            final Class<?> classListBox = loader.loadClass(Wave2AIsolatedModel.ClassListBox.class.getName());
            final Class<?> chainedMapBox = loader.loadClass(Wave2AIsolatedModel.ChainedMapBox.class.getName());

            final String targetName = clazzTarget.getCanonicalName();
            assertNull(TypeFactory.getTypeIfPresent(targetName));

            // Pass-2 #2: Class<List<IsolatedItem>> narrowed with <? extends Clazz<?>> must not re-parse or pollute typePool
            final Type<?> classListBoxType = new ObjectType(classListBox.getCanonicalName() + "<? extends Clazz<?>>", classListBox);
            final Type<?> wrappedClazz = ((SingleValueType<?>) classListBoxType).wrappedType;
            assertSame(ClazzType.class, wrappedClazz.getClass());
            assertSame(Object.class, ((ClazzType) wrappedClazz).parameterClass());
            assertNull(TypeFactory.getTypeIfPresent(targetName));
            assertNull(TypeFactory.getTypeIfPresent("Clazz<java.util.List<" + targetName + ">>"));
            final Object decodedClassBox = classListBoxType.valueOf(List.class.getName());
            assertSame(List.class, classListBox.getField("type").get(decodedClassBox));
            assertEquals(List.class.getName(), ((Type) classListBoxType).stringOf(decodedClassBox));

            // Pass-2 #3 (wildcard A): ChainedMapBox<?, ? extends Map<BooleanChar, ?>> over isolated Item
            final Type<?> chainedWildcardType = new ObjectType(chainedMapBox.getCanonicalName() + "<?, ? extends Map<BooleanChar, ?>>", chainedMapBox);
            final Object decodedWildcard = chainedWildcardType.valueOf("{\"Y\": [{\"label\": \"oolong\"}]}");
            final Map<?, ?> wildcardEntries = (Map<?, ?>) chainedMapBox.getField("entries").get(decodedWildcard);
            final List<?> wildcardList = (List<?>) wildcardEntries.get(Boolean.TRUE);
            assertNotNull(wildcardList);
            assertEquals(1, wildcardList.size());
            assertSame(isolatedItem, wildcardList.get(0).getClass());
            assertEquals("oolong", isolatedItem.getField("label").get(wildcardList.get(0)));
            assertTrue(((Type) chainedWildcardType).stringOf(decodedWildcard).contains("\"Y\""));
            assertNull(TypeFactory.getTypeIfPresent("A"));

            // Pass-2 #3 (format-bearing A): ChainedMapBox<JSON<Item>, ? extends Map<BooleanChar, ?>> over isolated Item
            final Type<?> jsonItemType = new JSONType<>(TypeFactory.getType(isolatedItem));
            final Type<?> wildcardMapType = TypeFactory.getType("? extends Map<BooleanChar, ?>");
            final java.lang.reflect.ParameterizedType chainedDecl = ReflectiveTypes.parameterized(chainedMapBox,
                    new java.lang.reflect.Type[] { isolatedItem, ReflectiveTypes.wildcard(ReflectiveTypes.parameterized(Map.class,
                            new java.lang.reflect.Type[] { Boolean.class, ReflectiveTypes.wildcard(Object.class, null) }), null) });
            final Type<?> chainedJsonType = TypeFactory.resolvedType(
                    chainedMapBox.getCanonicalName() + "<JSON<" + isolatedItem.getCanonicalName() + ">, ? extends Map<BooleanChar, ?>>", chainedDecl,
                    new Type<?>[] { jsonItemType, wildcardMapType });
            final Type<?> wrappedChainedMap = ((SingleValueType<?>) chainedJsonType).wrappedType;
            assertEquals("BooleanChar", wrappedChainedMap.parameterTypes().get(0).name());
            assertSame(JSONType.class, wrappedChainedMap.parameterTypes().get(1).elementType().getClass());
            assertSame(isolatedItem, wrappedChainedMap.parameterTypes().get(1).elementType().javaType());

            final Object decodedJson = chainedJsonType.valueOf("{\"Y\": [\"{\\\"label\\\":\\\"sencha\\\"}\"]}");
            final Map<?, ?> jsonEntries = (Map<?, ?>) chainedMapBox.getField("entries").get(decodedJson);
            final List<?> jsonList = (List<?>) jsonEntries.get(Boolean.TRUE);
            assertNotNull(jsonList);
            assertEquals(1, jsonList.size());
            assertSame(isolatedItem, jsonList.get(0).getClass());
            assertEquals("sencha", isolatedItem.getField("label").get(jsonList.get(0)));
            final String encodedJson = ((Type) chainedJsonType).stringOf(decodedJson);
            assertTrue(encodedJson.contains("\"Y\""), encodedJson);
            final Object roundTripped = chainedJsonType.valueOf(encodedJson);
            final List<?> rtList = (List<?>) ((Map<?, ?>) chainedMapBox.getField("entries").get(roundTripped)).get(Boolean.TRUE);
            assertSame(isolatedItem, rtList.get(0).getClass());
            assertEquals("sencha", isolatedItem.getField("label").get(rtList.get(0)));
            assertNull(TypeFactory.getTypeIfPresent("A"));
        }
    }

    @Test
    public void testOverlayTypeClazzAndChainedBoundsWithCollidingClassNames(@TempDir final Path dir) throws Exception {
        final String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        final Path log = dir.resolve("vtr-collision-probe.log");
        final Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx160m", "-cp", classpath,
                OverlayCollisionProbe.class.getName()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(process.waitFor(30, TimeUnit.SECONDS), "Overlay collision probe timed out");
            assertEquals(0, process.exitValue(), Files.readString(log));
        } finally {
            process.destroyForcibly();
        }
    }

    public static final class OverlayCollisionProbe {
        @SuppressWarnings({ "rawtypes", "unchecked" })
        public static void main(final String[] args) throws Exception {
            try (var loader = TypeWave2AFixTest.isolatedModelLoader()) {
                final Class<?> pluginItem = loader.loadClass(Wave2AIsolatedModel.Item.class.getName());
                TypeFactory.registerType("PluginVtrOverlayItem", pluginItem, v -> "plugin", s -> null);
                final String itemName = Wave2AIsolatedModel.Item.class.getCanonicalName();
                assertSame(pluginItem, TypeFactory.getType(itemName).javaType());

                // Pass-2 #2: colliding Class<Item> narrowed with <? extends Clazz<?>> must not resolve to pluginItem
                final Type<Wave2AIsolatedModel.ClassItemBox<Class<Wave2AIsolatedModel.Item>>> collidingClassBox = TypeFactory
                        .getType(Wave2AIsolatedModel.ClassItemBox.class.getCanonicalName() + "<? extends Clazz<?>>");
                final Type<?> wrappedClazz = ((SingleValueType<?>) collidingClassBox).wrappedType;
                assertSame(ClazzType.class, wrappedClazz.getClass());
                assertSame(Object.class, ((ClazzType) wrappedClazz).parameterClass());
                assertNull(TypeFactory.getTypeIfPresent("Clazz<" + itemName + ">"));

                // Pass-2 #3 (wildcard A): colliding ChainedMapBox<?, ? extends Map<BooleanChar, ?>>
                final Type<Wave2AIsolatedModel.ChainedMapBox<Wave2AIsolatedModel.Item, LinkedHashMap<Boolean, List<Wave2AIsolatedModel.Item>>>> collidingWildcard = TypeFactory
                        .getType(Wave2AIsolatedModel.ChainedMapBox.class.getCanonicalName() + "<?, ? extends Map<BooleanChar, ?>>");
                final var decodedWildcard = collidingWildcard.valueOf("{\"Y\": [{\"label\": \"darjeeling\"}]}");
                final List<Wave2AIsolatedModel.Item> wildcardList = decodedWildcard.entries.get(Boolean.TRUE);
                assertNotNull(wildcardList);
                assertEquals(1, wildcardList.size());
                assertSame(Wave2AIsolatedModel.Item.class, wildcardList.get(0).getClass());
                assertEquals("darjeeling", wildcardList.get(0).label);
                assertTrue(collidingWildcard.stringOf(decodedWildcard).contains("\"Y\""));
                assertNull(TypeFactory.getTypeIfPresent("A"));

                // Pass-2 #3 (format-bearing A): colliding ChainedMapBox<JSON<Item>, ? extends Map<BooleanChar, ?>>
                final Type<?> jsonParentItem = new JSONType<>(TypeFactory.getType(Wave2AIsolatedModel.Item.class));
                final Type<?> wildcardMapType = TypeFactory.getType("? extends Map<BooleanChar, ?>");
                final java.lang.reflect.ParameterizedType collidingDecl = ReflectiveTypes.parameterized(Wave2AIsolatedModel.ChainedMapBox.class,
                        new java.lang.reflect.Type[] { Wave2AIsolatedModel.Item.class, ReflectiveTypes.wildcard(ReflectiveTypes.parameterized(Map.class,
                                new java.lang.reflect.Type[] { Boolean.class, ReflectiveTypes.wildcard(Object.class, null) }), null) });
                final Type<Wave2AIsolatedModel.ChainedMapBox<Wave2AIsolatedModel.Item, LinkedHashMap<Boolean, List<Wave2AIsolatedModel.Item>>>> collidingJson = TypeFactory
                        .resolvedType(Wave2AIsolatedModel.ChainedMapBox.class.getCanonicalName() + "<JSON<" + itemName + ">, ? extends Map<BooleanChar, ?>>",
                                collidingDecl, new Type<?>[] { jsonParentItem, wildcardMapType });
                final var decodedJson = collidingJson.valueOf("{\"Y\": [\"{\\\"label\\\":\\\"assam\\\"}\"]}");
                final List<Wave2AIsolatedModel.Item> jsonList = decodedJson.entries.get(Boolean.TRUE);
                assertNotNull(jsonList);
                assertEquals(1, jsonList.size());
                assertSame(Wave2AIsolatedModel.Item.class, jsonList.get(0).getClass());
                assertEquals("assam", jsonList.get(0).label);
                final String encoded = collidingJson.stringOf(decodedJson);
                assertTrue(encoded.contains("\"Y\""), encoded);
                final var rt = collidingJson.valueOf(encoded);
                assertSame(Wave2AIsolatedModel.Item.class, rt.entries.get(Boolean.TRUE).get(0).getClass());
                assertEquals("assam", rt.entries.get(Boolean.TRUE).get(0).label);
                assertNull(TypeFactory.getTypeIfPresent("A"));
            }
        }
    }

    // ==================== #21: Wildcard array slots in container subclasses ====================

    public static final class Days<T> extends ArrayList<T[]> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Grid<T> extends ArrayList<T[][]> {
        private static final long serialVersionUID = 1L;
    }

    public static final class Schedules<T> extends LinkedHashMap<String, T[]> {
        private static final long serialVersionUID = 1L;
    }

    @Test
    public void testWildcardArraySlotsInContainerSubclassesRetainArraySemantics() {
        final Type<Days<?>> unboundedDays = new TypeReference<Days<?>>() {
        }.type();
        assertTrue(unboundedDays.elementType().isArray(), unboundedDays.name());
        assertSame(Object[].class, unboundedDays.elementType().javaType());
        final Days<?> parsedUnbounded = unboundedDays.valueOf("[[\"a\", 1], [\"b\"]]");
        assertEquals(2, parsedUnbounded.size());
        assertArrayEquals(new Object[] { "a", 1 }, parsedUnbounded.get(0));
        assertArrayEquals(new Object[] { "b" }, parsedUnbounded.get(1));

        final Type<Days<? super BigDecimal>> lowerDays = new TypeReference<Days<? super BigDecimal>>() {
        }.type();
        assertTrue(lowerDays.elementType().isArray(), lowerDays.name());
        assertSame(Object[].class, lowerDays.elementType().javaType());
        final Days<? super BigDecimal> parsedLower = lowerDays.valueOf("[[\"x\", 2]]");
        assertArrayEquals(new Object[] { "x", 2 }, parsedLower.get(0));

        final Type<Days<? extends BigDecimal>> upperDays = new TypeReference<Days<? extends BigDecimal>>() {
        }.type();
        assertTrue(upperDays.elementType().isArray(), upperDays.name());
        assertSame(BigDecimal[].class, upperDays.elementType().javaType());
        final Days<? extends BigDecimal> parsedUpper = upperDays.valueOf("[[\"1.5\", \"2.5\"]]");
        assertArrayEquals(new BigDecimal[] { new BigDecimal("1.5"), new BigDecimal("2.5") }, parsedUpper.get(0));

        final Type<Schedules<?>> unboundedSchedules = new TypeReference<Schedules<?>>() {
        }.type();
        assertTrue(unboundedSchedules.parameterTypes().get(1).isArray(), unboundedSchedules.name());
        assertSame(Object[].class, unboundedSchedules.parameterTypes().get(1).javaType());
        final Schedules<?> parsedSched = unboundedSchedules.valueOf("{\"mon\": [\"a\", 1]}");
        assertArrayEquals(new Object[] { "a", 1 }, parsedSched.get("mon"));

        final Type<Schedules<? super BigDecimal>> lowerSchedules = new TypeReference<Schedules<? super BigDecimal>>() {
        }.type();
        assertTrue(lowerSchedules.parameterTypes().get(1).isArray(), lowerSchedules.name());
        assertSame(Object[].class, lowerSchedules.parameterTypes().get(1).javaType());
        final Schedules<? super BigDecimal> parsedLowerSched = lowerSchedules.valueOf("{\"tue\": [\"z\"]}");
        assertArrayEquals(new Object[] { "z" }, parsedLowerSched.get("tue"));

        final Type<Grid<?>> unboundedGrid = new TypeReference<Grid<?>>() {
        }.type();
        assertTrue(unboundedGrid.elementType().isArray(), unboundedGrid.name());
        assertSame(Object[][].class, unboundedGrid.elementType().javaType());

        final Type<Grid<? super BigDecimal>> lowerGrid = new TypeReference<Grid<? super BigDecimal>>() {
        }.type();
        assertTrue(lowerGrid.elementType().isArray(), lowerGrid.name());
        assertSame(Object[][].class, lowerGrid.elementType().javaType());
    }

    // ==================== #99: ConcurrentHashMap.KeySetView<K, V> ====================

    public static final class KeySetWrapper {
        @JsonXmlValue
        public final ConcurrentHashMap.KeySetView<String, Boolean> keys;

        private KeySetWrapper(final ConcurrentHashMap.KeySetView<String, Boolean> keys) {
            this.keys = keys;
        }

        @JsonXmlCreator
        public static KeySetWrapper of(final Set<String> keys) {
            final ConcurrentHashMap.KeySetView<String, Boolean> view = ConcurrentHashMap.newKeySet();
            view.addAll(keys);
            return new KeySetWrapper(view);
        }
    }

    @Test
    public void testConcurrentHashMapKeySetViewProjectsSingleCollectionElementSlot() {
        final Type<ConcurrentHashMap.KeySetView<String, Boolean>> keySetType = new TypeReference<ConcurrentHashMap.KeySetView<String, Boolean>>() {
        }.type();
        assertTrue(keySetType.isCollection());
        assertTrue(keySetType.isSet());
        assertSame(ConcurrentHashMap.KeySetView.class, keySetType.javaType());
        assertSame(String.class, keySetType.elementType().javaType());
        assertEquals(1, keySetType.parameterTypes().size());

        final ConcurrentHashMap.KeySetView<String, Boolean> view = ConcurrentHashMap.newKeySet();
        view.add("alpha");
        assertEquals("[\"alpha\"]", keySetType.stringOf(view));

        final Type<KeySetWrapper> wrapperType = TypeFactory.getType(KeySetWrapper.class);
        assertEquals("[\"alpha\"]", wrapperType.stringOf(new KeySetWrapper(view)));
    }

    // ==================== #100: Finite acyclic wrappers not rejected regardless of cache order ====================

    public static final class ColdBox<T extends ColdBaseNode> {
        @JsonXmlValue
        public final List<T> items;

        private ColdBox(final List<T> items) {
            this.items = items;
        }

        @JsonXmlCreator
        public static <T extends ColdBaseNode> ColdBox<T> of(final List<T> items) {
            return new ColdBox<>(items);
        }
    }

    public static class ColdBaseNode {
        @JsonXmlValue
        public final ColdBox<ColdSubNode<String>> children;

        protected ColdBaseNode(final ColdBox<ColdSubNode<String>> children) {
            this.children = children;
        }

        @JsonXmlCreator
        public static ColdBaseNode of(final ColdBox<ColdSubNode<String>> children) {
            return new ColdBaseNode(children);
        }
    }

    public static final class ColdSubNode<E> extends ColdBaseNode {
        @JsonXmlValue
        public final List<E> values;

        private ColdSubNode(final List<E> values) {
            super(null);
            this.values = values;
        }

        @JsonXmlCreator
        public static <E> ColdSubNode<E> of(final List<E> values) {
            return new ColdSubNode<>(values);
        }
    }

    public static final class WarmBox<T extends WarmBaseNode> {
        @JsonXmlValue
        public final List<T> items;

        private WarmBox(final List<T> items) {
            this.items = items;
        }

        @JsonXmlCreator
        public static <T extends WarmBaseNode> WarmBox<T> of(final List<T> items) {
            return new WarmBox<>(items);
        }
    }

    public static class WarmBaseNode {
        @JsonXmlValue
        public final WarmBox<WarmSubNode<String>> children;

        protected WarmBaseNode(final WarmBox<WarmSubNode<String>> children) {
            this.children = children;
        }

        @JsonXmlCreator
        public static WarmBaseNode of(final WarmBox<WarmSubNode<String>> children) {
            return new WarmBaseNode(children);
        }
    }

    public static final class WarmSubNode<E> extends WarmBaseNode {
        @JsonXmlValue
        public final List<E> values;

        private WarmSubNode(final List<E> values) {
            super(null);
            this.values = values;
        }

        @JsonXmlCreator
        public static <E> WarmSubNode<E> of(final List<E> values) {
            return new WarmSubNode<>(values);
        }
    }

    public static final class RawExpansive<T> {
        @JsonXmlValue
        public final RawExpansiveStep<List<T>> nested = null;

        @JsonXmlCreator
        public static <T> RawExpansive<T> of(final RawExpansiveStep<List<T>> nested) {
            throw new AssertionError("Recursive");
        }
    }

    public static final class RawExpansiveStep<T> {
        @JsonXmlValue
        public final RawExpansive<T> nested = null;

        @JsonXmlCreator
        public static <T> RawExpansiveStep<T> of(final RawExpansive<T> nested) {
            throw new AssertionError("Recursive");
        }
    }

    @Test
    public void testFiniteAcyclicWrapperGraphSucceedsInBothCacheOrdersWhileTrueRecursionStillFails() {
        // Cold cache order: resolve raw ColdBox BEFORE ColdBaseNode
        final Type<?> coldBoxType = TypeFactory.getType(ColdBox.class);
        assertNotNull(coldBoxType);
        final ColdBox<?> parsedCold = (ColdBox<?>) coldBoxType.valueOf("[[[\"hi\"]]]");
        assertEquals(1, parsedCold.items.size());
        assertEquals(List.of("hi"), parsedCold.items.get(0).children.items.get(0).values);

        // Warm cache order: resolve WarmBaseNode BEFORE WarmBox
        final Type<?> warmBaseType = TypeFactory.getType(WarmBaseNode.class);
        assertNotNull(warmBaseType);
        final Type<?> warmBoxType = TypeFactory.getType(WarmBox.class);
        assertNotNull(warmBoxType);
        final WarmBox<?> parsedWarm = (WarmBox<?>) warmBoxType.valueOf("[[[\"hi\"]]]");
        assertEquals(List.of("hi"), parsedWarm.items.get(0).children.items.get(0).values);

        // True expansive recursion (both raw and parameterized) is still rejected
        final IllegalArgumentException rawFailure = assertThrows(IllegalArgumentException.class, () -> TypeFactory.getType(RawExpansive.class));
        assertTrue(rawFailure.getMessage().contains("Recursive value declaration"), rawFailure.getMessage());
        final IllegalArgumentException paramFailure = assertThrows(IllegalArgumentException.class,
                () -> TypeFactory.getType(RawExpansive.class.getCanonicalName() + "<String>"));
        assertTrue(paramFailure.getMessage().contains("Recursive value declaration"), paramFailure.getMessage());
    }

    // ==================== #101: Raw bounded collection/map subclass rejected under PARSED ====================

    public static final class NumberList<E extends Number> extends ArrayList<E> {
        private static final long serialVersionUID = 1L;
    }

    public static final class FixedNumberList extends ArrayList<Number> {
        private static final long serialVersionUID = 1L;
    }

    public static final class NumberMap<K extends CharSequence, V extends Number> extends LinkedHashMap<K, V> {
        private static final long serialVersionUID = 1L;
    }

    public static final class BadRawNumberListDirect {
        @JsonXmlValue
        @SuppressWarnings("rawtypes")
        public final NumberList values = null;

        @JsonXmlCreator
        public static BadRawNumberListDirect of(final NumberList<Number> values) {
            throw new AssertionError("Raw NumberList decodes as Object, not Number");
        }
    }

    public static final class BadRawNumberListSuper {
        @JsonXmlValue
        @SuppressWarnings("rawtypes")
        public final NumberList values = null;

        @JsonXmlCreator
        public static BadRawNumberListSuper of(final List<Number> values) {
            throw new AssertionError("Raw NumberList decodes as Object, not Number");
        }
    }

    public static final class BadRawNumberMapDirect {
        @JsonXmlValue
        @SuppressWarnings("rawtypes")
        public final NumberMap values = null;

        @JsonXmlCreator
        public static BadRawNumberMapDirect of(final NumberMap<CharSequence, Number> values) {
            throw new AssertionError("Raw NumberMap decodes as Object, not CharSequence/Number");
        }
    }

    public static final class BadRawNumberMapSuper {
        @JsonXmlValue
        @SuppressWarnings("rawtypes")
        public final NumberMap values = null;

        @JsonXmlCreator
        public static BadRawNumberMapSuper of(final Map<CharSequence, Number> values) {
            throw new AssertionError("Raw NumberMap decodes as Object, not CharSequence/Number");
        }
    }

    public static final class GoodRawNumberListWildcard {
        @JsonXmlValue
        @SuppressWarnings("rawtypes")
        public final NumberList values;

        @SuppressWarnings("rawtypes")
        private GoodRawNumberListWildcard(final NumberList values) {
            this.values = values;
        }

        @JsonXmlCreator
        @SuppressWarnings("rawtypes")
        public static GoodRawNumberListWildcard of(final List<?> values) {
            final NumberList copy = new NumberList();
            copy.addAll(values);
            return new GoodRawNumberListWildcard(copy);
        }
    }

    public static final class GoodFixedNumberList {
        @JsonXmlValue
        public final FixedNumberList values;

        private GoodFixedNumberList(final FixedNumberList values) {
            this.values = values;
        }

        @JsonXmlCreator
        public static GoodFixedNumberList of(final List<Number> values) {
            final FixedNumberList copy = new FixedNumberList();
            copy.addAll(values);
            return new GoodFixedNumberList(copy);
        }
    }

    @Test
    public void testRawBoundedContainerSubclassCannotSatisfyParameterizedCreatorUnderParsed() {
        for (final Class<?> bad : List.of(BadRawNumberListDirect.class, BadRawNumberListSuper.class, BadRawNumberMapDirect.class, BadRawNumberMapSuper.class)) {
            final IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> TypeFactory.getType(bad), bad.getName());
            assertTrue(ex.getMessage().contains("Creator parameter"), ex.getMessage());
        }

        final Type<GoodRawNumberListWildcard> wildcardOk = TypeFactory.getType(GoodRawNumberListWildcard.class);
        assertEquals(List.of("str", 1), wildcardOk.valueOf("[\"str\", 1]").values);

        final Type<GoodFixedNumberList> fixedOk = TypeFactory.getType(GoodFixedNumberList.class);
        assertEquals(List.of(1, 2), fixedOk.valueOf("[1, 2]").values);
    }

    // ==================== #102: Combining two lower-bounded wildcards keeps wildcard variance ====================

    public static final class ConsumerBoxRelated<T extends List<? super Number>> {
        @JsonXmlValue
        public final T value;

        private ConsumerBoxRelated(final T value) {
            this.value = value;
        }

        @JsonXmlCreator
        public static ConsumerBoxRelated<ArrayList<Number>> of(final List<Object> value) {
            final ArrayList<Number> numbers = new ArrayList<>();
            for (final Object o : value) {
                numbers.add((Number) o);
            }
            return new ConsumerBoxRelated<>(numbers);
        }
    }

    public static final class ConsumerBoxDisjoint<T extends List<? super Long>> {
        @JsonXmlValue
        public final T value;

        private ConsumerBoxDisjoint(final T value) {
            this.value = value;
        }

        @JsonXmlCreator
        public static ConsumerBoxDisjoint<ArrayList<Number>> of(final List<Object> value) {
            final ArrayList<Number> numbers = new ArrayList<>();
            for (final Object o : value) {
                numbers.add((Number) o);
            }
            return new ConsumerBoxDisjoint<>(numbers);
        }
    }

    public static final class ConsumerBoxIllegalReturn<T extends List<? super Integer>> {
        @JsonXmlValue
        public final T value;

        private ConsumerBoxIllegalReturn(final T value) {
            this.value = value;
        }

        @JsonXmlCreator
        public static ConsumerBoxIllegalReturn<ArrayList<Integer>> of(final List<Object> value) {
            throw new AssertionError("ArrayList<Integer> is not a List<? super Long>");
        }
    }

    @Test
    public void testCombiningLowerBoundedWildcardsPreservesVarianceForCreatorReturnTypes() {
        // Related lower bounds: ? super Integer combined with ? super Number -> ? super Number
        final Type<ConsumerBoxRelated<?>> relatedType = TypeFactory
                .getType(ConsumerBoxRelated.class.getCanonicalName() + "<? extends java.util.ArrayList<? super java.lang.Integer>>");
        final ConsumerBoxRelated<?> related = relatedType.valueOf("[1, 2]");
        assertEquals(List.of(1, 2), related.value);

        // Disjoint lower bounds: ? super Integer combined with ? super Long -> ? super Integer & Long
        final Type<ConsumerBoxDisjoint<?>> disjointType = TypeFactory
                .getType(ConsumerBoxDisjoint.class.getCanonicalName() + "<? extends java.util.ArrayList<? super java.lang.Integer>>");
        final ConsumerBoxDisjoint<?> disjoint = disjointType.valueOf("[3, 4]");
        assertEquals(List.of(3, 4), disjoint.value);

        // Reflection-constructed ParameterizedType path for disjoint lower bounds
        final java.lang.reflect.ParameterizedType reflectiveDisjoint = ReflectiveTypes.parameterized(ConsumerBoxDisjoint.class,
                new java.lang.reflect.Type[] { ReflectiveTypes.wildcard(
                        ReflectiveTypes.parameterized(ArrayList.class, new java.lang.reflect.Type[] { ReflectiveTypes.wildcard(Object.class, Integer.class) }),
                        null) });
        final Type<ConsumerBoxDisjoint<?>> disjointViaReflect = TypeFactory.getType(reflectiveDisjoint);
        assertEquals(List.of(5, 6), disjointViaReflect.valueOf("[5, 6]").value);

        // Illegal return ArrayList<Integer> violates ? super Long and must still be rejected
        assertThrows(IllegalArgumentException.class,
                () -> TypeFactory.getType(ConsumerBoxIllegalReturn.class.getCanonicalName() + "<? extends java.util.ArrayList<? super java.lang.Long>>"));
    }

    // ==================== #168: overlayHandlers for owner-parameterized inner container ====================

    public static class Ledger<K> {
        public class Amounts extends ArrayList<K> {
            private static final long serialVersionUID = 1L;
        }

        public class Entries extends LinkedHashMap<K, String> {
            private static final long serialVersionUID = 1L;
        }
    }

    public static final class LedgerBox<T extends Ledger<Boolean>.Amounts> {
        @JsonXmlValue
        public final T amounts;

        private LedgerBox(final T amounts) {
            this.amounts = amounts;
        }

        @JsonXmlCreator
        public static LedgerBox<Ledger<Boolean>.Amounts> of(final List<Boolean> items) {
            final Ledger<Boolean>.Amounts result = new Ledger<Boolean>().new Amounts();
            result.addAll(items);
            return new LedgerBox<>(result);
        }
    }

    public static final class LedgerEntriesBox<T extends Ledger<Boolean>.Entries> {
        @JsonXmlValue
        public final T entries;

        private LedgerEntriesBox(final T entries) {
            this.entries = entries;
        }

        @JsonXmlCreator
        public static LedgerEntriesBox<Ledger<Boolean>.Entries> of(final Map<Boolean, String> entries) {
            final Ledger<Boolean>.Entries result = new Ledger<Boolean>().new Entries();
            result.putAll(entries);
            return new LedgerEntriesBox<>(result);
        }
    }

    @Test
    public void testOverlayHandlersPreservesFormatOnOwnerParameterizedInnerContainer() {
        final Type<LedgerBox<?>> type = TypeFactory.getType(LedgerBox.class.getCanonicalName() + "<? extends List<BooleanChar>>");
        final Type<?> wrapped = ((SingleValueType<?>) type).wrappedType;
        assertSame(Ledger.Amounts.class, wrapped.javaType());
        assertEquals("BooleanChar", wrapped.elementType().name());

        final LedgerBox<Ledger<Boolean>.Amounts> box = LedgerBox.of(List.of(Boolean.TRUE, Boolean.FALSE));
        assertEquals("[\"Y\", \"N\"]", type.stringOf(box));

        final Type<LedgerEntriesBox<?>> entriesType = TypeFactory.getType(LedgerEntriesBox.class.getCanonicalName() + "<? extends Map<BooleanChar, ?>>");
        final Type<?> wrappedEntries = ((SingleValueType<?>) entriesType).wrappedType;
        assertSame(Ledger.Entries.class, wrappedEntries.javaType());
        assertEquals("BooleanChar", wrappedEntries.parameterTypes().get(0).name());

        final Ledger<Boolean>.Entries entries = new Ledger<Boolean>().new Entries();
        entries.put(Boolean.TRUE, "ok");
        assertEquals("{\"Y\": \"ok\"}", entriesType.stringOf(new LedgerEntriesBox<>(entries)));
    }
}
