package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Hashtable;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.TreeMap;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.Serializer;
import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.io.Output;
import com.landawn.abacus.parser.KryoParser;
import com.landawn.abacus.parser.ParserFactory;
import com.landawn.abacus.parser.ParserUtil;

public class BeansMapsWave3DFixTest {

    // -------------------------------------------------------------------------
    // #104: Parameterized BeanInfo dotted head matching via non-exact alias
    // -------------------------------------------------------------------------

    public static class Child {
        public String name;
    }

    public static class My_Generic<T> {
        public T myGeneric;
        public String name;
    }

    public static class GetGeneric<T> {
        public T generic;
        public String name;
    }

    public static class Get_Generic<T> {
        public T generic;
        public String name;
    }

    public static class My_GenericList<T> {
        public List<T> myGenericList;
        public String name;
    }

    @Test
    public void testParameterizedBeanInfoDottedHeadMatchesViaAlias() {
        // Underscore-stripping alias: "My_Generic" -> "myGeneric"
        final ParserUtil.BeanInfo rawUnderscore = Beans.getBeanInfo(My_Generic.class);
        assertEquals("name", rawUnderscore.getPropInfo("My_Generic.name").name);

        final ParserUtil.BeanInfo resolvedUnderscore = Beans.getBeanInfo(new TypeReference<My_Generic<Child>>() {
        }.reflectType());
        assertNull(resolvedUnderscore.getPropInfo("My_Generic.name"));
        final List<ParserUtil.PropInfo> underscoreChain = resolvedUnderscore.getPropInfoChain("My_Generic.name");
        assertEquals(2, underscoreChain.size());
        assertEquals("myGeneric", underscoreChain.get(0).name);
        assertEquals(Child.class, underscoreChain.get(0).clazz);
        assertEquals("name", underscoreChain.get(1).name);

        // Non-bean binding still treats "My_Generic.name" as the class-qualified outer alias.
        final ParserUtil.BeanInfo resolvedString = Beans.getBeanInfo(new TypeReference<My_Generic<String>>() {
        }.reflectType());
        assertEquals("name", resolvedString.getPropInfo("My_Generic.name").name);
        assertTrue(resolvedString.getPropInfoChain("My_Generic.name").isEmpty());

        // Prefix-stripping alias: "getGeneric" -> "generic"
        final ParserUtil.BeanInfo rawPrefix = Beans.getBeanInfo(GetGeneric.class);
        assertEquals("name", rawPrefix.getPropInfo("getGeneric.name").name);

        final ParserUtil.BeanInfo resolvedPrefix = Beans.getBeanInfo(new TypeReference<GetGeneric<Child>>() {
        }.reflectType());
        assertNull(resolvedPrefix.getPropInfo("getGeneric.name"));
        final List<ParserUtil.PropInfo> prefixChain = resolvedPrefix.getPropInfoChain("getGeneric.name");
        assertEquals(2, prefixChain.size());
        assertEquals("generic", prefixChain.get(0).name);
        assertEquals(Child.class, prefixChain.get(0).clazz);
        assertEquals("name", prefixChain.get(1).name);

        // Normalization + prefix-stripping alias: "Get_Generic" -> "getGeneric" -> "generic"
        final ParserUtil.BeanInfo resolvedNormalized = Beans.getBeanInfo(new TypeReference<Get_Generic<Child>>() {
        }.reflectType());
        assertNull(resolvedNormalized.getPropInfo("Get_Generic.name"));
        final List<ParserUtil.PropInfo> normalizedChain = resolvedNormalized.getPropInfoChain("Get_Generic.name");
        assertEquals(2, normalizedChain.size());
        assertEquals("generic", normalizedChain.get(0).name);
        assertEquals(Child.class, normalizedChain.get(0).clazz);

        // Collection of parameterized bean elements with underscore-stripped head
        final ParserUtil.BeanInfo resolvedList = Beans.getBeanInfo(new TypeReference<My_GenericList<Child>>() {
        }.reflectType());
        assertNull(resolvedList.getPropInfo("My_GenericList.name"));
        final List<ParserUtil.PropInfo> listChain = resolvedList.getPropInfoChain("My_GenericList.name");
        assertEquals(2, listChain.size());
        assertEquals("myGenericList", listChain.get(0).name);
        assertEquals("name", listChain.get(1).name);
    }

