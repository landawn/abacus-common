package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Set;
import java.util.SortedMap;
import java.util.Spliterator;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import javax.xml.parsers.SAXParserFactory;
import javax.xml.transform.sax.SAXSource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.xml.sax.InputSource;
import org.xml.sax.helpers.DefaultHandler;

import com.google.common.collect.ForwardingSet;
import com.google.common.collect.Sets;
import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.parser.ParserRegressionFixes20261122Test.AdversarialSetChildBean;
import com.landawn.abacus.parser.ParserRegressionFixes20261122Test.AdversarialSetHolder;
import com.landawn.abacus.parser.jaxbbinding.ObjectFactory;
import com.landawn.abacus.util.JaxbBinding;

import jakarta.xml.bind.JAXBContext;
import jakarta.xml.bind.JAXBContextFactory;
import jakarta.xml.bind.JAXBException;
import jakarta.xml.bind.Marshaller;
import jakarta.xml.bind.UnmarshalException;
import jakarta.xml.bind.Unmarshaller;
import jakarta.xml.bind.annotation.XmlRootElement;

public class ParserBindingReviewTest extends TestBase {
    @Test
    public void testPropertyReachableSubtypeRetainsRegistryValues() {
        final XmlParser parser = ParserFactory.createJaxbParser();
        final ObjectFactory.AliasChild child = new ObjectFactory.AliasChild();
        final ObjectFactory.Detail detail = new ObjectFactory.Detail();
        detail.text = "typed detail";
        child.detail = detail;
        final ObjectFactory.AliasBase result = parser.deserialize(parser.serialize(child), ObjectFactory.AliasBase.class);
        assertEquals(detail.text, assertInstanceOf(ObjectFactory.Detail.class, assertInstanceOf(ObjectFactory.AliasChild.class, result).detail).text);
    }

    @Test
    public void testDiscardedFactoryCannotRejectFallbackRoot() {
        final XmlParser parser = ParserFactory.createJaxbParser();
        final String xml = "<child><label>fallback</label></child>";
        final var value = parser.deserialize(xml, com.landawn.abacus.parser.jaxbfallback.ObjectFactory.Base.class);
        assertEquals("fallback", assertInstanceOf(com.landawn.abacus.parser.jaxbfallback.ObjectFactory.Child.class, value).label);
        final var explicit = parser.deserialize(xml, com.landawn.abacus.parser.jaxbfallback.ObjectFactory.ExplicitBase.class);
        assertEquals("fallback", assertInstanceOf(com.landawn.abacus.parser.jaxbfallback.ObjectFactory.ExplicitChild.class, explicit).label);
        assertInstanceOf(com.landawn.abacus.parser.jaxbfallback.ObjectFactory.ExplicitBase.class,
                parser.deserialize("<explicit/>", com.landawn.abacus.parser.jaxbfallback.ObjectFactory.ExplicitBase.class));
    }

    @Test
    public void testForwardedCheckedKeySetProtectsBackingValue() {
        final AdversarialSetChildBean key = new AdversarialSetChildBean(1, "key");
        final ConcurrentHashMap<AdversarialSetChildBean, String> invoices = new ConcurrentHashMap<>();
        invoices.put(key, "invoice-1");
        final Set<AdversarialSetChildBean> checked = Collections.checkedSet(invoices.keySet("default"), AdversarialSetChildBean.class);
        final AdversarialSetHolder holder = new AdversarialSetHolder();
        holder.setChildren(new ForwardingSet<>() {
            @Override
            protected Set<AdversarialSetChildBean> delegate() {
                return checked;
            }
        });
        assertThrows(UnsupportedOperationException.class, () -> ParserUtil.getBeanInfo(AdversarialSetHolder.class).setPropValue(holder, "children.count", 2));
        assertEquals(1, key.getCount());
        assertSame(key, invoices.keys().nextElement());
        assertEquals("invoice-1", invoices.get(key));
    }

    @Test
    public void testFilteredSortedSetSupportsNestedWrites() {
        final TreeSet<AdversarialSetChildBean> backing = new TreeSet<>(Comparator.comparingInt(AdversarialSetChildBean::getCount));
        final AdversarialSetChildBean child = new AdversarialSetChildBean(1, "first");
        final AdversarialSetChildBean sibling = new AdversarialSetChildBean(2, "second");
        backing.add(child);
        backing.add(sibling);
        final AdversarialSetHolder holder = new AdversarialSetHolder();
        holder.setChildren(Sets.filter(backing, bean -> bean.getCount() > 0));
        ParserUtil.getBeanInfo(AdversarialSetHolder.class).setPropValue(holder, "children.count", 3);
        assertEquals(3, child.getCount());
        assertSame(sibling, backing.first());
        assertSame(child, backing.last());
        assertThrows(RuntimeException.class, () -> ParserUtil.getBeanInfo(AdversarialSetHolder.class).setPropValue(holder, "children.count", "invalid"));
        assertSame(sibling, backing.first());
        assertEquals(2, backing.size());
    }

    @XmlRootElement(name = "plain")
    public static class PlainRoot {
    }

    @Test
    public void testNoRegistryRestoresHandlersOnSuccessAndFailure() throws Exception {
        final var reader = SAXParserFactory.newDefaultNSInstance().newSAXParser().getXMLReader();
        final var content = new DefaultHandler();
        final var error = new DefaultHandler();
        reader.setContentHandler(content);
        reader.setErrorHandler(error);
        final JaxbBinding binding = JaxbBinding.of(PlainRoot.class);
        assertInstanceOf(PlainRoot.class, binding.unmarshal(new SAXSource(new InputSource(new StringReader("<plain/>")))));
        assertInstanceOf(PlainRoot.class, binding.unmarshal(new SAXSource(reader, new InputSource(new StringReader("<plain/>")))));
        assertSame(content, reader.getContentHandler());
        assertSame(error, reader.getErrorHandler());
        assertThrows(JAXBException.class, () -> binding.unmarshal(new SAXSource(reader, new InputSource(new StringReader("<plain>")))));
        assertSame(content, reader.getContentHandler());
        assertSame(error, reader.getErrorHandler());
    }

    public static class DelegatingFactory implements JAXBContextFactory {
        // Proves that the test context loader actually selected this provider.
        static final AtomicInteger createdContexts = new AtomicInteger();
        private final JAXBContextFactory provider = new org.glassfish.jaxb.runtime.v2.JAXBContextFactory();

        @Override
        public JAXBContext createContext(final Class<?>[] types, final Map<String, ?> properties) throws JAXBException {
            createdContexts.incrementAndGet();
            return wrap(provider.createContext(types, properties));
        }

        @Override
        public JAXBContext createContext(final String path, final ClassLoader loader, final Map<String, ?> properties) throws JAXBException {
            return wrap(provider.createContext(path, loader, properties));
        }

        private JAXBContext wrap(final JAXBContext delegate) {
            return new JAXBContext() {
                @Override
                public Marshaller createMarshaller() throws JAXBException {
                    return delegate.createMarshaller();
                }

                @Override
                public Unmarshaller createUnmarshaller() throws JAXBException {
                    return delegate.createUnmarshaller();
                }
            };
        }
    }

