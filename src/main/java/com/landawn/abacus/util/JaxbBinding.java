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
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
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
import jakarta.xml.bind.JAXBElement;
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
    private final Registry registry;
    private static final Class<?>[] NO_TYPES = new Class<?>[0];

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

    // Ordinary models use XmlUtil's class cache directly. Only registry-aware models need
    // a second context cache and per-provider root names. Context identity matters even when
    // two provider contexts compare equal because they can bind different sets of roots.
    private static final class Registry {
        final ContextPlan plan;
        final Map<XmlUtil.IdentityWeakReference<JAXBContext>, Roots> roots = HashMap.newHashMap(1);
        final ReferenceQueue<JAXBContext> staleContexts = new ReferenceQueue<>();
        volatile CachedRoots lastRoots;

        Registry(final List<Class<?>[]> alternatives) {
            plan = new ContextPlan(alternatives);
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
            return new ContextPlan(plans);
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
        ContextPlan(final List<Class<?>[]> alternatives) {
            this(alternatives, new XmlUtil.LoaderJaxbCache<>());
        }

        XmlUtil.JaxbContextSlot slot() {
            return contexts.slot(Thread.currentThread().getContextClassLoader(), Boolean.TRUE);
        }

        JAXBContext get() throws JAXBException {
            return slot().get(alternatives);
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
        return registry == null ? List.<Class<?>[]> of(new Class<?>[] { type }) : registry.plan.alternatives();
    }

    private JaxbBinding(final Class<?> type) {
        this.type = type;
        // Registry discovery is optional: it only widens the context beyond the model class. Reading @XmlSeeAlso
        // fails with a TypeNotPresentException (or an ArrayStoreException / NoClassDefFoundError, depending on the
        // JDK) when it names a class that is absent at run time. Such a model or registry is treated as if it
        // declared no registry, so the model is bound the way it would be without one, and any failure to bind it
        // is reported by the JAXB provider when the context is created, never by this discovery.
        Set<Class<?>> bound = new LinkedHashSet<>(4);
        bound.add(type);
        for (final Class<?> other : seeAlso(type)) {
            try {
                if (!bound.contains(other) && other.isAnnotationPresent(XmlRegistry.class)) {
                    // Publish the expanded set only after the entire optional registry has been read.
                    final Set<Class<?>> withRegistry = new LinkedHashSet<>(bound);
                    addRegistryTypes(other, withRegistry);
                    bound = withRegistry;
                }
            } catch (final TypeNotPresentException | ArrayStoreException | LinkageError ignored) {
                // Optional registry skipped.
            }
        }
        final List<Class<?>[]> alternatives = new ArrayList<>(3);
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
            registry = new Registry(alternatives);
        } else {
            registry = null;
        }
    }

    /**
     * Returns the cached discovery result for a model.
     * @param type the JAXB model class
     * @return the element binding for this model class
     * @throws NullPointerException if {@code type} is null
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
            return also == null ? NO_TYPES : also.value();
        } catch (final TypeNotPresentException | ArrayStoreException | LinkageError e) {
            return NO_TYPES;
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
        final CachedRoots last = registry.lastRoots;
        if (last != null && last.context().refersTo(context)) {
            return last.roots();
        }
        Roots roots;
        synchronized (registry) {
            Reference<? extends JAXBContext> stale;
            while ((stale = registry.staleContexts.poll()) != null) {
                registry.roots.remove(stale);
            }
            final var key = new XmlUtil.IdentityWeakReference<>(context, registry.staleContexts);
            roots = registry.roots.get(key);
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
                registry.roots.put(key, roots);
            }
            registry.lastRoots = new CachedRoots(key, roots);
        }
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
        return ClassUtil.wrapPrimitive(type).isAssignableFrom(ClassUtil.wrapPrimitive(declared)) || declared.isAssignableFrom(type);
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

    /**
     * Creates the marshaller for a non-null value. Context and marshaller creation failures surface as the
     * {@link RuntimeException} that {@link XmlUtil#createMarshaller(Class)} throws, with or without a bound registry.
     *
     * @param obj the value to marshal
     * @return a marshaller bound to the value's model, its registries and, for a {@link JAXBElement}, its declared type
     * @throws NullPointerException if {@code obj} is null
     * @throws RuntimeException if the JAXB context or marshaller cannot be created
     */
    public static Marshaller createMarshallerFor(final Object obj) throws RuntimeException {
        if (obj instanceof JAXBElement<?> element) {
            final Class<?> declared = element.getDeclaredType();
            final Object value = element.getValue();
            return of(declared).createMarshaller(value == null ? declared : value.getClass());
        }
        return of(obj.getClass()).createMarshaller();
    }

    /**
     * Creates a marshaller for this model.
     *
     * @return a new marshaller using this model's provider and available element declarations
     * @throws RuntimeException if the context or marshaller cannot be created, converted as {@link XmlUtil#createMarshaller(Class)} does
     */
    public Marshaller createMarshaller() throws RuntimeException {
        if (registry == null) {
            return XmlUtil.createMarshaller(type);
        }
        try {
            return registry.plan.get().createMarshaller();
        } catch (final JAXBException e) {
            throw creationFailure(e);
        }
    }

    /**
     * Creates a marshaller for an element declared as this model whose value has another runtime class.
     *
     * @param valueType the runtime class of the element value, or the declared class for a nil element
     * @return a new marshaller for both models where supported, falling back to the runtime model
     * @throws NullPointerException if {@code valueType} is null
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
     * Both restorations are attempted. Failures are suppressed on a parse failure, or on the first
     * restoration failure if parsing succeeded.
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
        if (reader != null) {
            // A SAXSource subclass may supply a different reader on the next lookup. JAXB must
            // use the same reader whose handlers we save and restore.
            final SAXSource stable = source.getClass() == SAXSource.class ? source : new SAXSource(reader, source.getInputSource());
            return unmarshalAndRestore(stable, reader);
        }

        final SAXParser parser = XmlUtil.createSAXParser();
        try {
            final XMLReader configured = parser.getXMLReader();
            if (configured == null) {
                throw new UnmarshalException("The SAX parser supplied no XMLReader");
            }
            return unmarshalAndRestore(new SAXSource(configured, source.getInputSource()), configured);
        } catch (final SAXException e) {
            throw toUnmarshalException(e);
        } finally {
            XmlUtil.recycleSAXParser(parser);
        }
    }

    private Object unmarshalAndRestore(final SAXSource source, final XMLReader reader) throws JAXBException {
        final ContentHandler previousContentHandler = reader.getContentHandler();
        final ErrorHandler previousErrorHandler = reader.getErrorHandler();
        Throwable failure = null;

        try {
            return unmarshal(source, reader);
        } catch (final Throwable e) {
            // Other JVM languages can propagate undeclared checked failures from SAX callbacks.
            failure = e;
            throw e;
        } finally {
            restoreHandlers(reader, previousContentHandler, previousErrorHandler, failure);
        }
    }

    private Object unmarshal(final SAXSource source, final XMLReader reader) throws JAXBException {
        try {
            if (registry == null) {
                // Even the ordinary unmarshaller replaces handlers on a caller-supplied reader.
                return XmlUtil.createUnmarshaller(type).unmarshal(source);
            }
            final XmlUtil.JaxbContextSlot slot = registry.plan.slot();
            final JAXBContext context;
            try {
                context = slot.get(registry.plan.alternatives());
            } catch (final JAXBException e) {
                throw creationFailure(e);
            }
            final Class<?>[] bound = registry.plan.alternatives().get(slot.bindingIndex());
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
        }
    }

    private static void restoreHandlers(final XMLReader reader, final ContentHandler content, final ErrorHandler error, Throwable failure) {
        // Both setters belong to the caller's reader. A failing first setter must not leave the
        // parser's other handler installed, nor hide the exception that stopped the parse.
        try {
            reader.setContentHandler(content);
        } catch (final Throwable e) {
            if (failure == null) {
                failure = e;
                throw e;
            }

            ExceptionUtil.transferSuppressed(failure, List.of(e));
        } finally {
            try {
                reader.setErrorHandler(error);
            } catch (final Throwable e) {
                if (failure == null) {
                    throw e;
                }

                ExceptionUtil.transferSuppressed(failure, List.of(e));
            }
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

    // Keep XmlUtil's StAX reader and lifecycle while using the same root selection as
    // the SAX parser. Binding all of ObjectFactory unconditionally could instantiate a
    // different model before the caller gets a chance to check the requested type.
    Object unmarshalValue(final XMLStreamReader source) throws JAXBException {
        final Object result;
        if (registry == null) {
            result = XmlUtil.createUnmarshaller(type).unmarshal(source);
        } else {
            final XmlUtil.JaxbContextSlot slot = registry.plan.slot();
            final JAXBContext context = slot.get(registry.plan.alternatives());
            final Class<?>[] bound = registry.plan.alternatives().get(slot.bindingIndex());
            try {
                if (source.getEventType() == XMLStreamConstants.START_DOCUMENT) {
                    source.nextTag();
                }
                result = rootUnmarshaller(source.getName(), context, bound).unmarshal(source);
            } catch (final XMLStreamException e) {
                throw new UnmarshalException(e);
            } catch (final SAXException e) {
                // XmlUtil reports a mismatched root as a type error, including for nil elements.
                final ClassCastException mismatch = new ClassCastException(e.getMessage());
                mismatch.initCause(e);
                throw mismatch;
            }
        }
        return result instanceof JAXBElement<?> element && !JAXBElement.class.isAssignableFrom(type) ? element.getValue() : result;
    }

    private Unmarshaller rootUnmarshaller(final QName root, final JAXBContext context, final Class<?>[] bound) throws SAXException {
        if (bound.length != 1 || bound[0] != type) {
            final Roots roots = rootsFor(context, bound);
            if (!roots.compatible().contains(root)) {
                if (roots.registered().contains(root)) {
                    throw new SAXException("Incompatible JAXB root " + root + " for " + type.getName());
                }
                // Only the full provider model can rule out roots reached through bean properties.
                if (roots.complete()) {
                    return XmlUtil.createUnmarshaller(type);
                }
            }
        }
        try {
            return context.createUnmarshaller();
        } catch (final JAXBException e) {
            throw creationFailure(e);
        }
    }

    private final class RootHandler extends DefaultHandler {
        private final XMLReader reader;
        private final JAXBContext context;
        private final Class<?>[] bound;
        private List<String> prefixes;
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
            if (prefixes == null) {
                prefixes = new ArrayList<>(4);
            }
            prefixes.add(prefix);
            prefixes.add(uri);
        }

        @Override
        public void error(final SAXParseException e) throws SAXException {
            throw e;
        }

        @Override
        public void startElement(final String uri, final String local, final String name, final Attributes attributes) throws SAXException {
            handler = rootUnmarshaller(new QName(uri, local), context, bound).getUnmarshallerHandler();
            reader.setContentHandler(handler);
            if (locator != null) {
                handler.setDocumentLocator(locator);
            }
            handler.startDocument();
            if (prefixes != null) {
                for (int i = 0; i < prefixes.size(); i += 2) {
                    handler.startPrefixMapping(prefixes.get(i), prefixes.get(i + 1));
                }
            }
            handler.startElement(uri, local, name, attributes);
        }
    }
}
