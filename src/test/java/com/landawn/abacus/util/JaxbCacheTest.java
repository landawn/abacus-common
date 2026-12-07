package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.StringReader;
import java.io.StringWriter;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import javax.xml.transform.sax.SAXSource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.xml.sax.InputSource;

import com.landawn.abacus.TestBase;

import jakarta.xml.bind.JAXBContext;
import jakarta.xml.bind.JAXBContextFactory;
import jakarta.xml.bind.JAXBElement;
import jakarta.xml.bind.JAXBException;
import jakarta.xml.bind.Marshaller;
import jakarta.xml.bind.Unmarshaller;
import jakarta.xml.bind.annotation.XmlRegistry;
import jakarta.xml.bind.annotation.XmlRootElement;

@Timeout(30)
public class JaxbCacheTest extends TestBase {
    @TempDir
    Path temp;

    @Test
    void identicalPathsUseTheirOwnLoaderEvenWhenLoadersCompareEqual() throws Exception {
        URL fixture = compileFixture();
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        try (EqualLoader first = new EqualLoader(fixture);
             EqualLoader second = new EqualLoader(fixture)) {
            assertEquals(first, second);
            for (EqualLoader loader : List.of(first, second)) {
                Thread.currentThread().setContextClassLoader(loader);
                Class<?> beanType = Class.forName("reviewjaxb.Person", true, loader);
                Object bean = beanType.getConstructor().newInstance();
                beanType.getField("value").set(bean, "\u4e2d\ud83d\ude00 & < >");
                StringWriter writer = new StringWriter();
                XmlUtil.createMarshaller("reviewjaxb").marshal(bean, writer);
                Object decoded = XmlUtil.createUnmarshaller("reviewjaxb").unmarshal(new StringReader(writer.toString()));
                assertSame(beanType, decoded.getClass());
                assertEquals("\u4e2d\ud83d\ude00 & < >", beanType.getField("value").get(decoded));
                String xml = XmlUtil.marshal(bean);
                Object typed = XmlUtil.unmarshal(beanType, xml);
                assertSame(beanType, typed.getClass());
                assertEquals(beanType.getField("value").get(bean), beanType.getField("value").get(typed));
            }
        } finally {
            Thread.currentThread().setContextClassLoader(original);
        }
    }

    @Test
    void liveContextsAreReusedAndClassBindingsAreScopedByAmbientLoader() throws Exception {
        URL fixture = compileFixture();
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        try (EqualLoader first = new EqualLoader(fixture);
             EqualLoader second = new EqualLoader(fixture)) {
            Thread.currentThread().setContextClassLoader(first);
            JAXBContext path = context("reviewjaxb");
            JAXBContext type = context(StableBean.class);
            assertSame(path, context("reviewjaxb"));
            assertSame(type, context(StableBean.class));
            Thread.currentThread().setContextClassLoader(second);
            assertNotSame(path, context("reviewjaxb"));
            assertNotSame(type, context(StableBean.class));
            Thread.currentThread().setContextClassLoader(null);
            JAXBContext nullLoader = context(StableBean.class);
            assertSame(nullLoader, context(StableBean.class));
            assertNotSame(type, nullLoader);
        } finally {
            Thread.currentThread().setContextClassLoader(original);
        }
        assertThrows(IllegalArgumentException.class, () -> XmlUtil.createMarshaller((Class<?>) null));
        assertThrows(IllegalArgumentException.class, () -> XmlUtil.createUnmarshaller((String) null));
        for (int i = 0; i < 2; i++) {
            assertThrows(RuntimeException.class, () -> XmlUtil.createMarshaller("missing.review.jaxb"));
        }
    }

    @Test
    void concurrentColdRequestsPublishOneLiveContext() throws Exception {
        URL fixture = compileFixture();
        try (EqualLoader loader = new EqualLoader(fixture)) {
            ExecutorService executor = Executors.newFixedThreadPool(8);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<JAXBContext>> futures = new ArrayList<>();
            try {
                for (int i = 0; i < 8; i++) {
                    futures.add(executor.submit(() -> {
                        ClassLoader original = Thread.currentThread().getContextClassLoader();
                        try {
                            Thread.currentThread().setContextClassLoader(loader);
                            assertTrue(start.await(10, TimeUnit.SECONDS));
                            return context("reviewjaxb");
                        } finally {
                            Thread.currentThread().setContextClassLoader(original);
                        }
                    }));
                }
                start.countDown();
                Set<JAXBContext> contexts = Collections.newSetFromMap(new IdentityHashMap<>());
                for (Future<JAXBContext> future : futures) {
                    contexts.add(future.get(10, TimeUnit.SECONDS));
                }
                assertEquals(1, contexts.size());
            } finally {
                start.countDown();
                futures.forEach(future -> future.cancel(true));
                executor.shutdownNow();
                assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
            }
        }
    }

