package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.ref.WeakReference;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLXML;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.annotation.JsonXmlCreator;
import com.landawn.abacus.annotation.JsonXmlValue;
import com.landawn.abacus.parser.JsonDeserConfig;
import com.landawn.abacus.parser.ParserFactory;
import com.landawn.abacus.parser.ParserUtil;
import com.landawn.abacus.parser.XmlDeserConfig;
import com.landawn.abacus.parser.XmlParser;
import com.landawn.abacus.parser.XmlSerConfig;
import com.landawn.abacus.type.LoaderModel.Code;
import com.landawn.abacus.type.LoaderModel.Fields;
import com.landawn.abacus.type.LoaderModel.Item;
import com.landawn.abacus.util.HBaseColumn;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.ImmutableList;
import com.landawn.abacus.util.ImmutableMap;
import com.landawn.abacus.util.ImmutableSet;
import com.landawn.abacus.util.Indexed;
import com.landawn.abacus.util.ListMultimap;
import com.landawn.abacus.util.Multimap;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.Range;
import com.landawn.abacus.util.SetMultimap;
import com.landawn.abacus.util.Sheet;
import com.landawn.abacus.util.Timed;
import com.landawn.abacus.util.Triple;
import com.landawn.abacus.util.Tuple;
import com.landawn.abacus.util.TypeReference;
import com.landawn.abacus.util.u;

@Tag("unit")
public class TypeLoaderIdentityTest {
    private static final String ITEM = "{\"label\":\"tea\"}";

    private static URLClassLoader modelLoader() {
        // Only the model is local. It shares the library (and the type registry) with its parent.
        final URL directory = LoaderModel.class.getProtectionDomain().getCodeSource().getLocation();
        final String name = LoaderModel.class.getName();

        return new URLClassLoader(new URL[] { directory }, LoaderModel.class.getClassLoader()) {
            @Override
            protected Class<?> loadClass(final String requested, final boolean resolve) throws ClassNotFoundException {
                if (!name.equals(requested) && !requested.startsWith(name + "$")) {
                    return super.loadClass(requested, resolve);
                }

                synchronized (getClassLoadingLock(requested)) {
                    Class<?> found = findLoadedClass(requested);
                    if (found == null) {
                        found = findClass(requested);
                    }
                    if (resolve) {
                        resolveClass(found);
                    }
                    return found;
                }
            }
        };
    }

    @Test
    void identicalNamesKeepTheirActualTypesAndValuesInEitherOrder() throws Exception {
        try (var first = modelLoader();
             var second = modelLoader()) {
            final Class<?> firstItem = first.loadClass(Item.class.getName());
            final Class<?> secondItem = second.loadClass(Item.class.getName());

            for (final Class<?> cls : List.of(firstItem, Item.class, secondItem, Code.class, first.loadClass(Code.class.getName()))) {
                final Type<?> type = Type.of(cls);
                assertSame(cls, type.javaType());
                assertSame(type, Type.of((java.lang.reflect.Type) cls));
                assertSame(cls, type.valueOf(cls.isEnum() ? "SALE" : ITEM).getClass());
                assertSame(type, Type.of(cls.arrayType().arrayType()).elementType().elementType());
            }

            assertSame(Item.class, Type.of(Item.class.getName()).javaType());
            assertSame(Item.class, Type.of(Item.class.getCanonicalName()).javaType());
            final Object proxy = Proxy.newProxyInstance(first, new Class<?>[] { SQLXML.class }, (instance, method, args) -> null);
            assertSame(proxy.getClass(), Type.of(proxy.getClass()).javaType());

            // No loader owns both keys and values. This type cannot be kept by either loader's class cache.
            final Type<?> mixed = Type.ofMap(firstItem, secondItem);
            assertSame(firstItem, mixed.parameterTypes().get(0).javaType());
            assertSame(secondItem, mixed.parameterTypes().get(1).javaType());
        }
    }

