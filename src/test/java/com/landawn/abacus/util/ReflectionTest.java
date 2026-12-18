package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Serializable;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.stream.IntStream;

public class ReflectionTest extends TestBase {

    public static class X {
        public long m_01() {
            return m_11();
        }

        public long m_02() {
            return m_12();
        }

        public static long m_11() {
            long sum = IntStream.range(0, 10).sum();
            assertEquals(45, sum);
            return sum;
        }

        public static long m_12() {
            long sum = IntStream.range(0, 10000).sum();
            assertEquals(49995000, sum);
            return sum;
        }
    }

    public static class TestClass {
        public String publicField = "default";
        private String privateField = "privateValue";
        private int intField = 42;

        public TestClass() {
        }

        public TestClass(String value) {
            this.publicField = value;
        }

        public TestClass(String value, int intValue) {
            this.publicField = value;
            this.intField = intValue;
        }

        public String getPublicField() {
            return publicField;
        }

        public void setPublicField(String value) {
            this.publicField = value;
        }

        public String concat(String a, String b) {
            return a + b;
        }

        public int calculate(int a, int b) {
            return a + b;
        }

        public void voidMethod() {
        }

        public String overloadedMethod(String value) {
            return value;
        }

        public String overloadedMethod(String value, int num) {
            return value + num;
        }

        public String typed(int value) {
            return "int:" + value;
        }

        public String typed(String value) {
            return "str:" + value;
        }

        private String privateConcat(String a, String b) {
            return a + b;
        }

        private void privateSetField(String value) {
            this.publicField = value;
        }
    }

    public static class NullOverloadTarget {
        private Object value;

        public NullOverloadTarget() {
        }

        public NullOverloadTarget(final int value) {
            this.value = value;
        }

        public NullOverloadTarget(final String value) {
            this.value = value;
        }

        public String set(final int value) {
            this.value = value;
            return "int";
        }

        public String set(final String value) {
            this.value = value;
            return "string";
        }
    }

    public static class SpecificConstructorTarget {
        private final String selected;

        public SpecificConstructorTarget(final Object value) {
            selected = "object";
        }

        public SpecificConstructorTarget(final CharSequence value) {
            selected = "charSequence";
        }
    }

    public static class SpecificMethodParent {
        public String select(final CharSequence value) {
            return "charSequence";
        }
    }

    public static class SpecificMethodTarget extends SpecificMethodParent {
        public String select(final Object value) {
            return "object";
        }
    }

    public static class AmbiguousConstructorTarget {
        public AmbiguousConstructorTarget(final CharSequence value) {
        }

        public AmbiguousConstructorTarget(final Serializable value) {
        }
    }

    public static class AmbiguousMethodTarget {
        public String select(final CharSequence value) {
            return "charSequence";
        }

        public String select(final Serializable value) {
            return "serializable";
        }
    }

    public interface Greeter {
        default String greet(String name) {
            return "Hello " + name;
        }
    }

    public static class GreeterImpl implements Greeter {
    }

    public static class PrimitiveTestClass {
        public int intValue = 10;
        public boolean boolValue = true;
        public double doubleValue = 3.14;

        public PrimitiveTestClass() {
        }

        public PrimitiveTestClass(int value) {
            this.intValue = value;
        }

        public int multiply(int a, int b) {
            return a * b;
        }

        public boolean isPositive(int value) {
            return value > 0;
        }
    }

    public static class PrimitiveWideningTarget {
        private final long constructedValue;

        public PrimitiveWideningTarget(final long value) {
            constructedValue = value;
        }

        public long constructedValue() {
            return constructedValue;
        }

        public String select(final int value) {
            return "int:" + value;
        }

        public String select(final long value) {
            return "long:" + value;
        }

        public long longOnly(final long value) {
            return value;
        }
    }

    public static class InvocationPhaseTarget {
        public String select(final Number value) {
            return "number";
        }

        public String select(final long value) {
            return "long";
        }
    }

    public static class SubTestClass extends TestClass {
        public String subField = "subValue";

        public SubTestClass() {
            super("publicValue");
        }

        @Override
        public String getPublicField() {
            return "sub:" + super.getPublicField();
        }

        public String getSubField() {
            return subField;
        }
    }

    public static class ShadowedFieldParent {
        public String value = "parent";
        public long number;
        public double decimal;
    }

    public static class ShadowedFieldChild extends ShadowedFieldParent {
        private String value = "child";
    }

    public static class StaticShadowedFieldChild extends ShadowedFieldParent {
        public static String value = "static child";
    }

    public static class FinalFieldHolder {
        // Deliberately NOT compile-time constants: a "final String f = \"old\"" initializer would be inlined
        // at every read site and hide whether the write actually landed.
        public final String text;
        public final int number;

        FinalFieldHolder(final String text, final int number) {
            this.text = text;
            this.number = number;
        }
    }

    public static class VarargsTarget {
        public VarargsTarget() {
        }

        public VarargsTarget(final String... parts) {
        }

        public String va(final String... s) {
            return "va n=" + s.length;
        }

        public String plain(final String a, final String b) {
            return "plain";
        }
    }

    public static class NoStaticMembers {
        public String instanceField = "instance";

        public String instanceMethod() {
            return "instanceMethod";
        }

        public static String staticMethod() {
            return "staticMethod";
        }
    }

    @Test
    public void testOn() {
        assertThrows(IllegalArgumentException.class, () -> Reflection.on((Class<Object>) null));
        // All three factories diagnose a null argument the same way, with the argument name.
        assertThrows(IllegalArgumentException.class, () -> Reflection.on((Object) null));
        assertThrows(IllegalArgumentException.class, () -> Reflection.on((String) null));
        assertThrows(IllegalArgumentException.class, () -> Reflection.on(""));
        assertTrue(Reflection.clsFieldPool instanceof ClassValue);
        assertTrue(Reflection.clsConstructorPool instanceof ClassValue);
        assertTrue(Reflection.clsMethodPool instanceof ClassValue);

        TestClass instance = new TestClass("direct");
        assertSame(instance, new Reflection<>(TestClass.class, instance).instance());
        assertSame(instance, Reflection.on(instance).instance());
        assertNotNull(Reflection.on(TestClass.class));
        assertNull(Reflection.on(TestClass.class).instance());
        assertNotNull(Reflection.on("com.landawn.abacus.util.ReflectionTest$TestClass").newInstance().instance());
        assertThrows(RuntimeException.class, () -> Reflection.on("non.existent.Class"));
    }