    @Test
    public void testDelegatingProviderRetainsAcronymRootBinding(@TempDir final Path servicesRoot) throws Exception {
        final int before = DelegatingFactory.createdContexts.get();
        withProvider(servicesRoot, DelegatingFactory.class, () -> {
            final XmlParser parser = ParserFactory.createJaxbParser();
            final ObjectFactory.XMLDocument doc = new ObjectFactory.XMLDocument();
            final ObjectFactory.Detail detail = new ObjectFactory.Detail();
            detail.text = "from registry";
            doc.detail = detail;
            final var restored = parser.deserialize(parser.serialize(doc), ObjectFactory.XMLDocument.class);
            assertEquals(detail.text, assertInstanceOf(ObjectFactory.Detail.class, restored.detail).text);
        });
        assertTrue(DelegatingFactory.createdContexts.get() > before, "The decorating provider must be the one that bound the model");
    }

    interface ProviderBody {
        void run() throws Exception;
    }

    // Runs body with a context class loader whose only JAXBContextFactory service is factory.
    private static void withProvider(final Path servicesRoot, final Class<? extends JAXBContextFactory> factory, final ProviderBody body) throws Exception {
        final String service = "META-INF/services/" + JAXBContextFactory.class.getName();
        final Path descriptor = servicesRoot.resolve(service);
        Files.createDirectories(descriptor.getParent());
        Files.writeString(descriptor, factory.getName());
        final Thread thread = Thread.currentThread();
        final ClassLoader original = thread.getContextClassLoader();
        try (var loader = new URLClassLoader(new URL[] { servicesRoot.toUri().toURL() }, original) {
            @Override
            public Enumeration<URL> getResources(final String name) throws IOException {
                return service.equals(name) ? findResources(name) : super.getResources(name);
            }
        }) {
            thread.setContextClassLoader(loader);
            body.run();
        } finally {
            thread.setContextClassLoader(original);
        }
    }

    /**
     * A provider whose context is the RI's context type but whose model cannot be read, as after an incompatible RI
     * upgrade. JaxbBinding must fall back to its annotation scan instead of failing every document.
     */
    public static class UnreadableModelFactory implements JAXBContextFactory {
        static final AtomicInteger modelReads = new AtomicInteger();
        private final JAXBContextFactory provider = new org.glassfish.jaxb.runtime.v2.JAXBContextFactory();

        @Override
        public JAXBContext createContext(final Class<?>[] types, final Map<String, ?> properties) throws JAXBException {
            return wrap(provider.createContext(types, properties));
        }

        @Override
        public JAXBContext createContext(final String path, final ClassLoader loader, final Map<String, ?> properties) throws JAXBException {
            return wrap(provider.createContext(path, loader, properties));
        }

        private JAXBContext wrap(final JAXBContext delegate) {
            return new org.glassfish.jaxb.runtime.api.JAXBRIContext() {
                @Override
                public Marshaller createMarshaller() throws JAXBException {
                    return delegate.createMarshaller();
                }

                @Override
                public Unmarshaller createUnmarshaller() throws JAXBException {
                    return delegate.createUnmarshaller();
                }

                @Override
                public org.glassfish.jaxb.runtime.v2.model.runtime.RuntimeTypeInfoSet getRuntimeTypeInfoSet() {
                    modelReads.incrementAndGet();
                    throw new IllegalStateException("model unavailable");
                }

                @Override
                public boolean hasSwaRef() {
                    throw new UnsupportedOperationException();
                }

                @Override
                public javax.xml.namespace.QName getElementName(final Object o) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public javax.xml.namespace.QName getElementName(final Class o) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public org.glassfish.jaxb.runtime.api.Bridge createBridge(final org.glassfish.jaxb.runtime.api.TypeReference ref) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public <B, V> org.glassfish.jaxb.runtime.api.RawAccessor<B, V> getElementPropertyAccessor(final Class<B> wrapperBean, final String nsUri,
                        final String localName) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public List<String> getKnownNamespaceURIs() {
                    throw new UnsupportedOperationException();
                }

                @Override
                public void generateSchema(final jakarta.xml.bind.SchemaOutputResolver resolver) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public javax.xml.namespace.QName getTypeName(final org.glassfish.jaxb.runtime.api.TypeReference ref) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public String getBuildId() {
                    throw new UnsupportedOperationException();
                }

                @Override
                public void generateEpisode(final javax.xml.transform.Result output) {
                    throw new UnsupportedOperationException();
                }
            };
        }
    }

    @Test
    public void testUnreadableProviderModelFallsBackToAnnotationScan(@TempDir final Path servicesRoot) throws Exception {
        final int before = UnreadableModelFactory.modelReads.get();
        withProvider(servicesRoot, UnreadableModelFactory.class, () -> {
            final XmlParser parser = ParserFactory.createJaxbParser();
            final ObjectFactory.XMLDocument doc = new ObjectFactory.XMLDocument();
            final ObjectFactory.Detail detail = new ObjectFactory.Detail();
            detail.text = "annotation scan";
            doc.detail = detail;
            final var restored = parser.deserialize(parser.serialize(doc), ObjectFactory.XMLDocument.class);
            assertEquals(detail.text, assertInstanceOf(ObjectFactory.Detail.class, restored.detail).text);
            // An incompatible registered root is still rejected by the fallback roots.
            assertThrows(ParsingException.class, () -> parser.deserialize("<XMLThing/>", ObjectFactory.XMLDocument.class));
        });
        assertTrue(UnreadableModelFactory.modelReads.get() > before, "The failing model read must have been attempted");
    }

    /**
     * A provider that hides the RI behind its own context and unmarshaller types, so JaxbBinding cannot read the
     * provider's model and approximates roots with an annotation scan.
     */
    public static class OpaqueProviderFactory implements JAXBContextFactory {
        static final AtomicInteger createdContexts = new AtomicInteger();
        private final JAXBContextFactory provider = new org.glassfish.jaxb.runtime.v2.JAXBContextFactory();

        @Override
        public JAXBContext createContext(final Class<?>[] types, final Map<String, ?> properties) throws JAXBException {
            createdContexts.incrementAndGet();
            return wrap(provider.createContext(types, properties));
        }

        @Override
        public JAXBContext createContext(final String path, final ClassLoader loader, final Map<String, ?> properties) throws JAXBException {
            return wrap(provider.createContext(path, loader, properties));
        }

        private JAXBContext wrap(final JAXBContext delegate) {
            return new JAXBContext() {
                @Override
                public Marshaller createMarshaller() throws JAXBException {
                    return delegate.createMarshaller();
                }

                @Override
                public Unmarshaller createUnmarshaller() throws JAXBException {
                    final Unmarshaller real = delegate.createUnmarshaller();
                    return (Unmarshaller) Proxy.newProxyInstance(Unmarshaller.class.getClassLoader(), new Class<?>[] { Unmarshaller.class },
                            (proxy, method, args) -> {
                                try {
                                    return method.invoke(real, args);
                                } catch (final InvocationTargetException e) {
                                    throw e.getCause();
                                }
                            });
                }
            };
        }
    }