    // -------------------------------------------------------------------------
    // #110: MapDifference.ofByEntries skips map2.containsKey on sameMappings
    // -------------------------------------------------------------------------

    private static final class TrackingSelfCompareMap extends AbstractMap<String, Integer> {
        private final LinkedHashMap<String, Integer> delegate = new LinkedHashMap<>();
        final AtomicInteger containsKeyCalls = new AtomicInteger();
        final AtomicInteger getCalls = new AtomicInteger();
        boolean failOnLookup;

        @Override
        public Integer put(final String key, final Integer value) {
            return delegate.put(key, value);
        }

        @Override
        public Integer get(final Object key) {
            getCalls.incrementAndGet();
            if (failOnLookup) {
                throw new AssertionError("get() must not be invoked during sameMappings self-comparison");
            }
            return delegate.get(key);
        }

        @Override
        public boolean containsKey(final Object key) {
            containsKeyCalls.incrementAndGet();
            if (failOnLookup) {
                throw new AssertionError("containsKey() must not be invoked during sameMappings self-comparison");
            }
            return delegate.containsKey(key);
        }

        @Override
        public Set<Entry<String, Integer>> entrySet() {
            return delegate.entrySet();
        }
    }

    @Test
    public void testMapDifferenceSelfComparisonSkipsContainsKeyForNullValues() {
        final TrackingSelfCompareMap map = new TrackingSelfCompareMap();
        map.put("a", 1);
        map.put("b", null);
        map.put(null, null);
        map.put("c", 3);
        map.failOnLookup = true;

        final Difference.MapDifference<Map<String, Integer>, Map<String, Integer>, Map<String, Pair<Integer, Integer>>> diffAll = Difference.MapDifference
                .of(map, map);
        assertTrue(diffAll.areEqual());
        assertEquals(4, diffAll.common().size());
        assertTrue(diffAll.common().containsKey("b"));
        assertNull(diffAll.common().get("b"));
        assertTrue(diffAll.common().containsKey(null));
        assertNull(diffAll.common().get(null));
        assertEquals(0, map.containsKeyCalls.get());
        assertEquals(0, map.getCalls.get());

        final Difference.MapDifference<Map<String, Integer>, Map<String, Integer>, Map<String, Pair<Integer, Integer>>> diffSelected = Difference.MapDifference
                .ofByEntries(map, map, List.of("a", "b"), (k, v1, v2) -> !"b".equals(k));
        assertFalse(diffSelected.areEqual());
        assertEquals(Map.of("a", 1), diffSelected.common());
        assertEquals(Map.of("b", Pair.of(null, null)), diffSelected.differentValues());
        assertTrue(diffSelected.onlyOnLeft().isEmpty());
        assertTrue(diffSelected.onlyOnRight().isEmpty());
        assertEquals(0, map.containsKeyCalls.get());
        assertEquals(0, map.getCalls.get());
    }

    // -------------------------------------------------------------------------
    // #120: newOrderingMap handles sized-only IdentityHashMap subclass in BiMap
    // -------------------------------------------------------------------------

    public static class SizedOnlyIdentityHashMap<K, V> extends IdentityHashMap<K, V> {
        private static final long serialVersionUID = 1L;

        public SizedOnlyIdentityHashMap(final int expectedMaxSize) {
            super(expectedMaxSize);
        }
    }

    @Test
    public void testInvertBiMapWithSizedOnlyIdentityHashMapSubclass() {
        final BiMap<String, Integer> biMap = new BiMap<>(() -> new SizedOnlyIdentityHashMap<>(4), HashMap::new);
        final String k1 = new String("same");
        final String k2 = new String("same");
        biMap.put(k1, 1);
        biMap.put(k2, 2);

        final Map<Integer, String> inverted = Maps.invert(biMap);
        assertInstanceOf(BiMap.class, inverted);
        assertEquals(2, inverted.size());
        assertSame(k1, inverted.get(1));
        assertSame(k2, inverted.get(2));

        // The resulting BiMap's reverse supplier must also remain copyable and keep identity keys apart.
        final BiMap<Integer, String> copied = ((BiMap<Integer, String>) inverted).copy();
        assertEquals(2, copied.size());
        assertSame(k1, copied.get(1));
        assertSame(k2, copied.get(2));

        final Map<Integer, String> invertedWithMerger = Maps.invert(biMap, (a, b) -> a);
        assertInstanceOf(BiMap.class, invertedWithMerger);
        assertSame(k1, invertedWithMerger.get(1));
        assertSame(k2, invertedWithMerger.get(2));
    }