    @Test
    void classFactoriesRetainCapturedArguments() throws Exception {
        try (var loader = modelLoader()) {
            final Class<?> item = loader.loadClass(Item.class.getName());
            final Class<?> key = loader.loadClass(Code.class.getName());
            for (final Type<?> type : List.of(Type.ofList(item), Type.ofLinkedList(item), Type.ofSet(item), Type.ofLinkedHashSet(item), Type.ofSortedSet(item),
                    Type.ofTreeSet(item), Type.ofNavigableSet(item), Type.ofQueue(item), Type.ofDeque(item), Type.ofArrayDeque(item),
                    Type.ofLinkedBlockingQueue(item), Type.ofPriorityQueue(item), Type.ofConcurrentLinkedQueue(item), Type.ofMultiset(item))) {
                assertSame(item, type.elementType().javaType(), type.name());
            }
            for (final Type<?> type : List.of(Type.ofMap(key, item), Type.ofLinkedHashMap(key, item), Type.ofTreeMap(key, item), Type.ofSortedMap(key, item),
                    Type.ofNavigableMap(key, item), Type.ofConcurrentMap(key, item), Type.ofConcurrentHashMap(key, item),
                    Type.ofListOfMap(key, item).elementType(), Type.ofListOfLinkedHashMap(key, item).elementType(), Type.ofSetOfMap(key, item).elementType(),
                    Type.ofSetOfLinkedHashMap(key, item).elementType(), Type.ofListMultimap(key, item), Type.ofSetMultimap(key, item))) {
                assertSame(key, type.parameterTypes().get(0).javaType(), type.name());
                assertSame(item, type.parameterTypes().get(1).javaType(), type.name());
            }
        }
    }

    @Test
    void genericWrappersAndContainerSlotsUseTheDeclaringLoader() throws Exception {
        try (var loader = modelLoader()) {
            final Class<?> item = loader.loadClass(Item.class.getName());
            final Class<?> fields = loader.loadClass(Fields.class.getName());
            for (final var field : fields.getFields()) {
                final Type<?> type = Type.of(field.getGenericType());
                assertSame(type, Type.of(field.getGenericType()), field.getName());
                final Type<?> last = type.isArray() ? type.elementType().elementType() : type.parameterTypes().getLast();
                assertSame(item, last.javaType(), type.name());
            }

            final Object box = Type.of(fields.getField("box").getGenericType()).valueOf(ITEM);
            assertSame(item, box.getClass().getField("value").get(box).getClass());
            final Object[] array = (Object[]) Type.of(fields.getField("array").getGenericType()).valueOf("[[" + ITEM + "]]");
            assertSame(item, ((List<?>) array[0]).getFirst().getClass());
            final List<?> values = (List<?>) Type.of(loader.loadClass(LoaderModel.Rows.class.getName())).valueOf("[" + ITEM + "]");
            assertSame(item, values.getFirst().getClass());
        }
    }

    @Test
    void aPluginValueWrapperKeepsItsOwnItemsAndTheNamedMapKeyFormat() throws Exception {
        try (var loader = modelLoader()) {
            checkPluginCatalog(loader.loadClass(LoaderModel.WrappedCatalog.class.getName()), loader.loadClass(Item.class.getName()));
        }
    }

    private static <T> void checkPluginCatalog(final Class<T> catalog, final Class<?> item) throws Exception {
        // Select the plugin's model by class and its key format by name without a global registration.
        final Type<T> type = new ObjectType<>(catalog.getCanonicalName() + "<BooleanChar>", catalog);
        final T value = type.valueOf("{\"Y\":" + ITEM + "}");
        final Object box = catalog.getField("entries").get(value);
        final Map<?, ?> entries = (Map<?, ?>) box.getClass().getField("value").get(box);
        assertSame(item, entries.get(true).getClass());
        assertEquals("tea", item.getField("label").get(entries.get(true)));
        assertTrue(type.stringOf(value).contains("\"Y\""));
    }

