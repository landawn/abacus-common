/*
 * Copyright (C) 2026 HaiYang Li
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */

package com.landawn.abacus.util;

import java.io.IOException;
import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.xml.namespace.QName;
import javax.xml.parsers.SAXParser;
import javax.xml.transform.sax.SAXSource;

import org.xml.sax.Attributes;
import org.xml.sax.ContentHandler;
import org.xml.sax.ErrorHandler;
import org.xml.sax.Locator;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

import com.landawn.abacus.annotation.Internal;

import jakarta.xml.bind.JAXBContext;
import jakarta.xml.bind.JAXBException;
import jakarta.xml.bind.Marshaller;
import jakarta.xml.bind.UnmarshalException;
import jakarta.xml.bind.Unmarshaller;
import jakarta.xml.bind.UnmarshallerHandler;
import jakarta.xml.bind.annotation.XmlElementDecl;
import jakarta.xml.bind.annotation.XmlRegistry;
import jakarta.xml.bind.annotation.XmlRootElement;
import jakarta.xml.bind.annotation.XmlSchema;
import jakarta.xml.bind.annotation.XmlSeeAlso;

/**
 * JAXB element bindings shared by the parser's marshalling and unmarshalling paths.
 *
 * <p><b>Internal API.</b> This class is public only so that {@code com.landawn.abacus.parser.JaxbParser} can use the
 * package-private JAXB context caches of {@link XmlUtil}. It is not part of the supported API and can change or be
 * removed without notice.</p>
 *
 * <p>Context, marshaller and unmarshaller creation failures are reported exactly as {@link XmlUtil#createMarshaller(Class)}
 * and {@link XmlUtil#createUnmarshaller(Class)} report them, whether or not a registry is bound.</p>
 */
@Internal
public final class JaxbBinding {
    private static final ClassValue<JaxbBinding> BINDINGS = new ClassValue<>() {
        @Override
        protected JaxbBinding computeValue(final Class<?> type) {
            return new JaxbBinding(type);
        }
    };

    private final Class<?> type;
    private final List<Class<?>[]> alternatives = new ArrayList<>(3);
    // Names are provider/context-specific. The cached QNames do not retain the context or its class loader.
    // Keyed by context IDENTITY through weak keys, not by equals/hashCode as a WeakHashMap would be: a provider or
    // decorator may define equals so that two distinct contexts compare equal although they bind different roots,
    // and one context's root names must never decide which documents another context accepts.
    // Guarded by itself (together with staleContexts); the common path reads lastRoots without locking.
    private final Map<ContextKey, Roots> contextRoots = new HashMap<>();
    // Receives the keys of collected contexts; drained under the contextRoots lock before each lookup.
    private final ReferenceQueue<JAXBContext> staleContexts = new ReferenceQueue<>();
    // Lock-free fast path for repeated documents bound by the same context. The weak reference keeps the
    // context (and its loaders) collectable.
    private volatile CachedRoots lastRoots;

    private final XmlUtil.LoaderJaxbCache<Boolean> contexts = new XmlUtil.LoaderJaxbCache<>();

    /**
     * Root element names of one bound context.
     *
     * @param registered every root name the context declares
     * @param compatible the root names whose declared type can produce the target type
     * @param complete {@code true} if read from the provider's full model, {@code false} if approximated by an
     *        annotation scan that cannot see roots reached only through bean properties
     */
    private record Roots(Set<QName> registered, Set<QName> compatible, boolean complete) {
        Roots(final boolean complete) {
            this(new HashSet<>(), new HashSet<>(), complete);
        }
    }

    private record CachedRoots(WeakReference<JAXBContext> context, Roots roots) {
    }

    /**
     * Weak map key that compares contexts by identity. The identity hash is captured up front so that a key whose
     * context has been collected keeps its bucket and can still be removed (it then only equals itself).
     */
    private static final class ContextKey extends WeakReference<JAXBContext> {
        private final int identityHashCode;

        ContextKey(final JAXBContext context, final ReferenceQueue<JAXBContext> queue) {
            super(context, queue);
            identityHashCode = System.identityHashCode(context);
        }