    @Test
    public void testOpaqueProviderReadsPropertyReachableRootWithRegistry(@TempDir final Path servicesRoot) throws Exception {
        final XmlParser parser = ParserFactory.createJaxbParser();
        final ObjectFactory.PropertySub sub = new ObjectFactory.PropertySub();
        final ObjectFactory.Detail detail = new ObjectFactory.Detail();
        detail.text = "registry detail";
        sub.detail = detail;
        final String xml = parser.serialize(sub);
        final int before = OpaqueProviderFactory.createdContexts.get();
        withProvider(servicesRoot, OpaqueProviderFactory.class, () -> {
            // The annotation scan of PropertyBase's registry cannot see the property-reachable root "propertySub".
            // Only the registry context knows the Detail type declared by the package ObjectFactory.
            final ObjectFactory.PropertyBase result = parser.deserialize(xml, ObjectFactory.PropertyBase.class);
            assertEquals(detail.text, assertInstanceOf(ObjectFactory.Detail.class, assertInstanceOf(ObjectFactory.PropertySub.class, result).detail).text);
        });
        assertTrue(OpaqueProviderFactory.createdContexts.get() > before, "The opaque provider must be the one that bound the model");
        // With the RI's full model the same document binds through the registry as before.
        final ObjectFactory.PropertyBase direct = parser.deserialize(xml, ObjectFactory.PropertyBase.class);
        assertEquals(detail.text, assertInstanceOf(ObjectFactory.Detail.class, assertInstanceOf(ObjectFactory.PropertySub.class, direct).detail).text);
    }

    @Test
    public void testOpaqueProviderUsesJaxbDefaultNamesForAcronymRoots(@TempDir final Path servicesRoot) throws Exception {
        final XmlParser parser = ParserFactory.createJaxbParser();
        final ObjectFactory.Detail detail = new ObjectFactory.Detail();
        detail.text = "acronym";
        final ObjectFactory.AliasChild child = new ObjectFactory.AliasChild();
        child.detail = detail;
        final String aliasXml = parser.serialize(child);
        final ObjectFactory.XMLDocument doc = new ObjectFactory.XMLDocument();
        doc.detail = detail;
        final String docXml = parser.serialize(doc);
        // The JAXB RI names XMLDocument "xmlDocument" and XMLThing "xmlThing", not the JavaBeans "XMLDocument"/"XMLThing".
        assertTrue(docXml.contains("<xmlDocument"), docXml);
        assertTrue(parser.serialize(new ObjectFactory.XMLThing()).contains("<xmlThing"));

        withProvider(servicesRoot, OpaqueProviderFactory.class, () -> {
            // AliasChild's explicit root "XMLThing" used to be vetoed as the unrelated XMLThing class's guessed default name.
            final ObjectFactory.AliasBase alias = parser.deserialize(aliasXml, ObjectFactory.AliasBase.class);
            assertEquals(detail.text, assertInstanceOf(ObjectFactory.Detail.class, assertInstanceOf(ObjectFactory.AliasChild.class, alias).detail).text);
            final ObjectFactory.XMLDocument restored = parser.deserialize(docXml, ObjectFactory.XMLDocument.class);
            assertEquals(detail.text, assertInstanceOf(ObjectFactory.Detail.class, restored.detail).text);

            // An explicitly named, incompatible registry root is still rejected before it is constructed.
            final int constructions = ObjectFactory.SeeAlsoSubModel.constructions.get();
            assertThrows(ParsingException.class, () -> parser.deserialize("<seeAlsoSub/>", ObjectFactory.AliasBase.class));
            assertEquals(constructions, ObjectFactory.SeeAlsoSubModel.constructions.get());
        });
    }

    /** Counts unmarshallers created by contexts that bind the package ObjectFactory (the registry contexts). */
    public static class CountingFactory implements JAXBContextFactory {
        static final AtomicInteger registryUnmarshallers = new AtomicInteger();
        private final JAXBContextFactory provider = new org.glassfish.jaxb.runtime.v2.JAXBContextFactory();

        @Override
        public JAXBContext createContext(final Class<?>[] types, final Map<String, ?> properties) throws JAXBException {
            return wrap(provider.createContext(types, properties), List.of(types).contains(ObjectFactory.class));
        }

        @Override
        public JAXBContext createContext(final String path, final ClassLoader loader, final Map<String, ?> properties) throws JAXBException {
            return wrap(provider.createContext(path, loader, properties), false);
        }

        private JAXBContext wrap(final JAXBContext delegate, final boolean registry) {
            return new JAXBContext() {
                @Override
                public Marshaller createMarshaller() throws JAXBException {
                    return delegate.createMarshaller();
                }

                @Override
                public Unmarshaller createUnmarshaller() throws JAXBException {
                    if (registry) {
                        registryUnmarshallers.incrementAndGet();
                    }
                    return delegate.createUnmarshaller();
                }
            };
        }
    }

    @Test
    public void testRegistryUnmarshallerIsCreatedOnlyWhenUsed(@TempDir final Path servicesRoot) throws Exception {
        withProvider(servicesRoot, CountingFactory.class, () -> {
            final XmlParser parser = ParserFactory.createJaxbParser();
            final String xml = "<document xmlns=\"urn:model\"/>";
            // Warm up: the first document also reads the provider's model through one unmarshaller.
            assertInstanceOf(ObjectFactory.Document.class, parser.deserialize(xml, ObjectFactory.Document.class));
            final int warm = CountingFactory.registryUnmarshallers.get();
            assertTrue(warm > 0, "The counting provider must have bound the registry");

            // A root the registry does not declare is read with the plain binding; no registry unmarshaller is built.
            for (int i = 0; i < 3; i++) {
                assertThrows(ParsingException.class, () -> parser.deserialize("<unknownRoot/>", ObjectFactory.Document.class));
            }
            assertEquals(warm, CountingFactory.registryUnmarshallers.get());

            // A compatible root uses exactly one registry unmarshaller per document.
            assertInstanceOf(ObjectFactory.Document.class, parser.deserialize(xml, ObjectFactory.Document.class));
            assertEquals(warm + 1, CountingFactory.registryUnmarshallers.get());
        });
    }

    @Test
    public void testSaxFailuresCarryingExceptionsMatchThePlainPath() throws Exception {
        final IllegalStateException runtimeFailure = new IllegalStateException("handler failed");
        final IOException checkedFailure = new IOException("handler I/O failed");
        for (final Exception nested : List.<Exception> of(runtimeFailure, checkedFailure)) {
            final Throwable plain = saxFailure(JaxbBinding.of(PlainRoot.class), nested);
            final Throwable registry = saxFailure(JaxbBinding.of(ObjectFactory.Document.class), nested);
            assertEquals(plain.getClass(), registry.getClass(), nested.toString());
            if (nested instanceof RuntimeException) {
                // A runtime failure wrapped by a SAX callback is rethrown unchanged, as the JAXB runtime does.
                assertSame(nested, plain);
                assertSame(nested, registry);
            } else {
                assertEquals(plain.getCause() == null ? null : plain.getCause().getClass(),
                        registry.getCause() == null ? null : registry.getCause().getClass());
            }
        }
    }