    @Test
    void everyTupleArityAndSpecializedValueHandlerRetainsItsArguments() throws Exception {
        try (var loader = modelLoader()) {
            final Class<?> code = loader.loadClass(Code.class.getName());
            for (final Class<?> raw : List.of(Tuple.Tuple1.class, Tuple.Tuple2.class, Tuple.Tuple3.class, Tuple.Tuple4.class, Tuple.Tuple5.class,
                    Tuple.Tuple6.class, Tuple.Tuple7.class, Tuple.Tuple8.class, Tuple.Tuple9.class, Pair.class, Triple.class, Range.class, Indexed.class,
                    Timed.class, Sheet.class, HBaseColumn.class, ImmutableList.class, ImmutableSet.class, ImmutableMap.class,
                    AbstractMap.SimpleImmutableEntry.class, Map.Entry.class, Optional.class, Holder.class, u.Optional.class, u.Nullable.class)) {
                final java.lang.reflect.Type[] args = new java.lang.reflect.Type[raw.getTypeParameters().length];
                Arrays.fill(args, code);
                final Type<?> handler = Type.of(ReflectiveTypes.parameterized(raw, args));
                assertEquals(args.length, handler.parameterTypes().size(), raw.getName());
                for (final Type<?> argument : handler.parameterTypes()) {
                    assertSame(code, argument.javaType(), handler.name());
                }
            }
        }
    }

    @Test
    void beanValuesCanBeReadBackThroughTheDeclaredClass() throws Exception {
        try (var loader = modelLoader()) {
            final Class<?> item = loader.loadClass(Item.class.getName());
            final Object original = Type.of(item).valueOf("{\"label\":\"first\",\"next\":" + ITEM + "}");
            assertSame(item, item.getField("next").get(original).getClass());
            for (final XmlParser parser : List.of(ParserFactory.createXmlParser(), ParserFactory.createAbacusXmlParser())) {
                final String xml = parser.serialize(original, new XmlSerConfig().setWriteTypeInfo(false));
                final Object copy = parser.deserialize(xml, item);
                assertSame(item, copy.getClass(), xml);
                assertEquals("tea", item.getField("label").get(item.getField("next").get(copy)), xml);
            }
        }
    }

    @Test
    @Timeout(30)
    @SuppressWarnings("deprecation")
    void concurrentPublicationAndRefreshRespectTheExactDeclaration() throws Exception {
        try (var loader = modelLoader();
             var workers = Executors.newFixedThreadPool(4)) {
            final Class<?> item = loader.loadClass(Item.class.getName());
            final Class<?> group = loader.loadClass(LoaderModel.Group.class.getName());
            final var declaration = ReflectiveTypes.parameterized(group, new java.lang.reflect.Type[] { item });
            final var parent = ParserUtil.getBeanInfo(Item.class);

            record Result(Type<?> type, ParserUtil.BeanInfo metadata) {
            }
            final Callable<Result> task = () -> new Result(Type.of(item), ParserUtil.getBeanInfo(declaration));
            final var futures = workers.invokeAll(List.of(task, task, task, task));
            final Result first = futures.getFirst().get();
            for (final var future : futures) {
                assertSame(first.type(), future.get().type());
                assertSame(first.metadata(), future.get().metadata());
            }

            final var info = ParserUtil.getBeanInfo(item);
            ParserUtil.refreshBeanPropInfo(group);
            assertNotSame(first.metadata(), ParserUtil.getBeanInfo(declaration));
            assertSame(info, ParserUtil.getBeanInfo(item));
            ParserUtil.refreshBeanPropInfo(item);
            assertNotSame(info, ParserUtil.getBeanInfo(item));
            assertSame(parent, ParserUtil.getBeanInfo(Item.class));
        }
    }

    @Test
    void ordinaryMetadataIsCollectibleAndExplicitAliasesRemainGlobal(@TempDir final Path directory) throws Exception {
        runProbe(directory, "metadata");
    }

    @Test
    void firstLookupIgnoresAConcurrentRegistrationForAnotherLoader(@TempDir final Path directory) throws Exception {
        runProbe(directory, "registration");
    }

    @Test
    void inheritedAndValueSlotsKeepTheirClassesAndNamedFormats(@TempDir final Path directory) throws Exception {
        runProbe(directory, "projection");
    }