    @Test
    public void testNewInstance() {
        assertEquals("default", Reflection.on(TestClass.class).newInstance().instance().publicField);
        assertEquals("custom", Reflection.on(TestClass.class).newInstance("custom").instance().publicField);
        assertEquals("custom", Reflection.on(TestClass.class).newInstance("custom", 100).instance().publicField);
        assertNotNull(Reflection.on(TestClass.class).newInstance(new Object[0]).instance());
        assertNotNull(Reflection.on(TestClass.class).newInstance((Object) null).instance());
        assertNull(Reflection.on(NullOverloadTarget.class).newInstance((Object) null).instance().value);
        assertEquals("charSequence", Reflection.on(SpecificConstructorTarget.class).newInstance(new StringBuilder("value")).instance().selected);

        RuntimeException ambiguous = assertThrows(RuntimeException.class, () -> Reflection.on(AmbiguousConstructorTarget.class).newInstance("value"));
        assertTrue(ambiguous.getMessage().contains("Ambiguous constructor"));
        assertThrows(RuntimeException.class, () -> Reflection.on(TestClass.class).newInstance(123, "invalid", true));

        TestClass fromClassName = Reflection.<TestClass> on("com.landawn.abacus.util.ReflectionTest$TestClass").newInstance("fromClassName").instance();
        assertEquals("fromClassName", fromClassName.publicField);
        Reflection<TestClass> ref = Reflection.on(TestClass.class);
        assertEquals("first", ref.newInstance("first").instance().publicField);
        assertEquals("second", ref.newInstance("second").instance().publicField);
        assertEquals(42, Reflection.on(PrimitiveTestClass.class).newInstance(42).instance().intValue);
    }

    @Test
    public void testGetAndSet() {
        TestClass target1 = new TestClass();
        TestClass target2 = new TestClass();
        Reflection.on(target1).get("publicField");
        Reflection.on(target1).set("publicField", "value1");
        Reflection.on(target2).set("publicField", "value2");
        assertEquals("value1", target1.publicField);
        assertEquals("value2", target2.publicField);

        TestClass instance = new TestClass("test value");
        Reflection<TestClass> ref = Reflection.on(instance);
        assertEquals("test value", ref.get("publicField"));
        ref.set("publicField", "v1").set("publicField", "v2");
        assertEquals("v2", instance.publicField);
        ref.set("publicField", null);
        assertNull(instance.publicField);
        assertThrows(RuntimeException.class, () -> ref.get("nonExistentField"));
        assertThrows(RuntimeException.class, () -> ref.set("nonExistentField", "value"));

        SubTestClass sub = new SubTestClass();
        assertEquals("publicValue", Reflection.on(sub).get("publicField"));
        assertEquals("subValue", Reflection.on(sub).get("subField"));
        assertEquals("privateValue", Reflection.on(sub).get("privateField"));
        Reflection.on(sub).set("privateField", "updated");
        assertEquals("updated", Reflection.on(sub).get("privateField"));

        PrimitiveTestClass primitive = new PrimitiveTestClass();
        Reflection<PrimitiveTestClass> pref = Reflection.on(primitive);
        Integer intValue = pref.get("intValue");
        assertEquals(10, intValue);
        pref.set("intValue", 20);
        assertEquals(20, primitive.intValue);
        Boolean boolValue = pref.get("boolValue");
        assertTrue(boolValue);
        pref.set("boolValue", false);
        assertFalse(primitive.boolValue);
        Double doubleValue = pref.get("doubleValue");
        assertEquals(3.14, doubleValue, 0.001);
        pref.set("doubleValue", 2.718);
        Double updated = pref.get("doubleValue");
        assertEquals(2.718, updated, 0.001);
    }

    @Test
    public void testGetAndSet_EdgeCase() {
        ShadowedFieldChild child = new ShadowedFieldChild();
        Reflection<ShadowedFieldChild> reflection = Reflection.on(child);
        assertEquals("child", reflection.get("value"));
        assertSame(reflection, reflection.set("value", "updated"));
        assertEquals("updated", child.value);
        assertEquals("parent", ((ShadowedFieldParent) child).value);

        ShadowedFieldParent parent = new ShadowedFieldParent();
        Reflection<ShadowedFieldParent> pref = Reflection.on(parent);
        pref.set("number", Integer.valueOf(7));
        pref.set("decimal", Float.valueOf(1.5f));
        assertEquals(7L, parent.number);
        assertEquals(1.5d, parent.decimal);
        pref.set("number", Character.valueOf('A'));
        assertEquals(65L, parent.number);
        assertThrows(RuntimeException.class, () -> pref.set("number", Double.valueOf(1.5d)));
        assertEquals(65L, parent.number);
        assertThrows(RuntimeException.class, () -> pref.set("number", null));
        assertEquals(65L, parent.number);
        pref.set("value", null);
        assertNull(parent.value);

        String original = StaticShadowedFieldChild.value;
        try {
            StaticShadowedFieldChild target = new StaticShadowedFieldChild();
            Reflection<StaticShadowedFieldChild> sref = Reflection.on(target);
            assertEquals(original, sref.get("value"));
            sref.set("value", "updated static");
            assertEquals("updated static", StaticShadowedFieldChild.value);
            assertEquals("parent", ((ShadowedFieldParent) target).value);
            assertEquals("updated static", Reflection.on(StaticShadowedFieldChild.class).get("value"));
        } finally {
            StaticShadowedFieldChild.value = original;
        }
    }

    @Test
    public void testInvoke() {
        TestClass target = new TestClass();
        Reflection<TestClass> ref = Reflection.on(target);
        Integer calculated = ref.invoke("calculate", 5, 3);
        assertEquals(8, calculated);
        assertEquals("default", ref.invoke("getPublicField"));
        assertEquals("test", ref.invoke("overloadedMethod", "test"));
        assertEquals("test123", ref.invoke("overloadedMethod", "test", 123));
        assertEquals("str:hello", ref.invoke("typed", "hello"));
        assertEquals("int:5", ref.invoke("typed", 5));
        assertEquals("Hello World", ref.invoke("concat", "Hello", " World"));
        assertNull(ref.invoke("voidMethod"));
        assertEquals("null World", ref.invoke("concat", null, " World"));
        assertEquals("null World", ref.invoke("concat", (Object) null, " World"));
        assertThrows(RuntimeException.class, () -> ref.invoke("nonExistentMethod"));
        for (int i = 0; i < 3; i++) {
            assertEquals("test" + i, ref.invoke("concat", "test", String.valueOf(i)));
            Integer looped = ref.invoke("calculate", i, 1);
            assertEquals(i + 1, looped);
        }

        assertEquals("charSequence", Reflection.on(new SpecificMethodTarget()).invoke("select", new StringBuilder("value")));
        RuntimeException ambiguous = assertThrows(RuntimeException.class, () -> Reflection.on(new AmbiguousMethodTarget()).invoke("select", "value"));
        assertTrue(ambiguous.getMessage().contains("Ambiguous method"));
        Integer inherited = Reflection.on(new SubTestClass()).invoke("calculate", 4, 6);
        assertEquals(10, inherited);
        assertEquals("sub:publicValue", Reflection.on(new SubTestClass()).invoke("getPublicField"));
        assertEquals("subValue", Reflection.on(new SubTestClass()).invoke("getSubField"));

        NullOverloadTarget nullTarget = new NullOverloadTarget();
        assertEquals("string", Reflection.on(nullTarget).invoke("set", (Object) null));
        assertNull(nullTarget.value);

        PrimitiveTestClass primitive = new PrimitiveTestClass();
        Integer product = Reflection.on(primitive).invoke("multiply", 4, 5);
        assertEquals(20, product);
        Boolean positive = Reflection.on(primitive).invoke("isPositive", 10);
        assertTrue(positive);
        Boolean negative = Reflection.on(primitive).invoke("isPositive", -5);
        assertFalse(negative);
    }

