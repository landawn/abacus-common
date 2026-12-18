package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.lang.invoke.MethodHandle;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

@Tag("unit")
class ClassUtilMetadataPerformance20261030Test {
    private static final String ALIAS_NAME = "abcdefghijklmnopqrstuvwx";

    @TempDir
    Path temp;

    @Test
    void formattingTestsTheWholeJavaIdentifierAtTokenBoundaries() {
        final String letter = Character.toString(0x10400);
        final String owner = letter + "Owner";
        assertEquals(owner + "$Nested", ClassUtil.formatParameterizedTypeName(owner + "." + owner + "$Nested"));
        assertEquals(letter + "FooFoo$Nested", ClassUtil.formatParameterizedTypeName(letter + "FooFoo$Nested"));
        assertEquals("A\u0301bb$Nested", ClassUtil.formatParameterizedTypeName("A\u0301bb$Nested"));
        assertEquals("A\u20acbb$Nested", ClassUtil.formatParameterizedTypeName("A\u20acbb$Nested"));
        assertEquals(letter + "java.lang.String", ClassUtil.formatParameterizedTypeName(letter + "java.lang.String"));
        assertEquals(letter + "class String", ClassUtil.formatParameterizedTypeName(letter + "class java.lang.String"));
        assertEquals(letter + "interface List<String>", ClassUtil.formatParameterizedTypeName(letter + "interface List<java.lang.String>"));
        assertEquals("String", ClassUtil.formatParameterizedTypeName("class java.lang.String"));
    }

    @Test
    void deepInterfaceTraversalKeepsDeclarationOrderAndReleasesExhaustedState() throws Exception {
        // Define parents first, keeping the class loader's own recursive resolution out of the test.
        final class Loader extends ClassLoader {
            Class<?> define(final int index) {
                final String name = "deepmeta.Level" + index;
                final String[] parents = index == 0 ? new String[0] : new String[] { "deepmeta/Level" + (index - 1) };
                final ClassWriter writer = new ClassWriter(0);
                writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_INTERFACE, name.replace('.', '/'), null, "java/lang/Object",
                        parents);
                writer.visitEnd();
                final byte[] bytes = writer.toByteArray();
                return defineClass(name, bytes, 0, bytes.length);
            }
        }

        final Loader loader = new Loader();
        final List<Class<?>> levels = new ArrayList<>();
        for (int i = 0; i < 1152; i++) {
            levels.add(loader.define(i));
        }
        Collections.reverse(levels);
        final Class<?> start = levels.getFirst();
        final List<Class<?>> parents = levels.subList(1, levels.size());
        assertEquals(parents, List.copyOf(ClassUtil.getAllInterfaces(start)));
        assertEquals(parents, List.copyOf(ClassUtil.getAllSuperTypes(start)));