    private static void runProbe(final Path directory, final String mode) throws Exception {
        // Isolate class unloading and intentional process-wide registrations from other tests.
        final String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        final Path log = directory.resolve("loader.log");
        final Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx160m", "-XX:ActiveProcessorCount=2",
                "-XX:+ClassUnloading", "-cp", classpath, Probe.class.getName(), mode).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(process.waitFor(30, TimeUnit.SECONDS), "metadata lookup timed out");
            assertEquals(0, process.exitValue(), Files.readString(log));
        } finally {
            process.destroyForcibly();
        }
    }

    public static final class Probe {
        public static void main(final String[] args) throws Exception {
            if (args[0].equals("projection")) {
                try (var loader = modelLoader()) {
                    checkProjectedSlots(loader);
                }
                return;
            }
            if (args[0].equals("registration")) {
                try (var loader = modelLoader()) {
                    registrationRace(loader, LoaderModel.Direct.class, () -> Type.of(LoaderModel.Direct.class));
                    registrationRace(loader, LoaderModel.ArrayEntry.class, () -> Type.of(LoaderModel.ArrayEntry[].class).elementType());
                    final var declaration = LoaderModel.class.getField("plans").getGenericType();
                    registrationRace(loader, LoaderModel.Declared.class, () -> Type.of(declaration).elementType());
                    registrationRace(loader, LoaderModel.ListEntry.class, () -> Type.ofList(LoaderModel.ListEntry.class).elementType());
                    registrationRace(loader, LoaderModel.MapValue.class, () -> Type.ofMap(String.class, LoaderModel.MapValue.class).parameterTypes().getLast());
                    final var bounded = LoaderModel.class.getField("sibling").getGenericType();
                    registrationRace(loader, LoaderModel.BoundedItem.class, () -> Type.of(bounded).parameterTypes().getFirst());
                    verifyAnnotation(loader, LoaderModel.Annotated.class);

                    // A name-only array handler leaves its component class unregistered.
                    final Class<?> childArray = loader.loadClass(Item.class.getName()).arrayType();
                    TypeFactory.registerType(childArray.getCanonicalName(), childArray, value -> "batch", text -> null);
                    assertSame(childArray, Type.of(childArray.getCanonicalName()).javaType());
                    assertSame(childArray, Type.ofList(childArray).elementType().javaType());
                    assertSame(Item[].class, Type.of(LoaderModel.class.getField("batches").getGenericType()).elementType().javaType());
                    assertSame(Item[].class, Type.ofList(Item[].class).elementType().javaType());
                    assertSame(Item[].class, Type.ofMap(String.class, Item[].class).parameterTypes().getLast().javaType());
                    assertSame(Item.class, Type.ofList(Item[][].class).elementType().elementType().elementType().javaType());
                }
                final Class<?> unnamed = Class.forName("UnnamedDiscoveryCandidate");
                final URL directory = unnamed.getProtectionDomain().getCodeSource().getLocation();
                try (var loader = new URLClassLoader(new URL[] { directory }, ClassLoader.getPlatformClassLoader())) {
                    verifyAnnotation(loader, unnamed);
                }
                return;
            }

            final WeakReference<ClassLoader> ref = readModel();
            for (int i = 0; i < 80 && ref.get() != null; i++) {
                System.gc();
                Thread.sleep(10);
            }
            if (ref.get() != null) {
                throw new AssertionError("A loader is still referenced after ordinary type and metadata lookups");
            }

            try (var loader = modelLoader()) {
                final Class<?> local = loader.loadClass(Item.class.getName());
                TypeFactory.registerType("PluginItem", local, item -> "item", text -> null);
                assertSame(Type.of(local), Type.of("PluginItem"));
                assertSame(Type.of(local), Type.of(local.getCanonicalName()));
                assertSame(Type.of(local), Type.ofList(local).elementType());
                assertSame(Item.class, Type.of(Item.class).javaType());
                assertSame(Item.class, Type.ofList(Item.class).elementType().javaType());

                // A named format on the opposite slot forces a multimap to create a typed map view.
                // Its ordinary application classes still take precedence over the plugin's canonical name.
                final JsonDeserConfig keys = new JsonDeserConfig().setMapKeyType(Item.class).setElementType("BooleanChar").setMapValueType("List<BooleanChar>");
                assertSame(Item.class, MultimapType.mapViewType(keys).parameterTypes().getFirst().javaType());
                final JsonDeserConfig values = new JsonDeserConfig().setMapKeyType("BooleanChar")
                        .setElementType(Item.class)
                        .setMapValueType(Type.ofList(Item.class));
                assertSame(Item.class, MultimapType.mapViewType(values).parameterTypes().getLast().elementType().javaType());

                verifyNestedMultimapSlots();

                // The parent's canonical entry must not block a new loader's independent class slot.
                final Type<?> parent = Type.of(LoaderModel.Earlier.class);
                final Class<?> later = loader.loadClass(LoaderModel.Earlier.class.getName());
                TypeFactory.registerType("OtherItem", later, (item, parser) -> "item", (text, parser) -> null);
                assertSame(Type.of("OtherItem"), Type.of(later));
                assertSame(Type.of(later), Type.ofList(later).elementType());
                assertSame(parent, Type.of(later.getCanonicalName()));

                // A name registration without a Class argument may itself use a canonical spelling.
                final Class<?> named = loader.loadClass(LoaderModel.Named.class.getName());
                final Type<?> alias = new ObjectType<>("OtherAlias", named);
                TypeFactory.registerType(named.getCanonicalName(), alias);
                assertSame(alias, Type.of(named.getCanonicalName()));
                assertSame(alias, Type.of(named));
                assertSame(LoaderModel.Named.class, Type.ofList(LoaderModel.Named.class).elementType().javaType());
            }
        }

        private record Label(int id) {
        }

        private static void verifyNestedMultimapSlots() {
            // The plugin owns the name Item. A captured Holder<Item> still uses the application class.
            TypeFactory.registerType(Label.class, key -> "k" + key.id(), text -> new Label(Integer.parseInt(text.substring(1))));
            final Type<ListMultimap<Label, Holder<Item>>> type = new TypeReference<ListMultimap<Label, Holder<Item>>>() {
            }.type();
            final Item item = new Item();
            item.label = "tea";
            final Label label = new Label(7);
            final String json = type.stringOf(ListMultimap.of(label, Holder.of(item)));
            assertEquals("{\"k7\": [{\"label\": \"tea\"}]}", json);
            assertEquals("tea", type.valueOf(json).get(label).getFirst().value().label);

            final Type<?> held = type.parameterTypes().getLast();
            final JsonDeserConfig keys = new JsonDeserConfig().setMapKeyType(Type.ofList(Item.class))
                    .setElementType("BooleanChar")
                    .setMapValueType("List<BooleanChar>");
            assertSame(Item.class, MultimapType.mapViewType(keys).parameterTypes().getFirst().elementType().javaType());

            // Named formats and previously resolved handlers can arrive together from a declared schema.
            for (final Class<?> raw : List.of(ListMultimap.class, SetMultimap.class)) {
                final String name = raw.getCanonicalName() + "<BooleanChar, " + held.name() + ">";
                final Type<Multimap<Boolean, Holder<Item>, ?>> resolved = TypeFactory.resolvedContainer(raw, name, Type.of("BooleanChar"), held);
                final String input = "{\"Y\": [{\"label\": \"tea\"}]}";
                assertEquals("tea", resolved.valueOf(input).get(true).iterator().next().value().label);
            }
        }

        private static void checkProjectedSlots(final ClassLoader loader) throws Exception {
            final Class<?> child = loader.loadClass(Item.class.getName());
            TypeFactory.registerType("PluginProduct", child, item -> "plugin", text -> null);
            assertSame(child, Type.of(Item.class.getCanonicalName()).javaType());
            assertSame(child, Type.of("PluginProduct").javaType());

            // The colliding class is fixed in the inherited slot. It is absent from Pages<String>'s own arguments.
            final var declaration = LoaderModel.class.getField("pages").getGenericType();
            final Type<?> pages = Type.of(declaration);
            assertSame(Item.class, pages.elementType().parameterTypes().getLast().elementType().javaType());
            final Type<?> nested = Type.of(LoaderModel.class.getField("batchesOfPages").getGenericType());
            assertSame(Item.class, nested.elementType().elementType().parameterTypes().getLast().elementType().javaType());
            final LoaderModel.Pages<String> result = Type.<LoaderModel.Pages<String>> of(declaration).valueOf("[{\"x\":[" + ITEM + "]}]");
            assertEquals("tea", result.getFirst().get("x").getFirst().label);

            final Type<LoaderModel.Catalog<Boolean>> type = Type.of(LoaderModel.Catalog.class.getCanonicalName() + "<BooleanChar>");
            final LoaderModel.Catalog<Boolean> catalog = type.valueOf("{\"Y\":" + ITEM + "}");
            assertEquals("tea", catalog.entries.get(true).label);
            assertTrue(type.stringOf(catalog).contains("\"Y\""));

            // The upper bound of Box's argument is itself resolved. Reconstructing it from
            // Map<Boolean, Item> would keep the class but drop the named BooleanChar key format.
            final Type<LoaderModel.WrappedCatalog<Boolean>> wrapped = Type.of(LoaderModel.WrappedCatalog.class.getCanonicalName() + "<BooleanChar>");
            final LoaderModel.WrappedCatalog<Boolean> nestedValue = wrapped.valueOf("{\"Y\":" + ITEM + "}");
            assertEquals("tea", nestedValue.entries.value.get(true).label);
            assertTrue(wrapped.stringOf(nestedValue).contains("\"Y\""));

            // A lookup in the name pool would reject the plugin's unrelated Item against the application bound.
            final Type<LoaderModel.Bounded<Item>> bounded = Type.of(LoaderModel.class.getField("bounded").getGenericType());
            assertEquals("tea", bounded.valueOf("[" + ITEM + "]").items.getFirst().label);
            final Type<LoaderModel.Bounded<Item>> raw = TypeFactory.getType(LoaderModel.Bounded.class);
            assertEquals("tea", raw.valueOf("[" + ITEM + "]").items.getFirst().label);

            final LoaderModel.Rows rows = Type.<LoaderModel.Rows> of(LoaderModel.Rows.class).valueOf("[" + ITEM + "]");
            for (final XmlParser parser : List.of(ParserFactory.createXmlParser(), ParserFactory.createAbacusXmlParser())) {
                final XmlSerConfig settings = new XmlSerConfig().setWriteTypeInfo(true);
                final LoaderModel.Rows copy = parser.deserialize(parser.serialize(rows, settings), LoaderModel.Rows.class);
                assertEquals("tea", copy.getFirst().label);
                final Item[] array = parser.deserialize(parser.serialize(rows.toArray(Item[]::new), settings), Item[].class);
                assertEquals("tea", array[0].label);
            }
            assertSame(child, Type.of("PluginProduct").javaType());
        }

        private static void verifyAnnotation(final ClassLoader loader, final Class<?> parent) throws Exception {
            final Class<?> child = loader.loadClass(parent.getName());
            TypeFactory.registerAnnotatedType(new ObjectType<>(child.getCanonicalName(), child));
            assertSame(child, Type.of(parent.getCanonicalName()).javaType());
            assertSame(parent, Type.of(parent).javaType());
            assertSame(parent, Type.ofList(parent).elementType().javaType());
        }

        private static void registrationRace(final ClassLoader loader, final Class<?> parent, final Callable<Type<?>> lookup) throws Exception {
            final Class<?> child = loader.loadClass(parent.getName());
            final FutureTask<Type<?>> task = new FutureTask<>(lookup);
            final Thread worker = Thread.ofPlatform().daemon(true).unstarted(task);
            final CompletableFuture<Void> entered = new CompletableFuture<>();
            final CompletableFuture<Void> resume = new CompletableFuture<>();
            // Pause the fallback search while the class slot is still empty. The other
            // loader should win the global name without taking this worker's class.
            TypeFactory.registerType(new AbstractType<LoaderModel.Marker>("Pause" + parent.getSimpleName()) {
                @Override
                public Class<LoaderModel.Marker> javaType() {
                    if (Thread.currentThread() == worker) {
                        entered.complete(null);
                        resume.join();
                    }
                    return LoaderModel.Marker.class;
                }

                @Override
                public String stringOf(final LoaderModel.Marker value) {
                    return "marker";
                }

                @Override
                public LoaderModel.Marker valueOf(final String text) {
                    return null;
                }
            });
            worker.start();
            try {
                entered.get(10, TimeUnit.SECONDS);
                TypeFactory.registerType("Plugin" + parent.getSimpleName(), child, item -> "item", text -> null);
            } finally {
                resume.complete(null);
            }
            assertSame(parent, task.get(10, TimeUnit.SECONDS).javaType());
            assertSame(parent, lookup.call().javaType());
            assertSame(parent, Type.of(parent).javaType());
            assertSame(child, Type.of(child).javaType());
            assertSame(child, Type.of(parent.getCanonicalName()).javaType());
        }

        private static WeakReference<ClassLoader> readModel() throws Exception {
            try (var loader = modelLoader()) {
                final Class<?> item = loader.loadClass(Item.class.getName());
                Type.of(item.arrayType());
                final Object value = Type.ofList(item).valueOf("[" + ITEM + "]").getFirst();
                for (final XmlParser parser : List.of(ParserFactory.createXmlParser(), ParserFactory.createAbacusXmlParser())) {
                    final String xml = parser.serialize(value, new XmlSerConfig().setWriteTypeInfo(true));
                    assertSame(item, parser.deserialize(xml, item).getClass());
                    final XmlDeserConfig config = new XmlDeserConfig().setMapValueType(item);
                    final Map<?, ?> compact = parser.deserialize("<map>{\"x\":" + ITEM + "}</map>", config, Map.class);
                    assertSame(item, compact.get("x").getClass());
                }
                Type.of(loader.loadClass(Fields.class.getName()).getField("array").getGenericType());
                return new WeakReference<>(loader);
            }
        }
    }
}

