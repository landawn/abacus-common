package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.annotation.AccessFieldByMethod;

public class BeansTest extends BeansTestSupport {

    public static final class StaticSetterBean {
        public int id;

        public String getName() {
            return "instance";
        }

        public static void setName(final String value) {
            throw new AssertionError("Bean mapping must not invoke a static setter");
        }
    }

    @Test
    public void testPropertyDiscoveryIgnoresStaticSetter() {
        assertEquals(List.of("id"), Beans.getPropNameList(StaticSetterBean.class));
        assertNull(Beans.getPropSetter(StaticSetterBean.class, "name"));
        assertEquals(42, Beans.mapToBean(Map.of("id", 42, "name", "ignored"), true, StaticSetterBean.class).id);
    }

    @Test
    public void testRecordClassificationExcludesAbstractRecordBase() {
        record Point(int x) {
        }

        assertTrue(Beans.isRecordClass(Point.class));
        assertFalse(Beans.isRecordClass(java.lang.Record.class));
        assertFalse(Beans.isBeanClass(java.lang.Record.class));
    }

    @Test
    public void testBeanOperationsRejectThrowableTargets() {
        final ExceptionWithProperties exception = new ExceptionWithProperties();
        exception.setCode("unchanged");

        assertThrows(IllegalArgumentException.class, () -> Beans.beanToMap(exception));
        assertThrows(IllegalArgumentException.class, () -> Beans.mapToBean(Map.of("code", "new"), ExceptionWithProperties.class));
        assertThrows(IllegalArgumentException.class, () -> Beans.mapToBean(Map.of("code", "new"), false, ExceptionWithProperties.class));
        assertThrows(IllegalArgumentException.class, () -> Beans.mapToBean(Map.of("code", "new"), List.of("code"), ExceptionWithProperties.class));
        assertThrows(IllegalArgumentException.class, () -> Beans.newRandomBean(ExceptionWithProperties.class));
        assertThrows(IllegalArgumentException.class, () -> Beans.newRandomBeanList(ExceptionWithProperties.class, 0));
        assertThrows(IllegalArgumentException.class, () -> Beans.randomize(exception));
        assertThrows(IllegalArgumentException.class, () -> Beans.clearAllProps(exception));
        assertThrows(IllegalArgumentException.class, () -> Beans.clearProps(exception, "code"));
        assertThrows(IllegalArgumentException.class, () -> Beans.mergeInto(exception, new ExceptionWithProperties()));
        assertEquals("unchanged", exception.getCode());
    }

    @Test
    public void testHugeMissingSelectionRejectedBeforeAllocation() {
        final SimpleBean bean = new SimpleBean("John", 25);
        final List<String> names = Collections.nCopies(Integer.MAX_VALUE, "missing");
        assertThrows(IllegalArgumentException.class, () -> Beans.beanToMap(bean, names));
        assertThrows(IllegalArgumentException.class, () -> Beans.deepBeanToMap(bean, names));
        assertThrows(IllegalArgumentException.class, () -> Beans.beanToFlatMap(bean, names));
        assertThrows(IllegalArgumentException.class, () -> Beans.mergeInto(bean, bean, names));
        assertThrows(IllegalArgumentException.class, () -> Beans.clearProps(bean, names));
        assertThrows(IllegalArgumentException.class, () -> Beans.randomize(bean, names));
    }

    public static final class ClearBranch {
        public SimpleBean child = new SimpleBean("original", 23);
    }

    public record ClearRecord(ClearBranch branch) {
    }

    public static final class ClearRoot {
        public String title = "keep";
        public ClearRecord outer = new ClearRecord(new ClearBranch());
    }

    @Test
    public void testClearPropsUsesTheFirstClearedAncestorEvenAfterClearingItsDescendant() {
        final ClearRoot root = new ClearRoot();
        final ClearRecord outer = root.outer;
        final SimpleBean child = outer.branch().child;

        for (final String leaf : List.of("name", "missing")) {
            // Clearing the record makes the original mutable branch unreachable.
            assertThrows(UnsupportedOperationException.class,
                    () -> Beans.clearProps(root, "title", "outer.branch.child", "OUTER", "outer.branch.child." + leaf));
            assertEquals("keep", root.title);
            assertSame(outer, root.outer);
            assertSame(child, outer.branch().child);
            assertEquals("original", child.getName());
        }
    }

    public static final class ClearOuter {
        public String title = "keep";
        @com.landawn.abacus.annotation.JsonXmlField(aliases = "qualified.alias.for.parent")
        public ThreeLevelMutableOuter parent = new ThreeLevelMutableOuter();
    }

    @Test
    public void testClearPropsChecksEarlierShallowAliasesBeforeReadingADeeperPath() {
        final ClearOuter bean = new ClearOuter();
        final ThreeLevelMutableOuter parent = bean.parent;
        final SimpleBean leaf = new SimpleBean("keep", 23);
        final MiddleLeafRecord middle = new MiddleLeafRecord(leaf);
        parent.setMid(middle);

        for (final String key : List.of("parent.mid.leaf.name", "parent.mid.leaf.missing")) {
            // A two-part name needs no read while it is being validated, but it can still clear
            // an ancestor needed by a deeper path encountered later.
            assertThrows(UnsupportedOperationException.class, () -> Beans.clearProps(bean, "title", "PARENT.MID", key));
            // This spelling contains three dots but resolves to a single direct property.
            assertThrows(UnsupportedOperationException.class, () -> Beans.clearProps(bean, "qualified.alias.for.parent", key));
            assertThrows(UnsupportedOperationException.class, () -> Beans.clearProps(bean, "parent.mid.leaf.age", "parent.mid.leaf.name", "PARENT.MID", key));
            assertThrows(UnsupportedOperationException.class, () -> Beans.clearProps(bean, "title", "parent", "PARENT.MID", key));
            assertThrows(UnsupportedOperationException.class, () -> Beans.clearProps(bean, "title", "PARENT.MID", "parent", key));
            assertEquals("keep", bean.title);
            assertSame(parent, bean.parent);
            assertSame(middle, parent.getMid());
            assertEquals("keep", leaf.getName());
            assertEquals(23, leaf.getAge());
        }

        Beans.clearProps(bean, "parent.mid.leaf.name", "parent.mid.leaf.age");
        assertNull(leaf.getName());
        assertEquals(0, leaf.getAge());
    }

    public static final class ClearGroups {
        private final List<ClearRecord> backing = new ArrayList<>();
        @AccessFieldByMethod
        private List<ClearRecord> byMethod = new ArrayList<>();
        public List<ClearRecord> writable = new ArrayList<>();

        public List<ClearRecord> getItems() {
            return backing;
        }

        public List<ClearRecord> getByMethod() {
            return byMethod;
        }

        public List<ClearRecord> getWritable() {
            return writable;
        }
    }

    public static final class GroupHolder {
        public ClearGroups groups = new ClearGroups();
    }

    @Test
    public void testClearingGetterBoundCollectionsKeepsTheirNestedValuesReachable() {
        Beans.registerXmlBindingClass(ClearGroups.class);
        final GroupHolder owner = new GroupHolder();
        final ClearGroups groups = owner.groups;
        final ClearBranch branch = new ClearBranch();
        final ClearRecord record = new ClearRecord(branch);
        groups.getItems().add(record);
        groups.getByMethod().add(record);
        groups.getWritable().add(record);

        Beans.clearProps(groups, "items", "items.branch.child.name");
        assertSame(record, groups.getItems().getFirst());
        assertNull(branch.child.getName());

        Beans.clearProps(owner, "groups.byMethod", "groups.byMethod.branch.child.age");
        assertSame(record, groups.getByMethod().getFirst());
        assertEquals(0, branch.child.getAge());

        // A direct field write would replace the list and require constructing the record.
        assertThrows(UnsupportedOperationException.class, () -> Beans.clearProps(groups, "writable", "writable.branch.child.age"));
        assertSame(record, groups.getWritable().getFirst());
    }

    @com.landawn.abacus.annotation.Entity
    public static final class RepeatedSetter {
        @AccessFieldByMethod
        private String name;

        public String getName() {
            return name;
        }

        public void setName(final String value) {
            throw new IllegalStateException("first write");
        }

        public String getDisplay() {
            return name;
        }
    }

    @Test
    public void testCompactPropertyNamesDoNotRequireExpandingAListBeforeTheFirstWrite() {
        final List<String> names = Collections.nCopies(Integer.MAX_VALUE, "name");
        final RepeatedSetter bean = new RepeatedSetter();
        assertTrue(Beans.newRandomBeanList(RepeatedSetter.class, names, 0).isEmpty());
        assertTrue(Beans.newRandomBeanList(RepeatedSetter.class, ImmutableList.wrap(names).reversed(), 0).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> Beans.newRandomBeanList(RepeatedSetter.class, names, -1));
        assertTrue(Beans.mapsToBeans(null, names, RepeatedSetter.class).isEmpty());
        assertEquals(Arrays.asList(null, null), Beans.mapsToBeans(Arrays.asList(null, null), names, RepeatedSetter.class));

        assertEquals("first write", assertThrows(IllegalStateException.class, () -> Beans.clearProps(bean, names)).getMessage());
        assertEquals("first write", assertThrows(IllegalStateException.class, () -> Beans.randomize(bean, names)).getMessage());
        assertEquals("first write", assertThrows(IllegalStateException.class, () -> Beans.newRandomBean(RepeatedSetter.class, names)).getMessage());
        assertEquals("first write",
                assertThrows(IllegalStateException.class, () -> Beans.mapsToBeans(List.of(Map.of("name", "changed")), names, RepeatedSetter.class))
                        .getMessage());
    }

    @Test
    public void testCompactSelectionsValidateNamesBeyondIntegerMaxBeforeWriting() {
        final RepeatedSetter bean = new RepeatedSetter();
        assertTrue(Beans.getPropNameList(RepeatedSetter.class).contains("display"));

        for (final String invalid : List.of("missing", "display")) {
            final Multiset<String> names = new Multiset<>(java.util.LinkedHashMap.class);
            names.add("name", Integer.MAX_VALUE);
            names.add(invalid);

            assertThrows(IllegalArgumentException.class, () -> Beans.clearProps(bean, names));
            assertThrows(IllegalArgumentException.class, () -> Beans.randomize(bean, names));
            assertThrows(IllegalArgumentException.class, () -> Beans.newRandomBean(RepeatedSetter.class, names));
            assertThrows(IllegalArgumentException.class, () -> Beans.newRandomBeanList(RepeatedSetter.class, names, 0));
            assertThrows(IllegalArgumentException.class, () -> Beans.mapsToBeans(List.of(), names, RepeatedSetter.class));
        }
    }

    public static final class WriteRecorder {
        @AccessFieldByMethod
        private String name;
        private final List<String> written = new ArrayList<>();
        private Collection<String> selection;

        public String getName() {
            return name;
        }

        public void setName(final String value) {
            name = value;
            written.add(value);

            if (selection != null) {
                selection.clear();
            }
        }
    }

    @Test
    public void testCompactSelectionsPreserveAliasesAndSnapshotEveryAssignment() {
        final Multiset<String> names = new Multiset<>(java.util.LinkedHashMap.class);
        names.add("NAME", 20);
        names.add("name", 6);

        final AtomicInteger checks = new AtomicInteger();
        final Map<String, Object> source = new java.util.LinkedHashMap<>() {
            @Override
            public boolean containsKey(final Object key) {
                checks.incrementAndGet();
                names.clear();
                return super.containsKey(key);
            }
        };
        source.put("NAME", "upper");
        source.put("name", "lower");
        final List<WriteRecorder> rows = Beans.mapsToBeans(Collections.nCopies(2, source), names, WriteRecorder.class);
        assertEquals(52, checks.get());
        assertTrue(names.isEmpty());
        for (final WriteRecorder row : rows) {
            assertEquals(26, row.written.size());
            assertEquals(Collections.nCopies(20, "upper"), row.written.subList(0, 20));
            assertEquals(Collections.nCopies(6, "lower"), row.written.subList(20, 26));
        }

        names.add("NAME", 20);
        names.add("name", 6);
        for (final WriteRecorder row : Beans.newRandomBeanList(WriteRecorder.class, names, 2)) {
            assertEquals(26, row.written.size());
            assertTrue(row.written.stream().allMatch(value -> value != null && value.length() == 16));
        }

        final WriteRecorder target = new WriteRecorder();
        target.selection = names;
        Beans.clearProps(target, names);
        assertTrue(names.isEmpty());
        assertEquals(Collections.nCopies(26, null), target.written);
    }

    public static final class ChangingIntermediate {
        public String title = "keep";
        @AccessFieldByMethod
        private ClearBranch branch = new ClearBranch();
        private int reads;

        public ClearBranch getBranch() {
            if (++reads == 2) {
                throw new IllegalStateException("second read");
            }

            return branch;
        }

        public void setBranch(final ClearBranch value) {
            branch = value;
        }
    }

    @Test
    public void testCompactSelectionsStillCheckAnEffectfulIntermediateForEachOccurrence() {
        final ChangingIntermediate target = new ChangingIntermediate();
        final Multiset<String> names = new Multiset<>(java.util.LinkedHashMap.class);
        names.add("title");
        names.add("branch.child.name", 24);

        assertEquals("second read", assertThrows(IllegalStateException.class, () -> Beans.clearProps(target, names)).getMessage());
        assertEquals("keep", target.title);
        assertEquals(2, target.reads);
    }

    @Test
    public void testBuilderGuardsReentrantCallbacksAndReleasesBeanAfterFailure() {
        final SimpleBean bean = new SimpleBean("John", 25);
        assertThrows(IllegalArgumentException.class, () -> Beans.mapBuilder(bean).deep().filter((name, value) -> {
            Beans.deepBeanToMap(bean);
            return true;
        }).toMap());
        assertThrows(IllegalArgumentException.class, () -> Beans.mapBuilder(bean).flat().toMap(size -> Beans.beanToFlatMap(bean)));
        assertEquals("John", Beans.mapBuilder(bean).deep().toMap().get("name"));
    }

    public static final class ClearingBean {
        private final List<String> selection = new ArrayList<>(List.of("name", "age"));
        public int age = 22;

