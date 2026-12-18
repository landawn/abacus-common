package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringWriter;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import javax.xml.namespace.QName;

import org.apache.avro.Schema;
import org.apache.avro.file.DataFileWriter;
import org.apache.avro.generic.GenericData;
import org.apache.avro.generic.GenericDatumWriter;
import org.apache.avro.generic.GenericRecord;
import org.apache.avro.util.ClassSecurityValidator;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.Serializer;
import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.io.Output;
import com.landawn.abacus.TestBase;
import com.landawn.abacus.annotation.JsonXmlField;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.parser.discovery.PetMarker;
import com.landawn.abacus.parser.entity.AvroTrustFixed;
import com.landawn.abacus.parser.entity.AvroTrustInnerRecord;
import com.landawn.abacus.parser.entity.AvroTrustOuterRecord;
import com.landawn.abacus.parser.entity.AvroTrustStatus;
import com.landawn.abacus.parser.jaxbbinding.ObjectFactory;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.EntityId;
import com.landawn.abacus.util.IdentityHashSet;
import com.landawn.abacus.util.MapEntity;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.Seid;

import jakarta.xml.bind.JAXBElement;
import jakarta.xml.bind.annotation.XmlElementDecl;
import jakarta.xml.bind.annotation.XmlRegistry;
import jakarta.xml.bind.annotation.XmlRootElement;
import jakarta.xml.bind.annotation.XmlSeeAlso;
import jakarta.xml.bind.annotation.XmlType;

@Tag("unit")
class ParserRegressionFixes20261122Test extends TestBase {

    // ===== Issues #1 & #8 & Deferred-restore regression: Nested Set writes =====

    public static class ChildBean {
        private int count;
        private String note;

        public int getCount() {
            return count;
        }

        public void setCount(final int count) {
            this.count = count;
        }

        public String getNote() {
            return note;
        }

        public void setNote(final String note) {
            this.note = note;
        }

        @Override
        public int hashCode() {
            return Objects.hash(count);
        }

        @Override
        public boolean equals(final Object obj) {
            return obj instanceof ChildBean other && count == other.count;
        }
    }

    public static class DefensiveCopySetHolder {
        // Intentionally named differently from the property so PropInfo MUST invoke setChildren(...)
        // rather than writing directly to a field via reflection.
        private Set<ChildBean> childrenBacking;
        transient boolean setterCalled;

        public Set<ChildBean> getChildren() {
            return childrenBacking;
        }

        public void setChildren(final Set<ChildBean> children) {
            setterCalled = true;
            this.childrenBacking = children == null ? null : new HashSet<>(children);
        }
    }

    public static class ImmutableCopySetHolder {
        private Set<ChildBean> childrenBacking;
        transient boolean setterCalled;

        public Set<ChildBean> getChildren() {
            return childrenBacking;
        }

        public void setChildren(final Set<ChildBean> children) {
            setterCalled = true;
            this.childrenBacking = children == null ? null : Set.copyOf(children);
        }
    }

    public static class NestedDefensiveSetGroup {
        private Set<DefensiveCopySetHolder> groupsBacking;
        transient boolean setterCalled;

        public Set<DefensiveCopySetHolder> getGroups() {
            return groupsBacking;
        }

        public void setGroups(final Set<DefensiveCopySetHolder> groups) {
            setterCalled = true;
            this.groupsBacking = groups == null ? null : new HashSet<>(groups);
        }
    }

    public static class FailingChildrenSetterParent {
        private int id;
        private Set<ChildBean> childrenBacking;

        public int getId() {
            return id;
        }

        public void setId(final int id) {
            this.id = id;
        }

        public Set<ChildBean> getChildren() {
            return childrenBacking;
        }

        public void setChildren(final Set<ChildBean> children) {
            throw new IllegalStateException("setter rejected children");
        }

        @Override
        public int hashCode() {
            return Objects.hash(id);
        }

        @Override
        public boolean equals(final Object obj) {
            return obj instanceof FailingChildrenSetterParent other && id == other.id;
        }
    }

    public static class FailingParentSetRoot {
        private Set<FailingChildrenSetterParent> parents = new HashSet<>();

        public Set<FailingChildrenSetterParent> getParents() {
            return parents;
        }

        public void setParents(final Set<FailingChildrenSetterParent> parents) {
            this.parents = parents;
        }
    }

    public static class ExistingSetHolder {
        private Set<ChildBean> children = new HashSet<>();

        public Set<ChildBean> getChildren() {
            return children;
        }

        public void setChildren(final Set<ChildBean> children) {
            this.children = children;
        }
    }

    @Test
    void testNestedSetWriteWithDefensiveCopySetter() {
        final DefensiveCopySetHolder holder = new DefensiveCopySetHolder();
        final ParserUtil.BeanInfo beanInfo = ParserUtil.getBeanInfo(DefensiveCopySetHolder.class);

        assertTrue(beanInfo.setPropValue(holder, "children.count", 7, false));
        assertTrue(holder.setterCalled, "Setter must be invoked rather than direct field write");
        assertNotNull(holder.getChildren());
        assertEquals(1, holder.getChildren().size());

        final ChildBean expected = new ChildBean();
        expected.setCount(7);
        assertTrue(holder.getChildren().contains(expected));

        // Unmodifiable Set.copyOf defensive copy setter
        final ImmutableCopySetHolder immutableHolder = new ImmutableCopySetHolder();
        final ParserUtil.BeanInfo immutableInfo = ParserUtil.getBeanInfo(ImmutableCopySetHolder.class);
        assertTrue(immutableInfo.setPropValue(immutableHolder, "children.count", 11, false));
        assertTrue(immutableHolder.setterCalled);
        assertNotNull(immutableHolder.getChildren());
        assertEquals(1, immutableHolder.getChildren().size());
        final ChildBean expected11 = new ChildBean();
        expected11.setCount(11);
        assertTrue(immutableHolder.getChildren().contains(expected11));

        // Two-level nested Set with defensive-copy setters at both levels
        final NestedDefensiveSetGroup root = new NestedDefensiveSetGroup();
        final ParserUtil.BeanInfo groupInfo = ParserUtil.getBeanInfo(NestedDefensiveSetGroup.class);
        assertTrue(groupInfo.setPropValue(root, "groups.children.count", 23, false));
        assertTrue(root.setterCalled);
        assertNotNull(root.getGroups());
        assertEquals(1, root.getGroups().size());
        final DefensiveCopySetHolder inner = root.getGroups().iterator().next();
        assertTrue(inner.setterCalled);
        assertNotNull(inner.getChildren());
        assertEquals(1, inner.getChildren().size());
        assertEquals(23, inner.getChildren().iterator().next().getCount());
    }

    @Test
    void testNestedSetWriteRehashesExistingChildAndRestoresOnInnerSetterFailure() {
        final ExistingSetHolder holder = new ExistingSetHolder();
        final ChildBean existing = new ChildBean();
        existing.setCount(1);
        holder.getChildren().add(existing);

        final ParserUtil.BeanInfo beanInfo = ParserUtil.getBeanInfo(ExistingSetHolder.class);
        assertTrue(beanInfo.setPropValue(holder, "children.count", 42, false));
        assertEquals(42, existing.getCount());
        assertTrue(holder.getChildren().contains(existing), "HashSet lookup must still find mutated child");

        // LinkedHashSet preserves leading position when mutating the first child
        final LinkedHashSet<ChildBean> linked = new LinkedHashSet<>();
        final ChildBean first = new ChildBean();
        first.setCount(10);
        final ChildBean second = new ChildBean();
        second.setCount(20);
        linked.add(first);
        linked.add(second);
        holder.setChildren(linked);

        assertTrue(beanInfo.setPropValue(holder, "children.count", 99, false));
        assertTrue(linked.contains(first));
        assertEquals(List.of(first, second), List.copyOf(linked));

        // Failing leaf write must not drop the existing child from the Set
        assertThrows(RuntimeException.class, () -> beanInfo.setPropValue(holder, "children.count", "not-an-int", false));
        assertEquals(2, linked.size());
        assertTrue(linked.contains(first));

        // Failing deferred inner setter (parents.children.count) must STILL restore the outer existing parent!
        final FailingParentSetRoot parentRoot = new FailingParentSetRoot();
        final FailingChildrenSetterParent parent = new FailingChildrenSetterParent();
        parent.setId(5);
        parentRoot.getParents().add(parent);
        final ParserUtil.BeanInfo parentRootInfo = ParserUtil.getBeanInfo(FailingParentSetRoot.class);
        assertThrows(IllegalStateException.class, () -> parentRootInfo.setPropValue(parentRoot, "parents.children.count", 7, false));
        assertEquals(1, parentRoot.getParents().size(), "Outer existing parent must not be dropped when inner deferred setter throws");
        assertTrue(parentRoot.getParents().contains(parent));

        // CopyOnWriteArraySet is mutable (snapshot iterator rejects iter.remove()):
        // - single-element update succeeds
        final CopyOnWriteArraySet<ChildBean> cowSet = new CopyOnWriteArraySet<>();
        final ChildBean cowChild = new ChildBean();
        cowChild.setCount(0);
        cowSet.add(cowChild);
        holder.setChildren(cowSet);
        assertTrue(beanInfo.setPropValue(holder, "children.count", 7, false));
        assertEquals(7, cowChild.getCount());
        assertTrue(cowSet.contains(cowChild));

        // - consecutive writes to children.note on [1, 2] keep order [1, 2] and update child 1 both times;
        //   a failing write also preserves [1, 2] order
        final CopyOnWriteArraySet<ChildBean> cowOrderSet = new CopyOnWriteArraySet<>();
        final ChildBean o1 = new ChildBean();
        o1.setCount(1);
        final ChildBean o2 = new ChildBean();
        o2.setCount(2);
        cowOrderSet.add(o1);
        cowOrderSet.add(o2);
        holder.setChildren(cowOrderSet);

        assertTrue(beanInfo.setPropValue(holder, "children.note", "first", false));
        assertEquals(List.of(o1, o2), List.copyOf(cowOrderSet));
        assertEquals("first", o1.getNote());
        assertEquals(null, o2.getNote());

        assertTrue(beanInfo.setPropValue(holder, "children.note", "second", false));
        assertEquals(List.of(o1, o2), List.copyOf(cowOrderSet));
        assertEquals("second", o1.getNote());
        assertEquals(null, o2.getNote());

        assertThrows(RuntimeException.class, () -> beanInfo.setPropValue(holder, "children.count", "not-an-int", false));
        assertEquals(List.of(o1, o2), List.copyOf(cowOrderSet));

        // - mutating one child to equal an existing sibling preserves Set uniqueness AND retains the existing sibling's state
        final CopyOnWriteArraySet<ChildBean> cowDupSet = new CopyOnWriteArraySet<>();
        final ChildBean c1 = new ChildBean();
        c1.setCount(1);
        c1.setNote("discard");
        final ChildBean c2 = new ChildBean();
        c2.setCount(2);
        c2.setNote("keep");
        cowDupSet.add(c1);
        cowDupSet.add(c2);
        holder.setChildren(cowDupSet);
        assertTrue(beanInfo.setPropValue(holder, "children.count", 2, false));
        assertEquals(1, cowDupSet.size(), "CopyOnWriteArraySet must not retain duplicate equal elements");
        assertSame(c2, cowDupSet.iterator().next(), "Existing sibling and its non-key state must be retained on collision");
        assertEquals("keep", cowDupSet.iterator().next().getNote());

        // - leading null in CopyOnWriteArraySet appends replacement and removes null without disturbing existing
        //   elements (Option B), while an insertion-ordered LinkedHashSet replaces at index 0; on key collision with an
        //   existing sibling, the existing sibling (and its note) is retained
        final CopyOnWriteArraySet<ChildBean> cowNullSet = new CopyOnWriteArraySet<>();
        final ChildBean tailChild = new ChildBean();
        tailChild.setCount(10);
        tailChild.setNote("keep-tail");
        cowNullSet.add(null);
        cowNullSet.add(tailChild);
        holder.setChildren(cowNullSet);
        assertTrue(beanInfo.setPropValue(holder, "children.count", 20, false));
        assertEquals(2, cowNullSet.size());
        assertFalse(cowNullSet.contains(null));
        final ChildBean expected20 = new ChildBean();
        expected20.setCount(20);
        assertEquals(List.of(tailChild, expected20), List.copyOf(cowNullSet));
        assertTrue(beanInfo.setPropValue(holder, "children.note", "next-write", false));
        final Iterator<ChildBean> cowNullIter = cowNullSet.iterator();
        assertEquals("next-write", cowNullIter.next().getNote(), "Subsequent write targets current head element (tailChild)");
        assertEquals(null, cowNullIter.next().getNote());

        final LinkedHashSet<ChildBean> linkedNullSet = new LinkedHashSet<>();
        final ChildBean linkedTail = new ChildBean();
        linkedTail.setCount(10);
        linkedTail.setNote("keep-tail");
        linkedNullSet.add(null);
        linkedNullSet.add(linkedTail);
        holder.setChildren(linkedNullSet);
        assertTrue(beanInfo.setPropValue(holder, "children.count", 20, false));
        assertEquals(List.of(expected20, linkedTail), List.copyOf(linkedNullSet), "LinkedHashSet must keep leading-null replacement at index 0");
        assertTrue(beanInfo.setPropValue(holder, "children.note", "head-note", false));
        final Iterator<ChildBean> linkedNullIter = linkedNullSet.iterator();
        assertEquals("head-note", linkedNullIter.next().getNote());
        assertEquals("keep-tail", linkedNullIter.next().getNote());

        final CopyOnWriteArraySet<ChildBean> cowNullCollisionSet = new CopyOnWriteArraySet<>();
        final ChildBean cowSibling = new ChildBean();
        cowSibling.setCount(2);
        cowSibling.setNote("keep");
        cowNullCollisionSet.add(null);
        cowNullCollisionSet.add(cowSibling);
        holder.setChildren(cowNullCollisionSet);
        assertTrue(beanInfo.setPropValue(holder, "children.count", 2, false));
        assertEquals(1, cowNullCollisionSet.size());
        assertSame(cowSibling, cowNullCollisionSet.iterator().next());
        assertEquals("keep", cowNullCollisionSet.iterator().next().getNote());

        // - LinkedHashSet and Collections.synchronizedSet(new LinkedHashSet<>(...)):
        //   1) leading-null collision retains existing sibling's note
        //   2) existing-element collision retains existing sibling's note
        //   3) consecutive writes and failing writes preserve [1, 2] iteration order on synchronized LinkedHashSet
        for (final boolean syncWrapped : new boolean[] { false, true }) {
            final Set<ChildBean> nullCollisionSet = syncWrapped ? Collections.synchronizedSet(new LinkedHashSet<>()) : new LinkedHashSet<>();
            final ChildBean keptSibling = new ChildBean();
            keptSibling.setCount(2);
            keptSibling.setNote("keep");
            nullCollisionSet.add(null);
            nullCollisionSet.add(keptSibling);
            holder.setChildren(nullCollisionSet);
            assertTrue(beanInfo.setPropValue(holder, "children.count", 2, false));
            assertEquals(1, nullCollisionSet.size());
            assertSame(keptSibling, nullCollisionSet.iterator().next());
            assertEquals("keep", nullCollisionSet.iterator().next().getNote());

            final Set<ChildBean> elemCollisionSet = syncWrapped ? Collections.synchronizedSet(new LinkedHashSet<>()) : new LinkedHashSet<>();
            final ChildBean firstColliding = new ChildBean();
            firstColliding.setCount(1);
            firstColliding.setNote("old");
            final ChildBean secondKept = new ChildBean();
            secondKept.setCount(2);
            secondKept.setNote("keep");
            elemCollisionSet.add(firstColliding);
            elemCollisionSet.add(secondKept);
            holder.setChildren(elemCollisionSet);
            assertTrue(beanInfo.setPropValue(holder, "children.count", 2, false));
            assertEquals(1, elemCollisionSet.size());
            assertSame(secondKept, elemCollisionSet.iterator().next());
            assertEquals("keep", elemCollisionSet.iterator().next().getNote());
        }

        final Set<ChildBean> syncOrderedSet = Collections.synchronizedSet(new LinkedHashSet<>());
        final ChildBean s1 = new ChildBean();
        s1.setCount(1);
        final ChildBean s2 = new ChildBean();
        s2.setCount(2);
        syncOrderedSet.add(s1);
        syncOrderedSet.add(s2);
        holder.setChildren(syncOrderedSet);

        assertTrue(beanInfo.setPropValue(holder, "children.note", "first", false));
        assertEquals(List.of(s1, s2), List.copyOf(syncOrderedSet));
        assertEquals("first", s1.getNote());
        assertEquals(null, s2.getNote());

        assertTrue(beanInfo.setPropValue(holder, "children.note", "second", false));
        assertEquals(List.of(s1, s2), List.copyOf(syncOrderedSet));
        assertEquals("second", s1.getNote());
        assertEquals(null, s2.getNote());

        assertThrows(RuntimeException.class, () -> beanInfo.setPropValue(holder, "children.count", "not-an-int", false));
        assertEquals(List.of(s1, s2), List.copyOf(syncOrderedSet));

        // - Concurrent modifications to CopyOnWriteArraySet while a nested write is in progress must not be overwritten
        final CopyOnWriteArraySet<HookedChildBean> concurrentCowSet = new CopyOnWriteArraySet<>();
        final HookedChildBean h2 = new HookedChildBean(2);
        final HookedChildBean h3 = new HookedChildBean(3);
        final HookedChildBean h1 = new HookedChildBean(1);
        h1.onSetNote = () -> {
            concurrentCowSet.add(h3);
            concurrentCowSet.remove(h2);
        };
        concurrentCowSet.add(h1);
        concurrentCowSet.add(h2);
        final HookedSetHolder hookedHolder = new HookedSetHolder();
        hookedHolder.setChildren(concurrentCowSet);
        final ParserUtil.BeanInfo hookedInfo = ParserUtil.getBeanInfo(HookedSetHolder.class);

        assertTrue(hookedInfo.setPropValue(hookedHolder, "children.note", "updated", false));
        assertEquals("updated", h1.getNote());
        assertEquals(List.of(h1, h3), List.copyOf(concurrentCowSet), "Concurrent add(h3) and remove(h2) must be preserved");

        // Also test concurrent add/remove during leading-null replacement on CopyOnWriteArraySet
        final CopyOnWriteArraySet<HookedChildBean> concurrentNullCowSet = new CopyOnWriteArraySet<>();
        final HookedChildBean n2 = new HookedChildBean(2);
        final HookedChildBean n3 = new HookedChildBean(3);
        concurrentNullCowSet.add(null);
        concurrentNullCowSet.add(n2);
        HookedChildBean.onStaticSetCount = () -> {
            concurrentNullCowSet.add(n3);
            concurrentNullCowSet.remove(n2);
        };
        try {
            hookedHolder.setChildren(concurrentNullCowSet);
            assertTrue(hookedInfo.setPropValue(hookedHolder, "children.count", 1, false));
        } finally {
            HookedChildBean.onStaticSetCount = null;
        }
        assertFalse(concurrentNullCowSet.contains(null));
        assertFalse(concurrentNullCowSet.contains(n2));
        assertTrue(concurrentNullCowSet.contains(n3));
        assertTrue(concurrentNullCowSet.contains(new HookedChildBean(1)));

        // Unmodifiable Set wrappers (HashSet single-level, HashSet multi-level, TreeSet comparator key)
        // must fail fast with UnsupportedOperationException without corrupting backing set membership or ordering.
        final HashSet<ChildBean> backingHashSet = new HashSet<>();
        final ChildBean wrappedChild = new ChildBean();
        wrappedChild.setCount(5);
        backingHashSet.add(wrappedChild);
        holder.setChildren(Collections.unmodifiableSet(backingHashSet));

        assertThrows(UnsupportedOperationException.class, () -> beanInfo.setPropValue(holder, "children.count", 77, false));
        assertEquals(5, wrappedChild.getCount());
        assertTrue(backingHashSet.contains(wrappedChild), "Backing HashSet lookup must remain intact");

        // Multi-level groups.children.count where outer groups Set is unmodifiable
        final HashSet<DefensiveCopySetHolder> backingGroups = new HashSet<>();
        final DefensiveCopySetHolder existingGroup = new DefensiveCopySetHolder();
        backingGroups.add(existingGroup);
        final UnmodifiableGroupsHolder unmodGroupsHolder = new UnmodifiableGroupsHolder(Collections.unmodifiableSet(backingGroups));
        final ParserUtil.BeanInfo unmodGroupsInfo = ParserUtil.getBeanInfo(UnmodifiableGroupsHolder.class);
        assertThrows(UnsupportedOperationException.class, () -> unmodGroupsInfo.setPropValue(unmodGroupsHolder, "groups.children.count", 9, false));
        assertTrue(backingGroups.contains(existingGroup), "Backing outer HashSet lookup must remain intact");

        // Unmodifiable TreeSet whose comparator key (note) does NOT affect hashCode()
        final TreeSet<ChildBean> backingTreeSet = new TreeSet<>(Comparator.comparing(ChildBean::getNote));
        final ChildBean t1 = new ChildBean();
        t1.setCount(1);
        t1.setNote("a");
        final ChildBean t2 = new ChildBean();
        t2.setCount(2);
        t2.setNote("b");
        backingTreeSet.add(t1);
        backingTreeSet.add(t2);
        holder.setChildren(Collections.unmodifiableSet(backingTreeSet));

        assertThrows(UnsupportedOperationException.class, () -> beanInfo.setPropValue(holder, "children.note", "z", false));
        assertEquals("a", t1.getNote());
        assertTrue(backingTreeSet.contains(t1));
        assertTrue(backingTreeSet.contains(t2));
        assertEquals(List.of(t1, t2), List.copyOf(backingTreeSet));
    }