final class LoaderModel {
    public interface Marker {
    }

    public interface Direct extends Marker {
    }

    public interface ArrayEntry extends Marker {
    }

    public interface Declared extends Marker {
    }

    public interface ListEntry extends Marker {
    }

    public interface MapValue extends Marker {
    }

    public static class Annotated {
    }

    public List<Declared> plans;
    public List<Item[]> batches;

    public enum Code {
        SALE
    }

    public static class Item {
        public String label;
        public Item next;
    }

    public static class Earlier {
    }

    public static class Named {
    }

    public static class Group<T> {
        public T value;
    }

    public static final class Rows extends ArrayList<Item> {
        private static final long serialVersionUID = 1;
    }

    public static final class Pages<T> extends ArrayList<Map<T, List<Item>>> {
        private static final long serialVersionUID = 1;
    }

    public static final class PageBatches<T> extends ArrayList<Pages<T>> {
        private static final long serialVersionUID = 1;
    }

    public static final class BoundedItem extends Item {
    }

    public Bounded<Item> bounded;
    public Bounded<BoundedItem> sibling;
    public Pages<String> pages;
    public PageBatches<String> batchesOfPages;

    public static final class Catalog<T> {
        @JsonXmlValue
        public final Map<T, Item> entries;

        private Catalog(final Map<T, Item> entries) {
            this.entries = entries;
        }