    // A package ObjectFactory (or an explicitly referenced registry) is optional. If its @XmlSeeAlso names a class
    // that is absent at run time, reading the annotation fails; the model must then bind as if the registry did not exist.
    @Test
    void registryReferringToAnAbsentClassDoesNotPreventBindingTheModel() throws Exception {
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assumeTrue(compiler != null, "no system Java compiler");
        Class.forName(XmlUtil.class.getName());
        final Path dir = temp.resolve("absent");
        writeSource(dir, "reviewabsent/Model.java", """
                package reviewabsent;
                @jakarta.xml.bind.annotation.XmlRootElement(name = "model")
                public class Model {
                    public String value;
                    public Model() {}
                }
                """);
        writeSource(dir, "reviewabsent/ObjectFactory.java", """
                package reviewabsent;
                @jakarta.xml.bind.annotation.XmlRegistry
                @jakarta.xml.bind.annotation.XmlSeeAlso(Optional.class)
                public class ObjectFactory {
                    public Model createModel() { return new Model(); }
                }
                """);
        writeSource(dir, "reviewabsent/Optional.java", """
                package reviewabsent;
                public class Optional {}
                """);
        writeSource(dir, "reviewexplicit/Model.java", """
                package reviewexplicit;
                @jakarta.xml.bind.annotation.XmlRootElement(name = "model")
                @jakarta.xml.bind.annotation.XmlSeeAlso(Registry.class)
                public class Model {
                    public String value;
                    public Model() {}
                }
                """);
        writeSource(dir, "reviewexplicit/Registry.java", """
                package reviewexplicit;
                @jakarta.xml.bind.annotation.XmlRegistry
                @jakarta.xml.bind.annotation.XmlSeeAlso(Optional.class)
                public class Registry {
                    public Model createModel() { return new Model(); }
                }
                """);
        writeSource(dir, "reviewexplicit/Optional.java", """
                package reviewexplicit;
                public class Optional {}
                """);
        compile(compiler, dir, "reviewabsent/Model.java", "reviewabsent/ObjectFactory.java", "reviewabsent/Optional.java", "reviewexplicit/Model.java",
                "reviewexplicit/Registry.java", "reviewexplicit/Optional.java");
        Files.delete(dir.resolve("reviewabsent/Optional.class"));
        Files.delete(dir.resolve("reviewexplicit/Optional.class"));

        try (URLClassLoader loader = new URLClassLoader(new URL[] { dir.toUri().toURL() }, JaxbCacheTest.class.getClassLoader())) {
            // Precondition: the registry is there, but its optional reference cannot be materialised.
            final Class<?> factory = Class.forName("reviewabsent.ObjectFactory", false, loader);
            assertThrows(TypeNotPresentException.class, () -> factory.getAnnotation(jakarta.xml.bind.annotation.XmlSeeAlso.class).value());

            final Class<?> model = Class.forName("reviewabsent.Model", true, loader);
            final Object bean = model.getConstructor().newInstance();
            model.getField("value").set(bean, "v");
            final StringWriter writer = new StringWriter();
            JaxbBinding.of(model).createMarshaller().marshal(bean, writer);
            assertTrue(writer.toString().contains("<value>v</value>"), writer.toString());
            final Object decoded = JaxbBinding.of(model).unmarshal(new SAXSource(new InputSource(new StringReader(writer.toString()))));
            assertSame(model, decoded.getClass());
            assertEquals("v", model.getField("value").get(decoded));

            // An explicitly referenced registry is skipped the same way, so the failure, if any, is the provider's own
            // (the reference implementation cannot bind this model), exactly as for XmlUtil.createMarshaller(Class).
            final Class<?> explicit = Class.forName("reviewexplicit.Model", true, loader);
            assertEquals(outcome(() -> XmlUtil.createMarshaller(explicit)), outcome(() -> JaxbBinding.of(explicit).createMarshaller()));
        }
    }