    @Test
    public void testInvoke_EdgeCase() {
        PrimitiveWideningTarget target = Reflection.on(PrimitiveWideningTarget.class).newInstance(42).instance();
        assertEquals(42L, target.constructedValue());
        Long widened = Reflection.on(target).invoke("longOnly", 7);
        assertEquals(7L, widened.longValue());
        assertEquals("int:7", Reflection.on(new PrimitiveWideningTarget(0)).invoke("select", 7));
        assertEquals("number", Reflection.on(new InvocationPhaseTarget()).invoke("select", 7));

        TestClass privateTarget = new TestClass();
        assertEquals("ab", Reflection.on(privateTarget).invoke("privateConcat", "a", "b"));
        assertEquals("xy", Reflection.on(new SubTestClass()).invoke("privateConcat", "x", "y"));
        Integer hash = Reflection.on(privateTarget).invoke("hashCode");
        assertEquals(privateTarget.hashCode(), hash);
        assertEquals(privateTarget.toString(), Reflection.on(privateTarget).invoke("toString"));
        assertEquals("Hello World", Reflection.on(new GreeterImpl()).invoke("greet", "World"));
        for (int i = 0; i < 3; i++) {
            assertEquals("a" + i, Reflection.on(privateTarget).invoke("privateConcat", "a", String.valueOf(i)));
        }
    }

    @Test
    public void testCall() {
        TestClass instance = new TestClass();
        Reflection<TestClass> ref = Reflection.on(instance);
        assertSame(ref, ref.call("voidMethod"));
        assertSame(ref, ref.call("setPublicField", "new value"));
        assertEquals("new value", instance.publicField);
        assertSame(ref, ref.call("setPublicField", "chained").call("voidMethod"));
        assertEquals("chained", instance.publicField);
        ref.call("setPublicField", "a").call("setPublicField", "b").call("setPublicField", "c");
        assertEquals("c", instance.publicField);
        assertThrows(RuntimeException.class, () -> ref.call("nonExistentMethod"));

        TestClass privateTarget = new TestClass();
        Reflection<TestClass> pref = Reflection.on(privateTarget);
        assertSame(pref, pref.call("privateSetField", "viaPrivate"));
        assertEquals("viaPrivate", privateTarget.publicField);
    }

    @Test
    public void testPairAndXViaReflection() {
        assertEquals("left", Reflection.on(Pair.class).newInstance("left", 2).invoke("left"));
        assertEquals("right", Reflection.on(Pair.class).newInstance("left", 2).call("setRight", "right").invoke("right"));
        assertNull(Reflection.on(Pair.class).newInstance("left", 2).call("setRight", new Object[] { null }).invoke("right"));
        assertEquals("right", Reflection.on(Pair.class).newInstance("left", 2).call("set", null, "right").invoke("right"));
        assertEquals(45L, X.m_11());
        assertEquals(49995000L, X.m_12());
        Long m01 = Reflection.on(X.class).newInstance().invoke("m_01");
        Long m02 = Reflection.on(X.class).newInstance().invoke("m_02");
        Long m11 = Reflection.on(X.class).newInstance().invoke("m_11");
        Long m12 = Reflection.on(X.class).newInstance().invoke("m_12");
        assertEquals(45L, m01);
        assertEquals(49995000L, m02);
        assertEquals(45L, m11);
        assertEquals(49995000L, m12);
        assertDoesNotThrow(() -> new X().m_01());
        assertDoesNotThrow(() -> new X().m_02());
    }

    /**
     * A {@code final} instance field is written through standard reflection, whether or not the optional
     * reflectasm jar happens to be on the classpath. ReflectASM's generated accessor cannot assign a final
     * field - its {@code putfield} is rejected with {@link IllegalAccessError} when that {@code putfield} is
     * resolved - and an {@code Error} escaped both the inner ReflectASM fallback and the outer {@code catch}
     * list, so merely having the optional dependency present broke a write the fallback performs correctly.
     */
    @Test
    public void reviewFixes20260911_setWritesAFinalInstanceFieldEvenWhenReflectAsmIsOnTheClasspath() throws Exception {
        final FinalFieldHolder holder = new FinalFieldHolder(new String("old"), 1);

        final Reflection<FinalFieldHolder> reflection = Reflection.on(holder);
        assertSame(reflection, reflection.set("text", "new"));
        assertSame(reflection, reflection.set("number", 7));

        // Read back reflectively: a final field read can otherwise be folded away.
        assertEquals("new", FinalFieldHolder.class.getDeclaredField("text").get(holder));
        assertEquals(7, FinalFieldHolder.class.getDeclaredField("number").get(holder));
        assertEquals("new", reflection.get("text"));
        assertEquals(7, (Integer) reflection.get("number"));
    }

    /**
     * Pins the varargs contract documented on {@code invoke}/{@code call}/{@code newInstance}: a variable-arity
     * member is matched on its DECLARED arity only, exactly as plain {@code java.lang.reflect} does. Spreading
     * the elements - or omitting them - never matches, so the trailing array must be passed explicitly and cast.
     */
    @Test
    public void reviewFixes20260911_varargsMembersAreMatchedOnTheirDeclaredArityOnly() {
        final VarargsTarget target = new VarargsTarget();
        final Reflection<VarargsTarget> reflection = Reflection.on(target);

        assertThrows(RuntimeException.class, () -> reflection.invoke("va", "a", "b"));
        assertThrows(RuntimeException.class, () -> reflection.invoke("va", "a"));
        assertThrows(RuntimeException.class, () -> reflection.invoke("va"));
        assertThrows(RuntimeException.class, () -> reflection.call("va", "a", "b"));

        // The documented form: the trailing array, cast so it is not spread.
        assertEquals("va n=2", reflection.invoke("va", (Object) new String[] { "a", "b" }));
        assertEquals("va n=0", reflection.invoke("va", (Object) new String[0]));

        // Control: a fixed-arity method is matched by spread arguments as usual.
        assertEquals("plain", reflection.invoke("plain", "a", "b"));

        assertThrows(RuntimeException.class, () -> Reflection.on(VarargsTarget.class).newInstance("a", "b"));
        assertNotNull(Reflection.on(VarargsTarget.class).newInstance((Object) new String[] { "a", "b" }).instance());
    }

    /**
     * Pins the {@code @throws} note on {@code get}/{@code set}/{@code invoke}: a {@code Reflection} created from
     * a {@code Class} has no target instance, so a non-static member fails with a {@link NullPointerException}
     * raised by the JVM rather than a wrapped reflective exception. Static members still work.
     */
    @Test
    public void reviewFixes20260911_nonStaticMembersOnAClassReflectionFailWithNullPointerException() {
        final Reflection<NoStaticMembers> reflection = Reflection.on(NoStaticMembers.class);

        assertNull(reflection.instance());
        assertThrows(NullPointerException.class, () -> reflection.get("instanceField"));
        assertThrows(NullPointerException.class, () -> reflection.set("instanceField", "x"));
        assertThrows(NullPointerException.class, () -> reflection.invoke("instanceMethod"));

        // Control: a static method needs no instance.
        assertEquals("staticMethod", reflection.invoke("staticMethod"));
    }

    public static class MemoHolder {
        // Not a compile-time constant, so a read is never folded away.
        public final String text;

        public String plain = "plain";

        MemoHolder(final String text) {
            this.text = text;
        }
    }