    private static Throwable saxFailure(final JaxbBinding binding, final Exception nested) {
        final org.xml.sax.helpers.XMLFilterImpl reader = new org.xml.sax.helpers.XMLFilterImpl() {
            @Override
            public void parse(final InputSource input) throws org.xml.sax.SAXException {
                throw new org.xml.sax.SAXException(nested);
            }
        };
        return assertThrows(Exception.class, () -> binding.unmarshal(new SAXSource(reader, new InputSource(new StringReader("<plain/>")))));
    }

    private static Reader failingAfter(final String prefix, final IOException failure) {
        return new Reader() {
            private boolean sent;

            @Override
            public int read(final char[] buffer, final int offset, final int length) throws IOException {
                if (sent) {
                    throw failure;
                }
                sent = true;
                prefix.getChars(0, prefix.length(), buffer, offset);
                return prefix.length();
            }

            @Override
            public void close() {
            }
        };
    }

    private static byte[] malformedUtf8(final String rootElement) {
        // A Latin-1 'e acute' byte is not valid UTF-8.
        return ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>" + rootElement.replace("TEXT", "\u00e9")).getBytes(StandardCharsets.ISO_8859_1);
    }

    @Test
    public void testRegistryAndPlainPathsReportReadFailuresAlike() {
        final XmlParser parser = ParserFactory.createJaxbParser();

        final IOException registryFailure = new IOException("registry read failed");
        final UncheckedIOException registryIo = assertThrows(UncheckedIOException.class,
                () -> parser.deserialize(failingAfter("<document xmlns=\"urn:model\"><detail>", registryFailure), null, ObjectFactory.Document.class));
        assertSame(registryFailure, registryIo.getCause());
        final IOException plainFailure = new IOException("plain read failed");
        final UncheckedIOException plainIo = assertThrows(UncheckedIOException.class,
                () -> parser.deserialize(failingAfter("<plain>", plainFailure), null, PlainRoot.class));
        assertSame(plainFailure, plainIo.getCause());

        // Undecodable bytes are a malformed document, not an I/O failure, on both paths.
        final ParsingException registryBytes = assertThrows(ParsingException.class,
                () -> parser.deserialize(new ByteArrayInputStream(malformedUtf8("<document xmlns=\"urn:model\"><detail>TEXT</detail></document>")), null,
                        ObjectFactory.Document.class));
        final ParsingException plainBytes = assertThrows(ParsingException.class,
                () -> parser.deserialize(new ByteArrayInputStream(malformedUtf8("<plain>TEXT</plain>")), null, PlainRoot.class));
        assertEquals(plainBytes.getCause().getClass(), registryBytes.getCause().getClass());

        // Malformed XML: the same exception and the same JAXB cause on both paths.
        final ParsingException registryXml = assertThrows(ParsingException.class,
                () -> parser.deserialize("<document xmlns=\"urn:model\">", ObjectFactory.Document.class));
        final ParsingException plainXml = assertThrows(ParsingException.class, () -> parser.deserialize("<plain>", PlainRoot.class));
        assertInstanceOf(UnmarshalException.class, plainXml.getCause());
        assertInstanceOf(UnmarshalException.class, registryXml.getCause());

        // A registered root of another type is rejected before any of its objects are built.
        final ParsingException incompatible = assertThrows(ParsingException.class, () -> parser.deserialize("<XMLThing/>", ObjectFactory.Document.class));
        assertInstanceOf(UnmarshalException.class, incompatible.getCause());
    }

    @XmlRootElement
    public static class PlainUnbindable {
        public ObjectFactory.Marker marker;
    }

    @Test
    public void testContextCreationFailureIsReportedAlikeWithAndWithoutRegistry() {
        final XmlParser parser = ParserFactory.createJaxbParser();
        final RuntimeException plainWrite = assertThrows(RuntimeException.class, () -> parser.serialize(new PlainUnbindable()));
        final RuntimeException registryWrite = assertThrows(RuntimeException.class, () -> parser.serialize(new ObjectFactory.UnbindableModel()));
        assertEquals(plainWrite.getClass(), registryWrite.getClass());
        assertEquals(plainWrite.getCause().getClass(), registryWrite.getCause().getClass());

        final RuntimeException plainRead = assertThrows(RuntimeException.class, () -> parser.deserialize("<plainUnbindable/>", PlainUnbindable.class));
        final RuntimeException registryRead = assertThrows(RuntimeException.class,
                () -> parser.deserialize("<unbindableModel/>", ObjectFactory.UnbindableModel.class));
        assertEquals(plainRead.getClass(), registryRead.getClass());
        assertEquals(plainRead.getCause().getClass(), registryRead.getCause().getClass());
    }

    private static final Comparator<AdversarialSetChildBean> BY_COUNT = Comparator.comparingInt(AdversarialSetChildBean::getCount);

    @Test
    public void testSynchronizedSkipListWrappersNeedASelfLockingMonitor() {
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(AdversarialSetHolder.class);
        // Collections.synchronizedSet locks itself for every operation, so its monitor coordinates all writers.
        // The sorted and navigable variants are not trusted: their subviews lock the parent wrapper instead.
        final List<Function<NavigableSet<AdversarialSetChildBean>, Set<AdversarialSetChildBean>>> wrappers = List.of(Collections::synchronizedSet,
                Collections::synchronizedSortedSet, Collections::synchronizedNavigableSet,
                backing -> Collections.synchronizedNavigableSet(backing).tailSet(new AdversarialSetChildBean(0, "bound"), true));
        for (int i = 0; i < wrappers.size(); i++) {
            final boolean selfLocking = i == 0;
            final ConcurrentSkipListSet<AdversarialSetChildBean> backing = new ConcurrentSkipListSet<>(BY_COUNT);
            final AdversarialSetChildBean first = new AdversarialSetChildBean(1, "first");
            final AdversarialSetChildBean second = new AdversarialSetChildBean(3, "second");
            backing.add(first);
            backing.add(second);
            final Set<AdversarialSetChildBean> wrapped = wrappers.get(i).apply(backing);
            final AdversarialSetHolder holder = new AdversarialSetHolder();
            holder.setChildren(wrapped);

            if (selfLocking) {
                assertTrue(info.setPropValue(holder, "children.count", 5, false));
            } else {
                final UnsupportedOperationException e = assertThrows(UnsupportedOperationException.class,
                        () -> info.setPropValue(holder, "children.count", 5, false));
                assertTrue(e.getMessage().contains("Synchronize on the set"), e.getMessage());
                assertEquals(1, first.getCount());
                assertSame(first, backing.first());
                // A caller that holds the set's monitor (and has every writer do the same) coordinates the write.
                synchronized (wrapped) {
                    assertTrue(info.setPropValue(holder, "children.count", 5, false));
                }
            }
            // The head is detached, updated and re-sorted.
            assertEquals(5, first.getCount());
            assertEquals(2, backing.size());
            assertSame(second, backing.first());
            assertSame(first, backing.last());

            // A failing leaf restores the detached head.
            synchronized (wrapped) {
                assertThrows(RuntimeException.class, () -> info.setPropValue(holder, "children.count", "invalid", false));
            }
            assertEquals(2, backing.size());
            assertSame(second, backing.first());
            assertSame(first, backing.last());
        }
    }