    // Root names are cached per context instance. Two contexts that merely compare equal can bind different roots.
    @Test
    void rootNamesAreCachedPerContextInstanceEvenWhenContextsCompareEqual() throws Exception {
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assumeTrue(compiler != null, "no system Java compiler");
        Class.forName(XmlUtil.class.getName());
        final Path dir = temp.resolve("roots");
        writeSource(dir, "reviewroots/Model.java", """
                package reviewroots;
                @jakarta.xml.bind.annotation.XmlRootElement(name = "model")
                public class Model {
                    public String value;
                    public Model() {}
                }
                """);
        writeSource(dir, "reviewroots/ObjectFactory.java", """
                package reviewroots;
                @jakarta.xml.bind.annotation.XmlRegistry
                public class ObjectFactory {
                    public Model createModel() { return new Model(); }
                    @jakarta.xml.bind.annotation.XmlElementDecl(name = "alternate")
                    public jakarta.xml.bind.JAXBElement<Model> createAlternate(Model value) {
                        return new jakarta.xml.bind.JAXBElement<>(new javax.xml.namespace.QName("alternate"), Model.class, value);
                    }
                }
                """);
        compile(compiler, dir, "reviewroots/Model.java", "reviewroots/ObjectFactory.java");
        final Path services = temp.resolve("services.txt");
        Files.writeString(services, EqualContextFactory.class.getName() + "\n", StandardCharsets.UTF_8);

        final ClassLoader original = Thread.currentThread().getContextClassLoader();
        try (URLClassLoader loader = new URLClassLoader(new URL[] { dir.toUri().toURL() }, JaxbCacheTest.class.getClassLoader())) {
            final Class<?> model = Class.forName("reviewroots.Model", true, loader);
            final JaxbBinding binding = JaxbBinding.of(model);

            // This provider binds the model without its registry: "model" is the only root.
            final ProviderLoader narrowLoader = new ProviderLoader(services.toUri().toURL(), false);
            Thread.currentThread().setContextClassLoader(narrowLoader);
            assertSame(model, binding.unmarshal(source("<model><value>a</value></model>")).getClass());
            assertEquals(1, EqualContextFactory.CREATED.stream().filter(it -> it.registryRequested).count());
            final EqualContext narrow = EqualContextFactory.CREATED.stream().filter(it -> it.registryRequested).findFirst().orElseThrow();
            assertThrows(JAXBException.class, () -> narrow.createUnmarshaller().unmarshal(new StringReader("<alternate><value>b</value></alternate>")));

            // This provider binds the registry too. Its context equals the first one, but also accepts "alternate".
            Thread.currentThread().setContextClassLoader(new ProviderLoader(services.toUri().toURL(), true));
            final Object result = binding.unmarshal(source("<alternate><value>b</value></alternate>"));
            final Object value = assertInstanceOf(JAXBElement.class, result).getValue();
            assertSame(model, value.getClass());
            assertEquals("b", model.getField("value").get(value));
            final List<EqualContext> wide = EqualContextFactory.CREATED.stream().filter(it -> it.registryRequested).toList();
            assertEquals(2, wide.size());
            assertNotSame(wide.get(0), wide.get(1));
            assertEquals(wide.get(0), wide.get(1));
            assertNotNull(wide.get(1).createUnmarshaller().unmarshal(new StringReader("<alternate><value>b</value></alternate>")));
            // The first context keeps its own root names.
            Thread.currentThread().setContextClassLoader(narrowLoader);
            assertSame(model, binding.unmarshal(source("<model><value>c</value></model>")).getClass());
            assertThrows(JAXBException.class, () -> binding.unmarshal(source("<alternate><value>d</value></alternate>")));
            assertEquals(2, EqualContextFactory.CREATED.stream().filter(it -> it.registryRequested).count());
        } finally {
            Thread.currentThread().setContextClassLoader(original);
            EqualContextFactory.CREATED.clear();
        }
    }

    // The class of the failure, or null on success.
    private static Class<?> outcome(final java.util.concurrent.Callable<?> action) {
        try {
            action.call();
            return null;
        } catch (final Throwable e) {
            return e.getClass();
        }
    }

    private static SAXSource source(final String xml) {
        return new SAXSource(new InputSource(new StringReader(xml)));
    }

    private static void writeSource(final Path dir, final String name, final String code) throws Exception {
        final Path source = dir.resolve(name);
        Files.createDirectories(source.getParent());
        Files.writeString(source, code, StandardCharsets.UTF_8);
    }