    /** Reading and rewriting a writable final field must reuse the selected reflective member. */
    @Test
    public void reviewFixes20260911_aFinalFieldWriteReusesTheSelectedField() throws Exception {
        final MemoHolder holder = new MemoHolder(new String("old"));
        final Reflection<MemoHolder> reflection = Reflection.on(holder);

        assertSame(reflection, reflection.set("text", "new"));
        assertEquals("new", MemoHolder.class.getDeclaredField("text").get(holder));

        final var fields = Reflection.clsFieldPool.get(MemoHolder.class);
        final var cached = fields.get("text");
        assertEquals(MemoHolder.class.getDeclaredField("text"), cached);

        // The cached path must still produce exactly the same answers.
        reflection.set("text", "newer");
        assertEquals("newer", MemoHolder.class.getDeclaredField("text").get(holder));
        assertEquals("newer", reflection.get("text"));

        assertSame(cached, fields.get("text"));
        reflection.set("plain", "written");
        assertEquals("written", reflection.get("plain"));
        assertEquals(MemoHolder.class.getDeclaredField("plain"), fields.get("plain"));
    }

    public static class VarargsOnlyTarget {
        public VarargsOnlyTarget(final String... parts) {
        }
    }

    public static class StaticFieldHolder {
        public static String staticField = "initial";

        // Not a compile-time constant, so a read is never folded away.
        public static final String STATIC_FINAL = String.valueOf("constant");
    }

    /**
     * Fills the two branches the varargs and {@code NullPointerException} javadoc paragraphs claim but their
     * own tests left uncovered, and pins the {@code final}-field sentence on {@code set}.
     * <ul>
     *   <li>"neither does omitting them" for a CONSTRUCTOR needs a class whose only constructor is varargs -
     *       {@code VarargsTarget} declares an explicit no-arg one, so {@code newInstance()} resolved that.</li>
     *   <li>"the named FIELD is not static" implies a static field works through a {@code Class} reflection;
     *       the existing control only covers a static METHOD.</li>
     *   <li>{@code set} writes a {@code final} instance field but not a {@code static final} one.</li>
     * </ul>
     * Green on both sides of the change by design - all three claims already held; only their coverage was
     * missing.
     */
    @Test
    public void reviewFixes20260911_varargsOnlyConstructorsAndStaticFieldAccessOnAClassReflection() throws Exception {
        // No constructor matches, including the omitted-argument form.
        assertThrows(RuntimeException.class, () -> Reflection.on(VarargsOnlyTarget.class).newInstance());
        assertThrows(RuntimeException.class, () -> Reflection.on(VarargsOnlyTarget.class).newInstance("a"));
        assertThrows(RuntimeException.class, () -> Reflection.on(VarargsOnlyTarget.class).newInstance("a", "b"));

        // ... and the documented form still works.
        assertNotNull(Reflection.on(VarargsOnlyTarget.class).newInstance((Object) new String[] { "a", "b" }).instance());

        final Reflection<StaticFieldHolder> reflection = Reflection.on(StaticFieldHolder.class);

        try {
            assertNull(reflection.instance());
            assertEquals("initial", reflection.get("staticField"));
            assertSame(reflection, reflection.set("staticField", "updated"));
            assertEquals("updated", reflection.get("staticField"));
            assertEquals("updated", StaticFieldHolder.class.getDeclaredField("staticField").get(null));

            // A static final field is writable by neither ReflectASM nor standard reflection.
            assertThrows(RuntimeException.class, () -> reflection.set("STATIC_FINAL", "x"));
            assertEquals("constant", reflection.get("STATIC_FINAL"));
        } finally {
            StaticFieldHolder.staticField = "initial";
        }
    }

