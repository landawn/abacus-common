package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.annotation.Entity;
import com.landawn.abacus.parser.ParserUtil;

@Tag("unit")
public class BeanConversionGraphTest {
    public static class Child {
        public String name = "inner";
    }

    public static class Base<T> {
        public T node;
        public List<T> group;

        private String name = "outer";

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }
    }

    public static class Node extends Base<Child> {
    }

    public static class Group extends Base<Child> {
    }

    public static class Generic<T> extends Base<T> {
        public T generic;
    }

    public static class Branch {
        public Branch child;
        public String text;
        public Holder<String> held;
    }

    public static class Siblings {
        public Child left;
        public Child right;
    }

    public static class CountedChild {
        private static final AtomicInteger creations = new AtomicInteger();
        public String name = "keep";

        public CountedChild() {
            creations.incrementAndGet();
        }
    }

    @Entity
    public static class GetterParent {
        public String before = "before";
        private CountedChild backing;

        public CountedChild getComputed() {
            return backing;
        }
    }

    public record ImmutableChild(String value) {
    }

    public static class Container<T> {
        public List<T> items;
    }

    public static class ImmutableChildren extends Container<ImmutableChild> {
    }

    @Test
    public void aMissingReadOnlyIntermediateIsRejectedBeforeEarlierClearsOrChildConstruction() {
        final GetterParent root = new GetterParent();
        final ParserUtil.BeanInfo info = Beans.getBeanInfo(GetterParent.class);
        assertEquals(2, info.getPropInfoChain("computed.name").size());
        final int before = CountedChild.creations.get();

        assertThrows(UnsupportedOperationException.class, () -> Beans.clearProps(root, "before", "computed.name"));
        assertEquals("before", root.before);
        assertThrows(UnsupportedOperationException.class, () -> info.setPropValue(root, "computed.name", "new", true));
        assertThrows(UnsupportedOperationException.class, () -> info.setPropValue(root, "computed.name", "new", false));
        assertEquals(before, CountedChild.creations.get());
        assertFalse(info.setPropValue(root, "computed.absent", "new", true));

        root.backing = new CountedChild();
        Beans.clearProps(root, "before", "computed.name");
        assertNull(root.before);
        assertNull(root.backing.name);
        assertTrue(info.setPropValue(root, "computed.name", "new", true));
        assertEquals("new", root.backing.name);
    }

    @Test
    public void dottedMissesKeepEmptySegmentsAndHonorTheLongestTypedPrefix() {
        final Branch branch = new Branch();
        branch.text = "keep";
        final String suffix = "missing.".repeat(1200) + "tail";

        for (final String path : List.of(".text", "child.", "child..text", "child. " + suffix, suffix)) {
            assertTrue(Beans.getBeanInfo(Branch.class).getPropInfoChain(path).isEmpty());
            assertFalse(Beans.getPropValueIfPresent(branch, path).isPresent());
            assertThrows(IllegalArgumentException.class, () -> Beans.clearProps(branch, "text", path));
            assertThrows(IllegalArgumentException.class, () -> Beans.mapToBean(Map.of(path, 1), false, Branch.class));
        }

        assertEquals("keep", branch.text);
        assertNull(branch.child);
        final ImmutableChildren children = new ImmutableChildren();
        for (final String path : List.of("items.", "items.." + suffix, "items." + suffix)) {
            assertThrows(UnsupportedOperationException.class, () -> Beans.clearProps(children, path));
            assertThrows(UnsupportedOperationException.class, () -> Beans.mapToBean(Map.of(path, 1), false, ImmutableChildren.class));
            assertNull(Beans.mapToBean(Map.of(path, 1), true, ImmutableChildren.class).items);
        }
    }

    @Test
    public void aliasResolutionValidatesEachArgumentBeforeLookup() {
        assertThrows(IllegalArgumentException.class, () -> Beans.resolvePropInfoAlias(null, "name", Map.of()));
        assertThrows(IllegalArgumentException.class, () -> Beans.resolvePropInfoAlias(Node.class, null, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> Beans.resolvePropInfoAlias(Node.class, "name", null));
        assertNull(Beans.resolvePropInfoAlias(Node.class, "name", Map.of()));
    }

    @Test
    public void inheritedBindingsDisambiguateDottedPathsAndClassQualifiedNames() {
        for (final Class<?> type : List.of(Node.class, Group.class)) {
            final String path = type == Node.class ? "node.name" : "group.name";
            assertNull(Beans.getPropGetter(type, path));
            assertNull(Beans.getPropField(type, path));
            assertNull(Beans.getPropSetter(type, path));
            assertNull(Beans.getBeanInfo(type).getPropInfo(path));
            assertEquals(2, Beans.getBeanInfo(type).getPropInfoChain(path).size());
        }

        final Node node = Beans.mapToBean(Map.of("node.name", "nested"), Node.class);
        assertEquals("outer", node.getName());
        assertEquals("nested", node.node.name);
        assertEquals("nested", Beans.getPropValue(node, "node.name"));

        final Group group = Beans.mapToBean(Map.of("group.name", "nested"), List.of("group.name"), Group.class);
        assertEquals("outer", group.getName());
        assertEquals("nested", group.group.getFirst().name);
    }

    @Test
    public void parameterizedMetadataDoesNotReuseRawClassAliases() {
        final ParserUtil.BeanInfo raw = Beans.getBeanInfo(Generic.class);
        assertEquals("name", raw.getPropInfo("generic.name").name);

        final ParserUtil.BeanInfo resolved = Beans.getBeanInfo(new TypeReference<Generic<Child>>() {
        }.reflectType());
        assertNull(resolved.getPropInfo("generic.name"));
        assertEquals(2, resolved.getPropInfoChain("generic.name").size());
        assertEquals("name", raw.getPropInfo("generic.name").name);
    }

    @Test
    public void nestedHolderDefaultsDistinguishUnreachableAndPresentNull() {
        final Branch root = new Branch();
        final Holder<String> missing = Beans.getPropValue(root, "child.held");
        assertNull(missing.value());
        assertFalse(Beans.getPropValueIfPresent(root, "child.held").isPresent());

        root.child = new Branch();
        final Holder<String> presentNull = Beans.getPropValue(root, "child.held");
        assertNotSame(missing, presentNull);
        assertNull(presentNull.value());
        assertTrue(Beans.getPropValueIfPresent(root, "child.held").isPresent());

        root.child.held = Holder.of("live");
        Beans.clearProps(root, "child.held");
        assertNull(root.child.held.value());
        root.held = Holder.of("live");
        Beans.clearAllProps(root);
        assertNull(root.held.value());
    }

    @Test
    public void nestingLimitIsCheckedBeforeEnteringAnotherRecursiveFrame() {
        final Branch root = new Branch();
        Branch cursor = root;
        final Map<String, Object> source = new HashMap<>();
        Map<String, Object> parent = source;

        for (int i = 0; i < 512; i++) {
            cursor.child = new Branch();
            cursor = cursor.child;
            final Map<String, Object> nested = new HashMap<>();
            parent.put("child", nested);
            parent = nested;
        }

        cursor.text = "leaf";
        assertEquals("leaf", Beans.beanToFlatMap(root).get("child.".repeat(512) + "text"));
        assertEquals(1, Beans.deepBeanToMap(root).size());
        assertNotNull(Beans.mapToBean(source, Branch.class).child);

        cursor.child = new Branch();
        parent.put("child", Map.of("text", "too deep"));
        assertThrows(IllegalArgumentException.class, () -> Beans.deepBeanToMap(root));
        assertThrows(IllegalArgumentException.class, () -> Beans.beanToFlatMap(root));
        assertThrows(IllegalArgumentException.class, () -> Beans.mapToBean(source, Branch.class));

        // The identity guard must have released every ancestor on this worker.
        root.child = null;
        root.text = "again";
        assertEquals(Map.of("text", "again"), Beans.deepBeanToMap(root));
        assertEquals(Map.of("text", "again"), Beans.beanToFlatMap(root));
    }

    @Test
    public void deepMapFactoriesCannotLinkAChildBackToItsParentOrSibling() {
        final Siblings bean = new Siblings();
        bean.left = new Child();
        bean.right = bean.left;
        final Map<String, Object> root = new LinkedHashMap<>();
        assertThrows(IllegalArgumentException.class, () -> Beans.deepBeanToMap(bean, size -> root));
        assertTrue(root.isEmpty());

        final Map<String, Object> reused = new LinkedHashMap<>();
        final AtomicInteger calls = new AtomicInteger();
        final IntFunction<Map<String, Object>> supplier = size -> calls.getAndIncrement() == 0 ? new LinkedHashMap<>() : reused;
        assertThrows(IllegalArgumentException.class, () -> Beans.deepBeanToMap(bean, List.of("left", "right"), supplier));
        calls.set(0);
        assertThrows(IllegalArgumentException.class, () -> Beans.mapBuilder(bean).deep().toMap(supplier));

        final Map<String, Object> result = Beans.deepBeanToMap(bean, LinkedHashMap::new);
        assertNotSame(result.get("left"), result.get("right"));
        assertEquals(result.get("left"), result.get("right"));
    }

    public static class SimilarNames {
        public String fooBar = "first";
        public String foo_bar = "second";
    }

    public static class NestedNames {
        public SimilarNames group = new SimilarNames();
    }

    @Test
    public void compactSelectionsStayInFirstOccurrenceOrderWithoutExpandingMultiplicity() {
        final SimilarNames names = new SimilarNames();
        final List<String> repeated = Collections.nCopies(Integer.MAX_VALUE, "fooBar");
        assertEquals(Map.of("fooBar", "first"), Beans.mapBuilder(names).select(repeated).toMap());

        final Multiset<String> keys = new Multiset<>(LinkedHashMap.class);
        keys.add("foo_bar", 100_000);
        keys.add("getFooBar", 3);
        keys.add("fooBar", 2);
        final Beans.BeanMapBuilder builder = Beans.mapBuilder(names).select(keys);
        final List<String> order = List.of("foo_bar", "fooBar");
        assertEquals(order, List.copyOf(Beans.beanToMap(names, keys).keySet()));
        assertEquals(order, List.copyOf(Beans.deepBeanToMap(names, keys).keySet()));
        assertEquals(order, List.copyOf(Beans.beanToFlatMap(names, keys).keySet()));
        assertNull(Beans.mapToBean(null, keys, SimilarNames.class));

        final AtomicInteger calls = new AtomicInteger();
        Beans.mergeInto(names, names, keys, (left, right) -> {
            calls.incrementAndGet();
            return right;
        });
        assertEquals(2, calls.get());
        keys.add("unknown");
        assertThrows(IllegalArgumentException.class, () -> Beans.beanToMap(names, keys));
        assertThrows(IllegalArgumentException.class, () -> Beans.mapToBean(null, keys, SimilarNames.class));
        keys.clear();
        assertEquals(order, List.copyOf(builder.toMap().keySet()));
    }

    @Test
    public void exclusionsUseTheSuppliedSetForNamesAndCanonicalPropertiesForConversions() {
        final SimilarNames names = new SimilarNames();
        final Set<String> folded = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        folded.add("FOOBAR");
        assertEquals(List.of("foo_bar"), Beans.getPropNames(SimilarNames.class, folded));

        final Set<String> excluded = new HashSet<>();
        excluded.add(null);
        excluded.add("missing");
        assertEquals(Beans.beanToMap(names), Beans.beanToMap(names, true, excluded));
        excluded.add("getFooBar");
        assertEquals(Map.of("foo_bar", "second"), Beans.beanToMap(names, true, excluded));
        assertEquals(Map.of("foo_bar", "second"), Beans.mapBuilder(names).exclude(excluded).toMap());
    }

    @Test
    public void convertedPropertyNamesCannotSilentlyOverwriteASibling() {
        final SimilarNames names = new SimilarNames();
        final NamingPolicy policy = NamingPolicy.SNAKE_CASE;
        final List<String> both = List.of("fooBar", "foo_bar");
        assertEquals(2, Beans.beanToMap(names).size());
        assertThrows(IllegalArgumentException.class, () -> Beans.beanToMap(names, false, null, policy));
        assertThrows(IllegalArgumentException.class, () -> Beans.beanToMap(names, both, policy, new LinkedHashMap<>()));
        assertThrows(IllegalArgumentException.class, () -> Beans.deepBeanToMap(names, both, policy, new LinkedHashMap<>()));
        assertThrows(IllegalArgumentException.class, () -> Beans.beanToFlatMap(names, both, policy, new LinkedHashMap<>()));
        assertThrows(IllegalArgumentException.class, () -> Beans.mapBuilder(names).naming(policy).toMap());
        assertThrows(IllegalArgumentException.class, () -> Beans.mapBuilder(new NestedNames()).deep().naming(policy).toMap());
        assertThrows(IllegalArgumentException.class, () -> Beans.mapBuilder(new NestedNames()).flat().naming(policy).toMap());

        // Only actually selected properties compete. Existing destination entries may be replaced.
        final Map<String, Object> existing = new LinkedHashMap<>(Map.of("foo_bar", "old"));
        Beans.beanToMap(names, List.of("fooBar", "getFooBar"), policy, existing);
        assertEquals(Map.of("foo_bar", "first"), existing);
        names.fooBar = null;
        assertEquals(Map.of("foo_bar", "second"), Beans.beanToMap(names, true, null, policy));
    }

    @Test
    public void aStagedMergeReadsSourceOnceAndUsesCurrentTargetValues() {
        final SimilarNames names = new SimilarNames();
        Beans.mergeInto(names, names, List.of("fooBar", "getFooBar", "foo_bar"), key -> "fooBar", (left, right) -> right + "+" + left);
        assertEquals("first+first+second", names.fooBar);
        assertEquals("second", names.foo_bar);
    }
}