    // -------------------------------------------------------------------------
    // #121: snapshotEntries detaches flyweight Map.Entry instances
    // -------------------------------------------------------------------------

    private static final class FlyweightEntryMap<K, V> extends AbstractMap<K, V> {
        private final List<K> keys = new ArrayList<>();
        private final List<V> values = new ArrayList<>();
        final List<String> putLog = new ArrayList<>();

        @Override
        public V put(final K key, final V value) {
            putLog.add(key + "=" + value);
            for (int i = 0; i < keys.size(); i++) {
                if (N.equals(keys.get(i), key)) {
                    return values.set(i, value);
                }
            }
            keys.add(key);
            values.add(value);
            return null;
        }

        @Override
        public int size() {
            return keys.size();
        }

        @Override
        public Set<Entry<K, V>> entrySet() {
            return new AbstractSet<>() {
                @Override
                public Iterator<Entry<K, V>> iterator() {
                    return new Iterator<>() {
                        private int index = 0;
                        // Single reused flyweight entry mutated on every next() call.
                        private K currentKey;
                        private V currentValue;
                        private final Entry<K, V> flyweight = new Entry<>() {
                            @Override
                            public K getKey() {
                                return currentKey;
                            }

                            @Override
                            public V getValue() {
                                return currentValue;
                            }

                            @Override
                            public V setValue(final V value) {
                                throw new UnsupportedOperationException();
                            }
                        };

                        @Override
                        public boolean hasNext() {
                            return index < keys.size();
                        }

                        @Override
                        public Entry<K, V> next() {
                            if (!hasNext()) {
                                throw new NoSuchElementException();
                            }
                            currentKey = keys.get(index);
                            currentValue = values.get(index);
                            index++;
                            return flyweight;
                        }
                    };
                }

                @Override
                public int size() {
                    return keys.size();
                }
            };
        }
    }

    @Test
    public void testSnapshotEntriesDetachesFlyweightEntriesInPutAllIfAndSameMappings() {
        final FlyweightEntryMap<String, Integer> map = new FlyweightEntryMap<>();
        final String ka = new String("a");
        final String kb = new String("b");
        final String kc = new String("c");
        final Integer v1 = Integer.valueOf(1001);
        final Integer v2 = Integer.valueOf(1002);
        final Integer v3 = Integer.valueOf(1003);
        map.put(ka, v1);
        map.put(kb, v2);
        map.put(kc, v3);
        map.putLog.clear();

        final List<String> seen = new ArrayList<>();
        assertTrue(Maps.putAllIf(map, map, (k, v) -> {
            seen.add(k + "=" + v);
            return true;
        }));
        assertEquals(List.of("a=1001", "b=1002", "c=1003"), seen);
        assertEquals(List.of("a=1001", "b=1002", "c=1003"), map.putLog);

        // Two wrapped flyweight maps in opposite orders exercise sameMappings' snapshotEntries().reversed() path.
        final FlyweightEntryMap<String, Integer> reversed = new FlyweightEntryMap<>();
        reversed.put(kc, v3);
        reversed.put(kb, v2);
        reversed.put(ka, v1);
        assertTrue(Maps.sameMappings(Collections.unmodifiableMap(map), Collections.unmodifiableMap(reversed)));

        // Different middle value with identical endpoints must return false (not be masked by flyweight aliasing).
        final FlyweightEntryMap<String, Integer> reversedDifferentMiddle = new FlyweightEntryMap<>();
        reversedDifferentMiddle.put(kc, v3);
        reversedDifferentMiddle.put(kb, Integer.valueOf(9999));
        reversedDifferentMiddle.put(ka, v1);
        assertFalse(Maps.sameMappings(Collections.unmodifiableMap(map), Collections.unmodifiableMap(reversedDifferentMiddle)));
    }