    public static class HookedChildBean {
        static Runnable onStaticSetCount;
        private int countBacking;
        private String noteBacking;
        transient Runnable onSetNote;

        public HookedChildBean() {
        }

        HookedChildBean(final int count) {
            this.countBacking = count;
        }

        public int getCount() {
            return countBacking;
        }

        public void setCount(final int count) {
            if (onStaticSetCount != null) {
                onStaticSetCount.run();
            }
            this.countBacking = count;
        }

        public String getNote() {
            return noteBacking;
        }

        public void setNote(final String note) {
            if (onSetNote != null) {
                onSetNote.run();
            }
            this.noteBacking = note;
        }

        @Override
        public int hashCode() {
            return Objects.hash(countBacking);
        }

        @Override
        public boolean equals(final Object obj) {
            return obj instanceof HookedChildBean other && countBacking == other.countBacking;
        }
    }

    public static class HookedSetHolder {
        private Set<HookedChildBean> children;

        public Set<HookedChildBean> getChildren() {
            return children;
        }

        public void setChildren(final Set<HookedChildBean> children) {
            this.children = children;
        }
    }

    public static class UnmodifiableGroupsHolder {
        private Set<DefensiveCopySetHolder> groups;

        public UnmodifiableGroupsHolder() {
        }

        UnmodifiableGroupsHolder(final Set<DefensiveCopySetHolder> groups) {
            this.groups = groups;
        }

        public Set<DefensiveCopySetHolder> getGroups() {
            return groups;
        }

        public void setGroups(final Set<DefensiveCopySetHolder> groups) {
            this.groups = groups;
        }
    }

    // ===== Issue #2: JSON streaming configured map key/value and element types =====

    @Test
    void testJsonStreamHonorsConfiguredMapAndElementTypes() {
        final JsonParser jp = ParserFactory.createJsonParser();

        // Raw Map elements with configured key & value types
        final JsonDeserConfig mapCfg = JsonDeserConfig.create().setMapKeyType(Integer.class).setMapValueType(Long.class);
        final List<Map<?, ?>> maps = jp.stream("[{\"1\":2}]", mapCfg, Type.<Map<?, ?>> of(Map.class)).toList();
        assertEquals(1, maps.size());
        final Map.Entry<?, ?> entry = maps.get(0).entrySet().iterator().next();
        assertInstanceOf(Integer.class, entry.getKey());
        assertInstanceOf(Long.class, entry.getValue());
        assertEquals(1, entry.getKey());
        assertEquals(2L, entry.getValue());

        // Raw List elements with configured element type
        final JsonDeserConfig listCfg = JsonDeserConfig.create().setElementType(Long.class);
        final List<List<?>> lists = jp.stream("[[2]]", listCfg, Type.<List<?>> of(List.class)).toList();
        assertEquals(1, lists.size());
        assertEquals(1, lists.get(0).size());
        assertInstanceOf(Long.class, lists.get(0).get(0));
        assertEquals(2L, lists.get(0).get(0));

        // Object[] elements with configured element type
        final List<Object[]> arrays = jp.stream("[[2]]", listCfg, Type.of(Object[].class)).toList();
        assertEquals(1, arrays.size());
        assertEquals(1, arrays.get(0).length);
        assertInstanceOf(Long.class, arrays.get(0)[0]);
        assertEquals(2L, arrays.get(0)[0]);
    }

    // ===== Issue #3: Kryo pooled Input (both byte-array and streaming pools) resets variableLengthEncoding =====

    public static final class FixedIntBox {
        final int value;

        FixedIntBox(final int value) {
            this.value = value;
        }
    }

    public static final class DefaultIntBox {
        final int value;

        DefaultIntBox(final int value) {
            this.value = value;
        }
    }

    @Test
    void testKryoPooledInputsResetVariableLengthEncoding() {
        final KryoParser kp = ParserFactory.createKryoParser();
        kp.register(FixedIntBox.class, new Serializer<FixedIntBox>() {
            @Override
            public void write(final Kryo kryo, final Output output, final FixedIntBox object) {
                output.setVariableLengthEncoding(false);
                output.writeInt(object.value);
            }

            @Override
            public FixedIntBox read(final Kryo kryo, final Input input, final Class<? extends FixedIntBox> type) {
                input.setVariableLengthEncoding(false);
                return new FixedIntBox(input.readInt());
            }
        });
        kp.register(DefaultIntBox.class, new Serializer<DefaultIntBox>() {
            @Override
            public void write(final Kryo kryo, final Output output, final DefaultIntBox object) {
                output.writeInt(object.value, true);
            }

            @Override
            public DefaultIntBox read(final Kryo kryo, final Input input, final Class<? extends DefaultIntBox> type) {
                return new DefaultIntBox(input.readInt(true));
            }
        });

        // 1. BorrowedInput pool (String / byte[] path)
        final FixedIntBox fixedRestored = kp.deserialize(kp.serialize(new FixedIntBox(7)), FixedIntBox.class);
        assertEquals(7, fixedRestored.value);

        final DefaultIntBox defaultRestored = kp.deserialize(kp.serialize(new DefaultIntBox(7)), DefaultIntBox.class);
        assertEquals(7, defaultRestored.value);

        // 2. streamingInputPool (InputStream path)
        final ByteArrayOutputStream fixedOut = new ByteArrayOutputStream();
        kp.serialize(new FixedIntBox(13), fixedOut);
        final FixedIntBox streamFixed = kp.deserialize(new ByteArrayInputStream(fixedOut.toByteArray()), FixedIntBox.class);
        assertEquals(13, streamFixed.value);

        final ByteArrayOutputStream defaultOut = new ByteArrayOutputStream();
        kp.serialize(new DefaultIntBox(19), defaultOut);
        final DefaultIntBox streamDefault = kp.deserialize(new ByteArrayInputStream(defaultOut.toByteArray()), DefaultIntBox.class);
        assertEquals(19, streamDefault.value);
    }

    // ===== Issue #4: Independent JSON serialization started inside a getter =====

    public static class ReentrantGetterBean {
        private transient JsonParser parser;
        private transient boolean triggerInner;
        private transient String nameValue = "outer";
        transient String nestedStringJson;
        transient String separateWriterBeforeFlush;
        transient String separateWriterAfterFlush;

        public ReentrantGetterBean() {
        }

        ReentrantGetterBean(final JsonParser parser, final boolean triggerInner) {
            this.parser = parser;
            this.triggerInner = triggerInner;
        }

        public String getName() {
            if (triggerInner) {
                final ReentrantGetterBean innerView = new ReentrantGetterBean(parser, false);
                nestedStringJson = parser.serialize(innerView, JsonSerConfig.create().setCircularReferenceSupported(true));

                final StringWriter sw = new StringWriter();
                final BufferedJsonWriter separateBw = Objectory.createBufferedJsonWriter(sw);
                try {
                    parser.serialize(List.of(4, 5), JsonSerConfig.create().setBracketRootValue(false), separateBw);
                    separateWriterBeforeFlush = sw.toString();
                    separateBw.flush();
                    separateWriterAfterFlush = sw.toString();
                } catch (final IOException e) {
                    throw new RuntimeException(e);
                } finally {
                    Objectory.recycle(separateBw);
                }
            }
            return nameValue;
        }

        public void setName(final String name) {
            this.nameValue = name;
        }
    }

    public static class SameInstanceReentrantBean {
        private transient JsonParser parser;
        private transient boolean inInner;
        private transient String tagValue = "ok";
        transient String innerSameInstanceJson;

        public SameInstanceReentrantBean() {
        }

        SameInstanceReentrantBean(final JsonParser parser) {
            this.parser = parser;
        }

        public String getTag() {
            if (!inInner) {
                inInner = true;
                try {
                    innerSameInstanceJson = parser.serialize(this, JsonSerConfig.create().setCircularReferenceSupported(true));
                } finally {
                    inInner = false;
                }
            }
            return tagValue;
        }

        public void setTag(final String tag) {
            this.tagValue = tag;
        }
    }

    @Test
    void testIndependentJsonSerializationInsideGetterDoesNotInheritOuterState() {
        final JsonParser jp = ParserFactory.createJsonParser();
        final ReentrantGetterBean bean = new ReentrantGetterBean(jp, true);
        final String outerJson = jp.serialize(bean, JsonSerConfig.create().setCircularReferenceSupported(true));

        assertEquals("{\"name\": \"outer\"}", outerJson);
        assertEquals("{\"name\": \"outer\"}", bean.nestedStringJson);
        assertEquals("4, 5", bean.separateWriterBeforeFlush);
        assertEquals("4, 5", bean.separateWriterAfterFlush);

        final SameInstanceReentrantBean same = new SameInstanceReentrantBean(jp);
        final String sameOuter = jp.serialize(same, JsonSerConfig.create().setCircularReferenceSupported(true));
        assertEquals("{\"tag\": \"ok\"}", sameOuter);
        assertEquals("{\"tag\": \"ok\"}", same.innerSameInstanceJson);
    }

    // ===== Issue #5: 17-dimensional array round-trip at root AND as a declared bean property =====

    public static class DeepArrayBean {
        private String[][][][][][][][][][][][][][][][][] deep;

        public String[][][][][][][][][][][][][][][][][] getDeep() {
            return deep;
        }

        public void setDeep(final String[][][][][][][][][][][][][][][][][] deep) {
            this.deep = deep;
        }
    }

    @Test
    void testXmlRoundTrips17DimensionalArrayAtRootAndAsBeanPropertyAcrossBackends() {
        final String[][][][][][][][][][][][][][][][][] arr17 = new String[0][0][0][0][0][0][0][0][0][0][0][0][0][0][0][0][0];
        final Class<?> arr17Class = arr17.getClass();
        final XmlSerConfig xsc = XmlSerConfig.create().setWriteTypeInfo(true);

        final DeepArrayBean bean = new DeepArrayBean();
        bean.setDeep(arr17);

        final XmlParser[] parsers = { new XmlParserImpl(XmlParserType.StAX), new XmlParserImpl(XmlParserType.DOM), new AbacusXmlParserImpl(XmlParserType.StAX),
                new AbacusXmlParserImpl(XmlParserType.DOM), new AbacusXmlParserImpl(XmlParserType.SAX) };

        for (final XmlParser xp : parsers) {
            // Root 17-dim array
            final String rootXml = xp.serialize(arr17, xsc);
            final Object restoredRoot = xp.deserialize(rootXml, arr17Class);
            assertNotNull(restoredRoot);
            assertEquals(arr17Class, restoredRoot.getClass());
            assertEquals(0, Array.getLength(restoredRoot));

            // Untrusted 17-dim attribute that does NOT match caller's targetType remains rejected
            assertThrows(ParsingException.class, () -> xp.deserialize(rootXml, Object.class));

            // Declared 17-dim array bean property
            final String beanXml = xp.serialize(bean, xsc);
            final DeepArrayBean restoredBean = xp.deserialize(beanXml, DeepArrayBean.class);
            assertNotNull(restoredBean);
            assertNotNull(restoredBean.getDeep());
            assertEquals(arr17Class, restoredBean.getDeep().getClass());
            assertEquals(0, restoredBean.getDeep().length);

            // 17-dim array as element of an explicitly typed List
            final List<String[][][][][][][][][][][][][][][][][]> listOf17 = Collections.singletonList(arr17);
            final Type<List<String[][][][][][][][][][][][][][][][][]>> listOf17Type = Type.of("List<String" + "[]".repeat(17) + ">");
            final String listXml = xp.serialize(listOf17, xsc);
            final List<String[][][][][][][][][][][][][][][][][]> restoredList = xp.deserialize(listXml, listOf17Type);
            assertEquals(1, restoredList.size());
            assertEquals(arr17Class, restoredList.get(0).getClass());
            assertEquals(0, restoredList.get(0).length);

            // Nonempty 18-dim array containing an empty 17-dim child array
            final String[][][][][][][][][][][][][][][][][][] arr18 = new String[][][][][][][][][][][][][][][][][][] { arr17 };
            final Class<?> arr18Class = arr18.getClass();
            final String arr18Xml = xp.serialize(arr18, xsc);
            final Object restored18 = xp.deserialize(arr18Xml, arr18Class);
            assertNotNull(restored18);
            assertEquals(arr18Class, restored18.getClass());
            assertEquals(1, Array.getLength(restored18));
            assertEquals(arr17Class, Array.get(restored18, 0).getClass());
        }
    }

    // ===== Issue #6: Avro trust scoped to exact Class identity across ClassLoaders =====

    private static class ChildFirstClassLoader extends ClassLoader {
        private final Set<String> targetNames;

        ChildFirstClassLoader(final ClassLoader parent, final Set<String> targetNames) {
            super(parent);
            this.targetNames = targetNames;
        }

