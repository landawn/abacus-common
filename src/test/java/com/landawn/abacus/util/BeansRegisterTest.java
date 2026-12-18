package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.BeansRegisterTest.BuilderSymmetryBean;

public class BeansRegisterTest extends BeansTestSupport {

    /**
     * Invalidating a bean drops its builder class's metadata too, and that drop has to cover the same pools as
     * the bean's own: a partial drop leaves the builder's <i>lookup</i> getter pool answering from the model the
     * registration just invalidated, and because {@code getPropGetter} reads that pool first, the re-derivation
     * the drop exists to force never runs.
     */
    @Test
    public void testGetPropGetter_BuilderMetadataIsDroppedSymmetrically() {
        final BuilderSymmetryBean bean = BuilderSymmetryBean.builder().name("n").build();

        // The builder is introspected in its own right, so its own getter pools are populated too.
        assertTrue(Beans.getPropGetters(BuilderSymmetryBean.Builder.class).containsKey("note"));
        assertEquals("getNote", Beans.getPropGetter(BuilderSymmetryBean.Builder.class, "note").getName());

        // Introspecting the bean publishes the builder's setter pools as a side effect.
        assertEquals("{name=n}", Beans.beanToMap(bean).toString());

        // Invalidates the bean, and with it the builder class's metadata.
        Beans.registerNonPropertyAccessor(BuilderSymmetryBean.class, "zzzNotAProperty");

        // "note" is no longer a property of the builder. The builder class itself is not in the introspected
        // index any more, so this registration does not re-publish anything for it.
        Beans.registerNonPropertyAccessor(BuilderSymmetryBase.class, "note");

        // Asserted before getPropGetters below, which would re-publish both pools and hide the stale entry.
        assertNull(Beans.getPropGetter(BuilderSymmetryBean.Builder.class, "note"));
        assertFalse(Beans.getPropGetters(BuilderSymmetryBean.Builder.class).containsKey("note"));
        assertEquals("getKeptNote", Beans.getPropGetter(BuilderSymmetryBean.Builder.class, "keptNote").getName());
    }

    // getPropSetters