        // Direct field access would bypass the setter that mutates the caller's selection.
        @AccessFieldByMethod
        private String name = "John";

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
            selection.clear();
        }
    }

    @Test
    public void testClearPropsAppliesValidatedNamesWhenSetterChangesSelection() {
        final ClearingBean bean = new ClearingBean();
        Beans.clearProps(bean, bean.selection);
        assertNull(bean.getName());
        assertEquals(0, bean.age);
        assertTrue(bean.selection.isEmpty());
    }

    @Test
    public void testClearAllProps() {
        SimpleBean bean = new SimpleBean("John", 25);
        bean.setActive(true);
        Beans.clearAllProps(bean);
        assertNull(bean.getName());
        assertEquals(0, bean.getAge());
        assertNull(bean.getActive());

        assertDoesNotThrow(() -> Beans.clearAllProps(null));
    }

    @Test
    public void testClearProps() {
        SimpleBean bean = new SimpleBean("John", 25);
        bean.setActive(true);

        Beans.clearProps(bean, "name", "age");
        assertNull(bean.getName());
        assertEquals(0, bean.getAge());
        assertEquals(true, bean.getActive());

        bean = new SimpleBean("Jane", 30);
        bean.setActive(true);
        Beans.clearProps(bean, Arrays.asList("name"));
        assertNull(bean.getName());
        assertEquals(30, bean.getAge());
        assertEquals(true, bean.getActive());

        Beans.clearProps(bean, "age", "active");
        assertEquals(0, bean.getAge());
        assertNull(bean.getActive());
    }

    @Test
    public void testClearProps_EmptyOrNull() {
        SimpleBean bean = new SimpleBean("Bob", 35);
        Beans.clearProps(bean, new String[0]);
        assertEquals("Bob", bean.getName());

        Beans.clearProps(bean, Collections.emptyList());
        assertEquals("Bob", bean.getName());
        assertEquals(35, bean.getAge());

        assertDoesNotThrow(() -> Beans.clearProps(null, "name"));
        assertDoesNotThrow(() -> Beans.clearProps(null, Arrays.asList("name")));
    }

    @Test
    public void testComputedGetterDiscoveryForEntityAndRecord() {
        assertEquals(List.of("id"), Beans.getPropNameList(OrdinaryComputedGetter.class));
        assertTrue(Beans.getPropNameList(EntityComputedGetter.class).contains("computed"));
        assertEquals(List.of("id", "computed"), Beans.getPropNameList(RecordComputedGetter.class));
        assertEquals("derived", Beans.getPropValue(new EntityComputedGetter(), "computed"));
        assertEquals("derived", Beans.getPropValue(new RecordComputedGetter(7), "computed"));
        OrdinaryComputedGetter ordinary = new OrdinaryComputedGetter();
        ordinary.setId(7);
        assertEquals(7, Beans.<Integer> getPropValue(ordinary, "id"));
        assertFalse(Beans.getPropValueIfPresent(ordinary, "computed").isPresent());
    }

    // G020-03: the per-call cycle guard starts with a small table; pins deep nesting (past the initial capacity),
    // shared non-cyclic references, cycle detection, and that the guard is reset after a failure.
    @SuppressWarnings("unchecked")
    @Test
    public void testDeepBeanToMapAndFlatMap_cycleGuardDepthAndReset() {
        final int depth = 12;
        final G020Node root = new G020Node();
        root.setName("n0");
        G020Node current = root;

        for (int i = 1; i < depth; i++) {
            final G020Node next = new G020Node();
            next.setName("n" + i);
            current.setChild(next);
            current = next;
        }

        Map<String, Object> deep = Beans.deepBeanToMap(root);
        final StringBuilder flatKey = new StringBuilder();

        for (int i = 0; i < depth; i++) {
            assertEquals("n" + i, deep.get("name"));

            if (i < depth - 1) {
                deep = (Map<String, Object>) deep.get("child");
                flatKey.append("child.");
            }
        }

        final Map<String, Object> flat = Beans.beanToFlatMap(root);
        assertEquals("n" + (depth - 1), flat.get(flatKey + "name"));
        assertEquals(depth, flat.size());

        // the same instance twice, but not on one path: not a cycle
        final G020Node shared = new G020Node();
        shared.setName("shared");
        final G020Node diamond = new G020Node();
        diamond.setName("top");
        diamond.setChild(shared);
        diamond.setSibling(shared);

        final Map<String, Object> diamondMap = Beans.deepBeanToMap(diamond);
        assertEquals("shared", ((Map<String, Object>) diamondMap.get("child")).get("name"));
        assertEquals("shared", ((Map<String, Object>) diamondMap.get("sibling")).get("name"));
        assertEquals("shared", Beans.beanToFlatMap(diamond).get("sibling.name"));

        // a real cycle, deep in the graph
        current.setChild(root);
        assertThrows(IllegalArgumentException.class, () -> Beans.deepBeanToMap(root));
        assertThrows(IllegalArgumentException.class, () -> Beans.beanToFlatMap(root));

        // the guard was cleared by the failed calls: an acyclic graph converts again on this thread
        current.setChild(null);
        assertEquals("n0", Beans.deepBeanToMap(root).get("name"));
        assertEquals(depth, Beans.beanToFlatMap(root).size());
    }

    @Test
    public void testIsBeanClass() {
        assertTrue(Beans.isBeanClass(SimpleBean.class));
        assertTrue(Beans.isBeanClass(EntityBean.class));
        assertTrue(Beans.isBeanClass(RecordBean.class));
        assertFalse(Beans.isBeanClass(String.class));
        assertFalse(Beans.isBeanClass(Integer.class));
        assertFalse(Beans.isBeanClass(Map.Entry.class));
        assertFalse(Beans.isBeanClass(null));
    }

    @Test
    public void testIsBeanClass_NonBeanTypes() {
        assertFalse(Beans.isBeanClass(int.class));
        assertFalse(Beans.isBeanClass(void.class));
        assertFalse(Beans.isBeanClass(int[].class));
        assertFalse(Beans.isBeanClass(Object.class));
        assertFalse(Beans.isBeanClass(java.util.Date.class));
        assertFalse(Beans.isBeanClass(HashMap.class));
        assertFalse(Beans.isBeanClass(java.util.ArrayList.class));
    }

    @Test
    public void testIsRecordClass() {
        assertTrue(Beans.isRecordClass(RecordBean.class));
        assertFalse(Beans.isRecordClass(SimpleBean.class));
        assertFalse(Beans.isRecordClass(EntityBean.class));
        assertFalse(Beans.isRecordClass(String.class));
        assertFalse(Beans.isRecordClass(int.class));
        assertFalse(Beans.isRecordClass(null));
    }

    // G020-02: isRecordClass's mapping function no longer captures its argument; pins the answers and their caching.
    @Test
    public void testIsRecordClass_nonCapturingMapping() {
        for (int i = 0; i < 3; i++) {
            assertTrue(Beans.isRecordClass(RecordBean.class));
            assertFalse(Beans.isRecordClass(SimpleBean.class));
            assertFalse(Beans.isRecordClass(G020SetterShapes.class));
            assertFalse(Beans.isRecordClass(Object.class));
            assertFalse(Beans.isRecordClass(null));
        }
    }

    @Test
    public void testMapToBeanNestedPathUsesPreviouslyAssignedRecordValue() {
        final Map<String, Object> values = new java.util.LinkedHashMap<>();
        values.put("address", new NestedAddress());
        values.put("address.city.name", "Paris");
        assertEquals("Paris", Beans.mapToBean(values, false, NestedAddressRecord.class).address().getCity().getName());
    }

    @Test
    public void testMergeIntoDistinctBeansAppliesValuesInPropertyOrder() {
        final Address source = new Address();
        source.setStreet("source street");
        source.setCity("source city");
        source.setZipCode("12345");
        final Address target = new Address();
        final java.util.concurrent.atomic.AtomicInteger resolved = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger applied = new java.util.concurrent.atomic.AtomicInteger();

        // Distinct beans keep the original read/apply order; only self-merges need the source snapshot.
        Beans.mergeInto(source, target, (Collection<String>) null, name -> {
            assertEquals(resolved.getAndIncrement(), applied.get());
            return switch (name) {
                case "street" -> "city";
                case "city" -> "street";
                default -> name;
            };
        }, (sourceValue, targetValue) -> {
            applied.incrementAndGet();
            return sourceValue;
        });

        assertEquals(3, applied.get());
        assertEquals("source city", target.getStreet());
        assertEquals("source street", target.getCity());
        assertEquals("12345", target.getZipCode());
        assertEquals("source street", source.getStreet());
        assertEquals("source city", source.getCity());
    }

    @Test
    public void testMergeIntoSnapshotsSourceBeforeRenamingOnSameBean() {
        for (int variant = 0; variant < 2; variant++) {
            final Address bean = new Address();
            bean.setStreet("original street");
            bean.setCity("original city");
            bean.setZipCode("12345");
            final java.util.function.Function<String, String> swapNames = name -> switch (name) {
                case "street" -> "city";
                case "city" -> "street";
                default -> name;
            };

            final Address result = variant == 0 ? Beans.mergeInto(bean, bean, swapNames, Fn.selectFirst())
                    : Beans.mergeInto(bean, bean, (Collection<String>) null, swapNames, Fn.selectFirst());

            org.junit.jupiter.api.Assertions.assertSame(bean, result);
            assertEquals("original city", bean.getStreet());
            assertEquals("original street", bean.getCity());
            assertEquals("12345", bean.getZipCode());
        }
    }

    @Test
    public void testNewBean() {
        SimpleBean bean = Beans.newBean(SimpleBean.class);
        assertNotNull(bean);
        assertNull(bean.getName());
        assertEquals(0, bean.getAge());

        NestedBean nested = Beans.newBean(NestedBean.class);
        assertNotNull(nested);
        assertNull(nested.getId());

        EntityBean entity = Beans.newBean(EntityBean.class);
        assertNotNull(entity);
        assertNull(entity.getId());
        assertNull(entity.getValue());
    }

    // newRandomBean

    @Test
    public void testNewRandomBean() {
        SimpleBean filled = Beans.newRandomBean(SimpleBean.class);
        assertNotNull(filled);
        assertNotNull(filled.getName());
        assertTrue(filled.getAge() != 0);

        filled = Beans.newRandomBean(SimpleBean.class, Arrays.asList("name"));
        assertNotNull(filled.getName());
        assertEquals(0, filled.getAge());
        assertNull(filled.getActive());

        filled = Beans.newRandomBean(SimpleBean.class, Arrays.asList("age"));
        assertTrue(filled.getAge() != 0);
        assertNull(filled.getName());
    }

    // G020-01: an enum property whose enum declares a getter/setter pair (so isBeanClass accepts it) aborted the
    // random fill with UnsupportedOperationException after earlier properties were written; documented: default value
    @Test
    public void testNewRandomBean_enumWithAccessorsGetsDefault() {
        final G020EnumHolder bean = Beans.newRandomBean(G020EnumHolder.class);

        assertNotNull(bean.getName());
        assertNull(bean.getColor());

        final G020EnumHolder existing = new G020EnumHolder();
        existing.setColor(G020MutableEnum.GREEN);
        Beans.randomize(existing);

        assertNotNull(existing.getName());
        assertNull(existing.getColor());
    }

    // a Number type that can be created from a String but only in a narrow range (MutableByte, MutableShort, a byte-sized
    // user Number) gets a random value - it neither aborts the fill nor is left null - on every run
    @Test
    public void testNewRandomBean_narrowNumberTypesGetRandomValue() {
        for (int i = 0; i < 50; i++) {
            final G120NarrowNumbers bean = Beans.newRandomBean(G120NarrowNumbers.class);

            assertNotNull(bean.getMutableByte());
            assertNotNull(bean.getMutableShort());
            assertNotNull(bean.getByteSized());
            assertNotNull(bean.getBigInteger());
        }
    }

    // G020-01: a nested bean property whose type cannot be instantiated gets its default (like an abstract bean type) instead of
    // aborting newRandomBean/randomize with UnsupportedOperationException after the earlier properties were written.
    @Test
    public void testNewRandomBean_nestedUninstantiableBeanTypeGetsDefault() {
        assertTrue(Beans.isBeanClass(G020UnbuildableMoney.class));

        final G020MoneyHolder created = Beans.newRandomBean(G020MoneyHolder.class);
        assertNotNull(created.getName());
        assertNull(created.getMoney());
        assertNotNull(created.getTail());

        final List<G020MoneyHolder> list = Beans.newRandomBeanList(G020MoneyHolder.class, 2);
        assertEquals(2, list.size());
        assertNull(list.get(1).getMoney());
        assertNotNull(list.get(1).getTail());

        final G020MoneyHolder holder = new G020MoneyHolder();
        holder.setTail("origTail");
        holder.setMoney(new G020UnbuildableMoney(5, "USD"));
        Beans.randomize(holder);
        assertNotNull(holder.getName());
        assertNull(holder.getMoney());
        assertFalse("origTail".equals(holder.getTail()));

        // the class itself still cannot be created: the documented top-level UnsupportedOperationException is unchanged
        assertThrows(UnsupportedOperationException.class, () -> Beans.newRandomBean(G020UnbuildableMoney.class));
    }

    // G120 verify of G020-01: next to an uninstantiable nested type (left null), instantiable nested types - a record, a mutable
    // bean with its own nested bean, and a builder-based bean - are still created and filled in the same pass.
    @Test
    public void testNewRandomBean_nestedUninstantiableNextToInstantiableNestedTypes() {
        final G120VMixedHolder holder = Beans.newRandomBean(G120VMixedHolder.class);

        assertNull(holder.getMoney());
        assertNotNull(holder.getAddressRecord());
        assertNotNull(holder.getAddressRecord().name());
        assertNotNull(holder.getAddressRecord().address().getCity().getName());
        assertNotNull(holder.getAddress().getCity().getName());
        assertNotNull(holder.getBuiltCity());
        assertNotNull(holder.getBuiltCity().getName());
    }

    // G020-01: a concrete Number without a String factory (LongAdder, a user-defined Number) is an unsupported type and
    // must get its default value, not abort the whole random fill with UnsupportedOperationException.
    @Test
    public void testNewRandomBean_numberWithoutStringFactoryGetsDefault() {
        final G020BugUnsupportedTypes bean = Beans.newRandomBean(G020BugUnsupportedTypes.class);

        assertNotNull(bean.getName());
        assertNotNull(bean.getAmount());
        assertNull(bean.getAdder());
        assertNull(bean.getBugNumber());

        final G020BugUnsupportedTypes existing = new G020BugUnsupportedTypes();
        existing.setAdder(new java.util.concurrent.atomic.LongAdder());
        Beans.randomize(existing);
        assertNotNull(existing.getName());
        assertNotNull(existing.getAmount());
        assertNull(existing.getAdder());

        final G020BugUnsupportedTypes onlyNumber = new G020BugUnsupportedTypes();
        Beans.randomize(onlyNumber, Arrays.asList("bugNumber", "name"));
        assertNull(onlyNumber.getBugNumber());
        assertNotNull(onlyNumber.getName());

        assertEquals(2, Beans.newRandomBeanList(G020BugUnsupportedTypes.class, 2).size());
    }

    @Test
    public void testNewRandomBeanRequiresUsableConstructor() {
        assertTrue(Beans.isBeanClass(NoUsableConstructorBean.class));
        assertThrows(UnsupportedOperationException.class, () -> Beans.newRandomBean(NoUsableConstructorBean.class));
        assertThrows(UnsupportedOperationException.class, () -> Beans.newRandomBean(NoUsableConstructorBean.class, List.of("code")));
        assertThrows(UnsupportedOperationException.class, () -> Beans.newRandomBeanList(NoUsableConstructorBean.class, 1));
        assertThrows(UnsupportedOperationException.class, () -> Beans.newRandomBeanList(NoUsableConstructorBean.class, List.of("code"), 1));
        assertTrue(Beans.newRandomBeanList(NoUsableConstructorBean.class, List.of("code"), 0).isEmpty());
    }

    @Test
    public void testNewRandomBeanList() {
        List<SimpleBean> list = Beans.newRandomBeanList(SimpleBean.class, 5);
        assertEquals(5, list.size());
        for (SimpleBean bean : list) {
            assertNotNull(bean);
            assertNotNull(bean.getName());
        }

        list = Beans.newRandomBeanList(SimpleBean.class, Arrays.asList("name", "age"), 3);
        assertEquals(3, list.size());
        for (SimpleBean bean : list) {
            assertNotNull(bean.getName());
            assertTrue(bean.getAge() != 0);
            assertNull(bean.getActive());
        }

        list = Beans.newRandomBeanList(SimpleBean.class, Arrays.asList("name"), 3);
        assertEquals(3, list.size());
        for (SimpleBean bean : list) {
            assertNotNull(bean.getName());
            assertEquals(0, bean.getAge());
        }

        assertTrue(Beans.newRandomBeanList(SimpleBean.class, 0).isEmpty());
        assertTrue(Beans.newRandomBeanList(SimpleBean.class, Arrays.asList("name"), 0).isEmpty());
    }

    @Test
    public void testNormalizePropName() {
        assertEquals("userName", Beans.normalizePropName("user_name"));
        assertEquals("firstName", Beans.normalizePropName("first_name"));
        assertEquals("addressLine1", Beans.normalizePropName("address_line_1"));
        assertEquals("myPropertyName", Beans.normalizePropName("my_property_name"));
        assertEquals("userIdValue", Beans.normalizePropName("user_id_value"));
        assertEquals("id", Beans.normalizePropName("id"));
        assertEquals("simple", Beans.normalizePropName("simple"));
        assertEquals("alreadyCamel", Beans.normalizePropName("alreadyCamel"));
    }

    @Test
    public void testNormalizePropName_ClassKeyword() {
        assertEquals("clazz", Beans.normalizePropName("class"));
        assertEquals("clazz", Beans.normalizePropName("CLASS"));
        assertEquals("id", Beans.normalizePropName("ID"));
        assertEquals("url", Beans.normalizePropName("URL"));
    }

    @Test
    public void testPropNameAccessorsRejectNullPropNameEvenWhenIgnoringUnmatched() {
        final BeansTestSupport.Address bean = new BeansTestSupport.Address();

        assertThrows(IllegalArgumentException.class, () -> Beans.getPropValue(bean, (String) null));
        assertThrows(IllegalArgumentException.class, () -> Beans.getPropValue(bean, (String) null, true));
        assertThrows(IllegalArgumentException.class, () -> Beans.getPropValueIfPresent(bean, null));
        assertThrows(IllegalArgumentException.class, () -> Beans.setPropValue(bean, (String) null, "v"));
        assertThrows(IllegalArgumentException.class, () -> Beans.setPropValue(bean, (String) null, "v", true));

        // An unmatched but non-null name is still tolerated when unmatched properties are ignored.
        assertNull(Beans.getPropValue(bean, "noSuchProperty", true));
        assertFalse(Beans.getPropValueIfPresent(bean, "noSuchProperty").isPresent());
        assertFalse(Beans.setPropValue(bean, "noSuchProperty", "v", true));
    }

    // randomize

    @Test
    public void testRandomize() {
        SimpleBean bean = new SimpleBean();
        Beans.randomize(bean);
        assertNotNull(bean.getName());
        assertTrue(bean.getAge() != 0);
        assertNotNull(bean.getActive());

        bean = new SimpleBean();
        Beans.randomize(bean, Arrays.asList("name", "age"));
        assertNotNull(bean.getName());
        assertTrue(bean.getAge() != 0);
        assertNull(bean.getActive());

        bean = new SimpleBean();
        Beans.randomize(bean, Arrays.asList("name"));
        assertNotNull(bean.getName());
        assertEquals(0, bean.getAge());
    }

    /**
     * Pins the shape {@code randomize(Object)} documents for an e-mail-named property: the local part is the
     * first 12 characters of a canonical (hyphenated) UUID, so it is 8 hex digits, a hyphen and 3 hex digits -
     * never 12 hex characters.
     */
    @Test
    public void testRandomize_EmailPropertyLocalPartIsAUuidPrefix() {
        for (int i = 0; i < 5; i++) {
            final RandomizeEmailBean bean = new RandomizeEmailBean();
            Beans.randomize(bean);

            final String email = bean.getEmail();
            assertTrue(email.endsWith("@email.com"), email);

            final String local = email.substring(0, email.indexOf('@'));
            assertEquals(12, local.length(), local);
            assertEquals('-', local.charAt(8), local);
            assertTrue(local.matches("[0-9a-f]{8}-[0-9a-f]{3}"), local);
        }
    }

    // G020-01: an enum that isBeanClass accepts through a public mutable field, next to a plain enum; both get the default value.
    @Test
    public void testRandomize_enumWithPublicFieldAndPlainEnumGetDefault() {
        assertTrue(Beans.isBeanClass(G116FieldEnum.class));

        final G116EnumHolder bean = new G116EnumHolder();
        bean.setFieldEnum(G116FieldEnum.TWO);
        bean.setPlainEnum(G116PlainEnum.TWO);
        Beans.randomize(bean);

        assertNotNull(bean.getName());
        assertNull(bean.getFieldEnum());
        assertNull(bean.getPlainEnum());
    }

    @Test
    public void testRandomize_NullInput() {
        SimpleBean bean = new SimpleBean();
        assertThrows(IllegalArgumentException.class, () -> Beans.randomize((Object) null));
        assertThrows(IllegalArgumentException.class, () -> Beans.randomize(bean, (Collection<String>) null));
        assertThrows(IllegalArgumentException.class, () -> Beans.newRandomBean(SimpleBean.class, (Collection<String>) null));
        assertThrows(IllegalArgumentException.class, () -> Beans.newRandomBeanList(SimpleBean.class, (Collection<String>) null, 2));
        assertThrows(IllegalArgumentException.class, () -> Beans.newRandomBean((Class<?>) null));
    }

    @Test
    public void testRefreshBeanPropInfo() {
        Beans.refreshBeanPropInfo(SimpleBean.class);
        Beans.refreshBeanPropInfo(NestedBean.class);
        Beans.refreshBeanPropInfo(EntityBean.class);

        assertNotNull(Beans.getBeanInfo(SimpleBean.class));
        assertFalse(Beans.getBeanInfo(SimpleBean.class).propInfoList.isEmpty());
        assertNotNull(Beans.getBeanInfo(EntityBean.class));
    }

    // Nested property writes traverse the first collection element and create missing intermediate beans.
    @SuppressWarnings("deprecation")
    @Test
    public void testSetPropValueAndClearProps_pathsThroughCollections() {
        final AddressListHolder person = new AddressListHolder();
        person.setAddresses(new java.util.ArrayList<>(List.of(new NestedAddress())));
        Beans.setPropValue(person, "addresses.city.name", "Paris");
        assertEquals("Paris", person.getAddresses().get(0).getCity().getName());
        Beans.clearProps(person, "addresses.city.name");
        assertNull(person.getAddresses().get(0).getCity().getName());

        final AddressListHolder empty = new AddressListHolder();
        empty.setAddresses(new java.util.ArrayList<>());
        Beans.setPropValue(empty, "addresses.city.name", "Rome");
        assertEquals("Rome", empty.getAddresses().get(0).getCity().getName());
    }

    // G020-01: setPropValue(Object, Method, Object) no longer clones the parameter-type array; pins every branch that read it.
    @Test
    public void testSetPropValueByMethod_parameterCountBranches() throws Exception {
        final G020SetterShapes bean = new G020SetterShapes();
        final java.lang.reflect.Method setName = G020SetterShapes.class.getMethod("setName", String.class);
        final java.lang.reflect.Method setCount = G020SetterShapes.class.getMethod("setCount", int.class);
        final java.lang.reflect.Method reset = G020SetterShapes.class.getMethod("reset");
        final java.lang.reflect.Method setBoth = G020SetterShapes.class.getMethod("setBoth", String.class, int.class);

        // non-null value, direct invoke
        assertEquals("a", Beans.setPropValue(bean, setName, "a"));
        assertEquals("a", bean.name);
        assertEquals(5, Beans.setPropValue(bean, setCount, 5));
        assertEquals(5, bean.count);

        // null value: the parameter type's default is applied
        assertNull(Beans.setPropValue(bean, setName, null));
        assertNull(bean.name);
        assertEquals(0, Beans.setPropValue(bean, setCount, null));
        assertEquals(0, bean.count);

        // non-null value of the wrong type on a one-parameter setter: converted and retried
        assertEquals(7, Beans.setPropValue(bean, setCount, "7"));
        assertEquals(7, bean.count);

        // null value on a zero-parameter method: no default is applied, the reflective call rejects the argument
        assertThrows(IllegalArgumentException.class, () -> Beans.setPropValue(bean, reset, null));
        assertEquals(7, bean.count);

        // non-null value on a method that does not take exactly one parameter: no conversion retry, the failure propagates
        assertThrows(IllegalArgumentException.class, () -> Beans.setPropValue(bean, reset, "x"));
        assertThrows(IllegalArgumentException.class, () -> Beans.setPropValue(bean, setBoth, "x"));
        assertNull(bean.name);
    }

    @Test
    public void testStream() {
        List<Map.Entry<String, Object>> entries = Beans.stream(simpleBean).toList();
        Map<String, Object> asMap = new HashMap<>();
        for (Map.Entry<String, Object> entry : entries) {
            asMap.put(entry.getKey(), entry.getValue());
        }
        assertEquals("John", asMap.get("name"));
        assertEquals(25, asMap.get("age"));
        assertEquals(true, asMap.get("active"));

        List<Map.Entry<String, Object>> stringProps = Beans.stream(simpleBean, (name, value) -> value instanceof String).toList();
        assertEquals(1, stringProps.size());
        assertEquals("name", stringProps.get(0).getKey());
        assertEquals("John", stringProps.get(0).getValue());

        List<Map.Entry<String, Object>> nameFilter = Beans.stream(simpleBean, (name, value) -> name.startsWith("a")).toList();
        assertTrue(nameFilter.stream().allMatch(e -> e.getKey().startsWith("a")));
        assertTrue(nameFilter.stream().anyMatch(e -> "age".equals(e.getKey())));
        assertTrue(nameFilter.stream().anyMatch(e -> "active".equals(e.getKey())));

        assertTrue(Beans.stream(simpleBean, (name, value) -> false).toList().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> Beans.stream(null));
    }

    @Test
    public void testStream_SkipNullValues() {
        SimpleBean bean = new SimpleBean("Owen", 40);
        List<Map.Entry<String, Object>> nonNull = Beans.stream(bean, (name, val) -> val != null).toList();
        assertFalse(nonNull.stream().anyMatch(e -> "active".equals(e.getKey())));
        assertTrue(nonNull.stream().anyMatch(e -> "name".equals(e.getKey()) && "Owen".equals(e.getValue())));
    }

    @Test
    public void testThrowableAccessorRegistrationCannotRestoreProperties() throws Exception {
        assertThrowablePropertyModelExcluded(ExceptionWithProperties.class);
        Beans.registerPropertyAccessor("registeredCode", ExceptionWithProperties.class.getMethod("getCode"));
        Beans.registerPropertyAccessor("registeredCode", ExceptionWithProperties.class.getMethod("setCode", String.class));

        // Rebuilding an existing model and discovering a subclass after registration must both remain empty.
        assertThrowablePropertyModelExcluded(ExceptionWithProperties.class);
        assertThrowablePropertyModelExcluded(RegisteredException.class);
    }

    // Throwable subclasses stay outside the bean model, even with properties or bean annotations.
    @Test
    public void testThrowableClassesAreNotBeans() {
        for (final Class<?> type : List.of(Throwable.class, Error.class, Exception.class, RuntimeException.class, java.io.IOException.class,
                ExceptionWithProperties.class, EntityAnnotatedException.class, RecordAnnotatedException.class, ErrorWithPublicField.class)) {
            assertFalse(Beans.isBeanClass(type), type.getName());
            final String expected = "Not a bean class: " + type.getCanonicalName() + " - Throwable subclasses are never treated as beans";
            assertEquals(expected, assertThrows(IllegalArgumentException.class, () -> Beans.getBeanInfo(type)).getMessage());
            assertEquals(expected, assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkBeanClass(type)).getMessage());
            assertEquals(expected, assertThrows(IllegalArgumentException.class, () -> Beans.getPropGetter(type, "code")).getMessage());
            assertThrowablePropertyModelExcluded(type);
        }
    }

    public static class OrdinaryComputedGetter {
        private int id;

        public int getId() {
            return id;
        }

        public void setId(final int id) {
            this.id = id;
        }

        public String getComputed() {
            return "derived";
        }
    }

    @com.landawn.abacus.annotation.Entity
    public static class EntityComputedGetter {
        public String getComputed() {
            return "derived";
        }
    }

    public record RecordComputedGetter(int id) {
        public String getComputed() {
            return "derived";
        }
    }

    public static class RandomizeEmailBean {
        private String email;

        public String getEmail() {
            return email;
        }

        public void setEmail(final String email) {
            this.email = email;
        }
    }

    public static class G020SetterShapes {
        private String name;
        private int count;

        public void setName(final String name) {
            this.name = name;
        }

        public void setCount(final int count) {
            this.count = count;
        }

        public void reset() {
            this.name = "reset";
        }

        public void setBoth(final String name, final int count) {
            this.name = name;
            this.count = count;
        }
    }

    public static class G020Node {
        private String name;
        private G020Node child;
        private G020Node sibling;

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }

        public G020Node getChild() {
            return child;
        }

        public void setChild(final G020Node child) {
            this.child = child;
        }

        public G020Node getSibling() {
            return sibling;
        }

        public void setSibling(final G020Node sibling) {
            this.sibling = sibling;
        }
    }

    public static class G020BugNumber extends Number {
        private static final long serialVersionUID = 1L;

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

    public static class G020BugUnsupportedTypes {
        private String name;
        private java.util.concurrent.atomic.LongAdder adder;
        private G020BugNumber bugNumber;
        private java.math.BigDecimal amount;

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }

        public java.util.concurrent.atomic.LongAdder getAdder() {
            return adder;
        }

        public void setAdder(final java.util.concurrent.atomic.LongAdder adder) {
            this.adder = adder;
        }

        public G020BugNumber getBugNumber() {
            return bugNumber;
        }

        public void setBugNumber(final G020BugNumber bugNumber) {
            this.bugNumber = bugNumber;
        }

        public java.math.BigDecimal getAmount() {
            return amount;
        }

        public void setAmount(final java.math.BigDecimal amount) {
            this.amount = amount;
        }
    }

    public static class G120ByteSizedNumber extends Number {
        private static final long serialVersionUID = 1L;
        private final byte value;

        public G120ByteSizedNumber(final byte value) {
            this.value = value;
        }

        @Override
        public int intValue() {
            return value;
        }

        @Override
        public long longValue() {
            return value;
        }

        @Override
        public float floatValue() {
            return value;
        }

        @Override
        public double doubleValue() {
            return value;
        }
    }

    public static class G120NarrowNumbers {
        private MutableByte mutableByte;
        private MutableShort mutableShort;
        private G120ByteSizedNumber byteSized;
        private java.math.BigInteger bigInteger;

        public MutableByte getMutableByte() {
            return mutableByte;
        }

        public void setMutableByte(final MutableByte mutableByte) {
            this.mutableByte = mutableByte;
        }

        public MutableShort getMutableShort() {
            return mutableShort;
        }

        public void setMutableShort(final MutableShort mutableShort) {
            this.mutableShort = mutableShort;
        }

        public G120ByteSizedNumber getByteSized() {
            return byteSized;
        }

        public void setByteSized(final G120ByteSizedNumber byteSized) {
            this.byteSized = byteSized;
        }

        public java.math.BigInteger getBigInteger() {
            return bigInteger;
        }

        public void setBigInteger(final java.math.BigInteger bigInteger) {
            this.bigInteger = bigInteger;
        }
    }

    public enum G020MutableEnum {
        RED, GREEN;

        private String code;

        public String getCode() {
            return code;
        }

        public void setCode(final String code) {
            this.code = code;
        }
    }

    public static class G020EnumHolder {
        private String name;
        private G020MutableEnum color;

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }

        public G020MutableEnum getColor() {
            return color;
        }

        public void setColor(final G020MutableEnum color) {
            this.color = color;
        }
    }

    public enum G116FieldEnum {
        ONE, TWO;

        public int counter;
    }

    public enum G116PlainEnum {
        ONE, TWO
    }

    public static class G116EnumHolder {
        private String name;
        private G116FieldEnum fieldEnum;
        private G116PlainEnum plainEnum;

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }

        public G116FieldEnum getFieldEnum() {
            return fieldEnum;
        }

        public void setFieldEnum(final G116FieldEnum fieldEnum) {
            this.fieldEnum = fieldEnum;
        }

        public G116PlainEnum getPlainEnum() {
            return plainEnum;
        }

        public void setPlainEnum(final G116PlainEnum plainEnum) {
            this.plainEnum = plainEnum;
        }
    }

    public static class ExceptionWithProperties extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private String code;

        public String getCode() {
            return code;
        }

        public void setCode(final String code) {
            this.code = code;
        }
    }

    @com.landawn.abacus.annotation.Entity
    public static class EntityAnnotatedException extends ExceptionWithProperties {
        private static final long serialVersionUID = 1L;
    }

    @com.landawn.abacus.annotation.Record
    public static class RecordAnnotatedException extends ExceptionWithProperties {
        private static final long serialVersionUID = 1L;
    }

    public static class ErrorWithPublicField extends Error {
        private static final long serialVersionUID = 1L;
        public String code;
    }

    public static class RegisteredException extends ExceptionWithProperties {
        private static final long serialVersionUID = 1L;
    }

    private static void assertThrowablePropertyModelExcluded(final Class<?> type) {
        assertTrue(Beans.getPropNameList(type).isEmpty(), type.getName());
        assertTrue(Beans.getPropFields(type).isEmpty(), type.getName());
        assertTrue(Beans.getPropGetters(type).isEmpty(), type.getName());
        assertTrue(Beans.getPropSetters(type).isEmpty(), type.getName());

        // Exact names previously escaped the non-bean check while aliases failed.
        for (final String name : List.of("code", "CODE", "cause", "stackTrace", "registeredCode")) {
            assertThrows(IllegalArgumentException.class, () -> Beans.getPropField(type, name), type.getName() + ": " + name);
            assertThrows(IllegalArgumentException.class, () -> Beans.getPropGetter(type, name), type.getName() + ": " + name);
            assertThrows(IllegalArgumentException.class, () -> Beans.getPropSetter(type, name), type.getName() + ": " + name);
        }
    }

    public static class NoUsableConstructorBean {
        private int code;

        public NoUsableConstructorBean(final String ignored) {
        }

        public int getCode() {
            return code;
        }

        public void setCode(final int code) {
            this.code = code;
        }
    }

    public static class NestedCity {
        private String name;

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }
    }

    public static class NestedAddress {
        private NestedCity city;

        public NestedCity getCity() {
            return city;
        }

        public void setCity(final NestedCity city) {
            this.city = city;
        }
    }

    public static class AddressListHolder {
        private List<NestedAddress> addresses;

        public List<NestedAddress> getAddresses() {
            return addresses;
        }

        public void setAddresses(final List<NestedAddress> addresses) {
            this.addresses = addresses;
        }
    }

    public record NestedAddressRecord(String name, NestedAddress address) {
    }

    // A concrete bean type with a getter/setter pair but no accessible no-arg constructor, builder or all-arguments constructor.
    public static class G020UnbuildableMoney {
        private long cents;

        public G020UnbuildableMoney(final long cents, final String currency) {
            this.cents = cents;
        }

        public long getCents() {
            return cents;
        }

        public void setCents(final long cents) {
            this.cents = cents;
        }
    }

    public static class G020MoneyHolder {
        private String name;
        private G020UnbuildableMoney money;
        private String tail;

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }

        public G020UnbuildableMoney getMoney() {
            return money;
        }

        public void setMoney(final G020UnbuildableMoney money) {
            this.money = money;
        }

        public String getTail() {
            return tail;
        }

        public void setTail(final String tail) {
            this.tail = tail;
        }
    }

    public static final class G120VBuiltCity {
        private final String name;

        private G120VBuiltCity(final String name) {
            this.name = name;
        }

        public String getName() {
            return name;
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder {
            private String name;

            public Builder name(final String name) {
                this.name = name;
                return this;
            }

            public G120VBuiltCity build() {
                return new G120VBuiltCity(name);
            }
        }
    }

    public static class G120VMixedHolder {
        private G020UnbuildableMoney money;
        private NestedAddressRecord addressRecord;
        private NestedAddress address;
        private G120VBuiltCity builtCity;

        public G020UnbuildableMoney getMoney() {
            return money;
        }

        public void setMoney(final G020UnbuildableMoney money) {
            this.money = money;
        }

        public NestedAddressRecord getAddressRecord() {
            return addressRecord;
        }

        public void setAddressRecord(final NestedAddressRecord addressRecord) {
            this.addressRecord = addressRecord;
        }

        public NestedAddress getAddress() {
            return address;
        }

        public void setAddress(final NestedAddress address) {
            this.address = address;
        }

        public G120VBuiltCity getBuiltCity() {
            return builtCity;
        }

        public void setBuiltCity(final G120VBuiltCity builtCity) {
            this.builtCity = builtCity;
        }
    }

    // ---- bug review 2026-10-02 verify G120 end ----

    // ---- deep review 2026-10-16 G023 begin ----

    /** A static String constant named like a property whose getter/setter work on a differently named field. */
    public static class G023StaticNamedBean {
        public static final String NAME = "NAME";
        private String fullName;

        public String getName() {
            return fullName;
        }

        public void setName(final String name) {
            this.fullName = name;
        }
    }

    // G023-01: a static field must never become a property's backing field
    @Test
    public void testGetPropNameList_staticFieldDoesNotBackProperty() {
        assertEquals(List.of("name"), Beans.getPropNameList(G023StaticNamedBean.class));
        assertTrue(Beans.getPropFields(G023StaticNamedBean.class).isEmpty());

        final G023StaticNamedBean bean = new G023StaticNamedBean();
        bean.setName("John");

        assertEquals(Map.of("name", "John"), Beans.beanToMap(bean));
        assertEquals("John", Beans.getPropValue(bean, "name"));

        final G023StaticNamedBean copy = Beans.mapToBean(Map.of("name", "Jane"), G023StaticNamedBean.class);
        assertEquals("Jane", copy.getName());
        assertEquals("NAME", G023StaticNamedBean.NAME);
    }

    /** An XML-binding bean whose no-arg constructor is not accessible to Beans (private, no nestmate access). */
    public static class G023PrivateCtorXmlBean {
        private final java.util.List<String> items = new java.util.ArrayList<>();
        private String name;

        private G023PrivateCtorXmlBean() {
        }

        public java.util.List<String> getItems() {
            return items;
        }

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }
    }

    // G023-02: the JAXB getter probe must construct the bean the way BeanInfo does (accessible constructor),
    // not demote the registration and drop the getter-only collection
    @Test
    public void testRegisterXmlBindingClass_inaccessibleConstructorKeepsGetterOnlyCollection() {
        Beans.registerXmlBindingClass(G023PrivateCtorXmlBean.class);

        assertEquals(List.of("items", "name"), Beans.getPropNameList(G023PrivateCtorXmlBean.class));
        assertTrue(Beans.isRegisteredXmlBindingClass(G023PrivateCtorXmlBean.class));

        final Map<String, Object> map = new HashMap<>();
        map.put("items", List.of("a", "b"));
        map.put("name", "n");

        final G023PrivateCtorXmlBean bean = Beans.mapToBean(map, false, G023PrivateCtorXmlBean.class);
        assertEquals(List.of("a", "b"), bean.getItems());
        assertEquals("n", bean.getName());
    }

    // ---- deep review 2026-10-16 G023 end ----

    // ---- deep review 2026-10-16 verify G119 begin ----

    /** The static field is the only field matching the accessors: the getter and setter work on it. */
    public static class G119StaticOnlyCandidateBean {
        private static String region = "init";
        private int id;

        public String getRegion() {
            return region;
        }

        public void setRegion(final String region) {
            G119StaticOnlyCandidateBean.region = region;
        }

        public int getId() {
            return id;
        }

        public void setId(final int id) {
            this.id = id;
        }
    }

    // G023-01: a static field that is the only candidate for a getter/setter pair does not back the property;
    // the property is read and written through its accessors (it used to crash every read)
    @Test
    public void testGetPropNameList_staticFieldOnlyCandidateIsAccessorProperty() {
        final String saved = G119StaticOnlyCandidateBean.region;

        try {
            assertEquals(List.of("id", "region"), Beans.getPropNameList(G119StaticOnlyCandidateBean.class));
            assertEquals(List.of("id"), List.copyOf(Beans.getPropFields(G119StaticOnlyCandidateBean.class).keySet()));
            assertNull(Beans.getPropField(G119StaticOnlyCandidateBean.class, "region"));

            final G119StaticOnlyCandidateBean bean = new G119StaticOnlyCandidateBean();
            bean.setId(3);
            G119StaticOnlyCandidateBean.region = "eu";

            assertEquals("eu", Beans.getPropValue(bean, "region"));
            assertEquals(Map.of("id", 3, "region", "eu"), Beans.beanToMap(bean));

            Beans.setPropValue(bean, "region", "us");
            assertEquals("us", G119StaticOnlyCandidateBean.region);
        } finally {
            G119StaticOnlyCandidateBean.region = saved;
        }
    }

    /** A static constant collides by name with a getter of an @AccessFieldByMethod bean. */
    @com.landawn.abacus.annotation.AccessFieldByMethod
    public static class G119AccessorModeStaticCollisionBean {
        public static final String CODE = "c";
        private String internalCode;
        private String name;

        public String getCode() {
            return internalCode;
        }

        public void setCode(final String code) {
            this.internalCode = code;
        }

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }
    }

    // G023-01: in accessor mode too, the property is named after its getter, not after the colliding static constant
    @Test
    public void testGetPropNameList_staticConstantCollidingWithAccessorModeGetter() {
        assertEquals(List.of("name", "code"), Beans.getPropNameList(G119AccessorModeStaticCollisionBean.class));
        assertEquals(List.of("name"), List.copyOf(Beans.getPropFields(G119AccessorModeStaticCollisionBean.class).keySet()));

        final G119AccessorModeStaticCollisionBean bean = new G119AccessorModeStaticCollisionBean();
        bean.setCode("x");
        bean.setName("n");

        assertEquals(Map.of("name", "n", "code", "x"), Beans.beanToMap(bean));
        assertEquals("c", G119AccessorModeStaticCollisionBean.CODE);
    }

    /** Immutable bean (no no-arg constructor) with a static constant matching a getter by name. */
    public static class G119ImmutableStaticCollisionBean {
        public static final String TYPE = "T";
        private final int amount;

        public G119ImmutableStaticCollisionBean(final int amount) {
            this.amount = amount;
        }

        public int getAmount() {
            return amount;
        }

        public String getType() {
            return TYPE;
        }
    }

    // G023-01: the static field no longer enters the immutable-constructor signature, so the class is an immutable bean
    @Test
    public void testIsBeanClass_immutableBeanWithStaticConstantCollidingWithGetter() {
        assertTrue(Beans.isBeanClass(G119ImmutableStaticCollisionBean.class));
        assertEquals(List.of("amount"), Beans.getPropNameList(G119ImmutableStaticCollisionBean.class));
        assertEquals(Map.of("amount", 4), Beans.beanToMap(new G119ImmutableStaticCollisionBean(4)));
    }

    /** A static field names the getter exactly; the instance field matches it only case-insensitively. */
    public static class G119StaticExactOwnerBean {
        private static String userName = "STATIC";
        private String username;

        public String getUserName() {
            return username;
        }

        public void setUserName(final String userName) {
            this.username = userName;
        }
    }

    // G023-01: a static field does not claim a getter in the exact-owner pass, so the instance field keeps it
    @Test
    public void testGetPropNameList_staticFieldDoesNotOwnGetterExactly() {
        assertEquals(List.of("username"), Beans.getPropNameList(G119StaticExactOwnerBean.class));
        assertEquals(List.of("username"), List.copyOf(Beans.getPropFields(G119StaticExactOwnerBean.class).keySet()));

        final G119StaticExactOwnerBean bean = new G119StaticExactOwnerBean();
        bean.setUserName("bob");
        assertEquals(Map.of("username", "bob"), Beans.beanToMap(bean));

        final G119StaticExactOwnerBean copy = Beans.mapToBean(Map.of("username", "al"), G119StaticExactOwnerBean.class);
        assertEquals("al", copy.getUserName());
        assertEquals("STATIC", G119StaticExactOwnerBean.userName);
    }

    /** Static members that never collided with an accessor: logger-style constants, a same-name-ignoring-case static. */
    public static class G119UnrelatedStaticsBean implements java.io.Serializable {
        private static final long serialVersionUID = 1L;
        private static final Object LOG = new Object();
        public static final String FIRST_NAME = "firstName";
        public static String shared = "s";
        private static String URL = "u";
        private String firstName;
        private String url;
        public String plain;

        public String getFirstName() {
            return firstName;
        }

        public void setFirstName(final String firstName) {
            this.firstName = firstName;
        }

        public String getUrl() {
            return url;
        }

        public void setUrl(final String url) {
            this.url = url;
        }
    }

    // G023-01 neighbour: beans whose static fields never matched a getter keep the same field-backed properties
    @Test
    public void testGetPropNameList_unrelatedStaticFieldsUnchanged() {
        assertEquals(List.of("firstName", "url", "plain"), Beans.getPropNameList(G119UnrelatedStaticsBean.class));
        assertEquals(List.of("firstName", "url", "plain"), List.copyOf(Beans.getPropFields(G119UnrelatedStaticsBean.class).keySet()));
        assertNull(Beans.getPropField(G119UnrelatedStaticsBean.class, "shared"));
        assertNotNull(G119UnrelatedStaticsBean.LOG);

        final G119UnrelatedStaticsBean bean = Beans.mapToBean(Map.of("firstName", "f", "url", "h", "plain", "p", "shared", "z"),
                G119UnrelatedStaticsBean.class);
        assertEquals("f", bean.getFirstName());
        assertEquals("h", bean.getUrl());
        assertEquals("p", bean.plain);
        assertEquals("s", G119UnrelatedStaticsBean.shared);
        assertEquals("u", G119UnrelatedStaticsBean.URL);
    }

    // G023-02: a registered XML-binding class that is not public, in another package (public no-arg constructor,
    // public getter-only collection): both the construction and the getter probe need setAccessible
    @Test
    public void testRegisterXmlBindingClass_nonPublicClassInOtherPackageKeepsGetterOnlyCollection(
            @org.junit.jupiter.api.io.TempDir final java.nio.file.Path tempDir) throws Exception {
        final java.nio.file.Path source = tempDir.resolve("HiddenXmlBean.java");
        java.nio.file.Files.writeString(source, String.join("\n", //
                "package g119hidden;", //
                "class HiddenXmlBean {", //
                "    private final java.util.List<String> items = new java.util.ArrayList<>();", //
                "    private String name;", //
                "    public HiddenXmlBean() {}", //
                "    public java.util.List<String> getItems() { return items; }", //
                "    public String getName() { return name; }", //
                "    public void setName(String name) { this.name = name; }", //
                "}", ""), java.nio.charset.StandardCharsets.UTF_8);
        assertEquals(0, javax.tools.ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", tempDir.toString(), source.toString()));

        try (java.net.URLClassLoader loader = new java.net.URLClassLoader(new java.net.URL[] { tempDir.toUri().toURL() }, BeansTest.class.getClassLoader())) {
            final Class<?> cls = Class.forName("g119hidden.HiddenXmlBean", false, loader);
            Beans.registerXmlBindingClass(cls);

            assertEquals(List.of("items", "name"), Beans.getPropNameList(cls));
            assertTrue(Beans.isRegisteredXmlBindingClass(cls));

            final Map<String, Object> map = new HashMap<>();
            map.put("items", List.of("a"));
            map.put("name", "n");

            final Object bean = Beans.mapToBean(map, false, cls);
            assertEquals(List.of("a"), Beans.getPropValue(bean, "items"));
            assertEquals("n", Beans.getPropValue(bean, "name"));
        }
    }

    /** Not registered, no XML annotations: its getter-only list must not trigger the construction probe. */
    public static class G119PlainPrivateCtorBean {
        static int constructed = 0;
        private final java.util.List<String> items = new java.util.ArrayList<>();
        private String name;

        private G119PlainPrivateCtorBean() {
            constructed++;
        }

        public java.util.List<String> getItems() {
            return items;
        }

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }
    }

    // G023-02 neighbour: the now-accessible probe constructor runs only for XML-binding candidates
    @Test
    public void testGetPropNameList_privateCtorNonXmlBeanIsNotConstructed() {
        assertEquals(List.of("name"), Beans.getPropNameList(G119PlainPrivateCtorBean.class));
        assertEquals(0, G119PlainPrivateCtorBean.constructed);
        assertFalse(Beans.isRegisteredXmlBindingClass(G119PlainPrivateCtorBean.class));
    }

    // ---- deep review 2026-10-16 verify G119 end ----

    // ---- deep review 2026-10-16 G154 begin ----

    /** Superclass fixture: an ordinary field-backed property. */
    public static class G154CodeBase {
        private String code;

        public String getCode() {
            return code;
        }

        public void setCode(final String code) {
            this.code = code;
        }
    }

    /** Subclass fixture: its own static constant matches the INHERITED getCode() case-insensitively. */
    public static class G154StaticOverInheritedBean extends G154CodeBase {
        public static final String CODE = "STATIC";
        private int size;

        public int getSize() {
            return size;
        }

        public void setSize(final int size) {
            this.size = size;
        }
    }

    /** Record fixture with a static constant named like its component. */
    public record G154StaticRecord(String name, int size) {
        public static final String NAME = "STATIC";
    }

    // G154 (verifies G023-01): a subclass's static constant no longer pairs with an inherited getter - on r89 it became a
    // second, static-field-backed property "CODE" beside the inherited "code" (beanToMap then failed reading it).
    @Test
    public void testGetPropNameList_subclassStaticDoesNotDuplicateInheritedProperty() {
        assertEquals(List.of("code", "size"), Beans.getPropNameList(G154StaticOverInheritedBean.class));
        assertEquals(List.of("code", "size"), List.copyOf(Beans.getPropFields(G154StaticOverInheritedBean.class).keySet()));

        final G154StaticOverInheritedBean bean = new G154StaticOverInheritedBean();
        bean.setCode("c");
        bean.setSize(2);
        assertEquals(Map.of("code", "c", "size", 2), Beans.beanToMap(bean));

        final G154StaticOverInheritedBean copy = Beans.mapToBean(Map.of("code", "x", "size", 3), G154StaticOverInheritedBean.class);
        assertEquals("x", copy.getCode());
        assertEquals(3, copy.getSize());
        assertEquals("STATIC", G154StaticOverInheritedBean.CODE);
    }

    // G154 neighbour (unchanged): a record's static constant never competes with its components.
    @Test
    public void testGetPropNameList_recordStaticConstantUnchanged() {
        assertEquals(List.of("name", "size"), Beans.getPropNameList(G154StaticRecord.class));
        assertEquals(Map.of("name", "n", "size", 1), Beans.beanToMap(new G154StaticRecord("n", 1)));
        assertEquals(new G154StaticRecord("m", 2), Beans.mapToBean(Map.of("name", "m", "size", 2), G154StaticRecord.class));
        assertEquals("STATIC", G154StaticRecord.NAME);
    }

    // ---- deep review 2026-10-16 G154 end ----

    // ---- deep review 2026-10-26 G023 begin ----

    /** Builder-based bean for G023-01 (a registration against the builder class itself). */
    public static class G023RegBuilderBean {
        private final String name;
        private final int age;

        private G023RegBuilderBean(final String name, final int age) {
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

            public G023RegBuilderBean build() {
                return new G023RegBuilderBean(name, age);
            }
        }
    }

    /** Builder-based bean for G023-01 (a registration against the bean, then the builder scanned first). */
    public static class G023ScanBuilderBean {
        private final String name;
        private final int age;

        private G023ScanBuilderBean(final String name, final int age) {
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

            public G023ScanBuilderBean build() {
                return new G023ScanBuilderBean(name, age);
            }
        }
    }

    // G023-01: a registration against a builder class dropped the setter model its bean had published, and the bean
    // (still introspected) never republished it - getPropSetters answered {} and mapToBean silently wrote nothing.
    @Test
    public void testGetPropSetters_registrationOnBuilderClassKeepsItsSetters() {
        assertEquals(List.of("name", "age"), Beans.getPropNameList(G023RegBuilderBean.class));
        assertEquals(java.util.Set.of("name", "age"), Beans.getPropSetters(G023RegBuilderBean.Builder.class).keySet());

        Beans.registerNonPropertyAccessor(G023RegBuilderBean.Builder.class, "zzzNotAProperty");

        assertEquals(java.util.Set.of("name", "age"), Beans.getPropSetters(G023RegBuilderBean.Builder.class).keySet());
        assertEquals("name", Beans.getPropSetter(G023RegBuilderBean.Builder.class, "name").getName());

        // The bean's BeanInfo is first built here, after the registration, and drives the builder by these setters.
        final G023RegBuilderBean bean = Beans.mapToBean(Map.of("name", "x", "age", 3), false, G023RegBuilderBean.class);
        assertEquals("x", bean.getName());
        assertEquals(3, bean.getAge());
    }

    // G023-01: after a registration against the bean, a lookup that scanned the builder class before the bean was
    // re-introspected (isBeanClass, getPropNameList, getPropGetters ...) published the builder's empty standalone model.
    @Test
    public void testGetPropSetters_builderScannedBeforeItsBeanAfterRegistrationKeepsItsSetters() {
        assertEquals(List.of("name", "age"), Beans.getPropNameList(G023ScanBuilderBean.class));
        assertEquals(java.util.Set.of("name", "age"), Beans.getPropSetters(G023ScanBuilderBean.Builder.class).keySet());

        Beans.registerNonPropertyAccessor(G023ScanBuilderBean.class, "zzzNotAProperty");
        assertFalse(Beans.isBeanClass(G023ScanBuilderBean.Builder.class));

        assertEquals(java.util.Set.of("name", "age"), Beans.getPropSetters(G023ScanBuilderBean.Builder.class).keySet());
        assertEquals("age", Beans.getPropSetter(G023ScanBuilderBean.Builder.class, "age").getName());

        final G023ScanBuilderBean bean = Beans.mapToBean(Map.of("name", "y", "age", 4), G023ScanBuilderBean.class);
        assertEquals("y", bean.getName());
        assertEquals(4, bean.getAge());
    }

    // ---- deep review 2026-10-26 G023 end ----

    // ---- deep review 2026-10-26 verify G122 begin ----

    /** Record with a builder, for the G023-01 record path (a registration against the builder class). */
    public record G122BuilderRecord(String name, int age) {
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

            public G122BuilderRecord build() {
                return new G122BuilderRecord(name, age);
            }
        }
    }

    /** Bean whose builder is a bean itself for "name" (getName/setName) and fluent for "age", for G023-01. */
    public static class G122BeanLikeBuilderBean {
        private final String name;
        private final int age;

        private G122BeanLikeBuilderBean(final String name, final int age) {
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

            public String getName() {
                return name;
            }

            public void setName(final String name) {
                this.name = name;
            }

            public Builder age(final int age) {
                this.age = age;
                return this;
            }

            public G122BeanLikeBuilderBean build() {
                return new G122BeanLikeBuilderBean(name, age);
            }
        }
    }

    // G023-01 (record): a registration against a record's builder class must keep the builder setters, so mapToBean and
    // N.fromJson still populate the record (they produced G122BuilderRecord[name=null, age=0]).
    @Test
    public void testGetPropSetters_registrationOnRecordBuilderClassKeepsItsSetters() {
        assertEquals(List.of("name", "age"), Beans.getPropNameList(G122BuilderRecord.class));
        assertEquals(java.util.Set.of("name", "age"), Beans.getPropSetters(G122BuilderRecord.Builder.class).keySet());

        Beans.registerNonPropertyAccessor(G122BuilderRecord.Builder.class, "zzzNotAProperty");

        assertEquals(java.util.Set.of("name", "age"), Beans.getPropSetters(G122BuilderRecord.Builder.class).keySet());
        assertEquals(new G122BuilderRecord("r", 2), Beans.mapToBean(Map.of("name", "r", "age", 2), false, G122BuilderRecord.class));
        assertEquals(new G122BuilderRecord("j", 6), N.fromJson("{\"name\":\"j\",\"age\":6}", G122BuilderRecord.class));
    }

    // G023-01 (builder that is a bean itself): after a registration against the builder class its republished model kept
    // only its own setter (name -> setName) and lost the fluent age(int); the scan's own entry still wins a shared name.
    @Test
    public void testGetPropSetters_registrationOnBeanLikeBuilderClassKeepsFluentSetters() {
        assertEquals(List.of("name", "age"), Beans.getPropNameList(G122BeanLikeBuilderBean.class));

        Beans.registerNonPropertyAccessor(G122BeanLikeBuilderBean.Builder.class, "zzzNotAProperty");

        final Map<String, java.lang.reflect.Method> setters = Beans.getPropSetters(G122BeanLikeBuilderBean.Builder.class);
        assertEquals(java.util.Set.of("name", "age"), setters.keySet());
        assertEquals("setName", setters.get("name").getName());
        assertEquals("age", setters.get("age").getName());

        final G122BeanLikeBuilderBean bean = Beans.mapToBean(Map.of("name", "e", "age", 1), G122BeanLikeBuilderBean.class);
        assertEquals("e", bean.getName());
        assertEquals(1, bean.getAge());
    }

    // ---- deep review 2026-10-26 verify G122 end ----

    // ---- deep review 2026-10-26 G127 begin ----

    /** Builder-based bean for G127-01 (exclusion registered against the builder after the bean was introspected). */
    public static class G127ExclAfterBean {
        private final String name;
        private final int age;

        private G127ExclAfterBean(final String name, final int age) {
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

            public G127ExclAfterBean build() {
                return new G127ExclAfterBean(name, age);
            }
        }
    }

    /** Builder-based bean for G127-01 (exclusion registered against the builder before the bean is introspected). */
    public static class G127ExclBeforeBean {
        private final String name;
        private final int age;

        private G127ExclBeforeBean(final String name, final int age) {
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

            public G127ExclBeforeBean build() {
                return new G127ExclBeforeBean(name, age);
            }
        }
    }

    // G127-01: a real property excluded with registerNonPropertyAccessor against the BUILDER class after the bean was
    // introspected. r107 lost every builder setter (age too; mapToBean built an empty bean); the first G023-01 fix re-derived
    // all of them, the excluded one included. Only the excluded setter may be gone.
    @Test
    public void testGetPropSetters_builderExclusionRegisteredAfterBeanIntrospection() {
        assertEquals(List.of("name", "age"), Beans.getPropNameList(G127ExclAfterBean.class));
        assertEquals(java.util.Set.of("name", "age"), Beans.getPropSetters(G127ExclAfterBean.Builder.class).keySet());

        Beans.registerNonPropertyAccessor(G127ExclAfterBean.Builder.class, "name");

        assertNull(Beans.getPropSetter(G127ExclAfterBean.Builder.class, "name"));
        assertEquals("age", Beans.getPropSetter(G127ExclAfterBean.Builder.class, "age").getName());
        assertEquals(java.util.Set.of("age"), Beans.getPropSetters(G127ExclAfterBean.Builder.class).keySet());

        final G127ExclAfterBean bean = Beans.mapToBean(Map.of("name", "x", "age", 3), true, G127ExclAfterBean.class);
        assertNull(bean.getName());
        assertEquals(3, bean.getAge());
    }

    // G127-01: the same registration made BEFORE the bean is introspected. The builder setters published by the bean's
    // introspection ignored it (r107 too), so the two orders gave different models; both now exclude the name.
    @Test
    public void testGetPropSetters_builderExclusionRegisteredBeforeBeanIntrospection() {
        Beans.registerNonPropertyAccessor(G127ExclBeforeBean.Builder.class, "NAME");

        assertEquals(List.of("name", "age"), Beans.getPropNameList(G127ExclBeforeBean.class));
        assertNull(Beans.getPropSetter(G127ExclBeforeBean.Builder.class, "name"));
        assertEquals("age", Beans.getPropSetter(G127ExclBeforeBean.Builder.class, "age").getName());
        assertEquals(java.util.Set.of("age"), Beans.getPropSetters(G127ExclBeforeBean.Builder.class).keySet());

        final G127ExclBeforeBean bean = Beans.mapToBean(Map.of("name", "y", "age", 4), true, G127ExclBeforeBean.class);
        assertNull(bean.getName());
        assertEquals(4, bean.getAge());
    }

    /** Builder-based bean for G127-03 (a conversion runs before the builder exclusion is registered). */
    public static class G127ConvertFirstBean {
        private final String name;
        private final int age;

        private G127ConvertFirstBean(final String name, final int age) {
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

            public G127ConvertFirstBean build() {
                return new G127ConvertFirstBean(name, age);
            }
        }
    }

    /** Supertype of the builder of {@link G127SuperBuilderBean}; G127-03 registers the exclusion against it. */
    public interface G127BuilderBase {
    }

    /** Builder-based bean for G127-03 whose builder implements {@link G127BuilderBase}. */
    public static class G127SuperBuilderBean {
        private final String name;
        private final int age;

        private G127SuperBuilderBean(final String name, final int age) {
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

        public static final class Builder implements G127BuilderBase {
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

            public G127SuperBuilderBean build() {
                return new G127SuperBuilderBean(name, age);
            }
        }
    }

    // G127-03: a conversion before the registration cached the bean's parser model (BeanInfo), which captured the builder's
    // setters; a registration against the builder class refreshed only the builder, so mapToBean and N.fromJson kept
    // populating the excluded property (r107 too) while getPropSetter already answered null.
    @Test
    public void testMapToBeanAndFromJson_builderExclusionRegisteredAfterAConversion() {
        final G127ConvertFirstBean before = Beans.mapToBean(Map.of("name", "a", "age", 1), true, G127ConvertFirstBean.class);
        assertEquals("a", before.getName());
        assertEquals("b", N.fromJson("{\"name\":\"b\",\"age\":2}", G127ConvertFirstBean.class).getName());

        Beans.registerNonPropertyAccessor(G127ConvertFirstBean.Builder.class, "name");

        assertNull(Beans.getPropSetter(G127ConvertFirstBean.Builder.class, "name"));

        final G127ConvertFirstBean viaMap = Beans.mapToBean(Map.of("name", "c", "age", 3), true, G127ConvertFirstBean.class);
        assertNull(viaMap.getName());
        assertEquals(3, viaMap.getAge());

        final G127ConvertFirstBean viaJson = N.fromJson("{\"name\":\"d\",\"age\":4}", G127ConvertFirstBean.class);
        assertNull(viaJson.getName());
        assertEquals(4, viaJson.getAge());
    }

    // G127-03: the same through a registration against a supertype of the builder class. A builder published only through
    // its bean is not in the introspected-class index, so neither its setter pools nor the bean's parser model were dropped.
    @Test
    public void testMapToBeanAndFromJson_exclusionRegisteredAgainstBuilderSupertypeAfterAConversion() {
        assertEquals("a", Beans.mapToBean(Map.of("name", "a", "age", 1), true, G127SuperBuilderBean.class).getName());
        assertEquals("b", N.fromJson("{\"name\":\"b\",\"age\":2}", G127SuperBuilderBean.class).getName());
        assertEquals(java.util.Set.of("name", "age"), Beans.getPropSetters(G127SuperBuilderBean.Builder.class).keySet());

        Beans.registerNonPropertyAccessor(G127BuilderBase.class, "name");

        assertNull(Beans.getPropSetter(G127SuperBuilderBean.Builder.class, "name"));
        assertEquals(java.util.Set.of("age"), Beans.getPropSetters(G127SuperBuilderBean.Builder.class).keySet());

        final G127SuperBuilderBean viaMap = Beans.mapToBean(Map.of("name", "c", "age", 3), true, G127SuperBuilderBean.class);
        assertNull(viaMap.getName());
        assertEquals(3, viaMap.getAge());

        final G127SuperBuilderBean viaJson = N.fromJson("{\"name\":\"d\",\"age\":4}", G127SuperBuilderBean.class);
        assertNull(viaJson.getName());
        assertEquals(4, viaJson.getAge());
    }

    // ---- deep review 2026-10-26 G127 end ----

    // ---- deep review 2026-10-27 G133 begin ----

    // G023-03: an abstract class (or interface) registered with registerXmlBindingClass can never be constructed, so the
    // JAXB getter probe used to demote its registration the first time it was introspected. Subclasses introspected
    // afterwards then lost the inherited getter-only collection and mapToBean / fromJson / fromXml dropped its data,
    // while subclasses introspected before kept it. Every test uses its own fixtures: the registration is static state.

    // xjc shape: protected list, lazily created by the getter, no setter
    public abstract static class G133BaseFirstBase {
        protected List<String> items;
        private String name;

        public List<String> getItems() {
            if (items == null) {
                items = new java.util.ArrayList<>();
            }

            return items;
        }

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }
    }

    public static class G133BaseFirstSub extends G133BaseFirstBase {
        private int size;

        public int getSize() {
            return size;
        }

        public void setSize(final int size) {
            this.size = size;
        }
    }

    // final list: a write has to go through the getter, which consults the registration of the declaring (abstract) class
    public abstract static class G133SubFirstBase {
        private final List<String> items = new java.util.ArrayList<>();
        private String name;

        public List<String> getItems() {
            return items;
        }

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }
    }

    public static class G133SubFirstSub extends G133SubFirstBase {
        private int size;

        public int getSize() {
            return size;
        }

        public void setSize(final int size) {
            this.size = size;
        }
    }

    public static class G133SubFirstSibling extends G133SubFirstBase {
        private String tag;

        public String getTag() {
            return tag;
        }

        public void setTag(final String tag) {
            this.tag = tag;
        }
    }

    // a getter-only map without a backing field of the same name (found by the method scan, not the field scan)
    public abstract static class G133FieldlessBase {
        private final Map<String, String> store = new java.util.LinkedHashMap<>();
        private String name;

        public Map<String, String> getAttrs() {
            return store;
        }

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }
    }

    public static class G133FieldlessSub extends G133FieldlessBase {
    }

    public interface G133XmlIface {
        List<String> getNotes();
    }

    // concrete and explicitly registered, but cannot be constructed: still demoted
    public static class G133ConcreteNoCtorBean {
        private final List<String> items = new java.util.ArrayList<>();

        public G133ConcreteNoCtorBean() {
            throw new IllegalStateException("not constructible");
        }

        public List<String> getItems() {
            return items;
        }
    }

    private static Map<String, Object> g133Map(final Object... keyValues) {
        final Map<String, Object> map = new HashMap<>();

        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }

        return map;
    }

    @Test
    public void testRegisterXmlBindingClass_abstractBaseIntrospectedBeforeSubclassIsNotDemoted() {
        Beans.registerXmlBindingClass(G133BaseFirstBase.class);

        // the abstract base itself cannot be probed, so its own model has no getter-only collection ...
        assertEquals(List.of("name"), Beans.getPropNameList(G133BaseFirstBase.class));

        // ... but a subclass introspected afterwards still exposes the inherited one, and mapToBean fills it
        final G133BaseFirstSub bean = Beans.mapToBean(g133Map("items", List.of("a", "b"), "name", "n", "size", 3), G133BaseFirstSub.class);
        assertEquals(List.of("a", "b"), bean.getItems());
        assertEquals("n", bean.getName());
        assertEquals(3, bean.getSize());
        assertEquals(List.of("items", "name", "size"), Beans.getPropNameList(G133BaseFirstSub.class));
        assertEquals(List.of("a", "b"), Beans.beanToMap(bean).get("items"));

        // because the base's registration survives the failed construction and governs the subclass
        assertTrue(Beans.isRegisteredXmlBindingClass(G133BaseFirstBase.class));
        assertTrue(Beans.isRegisteredXmlBindingClass(G133BaseFirstSub.class));

        assertEquals(List.of("x"), N.fromJson("{\"items\":[\"x\"],\"name\":\"j\"}", G133BaseFirstSub.class).getItems());

        final String xml = N.toXml(bean);
        assertTrue(xml.contains("<items>"), xml);
        final G133BaseFirstSub fromXml = N.fromXml(xml, G133BaseFirstSub.class);
        assertEquals(List.of("a", "b"), fromXml.getItems());
        assertEquals("n", fromXml.getName());
    }

    @Test
    public void testRegisterXmlBindingClass_abstractBaseIntrospectedAfterSubclassIsNotDemoted() {
        Beans.registerXmlBindingClass(G133SubFirstBase.class);

        assertEquals(List.of("items", "name", "size"), Beans.getPropNameList(G133SubFirstSub.class));

        // the abstract base is introspected afterwards ...
        assertEquals(List.of("name"), Beans.getPropNameList(G133SubFirstBase.class));

        // ... and a sibling introspected only now sees the same inherited collection as the earlier subclass
        final G133SubFirstSibling sibling = Beans.mapToBean(g133Map("items", List.of("c"), "name", "m", "tag", "t"), G133SubFirstSibling.class);
        assertEquals(List.of("c"), sibling.getItems());
        assertEquals("t", sibling.getTag());
        assertEquals(List.of("items", "name", "tag"), Beans.getPropNameList(G133SubFirstSibling.class));

        final G133SubFirstSibling fromXml = N.fromXml(N.toXml(sibling), G133SubFirstSibling.class);
        assertEquals(List.of("c"), fromXml.getItems());
        assertEquals("t", fromXml.getTag());

        // the earlier subclass keeps it as well
        assertEquals(List.of("items", "name", "size"), Beans.getPropNameList(G133SubFirstSub.class));

        final G133SubFirstSub sub = Beans.mapToBean(g133Map("items", List.of("a", "b"), "name", "n", "size", 3), G133SubFirstSub.class);
        assertEquals(List.of("a", "b"), sub.getItems());
        assertEquals(3, sub.getSize());
        assertEquals(List.of("x"), N.fromJson("{\"items\":[\"x\"],\"size\":4}", G133SubFirstSub.class).getItems());

        // introspecting the base did not withdraw the registration that governs both subclasses
        assertTrue(Beans.isRegisteredXmlBindingClass(G133SubFirstBase.class));
        assertTrue(Beans.isRegisteredXmlBindingClass(G133SubFirstSub.class));
        assertTrue(Beans.isRegisteredXmlBindingClass(G133SubFirstSibling.class));
    }

    @Test
    public void testRegisterXmlBindingClass_abstractBaseWithFieldlessGetterOnlyMapIsNotDemoted() {
        Beans.registerXmlBindingClass(G133FieldlessBase.class);

        assertEquals(List.of("name"), Beans.getPropNameList(G133FieldlessBase.class));

        final G133FieldlessSub bean = Beans.mapToBean(g133Map("attrs", Map.of("k", "v"), "name", "n"), G133FieldlessSub.class);
        assertEquals(Map.of("k", "v"), bean.getAttrs());
        assertEquals("n", bean.getName());
        assertEquals(List.of("name", "attrs"), Beans.getPropNameList(G133FieldlessSub.class));

        assertTrue(Beans.isRegisteredXmlBindingClass(G133FieldlessBase.class));
    }

    @Test
    public void testRegisterXmlBindingClass_interfaceIsNotDemotedByIntrospection() {
        Beans.registerXmlBindingClass(G133XmlIface.class);

        assertEquals(List.of(), Beans.getPropNameList(G133XmlIface.class));
        assertTrue(Beans.isRegisteredXmlBindingClass(G133XmlIface.class));
    }

    // unchanged: a concrete class with an explicit registration whose construction fails is still demoted
    @Test
    public void testRegisterXmlBindingClass_concreteUnconstructibleClassIsStillDemoted() {
        Beans.registerXmlBindingClass(G133ConcreteNoCtorBean.class);
        assertTrue(Beans.isRegisteredXmlBindingClass(G133ConcreteNoCtorBean.class));

        assertFalse(Beans.getPropNameList(G133ConcreteNoCtorBean.class).contains("items"));
        assertFalse(Beans.isRegisteredXmlBindingClass(G133ConcreteNoCtorBean.class));
    }

    // A registered abstract class with a detected builder, used directly as the conversion target, is built through
    // that builder: an abstract class can never take the "registered XML-binding class -> no-arg constructor" path.

    // with a getter-only collection without a backing field: r108 demoted it, which happened to select the builder
    public abstract static class G133BuiltBase {
        private final String name;

        protected G133BuiltBase(final String name) {
            this.name = name;
        }

        public String getName() {
            return name;
        }

        public List<String> getAliases() {
            return new java.util.ArrayList<>(List.of("alias"));
        }

        public static Builder builder() {
            return new Builder();
        }

        public static class Builder {
            private String name;

            public Builder name(final String name) {
                this.name = name;
                return this;
            }

            public G133BuiltBase build() {
                return new G133BuiltImpl(name);
            }
        }
    }

    public static class G133BuiltImpl extends G133BuiltBase {
        G133BuiltImpl(final String name) {
            super(name);
        }
    }

    // without such a getter: never demoted, so r108 tried the no-arg constructor of the abstract class and failed
    public abstract static class G133BuiltBase2 {
        private final String name;
        private final List<String> tags = new java.util.ArrayList<>();

        protected G133BuiltBase2(final String name) {
            this.name = name;
        }

        public String getName() {
            return name;
        }

        public List<String> getTags() {
            return tags;
        }

        public static Builder builder() {
            return new Builder();
        }

        public static class Builder {
            private String name;

            public Builder name(final String name) {
                this.name = name;
                return this;
            }

            public G133BuiltBase2 build() {
                return new G133BuiltImpl2(name);
            }
        }
    }

    public static class G133BuiltImpl2 extends G133BuiltBase2 {
        G133BuiltImpl2(final String name) {
            super(name);
        }
    }

    // passes on r108 as well: keeping the registration of the abstract class must not take its builder path away
    @Test
    public void testRegisterXmlBindingClass_abstractClassWithBuilderAndGetterOnlyCollectionIsBuiltThroughBuilder() {
        Beans.registerXmlBindingClass(G133BuiltBase.class);

        assertEquals(List.of("name"), Beans.getPropNameList(G133BuiltBase.class));

        final G133BuiltBase viaJson = N.fromJson("{\"name\":\"j\"}", G133BuiltBase.class);
        assertEquals(G133BuiltImpl.class, viaJson.getClass());
        assertEquals("j", viaJson.getName());

        final G133BuiltBase viaXml = N.fromXml("<g133BuiltBase><name>x</name></g133BuiltBase>", G133BuiltBase.class);
        assertEquals(G133BuiltImpl.class, viaXml.getClass());
        assertEquals("x", viaXml.getName());

        final G133BuiltBase viaMap = Beans.mapToBean(Map.of("name", "m"), G133BuiltBase.class);
        assertEquals(G133BuiltImpl.class, viaMap.getClass());
        assertEquals("m", viaMap.getName());
    }

    @Test
    public void testRegisterXmlBindingClass_abstractClassWithBuilderIsBuiltThroughBuilder() {
        Beans.registerXmlBindingClass(G133BuiltBase2.class);

        assertEquals(List.of("name", "tags"), Beans.getPropNameList(G133BuiltBase2.class));
        assertTrue(Beans.isRegisteredXmlBindingClass(G133BuiltBase2.class));

        final G133BuiltBase2 viaJson = N.fromJson("{\"name\":\"j\"}", G133BuiltBase2.class);
        assertEquals(G133BuiltImpl2.class, viaJson.getClass());
        assertEquals("j", viaJson.getName());

        final G133BuiltBase2 viaXml = N.fromXml("<g133BuiltBase2><name>x</name></g133BuiltBase2>", G133BuiltBase2.class);
        assertEquals(G133BuiltImpl2.class, viaXml.getClass());
        assertEquals("x", viaXml.getName());

        final G133BuiltBase2 viaMap = Beans.mapToBean(Map.of("name", "m"), G133BuiltBase2.class);
        assertEquals(G133BuiltImpl2.class, viaMap.getClass());
        assertEquals("m", viaMap.getName());
    }

    // ---- deep review 2026-10-27 G133 end ----

    public static class PrimBean {
        private char c;
        private byte b;
        private short s;
        private float f;
        private String name;

        public char getC() {
            return c;
        }

        public void setC(final char c) {
            this.c = c;
        }

        public byte getB() {
            return b;
        }

        public void setB(final byte b) {
            this.b = b;
        }

        public short getS() {
            return s;
        }

        public void setS(final short s) {
            this.s = s;
        }

        public float getF() {
            return f;
        }

        public void setF(final float f) {
            this.f = f;
        }

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }
    }

    public static class RecordStyleBean {
        private String title;

        public String title() {
            return title;
        }

        public void setTitle(final String title) {
            this.title = title;
        }

        @Override
        public String toString() {
            return "RecordStyleBean";
        }
    }

    public static class ThrowingGetterBean {
        public String getBad() {
            throw new IllegalStateException("bad getter");
        }
    }

    @SuppressWarnings("serial")
    public static class MyEntry extends AbstractMap.SimpleEntry<String, String> {
        public MyEntry() {
            super("k", "v");
        }
    }

    @Test
    public void testCheckBeanClassMapEntryReason() {
        final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> Beans.checkBeanClass(MyEntry.class));
        assertTrue(e.getMessage().contains("Map.Entry"), e.getMessage());
    }

    @Test
    public void testRegisterPropertyAccessorRejectsToString() throws Exception {
        final Method m = RecordStyleBean.class.getMethod("toString");
        final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> Beans.registerPropertyAccessor("x", m));
        assertTrue(e.getMessage().contains("'toString' is never treated as a property accessor"), e.getMessage());
    }

    @Test
    public void testGetPropNameByMethodFieldNamedAccessor() throws Exception {
        assertEquals("title", Beans.getPropNameByMethod(RecordStyleBean.class.getMethod("title")));
    }

    @SuppressWarnings("deprecation")
    @Test
    public void testGetPropNamesCollectionThatIsSet() {
        final Collection<String> exclude = new LinkedHashSet<>(Arrays.asList("c", "b", "s", "f"));
        assertEquals(Arrays.asList("name"), Beans.getPropNames(PrimBean.class, exclude));
    }

    @Test
    public void testSetPropValueByMethodPrimitiveConversions() throws Exception {
        final PrimBean bean = new PrimBean();

        Beans.setPropValue(bean, PrimBean.class.getMethod("setC", char.class), 'z');
        assertEquals('z', bean.getC());
        Beans.setPropValue(bean, PrimBean.class.getMethod("setC", char.class), "q");
        assertEquals('q', bean.getC());

        Beans.setPropValue(bean, PrimBean.class.getMethod("setB", byte.class), (byte) 3);
        assertEquals((byte) 3, bean.getB());
        Beans.setPropValue(bean, PrimBean.class.getMethod("setB", byte.class), "4");
        assertEquals((byte) 4, bean.getB());

        Beans.setPropValue(bean, PrimBean.class.getMethod("setS", short.class), (byte) 5);
        assertEquals((short) 5, bean.getS());
        Beans.setPropValue(bean, PrimBean.class.getMethod("setS", short.class), "6");
        assertEquals((short) 6, bean.getS());

        Beans.setPropValue(bean, PrimBean.class.getMethod("setF", float.class), 7);
        assertEquals(7f, bean.getF());
        Beans.setPropValue(bean, PrimBean.class.getMethod("setF", float.class), "1.5");
        assertEquals(1.5f, bean.getF());
    }

    @Test
    public void testDeepAndFlatMapUnknownSelectedProperty() {
        final PrimBean bean = new PrimBean();
        final List<String> props = Arrays.asList("name", "noSuchProp");
        assertThrows(IllegalArgumentException.class, () -> Beans.deepBeanToMap(bean, props, NamingPolicy.CAMEL_CASE, new HashMap<>()));
        assertThrows(IllegalArgumentException.class, () -> Beans.beanToFlatMap(bean, props, NamingPolicy.CAMEL_CASE, new HashMap<>()));
    }

    @Test
    public void testDeepCopyAsNullToNonBeanAndCopyNull() {
        final ArrayList<?> list = Beans.deepCopyAs(null, ArrayList.class);
        assertTrue(list.isEmpty());
        assertNull(Beans.copy((PrimBean) null, (k, v) -> true));
    }

    @Test
    public void testMergeNullSourceReturnsTarget() {
        final PrimBean target = new PrimBean();
        assertSame(target, Beans.mergeInto(null, target, true, (Set<String>) null));
        final Map<String, Object> unused = new HashMap<>();
        assertTrue(unused.isEmpty());
    }

    @Test
    public void testGetPropValueByMethodGetterThrows() throws Exception {
        final Method m = ThrowingGetterBean.class.getMethod("getBad");
        final RuntimeException e = assertThrows(RuntimeException.class, () -> Beans.getPropValue(new ThrowingGetterBean(), m));
        assertTrue(String.valueOf(e.getMessage()).contains("bad getter") || (e.getCause() != null && e.getCause().getMessage().contains("bad getter")));
    }

    public record SetPrefixedFlagRecord(boolean flag, boolean setFlag) {
    }

    @com.landawn.abacus.annotation.Entity
    public static class BarePrefixEntity {
        private String name;

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }

        public String get() {
            return "bareGet";
        }

        public boolean is() {
            return true;
        }

        public boolean has() {
            return true;
        }

        public void set(final String ignored) {
        }
    }

    @Test
    public void testAccessorDetection_SetPrefixedRecordComponentAndBarePrefixMethods() {
        assertEquals(List.of("flag", "setFlag"), Beans.getPropNameList(SetPrefixedFlagRecord.class));
        final SetPrefixedFlagRecord rec = new SetPrefixedFlagRecord(true, false);
        assertEquals(Map.of("flag", true, "setFlag", false), Beans.beanToMap(rec));
        final SetPrefixedFlagRecord roundTrip = Beans.mapToBean(Map.of("flag", false, "setFlag", true), SetPrefixedFlagRecord.class);
        assertFalse(roundTrip.flag());
        assertTrue(roundTrip.setFlag());

        assertEquals(List.of("name"), Beans.getPropNameList(BarePrefixEntity.class));
    }

    public static class PublicIntWithIncompatibleAccessorBean {
        public int value = 7;

        public String getValue() {
            return "str:" + value;
        }

        public void setValue(final String text) {
            this.value = Integer.parseInt(text) * 10;
        }
    }

    public static final class MixedPublicFieldImmutableBean {
        public int id;
        private final String label;

        public MixedPublicFieldImmutableBean(final int id, final String label) {
            this.id = id;
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    @Test
    public void testPublicField_IncompatibleAccessorAndMixedImmutableBean() {
        final PublicIntWithIncompatibleAccessorBean bean = new PublicIntWithIncompatibleAccessorBean();
        assertEquals(7, Beans.beanToMap(bean).get("value"));
        final PublicIntWithIncompatibleAccessorBean fromMap = Beans.mapToBean(Map.of("value", 9), PublicIntWithIncompatibleAccessorBean.class);
        assertEquals(9, fromMap.value);

        assertEquals(List.of("id", "label"), Beans.getPropNameList(MixedPublicFieldImmutableBean.class));
        final MixedPublicFieldImmutableBean imm = Beans.mapToBean(Map.of("id", 5, "label", "tag"), MixedPublicFieldImmutableBean.class);
        assertEquals(5, imm.id);
        assertEquals("tag", imm.getLabel());
    }

    public abstract static class AbstractBaseBuilder<T, B extends AbstractBaseBuilder<T, B>> {
        protected Number count;

        @SuppressWarnings("unchecked")
        public B count(final Number count) {
            this.count = count;
            return (B) this;
        }

        public abstract T build();
    }

    public static final class InheritedBridgeBuilderBean {
        private final Integer count;

        private InheritedBridgeBuilderBean(final Integer count) {
            this.count = count;
        }

        public Integer getCount() {
            return count;
        }

        public static void builder() {
            // Unrelated static helper with the name "builder"
        }

        public static Builder newBuilder() {
            return new Builder();
        }

        public static final class Builder extends AbstractBaseBuilder<InheritedBridgeBuilderBean, Builder> {
            @Override
            public Builder count(final Number count) {
                return count(count == null ? null : count.intValue());
            }

            public Builder count(final Integer count) {
                this.count = count;
                return this;
            }

            @Override
            public InheritedBridgeBuilderBean build() {
                return new InheritedBridgeBuilderBean((Integer) count);
            }
        }
    }

    @Test
    public void testBuilderDiscovery_InheritedBuildBridgeSetterAndFallbackFactory() {
        assertNotNull(Beans.getBuilderInfo(InheritedBridgeBuilderBean.class));
        final InheritedBridgeBuilderBean built = Beans.mapToBean(Map.of("count", "42"), InheritedBridgeBuilderBean.class);
        assertEquals(Integer.valueOf(42), built.getCount());
    }

    public static class CyclicRootNode {
        private String title;
        private CyclicChildNode child;

        public String getTitle() {
            return title;
        }

        public void setTitle(final String title) {
            this.title = title;
        }

        public CyclicChildNode getChild() {
            return child;
        }

        public void setChild(final CyclicChildNode child) {
            this.child = child;
        }
    }

    public static class CyclicChildNode {
        private CyclicRootNode parent;

        public CyclicRootNode getParent() {
            return parent;
        }

        public void setParent(final CyclicRootNode parent) {
            this.parent = parent;
        }
    }

    @Test
    public void testRootCycleGuard_SelectedDeepFlatAndBeanMapBuilder() {
        final CyclicRootNode root = new CyclicRootNode();
        root.setTitle("root");
        final CyclicChildNode child = new CyclicChildNode();
        root.setChild(child);
        child.setParent(root);

        assertThrows(IllegalArgumentException.class, () -> Beans.deepBeanToMap(root, List.of("child")));
        assertThrows(IllegalArgumentException.class, () -> Beans.deepBeanToMap(root, List.of("child"), new HashMap<>()));
        assertThrows(IllegalArgumentException.class, () -> Beans.beanToFlatMap(root, List.of("child")));
        assertThrows(IllegalArgumentException.class, () -> Beans.beanToFlatMap(root, List.of("child"), new HashMap<>()));
        assertThrows(IllegalArgumentException.class, () -> Beans.mapBuilder(root).skipNulls().deep().toMap());
        assertThrows(IllegalArgumentException.class, () -> Beans.mapBuilder(root).skipNulls().flat().toMap());
        assertThrows(IllegalArgumentException.class, () -> Beans.mapBuilder(root).select("child").deep().toMap());
        assertThrows(IllegalArgumentException.class, () -> Beans.mapBuilder(root).select("child").flat().toMap());

        // Thread-local visited set must be clean after all cycle rejections
        assertEquals(Map.of("name", "clean", "age", 1), Beans.deepBeanToMap(new SimpleBean("clean", 1)));
    }

    @Test
    public void testBeanToMapValidation_BeforeMapSupplierAndOutputMutation() {
        assertThrows(IllegalArgumentException.class, () -> Beans.beanToMap("notABean", false, null, NamingPolicy.CAMEL_CASE, size -> null));
        assertThrows(IllegalArgumentException.class, () -> Beans.deepBeanToMap("notABean", false, null, NamingPolicy.CAMEL_CASE, size -> null));
        assertThrows(IllegalArgumentException.class, () -> Beans.beanToFlatMap("notABean", false, null, NamingPolicy.CAMEL_CASE, size -> null));
        assertThrows(IllegalArgumentException.class, () -> Beans.mapBuilder("notABean").toMap(size -> null));

        final SimpleBean valid = new SimpleBean("John", 25);
        final List<String> badSelection = Arrays.asList("name", "noSuchProperty");
        final AtomicInteger supplierCalls = new AtomicInteger();

        assertThrows(IllegalArgumentException.class, () -> Beans.beanToMap(valid, badSelection, NamingPolicy.CAMEL_CASE, size -> {
            supplierCalls.incrementAndGet();
            return new HashMap<>();
        }));
        assertThrows(IllegalArgumentException.class, () -> Beans.deepBeanToMap(valid, badSelection, NamingPolicy.CAMEL_CASE, size -> {
            supplierCalls.incrementAndGet();
            return new HashMap<>();
        }));
        assertThrows(IllegalArgumentException.class, () -> Beans.beanToFlatMap(valid, badSelection, NamingPolicy.CAMEL_CASE, size -> {
            supplierCalls.incrementAndGet();
            return new HashMap<>();
        }));
        assertThrows(IllegalArgumentException.class, () -> Beans.mapBuilder(valid).select(badSelection).toMap(size -> {
            supplierCalls.incrementAndGet();
            return new HashMap<>();
        }));
        assertEquals(0, supplierCalls.get());

        final Map<String, Object> existing = new HashMap<>();
        existing.put("keep", 1);
        assertThrows(IllegalArgumentException.class, () -> Beans.beanToMap(valid, badSelection, existing));
        assertThrows(IllegalArgumentException.class, () -> Beans.deepBeanToMap(valid, badSelection, existing));
        assertThrows(IllegalArgumentException.class, () -> Beans.beanToFlatMap(valid, badSelection, existing));
        assertThrows(IllegalArgumentException.class, () -> Beans.mapBuilder(valid).select(badSelection).into(existing));
        assertEquals(Map.of("keep", 1), existing);
    }

    public static class GenericHolderBean<T> {
        private T item;

        public T getItem() {
            return item;
        }

        public void setItem(final T item) {
            this.item = item;
        }
    }

    @SuppressWarnings("unused")
    private GenericHolderBean<Integer> parameterizedHolderField;

    @Test
    public void testGetBeanInfo_ParameterizedTypePreservesGenericArgument() throws Exception {
        final Field field = BeansTest.class.getDeclaredField("parameterizedHolderField");
        final com.landawn.abacus.parser.ParserUtil.BeanInfo beanInfo = Beans.getBeanInfo(field.getGenericType());
        assertEquals(Integer.class, beanInfo.getPropInfo("item").clazz);
    }

    public abstract static class AbstractAllArgsRandomBean {
        private final String name;

        public AbstractAllArgsRandomBean(final String name) {
            this.name = name;
        }

        public String getName() {
            return name;
        }
    }

    @Test
    public void testNewRandomBean_AbstractClassWithoutBuilderThrowsUnsupportedOperationException() {
        assertThrows(UnsupportedOperationException.class, () -> Beans.newRandomBean(AbstractAllArgsRandomBean.class));
        assertThrows(UnsupportedOperationException.class, () -> Beans.newRandomBean(AbstractAllArgsRandomBean.class, List.of("name")));
        assertThrows(UnsupportedOperationException.class, () -> Beans.newRandomBeanList(AbstractAllArgsRandomBean.class, 1));
        assertThrows(UnsupportedOperationException.class, () -> Beans.newRandomBeanList(AbstractAllArgsRandomBean.class, List.of("name"), 1));
        assertTrue(Beans.newRandomBeanList(AbstractAllArgsRandomBean.class, 0).isEmpty());
        assertTrue(Beans.newRandomBeanList(AbstractAllArgsRandomBean.class, List.of("name"), 0).isEmpty());
    }

    public static class InlinePoolProbeBean {
        private String code;

        public String getCode() {
            return code;
        }

        public void setCode(final String code) {
            this.code = code;
        }
    }

    @Test
    public void testGetPropValue_NonDottedMissSkipsInlineMethodPool() throws Exception {
        final InlinePoolProbeBean probe = new InlinePoolProbeBean();
        assertNull(Beans.getPropValue(probe, "missingSimpleProp", true));
        assertFalse(Beans.getPropValueIfPresent(probe, "missingSimpleProp").isPresent());

        final Field poolField = Beans.class.getDeclaredField("beanInlinePropGetMethodPool");
        poolField.setAccessible(true);
        final Object pool = poolField.get(null);
        final Method containsKey = pool.getClass().getDeclaredMethod("containsKey", Class.class);
        containsKey.setAccessible(true);
        assertFalse((Boolean) containsKey.invoke(pool, InlinePoolProbeBean.class));
    }

    static abstract class PackagePrivateBaseBuilder<T> {
        protected String name;

        public PackagePrivateBaseBuilder<T> name(final String name) {
            this.name = name;
            return this;
        }

        public T build() {
            return doBuild();
        }

        protected abstract T doBuild();
    }

    public static final class VisibilityBridgeBuilderBean {
        private final String name;

        VisibilityBridgeBuilderBean(final String name) {
            this.name = name;
        }

        public String getName() {
            return name;
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder extends PackagePrivateConcreteBuilder {
        }
    }

    static class PackagePrivateConcreteBuilder {
        private String name;

        public PackagePrivateConcreteBuilder name(final String name) {
            this.name = name;
            return this;
        }

        public VisibilityBridgeBuilderBean build() {
            return new VisibilityBridgeBuilderBean(name);
        }
    }

    public static final class CovariantGenericBuilderBean {
        private final String name;

        CovariantGenericBuilderBean(final String name) {
            this.name = name;
        }

        public String getName() {
            return name;
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder extends PackagePrivateBaseBuilder<CovariantGenericBuilderBean> {
            @Override
            public CovariantGenericBuilderBean build() {
                return doBuild();
            }

            @Override
            protected CovariantGenericBuilderBean doBuild() {
                return new CovariantGenericBuilderBean(name);
            }
        }
    }

    @Test
    public void testGetBuilderInfo_VisibilityBridgeBuildMethod() throws Exception {
        // Public Builder inherits public build() from package-private superclass, so javac emits only a visibility bridge.
        assertTrue(VisibilityBridgeBuilderBean.Builder.class.getMethod("build").isBridge());

        final Beans.BuilderInfo info = Beans.getBuilderInfo(VisibilityBridgeBuilderBean.class);
        assertNotNull(info);
        assertEquals(VisibilityBridgeBuilderBean.Builder.class, info.builderClass());

        final VisibilityBridgeBuilderBean built = Beans.mapToBean(Map.of("name", "Alice"), VisibilityBridgeBuilderBean.class);
        assertEquals("Alice", built.getName());

        // When a non-bridge covariant override coexists with a generic bridge, builder detection still works cleanly.
        final Beans.BuilderInfo covariantInfo = Beans.getBuilderInfo(CovariantGenericBuilderBean.class);
        assertNotNull(covariantInfo);
        final CovariantGenericBuilderBean covariantBuilt = Beans.mapToBean(Map.of("name", "Bob"), CovariantGenericBuilderBean.class);
        assertEquals("Bob", covariantBuilt.getName());
    }

    public static class PublicNameBase {
        public String name;
    }

    public static class AccessorOverPublicNameSub extends PublicNameBase {
        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = "S:" + name;
        }
    }

    @com.landawn.abacus.annotation.AccessFieldByMethod
    public static class AccessorModeOverPublicNameSub extends PublicNameBase {
        public String getName() {
            return name == null ? null : "G:" + name;
        }

        public void setName(final String name) {
            this.name = "S:" + name;
        }
    }

    public static class ShadowingNameSub extends PublicNameBase {
        private String name;

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }
    }

    public static class IncompatibleAccessorOverPublicIntSub extends PublicIntWithIncompatibleAccessorBean {
        @Override
        public String getValue() {
            return "sub:" + value;
        }
    }

    // A bare public field of a superclass must not hide a compatible getter/setter declared by a subclass (regression of the
    // propFieldMap guard): the subclass accessors stay the property's accessors, in field mode and in @AccessFieldByMethod mode.
    @Test
    public void testSuperclassPublicField_doesNotHideCompatibleSubclassAccessors() throws Exception {
        assertEquals(AccessorOverPublicNameSub.class.getMethod("getName"), Beans.getPropGetter(AccessorOverPublicNameSub.class, "name"));
        assertEquals(AccessorOverPublicNameSub.class.getMethod("setName", String.class), Beans.getPropSetter(AccessorOverPublicNameSub.class, "name"));
        assertEquals(List.of("name"), Beans.getPropNameList(AccessorOverPublicNameSub.class));

        final AccessorModeOverPublicNameSub accessorMode = Beans.mapToBean(Map.of("name", "x"), AccessorModeOverPublicNameSub.class);
        assertEquals("S:x", accessorMode.name);
        assertEquals("G:S:x", Beans.beanToMap(accessorMode).get("name"));
        assertEquals("G:S:x", Beans.getPropValue(accessorMode, "name"));

        // A subclass field that shadows the inherited one is the property's backing field, as in Java.
        final ShadowingNameSub shadow = Beans.mapToBean(Map.of("name", "y"), ShadowingNameSub.class);
        assertEquals("y", shadow.getName());
        assertNull(((PublicNameBase) shadow).name);
        assertEquals(ShadowingNameSub.class.getMethod("getName"), Beans.getPropGetter(ShadowingNameSub.class, "name"));

        // An INCOMPATIBLE subclass accessor is still not fused with the inherited bare field.
        final IncompatibleAccessorOverPublicIntSub incompatible = new IncompatibleAccessorOverPublicIntSub();
        assertEquals(7, Beans.beanToMap(incompatible).get("value"));
        assertEquals(9, Beans.mapToBean(Map.of("value", 9), IncompatibleAccessorOverPublicIntSub.class).value);
    }

    public static class BareShadowingNameSub extends PublicNameBase {
        public String name;
    }

    public static class PublicIntValueBase {
        public int value = 7;
    }

    public static class BareShadowingStringValueSub extends PublicIntValueBase {
        public String value;
    }

    // A subclass's bare public field that shadows an inherited bare public field of the same name is the property's backing
    // field (as before the propFieldMap guard): the subclass field is read and written, the hidden superclass field is not.
    @Test
    public void testBarePublicField_subclassFieldShadowsInheritedBareField_sameType() throws Exception {
        assertEquals(BareShadowingNameSub.class.getDeclaredField("name"), Beans.getPropField(BareShadowingNameSub.class, "name"));
        assertEquals(List.of("name"), Beans.getPropNameList(BareShadowingNameSub.class));
        assertNull(Beans.getPropGetter(BareShadowingNameSub.class, "name"));

        final BareShadowingNameSub fromMap = Beans.mapToBean(Map.of("name", "y"), BareShadowingNameSub.class);
        assertEquals("y", fromMap.name);
        assertNull(((PublicNameBase) fromMap).name);

        final BareShadowingNameSub bean = new BareShadowingNameSub();
        ((PublicNameBase) bean).name = "base";
        Beans.setPropValue(bean, "name", "sub");
        assertEquals("sub", bean.name);
        assertEquals("base", ((PublicNameBase) bean).name);
        assertEquals("sub", Beans.getPropValue(bean, "name"));
        assertEquals(Map.of("name", "sub"), Beans.beanToMap(bean));

        // The superclass itself is unaffected.
        assertEquals(PublicNameBase.class.getDeclaredField("name"), Beans.getPropField(PublicNameBase.class, "name"));
    }

    @Test
    public void testBarePublicField_subclassFieldShadowsInheritedBareField_differentType() throws Exception {
        assertEquals(BareShadowingStringValueSub.class.getDeclaredField("value"), Beans.getPropField(BareShadowingStringValueSub.class, "value"));
        assertEquals(List.of("value"), Beans.getPropNameList(BareShadowingStringValueSub.class));

        final BareShadowingStringValueSub fromMap = Beans.mapToBean(Map.of("value", "y"), BareShadowingStringValueSub.class);
        assertEquals("y", fromMap.value);
        assertEquals(7, ((PublicIntValueBase) fromMap).value);

        final BareShadowingStringValueSub bean = new BareShadowingStringValueSub();
        Beans.setPropValue(bean, "value", "sub");
        assertEquals("sub", bean.value);
        assertEquals(7, ((PublicIntValueBase) bean).value);
        assertEquals("sub", Beans.getPropValue(bean, "value"));
        assertEquals(Map.of("value", "sub"), Beans.beanToMap(bean));

        assertEquals(PublicIntValueBase.class.getDeclaredField("value"), Beans.getPropField(PublicIntValueBase.class, "value"));
        assertEquals(7, Beans.beanToMap(new PublicIntValueBase()).get("value"));
    }

    public static final class ImmutableWithUnrelatedPublicFieldBean {
        private final int x;
        public String note;

        public ImmutableWithUnrelatedPublicFieldBean(final int x) {
            this.x = x;
        }

        public int getX() {
            return x;
        }
    }

    // An immutable bean whose constructor takes only its getter-backed fields stays immutable even when it also has an
    // unrelated public mutable field: its getter-only property must not disappear.
    @Test
    public void testImmutableBeanWithUnrelatedPublicMutableField_keepsGetterOnlyProperty() {
        assertEquals(List.of("x", "note"), Beans.getPropNameList(ImmutableWithUnrelatedPublicFieldBean.class));

        final ImmutableWithUnrelatedPublicFieldBean bean = new ImmutableWithUnrelatedPublicFieldBean(3);
        assertEquals(3, Beans.beanToMap(bean).get("x"));
        assertEquals(3, (Integer) Beans.getPropValue(bean, "x"));

        // The mixed form (constructor over a bare public field plus a getter-backed one) is still recognised.
        assertEquals(List.of("id", "label"), Beans.getPropNameList(MixedPublicFieldImmutableBean.class));
    }

    public static class Member {
        private String name;

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }
    }

    // A bean whose simple class name ("Team") equals, ignoring case, a property ("team") that is a collection of beans.
    public static class Team {
        private String name;
        private List<Member> team;

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }

        public List<Member> getTeam() {
            return team;
        }

        public void setTeam(final List<Member> team) {
            this.team = team;
        }
    }

    // Control: same shape, but the collection-of-bean property does not share the class's simple name.
    public static class Squad {
        private String name;
        private List<Member> members;

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }

        public List<Member> getMembers() {
            return members;
        }

        public void setMembers(final List<Member> members) {
            this.members = members;
        }
    }

    // "team.name" / "Team.name" on Team: the head "team" is a List<Member> property and "name" resolves on Member, so the
    // dotted spelling is a nested path through the collection (as in ParserUtil.BeanInfo), not the class-qualified alias of
    // Team.name - the single-property lookups return null instead of Team's own accessor (r141 returned getName).
    @Test
    public void testGetPropAccessor_dottedNameThroughCollectionOfBeansProperty_isNestedPathNotQualifiedAlias() {
        assertNull(Beans.getPropGetter(Team.class, "team.name"));
        assertNull(Beans.getPropGetter(Team.class, "Team.name"));
        assertNull(Beans.getPropSetter(Team.class, "team.name"));
        assertNull(Beans.getPropSetter(Team.class, "Team.name"));
        assertNull(Beans.getPropField(Team.class, "team.name"));
        assertNull(Beans.getPropField(Team.class, "Team.name"));

        // the plain name and the collection property itself still resolve
        assertEquals("getName", Beans.getPropGetter(Team.class, "name").getName());
        assertEquals("getTeam", Beans.getPropGetter(Team.class, "team").getName());
    }

    @Test
    public void testGetPropAccessor_classQualifiedAliasWithoutCollidingCollectionProperty_stillResolves() {
        assertEquals("getName", Beans.getPropGetter(Squad.class, "Squad.name").getName());
        assertEquals("getName", Beans.getPropGetter(Squad.class, "squad.name").getName());
        assertEquals("setName", Beans.getPropSetter(Squad.class, "Squad.name").getName());
        assertEquals("name", Beans.getPropField(Squad.class, "Squad.name").getName());
    }

    public static class BoxedAccessorOverPublicIntBean {
        public int value;
        protected Integer boxed = 7;

        public Integer getValue() {
            return boxed;
        }

        public void setValue(final Integer value) {
            this.boxed = value * 10;
        }
    }

    @com.landawn.abacus.annotation.AccessFieldByMethod
    public static class BoxedAccessorModeOverPublicIntBean {
        public int value;
        protected Integer boxed = 7;

        public Integer getValue() {
            return boxed;
        }

        public void setValue(final Integer value) {
            this.boxed = value * 10;
        }
    }

    public static class PublicItemsBase {
        public Collection<String> items = new ArrayList<>();
    }

    public static class NarrowerAccessorOverPublicItemsSub extends PublicItemsBase {
        protected List<String> mine = new ArrayList<>(List.of("x"));

        public List<String> getItems() {
            return mine;
        }

        public void setItems(final List<String> items) {
            this.mine = items;
        }
    }

    @com.landawn.abacus.annotation.AccessFieldByMethod
    public static class NarrowerAccessorModeOverPublicItemsSub extends PublicItemsBase {
        protected List<String> mine = new ArrayList<>(List.of("x"));

        public List<String> getItems() {
            return mine;
        }

        public void setItems(final List<String> items) {
            this.mine = items;
        }
    }

    public static class UnrelatedCollectionAccessorOverPublicListBean {
        public List<String> items = new ArrayList<>(List.of("f"));

        public Set<String> getItems() {
            return Set.of("g");
        }

        public void setItems(final Set<String> items) {
            this.items = new ArrayList<>(List.of("set"));
        }
    }

    public static class PrimitiveArrayField {
        public int[] ids = { 1 };
        private Integer[] other = { 2 };

        public Integer[] getIds() {
            return other;
        }

        public void setIds(final Integer[] ids) {
            other = ids;
        }
    }

    @AccessFieldByMethod
    public static class ArrayByMethod extends PrimitiveArrayField {
    }

    @Test
    public void primitiveArrayFieldDoesNotClaimTheBoxedArrayAccessors() {
        final PrimitiveArrayField field = new PrimitiveArrayField();
        assertNull(Beans.getPropGetter(PrimitiveArrayField.class, "ids"));
        assertNull(Beans.getPropSetter(PrimitiveArrayField.class, "ids"));
        assertSame(field.ids, Beans.getPropValue(field, "ids"));

        final ArrayByMethod methods = new ArrayByMethod();
        final Integer[] values = { 3 };
        Beans.setPropValue(methods, "ids", values);
        assertSame(values, Beans.getPropValue(methods, "ids"));
        assertArrayEquals(new int[] { 1 }, methods.ids);
    }

    // Regression of the isClaimedByIncompatibleBareField guard: a boxed getter/setter over a primitive public field is
    // compatible with it (int vs Integer), so the accessors are still found. In field mode the field stays the storage.
    @Test
    public void testPublicPrimitiveField_boxedAccessorsStayPaired_fieldMode() throws Exception {
        final Class<BoxedAccessorOverPublicIntBean> cls = BoxedAccessorOverPublicIntBean.class;
        assertEquals(cls.getMethod("getValue"), Beans.getPropGetter(cls, "value"));
        assertEquals(cls.getMethod("setValue", Integer.class), Beans.getPropSetter(cls, "value"));
        assertEquals(cls.getDeclaredField("value"), Beans.getPropField(cls, "value"));
        assertEquals(List.of("value"), Beans.getPropNameList(cls));

        final BoxedAccessorOverPublicIntBean bean = new BoxedAccessorOverPublicIntBean();
        bean.value = 3;
        assertEquals(Integer.valueOf(3), Beans.<Integer> getPropValue(bean, "value"));
        Beans.setPropValue(bean, "value", 5);
        assertEquals(5, bean.value);
        assertEquals(Integer.valueOf(7), bean.boxed);
        assertEquals(Map.of("value", 5), Beans.beanToMap(bean));

        final BoxedAccessorOverPublicIntBean fromMap = Beans.mapToBean(Beans.beanToMap(bean), cls);
        assertEquals(5, fromMap.value);
        assertEquals(Integer.valueOf(7), fromMap.boxed);
    }

    // Same bean shape under @AccessFieldByMethod: the boxed accessors are the property's accessors. Before the fix
    // getPropValue/beanToMap threw NullPointerException, setPropValue reported a read-only property and mapToBean dropped the value.
    @Test
    public void testPublicPrimitiveField_boxedAccessorsStayPaired_accessorMode() throws Exception {
        final Class<BoxedAccessorModeOverPublicIntBean> cls = BoxedAccessorModeOverPublicIntBean.class;
        assertEquals(cls.getMethod("getValue"), Beans.getPropGetter(cls, "value"));
        assertEquals(cls.getMethod("setValue", Integer.class), Beans.getPropSetter(cls, "value"));
        assertEquals(List.of("value"), Beans.getPropNameList(cls));

        final BoxedAccessorModeOverPublicIntBean bean = new BoxedAccessorModeOverPublicIntBean();
        bean.value = 3;
        assertEquals(Integer.valueOf(7), Beans.<Integer> getPropValue(bean, "value"));
        Beans.setPropValue(bean, "value", 5);
        assertEquals(3, bean.value);
        assertEquals(Integer.valueOf(50), bean.boxed);
        assertEquals(Map.of("value", 50), Beans.beanToMap(bean));

        final BoxedAccessorModeOverPublicIntBean fromMap = Beans.mapToBean(Map.of("value", 4), cls);
        assertEquals(0, fromMap.value);
        assertEquals(Integer.valueOf(40), fromMap.boxed);
        assertEquals(Map.of("value", 40), Beans.beanToMap(fromMap));
    }

    // Regression of the isClaimedByIncompatibleBareField guard: a subclass accessor of a NARROWER type than the inherited
    // public field (Collection field, List accessors) is compatible with it. In field mode the field stays the storage.
    @Test
    public void testInheritedPublicField_narrowerSubclassAccessorsStayPaired_fieldMode() throws Exception {
        final Class<NarrowerAccessorOverPublicItemsSub> cls = NarrowerAccessorOverPublicItemsSub.class;
        assertEquals(cls.getMethod("getItems"), Beans.getPropGetter(cls, "items"));
        assertEquals(cls.getMethod("setItems", List.class), Beans.getPropSetter(cls, "items"));
        assertEquals(PublicItemsBase.class.getDeclaredField("items"), Beans.getPropField(cls, "items"));
        assertEquals(List.of("items"), Beans.getPropNameList(cls));

        final NarrowerAccessorOverPublicItemsSub bean = new NarrowerAccessorOverPublicItemsSub();
        assertEquals(List.of(), Beans.getPropValue(bean, "items"));
        Beans.setPropValue(bean, "items", new ArrayList<>(List.of("a")));
        assertEquals(List.of("a"), bean.items);
        assertEquals(List.of("x"), bean.mine);
        assertEquals(Map.of("items", List.of("a")), Beans.beanToMap(bean));

        final NarrowerAccessorOverPublicItemsSub fromMap = Beans.mapToBean(Beans.beanToMap(bean), cls);
        assertEquals(List.of("a"), fromMap.items);
        assertEquals(List.of("x"), fromMap.mine);
    }

    // Same hierarchy under @AccessFieldByMethod: the narrower subclass accessors are the property's accessors.
    @Test
    public void testInheritedPublicField_narrowerSubclassAccessorsStayPaired_accessorMode() throws Exception {
        final Class<NarrowerAccessorModeOverPublicItemsSub> cls = NarrowerAccessorModeOverPublicItemsSub.class;
        assertEquals(cls.getMethod("getItems"), Beans.getPropGetter(cls, "items"));
        assertEquals(cls.getMethod("setItems", List.class), Beans.getPropSetter(cls, "items"));
        assertEquals(List.of("items"), Beans.getPropNameList(cls));

        final NarrowerAccessorModeOverPublicItemsSub bean = new NarrowerAccessorModeOverPublicItemsSub();
        assertEquals(List.of("x"), Beans.getPropValue(bean, "items"));
        Beans.setPropValue(bean, "items", new ArrayList<>(List.of("a")));
        assertEquals(List.of("a"), bean.mine);
        assertEquals(List.of(), bean.items);
        assertEquals(Map.of("items", List.of("a")), Beans.beanToMap(bean));

        final NarrowerAccessorModeOverPublicItemsSub fromMap = Beans.mapToBean(Beans.beanToMap(bean), cls);
        assertEquals(List.of("a"), fromMap.mine);
        assertEquals(List.of(), fromMap.items);

        // The superclass on its own is still a bare-field property.
        assertNull(Beans.getPropGetter(PublicItemsBase.class, "items"));
        assertEquals(PublicItemsBase.class.getDeclaredField("items"), Beans.getPropField(PublicItemsBase.class, "items"));
    }

    // Accessors of an UNRELATED type (neither assignable from the other once primitives are wrapped) are still not fused
    // with the bare public field: int vs String (existing beans above) and List vs Set.
    @Test
    public void testPublicField_unrelatedAccessorTypeIsStillNotFused() throws Exception {
        assertNull(Beans.getPropGetter(PublicIntWithIncompatibleAccessorBean.class, "value"));
        assertNull(Beans.getPropSetter(PublicIntWithIncompatibleAccessorBean.class, "value"));
        assertNull(Beans.getPropGetter(IncompatibleAccessorOverPublicIntSub.class, "value"));

        final Class<UnrelatedCollectionAccessorOverPublicListBean> cls = UnrelatedCollectionAccessorOverPublicListBean.class;
        assertNull(Beans.getPropGetter(cls, "items"));
        assertNull(Beans.getPropSetter(cls, "items"));
        assertEquals(cls.getDeclaredField("items"), Beans.getPropField(cls, "items"));

        final UnrelatedCollectionAccessorOverPublicListBean bean = new UnrelatedCollectionAccessorOverPublicListBean();
        assertEquals(Map.of("items", List.of("f")), Beans.beanToMap(bean));
        Beans.setPropValue(bean, "items", new ArrayList<>(List.of("a")));
        assertEquals(List.of("a"), bean.items);
        assertEquals(List.of("b"), Beans.mapToBean(Map.of("items", List.of("b")), cls).items);
    }

    // ---- isClaimedByIncompatibleBareField: numeric primitive/wrapper pairs and @AccessFieldByMethod ----

    public static class WideningAccessorOverPublicIntBean {
        public int count = 1;

        public long getCount() {
            return count * 10L;
        }

        public void setCount(final long count) {
            this.count = (int) (count / 10);
        }
    }

    @com.landawn.abacus.annotation.AccessFieldByMethod
    public static class WideningAccessorModeOverPublicIntBean {
        public int count = 1;

        public long getCount() {
            return count * 10L;
        }

        public void setCount(final long count) {
            this.count = (int) (count / 10);
        }
    }

    public static class WideningAccessorOverAnnotatedPublicIntBean {
        @com.landawn.abacus.annotation.AccessFieldByMethod
        public int count = 1;

        public long getCount() {
            return count * 10L;
        }

        public void setCount(final long count) {
            this.count = (int) (count / 10);
        }
    }

    public static class PrimitiveAccessorOverPublicIntegerBean {
        public Integer value = 1;
        protected int seen = 7;

        public int getValue() {
            return seen;
        }

        public void setValue(final int value) {
            this.seen = value * 10;
        }
    }

    @com.landawn.abacus.annotation.AccessFieldByMethod
    public static class PrimitiveAccessorModeOverPublicIntegerBean extends PrimitiveAccessorOverPublicIntegerBean {
    }

    public static class PublicListBase {
        public List<String> items = new ArrayList<>(List.of("f"));
    }

    public static class WiderAccessorOverPublicListSub extends PublicListBase {
        protected Collection<String> mine = new ArrayList<>(List.of("g"));

        public Collection<String> getItems() {
            return mine;
        }

        public void setItems(final Collection<String> items) {
            this.mine = items;
        }
    }

    @com.landawn.abacus.annotation.AccessFieldByMethod
    public static class WiderAccessorModeOverPublicListSub extends WiderAccessorOverPublicListSub {
    }

    @com.landawn.abacus.annotation.AccessFieldByMethod
    public static class UnrelatedAccessorModeOverPublicIntBean {
        public int value = 1;
        protected String text = "g";

        public String getValue() {
            return text;
        }

        public void setValue(final String value) {
            this.text = value;
        }
    }

    public static class GetterLevelAccessorModeOverPublicIntBean {
        public int count = 1;
        protected long seen = -1;

        @com.landawn.abacus.annotation.AccessFieldByMethod
        public long getCount() {
            return 20L;
        }

        public void setCount(final long count) {
            this.seen = count;
        }
    }

    public static class SetterLevelUnrelatedAccessorModeOverPublicIntBean {
        public int value = 1;
        protected String text = "g";

        public String getValue() {
            return text;
        }

        @com.landawn.abacus.annotation.AccessFieldByMethod
        public void setValue(final String value) {
            this.text = value;
        }
    }

    // A getter/setter of another numeric primitive type (int field, long accessors) is related to the bare public field
    // and stays the property's accessor pair, as in r141. In field mode the field is still the storage.
    @Test
    public void testPublicIntField_wideningAccessorsStayPaired_fieldMode() throws Exception {
        final Class<WideningAccessorOverPublicIntBean> cls = WideningAccessorOverPublicIntBean.class;
        assertEquals(cls.getMethod("getCount"), Beans.getPropGetter(cls, "count"));
        assertEquals(cls.getMethod("setCount", long.class), Beans.getPropSetter(cls, "count"));
        assertEquals(cls.getDeclaredField("count"), Beans.getPropField(cls, "count"));
        assertEquals(List.of("count"), Beans.getPropNameList(cls));

        final WideningAccessorOverPublicIntBean bean = new WideningAccessorOverPublicIntBean();
        assertEquals(Integer.valueOf(1), Beans.<Object> getPropValue(bean, "count"));
        Beans.setPropValue(bean, "count", 5);
        assertEquals(5, bean.count);
        assertEquals(Map.of("count", 5), Beans.beanToMap(bean));
        assertEquals(6, Beans.mapToBean(Map.of("count", 6), cls).count);
        assertEquals("{\"count\": 5}", N.toJson(bean));
    }

    // Same shape with @AccessFieldByMethod on the class: every operation goes through the long accessors, as in r141.
    // Without the numeric rule the getter was dropped and getPropValue/beanToMap/mapToBean/N.toJson threw
    // NullPointerException while setPropValue reported a read-only property.
    @Test
    public void testPublicIntField_wideningAccessorsStayPaired_classLevelAccessFieldByMethod() throws Exception {
        final Class<WideningAccessorModeOverPublicIntBean> cls = WideningAccessorModeOverPublicIntBean.class;
        assertEquals(cls.getMethod("getCount"), Beans.getPropGetter(cls, "count"));
        assertEquals(cls.getMethod("setCount", long.class), Beans.getPropSetter(cls, "count"));
        assertEquals(List.of("count"), Beans.getPropNameList(cls));

        final WideningAccessorModeOverPublicIntBean bean = new WideningAccessorModeOverPublicIntBean();
        assertEquals(Long.valueOf(10), Beans.<Object> getPropValue(bean, "count"));
        Beans.setPropValue(bean, "count", 50L);
        assertEquals(5, bean.count);
        assertEquals(Map.of("count", 50L), Beans.beanToMap(bean));
        assertEquals(7, Beans.mapToBean(Map.of("count", 70L), cls).count);
        assertEquals("{\"count\": 50}", N.toJson(bean));
    }

    // Same shape with @AccessFieldByMethod on the public field only.
    @Test
    public void testPublicIntField_wideningAccessorsStayPaired_fieldLevelAccessFieldByMethod() throws Exception {
        final Class<WideningAccessorOverAnnotatedPublicIntBean> cls = WideningAccessorOverAnnotatedPublicIntBean.class;
        assertEquals(cls.getMethod("getCount"), Beans.getPropGetter(cls, "count"));
        assertEquals(cls.getMethod("setCount", long.class), Beans.getPropSetter(cls, "count"));
        assertEquals(List.of("count"), Beans.getPropNameList(cls));

        final WideningAccessorOverAnnotatedPublicIntBean bean = new WideningAccessorOverAnnotatedPublicIntBean();
        assertEquals(Long.valueOf(10), Beans.<Object> getPropValue(bean, "count"));
        Beans.setPropValue(bean, "count", 50L);
        assertEquals(5, bean.count);
        assertEquals(Map.of("count", 50L), Beans.beanToMap(bean));
        assertEquals(7, Beans.mapToBean(Map.of("count", 70L), cls).count);
        assertEquals("{\"count\": 50}", N.toJson(bean));
    }

    // Reverse of the boxed-accessor case: an Integer public field with int accessors, in field mode and under
    // @AccessFieldByMethod.
    @Test
    public void testPublicIntegerField_primitiveAccessorsStayPaired() throws Exception {
        final Class<PrimitiveAccessorOverPublicIntegerBean> cls = PrimitiveAccessorOverPublicIntegerBean.class;
        assertEquals(cls.getMethod("getValue"), Beans.getPropGetter(cls, "value"));
        assertEquals(cls.getMethod("setValue", int.class), Beans.getPropSetter(cls, "value"));
        assertEquals(cls.getDeclaredField("value"), Beans.getPropField(cls, "value"));

        final PrimitiveAccessorOverPublicIntegerBean bean = new PrimitiveAccessorOverPublicIntegerBean();
        assertEquals(Integer.valueOf(1), Beans.<Integer> getPropValue(bean, "value"));
        Beans.setPropValue(bean, "value", 5);
        assertEquals(Integer.valueOf(5), bean.value);
        assertEquals(7, bean.seen);
        assertEquals(Map.of("value", 5), Beans.beanToMap(bean));
        assertEquals(Integer.valueOf(6), Beans.mapToBean(Map.of("value", 6), cls).value);
        assertEquals("{\"value\": 5}", N.toJson(bean));

        final Class<PrimitiveAccessorModeOverPublicIntegerBean> modeCls = PrimitiveAccessorModeOverPublicIntegerBean.class;
        assertEquals(cls.getMethod("getValue"), Beans.getPropGetter(modeCls, "value"));
        assertEquals(cls.getMethod("setValue", int.class), Beans.getPropSetter(modeCls, "value"));

        final PrimitiveAccessorModeOverPublicIntegerBean modeBean = new PrimitiveAccessorModeOverPublicIntegerBean();
        assertEquals(Integer.valueOf(7), Beans.<Integer> getPropValue(modeBean, "value"));
        Beans.setPropValue(modeBean, "value", 5);
        assertEquals(Integer.valueOf(1), modeBean.value);
        assertEquals(50, modeBean.seen);
        assertEquals(Map.of("value", 50), Beans.beanToMap(modeBean));
        assertEquals(60, Beans.mapToBean(Map.of("value", 6), modeCls).seen);
        assertEquals("{\"value\": 50}", N.toJson(modeBean));
    }

    // Reverse of the narrower-accessor case: an inherited List public field with WIDER Collection accessors in the
    // subclass, in field mode and under @AccessFieldByMethod.
    @Test
    public void testInheritedPublicField_widerSubclassAccessorsStayPaired() throws Exception {
        final Class<WiderAccessorOverPublicListSub> cls = WiderAccessorOverPublicListSub.class;
        assertEquals(cls.getMethod("getItems"), Beans.getPropGetter(cls, "items"));
        assertEquals(cls.getMethod("setItems", Collection.class), Beans.getPropSetter(cls, "items"));
        assertEquals(PublicListBase.class.getDeclaredField("items"), Beans.getPropField(cls, "items"));

        final WiderAccessorOverPublicListSub bean = new WiderAccessorOverPublicListSub();
        assertEquals(List.of("f"), Beans.getPropValue(bean, "items"));
        Beans.setPropValue(bean, "items", new ArrayList<>(List.of("a")));
        assertEquals(List.of("a"), bean.items);
        assertEquals(List.of("g"), bean.mine);
        assertEquals(Map.of("items", List.of("a")), Beans.beanToMap(bean));
        assertEquals(List.of("b"), Beans.mapToBean(Map.of("items", new ArrayList<>(List.of("b"))), cls).items);
        assertEquals("{\"items\": [\"a\"]}", N.toJson(bean));

        final Class<WiderAccessorModeOverPublicListSub> modeCls = WiderAccessorModeOverPublicListSub.class;
        assertEquals(cls.getMethod("getItems"), Beans.getPropGetter(modeCls, "items"));
        assertEquals(cls.getMethod("setItems", Collection.class), Beans.getPropSetter(modeCls, "items"));

        final WiderAccessorModeOverPublicListSub modeBean = new WiderAccessorModeOverPublicListSub();
        assertEquals(List.of("g"), Beans.getPropValue(modeBean, "items"));
        Beans.setPropValue(modeBean, "items", new ArrayList<>(List.of("a")));
        assertEquals(List.of("f"), modeBean.items);
        assertEquals(List.of("a"), modeBean.mine);
        assertEquals(Map.of("items", List.of("a")), Beans.beanToMap(modeBean));
        assertEquals(List.of("b"), Beans.mapToBean(Map.of("items", new ArrayList<>(List.of("b"))), modeCls).mine);
        assertEquals("{\"items\": [\"a\"]}", N.toJson(modeBean));
    }

    // Under @AccessFieldByMethod the field may not be accessed directly, so even accessors of an UNRELATED type (int
    // field, String accessors) stay the property's accessors, exactly as in r141: values are read and written through
    // them. Dropping the getter left the property listed but unusable (NullPointerException on reads, read-only on writes).
    @Test
    public void testPublicField_unrelatedAccessorsAreKeptUnderClassLevelAccessFieldByMethod() throws Exception {
        final Class<UnrelatedAccessorModeOverPublicIntBean> cls = UnrelatedAccessorModeOverPublicIntBean.class;
        assertEquals(cls.getMethod("getValue"), Beans.getPropGetter(cls, "value"));
        assertEquals(cls.getMethod("setValue", String.class), Beans.getPropSetter(cls, "value"));
        assertEquals(cls.getDeclaredField("value"), Beans.getPropField(cls, "value"));
        assertEquals(List.of("value"), Beans.getPropNameList(cls));

        final UnrelatedAccessorModeOverPublicIntBean bean = new UnrelatedAccessorModeOverPublicIntBean();
        assertEquals("g", Beans.getPropValue(bean, "value"));
        assertEquals(Map.of("value", "g"), Beans.beanToMap(bean));
        assertEquals(1, bean.value);
    }

    // @AccessFieldByMethod on the getter (or on the setter) alone restricts the property to its accessors too: reads use
    // the getter and writes the setter, as in r141, whether the accessor type is numeric (long) or unrelated (String).
    @Test
    public void testPublicField_accessorsAreKeptUnderMethodLevelAccessFieldByMethod() throws Exception {
        final Class<GetterLevelAccessorModeOverPublicIntBean> cls = GetterLevelAccessorModeOverPublicIntBean.class;
        assertEquals(cls.getMethod("getCount"), Beans.getPropGetter(cls, "count"));
        assertEquals(cls.getMethod("setCount", long.class), Beans.getPropSetter(cls, "count"));

        final GetterLevelAccessorModeOverPublicIntBean bean = new GetterLevelAccessorModeOverPublicIntBean();
        assertEquals(Long.valueOf(20), Beans.<Object> getPropValue(bean, "count"));
        Beans.setPropValue(bean, "count", 50L);
        assertEquals(1, bean.count);
        assertEquals(50L, bean.seen);
        assertEquals(Map.of("count", 20L), Beans.beanToMap(bean));
        assertEquals(70L, Beans.mapToBean(Map.of("count", 70L), cls).seen);
        assertEquals("{\"count\": 20}", N.toJson(bean));

        final Class<SetterLevelUnrelatedAccessorModeOverPublicIntBean> setterCls = SetterLevelUnrelatedAccessorModeOverPublicIntBean.class;
        assertEquals(setterCls.getMethod("getValue"), Beans.getPropGetter(setterCls, "value"));
        assertEquals(setterCls.getMethod("setValue", String.class), Beans.getPropSetter(setterCls, "value"));

        final SetterLevelUnrelatedAccessorModeOverPublicIntBean setterBean = new SetterLevelUnrelatedAccessorModeOverPublicIntBean();
        assertEquals("g", Beans.getPropValue(setterBean, "value"));
        assertEquals(Map.of("value", "g"), Beans.beanToMap(setterBean));
        assertEquals(1, setterBean.value);
    }

    public interface GenericValueHolder<T> {
        T getValue();

        void setValue(T value);
    }

    public static class IntValueBox implements GenericValueHolder<Integer> {
        private Integer value;

        @Override
        public Integer getValue() {
            return value;
        }

        @Override
        public void setValue(final Integer value) {
            this.value = value;
        }
    }

    public static class AcronymAndWidenedBean {
        private String URL;
        private ArrayList<String> _items;

        public String getURL() {
            return URL;
        }

        public void setURL(final String url) {
            this.URL = url;
        }

        public List<String> getItems() {
            return _items;
        }

        public void setItems(final ArrayList<String> items) {
            this._items = items;
        }
    }

    public static class NonBeanSubBase {
        private String inherited;

        public String getInherited() {
            return inherited;
        }

        public void setInherited(final String inherited) {
            this.inherited = inherited;
        }
    }

    public static class RegisteredNonBeanSub extends NonBeanSubBase {
        private String own;

        public String getOwn() {
            return own;
        }

        public void setOwn(final String own) {
            this.own = own;
        }
    }

    public static class CyclicNodeBean {
        private String name;
        private CyclicNodeBean parent;

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }

        public CyclicNodeBean getParent() {
            return parent;
        }

        public void setParent(final CyclicNodeBean parent) {
            this.parent = parent;
        }
    }

    public static abstract class SelfExtendingAbstractImmutable {
        protected String label;

        public String getLabel() {
            return label;
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Impl extends SelfExtendingAbstractImmutable {
            public Impl(final String label) {
                this.label = label;
            }
        }

        public static final class Builder extends SelfExtendingAbstractImmutable {
            public Builder label(final String label) {
                this.label = label;
                return this;
            }

            public SelfExtendingAbstractImmutable build() {
                return new Impl(label);
            }
        }
    }

    public record ImmutableLeafRecord(String tag) {
    }

    public static class MutableOuterWithImmutableLeaf {
        private ImmutableLeafRecord leaf;

        public ImmutableLeafRecord getLeaf() {
            return leaf;
        }

        public void setLeaf(final ImmutableLeafRecord leaf) {
            this.leaf = leaf;
        }
    }

    @Test
    public void testWave9Regression_bridgesNonBeanSubAcronymCycleBuilderClearProps() throws Exception {
        // Synthetic bridge methods must not beat concrete generic getter/setter.
        assertEquals(Integer.class, Beans.getPropGetter(IntValueBox.class, "value").getReturnType());
        assertEquals(Integer.class, Beans.getPropSetter(IntValueBox.class, "value").getParameterTypes()[0]);
        assertNotNull(Beans.getPropField(IntValueBox.class, "value"));

        // Acronym field and widened getter return type resolution.
        assertEquals("URL", Beans.getPropNameByMethod(AcronymAndWidenedBean.class.getMethod("getURL")));
        assertEquals("_items", Beans.getPropNameByMethod(AcronymAndWidenedBean.class.getMethod("getItems")));

        // Directly registered non-bean subclass must not leak superclass properties.
        Beans.registerNonBeanClass(RegisteredNonBeanSub.class);
        assertFalse(Beans.isBeanClass(RegisteredNonBeanSub.class));
        assertTrue(Beans.getPropNameList(RegisteredNonBeanSub.class).isEmpty());

        // Cyclic map must throw IllegalArgumentException instead of StackOverflowError.
        final Map<String, Object> cyclic = new HashMap<>();
        cyclic.put("name", "root");
        cyclic.put("parent", cyclic);
        assertThrows(IllegalArgumentException.class, () -> Beans.mapToBean(cyclic, CyclicNodeBean.class));
        assertThrows(IllegalArgumentException.class, () -> Beans.mapToBean(cyclic, List.of("parent"), CyclicNodeBean.class));

        // copyAs must succeed when an immutable bean's builder extends the abstract bean class itself.
        final SelfExtendingAbstractImmutable original = SelfExtendingAbstractImmutable.builder().label("hello").build();
        final SelfExtendingAbstractImmutable copied = Beans.copyAs(original, SelfExtendingAbstractImmutable.class);
        assertEquals("hello", copied.getLabel());

        // clearProps must reject a nested path targeting an immutable record property.
        final MutableOuterWithImmutableLeaf outer = new MutableOuterWithImmutableLeaf();
        outer.setLeaf(new ImmutableLeafRecord("keep"));
        assertThrows(UnsupportedOperationException.class, () -> Beans.clearProps(outer, List.of("leaf.tag")));
        assertEquals("keep", outer.getLeaf().tag());
    }

    public static class DottedMidBean {
        private CyclicNodeBean inner;

        public CyclicNodeBean getInner() {
            return inner;
        }

        public void setInner(final CyclicNodeBean inner) {
            this.inner = inner;
        }
    }

    public static class DottedRootBean {
        private DottedMidBean mid;

        public DottedMidBean getMid() {
            return mid;
        }

        public void setMid(final DottedMidBean mid) {
            this.mid = mid;
        }
    }

    public static class GenericNestedBox<T> {
        private T item;

        public T getItem() {
            return item;
        }

        public void setItem(final T item) {
            this.item = item;
        }
    }

    public static class OuterWithParameterizedBox {
        private GenericNestedBox<Integer> box;

        public GenericNestedBox<Integer> getBox() {
            return box;
        }

        public void setBox(final GenericNestedBox<Integer> box) {
            this.box = box;
        }
    }

    @SuppressWarnings("serial")
    public static class CustomDateSubclass extends java.util.Date {
    }

    @SuppressWarnings("serial")
    public static class CustomCalendarSubclass extends java.util.GregorianCalendar {
    }

    public static class CustomTemporalSubBean {
        private CustomDateSubclass customDate;
        private CustomCalendarSubclass customCal;
        private String label;

        public CustomDateSubclass getCustomDate() {
            return customDate;
        }

        public void setCustomDate(final CustomDateSubclass customDate) {
            this.customDate = customDate;
        }

        public CustomCalendarSubclass getCustomCal() {
            return customCal;
        }

        public void setCustomCal(final CustomCalendarSubclass customCal) {
            this.customCal = customCal;
        }

        public String getLabel() {
            return label;
        }

        public void setLabel(final String label) {
            this.label = label;
        }
    }

    @Test
    public void testDottedNestedMapConversionCyclicGuardParameterizedRandomBeanAndCustomTemporalSubclasses() {
        // 1. Dotted key with nested Map value converts to leaf bean, and rejects cyclic nested Map
        final Map<String, Object> validDotted = new HashMap<>();
        validDotted.put("mid.inner", Map.of("name", "leafVal"));
        final DottedRootBean converted = Beans.mapToBean(validDotted, DottedRootBean.class);
        assertNotNull(converted.getMid());
        assertNotNull(converted.getMid().getInner());
        assertEquals("leafVal", converted.getMid().getInner().getName());

        final Map<String, Object> cyclicLeaf = new HashMap<>();
        cyclicLeaf.put("name", "cycle");
        cyclicLeaf.put("parent", cyclicLeaf);
        final Map<String, Object> cyclicDotted = Map.of("mid.inner", cyclicLeaf);
        assertThrows(IllegalArgumentException.class, () -> Beans.mapToBean(cyclicDotted, DottedRootBean.class));
        assertThrows(IllegalArgumentException.class, () -> Beans.mapToBean(cyclicDotted, List.of("mid.inner"), DottedRootBean.class));

        // 2. newRandomBean preserves ParameterizedType on nested generic bean
        final OuterWithParameterizedBox randomOuter = Beans.newRandomBean(OuterWithParameterizedBox.class);
        assertNotNull(randomOuter.getBox());
        org.junit.jupiter.api.Assertions.assertInstanceOf(Integer.class, randomOuter.getBox().getItem());

        // 3. randomize does not fail on custom Date / Calendar subclasses
        final CustomTemporalSubBean temporalBean = new CustomTemporalSubBean();
        Beans.randomize(temporalBean);
        assertNotNull(temporalBean.getLabel());
    }

    public static class OptionalLeafChild {
        private java.util.Optional<String> apartment;

        public java.util.Optional<String> getApartment() {
            return apartment;
        }

        public void setApartment(final java.util.Optional<String> apartment) {
            this.apartment = apartment;
        }
    }

    public static class OptionalLeafOrder {
        private OptionalLeafChild address;

        public OptionalLeafChild getAddress() {
            return address;
        }

        public void setAddress(final OptionalLeafChild address) {
            this.address = address;
        }
    }

    public static class GenericValueBox<T> {
        private T value;

        public T getValue() {
            return value;
        }

        public void setValue(final T value) {
            this.value = value;
        }
    }

    public static class InheritedIntValueBox extends GenericValueBox<Integer> {
    }

    public static class GenericArrayValueBox<T> {
        private T[] values;

        public T[] getValues() {
            return values;
        }

        public void setValues(final T[] values) {
            this.values = values;
        }
    }

    public static class InheritedIntegerArrayBox extends GenericArrayValueBox<Integer> {
    }

    @com.landawn.abacus.annotation.AccessFieldByMethod
    public static class ReentrantSetterNode {
        private String tag;
        private ReentrantSetterNode next;

        public String getTag() {
            return tag;
        }

        public void setTag(final String tag) {
            this.tag = tag;
            // Runs inside the outer newRandomBean (the class-level @AccessFieldByMethod makes randomize call setters).
            Beans.randomize(new ReentrantSetterNode(), List.of("next"));
        }

        public ReentrantSetterNode getNext() {
            return next;
        }

        public void setNext(final ReentrantSetterNode next) {
            this.next = next;
        }
    }

    public static class BuilderHolderOuter {
        private BuilderOuterBean holder;

        public BuilderOuterBean getHolder() {
            return holder;
        }

        public void setHolder(final BuilderOuterBean holder) {
            this.holder = holder;
        }
    }

    public static class AliasSourceBean {
        @com.landawn.abacus.annotation.JsonXmlField(aliases = { "fullName" })
        private String name;

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }
    }

    // @Entity makes the getter-only "name" a registered read-only property (without it, getName() is no property at all and
    // the alias fallback below would never be needed).
    @com.landawn.abacus.annotation.Entity
    public static class AliasTargetBean {
        private String fullName;

        public String getName() {
            return "computed";
        }

        public String getFullName() {
            return fullName;
        }

        public void setFullName(final String fullName) {
            this.fullName = fullName;
        }
    }

    public static class MutableChildOuter {
        private String title;
        private SimpleBean child;

        public String getTitle() {
            return title;
        }

        public void setTitle(final String title) {
            this.title = title;
        }

        public SimpleBean getChild() {
            return child;
        }

        public void setChild(final SimpleBean child) {
            this.child = child;
        }
    }

    public static class OptionalDetail {
    }

    public static class OptionalDetailHolder {
        private List<OptionalDetail> items;

        public List<OptionalDetail> getItems() {
            return items;
        }

        public void setItems(final List<OptionalDetail> items) {
            this.items = items;
        }
    }

    public static class ParameterizedSetterBean {
        private List<String> names;

        public List<String> getNames() {
            return names;
        }

        public void setNames(final List<String> names) {
            this.names = names;
        }
    }

    @com.landawn.abacus.annotation.Entity
    public static final class ImmutableDerivedPoint {
        private final int x;
        private final int y;

        public ImmutableDerivedPoint(final int x, final int y) {
            this.x = x;
            this.y = y;
        }

        public int getX() {
            return x;
        }

        public int getY() {
            return y;
        }

        public int getSum() {
            return x + y;
        }
    }

    @com.landawn.abacus.annotation.Entity
    public static abstract class AbstractCtorEntity {
        private final String id;

        protected AbstractCtorEntity(final String id) {
            this.id = id;
        }

        public String getId() {
            return id;
        }
    }

    @com.landawn.abacus.annotation.Entity
    public static class ComputedEntityChild {
        private String name;

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }

        public String getDisplay() {
            return "display";
        }
    }

    public record ImmutableEntityHolder(ComputedEntityChild child) {
    }

    public static class RecordHolderOuter {
        private ImmutableEntityHolder holder;

        public ImmutableEntityHolder getHolder() {
            return holder;
        }

        public void setHolder(final ImmutableEntityHolder holder) {
            this.holder = holder;
        }
    }

    public static final class BuilderOuterBean {
        private final SimpleBean child;

        private BuilderOuterBean(final Builder builder) {
            this.child = builder.child;
        }

        public SimpleBean getChild() {
            return child;
        }

        public String getComputedTag() {
            return "tag";
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder {
            private SimpleBean child;

            public Builder child(final SimpleBean child) {
                this.child = child;
                return this;
            }

            public BuilderOuterBean build() {
                return new BuilderOuterBean(this);
            }
        }
    }

    public record ComputedUserRecord(String first, String last) {
        public String getFullName() {
            return first + " " + last;
        }
    }

    public record MiddleLeafRecord(SimpleBean leaf) {
    }

    public static class ThreeLevelMutableOuter {
        private String title;
        private MiddleLeafRecord mid;

        public String getTitle() {
            return title;
        }

        public void setTitle(final String title) {
            this.title = title;
        }

        public MiddleLeafRecord getMid() {
            return mid;
        }

        public void setMid(final MiddleLeafRecord mid) {
            this.mid = mid;
        }
    }

    public static class BaseAmountBean {
        private int cents;

        public int getCents() {
            return cents;
        }

        public void setCents(final int cents) {
            this.cents = cents;
        }
    }

    public static class OpaqueAmountSubclass extends BaseAmountBean {
    }

    public static class InvoiceWithAmount {
        private BaseAmountBean amount;

        public BaseAmountBean getAmount() {
            return amount;
        }

        public void setAmount(final BaseAmountBean amount) {
            this.amount = amount;
        }
    }

    public static class ReentrantCycleNode {
        private String tag;
        private ReentrantCycleNode next;

        public String getTag() {
            return tag;
        }

        public void setTag(final String tag) {
            this.tag = tag;
            final ReentrantCycleNode scratch = new ReentrantCycleNode();
            Beans.randomize(scratch, List.of("next"));
        }

        public ReentrantCycleNode getNext() {
            return next;
        }

        public void setNext(final ReentrantCycleNode next) {
            this.next = next;
        }
    }

    @Test
    public void testOptionalLeafNullGenericSetterConversionImmutableValidationNonBeanSubclassAndReentrantRandomScope() {
        // 1. An Optional leaf reads as Optional.empty() both when an intermediate is null and when the reachable leaf itself
        //    holds null (r162 behaviour, owner decision 2026-11-28)
        final OptionalLeafOrder unreachableOrder = new OptionalLeafOrder();
        assertEquals(java.util.Optional.empty(), Beans.getPropValue(unreachableOrder, "address.apartment", false));

        final OptionalLeafOrder nullLeafOrder = new OptionalLeafOrder();
        nullLeafOrder.setAddress(new OptionalLeafChild());
        assertEquals(java.util.Optional.empty(), Beans.getPropValue(nullLeafOrder, "address.apartment", false));

        // 2. Inherited generic setter converts incompatible subtype argument instead of causing heap pollution
        final Method genericSetter = Beans.getPropSetter(InheritedIntValueBox.class, "value");
        final InheritedIntValueBox intBox = new InheritedIntValueBox();
        final Object converted = Beans.setPropValue(intBox, genericSetter, "42");
        assertEquals(Integer.valueOf(42), converted);
        assertEquals(Integer.valueOf(42), intBox.getValue());

        // 3. Abstract @Entity with constructor and dotted paths through separate builders or immutable intermediates
        assertThrows(UnsupportedOperationException.class, () -> Beans.mapToBean(Map.of("id", "1"), AbstractCtorEntity.class));
        assertThrows(UnsupportedOperationException.class, () -> Beans.mapToBean(Map.of("id", "1"), List.of("id"), AbstractCtorEntity.class));
        assertThrows(UnsupportedOperationException.class, () -> Beans.mapsToBeans(List.of(Map.of("id", "1")), AbstractCtorEntity.class));
        assertThrows(UnsupportedOperationException.class, () -> Beans.mapsToBeans(List.of(Map.of("id", "1")), List.of("id"), AbstractCtorEntity.class));

        assertThrows(UnsupportedOperationException.class, () -> Beans.mapToBean(Map.of("child.name", "NYC"), BuilderOuterBean.class));
        assertThrows(UnsupportedOperationException.class, () -> Beans.mapToBean(Map.of("child.name", "NYC"), List.of("child.name"), BuilderOuterBean.class));

        assertThrows(UnsupportedOperationException.class, () -> Beans.mapToBean(Map.of("mid.leaf.name", "x"), ThreeLevelMutableOuter.class));

        final ThreeLevelMutableOuter outerNullMid = new ThreeLevelMutableOuter();
        outerNullMid.setTitle("keep");
        assertThrows(UnsupportedOperationException.class, () -> Beans.clearProps(outerNullMid, "title", "mid.leaf.name"));
        assertEquals("keep", outerNullMid.getTitle());

        final ThreeLevelMutableOuter outerNullLeaf = new ThreeLevelMutableOuter();
        outerNullLeaf.setTitle("keep2");
        outerNullLeaf.setMid(new MiddleLeafRecord(null));
        assertThrows(UnsupportedOperationException.class, () -> Beans.clearProps(outerNullLeaf, "title", "mid.leaf.name"));
        assertEquals("keep2", outerNullLeaf.getTitle());

        final SimpleBean liveLeaf = new SimpleBean("Alice", 20);
        final ThreeLevelMutableOuter outerLive = new ThreeLevelMutableOuter();
        outerLive.setTitle("t");
        outerLive.setMid(new MiddleLeafRecord(liveLeaf));
        Beans.clearProps(outerLive, "title", "mid.leaf.name");
        assertNull(outerLive.getTitle());
        assertNull(liveLeaf.getName());

        // 4. A record's derived getter is not read-only (read-only means PropInfo.isReadOnlyProperty): strict writes accept and
        //    ignore it, as in r162 (owner decision 2026-11-28); a builder bean's computed property stays read-only.
        final ComputedUserRecord ada = new ComputedUserRecord("Ada", "Lovelace");
        assertEquals(ada, Beans.mapToBean(Map.of("first", "Ada", "last", "Lovelace", "fullName", "X"), false, ComputedUserRecord.class));
        assertEquals(ada, Beans.copyAs(ada, false, null, ComputedUserRecord.class));
        assertNotNull(Beans.newRandomBean(ComputedUserRecord.class, List.of("fullName")));
        assertThrows(IllegalArgumentException.class, () -> Beans.mapToBean(Map.of("computedTag", "x"), false, BuilderOuterBean.class));

        // 5. Subclass registered via registerNonBeanClass is emitted as a leaf in deepBeanToMap / beanToFlatMap / mapBuilder
        Beans.registerNonBeanClass(OpaqueAmountSubclass.class);
        final OpaqueAmountSubclass opaque = new OpaqueAmountSubclass();
        opaque.setCents(500);
        final InvoiceWithAmount invoice = new InvoiceWithAmount();
        invoice.setAmount(opaque);
        assertSame(opaque, Beans.deepBeanToMap(invoice).get("amount"));
        assertSame(opaque, Beans.beanToFlatMap(invoice).get("amount"));
        assertSame(opaque, Beans.mapBuilder(invoice).deep().toMap().get("amount"));
        assertSame(opaque, Beans.mapBuilder(invoice).flat().toMap().get("amount"));

        // 6. Re-entrant randomize preserves outer cycle-detection scope
        final ReentrantCycleNode randomNode = Beans.newRandomBean(ReentrantCycleNode.class);
        assertNotNull(randomNode.getTag());
        assertNull(randomNode.getNext());
    }

    @Test
    public void testGenericSetterConversionScopeAndImmutableDerivedGetter() {
        // A generic-array (T[]) setter erases to Object[]: an argument that is not the subtype's resolved array type is
        // still converted, as for a type-variable (T) setter.
        final Method arraySetter = Beans.getPropSetter(InheritedIntegerArrayBox.class, "values");
        final InheritedIntegerArrayBox arrayBox = new InheritedIntegerArrayBox();
        Beans.setPropValue(arrayBox, arraySetter, new Object[] { 1, 2 });
        assertEquals(Integer[].class, ((Object) arrayBox.getValues()).getClass());
        org.junit.jupiter.api.Assertions.assertArrayEquals(new Integer[] { 1, 2 }, arrayBox.getValues());

        // A parameterized (List<String>) setter erases to its own raw class: the value is passed through unchanged.
        final Method listSetter = Beans.getPropSetter(ParameterizedSetterBean.class, "names");
        final ParameterizedSetterBean listBean = new ParameterizedSetterBean();
        final List<String> names = new ArrayList<>(List.of("a", "b"));
        Beans.setPropValue(listBean, listSetter, names);
        assertSame(names, listBean.getNames());

        // An immutable all-args class with a derived getter: x/y are written through the constructor and the computed
        // "sum" key is skipped in tolerant mode, the same on every call.
        for (int i = 0; i < 3; i++) {
            final ImmutableDerivedPoint point = Beans.mapToBean(Map.of("x", 1, "y", 2), ImmutableDerivedPoint.class);
            assertEquals(1, point.getX());
            assertEquals(2, point.getY());
            assertEquals(3, point.getSum());

            final ImmutableDerivedPoint tolerant = Beans.mapToBean(Map.of("x", 3, "y", 4, "sum", 99), true, ImmutableDerivedPoint.class);
            assertEquals(7, tolerant.getSum());
        }
    }

    @Test
    public void testReentrantRandomizeKeepsOuterCycleScope() {
        // The outer newRandomBean marks ReentrantSetterNode as in progress; setTag re-enters randomize for the same class.
        // The inner call must not end the outer scope, so the outer "next" (a cycle back to the class) stays null.
        final ReentrantSetterNode node = Beans.newRandomBean(ReentrantSetterNode.class);
        assertNotNull(node.getTag());
        assertNull(node.getNext());
    }

    @Test
    public void testDottedPathThroughImmutableIntermediateFailsTheSameWhateverTheKeyOrder() {
        // holder is a builder-based (immutable) bean whose computedTag is read-only: the path's immutability is reported
        // (UnsupportedOperationException) before the leaf's read-only state, so the exception does not depend on key order.
        assertThrows(UnsupportedOperationException.class, () -> Beans.mapToBean(Map.of("holder.computedTag", "x"), false, BuilderHolderOuter.class));

        final Map<String, Object> readOnlyFirst = new java.util.LinkedHashMap<>();
        readOnlyFirst.put("holder.computedTag", "x");
        readOnlyFirst.put("holder.child.name", "n");
        final Map<String, Object> writableFirst = new java.util.LinkedHashMap<>();
        writableFirst.put("holder.child.name", "n");
        writableFirst.put("holder.computedTag", "x");
        assertThrows(UnsupportedOperationException.class, () -> Beans.mapToBean(readOnlyFirst, false, BuilderHolderOuter.class));
        assertThrows(UnsupportedOperationException.class, () -> Beans.mapToBean(writableFirst, false, BuilderHolderOuter.class));

        // A single in-place write of a getter-only leaf keeps r162's answer: the name has no writable chain, so it is an
        // unknown property (IllegalArgumentException in strict mode, false in tolerant mode). A writable leaf of the
        // existing (mutable) child is written in place: nothing inside the immutable holder has to be created or set.
        final BuilderHolderOuter existing = new BuilderHolderOuter();
        final SimpleBean child = new SimpleBean("a", 1);
        existing.setHolder(BuilderOuterBean.builder().child(child).build());
        assertThrows(IllegalArgumentException.class, () -> Beans.setPropValue(existing, "holder.computedTag", "x", false));
        assertFalse(Beans.setPropValue(existing, "holder.computedTag", "x", true));
        assertTrue(Beans.setPropValue(existing, "holder.child.name", "x", false));
        assertEquals("x", child.getName());
    }

    @Test
    public void testDottedPrefixCheckIsStrictOnlyAndWalksEveryUnknownTrailingSegment() {
        // Tolerant mode ignores an unresolvable dotted key under an immutable holder, as in r162 (no prefix check).
        assertNotNull(Beans.mapToBean(Map.of("holder.computedTag", "x"), BuilderHolderOuter.class));
        assertNotNull(Beans.mapToBean(Map.of("holder.unknownMid.unknownLeaf", "x"), true, BuilderHolderOuter.class));

        // Strict mode: two or more unknown trailing segments still find the immutable holder, in either key order.
        for (final String unknown : List.of("holder.unknownMid.unknownLeaf", "holder.a.b.c")) {
            final Map<String, Object> unknownFirst = new java.util.LinkedHashMap<>();
            unknownFirst.put(unknown, "x");
            unknownFirst.put("holder.child.name", "n");
            final Map<String, Object> writableFirst = new java.util.LinkedHashMap<>();
            writableFirst.put("holder.child.name", "n");
            writableFirst.put(unknown, "x");
            assertThrows(UnsupportedOperationException.class, () -> Beans.mapToBean(unknownFirst, false, BuilderHolderOuter.class), unknown);
            assertThrows(UnsupportedOperationException.class, () -> Beans.mapToBean(writableFirst, false, BuilderHolderOuter.class), unknown);
        }

        // An unknown key whose first segment does not resolve is still a plain unknown property.
        assertThrows(IllegalArgumentException.class, () -> Beans.mapToBean(Map.of("bogus.child.name", "x"), false, BuilderHolderOuter.class));

        // clearProps: an unknown key under the immutable holder reports UnsupportedOperationException whatever its position,
        // and nothing is cleared.
        final BuilderHolderOuter existing = new BuilderHolderOuter();
        final BuilderOuterBean holder = BuilderOuterBean.builder().child(new SimpleBean("a", 1)).build();
        existing.setHolder(holder);
        assertThrows(UnsupportedOperationException.class, () -> Beans.clearProps(existing, List.of("holder.bogus", "holder.child.name")));
        assertThrows(UnsupportedOperationException.class, () -> Beans.clearProps(existing, List.of("holder.child.name", "holder.bogus")));
        assertThrows(UnsupportedOperationException.class, () -> Beans.clearProps(existing, List.of("holder.x.y")));
        assertSame(holder, existing.getHolder());
        assertEquals("a", holder.getChild().getName());
        assertThrows(IllegalArgumentException.class, () -> Beans.clearProps(existing, List.of("bogus.x")));
    }

    @Test
    public void testReadOnlyLeafBehindImmutableIntermediateReportsTheIntermediateFirst() {
        // holder is a record (immutable) holding a mutable @Entity whose "display" is a registered read-only property, so
        // "holder.child.display" has a full (non-empty) chain ending in a read-only leaf.
        final com.landawn.abacus.parser.ParserUtil.BeanInfo outerInfo = com.landawn.abacus.parser.ParserUtil.getBeanInfo(RecordHolderOuter.class);
        assertEquals(3, outerInfo.getPropInfoChain("holder.child.display").size());

        // New bean (mapToBean / checkPropExists): the immutable intermediate is reported before the read-only leaf.
        assertThrows(UnsupportedOperationException.class, () -> Beans.mapToBean(Map.of("holder.child.display", "x"), false, RecordHolderOuter.class));
        final Map<String, Object> readOnlyFirst = new java.util.LinkedHashMap<>();
        readOnlyFirst.put("holder.child.display", "x");
        readOnlyFirst.put("holder.child.name", "n");
        final Map<String, Object> writableFirst = new java.util.LinkedHashMap<>();
        writableFirst.put("holder.child.name", "n");
        writableFirst.put("holder.child.display", "x");
        assertThrows(UnsupportedOperationException.class, () -> Beans.mapToBean(readOnlyFirst, false, RecordHolderOuter.class));
        assertThrows(UnsupportedOperationException.class, () -> Beans.mapToBean(writableFirst, false, RecordHolderOuter.class));
        assertThrows(UnsupportedOperationException.class, () -> Beans.mapToBean(readOnlyFirst, List.of("holder.child.display"), RecordHolderOuter.class));

        // In place, with a null child: the child would have to be created inside the immutable record, so the path is
        // reported before the read-only leaf (setPropValue and clearProps, either key order).
        final RecordHolderOuter nullChild = new RecordHolderOuter();
        nullChild.setHolder(new ImmutableEntityHolder(null));
        assertThrows(UnsupportedOperationException.class, () -> Beans.setPropValue(nullChild, "holder.child.display", "x", false));
        assertThrows(UnsupportedOperationException.class, () -> Beans.clearProps(nullChild, List.of("holder.child.display", "holder.child.name")));
        assertThrows(UnsupportedOperationException.class, () -> Beans.clearProps(nullChild, List.of("holder.child.name", "holder.child.display")));

        // In place, with an existing mutable child: the path is writable, so only the read-only leaf is rejected.
        final RecordHolderOuter withChild = new RecordHolderOuter();
        final ComputedEntityChild child = new ComputedEntityChild();
        child.setName("c");
        withChild.setHolder(new ImmutableEntityHolder(child));
        assertThrows(IllegalArgumentException.class, () -> Beans.setPropValue(withChild, "holder.child.display", "x", false));
        assertFalse(Beans.setPropValue(withChild, "holder.child.display", "x", true));
        assertThrows(IllegalArgumentException.class, () -> Beans.clearProps(withChild, List.of("holder.child.name", "holder.child.display")));
        assertEquals("c", child.getName());
    }

    @Test
    public void testCopyAsFallsBackToSourceAliasWhenSameNameTargetIsReadOnly() {
        // The target's "name" is a read-only computed property; the source property's alias "fullName" is writable there.
        final AliasSourceBean source = new AliasSourceBean();
        source.setName("Ada");
        final com.landawn.abacus.parser.ParserUtil.PropInfo targetName = com.landawn.abacus.parser.ParserUtil.getBeanInfo(AliasTargetBean.class)
                .getPropInfo("name");
        assertNotNull(targetName);
        assertThrows(UnsupportedOperationException.class, () -> targetName.setPropValue(new AliasTargetBean(), "x"));
        // Every copy/merge overload tries the source property's aliases when the same-name target property is read-only
        // (review 2026-11-28: the select-names, filter and merge-function paths used to skip the value).
        assertEquals("Ada", Beans.copyAs(source, AliasTargetBean.class).getFullName());
        assertEquals("Ada", Beans.copyAs(source, List.of("name"), AliasTargetBean.class).getFullName());
        assertEquals("Ada", Beans.copyAs(source, (n, v) -> true, AliasTargetBean.class).getFullName());
        assertEquals("Ada", Beans.copyAs(source, false, null, AliasTargetBean.class).getFullName());
        assertEquals("Ada", Beans.copyAs(source, true, null, AliasTargetBean.class).getFullName());

        final AliasTargetBean target = new AliasTargetBean();
        Beans.mergeInto(source, target);
        assertEquals("Ada", target.getFullName());

        final AliasTargetBean merged = new AliasTargetBean();
        Beans.mergeInto(source, merged, (a, b) -> a);
        assertEquals("Ada", merged.getFullName());
    }

    @Test
    public void testMapsToBeansChecksTheTargetOnceAndOnlyForANonNullMap() {
        // Only null maps: nothing is instantiated, so the abstract target is never checked (as before).
        final List<Map<String, Object>> onlyNulls = new ArrayList<>();
        onlyNulls.add(null);
        onlyNulls.add(null);
        assertEquals(Arrays.asList(null, null), Beans.mapsToBeans(onlyNulls, AbstractCtorEntity.class));
        assertEquals(Arrays.asList(null, null), Beans.mapsToBeans(onlyNulls, List.of("id"), AbstractCtorEntity.class));

        final List<Map<String, Object>> withMap = new ArrayList<>(onlyNulls);
        withMap.add(Map.of("id", "1"));
        assertThrows(UnsupportedOperationException.class, () -> Beans.mapsToBeans(withMap, AbstractCtorEntity.class));
        assertThrows(UnsupportedOperationException.class, () -> Beans.mapsToBeans(withMap, List.of("id"), AbstractCtorEntity.class));

        final List<SimpleBean> beans = Beans.mapsToBeans(List.of(Map.of("name", "a"), Map.of("name", "b")), SimpleBean.class);
        assertEquals(List.of("a", "b"), beans.stream().map(SimpleBean::getName).toList());
    }

    @Test
    public void testSetterWhoseGenericSignatureNamesAnAbsentClassStillAcceptsARawCompatibleValue() throws Exception {
        // Load OptionalDetailHolder in a loader that cannot see OptionalDetail: its generic signature cannot be resolved
        // (TypeNotPresentException), but Method.invoke accepts any List - and so must setPropValue.
        final String holderName = OptionalDetailHolder.class.getName();
        final String missingName = OptionalDetail.class.getName();
        final ClassLoader parent = BeansTest.class.getClassLoader();
        final ClassLoader loader = new ClassLoader(parent) {
            @Override
            protected Class<?> loadClass(final String name, final boolean resolve) throws ClassNotFoundException {
                synchronized (getClassLoadingLock(name)) {
                    if (name.equals(missingName)) {
                        throw new ClassNotFoundException(name);
                    }

                    if (name.equals(holderName)) {
                        Class<?> c = findLoadedClass(name);

                        if (c == null) {
                            try (java.io.InputStream in = parent.getResourceAsStream(name.replace('.', '/') + ".class")) {
                                final byte[] bytes = in.readAllBytes();
                                c = defineClass(name, bytes, 0, bytes.length);
                            } catch (final java.io.IOException e) {
                                throw new ClassNotFoundException(name, e);
                            }
                        }

                        return c;
                    }

                    return super.loadClass(name, resolve);
                }
            }
        };

        final Class<?> holderClass = loader.loadClass(holderName);
        final java.lang.reflect.Method setter = holderClass.getMethod("setItems", List.class);
        assertThrows(TypeNotPresentException.class, setter::getGenericParameterTypes);

        final Object holder = holderClass.getConstructor().newInstance();
        setter.invoke(holder, List.of());
        Beans.setPropValue(holder, setter, List.of());
        assertEquals(List.of(), holderClass.getMethod("getItems").invoke(holder));
    }

    public static class AnnotatedGenericBox<T> {
        @com.landawn.abacus.annotation.JsonXmlField(type = "String")
        private T value;

        public T getValue() {
            return value;
        }

        public void setValue(final T value) {
            this.value = value;
        }
    }

    public static class AnnotatedInheritedIntBox extends AnnotatedGenericBox<Integer> {
    }

    private static Object rawAnnotatedBoxValue(final AnnotatedInheritedIntBox box) throws Exception {
        final java.lang.reflect.Field field = AnnotatedGenericBox.class.getDeclaredField("value");
        field.setAccessible(true);
        return field.get(box);
    }

    // Review 2026-11-28 (owner ruling, ext-review #3): a @JsonXmlField(type = "String") on the inherited generic field makes
    // the property's metadata String (PropInfo.clazz, type and jsonXmlType), overriding the Box<Integer> binding. Every write
    // path therefore stores a String whatever the argument's runtime type - Integer and Long are converted too - exactly as
    // the setPropValue(Object, Method, Object) Javadoc states. (The typed getValue() then fails with ClassCastException at the
    // caller: that is what the contradicting annotation declares, not a conversion bug.)
    @Test
    public void testSetPropValue_annotationTypeOverridesInheritedGenericBindingOnEveryPath() throws Exception {
        final com.landawn.abacus.parser.ParserUtil.PropInfo propInfo = com.landawn.abacus.parser.ParserUtil.getBeanInfo(AnnotatedInheritedIntBox.class)
                .getPropInfo("value");
        assertEquals(String.class, propInfo.clazz);
        assertEquals(String.class, propInfo.type.javaType());
        assertEquals(String.class, propInfo.jsonXmlType.javaType());

        final Method setter = AnnotatedGenericBox.class.getMethod("setValue", Object.class);
        assertEquals(setter, propInfo.setMethod);

        for (final Object input : new Object[] { 42, 42L, "42" }) {
            final AnnotatedInheritedIntBox viaMethod = new AnnotatedInheritedIntBox();
            Beans.setPropValue(viaMethod, setter, input);
            assertEquals("42", rawAnnotatedBoxValue(viaMethod), "setPropValue(Method) " + input.getClass().getSimpleName());

            final AnnotatedInheritedIntBox viaName = new AnnotatedInheritedIntBox();
            Beans.setPropValue(viaName, "value", input);
            assertEquals("42", rawAnnotatedBoxValue(viaName), "setPropValue(name) " + input.getClass().getSimpleName());

            final AnnotatedInheritedIntBox viaPropInfo = new AnnotatedInheritedIntBox();
            propInfo.setPropValue(viaPropInfo, input);
            assertEquals("42", rawAnnotatedBoxValue(viaPropInfo), "PropInfo.setPropValue " + input.getClass().getSimpleName());
        }

        assertEquals("42", rawAnnotatedBoxValue(N.fromJson("{\"value\": 42}", AnnotatedInheritedIntBox.class)));
        assertEquals("42", rawAnnotatedBoxValue(N.fromJson("{\"value\": \"42\"}", AnnotatedInheritedIntBox.class)));

        final AnnotatedInheritedIntBox box = new AnnotatedInheritedIntBox();
        Beans.setPropValue(box, setter, 42);
        assertThrows(ClassCastException.class, () -> {
            final Integer typed = box.getValue();
            org.junit.jupiter.api.Assertions.fail("expected ClassCastException, got " + typed);
        });
    }

    public static class DualAnnotatedGenericBox<T> {
        @com.landawn.abacus.annotation.Type(name = "Integer")
        @com.landawn.abacus.annotation.JsonXmlField(type = "String")
        private T value;

        public T getValue() {
            return value;
        }

        public void setValue(final T value) {
            this.value = value;
        }
    }

    public static class DualAnnotatedInheritedIntBox extends DualAnnotatedGenericBox<Integer> {
    }

    private static Object rawDualBoxValue(final DualAnnotatedInheritedIntBox box) throws Exception {
        final java.lang.reflect.Field field = DualAnnotatedGenericBox.class.getDeclaredField("value");
        field.setAccessible(true);
        return field.get(box);
    }

    // Review 2026-11-28 (owner decision "use @Type"): when @Type and @JsonXmlField(type) disagree, the inherited generic
    // setter's conversion targets the @Type (Java) type the guard tests with PropInfo.clazz, so every argument type stores
    // the same Integer (r163: 42 stayed Integer 42 but 42L and "42" were converted through the JSON/XML type to String "42").
    @Test
    public void testSetPropValue_dualAnnotatedInheritedGenericSetterConvertsToTypeAnnotation() throws Exception {
        final com.landawn.abacus.parser.ParserUtil.PropInfo propInfo = com.landawn.abacus.parser.ParserUtil.getBeanInfo(DualAnnotatedInheritedIntBox.class)
                .getPropInfo("value");
        assertEquals(Integer.class, propInfo.clazz);
        assertEquals(Integer.class, propInfo.type.javaType());
        assertEquals(String.class, propInfo.jsonXmlType.javaType());

        final Method setter = DualAnnotatedGenericBox.class.getMethod("setValue", Object.class);

        for (final Object input : new Object[] { 42, 42L, "42" }) {
            final DualAnnotatedInheritedIntBox viaMethod = new DualAnnotatedInheritedIntBox();
            Beans.setPropValue(viaMethod, setter, input);
            assertEquals(42, rawDualBoxValue(viaMethod), "setPropValue(Method) " + input.getClass().getSimpleName());

            final DualAnnotatedInheritedIntBox viaName = new DualAnnotatedInheritedIntBox();
            Beans.setPropValue(viaName, "value", input);
            assertEquals(42, rawDualBoxValue(viaName), "setPropValue(name) " + input.getClass().getSimpleName());

            final DualAnnotatedInheritedIntBox viaPropInfo = new DualAnnotatedInheritedIntBox();
            propInfo.setPropValue(viaPropInfo, input);
            assertEquals(42, rawDualBoxValue(viaPropInfo), "PropInfo.setPropValue " + input.getClass().getSimpleName());
            assertEquals(Integer.valueOf(42), viaPropInfo.getValue());
        }

        // JSON reads the text through the @JsonXmlField type, then the write converts it to the @Type type.
        assertEquals(42, rawDualBoxValue(N.fromJson("{\"value\": 42}", DualAnnotatedInheritedIntBox.class)));
        assertEquals(42, rawDualBoxValue(N.fromJson("{\"value\": \"42\"}", DualAnnotatedInheritedIntBox.class)));
        assertThrows(RuntimeException.class, () -> Beans.setPropValue(new DualAnnotatedInheritedIntBox(), setter, "abc"));
    }

    public static class DualAnnotatedPlainIntBox {
        @com.landawn.abacus.annotation.Type(name = "Integer")
        @com.landawn.abacus.annotation.JsonXmlField(type = "String")
        private Integer value;

        public Integer getValue() {
            return value;
        }

        public void setValue(final Integer value) {
            this.value = value;
        }
    }

    public record DualAnnotatedIntRecord(
            @com.landawn.abacus.annotation.Type(name = "Integer") @com.landawn.abacus.annotation.JsonXmlField(type = "String") Integer value) {
    }

    // Review 2026-11-28 (owner decision "use @Type", all write paths): a non-generic property whose @Type and
    // @JsonXmlField(type) disagree converts a mismatched value to the @Type type on every write path - the setter call,
    // PropInfo.setPropValue's mismatch fallback (reflective and generated accessors), and constructor arguments
    // (r163: setPropValue(name), PropInfo.setPropValue, JSON and the record constructor converted to the @JsonXmlField type,
    // which can never fit the Integer slot, and failed with IllegalArgumentException).
    @Test
    public void testSetPropValue_dualAnnotatedNonGenericPropertyConvertsToTypeAnnotationOnEveryPath() throws Exception {
        final com.landawn.abacus.parser.ParserUtil.PropInfo propInfo = com.landawn.abacus.parser.ParserUtil.getBeanInfo(DualAnnotatedPlainIntBox.class)
                .getPropInfo("value");
        assertEquals(Integer.class, propInfo.type.javaType());
        assertEquals(String.class, propInfo.jsonXmlType.javaType());

        final Method setter = DualAnnotatedPlainIntBox.class.getMethod("setValue", Integer.class);

        for (final Object input : new Object[] { 42, 42L, "42" }) {
            final DualAnnotatedPlainIntBox viaMethod = new DualAnnotatedPlainIntBox();
            Beans.setPropValue(viaMethod, setter, input);
            assertEquals(Integer.valueOf(42), viaMethod.getValue(), "setPropValue(Method) " + input.getClass().getSimpleName());

            final DualAnnotatedPlainIntBox viaName = new DualAnnotatedPlainIntBox();
            Beans.setPropValue(viaName, "value", input);
            assertEquals(Integer.valueOf(42), viaName.getValue(), "setPropValue(name) " + input.getClass().getSimpleName());

            // Repeated writes also cover the path taken once more than 100 mismatches were seen (convert first).
            for (int i = 0; i < 120; i++) {
                final DualAnnotatedPlainIntBox viaPropInfo = new DualAnnotatedPlainIntBox();
                propInfo.setPropValue(viaPropInfo, input);
                assertEquals(Integer.valueOf(42), viaPropInfo.getValue(), "PropInfo.setPropValue " + input.getClass().getSimpleName() + " #" + i);
            }
        }

        assertEquals(Integer.valueOf(42), N.fromJson("{\"value\": 42}", DualAnnotatedPlainIntBox.class).getValue());
        assertEquals(Integer.valueOf(42), N.fromJson("{\"value\": \"42\"}", DualAnnotatedPlainIntBox.class).getValue());
        assertThrows(RuntimeException.class, () -> Beans.setPropValue(new DualAnnotatedPlainIntBox(), "value", "abc"));

        // Constructor arguments (records, all-args constructors) follow the same rule.
        assertEquals(new DualAnnotatedIntRecord(42), N.fromJson("{\"value\": \"42\"}", DualAnnotatedIntRecord.class));
        assertEquals(new DualAnnotatedIntRecord(42), N.fromJson("{\"value\": 42}", DualAnnotatedIntRecord.class));
        assertEquals(new DualAnnotatedIntRecord(42), Beans.mapToBean(java.util.Map.of("value", 42L), DualAnnotatedIntRecord.class));
    }

    @Test
    public void testClearPropsChecksEachPathAgainstTheEarlierNamesOfTheSameCall() {
        // "mid" is cleared first, so "mid.leaf.name" would then have to create the immutable MiddleLeafRecord: rejected up
        // front, and nothing is cleared (it used to clear title and mid, then fail half-way).
        final SimpleBean leaf = new SimpleBean("Alice", 20);
        final MiddleLeafRecord mid = new MiddleLeafRecord(leaf);
        final ThreeLevelMutableOuter outer = new ThreeLevelMutableOuter();
        outer.setTitle("t");
        outer.setMid(mid);
        assertThrows(UnsupportedOperationException.class, () -> Beans.clearProps(outer, "title", "mid", "mid.leaf.name"));
        assertEquals("t", outer.getTitle());
        assertSame(mid, outer.getMid());
        assertEquals("Alice", leaf.getName());

        // The other order is fine: the leaf's name is cleared in place, then mid.
        Beans.clearProps(outer, "title", "mid.leaf.name", "mid");
        assertNull(outer.getTitle());
        assertNull(outer.getMid());
        assertNull(leaf.getName());

        // A mutable intermediate cleared first is created again by the later nested write, as before.
        final MutableChildOuter mutable = new MutableChildOuter();
        mutable.setTitle("t");
        mutable.setChild(new SimpleBean("Bob", 30));
        Beans.clearProps(mutable, "title", "child", "child.name");
        assertNull(mutable.getTitle());
        assertNotNull(mutable.getChild());
        assertNull(mutable.getChild().getName());
    }

    // Review 2026-11-28: a key whose trailing segments do not resolve ("holder.child.bogus") is also checked against the
    // intermediates the earlier names of the same call clear, so the call reports UnsupportedOperationException (the
    // cleared immutable record "holder" would have to be created) whatever the order of the later keys - it used to report
    // IllegalArgumentException when the unresolvable key came first.
    @Test
    public void testClearPropsUnresolvableKeyIsCheckedAgainstEarlierClearedIntermediates() {
        for (final String[] names : new String[][] { { "holder", "holder.child.bogus", "holder.child.name" },
                { "holder", "holder.child.name", "holder.child.bogus" }, { "holder", "holder.child.bogus" } }) {
            final ComputedEntityChild child = new ComputedEntityChild();
            child.setName("c");
            final ImmutableEntityHolder holder = new ImmutableEntityHolder(child);
            final RecordHolderOuter withChild = new RecordHolderOuter();
            withChild.setHolder(holder);

            assertThrows(UnsupportedOperationException.class, () -> Beans.clearProps(withChild, names), java.util.Arrays.toString(names));
            assertSame(holder, withChild.getHolder(), "nothing is cleared");
            assertEquals("c", child.getName());
        }

        // Without the earlier "holder" the unresolvable key is just unknown, as before.
        final ComputedEntityChild child = new ComputedEntityChild();
        final RecordHolderOuter withChild = new RecordHolderOuter();
        withChild.setHolder(new ImmutableEntityHolder(child));
        assertThrows(IllegalArgumentException.class, () -> Beans.clearProps(withChild, "holder.child.bogus"));
    }

    public static final class ArrayBuilderBean {
        private final int[] ids;
        private final Integer[] boxed;

        private ArrayBuilderBean(final Builder builder) {
            ids = builder.ids;
            boxed = builder.boxed;
        }

        public int[] getIds() {
            return ids;
        }

        public Integer[] getBoxed() {
            return boxed;
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder {
            private int[] ids;
            private Integer[] boxed;

            public Builder ids(final Integer... values) {
                throw new AssertionError("Cannot pass an int[] to Integer...");
            }

            public Builder ids(final java.io.Serializable values) {
                ids = (int[]) values;
                return this;
            }

            public Builder boxed(final Object[] values) {
                boxed = (Integer[]) values;
                return this;
            }

            public Builder boxed(final int... values) {
                throw new AssertionError("Cannot pass an Integer[] to int...");
            }

            public ArrayBuilderBean build() {
                return new ArrayBuilderBean(this);
            }
        }
    }

    @Test
    public void builderPrefersAssignableArrayParametersOverIncompatibleVarargs() {
        final int[] ids = { 1, 2 };
        final Integer[] boxed = { 3, null };
        final ArrayBuilderBean source = ArrayBuilderBean.builder().ids(ids).boxed(boxed).build();
        final ArrayBuilderBean copy = Beans.copy(source);
        assertSame(ids, copy.ids);
        assertSame(boxed, copy.boxed);
        assertEquals(java.io.Serializable.class, Beans.getPropSetter(ArrayBuilderBean.Builder.class, "ids").getParameterTypes()[0]);
        assertEquals(Object[].class, Beans.getPropSetter(ArrayBuilderBean.Builder.class, "boxed").getParameterTypes()[0]);

        final ArrayBuilderBean mapped = Beans.mapToBean(Map.of("ids", ids, "boxed", boxed), ArrayBuilderBean.class);
        assertSame(ids, mapped.ids);
        assertSame(boxed, mapped.boxed);
        final ArrayBuilderBean parsed = N.fromJson(N.toJson(source), ArrayBuilderBean.class);
        assertArrayEquals(ids, parsed.ids);
        assertArrayEquals(boxed, parsed.boxed);
    }

    public static final class OverloadedBuilderBeanA {
        private final List<String> roles;
        private final java.time.LocalDate birthDate;

        private OverloadedBuilderBeanA(final List<String> roles, final java.time.LocalDate birthDate) {
            this.roles = roles;
            this.birthDate = birthDate;
        }

        public List<String> getRoles() {
            return roles;
        }

        public java.time.LocalDate getBirthDate() {
            return birthDate;
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder {
            private List<String> roles;
            private java.time.LocalDate birthDate;

            public Builder roles(final List<String> roles) {
                this.roles = roles;
                return this;
            }

            public Builder roles(final String... roles) {
                this.roles = roles == null ? null : Arrays.asList(roles);
                return this;
            }

            public Builder birthDate(final java.time.LocalDate birthDate) {
                this.birthDate = birthDate;
                return this;
            }

            public Builder birthDate(final String birthDate) {
                this.birthDate = birthDate == null ? null : java.time.LocalDate.parse(birthDate);
                return this;
            }

            public OverloadedBuilderBeanA build() {
                return new OverloadedBuilderBeanA(roles, birthDate);
            }
        }
    }

    public static final class OverloadedBuilderBeanB {
        private final List<String> roles;
        private final java.time.LocalDate birthDate;

        private OverloadedBuilderBeanB(final List<String> roles, final java.time.LocalDate birthDate) {
            this.roles = roles;
            this.birthDate = birthDate;
        }

        public List<String> getRoles() {
            return roles;
        }

        public java.time.LocalDate getBirthDate() {
            return birthDate;
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder {
            private List<String> roles;
            private java.time.LocalDate birthDate;

            public Builder roles(final String... roles) {
                this.roles = roles == null ? null : Arrays.asList(roles);
                return this;
            }

            public Builder roles(final List<String> roles) {
                this.roles = roles;
                return this;
            }

            public Builder birthDate(final String birthDate) {
                this.birthDate = birthDate == null ? null : java.time.LocalDate.parse(birthDate);
                return this;
            }

            public Builder birthDate(final java.time.LocalDate birthDate) {
                this.birthDate = birthDate;
                return this;
            }

            public OverloadedBuilderBeanB build() {
                return new OverloadedBuilderBeanB(roles, birthDate);
            }
        }
    }

    public static class StaticUnderscoreFieldBean {
        private static final String _code = "DEFAULT";
        private String internalCode;

        public String getCode() {
            return internalCode != null ? internalCode : _code;
        }

        public void setCode(final String code) {
            this.internalCode = code;
        }
    }

    public record StaticHelperMethodRecord(String name) {
        private static final String TAG = "v1";

        public String TAG() {
            return TAG;
        }
    }

    public static class StaticMethodPairBean {
        private static int count;
        private String label;

        public int count() {
            return count;
        }

        public void count(final int c) {
            count = c;
        }

        public String getLabel() {
            return label;
        }

        public void setLabel(final String label) {
            this.label = label;
        }
    }

    public static class GenericHolderBase<T> {
        private T value;

        public T getValue() {
            return value;
        }

        public void setValue(final T value) {
            this.value = value;
        }
    }

    public static class JdkOptionalGenericHolder extends GenericHolderBase<java.util.Optional<String>> {
    }

    public static class NullableGenericHolder extends GenericHolderBase<com.landawn.abacus.util.u.Nullable<String>> {
    }

    @Test
    public void testDeepReview20261206BeansFixes() throws Exception {
        // 1. S42-01: Overloaded builder setters deterministically bind to the property-typed overload
        final java.time.LocalDate dob = java.time.LocalDate.of(2000, 1, 2);
        final OverloadedBuilderBeanA srcA = OverloadedBuilderBeanA.builder().roles(List.of("admin", "user")).birthDate(dob).build();
        final OverloadedBuilderBeanA copiedA = Beans.copy(srcA);
        assertEquals(List.class, Beans.getPropSetter(OverloadedBuilderBeanA.Builder.class, "roles").getParameterTypes()[0]);
        assertEquals(java.time.LocalDate.class, Beans.getPropSetter(OverloadedBuilderBeanA.Builder.class, "birthDate").getParameterTypes()[0]);
        assertEquals(List.of("admin", "user"), copiedA.getRoles());
        assertEquals(dob, copiedA.getBirthDate());

        final OverloadedBuilderBeanB copiedB = Beans.copyAs(srcA, OverloadedBuilderBeanB.class);
        assertEquals(List.class, Beans.getPropSetter(OverloadedBuilderBeanB.Builder.class, "roles").getParameterTypes()[0]);
        assertEquals(java.time.LocalDate.class, Beans.getPropSetter(OverloadedBuilderBeanB.Builder.class, "birthDate").getParameterTypes()[0]);
        assertEquals(List.of("admin", "user"), copiedB.getRoles());
        assertEquals(dob, copiedB.getBirthDate());

        final OverloadedBuilderBeanB mappedB = Beans.mapToBean(Map.of("roles", List.of("r1"), "birthDate", dob), OverloadedBuilderBeanB.class);
        assertEquals(List.of("r1"), mappedB.getRoles());
        assertEquals(dob, mappedB.getBirthDate());

        final OverloadedBuilderBeanB fromJsonB = N.fromJson(N.toJson(srcA), OverloadedBuilderBeanB.class);
        assertEquals(List.of("admin", "user"), fromJsonB.getRoles());
        assertEquals(dob, fromJsonB.getBirthDate());

        // 2. S42-02: Static fields never claim property names or turn field-named helpers into bean properties
        assertEquals("code", Beans.getPropNameByMethod(StaticUnderscoreFieldBean.class.getMethod("getCode")));
        assertEquals(List.of("code"), Beans.getPropNameList(StaticUnderscoreFieldBean.class));

        assertEquals(List.of("name"), Beans.getPropNameList(StaticHelperMethodRecord.class));
        assertThrows(IllegalArgumentException.class, () -> Beans.registerPropertyAccessor("TAG", StaticHelperMethodRecord.class.getMethod("TAG")));

        assertEquals(List.of("label"), Beans.getPropNameList(StaticMethodPairBean.class));

        // 3. S42-03: setPropValue(bean, Method, null) on inherited generic setter uses resolved property default
        final JdkOptionalGenericHolder optBox = new JdkOptionalGenericHolder();
        optBox.setValue(java.util.Optional.of("present"));
        final java.lang.reflect.Method genericSetValue = GenericHolderBase.class.getMethod("setValue", Object.class);
        assertEquals(java.util.Optional.empty(), Beans.setPropValue(optBox, genericSetValue, null));
        assertEquals(java.util.Optional.empty(), optBox.getValue());

        final NullableGenericHolder nullableBox = new NullableGenericHolder();
        nullableBox.setValue(com.landawn.abacus.util.u.Nullable.of("present"));
        assertEquals(com.landawn.abacus.util.u.Nullable.empty(), Beans.setPropValue(nullableBox, genericSetValue, null));
        assertEquals(com.landawn.abacus.util.u.Nullable.empty(), nullableBox.getValue());
    }
}