        for (final boolean includeInterfaces : List.of(false, true)) {
            final ObjIterator<Class<?>> iter = ClassUtil.hierarchy(start, includeInterfaces);
            assertEquals(includeInterfaces ? levels : List.of(start), iter.toList());
            assertFalse(iter.hasNext());
            assertThrows(java.util.NoSuchElementException.class, iter::next);
            // Inspect retained state deterministically. A weak-reference/GC assertion would depend on class unloading.
            for (Class<?> c = iter.getClass(); c != ObjIterator.class; c = c.getSuperclass()) {
                for (final Field field : c.getDeclaredFields()) {
                    if (!Modifier.isStatic(field.getModifiers())) {
                        field.setAccessible(true);
                        final Object value = field.get(iter);
                        assertFalse(value instanceof Class<?>, field::getName);
                        if (value instanceof Collection<?> pending) {
                            assertTrue(pending.isEmpty(), field::getName);
                        }
                    }
                }
            }
        }
    }

    @Test
    void boundsSuccessfulAliasesWhileAlwaysCachingExactDeclaredNames() throws Exception {
        final Method noArgs = AliasOwner.class.getDeclaredMethod(ALIAS_NAME);
        final Method withArgs = AliasOwner.class.getDeclaredMethod(ALIAS_NAME, int.class);

        for (int bits = 1; bits <= 4096; bits++) {
            assertEquals(noArgs, ClassUtil.getDeclaredMethod(AliasOwner.class, alias(bits)));
            assertEquals(withArgs, ClassUtil.getDeclaredMethod(AliasOwner.class, alias(bits), int.class));
        }

        assertEquals(256, cache("classNoArgDeclaredMethodPool", AliasOwner.class).size());
        assertEquals(256, cache("classDeclaredMethodPool", AliasOwner.class).size());
        final Method cachedNoArgs = ClassUtil.getDeclaredMethod(AliasOwner.class, ALIAS_NAME);
        final Method cachedWithArgs = ClassUtil.getDeclaredMethod(AliasOwner.class, ALIAS_NAME, int.class);
        assertSame(cachedNoArgs, ClassUtil.getDeclaredMethod(AliasOwner.class, ALIAS_NAME, (Class<?>[]) null));
        assertSame(cachedWithArgs, ClassUtil.getDeclaredMethod(AliasOwner.class, ALIAS_NAME, int.class));
        assertEquals(257, cache("classNoArgDeclaredMethodPool", AliasOwner.class).size());
        assertEquals(257, cache("classDeclaredMethodPool", AliasOwner.class).size());
        assertFalse(cache("classNoArgDeclaredMethodPool", AliasOwner.class).containsKey(alias(4096)));
        assertFalse(cache("classDeclaredMethodPool", AliasOwner.class).containsKey(alias(4096)));
        assertFalse(cachedNoArgs.isAccessible());

        final Class<?>[] signature = { int.class };
        assertSame(cachedWithArgs, ClassUtil.getDeclaredMethod(AliasOwner.class, ALIAS_NAME, signature));
        signature[0] = String.class;
        assertNull(ClassUtil.getDeclaredMethod(AliasOwner.class, ALIAS_NAME, signature));
        assertSame(cachedWithArgs, ClassUtil.getDeclaredMethod(AliasOwner.class, ALIAS_NAME, int.class));
        assertNull(ClassUtil.getDeclaredMethod(AliasChild.class, ALIAS_NAME));
    }

    @Test
    void concurrentAliasAdmissionStaysBoundedAndExactLookupsKeepIdentity() throws Exception {
        try (var executor = Executors.newFixedThreadPool(8)) {
            final List<Callable<Void>> tasks = new ArrayList<>();

            for (int worker = 0; worker < 8; worker++) {
                final int offset = worker;
                tasks.add(() -> {
                    for (int bits = offset + 1; bits <= 4096; bits += 8) {
                        assertNotNull(ClassUtil.getDeclaredMethod(ParallelAliasOwner.class, alias(bits)));
                        assertNotNull(ClassUtil.getDeclaredMethod(ParallelAliasOwner.class, alias(bits), int.class));
                    }
                    return null;
                });
            }

            for (var result : executor.invokeAll(tasks)) {
                result.get();
            }

            assertEquals(256, cache("classNoArgDeclaredMethodPool", ParallelAliasOwner.class).size());
            assertEquals(256, cache("classDeclaredMethodPool", ParallelAliasOwner.class).size());
            final Method expected = ClassUtil.getDeclaredMethod(ParallelAliasOwner.class, ALIAS_NAME, int.class);
            final List<Callable<Method>> exactTasks = new ArrayList<>();
            for (int i = 0; i < 32; i++) {
                exactTasks.add(() -> ClassUtil.getDeclaredMethod(ParallelAliasOwner.class, ALIAS_NAME, int.class));
            }
            for (var result : executor.invokeAll(exactTasks)) {
                assertSame(expected, result.get());
            }
        }
    }

    @Test
    void distinctDeclaredCaseNamesAndFallbackTieOrderArePreserved() throws Exception {
        for (final Class<?>[] signature : new Class<?>[][] { {}, { int.class } }) {
            final Method lower = ClassUtil.getDeclaredMethod(CaseOwner.class, "alpha", signature);
            final Method upper = ClassUtil.getDeclaredMethod(CaseOwner.class, "Alpha", signature);
            assertEquals("alpha", lower.getName());
            assertEquals("Alpha", upper.getName());
            assertSame(lower, ClassUtil.getDeclaredMethod(CaseOwner.class, "alpha", signature));
            assertSame(upper, ClassUtil.getDeclaredMethod(CaseOwner.class, "Alpha", signature));

            Method expectedFallback = null;
            for (final Method method : CaseOwner.class.getDeclaredMethods()) {
                if (method.getName().equalsIgnoreCase("ALPHA") && java.util.Arrays.equals(signature, method.getParameterTypes())) {
                    expectedFallback = method;
                    break;
                }
            }
            assertEquals(expectedFallback, ClassUtil.getDeclaredMethod(CaseOwner.class, "ALPHA", signature));
        }
    }

    @Test
    void longCallerAliasesAreNotRetainedButExactLongNamesAreCached() throws Exception {
        final String name = "a".repeat(257);
        final String alternate = "A" + name.substring(1);
        final byte[] bytes = classBytes("longalias.Owner", name);
        final Class<?> owner = new ClassLoader(getClass().getClassLoader()) {
            Class<?> define() {
                return defineClass("longalias.Owner", bytes, 0, bytes.length);
            }
        }.define();

        for (final Class<?>[] signature : new Class<?>[][] { {}, { int.class } }) {
            assertEquals(owner.getDeclaredMethod(name, signature), ClassUtil.getDeclaredMethod(owner, alternate, signature));
        }
        assertTrue(cache("classNoArgDeclaredMethodPool", owner).isEmpty());
        assertTrue(cache("classDeclaredMethodPool", owner).isEmpty());
        for (final Class<?>[] signature : new Class<?>[][] { {}, { int.class } }) {
            assertSame(ClassUtil.getDeclaredMethod(owner, name, signature), ClassUtil.getDeclaredMethod(owner, name, signature));
        }
        assertEquals(1, cache("classNoArgDeclaredMethodPool", owner).size());
        assertEquals(1, cache("classDeclaredMethodPool", owner).size());
    }

    @Test
    void aMissCannotHideAnOverloadOrTurnAHashCollisionIntoAHit() throws Exception {
        // Both names have the same hash after case folding.
        assertEquals("an".hashCode(), "c0".hashCode());
        class Owner {
            void an() {
            }

            void an(final int i) {
            }
        }

        assertNull(ClassUtil.getDeclaredMethod(Owner.class, "absent"));
        assertNull(ClassUtil.getDeclaredMethod(Owner.class, "AN", long.class));
        assertNull(ClassUtil.getDeclaredMethod(Owner.class, "c0"));
        assertNull(ClassUtil.getDeclaredMethod(Owner.class, "C0", int.class));
        assertEquals(Owner.class.getDeclaredMethod("an"), ClassUtil.getDeclaredMethod(Owner.class, "AN", (Class<?>[]) null));
        assertEquals(Owner.class.getDeclaredMethod("an", int.class), ClassUtil.getDeclaredMethod(Owner.class, "An", int.class));
        assertNull(ClassUtil.getDeclaredMethod(Owner.class, "an", String.class));
        assertNull(ClassUtil.getDeclaredMethod(Owner.class, "an", new Class<?>[] { null }));
    }

    @Test
    void aMissPreservesUnicodeCaseMatchingAndLoaderIdentity() throws Exception {
        final String name = Character.toString(0x10400) + "\u212A\u0130\u03A3";
        final String alias = Character.toString(0x10428) + "ki\u03C2";
        assertTrue(name.equalsIgnoreCase(alias));
        final byte[] bytes = classBytes("metadata.Unicode", name);
        class Loader extends ClassLoader {
            Class<?> define() {
                return defineClass("metadata.Unicode", bytes, 0, bytes.length);
            }
        }
        final Class<?> first = new Loader().define();
        final Class<?> second = new Loader().define();
        for (final Class<?> owner : List.of(first, second)) {
            assertNull(ClassUtil.getDeclaredMethod(owner, "missing"));
            assertNull(ClassUtil.getDeclaredMethod(owner, alias, first));
            assertNull(ClassUtil.getDeclaredMethod(owner, alias, second));
            assertTrue(cache("classNoArgDeclaredMethodPool", owner).isEmpty());
            assertTrue(cache("classDeclaredMethodPool", owner).isEmpty());
            for (final Class<?>[] signature : new Class<?>[][] { {}, { int.class } }) {
                final Method method = ClassUtil.getDeclaredMethod(owner, alias, signature);
                assertEquals(owner.getDeclaredMethod(name, signature), method);
                assertSame(owner, method.getDeclaringClass());
                assertSame(method, ClassUtil.getDeclaredMethod(owner, alias, signature));
            }
        }
    }

    private static final class Signatures {
        Signatures(final String input) {
        }

        Signatures(final int input, final String other) {
        }

        void apply(final String input) {
        }

        void apply(final int input, final String other) {
        }
    }

    @Test
    void signatureKeysCannotChangeWhenTheCallerReusesItsArray() throws Exception {
        for (final Class<?>[] arguments : new Class<?>[][] { { String.class }, { int.class, String.class } }) {
            final Class<?>[] original = arguments.clone();
            final var ctor = ClassUtil.getDeclaredConstructor(Signatures.class, arguments);
            final Method method = ClassUtil.getDeclaredMethod(Signatures.class, "apply", arguments);
            assertEquals(Signatures.class.getDeclaredConstructor(arguments), ctor);
            assertEquals(Signatures.class.getDeclaredMethod("apply", arguments), method);

            for (final Class<?> invalid : new Class<?>[] { Signatures.class, null }) {
                arguments[0] = invalid;
                assertNull(ClassUtil.getDeclaredConstructor(Signatures.class, arguments));
                assertNull(ClassUtil.getDeclaredMethod(Signatures.class, "apply", arguments));
                assertSame(ctor, ClassUtil.getDeclaredConstructor(Signatures.class, original));
                assertSame(method, ClassUtil.getDeclaredMethod(Signatures.class, "apply", original));
            }
        }
    }

    @Test
    void aMissDoesNotChangeCaseMatchingAtASurrogateBoundary() throws Exception {
        final String letter = Character.toString(0x10400);
        final String name = letter + "a";
        // The query shares the first high surrogate, then has an entire supplementary character.
        // Leave the result to the running JDK, even for this malformed UTF-16 input.
        final String query = letter.charAt(0) + letter;
        final byte[] bytes = classBytes("metadata.Surrogates", name);
        final Class<?> owner = new ClassLoader() {
            Class<?> define() {
                return defineClass("metadata.Surrogates", bytes, 0, bytes.length);
            }
        }.define();
        final Method expected = name.equalsIgnoreCase(query) ? owner.getDeclaredMethod(name) : null;
        assertNull(ClassUtil.getDeclaredMethod(owner, "missing"));
        assertEquals(expected, ClassUtil.getDeclaredMethod(owner, query));
    }

    @Test
    void overlappingDirectoryRootsVisitEachVisibleClassOnceAtDepthEight() throws Exception {
        final Path first = temp.resolve("first");
        final Path second = temp.resolve("second");
        final String pkg = "metadatascan.deep";
        final String leaf = pkg + ".sub".repeat(8);
        writeClass(first, leaf + ".LeafA");
        writeClass(second, leaf + ".LeafB");

        try (URLClassLoader loader = scannerLoader(first, second)) {
            final List<String> visited = new ArrayList<>();
            final List<String> expected = List.of(leaf + ".LeafA", leaf + ".LeafB");
            assertEquals(expected, names(scan(loader, pkg, true, false, cls -> {
                visited.add(cls.getName());
                return true;
            })));
            assertEquals(expected, visited);
            assertTrue(scan(loader, pkg, false, false, cls -> true).isEmpty());

            // Both files resolve to the same Class. A second hit would rerun the predicate without exposing a new class.
            writeClass(second, leaf + ".LeafA");
            assertEquals(expected, names(scan(loader, pkg, true, false, cls -> true)));
            visited.clear();
            assertEquals(List.of(leaf + ".LeafB"), names(scan(loader, pkg, true, false, cls -> {
                visited.add(cls.getName());
                return cls.getSimpleName().equals("LeafB");
            })));
            assertEquals(expected, visited, "Rejected classes must also be visited just once");
        }
    }

    @Test
    void onePackageResourceCannotExposeAChildAsADirectClassOrVisitItTwice() throws Exception {
        final String pkg = "metadatascan.single";
        final String child = pkg + ".sub.Child";
        final String path = pkg.replace('.', '/') + "/";
        final Path directory = temp.resolve("directory");
        writeClass(directory, child);
        Files.write(directory.resolve(path + "sub.Child.class"), classBytes(child, null));

        final Path archive = Files.createDirectories(temp.resolve("folder!")).resolve("single.zip");
        // ZIP archives can contain repeated entries. The JDK's ZipOutputStream refuses to write them.
        try (ZipArchiveOutputStream zip = new ZipArchiveOutputStream(archive)) {
            for (final String entry : List.of(path, path + "sub/", path + "sub.Child.class", path + "sub\\Child.class", path + "/Child.class",
                    path + "sub//Child.class", path + "sub/Child.class", path + "sub/Child.class")) {
                zip.putArchiveEntry(new ZipArchiveEntry(entry));
                if (!entry.endsWith("/")) {
                    zip.write(classBytes(child, null));
                }
                zip.closeArchiveEntry();
            }
        }

        for (final Path root : List.of(directory, archive)) {
            try (URLClassLoader loader = scannerLoader(root)) {
                final List<String> visited = new ArrayList<>();
                final Predicate<Class<?>> reject = cls -> {
                    visited.add(cls.getName());
                    return false;
                };
                assertTrue(scan(loader, pkg, false, false, reject).isEmpty());
                assertTrue(visited.isEmpty(), "A dotted filename cannot make a child part of its parent's package");
                assertEquals(List.of(child), names(scan(loader, pkg, true, false, cls -> true)));
                assertTrue(scan(loader, pkg, true, false, reject).isEmpty());
                assertEquals(List.of(child), visited);
            }
        }
    }

    @Test
    void mixedJarAndDirectoryDiscoveryPreservesPhysicalOrderAndNonrecursiveFiltering() throws Exception {
        final String pkg = "metadatascan.mixed";
        final Path directory = temp.resolve("directory");
        writeClass(directory, pkg + ".Direct");
        final Path archive = temp.resolve("fixtures.jar");
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(archive))) {
            for (final String name : List.of("metadatascan/", "metadatascan/mixed/", "metadatascan/mixed/sub/")) {
                jar.putNextEntry(new JarEntry(name));
                jar.closeEntry();
            }
            for (final String name : List.of(pkg + ".JarFirst", pkg + ".sub.JarChild", pkg + ".JarLast")) {
                jar.putNextEntry(new JarEntry(name.replace('.', '/') + ".class"));
                jar.write(classBytes(name, null));
                jar.closeEntry();
            }
        }

        try (URLClassLoader loader = scannerLoader(directory, archive)) {
            final List<String> visited = new ArrayList<>();
            assertEquals(List.of(pkg + ".Direct", pkg + ".JarFirst", pkg + ".sub.JarChild", pkg + ".JarLast"), names(scan(loader, pkg, true, false, cls -> {
                visited.add(cls.getName());
                return true;
            })));
            assertEquals(List.of(pkg + ".Direct", pkg + ".JarFirst", pkg + ".sub.JarChild", pkg + ".JarLast"), visited);
            assertEquals(List.of(pkg + ".Direct", pkg + ".JarFirst", pkg + ".JarLast"), names(scan(loader, pkg, false, false, cls -> true)));

            final AssertionError marker = new AssertionError("predicate failure");
            assertSame(marker, assertThrows(InvocationTargetException.class, () -> scan(loader, pkg, true, true, cls -> {
                if (cls.getSimpleName().equals("JarFirst")) {
                    throw marker;
                }
                return true;
            })).getCause());
        }
        // On Windows a leaked JarFile would prevent removal after the class loader is closed.
        Files.delete(archive);
    }

    @Test
    void directoryDiscoveryRestoresTheParentPackageAcrossSiblingsAndSkippedSubtrees() throws Exception {
        final Path root = temp.resolve("siblings");
        final String pkg = "metadatascan.siblings";
        final List<String> expected = List.of(pkg + ".Top", pkg + ".first.Child", pkg + ".first.deep.Leaf", pkg + ".last.Child");
        for (final String name : expected) {
            writeClass(root, name);
        }

        final Path parent = root.resolve(pkg.replace('.', '/'));
        Files.write(Files.createDirectories(parent.resolve("skip.subtree")).resolve("Invalid.class"), new byte[] { 1 });
        Files.write(Files.createDirectories(parent.resolve("NotAClass.class")).resolve("Invalid.class"), new byte[] { 1 });

        try (URLClassLoader loader = scannerLoader(root)) {
            assertEquals(List.of(pkg + ".Top"), names(scan(loader, pkg, false, false, cls -> true)));
            final List<Class<?>> visited = new ArrayList<>();
            final List<?> result = scan(loader, pkg, true, false, cls -> {
                visited.add(cls);
                return true;
            });

            assertEquals(visited, result);
            assertEquals(expected, names(result).stream().sorted().toList());
        }
    }

    @Test
    void directoryDiscoveryKeepsLoadingFailuresAndPredicateFailuresSeparate() throws Exception {
        final String pkg = "metadatascan.errors";
        final Path directory = temp.resolve("errors");
        writeClass(directory, pkg + ".Good");
        Files.write(directory.resolve(pkg.replace('.', '/')).resolve("Broken.class"), new byte[] { 1, 2, 3 });
        Files.createDirectories(directory.resolve(pkg.replace('.', '/')).resolve("v1.2"));

        try (URLClassLoader loader = scannerLoader(directory)) {
            assertEquals(List.of(pkg + ".Good"), names(scan(loader, pkg, true, true, cls -> true)));
            assertTrue(assertThrows(InvocationTargetException.class, () -> scan(loader, pkg, true, false, cls -> true))
                    .getCause() instanceof IllegalStateException);
            final IllegalArgumentException marker = new IllegalArgumentException("predicate failure");
            assertSame(marker, assertThrows(InvocationTargetException.class, () -> scan(loader, pkg, true, true, cls -> {
                throw marker;
            })).getCause());
        }
    }

    @Test
    @Timeout(45)
    void handlesKeepPublicPrivateDefaultStaticCallerSensitiveAndVirtualSemanticsWithoutModuleOpens() throws Exception {
        final Path output = temp.resolve("handles.log");
        final String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        final Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx128m", "-cp", classpath,
                HandleProbe.class.getName()).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            assertTrue(process.waitFor(30, TimeUnit.SECONDS), "handle probe timed out");
            assertEquals(0, process.exitValue(), Files.readString(output));
        } finally {
            process.destroyForcibly();
        }
    }

    private static Map<?, ?> cache(final String fieldName, final Class<?> owner) throws Exception {
        final Field field = ClassUtil.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        return (Map<?, ?>) ((ClassValue<?>) field.get(null)).get(owner);
    }

    private static String alias(final int bits) {
        final char[] chars = ALIAS_NAME.toCharArray();
        for (int bit = 0; bit < 13; bit++) {
            if ((bits & (1 << bit)) != 0) {
                chars[bit] = Character.toUpperCase(chars[bit]);
            }
        }
        return new String(chars);
    }

    private static byte[] classBytes(final String binaryName, final String methodName) {
        final ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, binaryName.replace('.', '/'), null, "java/lang/Object", null);
        if (methodName != null) {
            for (final String descriptor : List.of("()V", "(I)V")) {
                final MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC, methodName, descriptor, null, null);
                method.visitCode();
                method.visitInsn(Opcodes.RETURN);
                method.visitMaxs(0, descriptor.equals("()V") ? 1 : 2);
                method.visitEnd();
            }
        }
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static void writeClass(final Path root, final String name) throws Exception {
        final Path file = root.resolve(name.replace('.', '/') + ".class");
        Files.createDirectories(file.getParent());
        Files.write(file, classBytes(name, null));
    }

    private static URLClassLoader scannerLoader(final Path... roots) throws Exception {
        final List<URL> urls = new ArrayList<>();
        for (final Path root : roots) {
            urls.add(root.toUri().toURL());
        }
        urls.add(ClassUtil.class.getProtectionDomain().getCodeSource().getLocation());
        for (final String entry : System.getProperty("java.class.path").split(File.pathSeparator)) {
            if (!entry.isEmpty()) {
                urls.add(new File(entry).toURI().toURL());
            }
        }
        return new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader());
    }

    private static List<?> scan(final ClassLoader loader, final String pkg, final boolean recursive, final boolean skipFailures,
            final Predicate<Class<?>> predicate) throws Exception {
        final Class<?> util = Class.forName(ClassUtil.class.getName(), true, loader);
        return (List<?>) util.getMethod("findClassesInPackage", String.class, boolean.class, boolean.class, Predicate.class)
                .invoke(null, pkg, recursive, skipFailures, predicate);
    }

    private static List<String> names(final List<?> classes) {
        return classes.stream().map(cls -> ((Class<?>) cls).getName()).toList();
    }

    public static class AliasOwner {
        public void abcdefghijklmnopqrstuvwx() {
        }

        public void abcdefghijklmnopqrstuvwx(final int value) {
        }
    }

    public static class AliasChild extends AliasOwner {
    }

    public static class ParallelAliasOwner {
        public void abcdefghijklmnopqrstuvwx() {
        }

        public void abcdefghijklmnopqrstuvwx(final int value) {
        }
    }

    public static class CaseOwner {
        public void alpha() {
        }

        public void Alpha() {
        }

        public void alpha(final int value) {
        }

        public void Alpha(final int value) {
        }
    }

    public interface WithDefault {
        default String value() {
            return "default";
        }
    }

    public static class Base implements WithDefault {
        public String virtual() {
            return "base";
        }

        private String hidden() {
            return "private";
        }
    }

    public static class Derived extends Base {
        @Override
        public String virtual() {
            return "derived";
        }
    }

    public static class HandleProbe {
        public static void main(final String[] args) throws Throwable {
            final MethodHandle length = ClassUtil.createMethodHandle(String.class.getMethod("length"));
            assertEquals(5, (int) length.invokeExact("value"));
            final MethodHandle parse = ClassUtil.createMethodHandle(Integer.class.getMethod("parseInt", String.class));
            assertEquals(42, (int) parse.invokeExact("42"));
            final MethodHandle virtual = ClassUtil.createMethodHandle(Base.class.getDeclaredMethod("virtual"));
            assertEquals("derived", (String) virtual.invokeExact((Base) new Derived()));
            final MethodHandle defaults = ClassUtil.createMethodHandle(WithDefault.class.getMethod("value"));
            assertEquals("default", (String) defaults.invokeExact((WithDefault) new Base()));
            final MethodHandle hidden = ClassUtil.createMethodHandle(Base.class.getDeclaredMethod("hidden"));
            assertEquals("private", (String) hidden.invokeExact(new Base()));
            final MethodHandle callerSensitive = ClassUtil.createMethodHandle(Class.class.getMethod("forName", String.class));
            assertSame(Base.class, (Class<?>) callerSensitive.invokeExact(Base.class.getName()));
            assertThrows(UnsupportedOperationException.class, () -> ClassUtil.createMethodHandle(String.class.getDeclaredMethod("coder")));
            final Class<?> unexported = Class.forName("jdk.internal.misc.VM");
            assertThrows(UnsupportedOperationException.class, () -> ClassUtil.createMethodHandle(unexported.getMethod("getSavedProperty", String.class)));
            System.out.println("public/private/default/static/caller-sensitive/virtual and module failure contracts passed");
        }
    }
}