    private static void compile(final JavaCompiler compiler, final Path dir, final String... names) {
        final List<String> args = new ArrayList<>(List.of("-proc:none", "-classpath",
                System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")), "-d", dir.toString()));
        for (final String name : names) {
            args.add(dir.resolve(name).toString());
        }
        assertEquals(0, compiler.run(null, null, null, args.toArray(String[]::new)));
    }

    /** Makes {@link EqualContextFactory} the only JAXB provider visible through the context class loader. */
    private static final class ProviderLoader extends ClassLoader {
        private final URL services;
        private final boolean bindRegistries;

        ProviderLoader(final URL services, final boolean bindRegistries) {
            super(JaxbCacheTest.class.getClassLoader());
            this.services = services;
            this.bindRegistries = bindRegistries;
        }

        @Override
        public Enumeration<URL> getResources(final String name) throws java.io.IOException {
            return ("META-INF/services/" + JAXBContextFactory.class.getName()).equals(name) ? Collections.enumeration(List.of(services))
                    : super.getResources(name);
        }
    }

    /** Decorates the reference implementation's contexts with contexts that all compare equal. */
    public static final class EqualContextFactory implements JAXBContextFactory {
        // Strong references keep every context (and so its cache entry) alive for the duration of the test.
        static final List<EqualContext> CREATED = new CopyOnWriteArrayList<>();

        @Override
        public JAXBContext createContext(final Class<?>[] classesToBeBound, final Map<String, ?> properties) throws JAXBException {
            final boolean bindRegistries = !(Thread.currentThread().getContextClassLoader() instanceof ProviderLoader loader) || loader.bindRegistries;
            final List<Class<?>> classes = new ArrayList<>();
            boolean registry = false;
            for (final Class<?> cls : classesToBeBound) {
                final boolean isRegistry = cls.isAnnotationPresent(XmlRegistry.class);
                registry |= isRegistry;
                if (bindRegistries || !isRegistry) {
                    classes.add(cls);
                }
            }
            final EqualContext context = new EqualContext(
                    new org.glassfish.jaxb.runtime.v2.JAXBContextFactory().createContext(classes.toArray(Class<?>[]::new), properties), registry);
            CREATED.add(context);
            return context;
        }

        @Override
        public JAXBContext createContext(final String contextPath, final ClassLoader classLoader, final Map<String, ?> properties) throws JAXBException {
            return new org.glassfish.jaxb.runtime.v2.JAXBContextFactory().createContext(contextPath, classLoader, properties);
        }
    }

    private static final class EqualContext extends JAXBContext {
        private final JAXBContext delegate;
        // Whether a registry was among the requested classes (it is bound only if the provider loader allows it).
        final boolean registryRequested;

        EqualContext(final JAXBContext delegate, final boolean registryRequested) {
            this.delegate = delegate;
            this.registryRequested = registryRequested;
        }

        @Override
        public Unmarshaller createUnmarshaller() throws JAXBException {
            return delegate.createUnmarshaller();
        }

        @Override
        public Marshaller createMarshaller() throws JAXBException {
            return delegate.createMarshaller();
        }

        @Override
        public boolean equals(final Object obj) {
            return obj instanceof EqualContext;
        }

        @Override
        public int hashCode() {
            return 1;
        }
    }

    private URL compileFixture() throws Exception {
        // Initialize unrelated XML factories under the normal application loader.
        Class.forName(XmlUtil.class.getName());
        Path source = temp.resolve("reviewjaxb/Person.java");
        Files.createDirectories(source.getParent());
        Files.writeString(source, """
                package reviewjaxb;
                @jakarta.xml.bind.annotation.XmlRootElement
                public class Person {
                    public String value;
                    public Person() {}
                }
                """, StandardCharsets.UTF_8);
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-classpath", classpath, "-d", temp.toString(), source.toString()));
        Files.writeString(temp.resolve("reviewjaxb/jaxb.index"), "Person\n", StandardCharsets.UTF_8);
        return temp.toUri().toURL();
    }

    // Identity observation holds a context strongly while asserting opportunistic cache reuse.
    private static JAXBContext context(Object binding) throws Exception {
        Method method = XmlUtil.class.getDeclaredMethod("jaxbContext", binding instanceof String ? String.class : Class.class);
        method.setAccessible(true);
        return (JAXBContext) method.invoke(null, binding);
    }

    @XmlRootElement
    public static class StableBean {
        public String value;
    }

    private static final class EqualLoader extends URLClassLoader {
        EqualLoader(URL fixture) {
            super(new URL[] { fixture }, JaxbCacheTest.class.getClassLoader());
        }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof EqualLoader;
        }

        @Override
        public int hashCode() {
            return 1;
        }
    }
}