    // -------------------------------------------------------------------------
    // #122: WeakHashMap scratch in newFaithfulScratch must use a strong HashMap
    // -------------------------------------------------------------------------

    @Test
    public void testReplaceKeysOnWeakHashMapUsesStrongScratch() {
        final WeakHashMap<String, Integer> weak = new WeakHashMap<>();
        final Map<String, Integer> scratch = Maps.newFaithfulScratch(weak, 8);
        assertNotNull(scratch);
        assertEquals(HashMap.class, scratch.getClass());

        // Hold original keys strongly and verify 3-arg replaceKeys merges colliding newly-allocated keys even under GC.
        final String k1 = new String("k1");
        final String k2 = new String("k2");
        final String k3 = new String("k3");
        weak.put(k1, 10);
        weak.put(k2, 20);
        weak.put(k3, 30);

        final List<String> retainedConverted = new ArrayList<>();
        Maps.replaceKeys(weak, k -> {
            final String converted = new String("combined");
            System.gc();
            if (retainedConverted.isEmpty()) {
                retainedConverted.add(converted);
            }
            return converted;
        }, Integer::sum);
        assertEquals(1, weak.size());
        assertEquals(60, weak.get("combined"));

        // 2-arg replaceKeys with distinct newly-allocated keys + GC does not drop keys before applyRekeyed completes.
        final WeakHashMap<String, Integer> weak2 = new WeakHashMap<>();
        final String a = new String("a");
        final String b = new String("b");
        weak2.put(a, 1);
        weak2.put(b, 2);
        final List<String> strongOut = new ArrayList<>();
        Maps.replaceKeys(weak2, k -> {
            final String converted = new String(k.toUpperCase());
            strongOut.add(converted);
            System.gc();
            return converted;
        });
        assertEquals(2, weak2.size());
        assertEquals(1, weak2.get("A"));
        assertEquals(2, weak2.get("B"));
        assertEquals(2, strongOut.size());
    }

    // -------------------------------------------------------------------------
    // #150: tryShallowCopy avoids global Kryo locks after unsupported verdict
    // -------------------------------------------------------------------------

    public static final class NoArglessCopyBean {
        private final String name;
        private final int age;

        private NoArglessCopyBean(final String name, final int age) {
            this.name = name;
            this.age = age;
        }

        public String getName() {
            return name;
        }

        public int getAge() {
            return age;
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder {
            private String name;
            private int age;

            public Builder name(final String name) {
                this.name = name;
                return this;
            }

            public Builder age(final int age) {
                this.age = age;
                return this;
            }

            public NoArglessCopyBean build() {
                return new NoArglessCopyBean(name, age);
            }
        }
    }

    public static final class LaterRegisteredNoArglessBean {
        private final String value;

        private LaterRegisteredNoArglessBean(final String value) {
            this.value = value;
        }

        public String getValue() {
            return value;
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder {
            private String value;

            public Builder value(final String value) {
                this.value = value;
                return this;
            }

            public LaterRegisteredNoArglessBean build() {
                return new LaterRegisteredNoArglessBean(value);
            }
        }
    }

    private static final class UnrelatedRegisteredMarker {
    }