    /**
     * A ReflectASM class that cannot be loaded must disable the optional fast path, not kill {@code Reflection}.
     * {@code ClassUtil.forName} catches only {@code ClassNotFoundException}, so a {@link LinkageError} from the
     * availability probe escaped its {@code catch (Exception)} and left {@code Reflection.<clinit>} erroneous:
     * every later touch of the class - including {@code newInstance()}, which uses no ReflectASM at all - then
     * failed with {@code NoClassDefFoundError: Could not initialize class}. Module opens are fixed at JVM start
     * and a class-loading verdict is cached for the life of the JVM, so this has to be observed in a child JVM;
     * the corrupt stub shadows the first name the probe resolves, with or without the real jar present.
     */
    @Test
    public void reviewFixes20260911_anUnloadableReflectAsmClassDisablesTheFastPathInsteadOfKillingReflection() throws Exception {
        assertUnavailableReflectAsmProbe(System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")));
    }

    @Test
    public void testReflectAsmProbeWithoutTestOutputOnChildClasspath() throws Exception {
        // Reproduce a runner whose child classpath omits the test classes: only the staged probe and main classes
        // are available, with neither this JUnit test nor its TestBase on the child classpath.
        assertUnavailableReflectAsmProbe(codeSourceOf(Reflection.class));
    }

    private static void assertUnavailableReflectAsmProbe(final String runtimeClasspath) throws Exception {
        final java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("abacus reflectasm probe ");

        try {
            final java.nio.file.Path pkg = dir.resolve("com/esotericsoftware/reflectasm");
            java.nio.file.Files.createDirectories(pkg);

            // Deliberately not a class file: loading it raises ClassFormatError, a LinkageError.
            java.nio.file.Files.write(pkg.resolve("ConstructorAccess.class"), "not a class file".getBytes(java.nio.charset.StandardCharsets.UTF_8));

            // IDE and suite runners can load tests outside java.class.path. Stage the standalone probe from the
            // actual class-loader resources instead of assuming the enclosing test's code source contains it.
            copyProbeClass(dir, ReflectAsmProbe.class);
            copyProbeClass(dir, ReflectAsmProbe.Target.class);
            final String classpath = dir + java.io.File.pathSeparator + codeSourceOf(Reflection.class) + java.io.File.pathSeparator + runtimeClasspath;
            final java.nio.file.Path argsFile = dir.resolve("probe.args");
            java.nio.file.Files.writeString(argsFile,
                    "-cp\n\"" + classpath.replace("\\", "\\\\").replace("\"", "\\\"") + "\"\n" + ReflectAsmProbe.class.getName() + "\n",
                    java.nio.charset.StandardCharsets.UTF_8);
            final java.nio.file.Path outputFile = dir.resolve("probe.log");
            final Process process = new ProcessBuilder(java.nio.file.Paths.get(System.getProperty("java.home"), "bin", "java").toString(), "@" + argsFile)
                    .redirectErrorStream(true)
                    .redirectOutput(outputFile.toFile())
                    .start();

            try {
                // Redirect output before waiting: readAllBytes on a pipe would block before the timeout was checked.
                assertTrue(process.waitFor(2, java.util.concurrent.TimeUnit.MINUTES), "the probe JVM must finish");
                final String output = java.nio.file.Files.readString(outputFile, java.nio.charset.StandardCharsets.UTF_8);
                assertEquals(0, process.exitValue(), "the probe JVM failed:\n" + output);
                assertTrue(output.contains(ReflectAsmProbe.EXPECTED), "the probe JVM must report " + ReflectAsmProbe.EXPECTED + " but said:\n" + output);
            } finally {
                if (process.isAlive()) {
                    process.destroyForcibly();
                    process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS);
                }
            }
        } finally {
            try (java.util.stream.Stream<java.nio.file.Path> walk = java.nio.file.Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    private static String codeSourceOf(final Class<?> cls) throws Exception {
        return new java.io.File(cls.getProtectionDomain().getCodeSource().getLocation().toURI()).getAbsolutePath();
    }

    private static void copyProbeClass(final java.nio.file.Path dir, final Class<?> cls) throws java.io.IOException {
        final String resource = cls.getName().replace('.', '/') + ".class";
        final java.nio.file.Path target = dir.resolve(resource);
        java.nio.file.Files.createDirectories(target.getParent());
        try (java.io.InputStream bytes = cls.getResourceAsStream("/" + resource)) {
            assertNotNull(bytes, "missing probe class resource: " + resource);
            java.nio.file.Files.copy(bytes, target);
        }
    }

    // ---- deep review 2026-09-25 G064 begin ----
    // G064-01: a null for a public primitive field took the ReflectASM fast path and failed its unboxing with
    // NullPointerException, while the same null for a private primitive field got IllegalArgumentException.
    @Test
    public void testSet_nullForPrimitiveFieldIsIllegalArgumentRegardlessOfVisibility() {
        final ShadowedFieldParent parent = new ShadowedFieldParent();
        parent.number = 7L;
        assertThrows(IllegalArgumentException.class, () -> Reflection.on(parent).set("number", null));
        assertEquals(7L, parent.number);

        final TestClass privateHolder = new TestClass();
        assertThrows(IllegalArgumentException.class, () -> Reflection.on(privateHolder).set("intField", null));

        // A non-null value and a null for a reference field still go through unchanged.
        Reflection.on(parent).set("number", 9L).set("value", null);
        assertEquals(9L, parent.number);
        assertNull(parent.value);
    }

    // ---- deep review 2026-09-25 G064 end ----
    // ---- perf review 2026-09-26 G064 begin ----
    public static class PerfMemoBean {
        private String secret = "s0";
        private int count = 1;
        public String open = "o0";
        public long wide;
        public volatile double amount;
    }

    public static class PerfMemoParent {
        public String name = "parent";
    }

    public static class PerfMemoChild extends PerfMemoParent {
        private String name = "child";

        public String childName() {
            return name;
        }
    }

    public static class PerfMemoStatic {
        public static String shared = "initial";
    }

    public static class PerfMethodPoolTarget {
        public String hello() {
            return "hello";
        }

        public String echo(final String text) {
            return text;
        }
    }

    // G064-01: repeated reads and writes of private fields keep their answers (GREEN on base and fix)
    @Test
    public void testGet_privateFieldRepeatedAccess() {
        final PerfMemoBean bean = new PerfMemoBean();
        final Reflection<PerfMemoBean> reflection = Reflection.on(bean);

        assertEquals("s0", reflection.get("secret"));
        assertEquals("s0", reflection.get("secret"));

        assertSame(reflection, reflection.set("secret", "s1"));
        assertEquals("s1", bean.secret);
        assertEquals("s1", reflection.get("secret"));
        assertEquals("s1", Reflection.on(bean).get("secret"));
        assertNull(reflection.set("secret", null).get("secret"));

        // A private primitive field: first touched by set, then read; widening and null handling are unchanged.
        reflection.set("count", 5);
        assertEquals(5, (Integer) reflection.get("count"));
        reflection.set("count", (short) 6);
        assertEquals(6, bean.count);
        assertThrows(IllegalArgumentException.class, () -> reflection.set("count", null));
        assertThrows(RuntimeException.class, () -> reflection.set("count", "x"));
        assertEquals(6, bean.count);

        // Public fields share the same class-scoped cache.
        assertEquals("o0", reflection.get("open"));
        reflection.set("open", "o1");
        assertEquals("o1", bean.open);
        assertSame(PerfMemoBean.class, Reflection.clsFieldPool.get(PerfMemoBean.class).get("open").getDeclaringClass());

        // Unknown fields are never recorded.
        assertThrows(RuntimeException.class, () -> reflection.get("noSuchField"));
        assertThrows(RuntimeException.class, () -> reflection.set("noSuchField", 1));
        assertFalse(Reflection.clsFieldPool.get(PerfMemoBean.class).containsKey("noSuchField"));
    }

    @Test
    public void testGet_privateFieldRetainsTheExactDeclaringClass() {
        final PerfMemoChild child = new PerfMemoChild();
        final Reflection<PerfMemoChild> reflection = Reflection.on(child);

        assertEquals("child", reflection.get("name"));
        assertSame(PerfMemoChild.class, Reflection.clsFieldPool.get(PerfMemoChild.class).get("name").getDeclaringClass());
        assertEquals("child", reflection.get("name"));

        final PerfMemoBean bean = new PerfMemoBean();
        Reflection.on(bean).set("count", 9);
        assertSame(int.class, Reflection.clsFieldPool.get(PerfMemoBean.class).get("count").getType());
        assertEquals(9, (Integer) Reflection.on(bean).get("count"));
    }

    @Test
    public void testSet_publicFieldWideningReusesTheSameField() {
        final PerfMemoBean bean = new PerfMemoBean();
        final Reflection<PerfMemoBean> reflection = Reflection.on(bean);

        reflection.set("wide", 5);
        assertEquals(5L, bean.wide);
        final var field = Reflection.clsFieldPool.get(PerfMemoBean.class).get("wide");
        assertSame(long.class, field.getType());

        reflection.set("wide", 7L);
        assertEquals(7L, bean.wide);
        assertEquals(7L, (Long) reflection.get("wide"));
        assertThrows(RuntimeException.class, () -> reflection.set("wide", "x"));
        assertEquals(7L, bean.wide);
        assertSame(field, Reflection.clsFieldPool.get(PerfMemoBean.class).get("wide"));

        reflection.set("amount", 1.1f);
        assertEquals((double) 1.1f, bean.amount);
        bean.amount = -0.0d;
        assertEquals(-0.0d, reflection.<Double> get("amount"));
        assertThrows(IllegalArgumentException.class, () -> reflection.set("amount", null));
        assertEquals(-0.0d, bean.amount);
    }

    // G064-01: a private subclass field hiding a public superclass field, and a static field, repeated
    @Test
    public void testGet_hiddenAndStaticFieldsRepeatedAccess() {
        final PerfMemoChild child = new PerfMemoChild();
        final Reflection<PerfMemoChild> reflection = Reflection.on(child);

        for (int i = 0; i < 3; i++) {
            assertEquals(i == 0 ? "child" : "child" + (i - 1), reflection.get("name"));
            reflection.set("name", "child" + i);
            assertEquals("child" + i, child.childName());
            assertEquals("parent", ((PerfMemoParent) child).name);
        }

        final String original = PerfMemoStatic.shared;

        try {
            final Reflection<PerfMemoStatic> staticReflection = Reflection.on(PerfMemoStatic.class);

            for (int i = 0; i < 3; i++) {
                assertEquals(i == 0 ? "initial" : "v" + (i - 1), staticReflection.get("shared"));
                staticReflection.set("shared", "v" + i);
                assertEquals("v" + i, PerfMemoStatic.shared);
            }
        } finally {
            PerfMemoStatic.shared = original;
        }
    }

    // G064-02: a lookup of a method that does not exist leaves no empty per-name pool behind
    @Test
    public void testInvoke_unknownMethodLeavesNoPoolEntry() {
        final Reflection<PerfMethodPoolTarget> reflection = Reflection.on(new PerfMethodPoolTarget());

        for (int i = 0; i < 3; i++) {
            final String name = "noSuchMethod" + i;
            assertThrows(RuntimeException.class, () -> reflection.invoke(name));
            assertThrows(RuntimeException.class, () -> reflection.invoke(name, "a", 1));
            assertThrows(RuntimeException.class, () -> reflection.call(name, (Object) null));
            assertFalse(Reflection.clsMethodPool.get(PerfMethodPoolTarget.class).containsKey(name));
        }

        // Existing methods still resolve, repeatedly, with the same results.
        for (int i = 0; i < 3; i++) {
            assertEquals("hello", reflection.invoke("hello"));
            assertEquals("x" + i, reflection.invoke("echo", "x" + i));
            assertNull(reflection.invoke("echo", (Object) null));
            assertSame(reflection, reflection.call("echo", "y"));
        }
    }
    // ---- perf review 2026-09-26 G064 end ----

    // ---- bug review 2026-10-02 G066 begin ----
    public interface G066StaticMethodHolder {
        static String plain() {
            return "plain";
        }

        static String create(final String value) {
            return "created:" + value;
        }
    }

    // G066-01: a static method of an interface target went through the ReflectASM accessor, which links it as an
    // instance call and threw IncompatibleClassChangeError; standard reflection invokes it normally.
    @Test
    public void testInvoke_staticInterfaceMethod() {
        final Reflection<G066StaticMethodHolder> reflection = Reflection.on(G066StaticMethodHolder.class);

        assertEquals("plain", reflection.invoke("plain"));
        assertEquals("created:x", reflection.invoke("create", "x"));
        assertSame(reflection, reflection.call("create", "y"));
        assertSame(java.util.Comparator.naturalOrder(), Reflection.on(java.util.Comparator.class).invoke("naturalOrder"));
    }
    // ---- bug review 2026-10-02 G066 end ----

    // ---- bug review 2026-10-02 verify G120 begin ----
    public interface G120VGreeter {
        static String make() {
            return "made";
        }

        default String greet() {
            return "hi";
        }

        String name();
    }

    public interface G120VSubGreeter extends G120VGreeter {
    }

    // G120 verify of G066-01 guard: every method of an interface target now takes the standard-reflection path; a static one
    // works, and a default or abstract one called without an instance still throws the documented NullPointerException.
    @Test
    public void testInvoke_interfaceInstanceMethodWithoutInstanceThrowsNpe() {
        final Reflection<G120VGreeter> reflection = Reflection.on(G120VGreeter.class);

        assertEquals("made", reflection.invoke("make"));
        assertThrows(NullPointerException.class, () -> reflection.invoke("greet"));
        assertThrows(NullPointerException.class, () -> reflection.invoke("name"));
        assertThrows(NullPointerException.class, () -> reflection.call("greet"));
    }

    // G120 verify of G066-01: a static method of a SUPER-interface is not a member of the sub-interface (as in Java); it used to
    // reach the ReflectASM accessor, which links it as an instance call (IncompatibleClassChangeError).
    @Test
    public void testInvoke_superInterfaceStaticMethodIsNotInherited() {
        assertThrows(RuntimeException.class, () -> Reflection.on(G120VSubGreeter.class).invoke("make"));
    }

    // G120 verify of G066-01 guard: an interface target paired with an instance (newInstance on a collection interface) still
    // invokes abstract and default methods.
    @Test
    public void testInvoke_interfaceTargetWithInstance() {
        final Reflection<java.util.List> reflection = Reflection.on(java.util.List.class).newInstance();

        reflection.call("add", "x");
        assertEquals(Boolean.TRUE, reflection.invoke("add", "y"));
        assertEquals(Integer.valueOf(2), reflection.invoke("size"));
        assertEquals("x", reflection.invoke("get", 0));
        assertEquals(2L, ((java.util.stream.Stream<?>) reflection.invoke("stream")).count());
    }
    // ---- bug review 2026-10-02 verify G120 end ----

    public static class StaticHolder {
        public static String shared = "init";
        public int plain;
    }

    public static class Overloads {
        public Overloads() {
        }

        private String f(final short x) {
            return "short";
        }

        private String f(final int x) {
            return "int";
        }

        private String f(final long x) {
            return "long";
        }

        private String f(final float x) {
            return "float";
        }

        private String f(final double x) {
            return "double";
        }

        private String g(final int x, final Object y) {
            return "g-object";
        }

        private String g(final int x, final String y) {
            return "g-string";
        }

        private String h(final Integer x, final Object y) {
            return "h-object";
        }

        private String h(final Integer x, final String y) {
            return "h-string";
        }

        private String q(final Integer x, final Object y) {
            return "q-object";
        }

        private String q(final Integer x, final CharSequence y) {
            return "q-chars";
        }

        private String k(final Object o) {
            return "k-" + o.getClass().getSimpleName();
        }

        private String boom() {
            throw new IllegalStateException("boom");
        }
    }

    @Test
    public void testSetPublicStaticField() {
        final Reflection<StaticHolder> r = Reflection.on(StaticHolder.class).newInstance();
        try {
            r.set("shared", "changed");
            assertEquals("changed", StaticHolder.shared);
            assertEquals("changed", (String) r.get("shared"));
            r.set("shared", "again");
            assertEquals("again", StaticHolder.shared);
        } finally {
            StaticHolder.shared = "init";
        }
    }

    @Test
    public void testPrimitiveWideningOverloadResolution() {
        final Reflection<Overloads> r = Reflection.on(Overloads.class).newInstance();
        assertEquals("short", (String) r.invoke("f", (byte) 1));
        assertEquals("short", (String) r.invoke("f", (short) 1));
        assertEquals("int", (String) r.invoke("f", 'c'));
        assertEquals("int", (String) r.invoke("f", 1));
        assertEquals("long", (String) r.invoke("f", 1L));
        assertEquals("float", (String) r.invoke("f", 1.5f));
        assertEquals("double", (String) r.invoke("f", 1.5d));
        assertThrows(RuntimeException.class, () -> r.invoke("f", true));
    }

    @Test
    public void testMostSpecificWithEqualLeadingParameter() {
        final Reflection<Overloads> r = Reflection.on(Overloads.class).newInstance();
        assertEquals("g-string", (String) r.invoke("g", 1, "s"));
        assertEquals("h-string", (String) r.invoke("h", 1, "s"));
        assertEquals("h-object", (String) r.invoke("h", 1, 2));
        assertEquals("q-chars", (String) r.invoke("q", 1, new StringBuilder("x")));
    }

    @Test
    public void testArgumentOfApplicationClassLoaderType() {
        final Reflection<Overloads> r = Reflection.on(Overloads.class).newInstance();
        assertEquals("k-StaticHolder", (String) r.invoke("k", new StaticHolder()));
        assertEquals("k-StaticHolder", (String) r.invoke("k", new StaticHolder()));
    }

    @Test
    public void testInvokeTargetThrows() {
        final Reflection<Overloads> r = Reflection.on(Overloads.class).newInstance();
        final RuntimeException e = assertThrows(RuntimeException.class, () -> r.invoke("boom"));
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        assertEquals("boom", t.getMessage());
    }

    public interface GenericConsumer<T> {
        String accept(T value);
    }

    public static class StringAndLongConsumer implements GenericConsumer<String> {
        @Override
        public String accept(final String value) {
            return "str:" + value;
        }

        public String accept(final long value) {
            return "long:" + value;
        }
    }

    public static class GenericBox<T> {
        public String accept(final T value) {
            return "generic:" + value;
        }
    }

    public static class StringAndLongBox extends GenericBox<String> {
        @Override
        public String accept(final String value) {
            return "str:" + value;
        }

        public String accept(final long value) {
            return "long:" + value;
        }
    }

    public static class OnlyStringBox extends GenericBox<String> {
        @Override
        public String accept(final String value) {
            return "str:" + value;
        }
    }

    public interface GenericMaker<T> {
        Number make(T input);
    }

    public static class ObjectAndStringMaker implements GenericMaker<Object> {
        @Override
        public Integer make(final Object input) {
            return 2;
        }

        public Integer make(final String input) {
            return 1;
        }
    }

    private static class PrivateOuter {
        public static class PublicInner {
            public String label = "init";

            public String describe(final String suffix) {
                return label + ":" + suffix;
            }
        }
    }

    @Test
    public void testGenericBridgeMethodsDoNotPoisonPrimitiveOverloadResolution() {
        final Reflection<StringAndLongConsumer> consumerRef = Reflection.on(new StringAndLongConsumer());
        assertEquals("str:abc", consumerRef.invoke("accept", "abc"));
        assertEquals("long:42", consumerRef.invoke("accept", 42));
        assertEquals("long:7", consumerRef.invoke("accept", (short) 7));

        final Reflection<StringAndLongBox> boxRef = Reflection.on(new StringAndLongBox());
        assertEquals("str:xyz", boxRef.invoke("accept", "xyz"));
        assertEquals("long:99", boxRef.invoke("accept", 99));

        final Reflection<OnlyStringBox> onlyStringRef = Reflection.on(new OnlyStringBox());
        assertEquals("str:ok", onlyStringRef.invoke("accept", "ok"));
        assertThrows(RuntimeException.class, () -> onlyStringRef.invoke("accept", new Object()));
        assertThrows(RuntimeException.class, () -> onlyStringRef.invoke("accept", 123));

        final Reflection<ObjectAndStringMaker> makerRef = Reflection.on(new ObjectAndStringMaker());
        assertEquals(Integer.valueOf(1), makerRef.invoke("make", "hi"));
        assertEquals(Integer.valueOf(2), makerRef.invoke("make", 42));
        assertEquals(Integer.valueOf(2), makerRef.invoke("make", new Object()));
    }

    @Test
    public void testVisibilityBridgesJpmsTypesAndNestedInPrivateOuter() {
        // Visibility bridges on StringBuilder (delegating to package-private AbstractStringBuilder in java.base) must remain callable.
        final StringBuilder sb = new StringBuilder("hello");
        final Reflection<StringBuilder> sbRef = Reflection.on(sb);
        assertEquals(Character.valueOf('e'), sbRef.invoke("charAt", 1));
        assertEquals(Integer.valueOf(5), sbRef.invoke("length"));

        // Public constructor and methods on exported non-java.base JPMS module (java.sql).
        final java.sql.Timestamp ts = Reflection.on(java.sql.Timestamp.class).newInstance(1000L).instance();
        assertEquals(1000L, (long) Reflection.on(ts).<Long> invoke("getTime"));

        // Public nested class inside a private enclosing class safely uses standard reflection.
        final PrivateOuter.PublicInner inner = new PrivateOuter.PublicInner();
        final Reflection<PrivateOuter.PublicInner> innerRef = Reflection.on(inner);
        assertEquals("init", innerRef.get("label"));
        innerRef.set("label", "updated");
        assertEquals("updated:ok", innerRef.invoke("describe", "ok"));
    }

    static class PackageVisibilityBase {
        public String format(final CharSequence value) {
            return "base:" + value;
        }

        public CharSequence measure(final CharSequence value) {
            return "len:" + value.length();
        }
    }

    public static class PublicVisibilitySubWithNarrowerOverload extends PackageVisibilityBase {
        public String format(final String value) {
            return "sub:" + value;
        }

        public int measure(final String value) {
            return value.length();
        }
    }

    static class PackageGenericBase<T extends CharSequence> {
        public String format(final T value) {
            return "generic-base:" + value;
        }
    }

    public static class PublicGenericOverrideSub extends PackageGenericBase<String> {
        @Override
        public String format(final String value) {
            return "generic-override:" + value;
        }
    }

    public static class PublicGenericOverloadSub extends PackageGenericBase<CharSequence> {
        public String format(final String value) {
            return "generic-overload:" + value;
        }
    }

    public interface MultiLevelRoot<A> {
        String accept(A value);
    }

    public abstract static class MultiLevelMid<B> implements MultiLevelRoot<B> {
    }

    public static class MultiLevelLeaf extends MultiLevelMid<String> {
        @Override
        public String accept(final String value) {
            return "leaf:" + value;
        }

        public String accept(final long value) {
            return "leaf-long:" + value;
        }
    }

    public static class GenericArrayBase<T> {
        public String accept(final T[] values) {
            return "base-arr:" + values.length;
        }
    }

    public static class StringArraySub extends GenericArrayBase<String> {
        @Override
        public String accept(final String[] values) {
            return "str-arr:" + values.length;
        }
    }

    @Test
    public void testVisibilityBridgeWithNarrowerOverloadPreservesInheritedMethod() {
        final Reflection<PublicVisibilitySubWithNarrowerOverload> subRef = Reflection.on(new PublicVisibilitySubWithNarrowerOverload());
        assertEquals("sub:hi", subRef.invoke("format", "hi"));
        assertEquals("base:hi", subRef.invoke("format", new StringBuilder("hi")));
        assertEquals("sub:null", subRef.invoke("format", (Object) null));

        // Unrelated return type on narrower overload must also preserve visibility bridge.
        assertEquals(Integer.valueOf(2), subRef.invoke("measure", "hi"));
        assertEquals("len:3", subRef.invoke("measure", new StringBuilder("hey")));

        // Real generic parameter-erasure bridge on a non-public generic superclass is still suppressed.
        final Reflection<PublicGenericOverrideSub> overrideRef = Reflection.on(new PublicGenericOverrideSub());
        assertEquals("generic-override:hi", overrideRef.invoke("format", "hi"));
        assertThrows(RuntimeException.class, () -> overrideRef.invoke("format", new StringBuilder("hi")));

        // Visibility bridge on a non-public generic superclass whose type argument matches the erased type is preserved.
        final Reflection<PublicGenericOverloadSub> overloadRef = Reflection.on(new PublicGenericOverloadSub());
        assertEquals("generic-overload:hi", overloadRef.invoke("format", "hi"));
        assertEquals("generic-base:hi", overloadRef.invoke("format", new StringBuilder("hi")));

        // Multi-level generic erasure bridge and generic-array erasure bridge remain properly suppressed.
        final Reflection<MultiLevelLeaf> leafRef = Reflection.on(new MultiLevelLeaf());
        assertEquals("leaf:abc", leafRef.invoke("accept", "abc"));
        assertEquals("leaf-long:42", leafRef.invoke("accept", 42));
        assertThrows(RuntimeException.class, () -> leafRef.invoke("accept", new Object()));

        final Reflection<StringArraySub> arrRef = Reflection.on(new StringArraySub());
        assertEquals("str-arr:2", arrRef.invoke("accept", (Object) new String[] { "a", "b" }));
        assertThrows(RuntimeException.class, () -> arrRef.invoke("accept", (Object) new Integer[] { 1, 2 }));
    }

    public interface PlainGreetInterface {
        String greet();
    }

    interface BoundA {
    }

    interface BoundB {
    }

    static final class DualBoundItem implements BoundA, BoundB {
    }

    public static class IntersectionBase<T extends BoundA & BoundB> {
        public String handle(final T item) {
            return "base";
        }
    }

    public static class IntersectionSub<U extends BoundB & BoundA> extends IntersectionBase<U> {
        @Override
        public String handle(final U item) {
            return "sub";
        }
    }

    public static class AmbiguousPrimitiveRefOverloads {
        public String pick(final int a, final Object b) {
            return "prim-obj";
        }

        public String pick(final Integer a, final int b) {
            return "box-prim";
        }
    }

    @Test
    public void testInterfaceObjectMethodsIntersectionBridgeAndMixedOverloadAmbiguity() {
        final PlainGreetInterface proxy = () -> "hello";
        // Invoke Object methods via interface-typed Reflection
        final Reflection<PlainGreetInterface> intfRef = new Reflection<>(PlainGreetInterface.class, proxy);
        assertEquals(proxy.toString(), intfRef.invoke("toString"));
        assertEquals(proxy.hashCode(), (Integer) intfRef.invoke("hashCode"));
        assertEquals(Boolean.TRUE, intfRef.invoke("equals", proxy));

        // Multi-bound generic override bridge suppression
        assertEquals("sub", Reflection.on(new IntersectionSub<>()).invoke("handle", new DualBoundItem()));

        // Mixed primitive/wrapper overload ambiguity must throw RuntimeException rather than picking arbitrarily
        assertThrows(RuntimeException.class, () -> Reflection.on(new AmbiguousPrimitiveRefOverloads()).invoke("pick", Integer.valueOf(1), Integer.valueOf(2)));
    }

    public static class ThrowableParityTarget {
        private int calls;

        public void throwPublic(final Throwable failure) throws Throwable {
            calls++;
            throw failure;
        }

        private void throwPrivate(final Throwable failure) throws Throwable {
            calls++;
            throw failure;
        }

        public String throwPublicError() {
            throw new AssertionError("public-error");
        }

        private String throwPrivateError() {
            throw new AssertionError("private-error");
        }

        public String throwPublicUndeclaredIo() {
            throw new java.lang.reflect.UndeclaredThrowableException(new java.io.IOException("public-io"));
        }

        private String throwPrivateUndeclaredIo() {
            throw new java.lang.reflect.UndeclaredThrowableException(new java.io.IOException("private-io"));
        }
    }

    @Test
    public void generatedAndReflectiveInvocationConvertTheSameTargetFailureExactlyOnce() {
        final ThrowableParityTarget target = new ThrowableParityTarget();
        final Reflection<ThrowableParityTarget> reflection = Reflection.on(target);
        final Throwable checked = new Throwable("checked");
        final AssertionError error = new AssertionError("error");

        for (final String method : new String[] { "throwPublic", "throwPrivate" }) {
            assertSame(checked, assertThrows(com.landawn.abacus.exception.UncheckedException.class, () -> reflection.invoke(method, checked)).getCause());
            assertSame(error, assertThrows(AssertionError.class, () -> reflection.call(method, new java.lang.reflect.UndeclaredThrowableException(error))));
            assertSame(error, assertThrows(AssertionError.class, () -> reflection.invoke(method, new java.lang.reflect.InvocationTargetException(error))));
            assertSame(error, assertThrows(AssertionError.class, () -> reflection.invoke(method, new java.util.concurrent.ExecutionException(error))));

            Throwable wrapped = error;
            for (int i = 0; i < ExceptionUtil.MAX_DEPTH_FOR_LOOP_CAUSE; i++) {
                wrapped = new java.lang.reflect.UndeclaredThrowableException(wrapped);
            }

            final Throwable atLimit = wrapped;
            assertSame(error, assertThrows(AssertionError.class, () -> reflection.invoke(method, atLimit)));
            assertSame(error, assertThrows(com.landawn.abacus.exception.UncheckedException.class,
                    () -> reflection.invoke(method, new java.lang.reflect.UndeclaredThrowableException(atLimit))).getCause().getCause());
        }

        assertEquals(12, target.calls);
        assertSame(checked,
                assertThrows(com.landawn.abacus.exception.UncheckedException.class, () -> ReflectASM.on(target).invoke("throwPublic", checked)).getCause());
        assertSame(error, assertThrows(AssertionError.class,
                () -> ReflectASM.on(target).invoke("throwPublic", new java.lang.reflect.UndeclaredThrowableException(error))));
        assertEquals(14, target.calls);
    }

    @Test
    public void testInvokeErrorAndUndeclaredThrowableParityAndMayReturnNullAnnotations() throws Exception {
        final ThrowableParityTarget target = new ThrowableParityTarget();

        assertEquals("public-error", assertThrows(AssertionError.class, () -> Reflection.on(target).invoke("throwPublicError")).getMessage());
        assertEquals("private-error", assertThrows(AssertionError.class, () -> Reflection.on(target).invoke("throwPrivateError")).getMessage());

        final com.landawn.abacus.exception.UncheckedIOException pubIo = assertThrows(com.landawn.abacus.exception.UncheckedIOException.class,
                () -> Reflection.on(target).invoke("throwPublicUndeclaredIo"));
        assertEquals("public-io", pubIo.getCause().getMessage());

        final com.landawn.abacus.exception.UncheckedIOException privIo = assertThrows(com.landawn.abacus.exception.UncheckedIOException.class,
                () -> Reflection.on(target).invoke("throwPrivateUndeclaredIo"));
        assertEquals("private-io", privIo.getCause().getMessage());

        final com.landawn.abacus.exception.UncheckedIOException asmDirectIo = assertThrows(com.landawn.abacus.exception.UncheckedIOException.class,
                () -> ReflectASM.on(target).invoke("throwPublicUndeclaredIo"));
        assertEquals("public-io", asmDirectIo.getCause().getMessage());

        assertTrue(Reflection.class.getMethod("get", String.class).isAnnotationPresent(com.landawn.abacus.annotation.MayReturnNull.class));
        assertTrue(Reflection.class.getMethod("invoke", String.class, Object[].class).isAnnotationPresent(com.landawn.abacus.annotation.MayReturnNull.class));
        assertTrue(ReflectASM.class.getMethod("get", String.class).isAnnotationPresent(com.landawn.abacus.annotation.MayReturnNull.class));
        assertTrue(ReflectASM.class.getMethod("invoke", String.class, Object[].class).isAnnotationPresent(com.landawn.abacus.annotation.MayReturnNull.class));
    }
}
