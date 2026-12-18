/*
 * Copyright (C) 2015 HaiYang Li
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

package com.landawn.abacus.parser;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Reader;
import java.io.Writer;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

import com.landawn.abacus.annotation.JsonXmlField;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.parser.ParserUtil.BeanInfo;
import com.landawn.abacus.parser.ParserUtil.PropInfo;
import com.landawn.abacus.parser.ParserUtil.XmlNameTag;
import com.landawn.abacus.type.HolderType;
import com.landawn.abacus.type.StringType;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.type.Type.SerializationType;
import com.landawn.abacus.type.TypeFactory;
import com.landawn.abacus.util.BufferedXmlWriter;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.IOUtil;
import com.landawn.abacus.util.IdentityHashSet;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Tuple.Tuple2;
import com.landawn.abacus.util.XmlUtil;
import com.landawn.abacus.util.cs;

/**
 * Shared document handling for the two native XML dialects. Each dialect supplies its own
 * representation for maps, collections and nested values. JAXB owns a separate binding lifecycle.
 *
 * <p>Strings and files must contain exactly one document. The StAX reader stops at the root end
 * element on caller-supplied streams and readers, which may stay open after the root value arrives.
 * It does not close the input, but read-ahead means there is no guarantee about its position.
 * DOM and SAX read to the end of the document and may close the input.</p>
 *
 * <p>Output streams and writers are flushed after a successful write and left open. A directly
 * serializable scalar root is written as escaped text with no enclosing element. To obtain a
 * document that the reader can consume, wrap the scalar in a bean, map, collection or object array.
 * A null root yields empty output. An empty optional property is handled like null, while a
 * present {@code Nullable} holding null cannot be represented distinctly and is rejected.</p>
 */
abstract class AbstractNativeXmlParser extends AbstractXmlParser {

    private final XmlParserType parserType;

    AbstractNativeXmlParser(final XmlParserType parserType, final XmlSerConfig xsc, final XmlDeserConfig xdc) {
        super(xsc, xdc);
        this.parserType = N.checkArgNotNull(parserType, "parserType");
    }

    AbstractNativeXmlParser(final XmlParserType parserType, final XmlSerConfig xsc, final XmlDeserConfig xdc, final Set<Class<?>> allowedTypeClasses) {
        super(xsc, xdc, allowedTypeClasses);
        this.parserType = N.checkArgNotNull(parserType, "parserType");
    }

    @Override
    public final String serialize(final Object obj, final XmlSerConfig config) throws ParsingException, UncheckedIOException {
        return obj == null ? Strings.EMPTY : writeDocument(obj, config, Objectory.createBufferedXmlWriter(), false, true, null);
    }

    final String serializeNamedContainer(final Object obj, final Type<?> type) {
        return writeDocument(obj, null, Objectory.createBufferedXmlWriter(), false, true, type);
    }

    @Override
    public final void serialize(final Object obj, final XmlSerConfig config, final File output)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(output, cs.output);

        try {
            createNewFileIfNotExists(output);
            try (Writer writer = IOUtil.newFileWriter(output)) {
                serialize(obj, config, writer);
            }
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public final void serialize(final Object obj, final XmlSerConfig config, final OutputStream output)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(output, cs.output);
        writeDocument(obj, config, Objectory.createBufferedXmlWriter(InternalUtil.checkedOutput(output)), true, true, null);
    }