    @Test
    public void testTryShallowCopyLockFreeFastPathAndPicksUpLaterRegistration() throws Exception {
        if (!ParserFactory.isKryoParserAvailable()) {
            return;
        }

        // First copy fails Kryo shallowCopy (no no-arg constructor) and records the current registration version.
        final NoArglessCopyBean first = Beans.copy(NoArglessCopyBean.builder().name("alpha").age(1).build());
        assertEquals("alpha", first.getName());
        assertEquals(1, first.getAge());

        // Subsequent copies must NOT acquire KryoParser.kryoPool or ParserFactory._kryoRegistrationLock.
        assertDoesNotBlockOnKryoLocks(() -> {
            final NoArglessCopyBean second = Beans.copy(NoArglessCopyBean.builder().name("beta").age(2).build());
            assertEquals("beta", second.getName());
            assertEquals(2, second.getAge());
        });

        // Verify KryoSupport still exposes only the single expected field name.
        final Field kryoSupportField = Beans.class.getDeclaredField("kryoSupport");
        kryoSupportField.setAccessible(true);
        final ClassValue<?> supportMap = (ClassValue<?>) kryoSupportField.get(null);
        final Object supportEntry = supportMap.get(NoArglessCopyBean.class);
        final List<String> fieldNames = new ArrayList<>();
        for (final Field f : supportEntry.getClass().getDeclaredFields()) {
            if (!f.isSynthetic()) {
                fieldNames.add(f.getName());
            }
        }
        assertEquals(List.of("shallowCopyUnsupported"), fieldNames);

        // Now test version advancement after unrelated registration and custom serializer activation after registration.
        try {
            final LaterRegisteredNoArglessBean initial = Beans.copy(LaterRegisteredNoArglessBean.builder().value("v1").build());
            assertEquals("v1", initial.getValue());

            // Unrelated global registration bumps version; one re-check advances cached version and restores lock-free path.
            ParserFactory.registerKryo(UnrelatedRegisteredMarker.class);
            final LaterRegisteredNoArglessBean afterUnrelated = Beans.copy(LaterRegisteredNoArglessBean.builder().value("v2").build());
            assertEquals("v2", afterUnrelated.getValue());

            assertDoesNotBlockOnKryoLocks(() -> {
                final LaterRegisteredNoArglessBean lockFreeAgain = Beans.copy(LaterRegisteredNoArglessBean.builder().value("v2b").build());
                assertEquals("v2b", lockFreeAgain.getValue());
            });

            // Registering a custom serializer for this class must be observed immediately via the version bump.
            final AtomicInteger customCopyCalls = new AtomicInteger();
            ParserFactory.registerKryo(LaterRegisteredNoArglessBean.class, new Serializer<LaterRegisteredNoArglessBean>() {
                @Override
                public void write(final Kryo kryo, final Output output, final LaterRegisteredNoArglessBean object) {
                    output.writeString(object.getValue());
                }

                @Override
                public LaterRegisteredNoArglessBean read(final Kryo kryo, final Input input, final Class<? extends LaterRegisteredNoArglessBean> type) {
                    return LaterRegisteredNoArglessBean.builder().value(input.readString()).build();
                }

                @Override
                public LaterRegisteredNoArglessBean copy(final Kryo kryo, final LaterRegisteredNoArglessBean original) {
                    customCopyCalls.incrementAndGet();
                    return LaterRegisteredNoArglessBean.builder().value(original.getValue()).build();
                }
            });

            final LaterRegisteredNoArglessBean src = LaterRegisteredNoArglessBean.builder().value("v3").build();
            final LaterRegisteredNoArglessBean copiedByKryo = Beans.copy(src);
            assertNotSame(src, copiedByKryo);
            assertEquals("v3", copiedByKryo.getValue());
            assertEquals(1, customCopyCalls.get());
        } finally {
            clearGlobalKryoRegistration(LaterRegisteredNoArglessBean.class);
            clearGlobalKryoRegistration(UnrelatedRegisteredMarker.class);
        }
    }