        @Override
        protected Class<?> loadClass(final String name, final boolean resolve) throws ClassNotFoundException {
            if (!targetNames.contains(name)) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                Class<?> c = findLoadedClass(name);
                if (c == null) {
                    final String resource = name.replace('.', '/') + ".class";
                    try (InputStream is = getParent().getResourceAsStream(resource)) {
                        if (is == null) {
                            throw new ClassNotFoundException(name);
                        }
                        final byte[] bytes = is.readAllBytes();
                        c = defineClass(name, bytes, 0, bytes.length);
                    } catch (final IOException e) {
                        throw new ClassNotFoundException(name, e);
                    }
                }
                if (resolve) {
                    resolveClass(c);
                }
                return c;
            }
        }
    }

    @Test
    void testAvroNestedSchemaTrustDoesNotLeakAcrossClassLoaders() throws Exception {
        final ClassSecurityValidator.ClassSecurityPredicate previous = ClassSecurityValidator.getGlobal();
        try {
            // Application predicate rejects everything (including foreign-loader classes with the same name).
            ClassSecurityValidator.setGlobal(cls -> false);

            final AvroParser ap = ParserFactory.createAvroParser();
            final AvroTrustOuterRecord outer = new AvroTrustOuterRecord(new AvroTrustInnerRecord("hi"), AvroTrustStatus.ACTIVE,
                    new AvroTrustFixed(new byte[] { 1, 2, 3, 4 }), null, List.of(), Map.of());
            final String encoded = ap.serialize(outer);
            final AvroTrustOuterRecord restored = ap.deserialize(encoded, AvroTrustOuterRecord.class);
            assertEquals("hi", restored.inner.label.toString());

            final Set<String> nestedNames = Set.of(AvroTrustInnerRecord.class.getName(), AvroTrustStatus.class.getName(), AvroTrustFixed.class.getName());
            final ClassLoader foreignLoader = new ChildFirstClassLoader(AvroTrustInnerRecord.class.getClassLoader(), nestedNames);

            for (final Class<?> appClass : new Class<?>[] { AvroTrustInnerRecord.class, AvroTrustStatus.class, AvroTrustFixed.class }) {
                final Class<?> foreignClass = foreignLoader.loadClass(appClass.getName());
                assertNotSame(appClass, foreignClass);
                assertEquals(appClass.getName(), foreignClass.getName());

                assertTrue(ClassSecurityValidator.getGlobal().isTrusted(appClass));
                assertFalse(ClassSecurityValidator.getGlobal().isTrusted(foreignClass),
                        "Trusting " + appClass.getSimpleName() + " must not trust a different ClassLoader's class with the same binary name");
            }
        } finally {
            ClassSecurityValidator.setGlobal(previous);
        }
    }

    // ===== Issue #7: Duplicate explicit @JsonXmlField(name = ...) rejected =====

    public static class DuplicateNameFieldBean {
        @JsonXmlField(name = "dup")
        private String first;

        @JsonXmlField(name = "dup")
        private String second;

        public String getFirst() {
            return first;
        }

        public void setFirst(final String first) {
            this.first = first;
        }

        public String getSecond() {
            return second;
        }

        public void setSecond(final String second) {
            this.second = second;
        }
    }

    public static class NameCollidesWithAliasBean {
        @JsonXmlField(aliases = { "dup" })
        private String first;

        @JsonXmlField(name = "dup")
        private String second;

        public String getFirst() {
            return first;
        }

        public void setFirst(final String first) {
            this.first = first;
        }

        public String getSecond() {
            return second;
        }

        public void setSecond(final String second) {
            this.second = second;
        }
    }

    @Test
    void testDuplicateExplicitJsonXmlFieldNameIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> ParserUtil.getBeanInfo(DuplicateNameFieldBean.class));
        assertThrows(IllegalArgumentException.class, () -> ParserUtil.getBeanInfo(NameCollidesWithAliasBean.class));
    }

    // ===== Issue #9: Standard XML DOM & StAX honor Optional<Long>, Long, and reject Optional<Runnable> =====

    @Test
    void testStandardXmlPreservesOptionalAndScalarDeclaredPayloadTypes() {
        final String xml = "<list><e type=\"Integer\">7</e></list>";
        final Type<List<Optional<Long>>> jdkOptionalType = Type.of("List<java.util.Optional<Long>>");
        final Type<List<com.landawn.abacus.util.u.Optional<Long>>> abacusOptionalType = Type.of("List<Optional<Long>>");
        final Type<List<Long>> longListType = Type.of("List<Long>");
        final Type<List<Optional<Runnable>>> runnableOptionalType = Type.of("List<java.util.Optional<Runnable>>");

        for (final XmlParser xp : new XmlParser[] { new XmlParserImpl(XmlParserType.StAX), new XmlParserImpl(XmlParserType.DOM) }) {
            final List<Optional<Long>> jdkResult = xp.deserialize(xml, jdkOptionalType);
            assertEquals(1, jdkResult.size());
            assertTrue(jdkResult.get(0).isPresent());
            final Object jdkPayload = jdkResult.get(0).get();
            assertInstanceOf(Long.class, jdkPayload);
            assertEquals(7L, jdkPayload);

            final List<com.landawn.abacus.util.u.Optional<Long>> abacusResult = xp.deserialize(xml, abacusOptionalType);
            assertEquals(1, abacusResult.size());
            assertTrue(abacusResult.get(0).isPresent());
            final Object abacusPayload = abacusResult.get(0).get();
            assertInstanceOf(Long.class, abacusPayload);
            assertEquals(7L, abacusPayload);

            final List<Long> longResult = xp.deserialize(xml, longListType);
            assertEquals(1, longResult.size());
            final Object longElem = longResult.get(0);
            assertInstanceOf(Long.class, longElem);
            assertEquals(7L, longElem);

            // Must NOT fall back to String and smuggle a String into Optional<Runnable>
            assertThrows(RuntimeException.class, () -> xp.deserialize(xml, runnableOptionalType));
        }
    }

    // ===== Issue #10: Standard StAX/DOM do not replace explicit root interface with configured valueType =====

    @Test
    void testStandardXmlDoesNotReplaceExplicitRootInterfaceWithConfiguredValueType() {
        final XmlDeserConfig cfg = XmlDeserConfig.create().setValueType("job", Map.class);
        final XmlParser stax = new XmlParserImpl(XmlParserType.StAX);
        final XmlParser dom = new XmlParserImpl(XmlParserType.DOM);

        assertThrows(ParsingException.class, () -> stax.deserialize("<job><id>1</id></job>", cfg, Runnable.class));
        assertThrows(ParsingException.class, () -> dom.deserialize("<job><id>1</id></job>", cfg, Runnable.class));

        // Open Object.class root on StAX still honors configured valueType
        final Object openStax = stax.deserialize("<job><id>1</id></job>", cfg, Object.class);
        assertInstanceOf(Map.class, openStax);
        assertEquals("1", ((Map<?, ?>) openStax).get("id"));
    }

    // ===== Issue #11 & Perf regression #3: Abacus XML discovery allowlist + candidate caching =====

    @Test
    void testAbacusXmlDiscoverySelectsOnlyAllowlistedSubpackageImplementationAndCachesCandidates() throws Exception {
        final Class<?> sub1Class = com.landawn.abacus.parser.discovery.sub1.PetThing.class;
        final Class<?> sub2Class = com.landawn.abacus.parser.discovery.sub2.PetThing.class;
        final String xml = "<petThing><name>Buddy</name></petThing>";

        for (final Class<?> allowed : new Class<?>[] { sub1Class, sub2Class }) {
            final XmlParser stax = new AbacusXmlParserImpl(XmlParserType.StAX, null, null, Set.of(allowed));
            final XmlParser dom = new AbacusXmlParserImpl(XmlParserType.DOM, null, null, Set.of(allowed));
            final XmlParser sax = new AbacusXmlParserImpl(XmlParserType.SAX, null, null, Set.of(allowed));

            for (final XmlParser xp : new XmlParser[] { stax, dom, sax }) {
                final PetMarker restored = xp.deserialize(xml, PetMarker.class);
                assertSame(allowed, restored.getClass());
                assertEquals("Buddy", restored.getName());
            }
        }

        // Verify the multi-candidate discovery cache retains both PetThing candidates so repeated reads avoid rescanning
        final Field cacheField = AbacusXmlParserImpl.class.getDeclaredField("discoveryCandidatesByPackagePool");
        cacheField.setAccessible(true);
        @SuppressWarnings("unchecked")
        final Map<String, Map<String, List<?>>> candidatePool = (Map<String, Map<String, List<?>>>) cacheField.get(null);
        final Map<String, List<?>> pkgEntries = candidatePool.get("com.landawn.abacus");
        assertNotNull(pkgEntries);
        final List<?> cachedCandidates = pkgEntries.get("petThing");
        assertNotNull(cachedCandidates);
        assertTrue(cachedCandidates.size() >= 2, "Expected both PetThing subpackage implementations cached");

        // Normalized-name fallback when exact-name class (Pet_Thing) is NOT allowlisted while normalized PetThing IS allowlisted
        final String snakeXml = "<pet_thing><name>Luna</name></pet_thing>";
        for (final XmlParser xp : new XmlParser[] { new AbacusXmlParserImpl(XmlParserType.StAX, null, null, Set.of(sub2Class)),
                new AbacusXmlParserImpl(XmlParserType.DOM, null, null, Set.of(sub2Class)),
                new AbacusXmlParserImpl(XmlParserType.SAX, null, null, Set.of(sub2Class)) }) {
            final PetMarker restored = xp.deserialize(snakeXml, PetMarker.class);
            assertSame(sub2Class, restored.getClass());
            assertEquals("Luna", restored.getName());
        }
        final List<?> snakeCandidates = candidatePool.get("com.landawn.abacus").get("pet_thing");
        assertNotNull(snakeCandidates);
        assertTrue(snakeCandidates.size() >= 3, "Expected both exact Pet_Thing and normalized PetThing candidates cached");
    }

    // ===== Issue #12: JSON readNullToEmpty honors configured mapInstanceType for nested nulls =====

    public static class MapPropBean {
        private Map<String, Object> m;

        public Map<String, Object> getM() {
            return m;
        }

        public void setM(final Map<String, Object> m) {
            this.m = m;
        }
    }

    @Test
    void testJsonReadNullToEmptyHonorsConfiguredMapInstanceTypeForNestedNulls() {
        final JsonParser jp = ParserFactory.createJsonParser();
        final JsonDeserConfig cfg = JsonDeserConfig.create().setReadNullToEmpty(true).setMapInstanceType(TreeMap.class);

        final List<Map<String, Object>> list = jp.deserialize("[null,{}]", cfg, Type.of("List<Map<String, Object>>"));
        assertEquals(2, list.size());
        assertInstanceOf(TreeMap.class, list.get(0));
        assertInstanceOf(TreeMap.class, list.get(1));

        final Map<String, Map<String, Object>> nestedMap = jp.deserialize("{\"a\":null,\"b\":{}}", cfg, Type.of("Map<String, Map<String, Object>>"));
        assertInstanceOf(TreeMap.class, nestedMap);
        assertInstanceOf(TreeMap.class, nestedMap.get("a"));
        assertInstanceOf(TreeMap.class, nestedMap.get("b"));

        final MapPropBean bean = jp.deserialize("{\"m\":null}", cfg, MapPropBean.class);
        assertInstanceOf(TreeMap.class, bean.getM());

        // Subclass overriding protected readValue(...) must receive the true nullToEmpty flag
        // and be able to return its own custom map; when delegating to super.readValue(...),
        // it still receives the configured mapInstanceType (TreeMap).
        final AtomicBoolean sawNullToEmptyTrue = new AtomicBoolean();
        final JsonParser customMapSubclass = new JsonParserImpl() {
            @Override
            protected Object readValue(final JsonReader jr, final boolean nullToEmpty, final Type<?> valueType) {
                if (valueType.isMap()) {
                    sawNullToEmptyTrue.set(nullToEmpty);
                    if (nullToEmpty && jr.readValue(valueType) == null) {
                        final Map<String, Object> custom = new LinkedHashMap<>();
                        custom.put("custom", true);
                        return custom;
                    }
                }
                return super.readValue(jr, nullToEmpty, valueType);
            }
        };
        final List<Map<String, Object>> customResult = customMapSubclass.deserialize("[null]", cfg, Type.of("List<Map<String, Object>>"));
        assertTrue(sawNullToEmptyTrue.get(), "Subclass readValue override must receive nullToEmpty=true");
        assertInstanceOf(LinkedHashMap.class, customResult.get(0));
        assertEquals(Boolean.TRUE, customResult.get(0).get("custom"));

        final AtomicBoolean delegatingSawTrue = new AtomicBoolean();
        final JsonParser delegatingSubclass = new JsonParserImpl() {
            @Override
            protected Object readValue(final JsonReader jr, final boolean nullToEmpty, final Type<?> valueType) {
                if (valueType.isMap()) {
                    delegatingSawTrue.set(nullToEmpty);
                }
                return super.readValue(jr, nullToEmpty, valueType);
            }
        };
        final List<Map<String, Object>> delegatingResult = delegatingSubclass.deserialize("[null]", cfg, Type.of("List<Map<String, Object>>"));
        assertTrue(delegatingSawTrue.get());
        assertInstanceOf(TreeMap.class, delegatingResult.get(0));
    }

    // ===== Issue #13: Avro truncation behavior matches documented contract =====

    @Test
    void testAvroTruncationContractForSingleRecordVsCollectionTargets() throws Exception {
        final AvroParser ap = ParserFactory.createAvroParser();
        final Schema schema = new Schema.Parser().parse("{\"type\":\"record\",\"name\":\"Item\",\"fields\":[{\"name\":\"id\",\"type\":\"int\"}]}");
        final AvroDeserConfig cfg = AvroDeserConfig.create().setSchema(schema);

        // Two-block container (explicit sync between blocks) with final sync byte removed
        final ByteArrayOutputStream twoBlockOut = new ByteArrayOutputStream();
        try (DataFileWriter<GenericRecord> writer = new DataFileWriter<>(new GenericDatumWriter<>(schema))) {
            writer.create(schema, twoBlockOut);
            final GenericRecord r1 = new GenericData.Record(schema);
            r1.put("id", 1);
            writer.append(r1);
            writer.sync();
            final GenericRecord r2 = new GenericData.Record(schema);
            r2.put("id", 2);
            writer.append(r2);
            writer.flush();
        }
        final byte[] fullTwoBlocks = twoBlockOut.toByteArray();
        final byte[] truncatedSecondBlock = Arrays.copyOf(fullTwoBlocks, fullTwoBlocks.length - 1);

        // Record-stream collection reads entire container -> fails on truncated second block
        assertThrows(UncheckedIOException.class,
                () -> ap.deserialize(new ByteArrayInputStream(truncatedSecondBlock), cfg, Type.of("List<Map<String, Object>>")));

        // Single-record targets read and validate through the first record without scanning trailing blocks
        final GenericRecord firstRecord = ap.deserialize(new ByteArrayInputStream(truncatedSecondBlock), cfg, GenericRecord.class);
        assertEquals(1, firstRecord.get("id"));
        final Map<?, ?> firstMap = ap.deserialize(new ByteArrayInputStream(truncatedSecondBlock), cfg, Map.class);
        assertEquals(1, firstMap.get("id"));
    }

    // ===== Issue #14: Abacus XML fallbackPackageNodeClassPool is bounded =====

    @Test
    void testAbacusXmlFallbackPackageCacheIsBounded() throws Exception {
        final Field poolField = AbacusXmlParserImpl.class.getDeclaredField("fallbackPackageNodeClassPool");
        poolField.setAccessible(true);
        @SuppressWarnings("unchecked")
        final Map<String, Map<String, ?>> pool = (Map<String, Map<String, ?>>) poolField.get(null);

        final Field maxField = AbacusXmlParserImpl.class.getDeclaredField("MAX_FALLBACK_PACKAGES");
        maxField.setAccessible(true);
        final int maxPackages = maxField.getInt(null);

        final Map<String, Map<String, ?>> snapshot = new HashMap<>(pool);
        try {
            synchronized (pool) {
                pool.clear();
                for (int i = 0; i < maxPackages; i++) {
                    pool.put("synthetic.pkg" + i + ".test", new HashMap<>());
                }
            }

            final java.lang.reflect.Method method = AbacusXmlParserImpl.class.getDeclaredMethod("getClassByNodeName", String.class, Class.class);
            method.setAccessible(true);
            method.invoke(null, "noSuchBeanForBoundedPackageTest", Object.class);

            assertTrue(pool.size() <= maxPackages, "fallbackPackageNodeClassPool grew to " + pool.size() + " (max " + maxPackages + ")");
            // Confirm a non-synthetic caller package entry was inserted by evicting one synthetic entry
            assertTrue(pool.keySet().stream().anyMatch(k -> !k.startsWith("synthetic.pkg")), "Expected caller package entry to be inserted after eviction");
        } finally {
            synchronized (pool) {
                pool.clear();
                pool.putAll(snapshot);
            }
        }
    }

    // ===== Issue #15: Avro EnumMap error message & ignoreUnknownFields positional collection behavior =====

    @Test
    void testAvroRawEnumMapErrorAndIgnoreUnknownFieldsPositionalCollection() {
        final AvroParser ap = ParserFactory.createAvroParser();
        final Schema recordSchema = new Schema.Parser().parse("{\"type\":\"record\",\"name\":\"R\",\"fields\":[{\"name\":\"a\",\"type\":\"int\"}]}");
        final String encodedRecord = ap.serialize(Map.of("a", 1), AvroSerConfig.create().setSchema(recordSchema));

        // Record schema -> raw EnumMap error must NOT direct callers to AvroDeserConfig.setMapKeyType
        final ParsingException recordEx = assertThrows(ParsingException.class,
                () -> ap.deserialize(encodedRecord, AvroDeserConfig.create().setSchema(recordSchema), EnumMap.class));
        assertFalse(recordEx.getMessage().contains("setMapKeyType"), "Unexpected hint in Avro EnumMap error: " + recordEx.getMessage());

        // Root map schema -> raw EnumMap error must NOT direct callers to AvroDeserConfig.setMapKeyType either
        final Schema mapSchema = Schema.createMap(Schema.create(Schema.Type.INT));
        final String encodedMap = ap.serialize(Map.of("a", 1), AvroSerConfig.create().setSchema(mapSchema));
        final ParsingException mapEx = assertThrows(ParsingException.class,
                () -> ap.deserialize(encodedMap, AvroDeserConfig.create().setSchema(mapSchema), EnumMap.class));
        assertFalse(mapEx.getMessage().contains("setMapKeyType"), "Unexpected hint in Avro EnumMap error: " + mapEx.getMessage());

        // Positional collection with excess elements (inner collection represents one record's positional fields):
        // rejected by default, projected when ignoreUnknownFields=true
        assertThrows(IllegalArgumentException.class, () -> ap.serialize(List.of(List.of(10, 20)), AvroSerConfig.create().setSchema(recordSchema)));
        final String projected = ap.serialize(List.of(List.of(10, 20)), AvroSerConfig.create().setSchema(recordSchema).setIgnoreUnknownFields(true));
        final List<Map<String, Object>> restored = ap.deserialize(projected, AvroDeserConfig.create().setSchema(recordSchema),
                Type.of("List<Map<String, Object>>"));
        assertEquals(List.of(Map.of("a", 10)), restored);
    }

    // ===== Second Audit Pass: #1, #3, #8, #14, #17, N3, and Set.of unmodifiable Set =====

    @Test
    void configuredEntityMapValuesDoNotRetypeTheirOwnProperties() {
        final JsonParser parser = ParserFactory.createJsonParser();
        final JsonDeserConfig config = JsonDeserConfig.create()
                .setMapKeyType(Integer.class)
                .setMapValueType(MapEntity.class)
                .setValueType("age", Long.class)
                .setValueType("9", String.class);
        final String source = "{\"7\":{\"User\":{\"age\":30,\"name\":\"Jo\"}},\"8\":{\"Job\":{\"title\":\"Editor\"}},\"9\":\"skip\"}";

        final Map<?, ?> values = parser.deserialize(source, config, Map.class);
        final MapEntity user = assertInstanceOf(MapEntity.class, values.get(7));
        assertEquals("User", user.entityName());
        assertEquals(Map.of("age", 30L, "name", "Jo"), user.props());
        assertEquals(Map.of("title", "Editor"), assertInstanceOf(MapEntity.class, values.get(8)).props());
        assertEquals("skip", values.get(9));

        assertEquals(values, parser.deserialize(source, config, Type.ofMap(Integer.class, Object.class)));
        assertEquals(List.of(values), parser.stream("[" + source + "]", config, Type.<Map<?, ?>> of(Map.class)).toList());
        assertSame(Type.of(MapEntity.class), config.getMapValueType());
    }

    @Test
    void entityHintIsConsumedOnlyAtTheMapValueItSelects() {
        final JsonParser parser = ParserFactory.createJsonParser();
        final JsonDeserConfig config = JsonDeserConfig.create().setMapValueType(EntityId.class);
        final String source = "{\"manager\":{\"User\":{\"id\":7}},\"office\":{\"Branch\":{\"code\":\"LN\"}}}";

        final Map<?, ?> ids = parser.deserialize(source, config, Map.class);
        assertEquals(7, (Object) assertInstanceOf(EntityId.class, ids.get("manager")).get("id"));
        assertEquals("LN", (Object) assertInstanceOf(EntityId.class, ids.get("office")).get("code"));

        // A matching explicit declaration makes the hint redundant for this slot.
        final Type<Map<String, EntityId>> declared = Type.ofMap(String.class, EntityId.class);
        assertEquals(ids, parser.deserialize(source, config, declared));
        assertEquals(List.of(ids), parser.deserialize("[" + source + "]", config, Type.of("List<Map<String, EntityId>>")));

        for (final XmlParser xml : List.of(ParserFactory.createXmlParser(), ParserFactory.createAbacusXmlParser())) {
            final XmlDeserConfig xmlConfig = XmlDeserConfig.create().setMapValueType(EntityId.class);
            assertEquals(ids, xml.deserialize("<map>" + source + "</map>", xmlConfig, declared));
        }

        // A directly requested MapEntity has not consumed the map-value hint. It types the properties.
        final MapEntity root = parser.deserialize("{\"Company\":" + source + "}", config, MapEntity.class);
        assertEquals(ids, root.props());
        assertSame(Type.of(EntityId.class), config.getMapValueType());
    }

    @Test
    void testJsonMapEntityAndEntityIdHonorCallerMapValueTypeAndIsolateNestedMapTypes() {
        final JsonParser jp = ParserFactory.createJsonParser();
        final JsonDeserConfig longValues = JsonDeserConfig.create().setMapValueType(Long.class);

        final MapEntity rootEntity = jp.deserialize("{\"User\":{\"age\":30}}", longValues, MapEntity.class);
        assertEquals(Long.valueOf(30L), (Object) rootEntity.get("age"));

        final EntityId rootId = jp.deserialize("{\"User\":{\"id\":101}}", longValues, EntityId.class);
        assertEquals(Long.valueOf(101L), (Object) rootId.get("id"));

        final List<MapEntity> listEntities = jp.deserialize("[{\"User\":{\"age\":30}}]", longValues, Type.ofList(MapEntity.class));
        assertEquals(Long.valueOf(30L), (Object) listEntities.get(0).get("age"));

        final Map<Integer, MapEntity> rootMapEntities = jp.deserialize("{\"7\":{\"User\":{\"age\":30}}}", longValues,
                Type.ofMap(Integer.class, MapEntity.class));
        assertEquals(Long.valueOf(30L), (Object) rootMapEntities.get(7).get("age"));

        // Nested parameterized Map<Integer, MapEntity> / Map<Integer, EntityId> must not leak MapEntity/EntityId
        // as the inner property map's valueType
        final Map<String, Map<Integer, MapEntity>> nestedEntities = jp.deserialize("{\"g\":{\"7\":{\"User\":{\"age\":30}}}}",
                Type.of("Map<String, Map<Integer, MapEntity>>"));
        assertEquals(Integer.valueOf(30), (Object) nestedEntities.get("g").get(7).get("age"));

        final Map<String, Map<Integer, EntityId>> nestedIds = jp.deserialize("{\"g\":{\"9\":{\"User\":{\"id\":101}}}}",
                Type.of("Map<String, Map<Integer, EntityId>>"));
        assertEquals(Integer.valueOf(101), (Object) nestedIds.get("g").get(9).get("id"));

        // XML compact JSON inside nested Map<Integer, MapEntity> still propagates global XmlDeserConfig.setMapValueType(Long.class)
        final XmlParser xmlStax = new XmlParserImpl(XmlParserType.StAX);
        final Map<String, Map<Integer, MapEntity>> xmlCompactEntities = xmlStax.deserialize("<map>{\"g\":{\"7\":{\"User\":{\"age\":30}}}}</map>",
                XmlDeserConfig.create().setMapValueType(Long.class), Type.of("Map<String, Map<Integer, MapEntity>>"));
        assertEquals(Long.valueOf(30L), (Object) xmlCompactEntities.get("g").get(7).get("age"));
    }

    @Test
    void testAbacusXmlDomAndStaxBeanShapedMapParityWithGlobalOverrides() {
        final String xml = "<unmappedBeanForTest type=\"Object\">" + "<items type=\"List&lt;Integer&gt;\"><list><e>1</e><e>2</e></list></items>"
                + "<typedPairs type=\"Map&lt;String, Integer&gt;\"><map><entry><key>a</key><value>3</value></entry></map></typedPairs>"
                + "<openPairs type=\"Map\"><map><entry><key>b</key><value>5</value></entry></map></openPairs>"
                + "<typedArr type=\"Integer[]\"><array><e>4</e></array></typedArr>" + "<openArr type=\"Object[]\"><array><e>6</e></array></openArr>"
                + "<child type=\"" + ChildBean.class.getCanonicalName() + "\"><childBean><count>7</count><note>ok</note></childBean></child>"
                + "</unmappedBeanForTest>";

        final XmlDeserConfig cfg = XmlDeserConfig.create().setElementType(Long.class).setMapValueType(Long.class);
        final Set<Class<?>> allow = Set.of(ChildBean.class);
        final XmlParser abacusStax = new AbacusXmlParserImpl(XmlParserType.StAX, null, null, allow);
        final XmlParser abacusDom = new AbacusXmlParserImpl(XmlParserType.DOM, null, null, allow);
        final XmlParser abacusSax = new AbacusXmlParserImpl(XmlParserType.SAX, null, null, allow);

        @SuppressWarnings("unchecked")
        final Map<String, Object> staxMap = (Map<String, Object>) abacusStax.deserialize(xml, cfg, Object.class);
        @SuppressWarnings("unchecked")
        final Map<String, Object> domMap = (Map<String, Object>) abacusDom.deserialize(xml, cfg, Object.class);
        @SuppressWarnings("unchecked")
        final Map<String, Object> saxMap = (Map<String, Object>) abacusSax.deserialize(xml, cfg, Object.class);

        for (final Map<String, Object> map : List.of(staxMap, domMap, saxMap)) {
            assertEquals(List.of(1L, 2L), map.get("items"));
            assertEquals(Map.of("a", 3), map.get("typedPairs"));
            assertEquals(Map.of("b", 5L), map.get("openPairs"));
            assertEquals(Integer[].class, map.get("typedArr").getClass());
            assertEquals(4, ((Integer[]) map.get("typedArr"))[0]);
            assertEquals(Object[].class, map.get("openArr").getClass());
            assertEquals(6L, ((Object[]) map.get("openArr"))[0]);
            assertInstanceOf(ChildBean.class, map.get("child"));
            assertEquals(7, ((ChildBean) map.get("child")).getCount());
        }
    }

    @Test
    void testSetOfUnmodifiableSetNestedWriteThrowsWithoutMutatingElement() {
        final ParserUtil.BeanInfo beanInfo = ParserUtil.getBeanInfo(ExistingSetHolder.class);
        final ExistingSetHolder holder = new ExistingSetHolder();
        final ChildBean child = new ChildBean();
        child.setCount(1);
        child.setNote("initial");
        holder.setChildren(Set.of(child));

        assertThrows(UnsupportedOperationException.class, () -> beanInfo.setPropValue(holder, "children.count", 7, false));
        assertEquals(1, child.getCount(), "Element inside Set.of(...) must not be mutated when Set rejects removal");
        assertTrue(holder.getChildren().contains(child));
    }

    @Test
    void testRestrictedXmlParsersAllowBuiltInSafeTypesAndRejectUnlistedApplicationTypes() {
        final Set<Class<?>> allow = Set.of(ChildBean.class);
        final List<XmlParser> restrictedParsers = List.of(ParserFactory.createXmlParser(null, null, allow),
                new XmlParserImpl(XmlParserType.DOM, null, null, allow), new AbacusXmlParserImpl(XmlParserType.StAX, null, null, allow),
                new AbacusXmlParserImpl(XmlParserType.DOM, null, null, allow), new AbacusXmlParserImpl(XmlParserType.SAX, null, null, allow));

        final XmlParser standardWriter = ParserFactory.createXmlParser(XmlSerConfig.create().setWriteTypeInfo(true), null);
        final XmlParser abacusWriter = ParserFactory.createAbacusXmlParser(XmlSerConfig.create().setWriteTypeInfo(true), null);

        final List<Object> safePayload = List.of("hello", 42);
        final String stdSafeXml = standardWriter.serialize(safePayload);
        final String abacusSafeXml = abacusWriter.serialize(safePayload);

        assertEquals(safePayload, restrictedParsers.get(0).deserialize(stdSafeXml, List.class));
        assertEquals(safePayload, restrictedParsers.get(1).deserialize(stdSafeXml, List.class));
        assertEquals(safePayload, restrictedParsers.get(2).deserialize(abacusSafeXml, List.class));
        assertEquals(safePayload, restrictedParsers.get(3).deserialize(abacusSafeXml, List.class));
        assertEquals(safePayload, restrictedParsers.get(4).deserialize(abacusSafeXml, List.class));

        final String stdUnlistedXml = "<bean type=\"" + HookedChildBean.class.getCanonicalName() + "\"><count>9</count></bean>";
        for (final XmlParser restricted : restrictedParsers) {
            assertThrows(ParsingException.class, () -> restricted.deserialize(stdUnlistedXml, Object.class));
        }
    }

    @Test
    void testRegisterKryoPrimitiveAndWrapperShareSameRegistrationTarget() {
        final int sharedId = 1_999_771;
        final Serializer<Byte> customByteSerializer = new Serializer<>() {
            @Override
            public void write(final Kryo kryo, final Output output, final Byte object) {
                output.writeByte(object == null ? 0 : object);
            }

            @Override
            public Byte read(final Kryo kryo, final Input input, final Class<? extends Byte> type) {
                return input.readByte();
            }
        };

        final Set<Class<?>> savedSet;
        final Map<Class<?>, Integer> savedIdMap;
        final Map<Class<?>, Serializer<?>> savedSerMap;
        final Map<Class<?>, com.landawn.abacus.util.Tuple.Tuple2<Serializer<?>, Integer>> savedSerIdMap;
        final Set<Class<?>> savedOrder;
        synchronized (ParserFactory._kryoRegistrationLock) {
            savedSet = new HashSet<>(ParserFactory._kryoClassSet);
            savedIdMap = new HashMap<>(ParserFactory._kryoClassIdMap);
            savedSerMap = new HashMap<>(ParserFactory._kryoClassSerializerMap);
            savedSerIdMap = new HashMap<>(ParserFactory._kryoClassSerializerIdMap);
            savedOrder = new LinkedHashSet<>(ParserFactory._kryoRegistrationOrder);
        }
        try {
            ParserFactory.registerKryo(byte.class, sharedId);
            // Wrapper class shares the same target as primitive byte.class and may reuse the same ID
            ParserFactory.registerKryo(Byte.class, sharedId);
            ParserFactory.registerKryo(byte.class, customByteSerializer, sharedId);
            // Unrelated class must still be rejected on the occupied ID
            assertThrows(IllegalArgumentException.class, () -> ParserFactory.registerKryo(Short.class, sharedId));
        } finally {
            synchronized (ParserFactory._kryoRegistrationLock) {
                ParserFactory._kryoClassSet.clear();
                ParserFactory._kryoClassSet.addAll(savedSet);
                ParserFactory._kryoClassIdMap.clear();
                ParserFactory._kryoClassIdMap.putAll(savedIdMap);
                ParserFactory._kryoClassSerializerMap.clear();
                ParserFactory._kryoClassSerializerMap.putAll(savedSerMap);
                ParserFactory._kryoClassSerializerIdMap.clear();
                ParserFactory._kryoClassSerializerIdMap.putAll(savedSerIdMap);
                ParserFactory._kryoRegistrationOrder.clear();
                ParserFactory._kryoRegistrationOrder.addAll(savedOrder);
                ParserFactory._kryoRegistrationVersion.incrementAndGet();
            }
        }
    }

    @Test
    void testHasCircularReferenceTracksEntityId() {
        final EntityId id = Seid.of("User.id", 42);
        final Type<?> entityIdType = Type.of(id.getClass());
        final IdentityHashSet<Object> visited = new IdentityHashSet<>();

        assertFalse(AbstractParser.hasCircularReference(id, entityIdType, visited, JsonSerConfig.create()));
        assertTrue(visited.contains(id));
        assertThrows(ParsingException.class, () -> AbstractParser.hasCircularReference(id, entityIdType, visited, JsonSerConfig.create()));
        assertTrue(AbstractParser.hasCircularReference(id, entityIdType, visited, JsonSerConfig.create().setCircularReferenceSupported(true)));
    }

    @Test
    void testAvroTrustFastPathWhenApplicationAlreadyTrustsAllSchemaTypes() {
        final AvroParser ap = new AvroParser();
        final AvroTrustOuterRecord sample = new AvroTrustOuterRecord(new AvroTrustInnerRecord("core"), AvroTrustStatus.ACTIVE,
                new AvroTrustFixed(new byte[] { 1, 2, 3, 4 }), new AvroTrustInnerRecord("opt"), Arrays.asList(new AvroTrustInnerRecord("arr1")),
                Map.of("k", new AvroTrustInnerRecord("map1")));
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        ap.serialize(sample, null, out);
        final byte[] bytes = out.toByteArray();

        final ClassSecurityValidator.ClassSecurityPredicate previous = ClassSecurityValidator.getGlobal();
        final ClassSecurityValidator.ClassSecurityPredicate trustAll = cls -> true;
        try {
            ClassSecurityValidator.setGlobal(trustAll);
            for (int i = 0; i < 3; i++) {
                final AvroTrustOuterRecord decoded = ap.deserialize(new ByteArrayInputStream(bytes), null, AvroTrustOuterRecord.class);
                assertEquals(AvroTrustStatus.ACTIVE, decoded.status);
            }
            // When the application predicate already trusts every schema type, AvroParser leaves it unwrapped
            assertSame(trustAll, ClassSecurityValidator.getGlobal());
        } finally {
            ClassSecurityValidator.setGlobal(previous);
        }
    }

    public static class AdversarialSetChildBean {
        private int countBacking;
        private String noteBacking;
        transient boolean throwAfterAssigningCount;
        transient Runnable onEquals;

        public AdversarialSetChildBean() {
        }

        AdversarialSetChildBean(final int count, final String note) {
            this.countBacking = count;
            this.noteBacking = note;
        }

        public int getCount() {
            return countBacking;
        }

        public void setCount(final int count) {
            this.countBacking = count;
            if (throwAfterAssigningCount) {
                throw new IllegalStateException("setter failed after assigning colliding key");
            }
        }

        public String getNote() {
            return noteBacking;
        }

        public void setNote(final String note) {
            this.noteBacking = note;
        }

        transient Runnable onHashCode;

        @Override
        public int hashCode() {
            if (onHashCode != null) {
                final Runnable hook = onHashCode;
                onHashCode = null;
                hook.run();
            }
            return Objects.hash(countBacking);
        }

        static final AtomicInteger equalsComparisons = new AtomicInteger();

        @Override
        public boolean equals(final Object obj) {
            equalsComparisons.incrementAndGet();
            if (!(obj instanceof AdversarialSetChildBean other)) {
                return false;
            }
            final boolean eq = countBacking == other.countBacking;
            if (eq && onEquals != null) {
                final Runnable hook = onEquals;
                onEquals = null;
                hook.run();
            }
            return eq;
        }
    }

    public static class AdversarialSetHolder {
        private Set<AdversarialSetChildBean> childrenBacking;

        public Set<AdversarialSetChildBean> getChildren() {
            return childrenBacking;
        }

        public void setChildren(final Set<AdversarialSetChildBean> children) {
            this.childrenBacking = children;
        }
    }

    private static final class SnapshotHookSet<E> extends java.util.AbstractSet<E> {
        private final LinkedHashSet<E> delegate = new LinkedHashSet<>();
        final AtomicInteger iteratorNextVisits = new AtomicInteger();
        Runnable onReinsertCheck;

        @Override
        public Iterator<E> iterator() {
            final Iterator<E> it = delegate.iterator();
            return new Iterator<>() {
                @Override
                public boolean hasNext() {
                    return it.hasNext();
                }

                @Override
                public E next() {
                    iteratorNextVisits.incrementAndGet();
                    return it.next();
                }

                @Override
                public void remove() {
                    it.remove();
                }
            };
        }

        @Override
        public int size() {
            return delegate.size();
        }

        @Override
        public boolean add(final E e) {
            return delegate.add(e);
        }

        @Override
        public boolean remove(final Object o) {
            return delegate.remove(o);
        }

        @Override
        public boolean contains(final Object o) {
            if (onReinsertCheck != null) {
                final Runnable hook = onReinsertCheck;
                onReinsertCheck = null;
                hook.run();
            }
            return delegate.contains(o);
        }
    }

    private static final class HookedCopyOnWriteSet<E> extends CopyOnWriteArraySet<E> {
        private static final long serialVersionUID = 1L;
        transient Runnable afterIteratorCaptured;
        transient Runnable beforeAdd;
        transient Runnable beforeRemoveNull;

        @Override
        public Iterator<E> iterator() {
            final Iterator<E> snapIter = super.iterator();
            if (afterIteratorCaptured != null) {
                final Runnable hook = afterIteratorCaptured;
                afterIteratorCaptured = null;
                hook.run();
            }
            return snapIter;
        }

        @Override
        public boolean add(final E e) {
            if (beforeAdd != null) {
                final Runnable hook = beforeAdd;
                beforeAdd = null;
                hook.run();
            }
            return super.add(e);
        }

        @Override
        public boolean remove(final Object o) {
            if (o == null && beforeRemoveNull != null) {
                final Runnable hook = beforeRemoveNull;
                beforeRemoveNull = null;
                hook.run();
            }
            return super.remove(o);
        }
    }

    @Test
    void testSetPropValueFiveEdgeCases_KeySet_PostSnapshotConcurrency_IdentityCollision_FailedWriteDups() {
        final ParserUtil.BeanInfo advInfo = ParserUtil.getBeanInfo(AdversarialSetHolder.class);
        final AdversarialSetHolder advHolder = new AdversarialSetHolder();

        // 1. Backing-map data loss: LinkedHashMap.keySet() & HashMap.keySet() (both existing key and leading null)
        //    must throw UnsupportedOperationException without removing ANY entry from the backing map or mutating keys.
        final LinkedHashMap<AdversarialSetChildBean, String> backingMap = new LinkedHashMap<>();
        final AdversarialSetChildBean k1 = new AdversarialSetChildBean(1, "first");
        final AdversarialSetChildBean k2 = new AdversarialSetChildBean(2, "second");
        backingMap.put(k1, "v1");
        backingMap.put(k2, "v2");
        advHolder.setChildren(backingMap.keySet());

        assertThrows(UnsupportedOperationException.class, () -> advInfo.setPropValue(advHolder, "children.count", 99, false));
        assertEquals(1, k1.getCount(), "Key in LinkedHashMap.keySet() must not be mutated");
        assertEquals(2, backingMap.size(), "Backing LinkedHashMap must retain all entries");
        assertEquals("v1", backingMap.get(k1));
        assertEquals("v2", backingMap.get(k2));

        final LinkedHashMap<AdversarialSetChildBean, String> nullKeyMap = new LinkedHashMap<>();
        nullKeyMap.put(null, "vNull");
        nullKeyMap.put(k2, "v2");
        advHolder.setChildren(nullKeyMap.keySet());

        assertThrows(UnsupportedOperationException.class, () -> advInfo.setPropValue(advHolder, "children.count", 99, false));
        assertEquals(2, nullKeyMap.size(), "Backing LinkedHashMap with leading null key must retain all entries");
        assertTrue(nullKeyMap.containsKey(null));
        assertEquals("v2", nullKeyMap.get(k2));

        // 2. Concurrent updates during reinsertion: add(3) and remove(2) both succeed; neither may be undone,
        //    AND leading-null replacement [null, 2] -> [7, 3] keeps 7 at index 0 so the next write updates 7!
        final SnapshotHookSet<AdversarialSetChildBean> postSnapSet = new SnapshotHookSet<>();
        final AdversarialSetChildBean s1 = new AdversarialSetChildBean(1, "one");
        final AdversarialSetChildBean s2 = new AdversarialSetChildBean(2, "two");
        final AdversarialSetChildBean s3 = new AdversarialSetChildBean(3, "three");
        postSnapSet.add(s1);
        postSnapSet.add(s2);
        final AtomicBoolean setHookFired = new AtomicBoolean(false);
        postSnapSet.onReinsertCheck = () -> {
            setHookFired.set(true);
            assertTrue(postSnapSet.add(s3), "Concurrent add(3) must succeed");
            assertTrue(postSnapSet.remove(s2), "Concurrent remove(2) must succeed");
        };
        advHolder.setChildren(postSnapSet);
        assertTrue(advInfo.setPropValue(advHolder, "children.note", "edited", false));
        assertTrue(setHookFired.get());
        assertEquals("edited", s1.getNote());
        assertEquals(List.of(s1, s3), List.copyOf(postSnapSet));

        for (final boolean hookBeforeAdd : new boolean[] { true, false }) {
            final HookedCopyOnWriteSet<AdversarialSetChildBean> cowNull = new HookedCopyOnWriteSet<>();
            final AdversarialSetChildBean cn2 = new AdversarialSetChildBean(2, "two");
            final AdversarialSetChildBean cn3 = new AdversarialSetChildBean(3, "three");
            cowNull.add(null);
            cowNull.add(cn2);
            final AtomicBoolean cowHookFired = new AtomicBoolean(false);
            final Runnable concurrentMutation = () -> {
                cowHookFired.set(true);
                assertTrue(cowNull.add(cn3));
                assertTrue(cowNull.remove(cn2));
            };
            if (hookBeforeAdd) {
                cowNull.beforeAdd = concurrentMutation;
            } else {
                cowNull.beforeRemoveNull = concurrentMutation;
            }
            advHolder.setChildren(cowNull);
            assertTrue(advInfo.setPropValue(advHolder, "children.count", 7, false));
            assertTrue(cowHookFired.get());
            final List<AdversarialSetChildBean> expectedCowOrder = hookBeforeAdd ? List.of(cn3, new AdversarialSetChildBean(7, null))
                    : List.of(new AdversarialSetChildBean(7, null), cn3);
            assertEquals(expectedCowOrder, List.copyOf(cowNull));
        }

        // Ordered non-COW set (SnapshotHookSet backed by LinkedHashSet): concurrent add(3) and remove(2) during
        // leading-null replacement [null, 2] -> [7, 3] keeps 7 at index 0 so the next nested write updates 7!
        final SnapshotHookSet<AdversarialSetChildBean> orderedNullSet = new SnapshotHookSet<>();
        final AdversarialSetChildBean on2 = new AdversarialSetChildBean(2, "two");
        final AdversarialSetChildBean on3 = new AdversarialSetChildBean(3, "three");
        orderedNullSet.add(null);
        orderedNullSet.add(on2);
        final AtomicBoolean orderedNullHookFired = new AtomicBoolean(false);
        orderedNullSet.onReinsertCheck = () -> {
            orderedNullHookFired.set(true);
            assertTrue(orderedNullSet.add(on3));
            assertTrue(orderedNullSet.remove(on2));
        };
        advHolder.setChildren(orderedNullSet);
        assertTrue(advInfo.setPropValue(advHolder, "children.count", 7, false));
        assertTrue(orderedNullHookFired.get());
        assertEquals(List.of(new AdversarialSetChildBean(7, null), on3), List.copyOf(orderedNullSet));
        assertTrue(advInfo.setPropValue(advHolder, "children.note", "note-on-7", false));
        final Iterator<AdversarialSetChildBean> orderedNullIt = orderedNullSet.iterator();
        assertEquals("note-on-7", orderedNullIt.next().getNote());
        assertEquals("three", orderedNullIt.next().getNote());

        // 3. Wrong sibling removed: concurrent identity removal of edited child right before CopyOnWriteArraySet
        //    collision cleanup must NOT remove the equal sibling.
        final CopyOnWriteArraySet<AdversarialSetChildBean> raceCow = new CopyOnWriteArraySet<>();
        final AdversarialSetChildBean edited = new AdversarialSetChildBean(1, "discard");
        final AdversarialSetChildBean equalSibling = new AdversarialSetChildBean(2, "keep");
        equalSibling.onEquals = () -> assertTrue(raceCow.removeIf(x -> x == edited));
        raceCow.add(edited);
        raceCow.add(equalSibling);
        advHolder.setChildren(raceCow);

        assertTrue(advInfo.setPropValue(advHolder, "children.count", 2, false));
        assertEquals(1, raceCow.size(), "Equal sibling must remain when edited element was concurrently removed by identity");
        assertSame(equalSibling, raceCow.iterator().next());
        assertEquals("keep", raceCow.iterator().next().getNote());

        // 4. Duplicates after a failed write: setter assigns colliding key 2 and then throws -> CopyOnWriteArraySet
        //    must still deduplicate [2, 2] to [sibling(2, "keep")] while propagating the exception.
        final CopyOnWriteArraySet<AdversarialSetChildBean> failedWriteCow = new CopyOnWriteArraySet<>();
        final AdversarialSetChildBean failingFirst = new AdversarialSetChildBean(1, "discard");
        failingFirst.throwAfterAssigningCount = true;
        final AdversarialSetChildBean survivingSibling = new AdversarialSetChildBean(2, "keep");
        failedWriteCow.add(failingFirst);
        failedWriteCow.add(survivingSibling);
        advHolder.setChildren(failedWriteCow);

        assertThrows(RuntimeException.class, () -> advInfo.setPropValue(advHolder, "children.count", 2, false));
        assertEquals(1, failedWriteCow.size(), "Failed setter after key assignment must not leave duplicate [2, 2]");
        assertSame(survivingSibling, failedWriteCow.iterator().next());
        assertEquals("keep", failedWriteCow.iterator().next().getNote());
    }

    @Test
    void testSetPropValueConcurrentRemoveNotUndone_TrailingNull_AccessOrderedSet_AndLinearComplexity() {
        final ParserUtil.BeanInfo advInfo = ParserUtil.getBeanInfo(AdversarialSetHolder.class);
        final AdversarialSetHolder advHolder = new AdversarialSetHolder();

        // 1. Concurrent removal of first CopyOnWriteArraySet element after iterator snapshot must NOT be undone
        final HookedCopyOnWriteSet<AdversarialSetChildBean> removeRaceCow = new HookedCopyOnWriteSet<>();
        final AdversarialSetChildBean r1 = new AdversarialSetChildBean(1, "one");
        final AdversarialSetChildBean r2 = new AdversarialSetChildBean(2, "two");
        removeRaceCow.add(r1);
        removeRaceCow.add(r2);
        removeRaceCow.afterIteratorCaptured = () -> assertTrue(removeRaceCow.remove(r1));
        advHolder.setChildren(removeRaceCow);
        assertTrue(advInfo.setPropValue(advHolder, "children.note", "updated", false));
        assertEquals(List.of(r2), List.copyOf(removeRaceCow), "Concurrently removed element 1 must not be re-added");

        // 2. Trailing null in synchronized LinkedHashSet [1, null, 2] must stay behind 1 across consecutive writes
        final Set<AdversarialSetChildBean> trailingNullSet = Collections.synchronizedSet(new LinkedHashSet<>());
        final AdversarialSetChildBean t1 = new AdversarialSetChildBean(1, "init-1");
        final AdversarialSetChildBean t2 = new AdversarialSetChildBean(2, "init-2");
        trailingNullSet.add(t1);
        trailingNullSet.add(null);
        trailingNullSet.add(t2);
        advHolder.setChildren(trailingNullSet);

        assertTrue(advInfo.setPropValue(advHolder, "children.note", "first", false));
        assertEquals(Arrays.asList(t1, null, t2), new java.util.ArrayList<>(trailingNullSet));
        assertEquals("first", t1.getNote());

        assertTrue(advInfo.setPropValue(advHolder, "children.note", "second", false));
        assertEquals(Arrays.asList(t1, null, t2), new java.util.ArrayList<>(trailingNullSet));
        assertEquals("second", t1.getNote());
        assertEquals("init-2", t2.getNote());

        // 3. Mutable access-ordered SetFromMap(LinkedHashMap(..., true)) must not throw CME or reorder [1, 2] / [null, 2]
        final Set<AdversarialSetChildBean> accessOrderedSet = Collections.newSetFromMap(new LinkedHashMap<>(16, 0.75f, true));
        final AdversarialSetChildBean a1 = new AdversarialSetChildBean(1, "init-a1");
        final AdversarialSetChildBean a2 = new AdversarialSetChildBean(2, "init-a2");
        accessOrderedSet.add(a1);
        accessOrderedSet.add(a2);
        advHolder.setChildren(accessOrderedSet);

        assertTrue(advInfo.setPropValue(advHolder, "children.note", "pass-1", false));
        assertEquals(List.of(a1, a2), List.copyOf(accessOrderedSet));
        assertEquals("pass-1", a1.getNote());

        assertTrue(advInfo.setPropValue(advHolder, "children.note", "pass-2", false));
        assertEquals(List.of(a1, a2), List.copyOf(accessOrderedSet));
        assertEquals("pass-2", a1.getNote());

        assertThrows(RuntimeException.class, () -> advInfo.setPropValue(advHolder, "children.count", "not-an-int", false));
        assertEquals(List.of(a1, a2), List.copyOf(accessOrderedSet));

        final Set<AdversarialSetChildBean> accessOrderedNullSet = Collections.newSetFromMap(new LinkedHashMap<>(16, 0.75f, true));
        accessOrderedNullSet.add(null);
        accessOrderedNullSet.add(a2);
        advHolder.setChildren(accessOrderedNullSet);
        assertThrows(RuntimeException.class, () -> advInfo.setPropValue(advHolder, "children.count", "not-an-int", false));
        assertEquals(Arrays.asList(null, a2), new java.util.ArrayList<>(accessOrderedNullSet));
        assertTrue(advInfo.setPropValue(advHolder, "children.count", 9, false));
        assertEquals(List.of(new AdversarialSetChildBean(9, null), a2), List.copyOf(accessOrderedNullSet));

        // 4. Linear O(N) iterator-visit complexity on ordered AbstractSet backed by LinkedHashSet (100 and 200 elements)
        for (final int n : new int[] { 100, 200 }) {
            final SnapshotHookSet<AdversarialSetChildBean> sizedSet = new SnapshotHookSet<>();
            final java.util.ArrayList<AdversarialSetChildBean> expectedOrder = new java.util.ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                final AdversarialSetChildBean item = new AdversarialSetChildBean(i, "n" + i);
                sizedSet.add(item);
                expectedOrder.add(item);
            }
            sizedSet.iteratorNextVisits.set(0);
            advHolder.setChildren(sizedSet);
            assertTrue(advInfo.setPropValue(advHolder, "children.note", "updated-0", false));
            final int visits = sizedSet.iteratorNextVisits.get();
            assertTrue(visits <= 2 * n + 5, "Expected O(N) iterator visits for n=" + n + ", but observed " + visits);
            assertEquals("updated-0", expectedOrder.get(0).getNote());
            assertEquals(expectedOrder, List.copyOf(sizedSet));
        }
    }

    // ===== Residual Coverage & Determinism Tests (#1 open-slot cap, #5, #13, #15, #16, N5) =====

    public static class OpenObjectSlotBean {
        private Object slot;

        public Object getSlot() {
            return slot;
        }

        public void setSlot(final Object slot) {
            this.slot = slot;
        }
    }

    @Test
    void testOpenObjectSlot16DimArrayRoundTripsAnd17DimArrayIsRejectedAcrossAllFiveXmlParsers() {
        Object arr16 = new String[] { "leaf16" };
        for (int d = 2; d <= 16; d++) {
            final Object next = Array.newInstance(arr16.getClass(), 1);
            Array.set(next, 0, arr16);
            arr16 = next;
        }
        final Object arr17 = Array.newInstance(arr16.getClass(), 1);
        Array.set(arr17, 0, arr16);

        final OpenObjectSlotBean bean16 = new OpenObjectSlotBean();
        bean16.setSlot(arr16);
        final OpenObjectSlotBean bean17 = new OpenObjectSlotBean();
        bean17.setSlot(arr17);

        final XmlSerConfig writeType = XmlSerConfig.create().setWriteTypeInfo(true);
        final List<XmlParser> allFive = List.of(new XmlParserImpl(XmlParserType.StAX), new XmlParserImpl(XmlParserType.DOM),
                new AbacusXmlParserImpl(XmlParserType.StAX), new AbacusXmlParserImpl(XmlParserType.DOM), new AbacusXmlParserImpl(XmlParserType.SAX));

        for (final XmlParser parser : allFive) {
            final String xml16 = parser.serialize(bean16, writeType);
            final OpenObjectSlotBean restored16 = parser.deserialize(xml16, OpenObjectSlotBean.class);
            Object cur = restored16.getSlot();
            for (int d = 16; d >= 1; d--) {
                cur = Array.get(cur, 0);
            }
            assertEquals("leaf16", cur);

            // Untrusted open Object slots enforce MAX_XML_TYPE_ARRAY_DIMENSIONS = 16
            final String xml17 = parser.serialize(bean17, writeType);
            assertThrows(ParsingException.class, () -> parser.deserialize(xml17, OpenObjectSlotBean.class));
        }
    }

    public static class LocaleFormattedDateBean {
        @JsonXmlField(dateFormat = "dd MMM yyyy hh:mm a")
        private LocalDateTime eventTime;

        @JsonXmlField(dateFormat = "dd MMM yyyy")
        private Date legacyDate;

        public LocalDateTime getEventTime() {
            return eventTime;
        }

        public void setEventTime(final LocalDateTime eventTime) {
            this.eventTime = eventTime;
        }

        public Date getLegacyDate() {
            return legacyDate;
        }

        public void setLegacyDate(final Date legacyDate) {
            this.legacyDate = legacyDate;
        }
    }

    @Test
    void testDateFormatRemainsDeterministicInLocaleUsWhenDefaultLocaleIsNonEnglish() {
        final Locale saved = Locale.getDefault();
        try {
            Locale.setDefault(Locale.JAPAN);
            final LocaleFormattedDateBean bean = new LocaleFormattedDateBean();
            bean.setEventTime(LocalDateTime.of(2026, 5, 15, 15, 45));
            bean.setLegacyDate(Date.from(java.time.LocalDate.of(2026, 8, 20).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant()));

            final JsonParser jp = ParserFactory.createJsonParser();
            final String json = jp.serialize(bean);
            assertTrue(json.contains("15 May 2026 03:45 PM"), "Expected Locale.US date tokens in JSON: " + json);
            final LocaleFormattedDateBean fromJson = jp.deserialize(json, LocaleFormattedDateBean.class);
            assertEquals(bean.getEventTime(), fromJson.getEventTime());
            assertTrue(json.contains("20 Aug 2026"), json);
            assertEquals(bean.getLegacyDate(), fromJson.getLegacyDate());

            final XmlParser xp = ParserFactory.createXmlParser();
            final String xml = xp.serialize(bean);
            assertTrue(xml.contains("15 May 2026 03:45 PM"), "Expected Locale.US date tokens in XML: " + xml);
            final LocaleFormattedDateBean fromXml = xp.deserialize(xml, LocaleFormattedDateBean.class);
            assertEquals(bean.getEventTime(), fromXml.getEventTime());
            assertTrue(xml.contains("20 Aug 2026"), xml);
            assertEquals(bean.getLegacyDate(), fromXml.getLegacyDate());
        } finally {
            Locale.setDefault(saved);
        }
    }

    @XmlType(name = "JaxbDeclPayloadType")
    @XmlSeeAlso(JaxbDeclObjectFactory.class)
    public static class JaxbDeclPayload {
        private String label;

        public JaxbDeclPayload() {
        }

        public JaxbDeclPayload(final String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }

        public void setLabel(final String label) {
            this.label = label;
        }
    }

    @XmlRootElement(name = "unrelatedJaxbRoot")
    @XmlSeeAlso(JaxbDeclObjectFactory.class)
    public static class JaxbUnrelatedRoot {
        private String code;

        public String getCode() {
            return code;
        }

        public void setCode(final String code) {
            this.code = code;
        }
    }

    @XmlRegistry
    public static class JaxbDeclObjectFactory {
        private static final QName DECL_QNAME = new QName("", "declPayload");

        @XmlElementDecl(name = "declPayload")
        public JAXBElement<JaxbDeclPayload> createDeclPayload(final JaxbDeclPayload value) {
            return new JAXBElement<>(DECL_QNAME, JaxbDeclPayload.class, null, value);
        }
    }

    @Test
    void testJaxbParserUnwrapsXmlElementDeclAndRejectsMismatchedUnwrappedType() {
        final XmlParser jaxb = ParserFactory.createJaxbParser();
        final JAXBElement<JaxbDeclPayload> wrapped = new JaxbDeclObjectFactory().createDeclPayload(new JaxbDeclPayload("from-element-decl"));
        final String xml = jaxb.serialize(wrapped);
        assertTrue(xml.contains("<declPayload>"), xml);

        final JaxbDeclPayload decoded = jaxb.deserialize(xml, null, JaxbDeclPayload.class);
        assertNotNull(decoded);
        assertEquals("from-element-decl", decoded.getLabel());

        assertThrows(ParsingException.class, () -> jaxb.deserialize(xml, null, JaxbUnrelatedRoot.class));
    }

    @Test
    public void testRegistryDiscoveryCachesMissingFactory() throws Exception {
        final Class<?> model = com.landawn.abacus.parser.entity.PersonType.class;
        final AtomicInteger lookups = new AtomicInteger();
        final ClassLoader loader = new ChildFirstClassLoader(model.getClassLoader(), Set.of(model.getName())) {
            @Override
            protected Class<?> loadClass(final String name, final boolean resolve) throws ClassNotFoundException {
                if (name.equals(model.getPackageName() + ".ObjectFactory")) {
                    lookups.incrementAndGet();
                    throw new ClassNotFoundException(name);
                }
                return super.loadClass(name, resolve);
            }
        };
        final Class<?> foreign = loader.loadClass(model.getName());
        final XmlParser parser = ParserFactory.createJaxbParser();
        assertNotNull(parser.deserialize("<personType/>", foreign));
        final int first = lookups.get();
        assertTrue(first > 0);
        assertNotNull(parser.deserialize("<personType/>", foreign));
        assertEquals(first, lookups.get());
    }

    @Test
    public void testRegistryContextsAreScopedToContextLoaderAndSharedByConcurrentCallers() throws Exception {
        class ProviderLoader extends ClassLoader {
            final AtomicInteger queries = new AtomicInteger();

            ProviderLoader() {
                super(ObjectFactory.class.getClassLoader());
            }

            @Override
            public java.util.Enumeration<java.net.URL> getResources(final String name) throws IOException {
                if ("META-INF/services/jakarta.xml.bind.JAXBContextFactory".equals(name)) {
                    queries.incrementAndGet();
                }
                return super.getResources(name);
            }
        }
        final ProviderLoader first = new ProviderLoader();
        final ProviderLoader second = new ProviderLoader();
        final Thread thread = Thread.currentThread();
        final ClassLoader original = thread.getContextClassLoader();
        final com.landawn.abacus.util.JaxbBinding binding = com.landawn.abacus.util.JaxbBinding.of(ObjectFactory.Document.class);
        try {
            thread.setContextClassLoader(first);
            final jakarta.xml.bind.Marshaller live = binding.createMarshaller();
            final int oneCreation = first.queries.get();
            assertTrue(oneCreation > 0);
            thread.setContextClassLoader(second);
            final List<CompletableFuture<jakarta.xml.bind.Marshaller>> calls = new java.util.ArrayList<>();
            final java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
            for (int i = 0; i < 8; i++) {
                calls.add(CompletableFuture.supplyAsync(() -> {
                    try {
                        start.await();
                        return binding.createMarshaller();
                    } catch (final Exception e) {
                        throw new AssertionError(e);
                    }
                }, Thread::startVirtualThread));
            }
            start.countDown();
            for (final CompletableFuture<?> call : calls) {
                assertNotNull(call.get(15, TimeUnit.SECONDS));
            }
            assertEquals(oneCreation, second.queries.get());
            assertEquals(oneCreation, first.queries.get());
            java.lang.ref.Reference.reachabilityFence(live);
        } finally {
            thread.setContextClassLoader(original);
        }
    }

    @Test
    public void testJaxbUnicodeDefaultRootRetainsRegistryBinding() {
        final XmlParser parser = ParserFactory.createJaxbParser();
        final ObjectFactory.ßetaDTO document = new ObjectFactory.ßetaDTO();
        final ObjectFactory.Detail detail = new ObjectFactory.Detail();
        detail.text = "from registry";
        document.detail = detail;
        final ObjectFactory.ßetaDTO decoded = parser.deserialize(parser.serialize(document), ObjectFactory.ßetaDTO.class);
        assertEquals(detail.text, assertInstanceOf(ObjectFactory.Detail.class, decoded.detail).text);
    }

    @Test
    public void testJaxbSubtypeReferencedOnlyByRegistrySeeAlso() {
        final XmlParser parser = ParserFactory.createJaxbParser();
        final ObjectFactory.RegistryRelatedModel model = new ObjectFactory.RegistryRelatedModel();
        model.label = "registry subtype";
        final ObjectFactory.SeeAlsoBaseModel result = parser.deserialize(parser.serialize(model), ObjectFactory.SeeAlsoBaseModel.class);
        assertEquals(model.label, assertInstanceOf(ObjectFactory.RegistryRelatedModel.class, result).label);
    }

    @Test
    public void testJaxbExplicitRootIsDistinctFromAnotherModelsDefaultRoot() {
        final XmlParser parser = ParserFactory.createJaxbParser();
        // The provider binds XMLThing to xmlThing. The distinct, explicitly named XMLThing root belongs
        // to AliasChild, which JAXB discovers through a property of AliasBase.
        final ObjectFactory.AliasBase child = parser.deserialize("<XMLThing><label>child</label></XMLThing>", ObjectFactory.AliasBase.class);
        assertEquals("child", assertInstanceOf(ObjectFactory.AliasChild.class, child).label);
        assertThrows(ParsingException.class, () -> parser.deserialize("<xmlThing/>", ObjectFactory.AliasBase.class));
    }

    @Test
    public void testJaxbPackageRegistryRoundTripAndFallback(@TempDir final Path tempDir) {
        final XmlParser parser = ParserFactory.createJaxbParser();
        final ObjectFactory.Document document = new ObjectFactory.Document();
        final ObjectFactory.Detail detail = new ObjectFactory.Detail();
        detail.text = "from factory";
        document.detail = detail;
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        parser.serialize(document, null, bytes);
        final ObjectFactory.Document decoded = parser.deserialize(new java.io.ByteArrayInputStream(bytes.toByteArray()), null, ObjectFactory.Document.class);
        assertEquals(detail.text, ((ObjectFactory.Detail) decoded.detail).text);

        final ObjectFactory.XMLDocument acronym = new ObjectFactory.XMLDocument();
        acronym.detail = detail;
        final ObjectFactory.XMLDocument restored = parser.deserialize(parser.serialize(acronym), ObjectFactory.XMLDocument.class);
        assertEquals(detail.text, ((ObjectFactory.Detail) restored.detail).text);

        // Trailing acronym and post-digit uppercase default root names must match JAXB's NameConverter rules.
        final ObjectFactory.DocumentXML trailingAcronym = new ObjectFactory.DocumentXML();
        trailingAcronym.detail = detail;
        final ObjectFactory.DocumentXML restoredTrailing = parser.deserialize(parser.serialize(trailingAcronym), ObjectFactory.DocumentXML.class);
        assertInstanceOf(ObjectFactory.Detail.class, restoredTrailing.detail);
        assertEquals(detail.text, ((ObjectFactory.Detail) restoredTrailing.detail).text);

        final ObjectFactory.Item2B digitUpper = new ObjectFactory.Item2B();
        digitUpper.detail = detail;
        final ObjectFactory.Item2B restoredDigit = parser.deserialize(parser.serialize(digitUpper), ObjectFactory.Item2B.class);
        assertInstanceOf(ObjectFactory.Detail.class, restoredDigit.detail);
        assertEquals(detail.text, ((ObjectFactory.Detail) restoredDigit.detail).text);

        final JAXBElement<Object> polymorphic = new JAXBElement<>(new QName("urn:model", "detail"), Object.class, detail);
        assertEquals(detail.text, parser.deserialize(parser.serialize(polymorphic), ObjectFactory.Detail.class).text);

        // JAXBElement with an interface declaredType (Marker / Serializable) must fall back to the runtime binding.
        final JAXBElement<ObjectFactory.Marker> ifaceEl = new JAXBElement<>(new QName("urn:model", "detail"), ObjectFactory.Marker.class, detail);
        assertEquals(detail.text, parser.deserialize(parser.serialize(ifaceEl), ObjectFactory.Detail.class).text);
        final JAXBElement<java.io.Serializable> serializableEl = new JAXBElement<>(new QName("urn:model", "detail"), java.io.Serializable.class, detail);
        assertEquals(detail.text, parser.deserialize(parser.serialize(serializableEl), ObjectFactory.Detail.class).text);

        // Non-public @XmlElementDecl and create* factory methods on @XmlRegistry must work symmetrically across marshal/unmarshal.
        final ObjectFactory.PackagePrivateModel pkgModel = new ObjectFactory.PackagePrivateModel();
        pkgModel.label = "package-private";
        final String pkgPrivateXml = parser.serialize(new ObjectFactory().newPackagePrivateElement(pkgModel));
        assertEquals(pkgModel.label, parser.deserialize(pkgPrivateXml, ObjectFactory.PackagePrivateModel.class).label);

        final ObjectFactory.SeeAlsoSubModel subModel = new ObjectFactory.SeeAlsoSubModel();
        subModel.base = "b";
        subModel.extra = "e";
        final String subXml = parser.serialize(subModel);
        final ObjectFactory.SeeAlsoBaseModel restoredSub = parser.deserialize(subXml, ObjectFactory.SeeAlsoBaseModel.class);
        assertInstanceOf(ObjectFactory.SeeAlsoSubModel.class, restoredSub);
        assertEquals("e", ((ObjectFactory.SeeAlsoSubModel) restoredSub).extra);
        final int subConstructions = ObjectFactory.SeeAlsoSubModel.constructions.get();
        assertThrows(ParsingException.class, () -> parser.deserialize(subXml, ObjectFactory.Document.class));
        assertEquals(subConstructions, ObjectFactory.SeeAlsoSubModel.constructions.get());

        final File file = tempDir.resolve("element.xml").toFile();
        parser.serialize(new ObjectFactory().detail(detail), null, file);
        assertEquals(detail.text, parser.deserialize(file, null, ObjectFactory.Detail.class).text);
        final int constructions = ObjectFactory.Detail.constructions.get();
        assertThrows(ParsingException.class, () -> parser.deserialize(file, null, ObjectFactory.Document.class));
        assertEquals(constructions, ObjectFactory.Detail.constructions.get());

        final StringWriter writer = new StringWriter();
        parser.serialize(new ObjectFactory().detail(null), null, writer);
        assertNull(parser.deserialize(new java.io.StringReader(writer.toString()), null, ObjectFactory.Detail.class));
        assertThrows(ParsingException.class, () -> parser.deserialize(writer.toString(), null, JAXBElement.class));

        final ObjectFactory.ExplicitModel explicit = new ObjectFactory.ExplicitModel();
        explicit.name = "explicit binding";
        for (int i = 0; i < 2; i++) {
            final String xml = parser.serialize(new ObjectFactory.ExplicitRegistry().detail(explicit));
            assertEquals(explicit.name, parser.deserialize(xml, null, ObjectFactory.ExplicitModel.class).name);
        }
    }

    @Test
    public void testJaxbBindingRestoresXmlReaderHandlersAndPropagatesSaxErrors() throws Exception {
        final org.xml.sax.helpers.DefaultHandler originalContent = new org.xml.sax.helpers.DefaultHandler();
        final org.xml.sax.helpers.DefaultHandler originalError = new org.xml.sax.helpers.DefaultHandler();
        final javax.xml.parsers.SAXParser saxParser = com.landawn.abacus.util.XmlUtil.createSAXParser();
        try {
            final org.xml.sax.XMLReader reader = saxParser.getXMLReader();
            reader.setContentHandler(originalContent);
            reader.setErrorHandler(originalError);

            final com.landawn.abacus.util.JaxbBinding binding = com.landawn.abacus.util.JaxbBinding.of(ObjectFactory.Document.class);
            final String xml = "<ns:document xmlns:ns=\"urn:model\"/>";
            final Object result = binding.unmarshal(new javax.xml.transform.sax.SAXSource(reader, new org.xml.sax.InputSource(new java.io.StringReader(xml))));
            assertInstanceOf(ObjectFactory.Document.class, result);
            assertSame(originalContent, reader.getContentHandler());
            assertSame(originalError, reader.getErrorHandler());

            // Also verify handler restoration on failure and non-fatal SAX error propagation.
            final org.xml.sax.helpers.XMLFilterImpl errorReader = new org.xml.sax.helpers.XMLFilterImpl() {
                @Override
                public void parse(final org.xml.sax.InputSource input) throws org.xml.sax.SAXException {
                    getErrorHandler().error(new org.xml.sax.SAXParseException("recoverable-error", null));
                }
            };
            errorReader.setContentHandler(originalContent);
            errorReader.setErrorHandler(originalError);
            // Reported as the JAXB runtime reports a parser error for a model without registries.
            final jakarta.xml.bind.UnmarshalException failure = assertThrows(jakarta.xml.bind.UnmarshalException.class,
                    () -> binding.unmarshal(new javax.xml.transform.sax.SAXSource(errorReader, new org.xml.sax.InputSource(new java.io.StringReader(xml)))));
            assertEquals("recoverable-error", assertInstanceOf(org.xml.sax.SAXParseException.class, failure.getCause()).getMessage());
            assertSame(originalContent, errorReader.getContentHandler());
            assertSame(originalError, errorReader.getErrorHandler());
        } finally {
            com.landawn.abacus.util.XmlUtil.recycleSAXParser(saxParser);
        }
    }

    @Test
    void testAbstractParserCreateNewFileIfNotExistsHandlesConcurrentCreationAndUncreatablePath(@TempDir final Path tempDir) throws Exception {
        assertThrows(IllegalArgumentException.class, () -> AbstractParser.createNewFileIfNotExists(null));

        // Normal creation including missing parent directory
        final File normalFile = tempDir.resolve("nested/dir/created.json").toFile();
        AbstractParser.createNewFileIfNotExists(normalFile);
        assertTrue(normalFile.isFile());

        // Concurrent creation race: first exists() returns false while another thread creates the file before
        // createFileIfNotExists(file), causing createFileIfNotExists to return false and trailing exists() to succeed.
        final Path racePath = tempDir.resolve("concurrent-race.json");
        final AtomicInteger existsCalls = new AtomicInteger();
        final File concurrentCreatedFile = new File(racePath.toString()) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean exists() {
                if (existsCalls.incrementAndGet() == 1) {
                    try {
                        Files.createFile(racePath);
                    } catch (final IOException e) {
                        throw new UncheckedIOException(e);
                    }
                    return false;
                }
                return super.exists();
            }
        };
        AbstractParser.createNewFileIfNotExists(concurrentCreatedFile);
        assertTrue(Files.isRegularFile(racePath));
        assertTrue(existsCalls.get() >= 2);

        // Non-existent file where createNewFile returns false and trailing exists() is still false -> throws IOException
        final File uncreatableFile = new File(tempDir.resolve("never-created.json").toString()) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean exists() {
                return false;
            }

            @Override
            public boolean createNewFile() {
                return false;
            }
        };
        assertThrows(IOException.class, () -> AbstractParser.createNewFileIfNotExists(uncreatableFile));
    }

    @Test
    void testPrimitiveJsonBufferBackingArrayTrimAnd256ThresholdAcrossPrimitiveTypes() {
        final Type<int[]> intArrType = Type.of(int[].class);
        final Type<?> intElemType = intArrType.elementType();

        // Direct PrimitiveJsonBuffer contract: initialCapacity = 256 over-allocates, and array() trims in place
        final PrimitiveJsonBuffer buf = PrimitiveJsonBuffer.create(intArrType, intElemType, 256);
        assertNotNull(buf);
        for (int i = 0; i < 130; i++) {
            buf.add(i * 3);
        }
        assertEquals(130, buf.size());
        assertEquals(Integer.valueOf(39), buf.get(13));
        final com.landawn.abacus.util.IntList listView = (com.landawn.abacus.util.IntList) buf.primitiveList();
        final int[] arr = (int[]) buf.array();
        assertEquals(130, arr.length, "PrimitiveJsonBuffer.array() must trim backing array to exact element count");
        assertSame(listView.internalArray(), arr, "array() must return the trimmed internal backing array without a second copy");

        assertEquals(null, PrimitiveJsonBuffer.create(null, intElemType, 16));
        assertEquals(null, PrimitiveJsonBuffer.create(intArrType, Type.of(long.class), 16));
        assertEquals(null, PrimitiveJsonBuffer.createList(Type.of(List.class)));

        // End-to-end JSON primitive array parsing across the 128 -> 256 threshold and >256 growth
        final JsonParser jp = ParserFactory.createJsonParser();
        for (final int len : new int[] { 5, 128, 129, 256, 300 }) {
            final int[] expectedInts = new int[len];
            final double[] expectedDoubles = new double[len];
            final boolean[] expectedBools = new boolean[len];
            for (int i = 0; i < len; i++) {
                expectedInts[i] = i - 50;
                expectedDoubles[i] = i * 0.5;
                expectedBools[i] = (i & 1) == 0;
            }
            org.junit.jupiter.api.Assertions.assertArrayEquals(expectedInts, jp.deserialize(jp.serialize(expectedInts), int[].class));
            org.junit.jupiter.api.Assertions.assertArrayEquals(expectedDoubles, jp.deserialize(jp.serialize(expectedDoubles), double[].class));
            org.junit.jupiter.api.Assertions.assertArrayEquals(expectedBools, jp.deserialize(jp.serialize(expectedBools), boolean[].class));
        }
    }

    @Test
    void testAbacusXmlDiscoverySelectsDeterministicCandidateOrderAcrossSubpackages() throws Exception {
        final Field cacheField = AbacusXmlParserImpl.class.getDeclaredField("discoveryCandidatesByPackagePool");
        cacheField.setAccessible(true);
        @SuppressWarnings("unchecked")
        final Map<String, ?> cache = (Map<String, ?>) cacheField.get(null);
        synchronized (cache) {
            cache.remove(PetMarker.class.getPackage().getName());
        }

        // Unrestricted parser: both sub1.PetThing and sub2.PetThing match <petThing>; deterministic sort picks sub1.PetThing
        final XmlParser unrestricted = ParserFactory.createAbacusXmlParser();
        final PetMarker discovered = unrestricted.deserialize("<petThing><tag>det</tag></petThing>", PetMarker.class);
        assertEquals(com.landawn.abacus.parser.discovery.sub1.PetThing.class, discovered.getClass());
    }

    @Test
    public void testDiscoveryPrefersExactCaseThenShallowPackage() throws Exception {
        final java.lang.reflect.Method sort = AbacusXmlParserImpl.class.getDeclaredMethod("sortDiscoveredCandidates", List.class, String.class);
        sort.setAccessible(true);
        final Class<?> deep = com.landawn.abacus.parser.discovery.sub2.PetThing.class;
        final Class<?> shallow = PetMarker.class;
        final List<Class<?>> candidates = new java.util.ArrayList<>(List.of(shallow, deep));
        sort.invoke(null, candidates, "PetThing");
        assertEquals(List.of(deep, shallow), candidates);
        sort.invoke(null, candidates, "petthing");
        assertEquals(List.of(shallow, deep), candidates);

        // The unnamed-package fixture also sorts first by name, so the sort alone cannot observe its depth: check the helper.
        final java.lang.reflect.Method depth = AbacusXmlParserImpl.class.getDeclaredMethod("packageDepth", Class.class);
        depth.setAccessible(true);
        assertEquals(0, depth.invoke(null, Class.forName("UnnamedDiscoveryCandidate")));
        assertEquals(1, depth.invoke(null, testfixtures.ConvertHierarchy.class));
    }

    @Test
    public void testRemoveOnlyAndOpaqueConcurrentSetsRetainOriginalMemberAndValue() {
        final AdversarialSetChildBean child = new AdversarialSetChildBean(1, "original");
        final AdversarialSetHolder holder = new AdversarialSetHolder();
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(AdversarialSetHolder.class);
        final Set<AdversarialSetChildBean> entries = new HashSet<>(Set.of(child));
        holder.setChildren(new java.util.AbstractSet<>() {
            @Override
            public int size() {
                return entries.size();
            }

            @Override
            public Iterator<AdversarialSetChildBean> iterator() {
                return entries.iterator();
            }

            @Override
            public boolean add(final AdversarialSetChildBean value) {
                throw new UnsupportedOperationException();
            }
        });
        assertThrows(UnsupportedOperationException.class, () -> info.setPropValue(holder, "children.count", 2, false));
        assertSame(child, entries.iterator().next());
        assertEquals(1, child.getCount());

        final ConcurrentHashMap<AdversarialSetChildBean, String> invoices = new ConcurrentHashMap<>();
        invoices.put(child, "original invoice");
        for (final Set<AdversarialSetChildBean> view : List.of(Collections.synchronizedSet(invoices.keySet("default")),
                Collections.checkedSet(invoices.keySet("default"), AdversarialSetChildBean.class))) {
            holder.setChildren(view);
            assertThrows(UnsupportedOperationException.class, () -> info.setPropValue(holder, "children.count", 2, false));
            assertSame(child, invoices.keySet().iterator().next());
            assertEquals("original invoice", invoices.get(child));
            assertEquals(1, child.getCount());
        }

        final Set<AdversarialSetChildBean> sorted = Collections
                .newSetFromMap(new java.util.concurrent.ConcurrentSkipListMap<>(Comparator.comparingInt(AdversarialSetChildBean::getCount)));
        sorted.add(child);
        holder.setChildren(sorted);
        assertThrows(UnsupportedOperationException.class, () -> info.setPropValue(holder, "children.count", 2, false));
        assertSame(child, sorted.iterator().next());
        synchronized (sorted) {
            assertTrue(info.setPropValue(holder, "children.count", 2, false));
        }
        assertTrue(sorted.contains(child));
        assertEquals(2, child.getCount());
    }

    @Test
    public void testForwardingKeySetRetainsMappedValue() {
        final ConcurrentHashMap<AdversarialSetChildBean, String> invoices = new ConcurrentHashMap<>();
        final AdversarialSetChildBean child = new AdversarialSetChildBean(1, "original");
        invoices.put(child, "invoice-1");
        final AdversarialSetHolder holder = new AdversarialSetHolder();
        holder.setChildren(new com.google.common.collect.ForwardingSet<>() {
            @Override
            protected Set<AdversarialSetChildBean> delegate() {
                return invoices.keySet("default");
            }
        });
        assertThrows(UnsupportedOperationException.class,
                () -> ParserUtil.getBeanInfo(AdversarialSetHolder.class).setPropValue(holder, "children.count", 2, false));
        assertEquals(1, child.getCount());
        assertEquals("invoice-1", invoices.get(child));
        assertSame(child, invoices.keys().nextElement());
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    public void testOpaqueSetProbeDoesNotRestoreRemovedChild(final boolean removeDuringSelection) {
        final Set<AdversarialSetChildBean> backing = ConcurrentHashMap.newKeySet();
        final AdversarialSetChildBean child = new AdversarialSetChildBean(1, "original");
        backing.add(child);
        final AtomicBoolean removalPending = new AtomicBoolean(true);
        final AdversarialSetHolder holder = new AdversarialSetHolder();
        holder.setChildren(new java.util.AbstractSet<>() {
            @Override
            public int size() {
                return backing.size();
            }

            @Override
            public boolean remove(final Object o) {
                return backing.remove(o);
            }

            @Override
            public boolean add(final AdversarialSetChildBean e) {
                if (!removeDuringSelection && removalPending.getAndSet(false)) {
                    assertTrue(backing.remove(e));
                }
                return backing.add(e);
            }

            @Override
            public Iterator<AdversarialSetChildBean> iterator() {
                final Iterator<AdversarialSetChildBean> it = backing.iterator();
                return new Iterator<>() {
                    @Override
                    public boolean hasNext() {
                        return it.hasNext();
                    }

                    @Override
                    public AdversarialSetChildBean next() {
                        final AdversarialSetChildBean selected = it.next();
                        if (removeDuringSelection && removalPending.getAndSet(false)) {
                            assertTrue(backing.remove(selected));
                        }
                        return selected;
                    }
                };
            }
        });
        assertTrue(ParserUtil.getBeanInfo(AdversarialSetHolder.class).setPropValue(holder, "children.note", "edited", false));
        assertFalse(removalPending.get());
        assertEquals("edited", child.getNote());
        assertTrue(backing.isEmpty());
    }

    @Test
    public void testDirectSetWrappersSupportSingleThreadedWritesAndRejectConcurrentDelegates() {
        final AdversarialSetHolder holder = new AdversarialSetHolder();
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(AdversarialSetHolder.class);

        // Single-threaded Guava ForwardingSet (direct Set, not AbstractCollection) works both when empty and non-empty.
        final Set<AdversarialSetChildBean> guavaBacking = new LinkedHashSet<>();
        final Set<AdversarialSetChildBean> forwarding = new com.google.common.collect.ForwardingSet<>() {
            @Override
            protected Set<AdversarialSetChildBean> delegate() {
                return guavaBacking;
            }
        };
        holder.setChildren(forwarding);
        assertTrue(info.setPropValue(holder, "children.count", 1, false));
        assertEquals(1, guavaBacking.size());
        assertTrue(info.setPropValue(holder, "children.count", 2, false));
        assertEquals(1, guavaBacking.size());
        final AdversarialSetChildBean guavaChild = guavaBacking.iterator().next();
        assertEquals(2, guavaChild.getCount());
        assertTrue(guavaBacking.contains(guavaChild));

        // Direct Set proxy over a non-concurrent LinkedHashSet works without requiring monitor acquisition.
        final AdversarialSetChildBean child = new AdversarialSetChildBean(1, "original");
        final Set<AdversarialSetChildBean> backing = new LinkedHashSet<>(Set.of(child));
        @SuppressWarnings("unchecked")
        final Set<AdversarialSetChildBean> view = (Set<AdversarialSetChildBean>) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] { Set.class }, (proxy, method, args) -> method.invoke(backing, args));
        holder.setChildren(view);
        assertTrue(info.setPropValue(holder, "children.count", 3, false));
        assertTrue(backing.contains(child));
        assertEquals(3, child.getCount());

        // Remove-only direct Set wrapper retains its member when add throws UnsupportedOperationException.
        final Set<AdversarialSetChildBean> removeOnlyBacking = new LinkedHashSet<>(Set.of(child));
        final Set<AdversarialSetChildBean> removeOnlyForwarding = new com.google.common.collect.ForwardingSet<>() {
            @Override
            protected Set<AdversarialSetChildBean> delegate() {
                return removeOnlyBacking;
            }

            @Override
            public boolean add(final AdversarialSetChildBean element) {
                throw new UnsupportedOperationException();
            }
        };
        holder.setChildren(removeOnlyForwarding);
        assertThrows(UnsupportedOperationException.class, () -> info.setPropValue(holder, "children.count", 4, false));
        assertSame(child, removeOnlyBacking.iterator().next());
        assertEquals(3, child.getCount());

        // Direct Set proxy over a concurrent delegate exposes Spliterator.CONCURRENT and is rejected safely.
        final Set<AdversarialSetChildBean> concurrentBacking = ConcurrentHashMap.newKeySet();
        concurrentBacking.add(child);
        @SuppressWarnings("unchecked")
        final Set<AdversarialSetChildBean> concurrentProxy = (Set<AdversarialSetChildBean>) java.lang.reflect.Proxy
                .newProxyInstance(getClass().getClassLoader(), new Class<?>[] { Set.class }, (proxy, method, args) -> method.invoke(concurrentBacking, args));
        holder.setChildren(concurrentProxy);
        assertThrows(UnsupportedOperationException.class, () -> info.setPropValue(holder, "children.count", 5, false));
        assertSame(child, concurrentBacking.iterator().next());
        assertEquals(3, child.getCount());
    }

    @Test
    public void testEmptyMapViewsValidateLeafBeforeInsertion() {
        final Map<AdversarialSetChildBean, String> plain = new HashMap<>();
        final AdversarialSetHolder holder = new AdversarialSetHolder();
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(AdversarialSetHolder.class);
        for (final Map<AdversarialSetChildBean, String> map : List.of(plain, Collections.synchronizedMap(plain),
                Collections.checkedMap(plain, AdversarialSetChildBean.class, String.class))) {
            holder.setChildren(map.keySet());
            final RuntimeException error = assertThrows(RuntimeException.class, () -> info.setPropValue(holder, "children.count", "invalid", false));
            assertFalse(error instanceof UnsupportedOperationException);
            assertThrows(UnsupportedOperationException.class, () -> info.setPropValue(holder, "children.count", 2, false));
            assertTrue(map.isEmpty());
        }
    }

    @Test
    public void testMapSetRemovalStopsAtSelectedMember() {
        final AtomicInteger visits = new AtomicInteger();
        class CountingKeys extends java.util.AbstractSet<AdversarialSetChildBean> {
            private final Set<AdversarialSetChildBean> keys;

            CountingKeys(final Set<AdversarialSetChildBean> keys) {
                this.keys = keys;
            }

            @Override
            public int size() {
                return keys.size();
            }

            @Override
            public java.util.Spliterator<AdversarialSetChildBean> spliterator() {
                return keys.spliterator();
            }

            @Override
            public Iterator<AdversarialSetChildBean> iterator() {
                final Iterator<AdversarialSetChildBean> it = keys.iterator();
                return new Iterator<>() {
                    @Override
                    public boolean hasNext() {
                        return it.hasNext();
                    }

                    @Override
                    public AdversarialSetChildBean next() {
                        visits.incrementAndGet();
                        return it.next();
                    }

                    @Override
                    public void remove() {
                        it.remove();
                    }
                };
            }
        }
        final Map<AdversarialSetChildBean, Boolean> identity = new java.util.IdentityHashMap<>() {
            @Override
            public Set<AdversarialSetChildBean> keySet() {
                return new CountingKeys(super.keySet());
            }
        };
        final Map<AdversarialSetChildBean, Boolean> sorted = new TreeMap<>(Comparator.comparingInt(AdversarialSetChildBean::getCount)) {
            @Override
            public Set<AdversarialSetChildBean> keySet() {
                return new CountingKeys(super.keySet());
            }
        };
        final AdversarialSetHolder holder = new AdversarialSetHolder();
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(AdversarialSetHolder.class);
        for (final Map<AdversarialSetChildBean, Boolean> map : List.of(identity, sorted)) {
            final Set<AdversarialSetChildBean> set = Collections.newSetFromMap(map);
            for (int i = 0; i < 1000; i++) {
                set.add(new AdversarialSetChildBean(i, "original"));
            }
            final AdversarialSetChildBean first = set.iterator().next();
            visits.set(0);
            holder.setChildren(set);
            assertTrue(info.setPropValue(holder, "children.note", "edited", false));
            assertTrue(visits.get() <= 3, "Unexpected sibling visits: " + visits.get());
            assertEquals(1000, map.size());
            assertEquals("edited", first.getNote());
        }
    }

    @Test
    public void testConcurrentMapSetRejectingIdentityProbeKeepsMapping() {
        final Map<AdversarialSetChildBean, Boolean> throwingMap = new ConcurrentHashMap<>() {
            @Override
            public Boolean remove(final Object key) {
                return super.remove(AdversarialSetChildBean.class.cast(key));
            }
        };
        final Map<AdversarialSetChildBean, Boolean> nullReturningMap = new ConcurrentHashMap<>() {
            @Override
            public Boolean remove(final Object key) {
                return key instanceof AdversarialSetChildBean ? super.remove(key) : null;
            }
        };
        final Map<AdversarialSetChildBean, Boolean> guardedBothMap = new ConcurrentHashMap<>() {
            @Override
            public Boolean remove(final Object key) {
                return key instanceof AdversarialSetChildBean ? super.remove(key) : null;
            }

            @Override
            public boolean containsKey(final Object key) {
                return key instanceof AdversarialSetChildBean && super.containsKey(key);
            }
        };
        final AdversarialSetHolder holder = new AdversarialSetHolder();
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(AdversarialSetHolder.class);
        for (final Map<AdversarialSetChildBean, Boolean> map : List.of(throwingMap, nullReturningMap, guardedBothMap)) {
            final Set<AdversarialSetChildBean> set = Collections.newSetFromMap(map);
            final AdversarialSetChildBean child = new AdversarialSetChildBean(1, "original");
            set.add(child);
            holder.setChildren(set);
            assertThrows(UnsupportedOperationException.class, () -> info.setPropValue(holder, "children.count", 2, false));
            assertSame(child, set.iterator().next());
            assertTrue(set.contains(child));
            assertEquals(Boolean.TRUE, map.get(child));
            assertEquals(1, child.getCount());
            synchronized (set) {
                assertTrue(info.setPropValue(holder, "children.count", 2, false));
            }
            assertTrue(set.contains(child));
            assertEquals(Boolean.TRUE, map.get(child));
            assertEquals(2, child.getCount());
        }
    }

    private static class AllRemovalsOverriddenChm extends ConcurrentHashMap<AdversarialSetChildBean, String> {
        private static final long serialVersionUID = 1L;
        int computeIfPresentCalls;

        @Override
        public String remove(final Object key) {
            return super.remove(key);
        }

        @Override
        public String computeIfPresent(final AdversarialSetChildBean key,
                final java.util.function.BiFunction<? super AdversarialSetChildBean, ? super String, ? extends String> remappingFunction) {
            computeIfPresentCalls++;
            return super.computeIfPresent(key, remappingFunction);
        }

        @Override
        public String compute(final AdversarialSetChildBean key,
                final java.util.function.BiFunction<? super AdversarialSetChildBean, ? super String, ? extends String> remappingFunction) {
            return super.compute(key, remappingFunction);
        }
    }

    private static final class AllRemovalsAndGetOverriddenChm extends AllRemovalsOverriddenChm {
        private static final long serialVersionUID = 1L;

        @Override
        public String get(final Object key) {
            // A typed lookup that silently rejects foreign probe keys forces the identity search.
            return key instanceof AdversarialSetChildBean ? super.get(key) : null;
        }
    }

    @Test
    public void testConcurrentHashMapOverridingAllAtomicRemovalsSupportsNestedWriteWithoutDataLoss() {
        // Restores the r135 behavior: when remove(Object), computeIfPresent and compute are all overridden, the key is
        // detached through the typed computeIfPresent after confirming that the mapping holds the selected instance.
        for (final AllRemovalsOverriddenChm map : List.of(new AllRemovalsOverriddenChm(), new AllRemovalsAndGetOverriddenChm())) {
            final AdversarialSetChildBean child = new AdversarialSetChildBean(1, "original");
            final AdversarialSetChildBean sibling = new AdversarialSetChildBean(5, "sibling");
            map.put(child, "original invoice");
            map.put(sibling, "sibling invoice");
            final AdversarialSetHolder holder = new AdversarialSetHolder();
            holder.setChildren(map.keySet("default"));
            final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(AdversarialSetHolder.class);
            final AdversarialSetChildBean selected = map.keySet().iterator().next();
            final String selectedValue = map.get(selected);
            assertTrue(info.setPropValue(holder, "children.count", 9, false));
            assertEquals(9, selected.getCount());
            assertEquals(2, map.size());
            // The detached key was rehashed with its own mapped value, not the key set's default value.
            assertSame(selectedValue, map.get(selected));
            assertTrue(map.computeIfPresentCalls > 0);

            // A failing leaf reinserts the key with its value.
            final AdversarialSetChildBean head = map.keySet().iterator().next();
            final String headValue = map.get(head);
            assertThrows(RuntimeException.class, () -> info.setPropValue(holder, "children.count", "invalid", false));
            assertEquals(2, map.size());
            assertSame(headValue, map.get(head));
            assertTrue(map.containsValue("original invoice"));
            assertTrue(map.containsValue("sibling invoice"));
        }
    }

    private static final class HookedConcurrentBackingMap<K, V> extends java.util.AbstractMap<K, V> {
        private final java.util.concurrent.ConcurrentHashMap<K, V> delegate = new java.util.concurrent.ConcurrentHashMap<>();
        java.util.function.Consumer<K> afterFirstNext;

        @Override
        public V put(final K key, final V value) {
            return delegate.put(key, value);
        }

        @Override
        public V remove(final Object key) {
            return delegate.remove(key);
        }

        @Override
        public boolean containsKey(final Object key) {
            return delegate.containsKey(key);
        }

        @Override
        public int size() {
            return delegate.size();
        }

        @Override
        public boolean isEmpty() {
            return delegate.isEmpty();
        }

        @Override
        public void clear() {
            delegate.clear();
        }

        @Override
        public Set<Entry<K, V>> entrySet() {
            final Set<Entry<K, V>> es = delegate.entrySet();
            return new java.util.AbstractSet<>() {
                @Override
                public Iterator<Entry<K, V>> iterator() {
                    final Iterator<Entry<K, V>> it = es.iterator();
                    return new Iterator<>() {
                        @Override
                        public boolean hasNext() {
                            return it.hasNext();
                        }

                        @Override
                        public Entry<K, V> next() {
                            final Entry<K, V> entry = it.next();
                            final java.util.function.Consumer<K> hook = afterFirstNext;
                            if (hook != null) {
                                afterFirstNext = null;
                                hook.accept(entry.getKey());
                            }
                            return entry;
                        }

                        @Override
                        public void remove() {
                            it.remove();
                        }
                    };
                }

                @Override
                public int size() {
                    return es.size();
                }
            };
        }
    }

    private static final class PlainChmSubclass extends java.util.concurrent.ConcurrentHashMap<AdversarialSetChildBean, String> {
        private static final long serialVersionUID = 1L;
    }

    private static final class TypedComputeIfPresentMap extends java.util.concurrent.ConcurrentHashMap<AdversarialSetChildBean, String> {
        private static final long serialVersionUID = 1L;
        final AtomicInteger entrySetCalls = new AtomicInteger();

        @Override
        public String computeIfPresent(final AdversarialSetChildBean key,
                final java.util.function.BiFunction<? super AdversarialSetChildBean, ? super String, ? extends String> remappingFunction) {
            return super.computeIfPresent(key, remappingFunction);
        }

        @Override
        public Set<Entry<AdversarialSetChildBean, String>> entrySet() {
            entrySetCalls.incrementAndGet();
            return super.entrySet();
        }
    }

    private static final class GuardedRemoveChm extends java.util.concurrent.ConcurrentHashMap<AdversarialSetChildBean, String> {
        private static final long serialVersionUID = 1L;
        final AtomicInteger removeCalls = new AtomicInteger();

        @Override
        public String remove(final Object key) {
            removeCalls.incrementAndGet();
            if (!(key instanceof AdversarialSetChildBean)) {
                throw new ClassCastException("Unexpected non-bean key in overridden remove(Object)");
            }
            return super.remove(key);
        }
    }

    private static class BothOverriddenChm extends java.util.concurrent.ConcurrentHashMap<AdversarialSetChildBean, String> {
        private static final long serialVersionUID = 1L;
        int computeCalls;
        int entrySetCalls;
        int conditionalRemoves;

        @Override
        public String remove(final Object key) {
            if (!(key instanceof AdversarialSetChildBean)) {
                throw new ClassCastException("Unexpected non-bean key in remove(Object)");
            }
            return super.remove(key);
        }

        @Override
        public boolean remove(final Object key, final Object value) {
            conditionalRemoves++;
            return super.remove(key, value);
        }

        @Override
        public Set<Entry<AdversarialSetChildBean, String>> entrySet() {
            entrySetCalls++;
            return super.entrySet();
        }

        @Override
        public String computeIfPresent(final AdversarialSetChildBean key,
                final java.util.function.BiFunction<? super AdversarialSetChildBean, ? super String, ? extends String> remappingFunction) {
            computeCalls++;
            return super.computeIfPresent(key, remappingFunction);
        }
    }

    @Test
    public void testNestedKeyWritePreservesConcurrentMapReplacements() {
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(AdversarialSetHolder.class);
        final AdversarialSetHolder holder = new AdversarialSetHolder();
        final BothOverriddenChm map = new BothOverriddenChm();
        holder.setChildren(map.keySet("default"));

        final AdversarialSetChildBean original = new AdversarialSetChildBean(4, "original");
        final String initial = "invoice";
        map.put(original, initial);
        original.onHashCode = () -> assertTrue(map.replace(original, initial, "updated"));
        assertTrue(info.setPropValue(holder, "children.count", 44, false));
        assertEquals("updated", map.get(original));

        // Equal values can be distinct objects. Restore the exact value installed after selection.
        final String latest = new String("updated");
        original.onHashCode = () -> assertEquals("updated", map.put(original, latest));
        assertTrue(info.setPropValue(holder, "children.count", 45, false));
        assertSame(latest, map.get(original));

        final AdversarialSetChildBean replacement = new AdversarialSetChildBean(45, "replacement");
        original.onHashCode = () -> {
            assertSame(latest, map.remove(original));
            map.put(replacement, latest);
        };
        assertTrue(info.setPropValue(holder, "children.note", "stale write", false));
        assertEquals(1, map.size());
        assertSame(replacement, map.keySet().iterator().next());
        assertEquals("replacement", replacement.getNote());
        assertSame(latest, map.get(replacement));

        // A disappeared key must not turn a one-key operation into a full-map search.
        for (int i = 100; i < 1100; i++) {
            map.put(new AdversarialSetChildBean(i, "sibling"), "keep");
        }
        final AdversarialSetChildBean selected = map.keySet().iterator().next();
        selected.onHashCode = () -> assertNotNull(map.remove(selected));
        assertTrue(info.setPropValue(holder, "children.note", "after removal", false));
        assertEquals(1000, map.size());
        assertFalse(map.containsKey(selected));
        assertEquals(0, map.computeCalls, "The inherited compute operation avoids the typed bridge and repeated hashing");
        assertEquals(0, map.entrySetCalls);
        assertEquals(0, map.conditionalRemoves);
    }

    @Test
    public void testNestedKeyWriteWithCoordinatedReinsertion() {
        final Object lock = new Object();
        final ConcurrentHashMap<AdversarialSetChildBean, String> map = new ConcurrentHashMap<>();
        final AdversarialSetHolder holder = new AdversarialSetHolder();
        holder.setChildren(map.keySet("default"));
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(AdversarialSetHolder.class);
        final CompletableFuture<AdversarialSetChildBean> detached = new CompletableFuture<>();
        final CompletableFuture<Void> writerStarted = new CompletableFuture<>();
        final AdversarialSetChildBean original = new AdversarialSetChildBean(1, "original") {
            @Override
            public void setCount(final int count) {
                assertTrue(map.isEmpty());
                detached.complete(this);
                writerStarted.orTimeout(10, TimeUnit.SECONDS).join();
                super.setCount(count);
            }
        };
        map.put(original, "v1");

        final CompletableFuture<String> previousValue = detached.thenApplyAsync(key -> {
            writerStarted.complete(null);
            synchronized (lock) {
                return map.put(key, "v2");
            }
        }, Thread::startVirtualThread);

        synchronized (lock) {
            assertTrue(info.setPropValue(holder, "children.count", 7, false));
        }
        assertEquals("v1", previousValue.orTimeout(10, TimeUnit.SECONDS).join());
        assertEquals(7, original.getCount());
        assertEquals(1, map.size());
        assertSame(original, map.keySet().iterator().next());
        assertEquals("v2", map.get(original));
    }

    @Test
    public void testNestedKeyWriteWithTypeCheckedMapReads() {
        final AtomicInteger searches = new AtomicInteger();
        final BothOverriddenChm map = new BothOverriddenChm() {
            @Override
            public String get(final Object key) {
                return super.get(AdversarialSetChildBean.class.cast(key));
            }

            @Override
            public <U> U searchKeys(final long parallelismThreshold, final Function<? super AdversarialSetChildBean, ? extends U> searchFunction) {
                searches.incrementAndGet();
                return super.searchKeys(parallelismThreshold, searchFunction);
            }
        };
        final AdversarialSetHolder holder = new AdversarialSetHolder();
        holder.setChildren(map.keySet("default"));
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(AdversarialSetHolder.class);
        final AdversarialSetChildBean original = new AdversarialSetChildBean(1, "original");
        map.put(original, "invoice");
        assertTrue(info.setPropValue(holder, "children.count", 2, false));
        assertEquals("invoice", map.get(original));
        assertEquals(0, searches.get(), "The mapping must be detached without searching unrelated buckets");

        final AdversarialSetChildBean replacement = new AdversarialSetChildBean(2, "replacement");
        original.onHashCode = () -> {
            assertEquals("invoice", map.remove(original));
            map.put(replacement, "invoice");
        };
        assertTrue(info.setPropValue(holder, "children.note", "stale write", false));
        assertSame(replacement, map.keySet().iterator().next());
        assertEquals("replacement", replacement.getNote());
        assertEquals(0, searches.get());

        map.put(new AdversarialSetChildBean(3, "sibling"), "keep");
        final AdversarialSetChildBean selected = map.keySet().iterator().next();
        selected.onHashCode = () -> assertNotNull(map.remove(selected));
        assertTrue(info.setPropValue(holder, "children.note", "after removal", false));
        assertEquals(1, map.size());
        assertFalse(map.containsKey(selected));
        assertEquals(0, searches.get(), "A disappeared key must not trigger a search");
    }

    @Test
    void testSetPropValueConcurrentSetFromMapRemovalAndConcurrentHashMapKeySetViewBackingValues() {
        final ParserUtil.BeanInfo advInfo = ParserUtil.getBeanInfo(AdversarialSetHolder.class);
        final AdversarialSetHolder advHolder = new AdversarialSetHolder();

        // 1. Collections.newSetFromMap(ConcurrentMap): concurrent removal of selected child right after iterator.next()
        //    must return true and stay removed (neither add-support probe nor finally reinsertion may undo it).
        final HookedConcurrentBackingMap<AdversarialSetChildBean, Boolean> hookedMap = new HookedConcurrentBackingMap<>();
        final Set<AdversarialSetChildBean> mapBackedSet = Collections.newSetFromMap(hookedMap);
        final AdversarialSetChildBean m1 = new AdversarialSetChildBean(1, "init-1");
        final AdversarialSetChildBean m2 = new AdversarialSetChildBean(2, "init-2");
        mapBackedSet.add(m1);
        mapBackedSet.add(m2);
        final AtomicBoolean removedHookRan = new AtomicBoolean(false);
        final AdversarialSetChildBean[] removedTarget = new AdversarialSetChildBean[1];
        hookedMap.afterFirstNext = selected -> {
            removedHookRan.set(true);
            removedTarget[0] = selected;
            assertTrue(mapBackedSet.remove(selected), "Concurrent remove(selected) must return true");
        };
        advHolder.setChildren(mapBackedSet);
        assertTrue(advInfo.setPropValue(advHolder, "children.note", "edited", false));
        assertTrue(removedHookRan.get());
        assertEquals("edited", removedTarget[0].getNote());
        assertFalse(mapBackedSet.contains(removedTarget[0]), "Concurrently removed child must not be reinserted");
        assertEquals(1, mapBackedSet.size());

        // Real unsubclassed Collections.newSetFromMap(new ConcurrentHashMap<>()) key/non-key/collision/failure writes
        final Set<AdversarialSetChildBean> realChmSet = Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
        final AdversarialSetChildBean rc1 = new AdversarialSetChildBean(10, "rc1");
        realChmSet.add(rc1);
        advHolder.setChildren(realChmSet);
        assertTrue(advInfo.setPropValue(advHolder, "children.count", 25, false));
        assertTrue(realChmSet.contains(new AdversarialSetChildBean(25, null)));
        assertEquals(1, realChmSet.size());

        // ConcurrentSkipListSet: atomic pollFirst() eliminates the select-vs-remove race window;
        // concurrent removal of sk1 before pollFirst() selects and updates sk2 instead of restoring sk1
        final AtomicBoolean skipBeforePollArmed = new AtomicBoolean(false);
        final AdversarialSetChildBean sk1 = new AdversarialSetChildBean(1, "sk1");
        final AdversarialSetChildBean sk2 = new AdversarialSetChildBean(2, "sk2");
        final java.util.concurrent.ConcurrentSkipListSet<AdversarialSetChildBean> skipSet = new java.util.concurrent.ConcurrentSkipListSet<AdversarialSetChildBean>(
                java.util.Comparator.comparingInt(AdversarialSetChildBean::getCount)) {
            private static final long serialVersionUID = 1L;

            @Override
            public AdversarialSetChildBean pollFirst() {
                if (skipBeforePollArmed.compareAndSet(true, false)) {
                    assertTrue(remove(sk1));
                }
                return super.pollFirst();
            }
        };
        skipSet.add(sk1);
        skipSet.add(sk2);
        skipBeforePollArmed.set(true);
        advHolder.setChildren(skipSet);
        assertTrue(advInfo.setPropValue(advHolder, "children.note", "sk-edited", false));
        assertEquals(List.of(sk2), List.copyOf(skipSet));
        assertEquals("sk-edited", sk2.getNote());
        assertEquals("sk1", sk1.getNote());

        // 2. ConcurrentHashMap.keySet("default"): updating non-key or key fields (or failing setter) must preserve
        //    existing backing-map values ("invoice-1"), NOT overwrite them with "default"!
        final java.util.concurrent.ConcurrentHashMap<AdversarialSetChildBean, String> invoiceMap = new java.util.concurrent.ConcurrentHashMap<>();
        final AdversarialSetChildBean invChild = new AdversarialSetChildBean(1, "draft");
        invoiceMap.put(invChild, "invoice-1");
        final Set<AdversarialSetChildBean> keySetWithDefault = invoiceMap.keySet("default");
        advHolder.setChildren(keySetWithDefault);

        assertTrue(advInfo.setPropValue(advHolder, "children.note", "approved", false));
        assertEquals("approved", invChild.getNote());
        assertEquals("invoice-1", invoiceMap.get(invChild), "Associated map value must remain 'invoice-1', not 'default'");

        assertTrue(advInfo.setPropValue(advHolder, "children.count", 77, false));
        assertEquals(77, invChild.getCount());
        assertEquals("invoice-1", invoiceMap.get(new AdversarialSetChildBean(77, null)),
                "Rehashed key must retain its original associated map value 'invoice-1'");

        assertThrows(RuntimeException.class, () -> advInfo.setPropValue(advHolder, "children.count", "not-an-int", false));
        assertEquals("invoice-1", invoiceMap.get(invChild), "Failed setter must still restore original map value 'invoice-1'");

        // Empty ConcurrentHashMap.keySet("default") uses "default" for newly inserted child
        final java.util.concurrent.ConcurrentHashMap<AdversarialSetChildBean, String> emptyInvoiceMap = new java.util.concurrent.ConcurrentHashMap<>();
        advHolder.setChildren(emptyInvoiceMap.keySet("default"));
        assertTrue(advInfo.setPropValue(advHolder, "children.count", 5, false));
        assertEquals("default", emptyInvoiceMap.get(new AdversarialSetChildBean(5, null)));

        // ConcurrentHashMap.keySet() (no default value) and Collections.synchronizedMap(...).keySet() fail fast with UOE
        advHolder.setChildren(invoiceMap.keySet());
        assertThrows(UnsupportedOperationException.class, () -> advInfo.setPropValue(advHolder, "children.note", "x", false));
        assertEquals("invoice-1", invoiceMap.get(invChild));

        final Map<AdversarialSetChildBean, String> syncBacking = Collections.synchronizedMap(new LinkedHashMap<>());
        final AdversarialSetChildBean syncKey = new AdversarialSetChildBean(3, "sync");
        syncBacking.put(syncKey, "invoice-3");
        advHolder.setChildren(syncBacking.keySet());
        assertThrows(UnsupportedOperationException.class, () -> advInfo.setPropValue(advHolder, "children.note", "x", false));
        assertEquals("invoice-3", syncBacking.get(syncKey));

        // 3. CopyOnWriteArraySet leading-null concurrent clear() must never resurrect [2, 3] (at any interleaving point)
        for (final int phase : new int[] { 0, 1, 2 }) {
            final HookedCopyOnWriteSet<AdversarialSetChildBean> clearRaceCow = new HookedCopyOnWriteSet<>();
            clearRaceCow.add(null);
            clearRaceCow.add(new AdversarialSetChildBean(2, "two"));
            clearRaceCow.add(new AdversarialSetChildBean(3, "three"));
            if (phase == 0) {
                clearRaceCow.afterIteratorCaptured = clearRaceCow::clear;
            } else if (phase == 1) {
                clearRaceCow.beforeAdd = clearRaceCow::clear;
            } else {
                clearRaceCow.beforeRemoveNull = clearRaceCow::clear;
            }
            advHolder.setChildren(clearRaceCow);
            assertTrue(advInfo.setPropValue(advHolder, "children.count", 7, false));
            assertFalse(clearRaceCow.contains(new AdversarialSetChildBean(2, null)), "Cleared element 2 must never be resurrected (phase=" + phase + ")");
            assertFalse(clearRaceCow.contains(new AdversarialSetChildBean(3, null)), "Cleared element 3 must never be resurrected (phase=" + phase + ")");
            assertTrue(clearRaceCow.isEmpty(), "Expected empty set after concurrent clear (phase=" + phase + "), got " + clearRaceCow);
        }

        // 4. CopyOnWriteArraySet leading-null replacement runs in O(n) equality comparisons (not quadratic 5,049 / 20,099)
        for (final int n : new int[] { 100, 200 }) {
            final CopyOnWriteArraySet<AdversarialSetChildBean> sizedCow = new CopyOnWriteArraySet<>();
            sizedCow.add(null);
            for (int i = 1; i < n; i++) {
                sizedCow.add(new AdversarialSetChildBean(i, "c" + i));
            }
            AdversarialSetChildBean.equalsComparisons.set(0);
            advHolder.setChildren(sizedCow);
            assertTrue(advInfo.setPropValue(advHolder, "children.count", 999, false));
            final int eqCalls = AdversarialSetChildBean.equalsComparisons.get();
            assertTrue(eqCalls <= n + 2, "Expected O(n) equality comparisons for n=" + n + ", but observed " + eqCalls);
            assertEquals(n, sizedCow.size());
            assertFalse(sizedCow.contains(null));
            assertTrue(sizedCow.contains(new AdversarialSetChildBean(999, null)));
        }

        // 5. Equal-key replacement race on Collections.newSetFromMap(new ConcurrentHashMap<>()) (both via iterator hook
        //    and real unsubclassed ConcurrentHashMap): removing selected A and inserting equal distinct B must retain B
        //    (by reference identity ==), NOT evict B and restore stale A!
        final HookedConcurrentBackingMap<AdversarialSetChildBean, Boolean> replaceHookedMap = new HookedConcurrentBackingMap<>();
        final Set<AdversarialSetChildBean> replaceHookedSet = Collections.newSetFromMap(replaceHookedMap);
        final AdversarialSetChildBean hookA = new AdversarialSetChildBean(42, "old-A");
        final AdversarialSetChildBean hookB = new AdversarialSetChildBean(42, "fresh-B");
        replaceHookedSet.add(hookA);
        replaceHookedMap.afterFirstNext = selected -> {
            assertSame(hookA, selected);
            assertTrue(replaceHookedSet.remove(hookA));
            assertTrue(replaceHookedSet.add(hookB));
        };
        advHolder.setChildren(replaceHookedSet);
        assertTrue(advInfo.setPropValue(advHolder, "children.note", "stale-write", false));
        assertEquals(1, replaceHookedSet.size());
        assertSame(hookB, replaceHookedSet.iterator().next(), "Equal replacement instance B must remain in SetFromMap");
        assertEquals("fresh-B", replaceHookedSet.iterator().next().getNote());

        final Set<AdversarialSetChildBean> realReplaceChmSet = Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
        final AdversarialSetChildBean realA = new AdversarialSetChildBean(42, "old-A");
        final AdversarialSetChildBean realB = new AdversarialSetChildBean(42, "fresh-B");
        realReplaceChmSet.add(realA);
        realA.onHashCode = () -> {
            assertTrue(realReplaceChmSet.remove(realA));
            assertTrue(realReplaceChmSet.add(realB));
        };
        advHolder.setChildren(realReplaceChmSet);
        assertTrue(advInfo.setPropValue(advHolder, "children.note", "stale-write", false));
        assertEquals(1, realReplaceChmSet.size());
        assertSame(realB, realReplaceChmSet.iterator().next(), "Equal replacement instance B must remain in real CHM SetFromMap");
        assertEquals("fresh-B", realReplaceChmSet.iterator().next().getNote());

        // 6. Equal-key replacement race on ConcurrentHashMap.keySet("default"): removing A -> "invoice-1" and installing
        //    equal distinct B -> "invoice-2" must keep BOTH stored key B (by ==) AND mapped value "invoice-2"!
        final java.util.concurrent.ConcurrentHashMap<AdversarialSetChildBean, String> replaceInvoiceMap = new java.util.concurrent.ConcurrentHashMap<>();
        final AdversarialSetChildBean keyA = new AdversarialSetChildBean(7, "old-A");
        final AdversarialSetChildBean keyB = new AdversarialSetChildBean(7, "fresh-B");
        replaceInvoiceMap.put(keyA, "invoice-1");
        keyA.onHashCode = () -> {
            assertTrue(replaceInvoiceMap.remove(keyA, "invoice-1"));
            assertEquals(null, replaceInvoiceMap.put(keyB, "invoice-2"));
        };
        advHolder.setChildren(replaceInvoiceMap.keySet("default"));
        assertTrue(advInfo.setPropValue(advHolder, "children.note", "stale-write", false));
        assertEquals(1, replaceInvoiceMap.size());
        final AdversarialSetChildBean storedKey = replaceInvoiceMap.keySet().iterator().next();
        assertSame(keyB, storedKey, "Stored key in ConcurrentHashMap must remain exact replacement instance B, not A");
        assertEquals("fresh-B", storedKey.getNote());
        assertEquals("invoice-2", replaceInvoiceMap.get(keyB));

        // 7. ConcurrentSkipListSet equal-key replacement races (both before pollFirst() and while popped during setter):
        //    (a) swap skA -> skB before pollFirst(): pollFirst() pops and updates skB; stale skA is never restored
        final AdversarialSetChildBean skA = new AdversarialSetChildBean(5, "old-skA");
        final AdversarialSetChildBean skB = new AdversarialSetChildBean(5, "fresh-skB");
        final AtomicBoolean skipReplaceArmed = new AtomicBoolean(false);
        final java.util.concurrent.ConcurrentSkipListSet<AdversarialSetChildBean> skipReplaceSet = new java.util.concurrent.ConcurrentSkipListSet<AdversarialSetChildBean>(
                java.util.Comparator.comparingInt(AdversarialSetChildBean::getCount)) {
            private static final long serialVersionUID = 1L;

            @Override
            public AdversarialSetChildBean pollFirst() {
                if (skipReplaceArmed.compareAndSet(true, false)) {
                    assertTrue(remove(skA));
                    assertTrue(add(skB));
                }
                return super.pollFirst();
            }
        };
        skipReplaceSet.add(skA);
        skipReplaceArmed.set(true);
        advHolder.setChildren(skipReplaceSet);
        assertTrue(advInfo.setPropValue(advHolder, "children.note", "updated-B", false));
        assertEquals(1, skipReplaceSet.size());
        assertSame(skB, skipReplaceSet.iterator().next(), "Replacement instance skB must be the sole element in ConcurrentSkipListSet");
        assertEquals("updated-B", skB.getNote());
        assertEquals("old-skA", skA.getNote());

        //    (b) concurrent add(skB2) while skA2 is popped during setter: finally's add(skA2) (putIfAbsent) preserves skB2!
        final java.util.concurrent.ConcurrentSkipListSet<HookedChildBean> skipDuringSetter = new java.util.concurrent.ConcurrentSkipListSet<>(
                java.util.Comparator.comparingInt(HookedChildBean::getCount));
        final HookedChildBean skA2 = new HookedChildBean(5);
        final HookedChildBean skB2 = new HookedChildBean(5);
        skB2.setNote("fresh-B2");
        skA2.onSetNote = () -> assertTrue(skipDuringSetter.add(skB2));
        skipDuringSetter.add(skA2);
        final HookedSetHolder skipHookHolder = new HookedSetHolder();
        skipHookHolder.setChildren(skipDuringSetter);
        assertTrue(ParserUtil.getBeanInfo(HookedSetHolder.class).setPropValue(skipHookHolder, "children.note", "stale-A2", false));
        assertEquals(1, skipDuringSetter.size());
        assertSame(skB2, skipDuringSetter.iterator().next(), "Concurrently inserted skB2 must not be overwritten by skA2");
        assertEquals("fresh-B2", skipDuringSetter.iterator().next().getNote());

        // 8. ConcurrentHashMap<Child, String> subclasses:
        //    (a) Subclass overriding computeIfPresent(Child, ...): takes O(1) bucket-locked remove(Object) path —
        //        no ClassCastException, zero entrySet() scans, preserves "invoice-1", and keeps same-value replacement B!
        final TypedComputeIfPresentMap subclassChm = new TypedComputeIfPresentMap();
        final AdversarialSetChildBean subChild = new AdversarialSetChildBean(1, "init");
        subclassChm.put(subChild, "invoice-1");
        subclassChm.entrySetCalls.set(0);
        advHolder.setChildren(subclassChm.keySet("default"));
        assertTrue(advInfo.setPropValue(advHolder, "children.note", "edited-sub", false));
        assertEquals(0, subclassChm.entrySetCalls.get(), "O(1) remove fast path must not scan entrySet()");
        assertEquals("edited-sub", subChild.getNote());
        assertSame(subChild, subclassChm.keySet().iterator().next());
        assertEquals("invoice-1", subclassChm.get(subChild));

        final AdversarialSetChildBean subChildB = new AdversarialSetChildBean(1, "fresh-sub-B");
        subChild.onHashCode = () -> {
            assertTrue(subclassChm.remove(subChild, "invoice-1"));
            assertEquals(null, subclassChm.put(subChildB, "invoice-1")); // same mapped value!
        };
        assertTrue(advInfo.setPropValue(advHolder, "children.note", "stale-sub-write", false));
        assertEquals(0, subclassChm.entrySetCalls.get());
        assertEquals(1, subclassChm.size());
        assertSame(subChildB, subclassChm.keySet().iterator().next(), "Equal replacement B with same mapped value must remain");
        assertEquals("fresh-sub-B", subclassChm.keySet().iterator().next().getNote());
        assertEquals("invoice-1", subclassChm.get(subChildB));

        //    (b) No-override ConcurrentHashMap subclass: concurrent value update A -> v2 during key mutation must keep
        //        A reachable at its new hash bucket with value v2, and equal-key-same-value swap must keep B
        final PlainChmSubclass plainSub = new PlainChmSubclass();
        final AdversarialSetChildBean plainA = new AdversarialSetChildBean(1, "plain-A");
        plainSub.put(plainA, "v1");
        plainA.onHashCode = () -> assertEquals("v1", plainSub.put(plainA, "v2"));
        advHolder.setChildren(plainSub.keySet("default"));
        assertTrue(advInfo.setPropValue(advHolder, "children.count", 88, false));
        assertEquals(1, plainSub.size());
        assertEquals("v2", plainSub.get(plainA), "Mutated key A must remain reachable via map.get(A) with latest value v2");
        assertSame(plainA, plainSub.keySet().iterator().next());

        final AdversarialSetChildBean plainB = new AdversarialSetChildBean(88, "fresh-plain-B");
        plainA.onHashCode = () -> {
            assertTrue(plainSub.remove(plainA, "v2"));
            assertEquals(null, plainSub.put(plainB, "v2"));
        };
        assertTrue(advInfo.setPropValue(advHolder, "children.note", "stale-plain", false));
        assertEquals(1, plainSub.size());
        assertSame(plainB, plainSub.keySet().iterator().next());
        assertEquals("fresh-plain-B", plainSub.keySet().iterator().next().getNote());

        //    (c) Subclass overriding remove(Object) (but not computeIfPresent): takes O(1) computeIfPresent path
        //        without touching overridden remove(Object)
        final GuardedRemoveChm guardedRemoveChm = new GuardedRemoveChm();
        final AdversarialSetChildBean guardChild = new AdversarialSetChildBean(3, "g-init");
        guardedRemoveChm.put(guardChild, "invoice-g");
        guardedRemoveChm.removeCalls.set(0);
        advHolder.setChildren(guardedRemoveChm.keySet("default"));
        assertTrue(advInfo.setPropValue(advHolder, "children.count", 33, false));
        assertEquals(0, guardedRemoveChm.removeCalls.get(), "Must use inherited computeIfPresent without calling overridden remove(Object)");
        assertEquals("invoice-g", guardedRemoveChm.get(guardChild));
        assertSame(guardChild, guardedRemoveChm.keySet().iterator().next());

        // 9. Collections.newSetFromMap(new IdentityHashMap<>()) & newSetFromMap(new TreeMap<>()) must NOT invoke child.hashCode()
        final Set<AdversarialSetChildBean> identitySet = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        final AdversarialSetChildBean noHashChild = new AdversarialSetChildBean(11, "before-id");
        noHashChild.onHashCode = () -> {
            throw new AssertionError("hashCode() must not be invoked for IdentityHashMap-backed set");
        };
        identitySet.add(noHashChild);
        advHolder.setChildren(identitySet);
        assertTrue(advInfo.setPropValue(advHolder, "children.note", "after-id", false));
        assertEquals(1, identitySet.size());
        assertSame(noHashChild, identitySet.iterator().next());
        assertEquals("after-id", noHashChild.getNote());

        final Set<AdversarialSetChildBean> treeMapSet = Collections
                .newSetFromMap(new TreeMap<>(java.util.Comparator.comparingInt(AdversarialSetChildBean::getCount)));
        final AdversarialSetChildBean noHashTreeChild = new AdversarialSetChildBean(12, "before-tree");
        noHashTreeChild.onHashCode = () -> {
            throw new AssertionError("hashCode() must not be invoked for TreeMap-backed set");
        };
        treeMapSet.add(noHashTreeChild);
        advHolder.setChildren(treeMapSet);
        assertTrue(advInfo.setPropValue(advHolder, "children.note", "after-tree", false));
        assertEquals(1, treeMapSet.size());
        assertSame(noHashTreeChild, treeMapSet.iterator().next());
        assertEquals("after-tree", noHashTreeChild.getNote());

        // 10. Sorted nulls-first TreeSet: replacing leading null with 7 places 7 in sort order [2, 7], so next write updates 2
        final TreeSet<AdversarialSetChildBean> nullsFirstTree = new TreeSet<>(
                java.util.Comparator.nullsFirst(java.util.Comparator.comparingInt(AdversarialSetChildBean::getCount)));
        final AdversarialSetChildBean tree2 = new AdversarialSetChildBean(2, "init-2");
        nullsFirstTree.add(null);
        nullsFirstTree.add(tree2);
        advHolder.setChildren(nullsFirstTree);
        assertTrue(advInfo.setPropValue(advHolder, "children.count", 7, false));
        assertEquals(List.of(tree2, new AdversarialSetChildBean(7, null)), List.copyOf(nullsFirstTree));
        assertTrue(advInfo.setPropValue(advHolder, "children.note", "updated-head-2", false));
        assertEquals("updated-head-2", tree2.getNote());
        final Iterator<AdversarialSetChildBean> treeIt = nullsFirstTree.iterator();
        assertSame(tree2, treeIt.next());
        assertEquals(null, treeIt.next().getNote());
    }
}