    @Override
    public final void serialize(final Object obj, final XmlSerConfig config, final Writer output)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(output, cs.output);
        if (output instanceof BufferedXmlWriter bw) {
            writeDocument(obj, config, bw, true, false, null);
        } else {
            writeDocument(obj, config, Objectory.createBufferedXmlWriter(InternalUtil.checkedOutput(output)), true, true, null);
        }
    }

    // A buffer supplied by the caller is never pooled. Only the in-memory path materializes a String.
    private String writeDocument(final Object obj, final XmlSerConfig config, final BufferedXmlWriter bw, final boolean flush, final boolean recycle,
            final Type<?> namedContainer) {
        Throwable failure = null;
        try {
            final XmlSerConfig options = check(config);
            if (namedContainer == null) {
                write(obj, options, null, options.isCircularReferenceSupported() ? new IdentityHashSet<>() : null, bw, flush);
            } else {
                // Named root containers use the same compact representation as annotated
                // properties. The reader selects the handlers from the declared type.
                final String end;
                if (obj instanceof Map<?, ?>) {
                    bw.write(XmlConstants.MAP_ELE_START);
                    end = XmlConstants.MAP_ELE_END;
                } else if (obj instanceof List<?>) {
                    bw.write(XmlConstants.LIST_ELE_START);
                    end = XmlConstants.LIST_ELE_END;
                } else if (obj instanceof Set<?>) {
                    bw.write(XmlConstants.SET_ELE_START);
                    end = XmlConstants.SET_ELE_END;
                } else if (obj instanceof Collection<?>) {
                    bw.write(XmlConstants.COLLECTION_ELE_START);
                    end = XmlConstants.COLLECTION_ELE_END;
                } else {
                    bw.write(XmlConstants.ARRAY_ELE_START);
                    end = XmlConstants.ARRAY_ELE_END;
                }
                writeEmbeddedJson(bw, namedContainer, obj, options, false, null);
                bw.write(end);
            }
            return flush ? null : bw.toString();
        } catch (final IOException e) {
            final UncheckedIOException unchecked = new UncheckedIOException(e);
            failure = unchecked;
            throw unchecked;
        } catch (final Throwable t) {
            failure = t;
            throw t;
        } finally {
            if (recycle) {
                try {
                    Objectory.recycle(bw);
                } catch (final Throwable cleanup) {
                    // Recycling can flush buffered text. Keep an earlier conversion failure primary.
                    if (failure == null) {
                        throw cleanup;
                    }
                    if (cleanup != failure) {
                        failure.addSuppressed(cleanup);
                    }
                }
            }
        }
    }

    abstract void write(Object obj, XmlSerConfig config, String indentation, IdentityHashSet<Object> serializedObjects, BufferedXmlWriter bw, boolean flush)
            throws ParsingException, IOException;

    final void writeBean(final Object obj, final XmlSerConfig config, final String indentation, final IdentityHashSet<Object> serializedObjects,
            final Type<Object> type, final BufferedXmlWriter bw) throws ParsingException, IOException {
        writeBean(obj, config, indentation, serializedObjects, type, bw, null);
    }

    final void writeBean(final Object obj, final XmlSerConfig config, final String indentation, final IdentityHashSet<Object> serializedObjects,
            final Type<Object> type, final BufferedXmlWriter bw, final Type<?> declared) throws ParsingException, IOException {
        final BeanInfo beanInfo = ParserUtil.getBeanInfo(type.reflectType());
        if (N.isEmpty(beanInfo.jsonXmlSerializablePropInfos) && config.isFailOnEmptyBean()) {
            throw new ParsingException("No serializable property is found in class: " + ClassUtil.getCanonicalClassName(type.javaType()));
        }

        final boolean named = config.isTagByPropertyName();
        final boolean pretty = config.isPrettyFormat();
        final boolean typed = config.isWriteTypeInfo();
        final int tagIndex = beanInfo.nameTagIndex(config);
        final XmlNameTag tag = beanInfo.xmlNameTags()[tagIndex];
        tag.checkXmlName(named, "Class name");

        if (pretty && indentation != null) {
            bw.write(IOUtil.LINE_SEPARATOR_UNIX);
            bw.write(indentation);
        }

        writeStart(bw, tag, named, typed && writesNativeType(type, declared));
        final String propIndentation = pretty ? (indentation == null ? Strings.EMPTY : indentation) + config.getIndentation() : null;
        writeProperties(obj, config, propIndentation, serializedObjects, type, beanInfo, tagIndex, named, typed, bw);

        if (pretty) {
            bw.write(IOUtil.LINE_SEPARATOR_UNIX);
            if (indentation != null) {
                bw.write(indentation);
            }
        }

        bw.write(named ? tag.namedEnd : tag.epEnd);
    }

    private static void writeStart(final BufferedXmlWriter bw, final XmlNameTag tag, final boolean named, final boolean typed) throws IOException {
        if (named) {
            bw.write(typed ? tag.namedStartWithType : tag.namedStart);
        } else {
            bw.write(typed ? tag.epStartWithType : tag.epStart);
        }
    }

    final void writeProperties(final Object obj, final XmlSerConfig config, final String propIndentation, final IdentityHashSet<Object> serializedObjects,
            final Type<Object> type, final BufferedXmlWriter bw) throws ParsingException, IOException {
        final BeanInfo beanInfo = ParserUtil.getBeanInfo(type.reflectType());
        final String indentation = config.isPrettyFormat() ? (propIndentation == null ? Strings.EMPTY : propIndentation) : null;
        writeProperties(obj, config, indentation, serializedObjects, type, beanInfo, beanInfo.nameTagIndex(config), config.isTagByPropertyName(),
                config.isWriteTypeInfo(), bw);
    }

    private void writeProperties(final Object obj, final XmlSerConfig config, final String propIndentation, final IdentityHashSet<Object> serializedObjects,
            final Type<Object> type, final BeanInfo beanInfo, final int tagIndex, final boolean named, final boolean writeTypeInfo, final BufferedXmlWriter bw)
            throws ParsingException, IOException {
        final Exclusion exclusion = getExclusion(config, beanInfo);
        final boolean ignoreDefault = exclusion == Exclusion.DEFAULT;
        final boolean ignoreNull = ignoreDefault || exclusion == Exclusion.NULL;
        final Collection<String> ignored = config.getIgnoredPropNames(type.javaType());
        // Property getters can change the mutable configuration. This bean's opening tag fixed the
        // naming style and indentation. A null indentation written to the buffer becomes literal "null".
        final boolean pretty = propIndentation != null;
        final PropInfo[] properties = config.isSkipTransientField() ? beanInfo.nonTransientSeriPropInfos : beanInfo.jsonXmlSerializablePropInfos;
        String nextIndentation = null;

        for (final PropInfo prop : properties) {
            if (prop.jsonXmlExpose == JsonXmlField.Direction.DESERIALIZE_ONLY || ignored != null && ignored.contains(prop.name)) {
                continue;
            }

            Object value = prop.getPropValue(obj);
            final Type<Object> declared = prop.jsonXmlType;
            // An Object property can also contain an Optional. Peel it before exclusion and cycle
            // checks so empty wrappers and references back to a parent receive the usual null marker.
            final boolean optional = declared.isOptionalOrNullable();
            boolean unwrapped = value != null && (optional
                    || !prop.isJsonRawValue && !prop.hasFormat && mayHoldUndeclaredOptional(declared) && Type.of(value.getClass()).isOptionalOrNullable());
            Type<?> payload = optional ? declared.elementType() : null;
            if (unwrapped) {
                value = unwrapOptional(value);
                while (value != null && Type.of(value.getClass()).isOptionalOrNullable()) {
                    value = unwrapOptional(value);
                    payload = optionalPayload(payload);
                }
            }

            if (value == null ? ignoreNull : ignoreDefault && declared.isPrimitive() && value.equals(declared.defaultValue())) {
                continue;
            }

            final Type<?> namedPayload = value != null && prop.hasNamedJsonXmlHandler && (!prop.retainNativeXmlShape || declared.isSerializable() || unwrapped)
                    ? scalarPayloadType(declared)
                    : null;
            final boolean namedContainer = namedPayload != null && (namedPayload.isMap() || namedPayload.isCollection() || namedPayload.isObjectArray());
            if ((value instanceof Holder<?> || namedContainer) && !prop.isJsonRawValue && !prop.hasFormat) {
                // A present Holder is still a property even when its payload is absent.
                // Check exclusion first, then capture the payload once for both marker and text.
                final Type<?> typeToWrite = unwrapped ? payload : declared;
                final Object held = namedContainer ? scalarPayload(value, "Property", prop.name)
                        : holderPayload(value, typeToWrite, null, "Property", prop.name);
                if (held != value) {
                    value = held;
                    payload = scalarPayloadType(typeToWrite);
                    unwrapped = true;
                }
            }

            final XmlNameTag tag = prop.xmlNameTag(tagIndex);
            tag.checkXmlName(named, "Property name");
            // Wrappers and tuples are reconstructed from the declared property. Their own names
            // would describe a different shape from the unwrapped or embedded JSON payload.
            // The property supplies wildcard bounds and embedded formats. Individual
            // native elements can still name the selected concrete class.
            final boolean typed = writeTypeInfo && !optional && !isTupleLike(declared) && !prop.omitXmlPropertyType;
            final boolean circular = value != null && !prop.isJsonRawValue && !prop.hasFormat && serializedObjects != null && serializedObjects.contains(value)
                    && !(unwrapped ? Type.of(value.getClass()) : declared).isSerializable();

            if (pretty) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                bw.write(propIndentation);
            }

            if (value == null || circular) {
                if (named) {
                    bw.write(typed ? tag.namedNullWithType : tag.namedNull);
                } else {
                    bw.write(typed ? tag.epNullWithType : tag.epNull);
                }
                continue;
            }

            writeStart(bw, tag, named, typed);

            if (prop.isJsonRawValue) {
                writeEmbeddedJson(bw, value, config, true, serializedObjects);
            } else if (!prop.hasFormat && namedContainer) {
                // The schema can name the payload directly even on a property declared as Object.
                writeEmbeddedJson(bw, namedPayload, value, config, false, serializedObjects);
            } else if (unwrapped) {
                writeUnwrappedValue(bw, payload, value, config, "Property", prop.name, serializedObjects);
            } else if (prop.hasFormat) {
                prop.writePropValue(bw, value, config);
            } else if (declared.isSerializable()) {
                if (declared.isObjectArray() || declared.isCollection()) {
                    writeEmbeddedJson(bw, value, config, false, serializedObjects);
                } else if (isTupleLike(declared)) {
                    writeUnwrappedValue(bw, declared, value, config, "Property", prop.name, serializedObjects);
                } else {
                    writeElementScalar(bw, declared, value, config, "Property", prop.name, serializedObjects);
                }
            } else {
                if (pretty && nextIndentation == null) {
                    nextIndentation = propIndentation + config.getIndentation();
                }
                writeNestedProperty(value, prop, config, propIndentation, nextIndentation, serializedObjects, bw);
            }

            bw.write(named ? tag.namedEnd : tag.epEnd);
        }
    }

    abstract void writeNestedProperty(Object value, PropInfo prop, XmlSerConfig config, String propIndentation, String nextIndentation,
            IdentityHashSet<Object> serializedObjects, BufferedXmlWriter bw) throws ParsingException, IOException;

    static Type<?> declaredSlots(final PropInfo prop) {
        return prop != null && (prop.retainNativeXmlShape || prop.omitXmlPropertyType) ? prop.jsonXmlType : null;
    }

    // Root classes such as Invoices extends ArrayList<Box<List<BigDecimal>>>
    // supply the complete slot declarations even outside a bean property.
    static Type<?> rootSlots(final Type<?> type, final XmlSerConfig config) {
        final Class<?> cls = type.javaType();
        if (cls.getModule() == Object.class.getModule() || !(type.isMap() || type.isCollection() || type.isObjectArray()) || !config.isWriteTypeInfo()) {
            return null;
        }
        return TypeFactory.needsDeclaredValueType(type, true) && cls.getTypeParameters().length == 0 ? type : null;
    }

    // A fixed collection inside an Object, wildcard, or untyped container slot still needs
    // its inherited named element writer. Use that schema for the contents only. Dropping
    // the outer class name would also lose the concrete collection type on a round trip.
    static Type<?> contentSlots(final Type<?> declared, final Type<?> runtime) {
        final boolean runtimeNamed = runtime.javaType().getModule() != Object.class.getModule() && TypeFactory.containsNamedValueHandler(runtime);
        if (declared != null && (declared.isMap() || declared.isCollection() || declared.isObjectArray())) {
            // Preserve a runtime container subclass's inherited named handlers when the declared
            // container (e.g. List<?>, Map<String, ?>, or List<Object>) carries none.
            return runtimeNamed && !TypeFactory.containsNamedValueHandler(declared) ? runtime : declared;
        }
        return runtimeNamed ? runtime : null;
    }

    static boolean writesNativeType(final Type<?> type, final Type<?> declared) {
        // Keep concrete names in open slots and on polymorphic values. The
        // declaration alone would not preserve their runtime classes.
        return declared == null || type.javaType() != declared.javaType()
                || type.isParameterizedType() && type.javaType().getModule() == Object.class.getModule() || !TypeFactory.needsDeclaredValueType(declared, true);
    }

    // The ordinary reader recognizes class names for open or polymorphic slots.
    // A custom registration alias or nested alias/tuple parameter cannot stand in for a class name.
    static void writeSlotType(final BufferedXmlWriter bw, final Type<?> type) throws IOException {
        final String name = type.xmlName();
        if (type.getClass() == StringType.class || type.isPrimitiveWrapper() || name.equals(type.javaType().getCanonicalName())
                || !TypeFactory.needsDeclaredValueType(type, true)) {
            bw.write(name);
        } else {
            bw.writeCharacter(ClassUtil.getCanonicalClassName(type.javaType()));
        }
    }

    // When writeTypeInfo emits a runtime container attribute, align the compact JSON payload writer
    // with the schema the readers derive via refineDeclaredSchema (e.g. Marked[] + Code[] -> Code[]).
    static Type<?> compactSequenceType(final Type<?> declared, final Type<?> runtime, final XmlSerConfig config) {
        return compactSequenceType(declared, runtime, config != null && config.isWriteTypeInfo());
    }

    static Type<?> compactSequenceType(final Type<?> declared, final Type<?> runtime, final boolean writeTypeInfo) {
        final Type<?> effectiveDeclared = TypeFactory.effectiveHandler(declared);
        if (effectiveDeclared == null) {
            return null;
        }
        return writeTypeInfo && runtime != null && writesNativeType(runtime, declared) ? refineDeclaredSchema(effectiveDeclared, runtime) : effectiveDeclared;
    }

    // Align container slot writers with the schema readers derive when writeTypeInfo emits a narrower
    // concrete runtime container type attribute (e.g. Marked[] + Code[] -> Code[], Map<K, Marked> + CodeMap -> Map<K, Code>).
    static Type<?> refinedContentSlots(final Type<?> declared, final Type<?> runtime, final boolean writeTypeInfo) {
        final Type<?> slots = contentSlots(declared, runtime);
        return slots != null && writeTypeInfo && runtime != null && writesNativeType(runtime, declared)
                ? refineDeclaredSchema(TypeFactory.effectiveHandler(slots), runtime)
                : slots;
    }

    // Select both tags together. Both XML dialects use these wrappers even when their item encodings differ.
    static String writeSequenceStart(final BufferedXmlWriter bw, final Type<?> type, final boolean array, final boolean typed) throws IOException {
        final String start;
        final String end;
        final char[] typedStart;
        if (array) {
            start = XmlConstants.ARRAY_ELE_START;
            end = XmlConstants.ARRAY_ELE_END;
            typedStart = XmlConstants.START_ARRAY_ELE_WITH_TYPE;
        } else if (type.isList()) {
            start = XmlConstants.LIST_ELE_START;
            end = XmlConstants.LIST_ELE_END;
            typedStart = XmlConstants.START_LIST_ELE_WITH_TYPE;
        } else if (type.isSet()) {
            start = XmlConstants.SET_ELE_START;
            end = XmlConstants.SET_ELE_END;
            typedStart = XmlConstants.START_SET_ELE_WITH_TYPE;
        } else {
            start = XmlConstants.COLLECTION_ELE_START;
            end = XmlConstants.COLLECTION_ELE_END;
            typedStart = XmlConstants.START_COLLECTION_ELE_WITH_TYPE;
        }

        if (typed) {
            bw.write(typedStart);
            writeSlotType(bw, type);
            bw.write(XmlConstants.CLOSE_ATTR_AND_ELE);
        } else {
            bw.write(start);
        }
        return end;
    }

    // Preserve a runtime map subclass's inherited named key or value handler independently for each
    // slot when the declared map leaves that slot open (e.g. Map<Named, ?> or Map<?, Named>).
    static Type<?> mapContentSlot(final Type<?> declared, final Type<?> runtime, final int index) {
        final Type<?> declaredSlot = mapSlot(declared, index);
        if (TypeFactory.containsNamedValueHandler(declaredSlot)) {
            return declaredSlot;
        }
        if (runtime != null && runtime.javaType().getModule() != Object.class.getModule()) {
            final Type<?> runtimeSlot = mapSlot(runtime, index);
            if (TypeFactory.containsNamedValueHandler(runtimeSlot)) {
                return runtimeSlot;
            }
        }
        return declaredSlot;
    }

    static Type<?> mapSlot(final Type<?> declared, final int index) {
        return declared != null && declared.isMap() && declared.parameterTypes().size() == 2 ? declared.parameterTypes().get(index) : null;
    }

    static Type<?> elementSlot(final Type<?> declared) {
        return declared == null ? null : declared.elementType();
    }

    // Keep a Holder's runtime XML tag for compatibility. Its text is parsed by the
    // property's declared element handler even after the holder has been unwrapped.
    static Type<?> slotWriter(final Type<?> type, final Type<?> declared) {
        return declared != null && type.getClass() == HolderType.class && declared.javaType() == Holder.class ? TypeFactory.effectiveHandler(declared) : type;
    }

    static Type<Object> slotType(final Object value, final Type<?> declared, final boolean writeTypeInfo) {
        if (value == null) {
            return null;
        }
        if (declared != null && isTupleLike(declared)) {
            // The tuple occupies one JSON text slot. Its elements have no XML
            // type attributes of their own, even when the outer map is typed.
            return ParserUtil.containerElementType(TypeFactory.effectiveHandler(declared), value);
        }
        if (declared == null || !TypeFactory.isNamedValueHandler(declared)) {
            return Type.of(value.getClass());
        }

        // Typed elements can identify registered subtypes. An untyped element
        // is read by its declared handler even if the actual class uses a
        // different text format. Keep runtime container types for XML tags.
        if (writeTypeInfo && declared.javaType() != value.getClass()) {
            final Type<Object> runtime = Type.of(value.getClass());
            if (runtime.isSerializable()) {
                return runtime;
            }
        }
        return ParserUtil.containerElementType(TypeFactory.effectiveHandler(declared), value);
    }

    static boolean isCircularValue(final Object value, final Type<?> type, final IdentityHashSet<Object> serializedObjects, final XmlSerConfig config) {
        return serializedObjects != null && config.isCircularReferenceSupported() && value != null && !type.isSerializable()
                && serializedObjects.contains(value);
    }

    // Whether write(value, ...) writes the value as element text rather than as a nested element.
    static boolean isBareScalar(final Object value) {
        final Type<Object> type = Type.of(value.getClass());

        return type.serializationType() == SerializationType.SERIALIZABLE && !type.isObjectArray() && !type.isCollection();
    }

    private static boolean mayHoldUndeclaredOptional(final Type<?> type) {
        return !type.isSerializable() && !type.isObjectArray() && !type.isCollection() && !type.isBean() && !type.isMap();
    }

    @Override
    public final <T> T deserialize(final String source, final XmlDeserConfig config, final Type<? extends T> targetType)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(targetType, cs.targetType);

        if (Strings.isEmpty(source)) {
            return targetType.defaultValue();
        }

        final BufferedReader br = Objectory.createBufferedReader(source);

        try {
            return read(br, config, null, targetType, true);
        } finally {
            Objectory.recycle(br);
        }
    }

    @Override
    public final <T> T deserialize(final String source, final XmlDeserConfig config, final Class<? extends T> targetClass)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        return deserialize(source, config, Type.of(targetClass));
    }

    @Override
    public final <T> T deserialize(final File source, final XmlDeserConfig config, final Type<? extends T> targetType)
            throws IllegalArgumentException, UncheckedIOException, ParsingException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgument(!source.isDirectory(), "source must not be a directory: %s", source);
        N.checkArgNotNull(targetType, cs.targetType);

        return readFile(source, config, null, targetType);
    }

    @Override
    public final <T> T deserialize(final File source, final XmlDeserConfig config, final Class<? extends T> targetClass)
            throws IllegalArgumentException, UncheckedIOException, ParsingException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgNotNull(targetClass, cs.targetClass);

        return deserialize(source, config, Type.of(targetClass));
    }

    @Override
    public final <T> T deserialize(final InputStream source, final XmlDeserConfig config, final Type<? extends T> targetType)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgNotNull(targetType, cs.targetType);

        return read(source, config, null, targetType, false);
    }

    @Override
    public final <T> T deserialize(final InputStream source, final XmlDeserConfig config, final Class<? extends T> targetClass)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgNotNull(targetClass, cs.targetClass);

        return deserialize(source, config, Type.of(targetClass));
    }

    @Override
    public final <T> T deserialize(final Reader source, final XmlDeserConfig config, final Type<? extends T> targetType)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgNotNull(targetType, cs.targetType);

        return read(source, config, null, targetType, false);
    }

    @Override
    public final <T> T deserialize(final Reader source, final XmlDeserConfig config, final Class<? extends T> targetClass)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgNotNull(targetClass, cs.targetClass);

        return deserialize(source, config, Type.of(targetClass));
    }

    @Override
    public final <T> T deserialize(final Node source, final XmlDeserConfig config, final Type<? extends T> targetType)
            throws IllegalArgumentException, ParsingException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgNotNull(targetType, cs.targetType);

        return readByDOMParser(source, config, targetType);
    }

    @Override
    public final <T> T deserialize(final Node source, final XmlDeserConfig config, final Class<? extends T> targetClass)
            throws IllegalArgumentException, ParsingException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgNotNull(targetClass, cs.targetClass);

        return deserialize(source, config, Type.of(targetClass));
    }

    @Override
    public final <T> T deserialize(final File source, final XmlDeserConfig config, final Map<String, Type<?>> nodeTypes)
            throws IllegalArgumentException, UncheckedIOException, ParsingException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgument(!source.isDirectory(), "source must not be a directory: %s", source);

        return readFile(source, config, nodeTypes, null);
    }

    private <T> T readFile(final File source, final XmlDeserConfig config, final Map<String, Type<?>> nodeTypes, final Type<? extends T> targetType) {
        // XML implementations buffer their input. Files have a known end, so check for content after the root.
        try (InputStream is = IOUtil.newFileInputStream(source)) {
            return read(is, config, nodeTypes, targetType, true);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public final <T> T deserialize(final InputStream source, final XmlDeserConfig config, final Map<String, Type<?>> nodeTypes)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(source, cs.source);

        return read(source, config, nodeTypes, null, false);
    }

    @Override
    public final <T> T deserialize(final Reader source, final XmlDeserConfig config, final Map<String, Type<?>> nodeTypes)
            throws IllegalArgumentException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(source, cs.source);

        return read(source, config, nodeTypes, null, false);
    }

    final <T> T read(final InputStream source, final XmlDeserConfig config, final Map<String, Type<?>> nodeTypes, final Type<? extends T> targetType,
            final boolean boundedSource) {
        N.checkArgNotNull(source, cs.source);
        final XmlDeserConfig options = check(config);
        final boolean stax = parserType == XmlParserType.StAX;
        final InputStream input = boundedSource ? source : InternalUtil.checkedInput(source, !stax);
        if (stax) {
            return readStax(createXMLStreamReader(input), options, nodeTypes, targetType, boundedSource);
        }
        return readDocument(new InputSource(input), options, nodeTypes, targetType);
    }

    final <T> T read(final Reader source, final XmlDeserConfig config, final Map<String, Type<?>> nodeTypes, final Type<? extends T> targetType,
            final boolean boundedSource) {
        N.checkArgNotNull(source, cs.source);
        final XmlDeserConfig options = check(config);
        final boolean stax = parserType == XmlParserType.StAX;
        final Reader input = boundedSource ? source : InternalUtil.checkedInput(source, !stax);
        if (stax) {
            return readStax(createXMLStreamReader(input), options, nodeTypes, targetType, boundedSource);
        }
        return readDocument(new InputSource(input), options, nodeTypes, targetType);
    }

    @SuppressWarnings("unchecked")
    private <T> T readStax(final XMLStreamReader reader, final XmlDeserConfig config, final Map<String, Type<?>> nodeTypes, Type<? extends T> targetType,
            final boolean boundedSource) {
        Throwable failure = null;
        try {
            moveToRootElement(reader);
            if (targetType == null) {
                final String name = getAttribute(reader, XmlConstants.NAME);
                final String nodeName = Strings.isEmpty(name) ? reader.getLocalName() : name;
                targetType = N.isEmpty(nodeTypes) ? null : (Type<T>) nodeTypes.get(nodeName);
                if (targetType == null) {
                    throw new ParsingException("No target type is specified for xml node: " + nodeName
                            + (nodeName.equals(reader.getLocalName()) ? "" : " (element <" + reader.getLocalName() + ">)"));
                }
            }

            final T result = readByStreamParser(reader, config, targetType);
            if (boundedSource) {
                drainEpilog(reader);
            }
            return result;
        } catch (final XMLStreamException e) {
            final RuntimeException translated = toParsingOrIoException(e);
            failure = translated;
            throw translated;
        } catch (final Throwable t) {
            failure = t;
            throw t;
        } finally {
            // Closing a StAX cursor releases its parser state while leaving the underlying input open.
            try {
                reader.close();
            } catch (final XMLStreamException | RuntimeException | Error e) {
                if (failure == null) {
                    if (e instanceof XMLStreamException streamFailure) {
                        throw toParsingOrIoException(streamFailure);
                    }
                    if (e instanceof RuntimeException unchecked) {
                        throw unchecked;
                    }
                    throw (Error) e;
                }
                if (failure != e) {
                    failure.addSuppressed(e);
                }
            }
        }
    }

    private <T> T readDocument(final InputSource input, final XmlDeserConfig config, final Map<String, Type<?>> nodeTypes, final Type<? extends T> targetType) {
        try {
            if (parserType == XmlParserType.SAX) {
                return readBySAXParser(input, config, nodeTypes, targetType);
            }

            final DocumentBuilder builder = XmlUtil.createContentParser();
            try {
                final Node root = builder.parse(input).getDocumentElement();
                if (root == null) {
                    throw new ParsingException("No root element found in XML document");
                }

                return targetType == null ? deserialize(root, config, nodeTypes) : readByDOMParser(root, config, targetType);
            } finally {
                XmlUtil.recycleContentParser(builder);
            }
        } catch (final SAXException e) {
            throw new ParsingException(e);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // Only parsers supporting SAX override this hook and use the input and checked exceptions.
    @SuppressWarnings("unused")
    <T> T readBySAXParser(final InputSource input, final XmlDeserConfig config, final Map<String, Type<?>> nodeTypes, final Type<? extends T> targetType)
            throws SAXException, IOException {
        throw new ParsingException("Unsupported parser: " + parserType);
    }

    abstract <T> T readByDOMParser(Node node, XmlDeserConfig config, Type<? extends T> targetType) throws ParsingException;

    abstract <T> T readByStreamParser(XMLStreamReader reader, XmlDeserConfig config, Type<? extends T> targetType) throws ParsingException, XMLStreamException;

    // Match StAX and SAX local names, retaining support for DOM nodes built without namespaces.
    static String localName(final Node node) {
        final String name = node.getLocalName();
        return name == null ? node.getNodeName() : name;
    }

    static String getDomAttribute(final Node node, final String name) {
        return node != null && node.hasAttributes() ? XmlUtil.getAttribute(node, name) : null;
    }

    static Node toElementNode(final Node node) {
        if (node instanceof Document doc) {
            final Node element = doc.getDocumentElement();
            return element == null ? node : element;
        }
        return node;
    }

    static Type<?> configuredMapArgument(final Type<?> requested, final Type<?> target, final XmlDeserConfig config, final int index) {
        // A requested container argument keeps its shape. A global type applies inside it.
        final Type<?> configured = index == 0 ? config.getMapKeyType() : config.getMapValueType();
        if (configured != null && !configured.isObject() && !keepsRequestedContainer(requested, index)) {
            return configured;
        }
        final Type<?> resolved = mapSlot(target, index);
        return resolved == null || resolved.isObject() ? objType : resolved;
    }

    @SuppressWarnings("unchecked")
    static Map<Object, Object> createMap(final Class<?> targetClass, final Type<?> keyType,
            final Tuple2<Function<Class<?>, Object>, Function<Object, Object>> creatorAndConverter) {
        if (EnumMap.class.isAssignableFrom(targetClass)) {
            return newEnumMap(targetClass, keyType, XmlDeserConfig.class);
        }
        return creatorAndConverter == null ? newReaderMap(targetClass) : (Map<Object, Object>) creatorAndConverter._1.apply(targetClass);
    }

    // Consume up to the first child or the end of this element. The public readers filter comments
    // and processing instructions. A directly supplied reader may expose them between text fragments.
    static String readLeadingText(final XMLStreamReader reader, final boolean skipIndentation) throws XMLStreamException {
        String text = null;
        StringBuilder fragments = null;
        int event = skipIndentation ? nextStructuralEvent(reader) : reader.next();
        while (event != XMLStreamConstants.START_ELEMENT && event != XMLStreamConstants.END_ELEMENT) {
            if (isTextEvent(event)) {
                final String fragment = readTextFragments(reader);
                if (fragment != null) {
                    if (text == null) {
                        text = fragment;
                    } else {
                        if (fragments == null) {
                            fragments = new StringBuilder(text);
                        }
                        fragments.append(fragment);
                    }
                }
                event = reader.getEventType();
            } else {
                if (!reader.hasNext()) {
                    throw new ParsingException("Unknown parser error: unexpected end of XML stream");
                }
                event = reader.next();
            }
        }
        return fragments == null ? text : fragments.toString();
    }

    static void checkEndElement(final int event) {
        if (event != XMLStreamConstants.END_ELEMENT) {
            throw new ParsingException("Unknown parser error: unexpected end of XML stream");
        }
    }

    // A null marker or ignored property applies to the whole element, including nested elements with the same name.
    static void skipXmlElement(final XMLStreamReader reader) throws XMLStreamException, ParsingException {
        int depth = 1;
        while (reader.hasNext()) {
            final int event = reader.next();
            if (event == XMLStreamConstants.START_ELEMENT) {
                depth++;
            } else if (event == XMLStreamConstants.END_ELEMENT && --depth == 0) {
                return;
            }
        }
        throw new ParsingException("Unexpected end of an XML element");
    }
}