    @Test
    public void testUncoordinatedCheckedSkipListSetIsRejectedUntilItsMonitorIsHeld() {
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(AdversarialSetHolder.class);
        final ConcurrentSkipListSet<AdversarialSetChildBean> backing = new ConcurrentSkipListSet<>(BY_COUNT);
        final AdversarialSetChildBean child = new AdversarialSetChildBean(1, "child");
        backing.add(child);
        final Set<AdversarialSetChildBean> checked = Collections.checkedSet(backing, AdversarialSetChildBean.class);
        final AdversarialSetHolder holder = new AdversarialSetHolder();
        holder.setChildren(checked);

        final UnsupportedOperationException e = assertThrows(UnsupportedOperationException.class, () -> info.setPropValue(holder, "children.count", 2, false));
        assertTrue(e.getMessage().contains("Synchronize on the set"), e.getMessage());
        assertEquals(1, child.getCount());
        assertSame(child, backing.first());

        synchronized (checked) {
            assertTrue(info.setPropValue(holder, "children.count", 2, false));
        }
        assertEquals(2, child.getCount());
        assertSame(child, backing.first());
        assertEquals(1, backing.size());
    }

    @Test
    public void testWrappedNewKeySetIsRejectedWithItsReason() {
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(AdversarialSetHolder.class);
        final Set<AdversarialSetChildBean> keys = ConcurrentHashMap.newKeySet();
        final AdversarialSetChildBean child = new AdversarialSetChildBean(1, "child");
        keys.add(child);
        final Set<AdversarialSetChildBean> delegating = new java.util.AbstractSet<>() {
            @Override
            public int size() {
                return keys.size();
            }

            @Override
            public Iterator<AdversarialSetChildBean> iterator() {
                return keys.iterator();
            }

            @Override
            public boolean add(final AdversarialSetChildBean value) {
                return keys.add(value);
            }

            @Override
            public boolean remove(final Object value) {
                return keys.remove(value);
            }
        };
        final AdversarialSetHolder holder = new AdversarialSetHolder();
        // The spliterator exposes the key set behind a JDK wrapper; the iterator exposes it behind a custom one.
        for (final Set<AdversarialSetChildBean> wrapped : List.of(Collections.synchronizedSet(keys), delegating)) {
            holder.setChildren(wrapped);
            final UnsupportedOperationException e = assertThrows(UnsupportedOperationException.class,
                    () -> info.setPropValue(holder, "children.count", 2, false));
            assertTrue(e.getMessage().contains("wraps a ConcurrentHashMap key set"), e.getMessage());
            assertEquals(1, child.getCount());
            assertTrue(keys.contains(child));
        }
    }

    @Test
    public void testUnsortedConcurrentCustomSetNeedsItsMonitor() {
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(AdversarialSetHolder.class);
        final Set<AdversarialSetChildBean> backing = Collections.synchronizedSet(new LinkedHashSet<>());
        final AdversarialSetChildBean child = new AdversarialSetChildBean(1, "child");
        backing.add(child);
        final AtomicInteger adds = new AtomicInteger();
        // A custom unsorted set that reports CONCURRENT. It can only be checked by adding the member back, which could
        // resurrect a member removed concurrently, so it is rejected before that probe unless its monitor is held.
        final Set<AdversarialSetChildBean> concurrent = new java.util.AbstractSet<>() {
            @Override
            public int size() {
                return backing.size();
            }

            @Override
            public Iterator<AdversarialSetChildBean> iterator() {
                return List.copyOf(backing).iterator();
            }

            @Override
            public Spliterator<AdversarialSetChildBean> spliterator() {
                return java.util.Spliterators.spliterator(iterator(), size(), Spliterator.CONCURRENT | Spliterator.DISTINCT);
            }

            @Override
            public boolean add(final AdversarialSetChildBean value) {
                adds.incrementAndGet();
                return backing.add(value);
            }

            @Override
            public boolean remove(final Object value) {
                return backing.remove(value);
            }

            @Override
            public boolean contains(final Object value) {
                return backing.contains(value);
            }
        };
        final AdversarialSetHolder holder = new AdversarialSetHolder();
        holder.setChildren(concurrent);
        final UnsupportedOperationException e = assertThrows(UnsupportedOperationException.class, () -> info.setPropValue(holder, "children.count", 7, false));
        assertTrue(e.getMessage().contains("Synchronize on the set"), e.getMessage());
        assertEquals(0, adds.get(), "The set must be rejected before the add probe");
        assertEquals(1, child.getCount());
        assertTrue(backing.contains(child));

        // Under the caller's monitor the read-only iterator falls back to removal through the set.
        synchronized (concurrent) {
            assertTrue(info.setPropValue(holder, "children.count", 7, false));
        }
        assertEquals(7, child.getCount());
        assertEquals(1, backing.size());
        assertTrue(backing.contains(new AdversarialSetChildBean(7, "probe")), "The updated child must be rehashed");

        // A JDK wrapper of a set from newSetFromMap over a ConcurrentHashMap exposes the same key view as a value-bearing
        // key set, so it is rejected before anything is removed.
        final Set<AdversarialSetChildBean> mapBacked = Collections.newSetFromMap(new ConcurrentHashMap<>());
        final AdversarialSetChildBean other = new AdversarialSetChildBean(1, "other");
        mapBacked.add(other);
        holder.setChildren(Collections.checkedSet(mapBacked, AdversarialSetChildBean.class));
        assertThrows(UnsupportedOperationException.class, () -> info.setPropValue(holder, "children.count", 7, false));
        assertEquals(1, other.getCount());
        assertTrue(mapBacked.contains(other));
    }

    @Test
    public void testCoordinatedSortedMapKeyViewWithoutAddKeepsItsEntry() {
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(AdversarialSetHolder.class);
        final SortedMap<AdversarialSetChildBean, String> map = Collections.synchronizedSortedMap(new ConcurrentSkipListMap<>(BY_COUNT));
        final AdversarialSetChildBean child = new AdversarialSetChildBean(1, "child");
        map.put(child, "value");
        final AdversarialSetHolder holder = new AdversarialSetHolder();
        holder.setChildren(map.keySet());
        assertThrows(UnsupportedOperationException.class, () -> info.setPropValue(holder, "children.count", 2, false));
        assertEquals(1, child.getCount());
        assertEquals("value", map.get(child));
        assertSame(child, map.firstKey());
    }

    @Test
    public void testFilteredUnsortedSetsSupportNestedWrites() {
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(AdversarialSetHolder.class);
        for (final Set<AdversarialSetChildBean> backing : List.<Set<AdversarialSetChildBean>> of(new java.util.HashSet<>(), new LinkedHashSet<>())) {
            final AdversarialSetChildBean first = new AdversarialSetChildBean(1, "first");
            final AdversarialSetChildBean second = new AdversarialSetChildBean(3, "second");
            backing.add(first);
            backing.add(second);
            final AdversarialSetChildBean head = backing.iterator().next();
            final AdversarialSetHolder holder = new AdversarialSetHolder();
            // The filtered view's predicate rejects the identity probe and its iterator is read-only, so the selected
            // member is removed through the view itself.
            holder.setChildren(Sets.filter(backing, bean -> bean.getCount() > 0));
            assertTrue(info.setPropValue(holder, "children.count", 7, false));
            assertEquals(7, head.getCount());
            assertEquals(2, backing.size());
            assertTrue(backing.contains(new AdversarialSetChildBean(7, "probe")), "The updated member must be rehashed");
            if (backing instanceof LinkedHashSet) {
                assertSame(head, backing.iterator().next(), "An insertion-ordered set keeps the member at its head");
            }

            assertThrows(RuntimeException.class, () -> info.setPropValue(holder, "children.count", "invalid", false));
            assertEquals(2, backing.size());
            assertTrue(backing.contains(head));
        }
    }