        @Override
        public int hashCode() {
            return identityHashCode;
        }

        @Override
        public boolean equals(final Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof ContextKey)) {
                return false;
            }
            final JAXBContext context = get();
            return context != null && context == ((ContextKey) obj).get();
        }
    }

    // A JAXBElement can declare a base type or interface in another package. Keep both models bound when
    // bindable, fall back to the concrete runtime binding if the declared type is an interface or otherwise
    // unbindable by JAXB, and allow a short-lived runtime subtype (and its loader) to unload independently.
    private final ClassValue<ContextPlan> subtypeContexts = new ClassValue<>() {
        @Override
        protected ContextPlan computeValue(final Class<?> subtype) {
            final JaxbBinding runtime = of(subtype);
            final List<Class<?>[]> plans = new ArrayList<>();
            final Set<List<Class<?>>> seen = new HashSet<>();
            final List<Class<?>[]> declaredPlans = bindingAlternatives();
            final List<Class<?>[]> runtimePlans = runtime.bindingAlternatives();
            for (final Class<?>[] declared : declaredPlans) {
                for (final Class<?>[] actual : runtimePlans) {
                    final Set<Class<?>> both = new LinkedHashSet<>();
                    for (final Class<?> cls : declared) {
                        if (!cls.isInterface()) {
                            both.add(cls);
                        }
                    }
                    both.addAll(Arrays.asList(actual));
                    addPlan(plans, seen, both);
                }
            }
            for (final Class<?>[] actual : runtimePlans) {
                addPlan(plans, seen, new LinkedHashSet<>(Arrays.asList(actual)));
            }
            return new ContextPlan(plans, new XmlUtil.LoaderJaxbCache<>());
        }
    };

    private static void addPlan(final List<Class<?>[]> plans, final Set<List<Class<?>>> seen, final Set<Class<?>> classes) {
        if (!classes.isEmpty()) {
            final List<Class<?>> key = List.copyOf(classes);
            if (seen.add(key)) {
                plans.add(key.toArray(Class<?>[]::new));
            }
        }
    }

    private record ContextPlan(List<Class<?>[]> alternatives, XmlUtil.LoaderJaxbCache<Boolean> contexts) {
        JAXBContext get() throws JAXBException {
            return contexts.slot(Thread.currentThread().getContextClassLoader(), Boolean.TRUE).get(alternatives);
        }
    }

    /**
     * Converts a context, marshaller or unmarshaller creation failure the same way {@link XmlUtil} does for a model
     * without registries, so callers see one exception type for both.
     *
     * @param e the creation failure
     * @return the exception to throw
     */
    private static RuntimeException creationFailure(final JAXBException e) {
        return ExceptionUtil.toRuntimeException(e, true);
    }

    private List<Class<?>[]> bindingAlternatives() {
        return alternatives.isEmpty() ? List.<Class<?>[]> of(new Class<?>[] { type }) : alternatives;
    }

    private JaxbBinding(final Class<?> type) {
        this.type = type;
        // Registry discovery is optional: it only widens the context beyond the model class. Reading @XmlSeeAlso
        // fails with a TypeNotPresentException (or an ArrayStoreException / NoClassDefFoundError, depending on the
        // JDK) when it names a class that is absent at run time. Such a model or registry is treated as if it
        // declared no registry, so the model is bound the way it would be without one, and any failure to bind it
        // is reported by the JAXB provider when the context is created, never by this discovery.
        final Set<Class<?>> explicit = new LinkedHashSet<>();
        for (final Class<?> other : seeAlso(type)) {
            try {
                if (other != type && other.isAnnotationPresent(XmlRegistry.class)) {
                    explicit.add(other);
                }
            } catch (final TypeNotPresentException | ArrayStoreException | LinkageError ignored) {
                // Not a usable registry.
            }
        }

        final Set<Class<?>> bound = new LinkedHashSet<>();
        bound.add(type);
        for (final Class<?> registry : explicit) {
            // Collect into a copy: a registry whose references cannot be read contributes nothing at all.
            final Set<Class<?>> withRegistry = new LinkedHashSet<>(bound);
            try {
                addRegistryTypes(registry, withRegistry);
                bound.addAll(withRegistry);
            } catch (final TypeNotPresentException | ArrayStoreException | LinkageError ignored) {
                // Optional registry skipped; see above.
            }
        }
        final String pkg = type.getPackageName();
        final ClassLoader modelLoader = type.getClassLoader();
        if (modelLoader != null && modelLoader != ClassLoader.getPlatformClassLoader() && !pkg.isEmpty() && !pkg.startsWith("jakarta.") && !type.isArray()) {
            try {
                final Class<?> factory = Class.forName(pkg + ".ObjectFactory", false, modelLoader);
                if (factory.isAnnotationPresent(XmlRegistry.class) && !bound.contains(factory)) {
                    final Set<Class<?>> withFactory = new LinkedHashSet<>(bound);
                    addRegistryTypes(factory, withFactory);
                    alternatives.add(withFactory.toArray(Class<?>[]::new));
                }
            } catch (final ClassNotFoundException | LinkageError | TypeNotPresentException | ArrayStoreException ignored) {
                // Companion discovery, including a miss, is cached with the model class. A factory whose annotations
                // refer to a class that is absent at run time counts as a miss, like a factory that does not exist.
            }
        }
        // True only if at least one explicit registry was read completely.
        if (bound.size() > 1) {
            alternatives.add(bound.toArray(Class<?>[]::new));
        }
        if (!alternatives.isEmpty()) {
            alternatives.add(new Class<?>[] { type });
        }
    }

    /**
     * Returns the cached discovery result for a model.
     * @param type the JAXB model class
     * @return the element binding for this model class
     */
    public static JaxbBinding of(final Class<?> type) {
        return BINDINGS.get(type);
    }

    /**
     * Returns the classes named by the {@code @XmlSeeAlso} of an optional discovery source.
     *
     * @param cls the class to inspect
     * @return the referenced classes; empty if there is no such annotation or if it cannot be read because it names a
     *         class that is absent at run time
     */
    private static Class<?>[] seeAlso(final Class<?> cls) {
        try {
            final XmlSeeAlso also = cls.getAnnotation(XmlSeeAlso.class);
            return also == null ? new Class<?>[0] : also.value();
        } catch (final TypeNotPresentException | ArrayStoreException | LinkageError e) {
            return new Class<?>[0];
        }
    }

    // Lets a failure to read a registry's annotations propagate (TypeNotPresentException, ArrayStoreException or a
    // LinkageError when one names a class that is absent at run time): the caller then discards the whole registry.
    private static void addRegistryTypes(final Class<?> registry, final Set<Class<?>> bound) {
        if (!bound.add(registry)) {
            return;
        }
        // Providers can skip @XmlSeeAlso on a registry. Keep these references with the registry's
        // own binding alternative so a discarded factory cannot contribute classes to a fallback.
        for (Class<?> cls = registry; cls != null; cls = cls.getSuperclass()) {
            final XmlSeeAlso also = cls.getAnnotation(XmlSeeAlso.class);
            if (also != null) {
                for (final Class<?> related : also.value()) {
                    if (related.isAnnotationPresent(XmlRegistry.class)) {
                        addRegistryTypes(related, bound);
                    } else {
                        bound.add(related);
                    }
                }
            }
        }
    }

    private void collectAnnotatedRoots(final Class<?> model, final Roots roots, final Set<Class<?>> seen, final Map<QName, Class<?>> elementDecls) {
        if (!seen.add(model)) {
            return;
        }
        if (model.isAnnotationPresent(XmlRegistry.class)) {
            for (Class<?> cls = model; cls != null && cls != Object.class; cls = cls.getSuperclass()) {
                for (final Method method : cls.getDeclaredMethods()) {
                    if (method.isSynthetic() || method.isBridge()) {
                        continue;
                    }
                    final XmlElementDecl decl = method.getAnnotation(XmlElementDecl.class);
                    if (decl != null && decl.scope() == XmlElementDecl.GLOBAL.class && method.getParameterCount() == 1) {
                        // Collect global @XmlElementDecl mappings in subclass-to-superclass order and apply them
                        // after @XmlRootElement scanning so they override same-QName bean roots just as in readProviderRoots.
                        elementDecls.putIfAbsent(new QName(namespace(decl.namespace(), cls), decl.name()), method.getParameterTypes()[0]);
                    } else if (decl == null && method.getName().startsWith("create") && !method.getReturnType().isPrimitive()) {
                        collectAnnotatedRoots(method.getReturnType(), roots, seen, elementDecls);
                    }
                }
            }
        } else {
            final XmlRootElement root = model.getAnnotation(XmlRootElement.class);
            if (root != null) {
                final String namespace = namespace(root.namespace(), model);
                if (!"##default".equals(root.name())) {
                    recordRoot(roots, new QName(namespace, root.name()), model);
                } else {
                    recordDefaultRoot(roots, namespace, model);
                }
            }
        }
        // This scan is an approximation already (see Roots.complete): unreadable references are simply not followed.
        for (final Class<?> related : seeAlso(model)) {
            collectAnnotatedRoots(related, roots, seen, elementDecls);
        }
    }

    private Roots rootsFor(final JAXBContext context, final Class<?>[] bound) {
        final CachedRoots last = lastRoots;
        if (last != null && last.context().get() == context) {
            return last.roots();
        }
        Roots roots;
        synchronized (contextRoots) {
            Reference<? extends JAXBContext> stale;
            while ((stale = staleContexts.poll()) != null) {
                contextRoots.remove(stale);
            }
            roots = contextRoots.get(new ContextKey(context, null));
            if (roots == null) {
                roots = readProviderRoots(context);
                if (roots == null) {
                    roots = new Roots(false);
                    final Set<Class<?>> seen = new HashSet<>();
                    final Map<QName, Class<?>> elementDecls = new HashMap<>();
                    for (final Class<?> cls : bound) {
                        collectAnnotatedRoots(cls, roots, seen, elementDecls);
                    }
                    // Global element declarations take precedence over a bean root with the same QName.
                    for (final Map.Entry<QName, Class<?>> entry : elementDecls.entrySet()) {
                        final QName name = entry.getKey();
                        roots.compatible().remove(name);
                        recordRoot(roots, name, entry.getValue());
                    }
                }
                contextRoots.put(new ContextKey(context, staleContexts), roots);
            }
        }
        lastRoots = new CachedRoots(new WeakReference<>(context), roots);
        return roots;
    }

    // The RI publishes its complete bound model, including classes reached through bean properties.
    // Use its public metadata without a compile-time dependency or constructing application objects.
    // Returns null when the provider is not the RI or its metadata cannot be read: the caller then falls back to
    // the annotation scan instead of failing every document bound by this context.
    private Roots readProviderRoots(final JAXBContext context) {
        final String riPackage = "org.glassfish.jaxb.runtime.";
        try {
            JAXBContext actual = context;
            Class<?> api = namedSuperclass(actual, riPackage + "api.JAXBRIContext");
            if (api == null) {
                // A factory can decorate its context and return the RI's ordinary unmarshaller.
                final Unmarshaller unmarshaller = context.createUnmarshaller();
                final Class<?> implementation = namedSuperclass(unmarshaller, riPackage + "v2.runtime.unmarshaller.UnmarshallerImpl");
                if (implementation == null) {
                    return null;
                }
                final Method getState = implementation.getMethod("getContext");
                actual = (JAXBContext) getState.getReturnType().getMethod("getJAXBContext").invoke(getState.invoke(unmarshaller));
                api = namedSuperclass(actual, riPackage + "api.JAXBRIContext");
                if (api == null) {
                    return null;
                }
            }
            final Roots roots = new Roots(true);
            final Method getModel = api.getMethod("getRuntimeTypeInfoSet");
            final Object model = getModel.invoke(actual);
            final Class<?> modelApi = getModel.getReturnType();
            final Method getName = api.getMethod("getElementName", Class.class);
            for (final String group : List.of("beans", "enums")) {
                final Map<?, ?> classes = (Map<?, ?>) modelApi.getMethod(group).invoke(model);
                for (final Object cls : classes.keySet()) {
                    final QName name = (QName) getName.invoke(actual, cls);
                    if (name != null) {
                        recordRoot(roots, name, (Class<?>) cls);
                    }
                }
            }
            // Global element declarations take precedence over a bean root with the same QName.
            final Map<?, ?> elements = (Map<?, ?>) modelApi.getMethod("getElementMappings", Class.class).invoke(model, (Object) null);
            if (elements != null && !elements.isEmpty()) {
                final Class<?> elementApi = modelApi.getMethod("getElementInfo", Class.class, QName.class).getReturnType();
                final Method contentType = elementApi.getMethod("getContentInMemoryType");
                for (final Map.Entry<?, ?> entry : elements.entrySet()) {
                    final QName name = (QName) entry.getKey();
                    final java.lang.reflect.Type declared = (java.lang.reflect.Type) contentType.invoke(entry.getValue());
                    roots.compatible().remove(name);
                    roots.registered().add(name);
                    if (declared instanceof Class<?> cls) {
                        recordRoot(roots, name, cls);
                    } else if (declared instanceof java.lang.reflect.ParameterizedType parameterized && parameterized.getRawType() instanceof Class<?> cls) {
                        recordRoot(roots, name, cls);
                    } else {
                        // A generic array, wildcard or type variable cannot be checked here. Do not veto the root:
                        // the unmarshalled value is still type-checked by the caller.
                        roots.compatible().add(name);
                    }
                }
            }
            return roots;
        } catch (final ReflectiveOperationException | JAXBException | RuntimeException e) {
            // Includes an InvocationTargetException from the provider and a ClassCastException from a changed model API.
            return null;
        }
    }

    private static Class<?> namedSuperclass(final Object obj, final String name) {
        for (Class<?> cls = obj.getClass(); cls != null; cls = cls.getSuperclass()) {
            if (name.equals(cls.getName())) {
                return cls;
            }
        }
        return null;
    }

    private static String decapitalize(final String name) {
        if (name.isEmpty() || (name.length() > 1 && Character.isUpperCase(name.charAt(0)) && Character.isUpperCase(name.charAt(1)))) {
            return name;
        }
        final char[] chars = name.toCharArray();
        chars[0] = Character.toLowerCase(chars[0]);
        return new String(chars);
    }

    /**
     * Lower-cases the leading word of a class name the way the JAXB RI derives a default element name: a leading
     * acronym becomes lower case, except for the capital that starts the following word ({@code XMLDocument} becomes
     * {@code xmlDocument}, {@code URL} becomes {@code url}, {@code Item2B} becomes {@code item2B}).
     *
     * @param name a simple class name
     * @return the RI-style default element name
     */
    private static String lowerLeadingWord(final String name) {
        int upper = 0;
        while (upper < name.length() && Character.isUpperCase(name.charAt(upper))) {
            upper++;
        }
        if (upper == 0) {
            return name;
        }
        // In "XMLDocument" the last capital of the run ("D") starts the next word.
        final int end = upper > 1 && upper < name.length() && Character.isLowerCase(name.charAt(upper)) ? upper - 1 : upper;
        return name.substring(0, end).toLowerCase(java.util.Locale.ROOT) + name.substring(end);
    }

    /**
     * Records a root whose name defaults to its class name. Providers differ for a leading acronym: the RI names
     * {@code XMLDocument} {@code xmlDocument}, while the JavaBeans rule keeps {@code XMLDocument}. When the rules agree the
     * name is certain. Otherwise both candidates may select the expanded context for a compatible class, but neither may
     * veto another class's root of the same name (the unmarshalled value is still type-checked by the caller).
     */
    private void recordDefaultRoot(final Roots roots, final String namespace, final Class<?> model) {
        final String simpleName = model.getSimpleName();
        final String beansName = decapitalize(simpleName);
        final String jaxbName = lowerLeadingWord(simpleName);
        if (beansName.equals(jaxbName)) {
            recordRoot(roots, new QName(namespace, jaxbName), model);
        } else if (isCompatible(model)) {
            recordRoot(roots, new QName(namespace, jaxbName), model);
            recordRoot(roots, new QName(namespace, beansName), model);
        }
    }

    private boolean isCompatible(final Class<?> declared) {
        return ClassUtil.wrap(type).isAssignableFrom(ClassUtil.wrap(declared)) || declared.isAssignableFrom(type);
    }

    private void recordRoot(final Roots roots, final QName name, final Class<?> declared) {
        roots.registered().add(name);
        if (isCompatible(declared)) {
            roots.compatible().add(name);
        }
    }

    private static String namespace(final String namespace, final Class<?> owner) {
        if (!"##default".equals(namespace)) {
            return namespace;
        }
        final Package pkg = owner.getPackage();
        final XmlSchema schema = pkg == null ? null : pkg.getAnnotation(XmlSchema.class);
        return schema == null ? "" : schema.namespace();
    }

    private JAXBContext registryContext() throws JAXBException {
        return contexts.slot(Thread.currentThread().getContextClassLoader(), Boolean.TRUE).get(alternatives);
    }

    /**
     * Creates a marshaller for this model.
     *
     * @return a new marshaller using this model's provider and available element declarations
     * @throws RuntimeException if the context or marshaller cannot be created, converted as {@link XmlUtil#createMarshaller(Class)} does
     */
    public Marshaller createMarshaller() throws RuntimeException {
        if (alternatives.isEmpty()) {
            return XmlUtil.createMarshaller(type);
        }
        try {
            return registryContext().createMarshaller();
        } catch (final JAXBException e) {
            throw creationFailure(e);
        }
    }

    /**
     * Creates a marshaller for an element declared as this model whose value has another runtime class.
     *
     * @param valueType the runtime class of the element value, or the declared class for a nil element
     * @return a new marshaller that knows both the declared and runtime element types
     * @throws RuntimeException if the context or marshaller cannot be created, converted as {@link XmlUtil#createMarshaller(Class)} does
     */
    public Marshaller createMarshaller(final Class<?> valueType) throws RuntimeException {
        if (type == valueType) {
            return createMarshaller();
        }
        try {
            return subtypeContexts.get(valueType).get().createMarshaller();
        } catch (final JAXBException e) {
            throw creationFailure(e);
        }
    }

    /**
     * Reads one document through the supplied XML reader, or a configured parser if the source omits it. Only compatible declared roots
     * can select an expanded JAXB context. When the provider's full model is available, other roots retain the ordinary target class
     * binding. Otherwise a root that the annotation scan cannot see (for example one reached only through a bean property) is read
     * with the expanded context, as a registry-aware context did for every root before roots were selected.
     * The reader's original content and error handlers are restored when the operation finishes.
     *
     * <p>Parser and handler failures are reported as the JAXB runtime reports them for a model without registries: an
     * {@link UnmarshalException} that wraps the {@link SAXException} or {@link IOException}.</p>
     *
     * @param source the input, optionally with a configured, namespace-aware XML reader
     * @return the JAXB result, including its element wrapper when present
     * @throws JAXBException if JAXB cannot bind the document, the reader rejects the document or its root, or reading fails
     * @throws RuntimeException if the context or unmarshaller cannot be created, converted as {@link XmlUtil#createUnmarshaller(Class)} does
     */
    public Object unmarshal(final SAXSource source) throws JAXBException, RuntimeException {
        // Select the context before passing the first element to JAXB. A post-unmarshal type check alone
        // lets constructors and callbacks run on unrelated roots introduced by a package ObjectFactory.
        final XMLReader reader = source.getXMLReader();
        if (reader == null) {
            final SAXParser parser = XmlUtil.createSAXParser();
            try {
                return unmarshal(new SAXSource(parser.getXMLReader(), source.getInputSource()));
            } catch (final SAXException e) {
                throw toUnmarshalException(e);
            } finally {
                XmlUtil.recycleSAXParser(parser);
            }
        }
        final ContentHandler previousContentHandler = reader.getContentHandler();
        final ErrorHandler previousErrorHandler = reader.getErrorHandler();
        try {
            if (alternatives.isEmpty()) {
                // Even the ordinary unmarshaller replaces handlers on a caller-supplied reader.
                return XmlUtil.createUnmarshaller(type).unmarshal(source);
            }
            final XmlUtil.JaxbContextSlot slot = contexts.slot(Thread.currentThread().getContextClassLoader(), Boolean.TRUE);
            final JAXBContext context;
            try {
                context = slot.get(alternatives);
            } catch (final JAXBException e) {
                throw creationFailure(e);
            }
            final Class<?>[] bound = alternatives.get(slot.bindingIndex());
            final RootHandler root = new RootHandler(reader, context, bound);
            reader.setContentHandler(root);
            reader.setErrorHandler(root);
            reader.parse(source.getInputSource());
            if (root.handler == null) {
                throw new SAXException("No root element found for " + type.getName());
            }
            return root.handler.getResult();
        } catch (final SAXException e) {
            throw toUnmarshalException(e);
        } catch (final IOException e) {
            throw new UnmarshalException(e);
        } finally {
            reader.setContentHandler(previousContentHandler);
            reader.setErrorHandler(previousErrorHandler);
        }
    }

    /**
     * Mirrors the JAXB runtime's conversion of a SAX failure, so the registry path and the plain path produce the same
     * cause chain.
     *
     * @param e the SAX failure
     * @return the exception to throw
     * @throws RuntimeException if {@code e} only carries a runtime failure from a handler, rethrown unchanged
     */
    private static UnmarshalException toUnmarshalException(final SAXException e) {
        final Exception nested = e.getException();
        if (nested instanceof UnmarshalException unmarshalException) {
            return unmarshalException;
        }
        if (nested instanceof RuntimeException runtimeException) {
            throw runtimeException;
        }
        return new UnmarshalException(nested != null ? nested : e);
    }

    private final class RootHandler extends DefaultHandler {
        private final XMLReader reader;
        private final JAXBContext context;
        private final Class<?>[] bound;
        private final List<String> prefixes = new ArrayList<>();
        private Locator locator;
        private UnmarshallerHandler handler;

        RootHandler(final XMLReader reader, final JAXBContext context, final Class<?>[] bound) {
            this.reader = reader;
            this.context = context;
            this.bound = bound;
        }

        @Override
        public void setDocumentLocator(final Locator value) {
            locator = value;
        }

        @Override
        public void startPrefixMapping(final String prefix, final String uri) {
            prefixes.add(prefix);
            prefixes.add(uri);
        }

        @Override
        public void error(final SAXParseException e) throws SAXException {
            throw e;
        }

        @Override
        public void startElement(final String uri, final String local, final String name, final Attributes attributes) throws SAXException {
            final QName root = new QName(uri, local);
            final boolean useContext;
            if (bound.length == 1 && bound[0] == type) {
                // The optional factory failed to bind. Only the winning context defines legal roots.
                useContext = true;
            } else {
                final Roots roots = rootsFor(context, bound);
                if (roots.compatible().contains(root)) {
                    useContext = true;
                } else if (roots.registered().contains(root)) {
                    throw new SAXException("Incompatible JAXB root " + root + " for " + type.getName());
                } else {
                    // The provider's full model proves that the expanded context cannot bind this root either.
                    // An annotation scan cannot see roots reached only through bean properties.
                    useContext = !roots.complete();
                }
            }
            // Create only the unmarshaller that is used.
            final Unmarshaller unmarshaller;
            if (useContext) {
                try {
                    unmarshaller = context.createUnmarshaller();
                } catch (final JAXBException e) {
                    throw creationFailure(e);
                }
            } else {
                unmarshaller = XmlUtil.createUnmarshaller(type);
            }
            handler = unmarshaller.getUnmarshallerHandler();
            reader.setContentHandler(handler);
            if (locator != null) {
                handler.setDocumentLocator(locator);
            }
            handler.startDocument();
            for (int i = 0; i < prefixes.size(); i += 2) {
                handler.startPrefixMapping(prefixes.get(i), prefixes.get(i + 1));
            }
            handler.startElement(uri, local, name, attributes);
        }
    }
}