    private static void assertDoesNotBlockOnKryoLocks(final Runnable action) throws Exception {
        final Field kryoPoolField = KryoParser.class.getDeclaredField("kryoPool");
        kryoPoolField.setAccessible(true);
        final Object kryoPoolLock = kryoPoolField.get(Utils.Kryo.PARSER);

        final Field globalLockField = ParserFactory.class.getDeclaredField("_kryoRegistrationLock");
        globalLockField.setAccessible(true);
        final Object globalLock = globalLockField.get(null);

        final CountDownLatch locksHeld = new CountDownLatch(1);
        final CountDownLatch releaseLocks = new CountDownLatch(1);
        final Thread holder = new Thread(() -> {
            synchronized (kryoPoolLock) {
                synchronized (globalLock) {
                    locksHeld.countDown();
                    try {
                        releaseLocks.await(5, TimeUnit.SECONDS);
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
        });
        holder.setDaemon(true);
        holder.start();
        assertTrue(locksHeld.await(5, TimeUnit.SECONDS));

        final ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            final Future<?> future = executor.submit(action);
            future.get(3, TimeUnit.SECONDS);
        } finally {
            releaseLocks.countDown();
            holder.join(5000);
            executor.shutdownNow();
        }
    }

    @SuppressWarnings("unchecked")
    private static void clearGlobalKryoRegistration(final Class<?> type) throws Exception {
        final Field lockField = ParserFactory.class.getDeclaredField("_kryoRegistrationLock");
        lockField.setAccessible(true);
        final Object lock = lockField.get(null);

        final Field classSetField = ParserFactory.class.getDeclaredField("_kryoClassSet");
        classSetField.setAccessible(true);
        final Field classIdMapField = ParserFactory.class.getDeclaredField("_kryoClassIdMap");
        classIdMapField.setAccessible(true);
        final Field classSerializerMapField = ParserFactory.class.getDeclaredField("_kryoClassSerializerMap");
        classSerializerMapField.setAccessible(true);
        final Field classSerializerIdMapField = ParserFactory.class.getDeclaredField("_kryoClassSerializerIdMap");
        classSerializerIdMapField.setAccessible(true);
        final Field orderField = ParserFactory.class.getDeclaredField("_kryoRegistrationOrder");
        orderField.setAccessible(true);
        final Field versionField = ParserFactory.class.getDeclaredField("_kryoRegistrationVersion");
        versionField.setAccessible(true);

        synchronized (lock) {
            ((Set<Class<?>>) classSetField.get(null)).remove(type);
            ((Map<Class<?>, ?>) classIdMapField.get(null)).remove(type);
            ((Map<Class<?>, ?>) classSerializerMapField.get(null)).remove(type);
            ((Map<Class<?>, ?>) classSerializerIdMapField.get(null)).remove(type);
            ((Set<Class<?>>) orderField.get(null)).remove(type);
            ((AtomicLong) versionField.get(null)).incrementAndGet();
        }
    }

    // -------------------------------------------------------------------------
    // #169: setPropValueByGetter unwraps ImmutableCollection & collapses nCopies
    // -------------------------------------------------------------------------

    public static class CompactContainerBean {
        private final Multiset<String> counts = new Multiset<>();
        private final Set<String> tags = new LinkedHashSet<>();

        public Multiset<String> getCounts() {
            return counts;
        }

        public Set<String> getTags() {
            return tags;
        }
    }

    @Test
    public void testSetPropValueByGetterCompactSourcesForMultisetAndSet() throws Exception {
        final CompactContainerBean bean = new CompactContainerBean();
        final Method getCounts = CompactContainerBean.class.getMethod("getCounts");
        final Method getTags = CompactContainerBean.class.getMethod("getTags");

        final Multiset<String> hugeMultiset = new Multiset<>();
        hugeMultiset.add("a", Integer.MAX_VALUE);
        hugeMultiset.add("b", Integer.MAX_VALUE);

        // Multiset target with ImmutableCollection-wrapped huge Multiset (total occurrences > Integer.MAX_VALUE)
        Beans.setPropValueByGetter(bean, getCounts, ImmutableCollection.wrap(hugeMultiset));
        assertEquals(2, bean.getCounts().countOfDistinctElements());
        assertEquals(Integer.MAX_VALUE, bean.getCounts().getCount("a"));
        assertEquals(Integer.MAX_VALUE, bean.getCounts().getCount("b"));

        // Multiset target with Collections.nCopies and ImmutableCollection-wrapped nCopies
        Beans.setPropValueByGetter(bean, getCounts, Collections.nCopies(Integer.MAX_VALUE, "x"));
        assertEquals(1, bean.getCounts().countOfDistinctElements());
        assertEquals(Integer.MAX_VALUE, bean.getCounts().getCount("x"));

        Beans.setPropValueByGetter(bean, getCounts, ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "y")));
        assertEquals(1, bean.getCounts().countOfDistinctElements());
        assertEquals(Integer.MAX_VALUE, bean.getCounts().getCount("y"));

        Beans.setPropValueByGetter(bean, getCounts, Collections.nCopies(0, "z"));
        assertTrue(bean.getCounts().isEmpty());

        // Set target with Collections.nCopies, ImmutableCollection-wrapped nCopies, and ImmutableCollection-wrapped huge Multiset
        Beans.setPropValueByGetter(bean, getTags, Collections.nCopies(Integer.MAX_VALUE, "solo"));
        assertEquals(Set.of("solo"), bean.getTags());

        Beans.setPropValueByGetter(bean, getTags, ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "solo2")));
        assertEquals(Set.of("solo2"), bean.getTags());