    /** A sorted set whose iterator is read-only and whose remove(Object) refuses every member. */
    private static final class RefusingSortedSet extends java.util.AbstractSet<AdversarialSetChildBean>
            implements java.util.SortedSet<AdversarialSetChildBean> {
        final TreeSet<AdversarialSetChildBean> storage = new TreeSet<>(BY_COUNT);

        @Override
        public int size() {
            return storage.size();
        }

        @Override
        public Iterator<AdversarialSetChildBean> iterator() {
            return Collections.unmodifiableSet(storage).iterator();
        }

        @Override
        public boolean contains(final Object value) {
            return storage.contains(value);
        }

        @Override
        public boolean add(final AdversarialSetChildBean value) {
            return storage.add(value);
        }

        @Override
        public boolean remove(final Object value) {
            return false;
        }

        @Override
        public Comparator<? super AdversarialSetChildBean> comparator() {
            return storage.comparator();
        }

        @Override
        public java.util.SortedSet<AdversarialSetChildBean> subSet(final AdversarialSetChildBean from, final AdversarialSetChildBean to) {
            return storage.subSet(from, to);
        }

        @Override
        public java.util.SortedSet<AdversarialSetChildBean> headSet(final AdversarialSetChildBean to) {
            return storage.headSet(to);
        }

        @Override
        public java.util.SortedSet<AdversarialSetChildBean> tailSet(final AdversarialSetChildBean from) {
            return storage.tailSet(from);
        }

        @Override
        public AdversarialSetChildBean first() {
            return storage.first();
        }

        @Override
        public AdversarialSetChildBean last() {
            return storage.last();
        }
    }

    @Test
    public void testSortedSetRefusingRemovalIsNotMutatedInPlace() {
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(AdversarialSetHolder.class);
        final RefusingSortedSet set = new RefusingSortedSet();
        final AdversarialSetChildBean first = new AdversarialSetChildBean(1, "first");
        final AdversarialSetChildBean second = new AdversarialSetChildBean(3, "second");
        set.storage.add(first);
        set.storage.add(second);
        final AdversarialSetHolder holder = new AdversarialSetHolder();
        holder.setChildren(set);
        // Mutating the head in place would leave count 5 before count 3 and break the sort order.
        assertThrows(UnsupportedOperationException.class, () -> info.setPropValue(holder, "children.count", 5, false));
        assertEquals(1, first.getCount());
        assertSame(first, set.storage.first());
        assertSame(second, set.storage.last());
    }