        @JsonXmlCreator
        public static <T> Catalog<T> of(final Map<T, Item> entries) {
            return new Catalog<>(entries);
        }
    }

    public static final class WrappedCatalog<T> {
        @JsonXmlValue
        public final Box<? extends Map<T, Item>> entries;

        private WrappedCatalog(final Box<? extends Map<T, Item>> entries) {
            this.entries = entries;
        }

        @JsonXmlCreator
        public static <T> WrappedCatalog<T> of(final Box<? extends Map<T, Item>> entries) {
            return new WrappedCatalog<>(entries);
        }
    }

    public static final class Bounded<T extends Item> {
        @JsonXmlValue
        public final List<T> items;

        private Bounded(final List<T> items) {
            this.items = items;
        }

        @JsonXmlCreator
        public static <T extends Item> Bounded<T> of(final List<T> items) {
            return new Bounded<>(items);
        }
    }

    public static final class Box<T> {
        @JsonXmlValue
        public final T value;

        private Box(final T value) {
            this.value = value;
        }

        @JsonXmlCreator
        public static <T> Box<T> of(final T value) {
            return new Box<>(value);
        }
    }

    public static class Fields {
        public Optional<Item> optional;
        public ImmutableList<Item> items;
        public ImmutableMap<String, Item> entries;
        public Map.Entry<String, Item> entry;
        public Pair<String, Item> pair;
        public Tuple.Tuple2<String, Item> tuple;
        public List<? extends Item>[] array;
        public Box<Item> box;
    }
}