        Beans.setPropValueByGetter(bean, getTags, ImmutableCollection.wrap(hugeMultiset));
        assertEquals(Set.of("a", "b"), bean.getTags());
    }

    // -------------------------------------------------------------------------
    // #170: resolveRepeatedWrites and callers unwrap ImmutableCollection views
    // -------------------------------------------------------------------------

    public static class CountingTargetBean {
        private String storedName;
        private int age;
        int nameWrites;

        public String getName() {
            return storedName;
        }

        public void setName(final String name) {
            this.storedName = name;
            this.nameWrites++;
        }

        public int getAge() {
            return age;
        }

        public void setAge(final int age) {
            this.age = age;
        }
    }

    @Test
    public void testResolveRepeatedWritesUnwrapsImmutableCollectionViews() {
        final Collection<String> wrappedCopies = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "name"));
        final Multiset<String> hugeMultiset = new Multiset<>();
        hugeMultiset.add("name", Integer.MAX_VALUE);
        hugeMultiset.add("age", Integer.MAX_VALUE);
        final Collection<String> wrappedMultiset = ImmutableCollection.wrap(hugeMultiset);

        // mapsToBeans and newRandomBeanList validate in O(distinct) without expanding occurrences.
        assertTrue(Beans.mapsToBeans(List.of(), wrappedCopies, CountingTargetBean.class).isEmpty());
        assertTrue(Beans.mapsToBeans(List.of(), wrappedMultiset, CountingTargetBean.class).isEmpty());
        assertTrue(Beans.newRandomBeanList(CountingTargetBean.class, wrappedCopies, 0).isEmpty());
        assertTrue(Beans.newRandomBeanList(CountingTargetBean.class, wrappedMultiset, 0).isEmpty());

        // Invalid property inside wrapped huge nCopies / Multiset fails fast in O(distinct) without OOM.
        final CountingTargetBean bean = new CountingTargetBean();
        final Collection<String> wrappedBogusCopies = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "bogus"));
        final Multiset<String> hugeBogusMultiset = new Multiset<>();
        hugeBogusMultiset.add("bogus", Integer.MAX_VALUE);
        final Collection<String> wrappedBogusMultiset = ImmutableCollection.wrap(hugeBogusMultiset);

        assertThrows(IllegalArgumentException.class, () -> Beans.mapsToBeans(List.of(), wrappedBogusCopies, CountingTargetBean.class));
        assertThrows(IllegalArgumentException.class, () -> Beans.mapsToBeans(List.of(), wrappedBogusMultiset, CountingTargetBean.class));
        assertThrows(IllegalArgumentException.class, () -> Beans.randomize(bean, wrappedBogusCopies));
        assertThrows(IllegalArgumentException.class, () -> Beans.randomize(bean, wrappedBogusMultiset));
        assertThrows(IllegalArgumentException.class, () -> Beans.clearProps(bean, wrappedBogusCopies));
        assertThrows(IllegalArgumentException.class, () -> Beans.clearProps(bean, wrappedBogusMultiset));

        // Moderate wrapped counts still execute the exact requested number of writes.
        final Multiset<String> smallMultiset = new Multiset<>();
        smallMultiset.add("name", 12);
        final Collection<String> wrappedSmallMultiset = ImmutableCollection.wrap(smallMultiset);

        bean.setName("initial");
        bean.nameWrites = 0;
        Beans.clearProps(bean, wrappedSmallMultiset);
        assertNull(bean.getName());
        assertEquals(12, bean.nameWrites);

        bean.nameWrites = 0;
        Beans.randomize(bean, ImmutableCollection.wrap(Collections.nCopies(4, "name")));
        assertEquals(4, bean.nameWrites);

        final List<CountingTargetBean> mapped = Beans.mapsToBeans(List.of(Map.<String, Object> of("name", "alice")),
                ImmutableCollection.wrap(Collections.nCopies(3, "name")), CountingTargetBean.class);
        assertEquals(1, mapped.size());
        assertEquals("alice", mapped.getFirst().getName());
        assertEquals(3, mapped.getFirst().nameWrites);
    }

    // -------------------------------------------------------------------------
    // #235: putAllIf(map, map, filter) skips snapshotting non-reordering JDK maps
    // -------------------------------------------------------------------------

    private enum SampleKey {
        ONE, TWO, THREE
    }

    @Test
    public void testPutAllIfSelfCopySkipsSnapshotOnStandardNonReorderingMaps() {
        final HashMap<Integer, Integer> hashMap = new HashMap<>();
        final TreeMap<Integer, Integer> treeMap = new TreeMap<>();
        final ConcurrentHashMap<Integer, Integer> chm = new ConcurrentHashMap<>();
        final ConcurrentSkipListMap<Integer, Integer> cslm = new ConcurrentSkipListMap<>();
        final IdentityHashMap<Integer, Integer> ihm = new IdentityHashMap<>();
        final Hashtable<Integer, Integer> hashtable = new Hashtable<>();
        for (int i = 0; i < 100; i++) {
            final Integer k = Integer.valueOf(i);
            hashMap.put(k, i);
            treeMap.put(k, i);
            chm.put(k, i);
            cslm.put(k, i);
            ihm.put(k, i);
            hashtable.put(k, i);
        }
        final EnumMap<SampleKey, Integer> enumMap = new EnumMap<>(SampleKey.class);
        enumMap.put(SampleKey.ONE, 1);
        enumMap.put(SampleKey.TWO, 2);

        for (final Map<Integer, Integer> m : List.of(hashMap, treeMap, chm, cslm, ihm, hashtable)) {
            final AtomicInteger seen = new AtomicInteger();
            assertTrue(Maps.putAllIf(m, m, (k, v) -> {
                seen.incrementAndGet();
                return true;
            }));
            assertEquals(100, seen.get());
            assertEquals(100, m.size());
        }
        assertTrue(Maps.putAllIf(enumMap, enumMap, (k, v) -> true));
        assertEquals(2, enumMap.size());

        // Access-ordered LinkedHashMap must still snapshot so self-put does not throw CME and updates order properly.
        final LinkedHashMap<String, Integer> accessOrdered = new LinkedHashMap<>(8, 0.75f, true);
        accessOrdered.put("a", 1);
        accessOrdered.put("b", 2);
        accessOrdered.put("c", 3);
        assertTrue(Maps.putAllIf(accessOrdered, accessOrdered, (k, v) -> "a".equals(k)));
        assertEquals(List.of("b", "c", "a"), new ArrayList<>(accessOrdered.keySet()));

        // Allocation check: snapshotting 50,000 entries allocates > 1.5 MiB (ArrayList + 50k ImmutableEntry);
        // iterating entrySet() directly allocates O(1) extra space.
        final HashMap<Integer, Integer> largeHash = new HashMap<>(65536);
        final TreeMap<Integer, Integer> largeTree = new TreeMap<>();
        for (int i = 0; i < 50_000; i++) {
            largeHash.put(i, i);
            largeTree.put(i, i);
        }

        if (ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean mx && mx.isThreadAllocatedMemorySupported()
                && mx.isThreadAllocatedMemoryEnabled()) {
            // Warm up
            assertTrue(Maps.putAllIf(largeHash, largeHash, (k, v) -> true));
            assertTrue(Maps.putAllIf(largeTree, largeTree, (k, v) -> true));

            final long beforeHash = mx.getCurrentThreadAllocatedBytes();
            assertTrue(Maps.putAllIf(largeHash, largeHash, (k, v) -> true));
            final long allocatedHash = mx.getCurrentThreadAllocatedBytes() - beforeHash;
            assertTrue(allocatedHash < 500_000, "HashMap self-putAllIf unexpectedly snapshotted: allocated " + allocatedHash + " bytes");

            final long beforeTree = mx.getCurrentThreadAllocatedBytes();
            assertTrue(Maps.putAllIf(largeTree, largeTree, (k, v) -> true));
            final long allocatedTree = mx.getCurrentThreadAllocatedBytes() - beforeTree;
            assertTrue(allocatedTree < 500_000, "TreeMap self-putAllIf unexpectedly snapshotted: allocated " + allocatedTree + " bytes");
        }
    }
}