    @Test
    public void testForwardingSetWithInaccessibleDelegateIsCheckedThroughItsOwnViews(@TempDir final Path work) throws Exception {
        final javax.tools.JavaCompiler compiler = javax.tools.ToolProvider.getSystemJavaCompiler();
        org.junit.jupiter.api.Assumptions.assumeTrue(compiler != null, "A JDK compiler is required to build the named module");
        final Path guava = Path.of(ForwardingSet.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        final String guavaModule = java.lang.module.ModuleFinder.of(guava).findAll().iterator().next().descriptor().name();
        // Guava's own module requires failureaccess and, statically, its annotation libraries.
        final List<Path> modulePath = new java.util.ArrayList<>(List.of(guava));
        for (final String dependency : List.of("com.google.common.util.concurrent.internal.InternalFutureFailureAccess", "org.jspecify.annotations.Nullable",
                "com.google.errorprone.annotations.CanIgnoreReturnValue", "com.google.j2objc.annotations.J2ObjCIncompatible")) {
            try {
                final Path jar = Path
                        .of(Class.forName(dependency, false, ForwardingSet.class.getClassLoader()).getProtectionDomain().getCodeSource().getLocation().toURI());
                if (!modulePath.contains(jar)) {
                    modulePath.add(jar);
                }
            } catch (final ClassNotFoundException ignored) {
                // Optional for this Guava version.
            }
        }
        final String modulePathText = String.join(java.io.File.pathSeparator, modulePath.stream().map(Path::toString).toList());

        // A named module that exports, but does not open, its package: delegate() cannot be made accessible from here.
        final Path src = work.resolve("src");
        final Path pkg = Files.createDirectories(src.resolve("hidden/fwd"));
        Files.writeString(src.resolve("module-info.java"), "module hidden.fwd { requires " + guavaModule + "; exports hidden.fwd; }");
        Files.writeString(pkg.resolve("HiddenForwardingSet.java"),
                String.join("\n", "package hidden.fwd;", "public class HiddenForwardingSet<E> extends com.google.common.collect.ForwardingSet<E> {",
                        "    private final java.util.Set<E> backing;",
                        "    public HiddenForwardingSet(final java.util.Set<E> backing) { this.backing = backing; }",
                        "    @Override protected java.util.Set<E> delegate() { return backing; }", "}"));
        final Path classes = Files.createDirectories(work.resolve("classes"));
        final int status = compiler.run(null, null, null, "-proc:none", "--module-path", modulePathText, "-d", classes.toString(),
                src.resolve("module-info.java").toString(), pkg.resolve("HiddenForwardingSet.java").toString());
        assertEquals(0, status, "The named module must compile");

        final java.lang.module.Configuration configuration = ModuleLayer.boot()
                .configuration()
                .resolve(java.lang.module.ModuleFinder.compose(java.lang.module.ModuleFinder.of(classes),
                        java.lang.module.ModuleFinder.of(modulePath.toArray(Path[]::new))), java.lang.module.ModuleFinder.of(), Set.of("hidden.fwd"));
        final ModuleLayer layer = ModuleLayer.boot().defineModulesWithOneLoader(configuration, ClassLoader.getSystemClassLoader());
        final Class<?> hiddenType = layer.findLoader("hidden.fwd").loadClass("hidden.fwd.HiddenForwardingSet");
        assertTrue(hiddenType.getModule().isNamed());
        assertFalse(hiddenType.getDeclaredMethod("delegate").trySetAccessible(), "delegate() must not be accessible from the test");

        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(AdversarialSetHolder.class);
        final Set<AdversarialSetChildBean> backing = new LinkedHashSet<>();
        final AdversarialSetChildBean child = new AdversarialSetChildBean(1, "child");
        backing.add(child);
        @SuppressWarnings("unchecked")
        final Set<AdversarialSetChildBean> hidden = (Set<AdversarialSetChildBean>) hiddenType.getConstructor(Set.class).newInstance(backing);
        final AdversarialSetHolder holder = new AdversarialSetHolder();
        holder.setChildren(hidden);
        // A single-threaded set behind an inaccessible delegate is still updated (it used to be rejected outright).
        assertTrue(info.setPropValue(holder, "children.count", 4, false));
        assertEquals(4, child.getCount());
        assertTrue(backing.contains(new AdversarialSetChildBean(4, "probe")), "The updated child must be rehashed");

        // Its own iterator still exposes a ConcurrentHashMap key set, which is rejected before anything is removed.
        final ConcurrentHashMap<AdversarialSetChildBean, String> invoices = new ConcurrentHashMap<>();
        final AdversarialSetChildBean key = new AdversarialSetChildBean(1, "key");
        invoices.put(key, "invoice-1");
        @SuppressWarnings("unchecked")
        final Set<AdversarialSetChildBean> hiddenKeys = (Set<AdversarialSetChildBean>) hiddenType.getConstructor(Set.class)
                .newInstance(invoices.keySet("default"));
        holder.setChildren(hiddenKeys);
        assertThrows(UnsupportedOperationException.class, () -> info.setPropValue(holder, "children.count", 2, false));
        assertEquals("invoice-1", invoices.get(key));
        assertEquals(1, key.getCount());
    }

    /**
     * A custom set that reports CONCURRENT, exposes a read-only iterator and rejects non-bean keys in remove(Object), so
     * neither iterator removal nor the identity probe can detach a member. remove(Object) can also refuse every member.
     */
    private static class ReadOnlyIteratorConcurrentSet extends java.util.AbstractSet<AdversarialSetChildBean> {
        final Set<AdversarialSetChildBean> storage;
        boolean refuseRemoval;

        ReadOnlyIteratorConcurrentSet(final Set<AdversarialSetChildBean> storage) {
            this.storage = storage;
        }

        @Override
        public int size() {
            return storage.size();
        }

        @Override
        public Iterator<AdversarialSetChildBean> iterator() {
            return Collections.unmodifiableSet(storage).iterator();
        }

        @Override
        public Spliterator<AdversarialSetChildBean> spliterator() {
            return java.util.Spliterators.spliterator(iterator(), size(), Spliterator.CONCURRENT | Spliterator.DISTINCT);
        }

        @Override
        public boolean contains(final Object value) {
            return storage.contains(value);
        }

        @Override
        public boolean add(final AdversarialSetChildBean value) {
            return storage.add(value);
        }

        @Override
        public boolean remove(final Object value) {
            if (!(value instanceof AdversarialSetChildBean)) {
                throw new ClassCastException("Only beans can be removed");
            }
            return !refuseRemoval && storage.remove(value);
        }
    }

    private static final class ReadOnlyIteratorConcurrentSortedSet extends ReadOnlyIteratorConcurrentSet
            implements java.util.SortedSet<AdversarialSetChildBean> {
        ReadOnlyIteratorConcurrentSortedSet() {
            super(new TreeSet<>(BY_COUNT));
        }

        private TreeSet<AdversarialSetChildBean> sorted() {
            return (TreeSet<AdversarialSetChildBean>) storage;
        }

        @Override
        public Spliterator<AdversarialSetChildBean> spliterator() {
            return java.util.Spliterators.spliterator(iterator(), size(),
                    Spliterator.CONCURRENT | Spliterator.DISTINCT | Spliterator.SORTED | Spliterator.ORDERED);
        }

        @Override
        public Comparator<? super AdversarialSetChildBean> comparator() {
            return sorted().comparator();
        }

        @Override
        public java.util.SortedSet<AdversarialSetChildBean> subSet(final AdversarialSetChildBean from, final AdversarialSetChildBean to) {
            return sorted().subSet(from, to);
        }

        @Override
        public java.util.SortedSet<AdversarialSetChildBean> headSet(final AdversarialSetChildBean to) {
            return sorted().headSet(to);
        }

        @Override
        public java.util.SortedSet<AdversarialSetChildBean> tailSet(final AdversarialSetChildBean from) {
            return sorted().tailSet(from);
        }

        @Override
        public AdversarialSetChildBean first() {
            return sorted().first();
        }

        @Override
        public AdversarialSetChildBean last() {
            return sorted().last();
        }
    }

    @Test
    public void testCoordinatedConcurrentSetWithReadOnlyIteratorRemovesThroughTheSet() {
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(AdversarialSetHolder.class);
        final AdversarialSetHolder holder = new AdversarialSetHolder();

        // Unsorted, coordinated by the caller's lock and, separately, by a self-locking synchronizedSet wrapper.
        for (final boolean callerLock : new boolean[] { true, false }) {
            final ReadOnlyIteratorConcurrentSet set = new ReadOnlyIteratorConcurrentSet(new LinkedHashSet<>());
            final AdversarialSetChildBean child = new AdversarialSetChildBean(1, "child");
            set.storage.add(child);
            final Set<AdversarialSetChildBean> property = callerLock ? set : Collections.synchronizedSet(set);
            holder.setChildren(property);
            synchronized (callerLock ? set : new Object()) {
                assertTrue(info.setPropValue(holder, "children.count", 6, false));
            }
            assertEquals(6, child.getCount());
            assertEquals(1, set.storage.size());
            assertTrue(set.storage.contains(new AdversarialSetChildBean(6, "probe")), "The updated child must be rehashed");
        }

        // Sorted, coordinated by the caller's lock: the updated head is re-sorted.
        final ReadOnlyIteratorConcurrentSortedSet sortedSet = new ReadOnlyIteratorConcurrentSortedSet();
        final AdversarialSetChildBean first = new AdversarialSetChildBean(1, "first");
        final AdversarialSetChildBean second = new AdversarialSetChildBean(3, "second");
        sortedSet.storage.add(first);
        sortedSet.storage.add(second);
        holder.setChildren(sortedSet);
        synchronized (sortedSet) {
            assertTrue(info.setPropValue(holder, "children.count", 5, false));
        }
        assertEquals(5, first.getCount());
        assertSame(second, sortedSet.first());
        assertSame(first, sortedSet.last());

        // A set that still refuses the removal fails before the member is mutated in place.
        final ReadOnlyIteratorConcurrentSortedSet refusing = new ReadOnlyIteratorConcurrentSortedSet();
        final AdversarialSetChildBean head = new AdversarialSetChildBean(1, "head");
        final AdversarialSetChildBean tail = new AdversarialSetChildBean(3, "tail");
        refusing.storage.add(head);
        refusing.storage.add(tail);
        refusing.refuseRemoval = true;
        holder.setChildren(refusing);
        synchronized (refusing) {
            assertThrows(UnsupportedOperationException.class, () -> info.setPropValue(holder, "children.count", 5, false));
        }
        assertEquals(1, head.getCount());
        assertSame(head, refusing.first());
        assertSame(tail, refusing.last());
    }

    /** A non-concurrent insertion-ordered set whose iterator is read-only and which inherits Collection.removeIf. */
    private static final class ReadOnlyIteratorSet extends java.util.AbstractSet<AdversarialSetChildBean> {
        final Set<AdversarialSetChildBean> storage = new LinkedHashSet<>();

        @Override
        public int size() {
            return storage.size();
        }

        @Override
        public Iterator<AdversarialSetChildBean> iterator() {
            return Collections.unmodifiableSet(storage).iterator();
        }

        @Override
        public boolean contains(final Object value) {
            return storage.contains(value);
        }

        @Override
        public boolean add(final AdversarialSetChildBean value) {
            return storage.add(value);
        }

        @Override
        public boolean remove(final Object value) {
            return storage.remove(value);
        }
    }

    @Test
    public void testReadOnlyIteratorSetsAreReorderedThroughRemove() {
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(AdversarialSetHolder.class);
        final AdversarialSetHolder holder = new AdversarialSetHolder();

        // Insertion-ordered sets with two members: the updated head must return to the head, and no member is lost.
        final ReadOnlyIteratorConcurrentSet locked = new ReadOnlyIteratorConcurrentSet(new LinkedHashSet<>());
        final ReadOnlyIteratorConcurrentSet wrappedConcurrent = new ReadOnlyIteratorConcurrentSet(new LinkedHashSet<>());
        final ReadOnlyIteratorSet plain = new ReadOnlyIteratorSet();
        final List<Set<AdversarialSetChildBean>> storages = List.of(locked.storage, wrappedConcurrent.storage, plain.storage);
        final List<Set<AdversarialSetChildBean>> properties = List.of(locked, Collections.synchronizedSet(wrappedConcurrent), plain);
        for (int i = 0; i < properties.size(); i++) {
            final Set<AdversarialSetChildBean> storage = storages.get(i);
            final AdversarialSetChildBean first = new AdversarialSetChildBean(1, "first");
            final AdversarialSetChildBean second = new AdversarialSetChildBean(2, "second");
            storage.add(first);
            storage.add(second);
            holder.setChildren(properties.get(i));
            synchronized (properties.get(i) == locked ? locked : new Object()) {
                assertTrue(info.setPropValue(holder, "children.count", 6, false), "case " + i);
            }
            assertEquals(6, first.getCount());
            assertEquals(2, storage.size());
            final Iterator<AdversarialSetChildBean> order = storage.iterator();
            assertSame(first, order.next(), "case " + i + ": the updated member keeps the head");
            assertSame(second, order.next());
            assertTrue(storage.contains(new AdversarialSetChildBean(6, "probe")), "The updated member must be rehashed");
        }

        // A sorted set behind Collections.synchronizedSet is not a SortedSet, but its order depends only on its contents.
        final ReadOnlyIteratorConcurrentSortedSet sorted = new ReadOnlyIteratorConcurrentSortedSet();
        final AdversarialSetChildBean low = new AdversarialSetChildBean(1, "low");
        final AdversarialSetChildBean high = new AdversarialSetChildBean(3, "high");
        sorted.storage.add(low);
        sorted.storage.add(high);
        holder.setChildren(Collections.synchronizedSet(sorted));
        assertTrue(info.setPropValue(holder, "children.count", 5, false));
        assertEquals(5, low.getCount());
        assertSame(high, sorted.first());
        assertSame(low, sorted.last());

        // A leading null is replaced by a new member at the head, ahead of its sibling.
        final ReadOnlyIteratorSet withNull = new ReadOnlyIteratorSet();
        final AdversarialSetChildBean sibling = new AdversarialSetChildBean(3, "sibling");
        withNull.storage.add(null);
        withNull.storage.add(sibling);
        holder.setChildren(withNull);
        assertTrue(info.setPropValue(holder, "children.count", 5, false));
        assertEquals(2, withNull.storage.size());
        assertFalse(withNull.storage.contains(null));
        final Iterator<AdversarialSetChildBean> order = withNull.storage.iterator();
        assertEquals(5, order.next().getCount());
        assertSame(sibling, order.next());
    }

    /** A forwarding set whose storage does not depend on delegate(), so delegate() can misbehave. */
    private abstract static class StandaloneForwardingSet extends ForwardingSet<AdversarialSetChildBean> {
        final Set<AdversarialSetChildBean> storage = new LinkedHashSet<>();

        @Override
        public int size() {
            return storage.size();
        }

        @Override
        public boolean isEmpty() {
            return storage.isEmpty();
        }

        @Override
        public Iterator<AdversarialSetChildBean> iterator() {
            return storage.iterator();
        }

        @Override
        public Spliterator<AdversarialSetChildBean> spliterator() {
            return storage.spliterator();
        }

        @Override
        public boolean contains(final Object value) {
            return storage.contains(value);
        }

        @Override
        public boolean add(final AdversarialSetChildBean value) {
            return storage.add(value);
        }

        @Override
        public boolean remove(final Object value) {
            return storage.remove(value);
        }

        @Override
        public boolean addAll(final Collection<? extends AdversarialSetChildBean> values) {
            return storage.addAll(values);
        }

        @Override
        public String toString() {
            return storage.toString();
        }
    }

    private static final class SelfDelegatingSet extends StandaloneForwardingSet {
        @Override
        protected Set<AdversarialSetChildBean> delegate() {
            return this;
        }
    }

    private static final class NullDelegatingSet extends StandaloneForwardingSet {
        @Override
        protected Set<AdversarialSetChildBean> delegate() {
            return null;
        }
    }

    private static final class CyclicDelegatingSet extends StandaloneForwardingSet {
        CyclicDelegatingSet partner;

        @Override
        protected Set<AdversarialSetChildBean> delegate() {
            return partner;
        }
    }

    private static final class FailingDelegateSet extends StandaloneForwardingSet {
        static final IllegalStateException FAILURE = new IllegalStateException("delegate closed");

        @Override
        protected Set<AdversarialSetChildBean> delegate() {
            throw FAILURE;
        }
    }

    @Test
    public void testMisbehavingForwardingDelegatesDoNotHangOrHideFailures() {
        final ParserUtil.BeanInfo info = ParserUtil.getBeanInfo(AdversarialSetHolder.class);
        final CyclicDelegatingSet cycleStart = new CyclicDelegatingSet();
        final CyclicDelegatingSet cycleEnd = new CyclicDelegatingSet();
        cycleStart.partner = cycleEnd;
        cycleEnd.partner = cycleStart;
        for (final StandaloneForwardingSet set : List.of(new SelfDelegatingSet(), new NullDelegatingSet(), cycleStart)) {
            final AdversarialSetChildBean child = new AdversarialSetChildBean(1, "child");
            set.storage.add(child);
            final AdversarialSetHolder holder = new AdversarialSetHolder();
            holder.setChildren(set);
            // A self-referencing or cyclic delegate used to loop forever, and a null delegate failed with an NPE.
            assertTimeoutPreemptively(Duration.ofSeconds(20), () -> assertTrue(info.setPropValue(holder, "children.count", 2, false)));
            assertEquals(2, child.getCount());
            assertTrue(set.storage.contains(new AdversarialSetChildBean(2, "probe")), "The updated child must be rehashed");
        }

        final FailingDelegateSet failing = new FailingDelegateSet();
        final AdversarialSetChildBean child = new AdversarialSetChildBean(1, "child");
        failing.storage.add(child);
        final AdversarialSetHolder holder = new AdversarialSetHolder();
        holder.setChildren(failing);
        // The application's own failure is reported as thrown, not disguised as an unsupported set.
        assertSame(FailingDelegateSet.FAILURE, assertThrows(IllegalStateException.class, () -> info.setPropValue(holder, "children.count", 2, false)));
        assertEquals(1, child.getCount());
        assertFalse(failing.storage.isEmpty());
    }
}