    /**
     * A second registration against the bean must not make {@code getPropSetters(builderClass)} spin forever.
     *
     * <p>This is the state the asymmetric drop actually reached: the first {@code getPropSetters(builderClass)}
     * after a registration re-derives the builder <i>as a bean in its own right</i> and so publishes its getter
     * pool; the next registration then removed only the setter pools, leaving a pair that
     * {@code loadPropGetSetMethodList} would not republish and {@code getPropSetters} could not stop waiting for.</p>
     *
     * <p>Guarded by a preemptive timeout on purpose: the defect was an unbounded loop, so without the timeout a
     * regression would hang the whole suite instead of failing this one test.</p>
     */
    @Test
    public void testGetPropSetters_BuilderDoesNotSpinAfterRepeatedRegistration() {
        final BuilderInvalidationBean2 bean = BuilderInvalidationBean2.builder().name("n").build();

        Beans.beanToMap(bean);
        Beans.getPropSetters(BuilderInvalidationBean2.Builder.class);

        Beans.registerNonPropertyAccessor(BuilderInvalidationBean2.class, "zzz1");
        Beans.getPropSetters(BuilderInvalidationBean2.Builder.class);
        Beans.registerNonPropertyAccessor(BuilderInvalidationBean2.class, "zzz2");

        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> assertNotNull(Beans.getPropSetters(BuilderInvalidationBean2.Builder.class)));
    }

    /**
     * A registration against the bean must not change <i>what</i> {@code getPropSetters(builderClass)} answers -
     * the two sibling tests above pin termination only.
     *
     * <p>The builder's setter model is a by-product of introspecting the bean, so the lookup has to re-derive it
     * through the bean. A standalone scan of a canonical builder (private fields, fluent one-argument methods)
     * finds no properties at all, and used to publish that empty model in its place: the same call then answered
     * {@code [name]}, then {@code []}, then {@code [name]} again over the life of one JVM, with no error.</p>
     */
    @Test
    public void testGetPropSetters_BuilderKeepsItsContentAfterBeanRegistration() {
        final BuilderContentBean bean = BuilderContentBean.builder().name("n").build();

        assertEquals("{name=n}", Beans.beanToMap(bean).toString());
        assertEquals(1, Beans.getPropSetters(BuilderContentBean.Builder.class).size());

        Beans.registerNonPropertyAccessor(BuilderContentBean.class, "zzzNotAProperty");

        assertEquals(1, Beans.getPropSetters(BuilderContentBean.Builder.class).size());
        assertEquals("name", Beans.getPropSetter(BuilderContentBean.Builder.class, "name").getName());
    }

    /**
     * A registration against the bean must leave {@code getPropSetters(builderClass)} able to answer.
     *
     * <p>Dropping the builder's setter pools is deliberate and is pinned by
     * {@code BeansRegressionBTest.testD6_registrationInvalidatesTheBuilderClassPoolsToo} - the point of this test
     * is only that the drop is <i>symmetric</i>. The builder's getter-pool entry used to survive while its setter
     * entry did not, and {@code loadPropGetSetMethodList} decides "already introspected?" from the getter pool
     * alone, so the re-derivation never happened. What it asserts is therefore termination, not content.</p>
     */
    @Test
    public void testGetPropSetters_BuilderRederivableAfterBeanRegistration() {
        final BuilderInvalidationBean bean = BuilderInvalidationBean.builder().name("n").build();

        assertEquals("{name=n}", Beans.beanToMap(bean).toString());
        assertTrue(Beans.getPropSetters(BuilderInvalidationBean.Builder.class).containsKey("name"));

        Beans.registerNonPropertyAccessor(BuilderInvalidationBean.class, "zzz1");

        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> assertNotNull(Beans.getPropSetters(BuilderInvalidationBean.Builder.class)));
    }

    @Test
    public void testIsRegisteredXmlBindingClass_NonBeanEntry() {
        assertTrue(Beans.isBeanClass(XmlRegistryProbeBean.class));
        Beans.registerNonBeanClass(XmlRegistryProbeBean.class);

        assertFalse(Beans.isRegisteredXmlBindingClass(XmlRegistryProbeBean.class));
        assertFalse(Beans.isBeanClass(XmlRegistryProbeBean.class));

        Beans.registerXmlBindingClass(XmlRegistryProbeBean.class);
        assertTrue(Beans.isRegisteredXmlBindingClass(XmlRegistryProbeBean.class));
    }

    @Test
    public void testRegisterNonBeanClass() {
        class TestNonBean {
            private String value;

            public String getValue() {
                return value;
            }

            public void setValue(String value) {
                this.value = value;
            }
        }

        assertTrue(Beans.isBeanClass(TestNonBean.class));
        Beans.registerNonBeanClass(TestNonBean.class);
        assertFalse(Beans.isBeanClass(TestNonBean.class));

        assertDoesNotThrow(() -> Beans.registerNonBeanClass(NonBean.class));
        assertDoesNotThrow(() -> Beans.registerNonBeanClass(NonBean.class));
    }

    @Test
    public void testRegisterNonPropertyAccessor() {
        assertDoesNotThrow(() -> Beans.registerNonPropertyAccessor(SimpleBean.class, "internal"));
        assertDoesNotThrow(() -> Beans.registerNonPropertyAccessor(SimpleBean.class, "toString"));
        assertDoesNotThrow(() -> Beans.registerNonPropertyAccessor(SimpleBean.class, "nonexistent"));

        assertTrue(Beans.getPropNameList(AccessorCacheBean.class).contains("hidden"));
        assertNotNull(Beans.getPropGetter(AccessorCacheBean.class, "hidden"));

        Beans.registerNonPropertyAccessor(AccessorCacheBean.class, "hidden");

        assertFalse(Beans.getPropNameList(AccessorCacheBean.class).contains("hidden"));
        assertNull(Beans.getPropGetter(AccessorCacheBean.class, "hidden"));
        assertNull(Beans.getPropSetter(AccessorCacheBean.class, "hidden"));
        assertTrue(Beans.getPropNameList(AccessorCacheBean.class).contains("visible"));
    }

    // G020-01: a registration against a nested bean type must also drop the dotted-path getter chains cached for the
    // beans that reach it ("inner.city" on the outer class); otherwise the answer depends on whether the path was read
    // before or after the registration.
    @Test
    public void testRegisterNonPropertyAccessor_dropsNestedPathCacheOfOuterBean() {
        final G020InlineInner inner = new G020InlineInner();
        inner.setCity("NYC");
        inner.setZip("10001");
        final G020InlineOuter outer = new G020InlineOuter();
        outer.setName("o");
        outer.setInner(inner);

        // Read the dotted path once before the registration, so the outer class caches its getter chain.
        assertEquals("NYC", Beans.getPropValue(outer, "inner.city"));
        assertEquals("10001", Beans.getPropValue(outer, "inner.zip"));

        Beans.registerNonPropertyAccessor(G020InlineInner.class, "city");

        assertFalse(Beans.getPropNameList(G020InlineInner.class).contains("city"));
        // Same answer as for a path that was never read before the registration.
        assertNull(Beans.getPropValue(outer, "inner.city", true));
        assertFalse(Beans.getPropValueIfPresent(outer, "inner.city").isPresent());
        assertThrows(IllegalArgumentException.class, () -> Beans.getPropValue(outer, "inner.city"));
        // An unaffected path through the same nested bean still resolves.
        assertEquals("10001", Beans.getPropValue(outer, "inner.zip"));
    }

    // registerPropertyAccessor

    @Test
    public void testRegisterPropertyAccessor() throws Exception {
        Method getName = SimpleBean.class.getMethod("getName");
        Beans.registerPropertyAccessor("name", getName);
        assertDoesNotThrow(() -> Beans.registerPropertyAccessor("name", getName));

        Method setName = SimpleBean.class.getMethod("setName", String.class);
        Beans.registerPropertyAccessor("name", setName);

        Method setAge = SimpleBean.class.getMethod("setAge", int.class);
        assertDoesNotThrow(() -> Beans.registerPropertyAccessor("age", setAge));

        Method toStringMethod = Object.class.getMethod("toString");
        assertThrows(IllegalArgumentException.class, () -> Beans.registerPropertyAccessor("invalid", toStringMethod));
        assertThrows(IllegalArgumentException.class, () -> Beans.registerPropertyAccessor("name", toStringMethod));

        Method getActive = SimpleBean.class.getMethod("getActive");
        assertThrows(IllegalArgumentException.class, () -> Beans.registerPropertyAccessor("name", getActive));
    }

    @Test
    public void testRegisterPropertyAccessor_AliasAfterMiss() throws Exception {
        assertNull(Beans.getPropGetter(CustomAccessorBean.class, "alias"));

        Method getter = CustomAccessorBean.class.getMethod("getValue");
        Method setter = CustomAccessorBean.class.getMethod("setValue", String.class);
        Beans.registerPropertyAccessor("alias", getter);
        Beans.registerPropertyAccessor("alias", setter);

        assertEquals(getter, Beans.getPropGetter(CustomAccessorBean.class, "alias"));
        assertEquals(setter, Beans.getPropSetter(CustomAccessorBean.class, "alias"));
        assertTrue(Beans.getPropNameList(CustomAccessorBean.class).contains("alias"));
    }

    @Test
    public void testRegisterPropertyAccessor_AmbiguousInterfaces() throws Exception {
        Beans.registerPropertyAccessor("ambiguousAlias", LeftAmbiguousPropertyAccessor.class.getMethod("getLeftValue"));
        Beans.registerPropertyAccessor("ambiguousAlias", RightAmbiguousPropertyAccessor.class.getMethod("getRightValue"));
        assertThrows(IllegalArgumentException.class, () -> Beans.getPropGetter(AmbiguousPropertyAccessorBean.class, "ambiguousAlias"));
    }

    @Test
    public void testRegisterPropertyAccessor_DoesNotDependOnPriorLookup() throws Exception {
        Beans.registerPropertyAccessor("VALUE", BeansAccessorAFixture.class.getMethod("getOther"));
        assertEquals("getValue", Beans.getPropGetter(BeansAccessorBFixture.class, "VALUE").getName());

        Beans.registerPropertyAccessor("VALUE", BeansAccessorBFixture.class.getMethod("getOther"));
        assertEquals("getOther", Beans.getPropGetter(BeansAccessorAFixture.class, "VALUE").getName());
        assertEquals("getOther", Beans.getPropGetter(BeansAccessorBFixture.class, "VALUE").getName());

        assertThrows(IllegalArgumentException.class, () -> Beans.registerPropertyAccessor("value", BeansAccessorAFixture.class.getMethod("getOther")));
        Beans.registerPropertyAccessor("value", BeansAccessorAFixture.class.getMethod("getValue"));
    }

    @Test
    public void testRegisterPropertyAccessor_InheritedAlias() throws Exception {
        String alias = "inheritedAlias";
        assertNull(Beans.getPropGetter(CachedPropertyAccessorSubclass.class, alias));
        assertNull(Beans.getBeanInfo(CachedPropertyAccessorSubclass.class).getPropInfo(alias));

        Method getter = PropertyAccessorBaseBean.class.getMethod("getValue");
        Method setter = PropertyAccessorBaseBean.class.getMethod("setValue", String.class);
        Beans.registerPropertyAccessor(alias, getter);
        Beans.registerPropertyAccessor(alias, setter);

        assertEquals(getter, Beans.getPropGetter(CachedPropertyAccessorSubclass.class, alias));
        assertEquals(setter, Beans.getPropSetter(CachedPropertyAccessorSubclass.class, alias));
        assertEquals(getter, Beans.getPropGetter(LatePropertyAccessorSubclass.class, alias));
        assertNotNull(Beans.getBeanInfo(LatePropertyAccessorSubclass.class).getPropInfo(alias));

        LatePropertyAccessorSubclass bean = new LatePropertyAccessorSubclass();
        Beans.setPropValue(bean, alias, "registered-on-base");
        assertEquals("registered-on-base", Beans.getPropValue(bean, alias));
    }

    @Test
    public void testRegisterPropertyAccessor_SubclassWins() throws Exception {
        Method baseGetter = PropertyAccessorOverrideBaseBean.class.getMethod("getBaseValue");
        Method baseSetter = PropertyAccessorOverrideBaseBean.class.getMethod("setBaseValue", String.class);

        Method baseFirstGetter = BaseFirstPropertyAccessorSubclass.class.getMethod("getChildValue");
        Method baseFirstSetter = BaseFirstPropertyAccessorSubclass.class.getMethod("setChildValue", String.class);
        Beans.registerPropertyAccessor("baseFirstAlias", baseGetter);
        Beans.registerPropertyAccessor("baseFirstAlias", baseSetter);
        Beans.registerPropertyAccessor("baseFirstAlias", baseFirstGetter);
        Beans.registerPropertyAccessor("baseFirstAlias", baseFirstSetter);

        assertEquals(baseFirstGetter, Beans.getPropGetter(BaseFirstPropertyAccessorSubclass.class, "baseFirstAlias"));
        assertEquals(baseGetter, Beans.getPropGetter(PropertyAccessorOverrideBaseBean.class, "baseFirstAlias"));

        Method subclassFirstGetter = SubclassFirstPropertyAccessorSubclass.class.getMethod("getChildValue");
        Method subclassFirstSetter = SubclassFirstPropertyAccessorSubclass.class.getMethod("setChildValue", String.class);
        Beans.registerPropertyAccessor("subclassFirstAlias", subclassFirstGetter);
        Beans.registerPropertyAccessor("subclassFirstAlias", subclassFirstSetter);
        Beans.registerPropertyAccessor("subclassFirstAlias", baseGetter);
        Beans.registerPropertyAccessor("subclassFirstAlias", baseSetter);

        assertEquals(subclassFirstGetter, Beans.getPropGetter(SubclassFirstPropertyAccessorSubclass.class, "subclassFirstAlias"));
        assertEquals(baseGetter, Beans.getPropGetter(PropertyAccessorOverrideBaseBean.class, "subclassFirstAlias"));
    }

    @Test
    public void testRegisterXmlBindingClass() {
        Beans.registerXmlBindingClass(SimpleBean.class);
        assertTrue(Beans.isRegisteredXmlBindingClass(SimpleBean.class));
        Beans.registerXmlBindingClass(SimpleBean.class);
        assertTrue(Beans.isRegisteredXmlBindingClass(SimpleBean.class));

        class XMLBean {
            private String data;

            public String getData() {
                return data;
            }

            public void setData(String data) {
                this.data = data;
            }
        }

        assertFalse(Beans.isRegisteredXmlBindingClass(XMLBean.class));
        Beans.registerXmlBindingClass(XMLBean.class);
        assertTrue(Beans.isRegisteredXmlBindingClass(XMLBean.class));
        assertFalse(Beans.isRegisteredXmlBindingClass(CollectionBean.class));
    }

    /**
     * A builder-based bean used only by the builder-invalidation tests below, so that the registrations they
     * perform (which are permanent and process-wide) cannot leak into any other test's expectations.
     */
    public static class BuilderInvalidationBean {
        private String name;

        private BuilderInvalidationBean(final String name) {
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

            public BuilderInvalidationBean build() {
                return new BuilderInvalidationBean(name);
            }
        }
    }

    /** Separate class from {@link BuilderInvalidationBean} so the two tests cannot influence each other. */
    public static class BuilderInvalidationBean2 {
        private String name;

        private BuilderInvalidationBean2(final String name) {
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

            public BuilderInvalidationBean2 build() {
                return new BuilderInvalidationBean2(name);
            }
        }
    }

    /** Separate class again, so no other test's introspection order can reach this one. */
    public static class BuilderContentBean {
        private String name;

        private BuilderContentBean(final String name) {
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

            public BuilderContentBean build() {
                return new BuilderContentBean(name);
            }
        }
    }

    /**
     * Gives {@link BuilderSymmetryBean.Builder} two properties of its own: one a registration takes away, and one
     * that keeps the builder a bean class in its own right afterwards.
     */
    public static class BuilderSymmetryBase {
        private String note;
        private String keptNote;

        public String getNote() {
            return note;
        }

        public void setNote(final String note) {
            this.note = note;
        }

        public String getKeptNote() {
            return keptNote;
        }

        public void setKeptNote(final String keptNote) {
            this.keptNote = keptNote;
        }
    }

    /** Separate class again, so no other test's introspection order can reach this one. */
    public static class BuilderSymmetryBean {
        private String name;

        private BuilderSymmetryBean(final String name) {
            this.name = name;
        }

        public String getName() {
            return name;
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder extends BuilderSymmetryBase {
            private String name;

            public Builder name(final String name) {
                this.name = name;
                return this;
            }

            public BuilderSymmetryBean build() {
                return new BuilderSymmetryBean(name);
            }
        }
    }

    public static class G020InlineInner {
        private String city;
        private String zip;

        public String getCity() {
            return city;
        }

        public void setCity(final String city) {
            this.city = city;
        }

        public String getZip() {
            return zip;
        }

        public void setZip(final String zip) {
            this.zip = zip;
        }
    }

    public static class G020InlineOuter {
        private String name;
        private G020InlineInner inner;

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }

        public G020InlineInner getInner() {
            return inner;
        }

        public void setInner(final G020InlineInner inner) {
            this.inner = inner;
        }
    }

    // ---- deep review 2026-09-25 G020 end ----

    @Test
    public void testRegisterPropertyAccessor_BuilderClassCustomSetterAppliedAndRefreshed() throws Exception {
        Beans.registerPropertyAccessor("code", BuilderCustomSetterPreBean.Builder.class.getMethod("setCustomCode", String.class));

        assertEquals("setCustomCode", Beans.getPropSetter(BuilderCustomSetterPreBean.Builder.class, "code").getName());
        final BuilderCustomSetterPreBean pre = Beans.mapToBean(Map.of("name", "alpha", "code", "c1"), BuilderCustomSetterPreBean.class);
        assertEquals("alpha", pre.getName());
        assertEquals("c1", pre.getCode());

        final BuilderCustomSetterPostBean before = Beans.mapToBean(Map.of("name", "beta"), BuilderCustomSetterPostBean.class);
        assertEquals("beta", before.getName());
        assertNull(before.getCode());

        Beans.registerPropertyAccessor("code", BuilderCustomSetterPostBean.Builder.class.getMethod("setCustomCode", String.class));

        assertEquals("setCustomCode", Beans.getPropSetter(BuilderCustomSetterPostBean.Builder.class, "code").getName());
        final BuilderCustomSetterPostBean after = Beans.mapToBean(Map.of("name", "beta", "code", "c2"), BuilderCustomSetterPostBean.class);
        assertEquals("beta", after.getName());
        assertEquals("c2", after.getCode());
    }

    public static final class BuilderCustomSetterPreBean {
        private final String name;
        private final String code;

        private BuilderCustomSetterPreBean(final String name, final String code) {
            this.name = name;
            this.code = code;
        }

        public String getName() {
            return name;
        }

        public String getCode() {
            return code;
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder {
            private String name;
            private String code;

            public Builder name(final String name) {
                this.name = name;
                return this;
            }

            public Builder setCustomCode(final String code) {
                this.code = code;
                return this;
            }

            public BuilderCustomSetterPreBean build() {
                return new BuilderCustomSetterPreBean(name, code);
            }
        }
    }

    public static final class BuilderCustomSetterPostBean {
        private final String name;
        private final String code;

        private BuilderCustomSetterPostBean(final String name, final String code) {
            this.name = name;
            this.code = code;
        }

        public String getName() {
            return name;
        }

        public String getCode() {
            return code;
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder {
            private String name;
            private String code;

            public Builder name(final String name) {
                this.name = name;
                return this;
            }

            public Builder setCustomCode(final String code) {
                this.code = code;
                return this;
            }

            public BuilderCustomSetterPostBean build() {
                return new BuilderCustomSetterPostBean(name, code);
            }
        }
    }

    @Test
    public void testRegisterPropertyAccessor_PrivateNestedBeanClassAccessible() throws Exception {
        Beans.registerPropertyAccessor("label", PrivateRegisteredAccessorBean.class.getMethod("getCustomLabel"));
        Beans.registerPropertyAccessor("label", PrivateRegisteredAccessorBean.class.getMethod("setCustomLabel", String.class));

        final PrivateRegisteredAccessorBean bean = new PrivateRegisteredAccessorBean();
        Beans.setPropValue(bean, "label", "first");
        assertEquals("first", Beans.getPropValue(bean, "label"));
        assertEquals(Map.of("customLabel", "first", "label", "first"), Beans.beanToMap(bean));
        assertEquals(Map.of("label", "first"), Beans.beanToMap(bean, N.asSet("label")));

        final PrivateRegisteredAccessorBean fromMap = Beans.mapToBean(Map.of("label", "second"), PrivateRegisteredAccessorBean.class);
        assertEquals("second", fromMap.getCustomLabel());
    }

    private static final class PrivateRegisteredAccessorBean {
        private String rawLabel;

        public PrivateRegisteredAccessorBean() {
        }

        public String getCustomLabel() {
            return rawLabel;
        }

        public void setCustomLabel(final String label) {
            this.rawLabel = label;
        }
    }

    @Test
    public void testRegisterXmlBindingClass_ConcreteBaseDemotionInvalidatesSubclass() {
        Beans.registerXmlBindingClass(XmlDemoteBaseBean.class);
        assertTrue(Beans.isRegisteredXmlBindingClass(XmlDemoteBaseBean.class));
        assertTrue(Beans.isRegisteredXmlBindingClass(XmlDemoteChildBean.class));

        assertTrue(Beans.getPropNameList(XmlDemoteChildBean.class).contains("items"));
        final XmlDemoteChildBean populatedBeforeDemotion = Beans.mapToBean(Map.of("items", List.of("a", "b")), XmlDemoteChildBean.class);
        assertEquals(List.of("a", "b"), populatedBeforeDemotion.getItems());

        assertFalse(Beans.getPropNameList(XmlDemoteBaseBean.class).contains("items"));
        assertFalse(Beans.isRegisteredXmlBindingClass(XmlDemoteBaseBean.class));
        assertFalse(Beans.isRegisteredXmlBindingClass(XmlDemoteChildBean.class));
        assertFalse(Beans.getPropNameList(XmlDemoteChildBean.class).contains("items"));
        assertThrows(IllegalArgumentException.class, () -> Beans.mapToBean(Map.of("items", List.of("x")), false, XmlDemoteChildBean.class));
    }

    public static class XmlDemoteBaseBean {
        private String title;
        protected final List<String> items = new ArrayList<>();

        public XmlDemoteBaseBean(final String title, final int unused) {
            this.title = title;
        }

        public String getTitle() {
            return title;
        }

        public void setTitle(final String title) {
            this.title = title;
        }

        public List<String> getItems() {
            return items;
        }
    }

    public static class XmlDemoteChildBean extends XmlDemoteBaseBean {
        public XmlDemoteChildBean() {
            super("default", 0);
        }
    }

    @Retention(RetentionPolicy.RUNTIME)
    public @interface DiffIgnore {
    }

    @Test
    public void testGetIgnoredPropNamesForDiff_RefreshedAfterNonPropertyRegistration() {
        assertEquals(Set.of("secretA", "secretB"), Beans.getIgnoredPropNamesForDiff(DiffIgnoreRefreshBean.class));

        Beans.registerNonPropertyAccessor(DiffIgnoreRefreshBean.class, "secretB");

        assertEquals(Set.of("secretA"), Beans.getIgnoredPropNamesForDiff(DiffIgnoreRefreshBean.class));
    }

    public static class DiffIgnoreRefreshBean {
        private String visible;
        @DiffIgnore
        private String secretA;
        @DiffIgnore
        private String secretB;

        public String getVisible() {
            return visible;
        }

        public void setVisible(final String visible) {
            this.visible = visible;
        }

        public String getSecretA() {
            return secretA;
        }

        public void setSecretA(final String secretA) {
            this.secretA = secretA;
        }

        public String getSecretB() {
            return secretB;
        }

        public void setSecretB(final String secretB) {
            this.secretB = secretB;
        }
    }
}
