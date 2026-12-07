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

import java.io.BufferedWriter;
import java.io.CharConversionException;
import java.io.File;
import java.io.FilterInputStream;
import java.io.FilterReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Reader;
import java.io.Writer;

import javax.xml.parsers.SAXParser;
import javax.xml.transform.sax.SAXSource;

import org.w3c.dom.Node;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.ExceptionUtil;
import com.landawn.abacus.util.IOUtil;
import com.landawn.abacus.util.JaxbBinding;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.XmlUtil;
import com.landawn.abacus.util.cs;

import jakarta.xml.bind.JAXBElement;
import jakarta.xml.bind.JAXBException;
import jakarta.xml.bind.Marshaller;

/**
 * XML parser implementation using JAXB (Jakarta XML Binding) for serialization and deserialization.
 *
 * <p>This class provides XML parsing capabilities using the JAXB framework, which maps Java objects
 * to XML representations and vice versa. It extends {@link AbstractXmlParser} and supports the
 * {@code String}/{@code File} operations, serialization to {@code OutputStream}/{@code Writer},
 * and deserialization from {@code InputStream}/{@code Reader}.</p>
 *
 * <p>Both directions bind companion registries named by {@code @XmlSeeAlso} and the model package's
 * annotated {@code ObjectFactory}. An incompatible optional factory falls back to the explicit registries.
 * A {@link JAXBElement} can supply the root name when marshalling, including for a nil value. On input,
 * request its value type to resolve the model and unwrap the root. A raw {@code JAXBElement.class} alone
 * supplies no application binding. Only trusted JAXB model classes should be used.</p>
 *
 * <p>Key features:</p>
 * <ul>
 *   <li>Annotation-based XML binding using JAXB annotations</li>
 *   <li>Support for complex object hierarchies</li>
 *   <li>Automatic marshalling and unmarshalling</li>
 *   <li>Integration with standard JAXB marshallers and unmarshallers</li>
 * </ul>
 *
 * <p>Note: This parser requires classes to be properly annotated with JAXB annotations
 * such as {@code @XmlRootElement}, {@code @XmlElement}, etc.</p>
 *
 * <p><b>Limitations:</b></p>
 * <ul>
 *   <li>Deserializing from a DOM {@link Node}, and the {@code nodeTypes} overloads inherited from
 *       {@link AbstractXmlParser}, are unsupported and throw {@link UnsupportedOperationException}.</li>
 *   <li>Marshalling and unmarshalling go through the underlying JAXB runtime, so {@link XmlSerConfig} /
 *       {@link XmlDeserConfig} settings such as {@code prettyFormat} are not applied. The only setting
 *       acted upon is a non-empty {@code ignoredPropNames}, which is rejected with a
 *       {@link ParsingException} because JAXB cannot honor it.</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * XmlParser parser = ParserFactory.createJaxbParser();
 *
 * // Serialization
 * Person person = new Person("John", 30);
 * String xml = parser.serialize(person);
 *
 * // Deserialization
 * Person restored = parser.deserialize(xml, null, Person.class);
 * }</pre>
 *
 * @see AbstractXmlParser
 * @see jakarta.xml.bind.JAXB
 */
final class JaxbParser extends AbstractXmlParser {

    /**
     * Constructs a new JaxbParser with default configuration.
     *
     * <p>This constructor creates a parser instance with default XML serialization
     * and deserialization configurations.</p>
     */
    JaxbParser() {
    }

    /**
     * Constructs a new JaxbParser with specified configurations.
     *
     * <p>This constructor allows customization of the parser behavior through
     * XML serialization and deserialization configuration objects.</p>
     *
     * @param xsc the XML serialization configuration
     * @param xdc the XML deserialization configuration
     */
    JaxbParser(final XmlSerConfig xsc, final XmlDeserConfig xdc) {
        super(xsc, xdc);
    }

    /**
     * Serializes an object to a string representation.
     *
     * <p>This method converts a Java object to its XML string representation using JAXB.
     * If the object is {@code null}, an empty string is returned. The object's class must be
     * properly annotated with JAXB annotations.</p>
     *
     * <p>Note: The <i>ignoredPropNames</i> configuration option is not supported by JAXB
     * and will throw a {@link ParsingException} if specified.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Person person = new Person("Alice", 25);
     * String xml = parser.serialize(person);
     * // Result: <?xml version="1.0" encoding="UTF-8" standalone="yes"?><person><name>Alice</name><age>25</age></person>
     * }</pre>
     *
     * @param obj the object to serialize (may be {@code null}; an empty result is written in that case)
     * @param config the serialization configuration to use (may be {@code null} for default behavior)
     * @return the XML string representation of the serialized object, or an empty string if {@code obj} is {@code null}
     * @throws ParsingException if ignoredPropNames is specified in config or if JAXB marshalling fails
     * @throws RuntimeException if the JAXB context or marshaller for a non-null object cannot be created
     * @throws UncheckedIOException if a JAXB adapter or delegated value writer reports an I/O cause while marshalling the object
     */
    @Override
    public String serialize(final Object obj, final XmlSerConfig config) throws ParsingException, RuntimeException, UncheckedIOException {
        checkSerializationConfig(config);

        if (obj == null) {
            return Strings.EMPTY;
        }

        final BufferedWriter bw = Objectory.createBufferedWriter();

        try {
            write(obj, config, bw);

            return bw.toString();
        } finally {
            Objectory.recycle(bw);
        }
    }

    /**
     * Serializes an object to a file.
     *
     * <p>This method serializes a Java object to XML and writes it to the specified file.
     * The file will be created if it doesn't exist, or overwritten if it does.
     * Missing parent directories are created automatically.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Person person = new Person("Bob", 35);
     * File outputFile = new File("person.xml");
     * parser.serialize(person, null, outputFile);
     * }</pre>
     *
     * @param obj the object to serialize (may be {@code null}; an empty result is written in that case)
     * @param config the serialization configuration to use (may be {@code null} for default behavior)
     * @param output the output file to write to (must not be {@code null})
     * @throws ParsingException if {@code ignoredPropNames} is specified in {@code config}, or if JAXB marshalling fails
     * @throws IllegalArgumentException if {@code output} is null, or {@code output} is a directory
     * @throws UncheckedIOException if creating, opening, writing or closing {@code output} fails, including an I/O cause reported by the
     *         JAXB marshaller
     * @throws RuntimeException if the JAXB context or marshaller for a non-null object cannot be created
     */
    @Override
    public void serialize(final Object obj, final XmlSerConfig config, final File output)
            throws ParsingException, IllegalArgumentException, UncheckedIOException, RuntimeException {
        checkSerializationConfig(config);
        N.checkArgNotNull(output, cs.output);

        try {
            createNewFileIfNotExists(output);

            // JAXB's UTF-8 writer hands the stream 1 KB chunks, so an unbuffered file stream costs one
            // write call per kilobyte; the buffered stream flushes the same bytes 8 KB at a time.
            serializeToOwnedStream(obj, config, IOUtil.newBufferedOutputStream(output));
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Serializes into a stream this parser owns and closes afterwards. Closing a buffered stream writes what it still
     * holds, so a close that follows a failed serialization can fail again (a disk that was full for the marshal is
     * still full): that second failure is attached to the first as a suppressed exception instead of replacing it,
     * which is what closing in a {@code finally} block did. A close failure after a successful serialization is the
     * failure reported. {@link #serialize(Object, XmlSerConfig, File)} must stay the only caller: the tests exercise
     * this method directly, because the class is final and a file stream cannot be made to fail portably.
     *
     * @param obj the object to serialize
     * @param config the serialization configuration, may be {@code null}
     * @param os the stream to write to; it is closed before this method returns or throws
     * @throws IOException if closing {@code os} fails after a successful serialization
     */
    void serializeToOwnedStream(final Object obj, final XmlSerConfig config, final OutputStream os) throws IOException {
        try (os) {
            serialize(obj, config, os);
        }
    }

    /**
     * Serializes an object to an output stream.
     *
     * <p>The stream is not closed after writing, allowing the caller to manage stream
     * lifecycle. The stream will be flushed after serialization. JAXB writes bytes directly
     * to the stream, so the byte encoding matches the encoding declared in the XML prolog.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Person person = new Person("Carol", 28);
     * try (FileOutputStream fos = new FileOutputStream("person.xml")) {
     *     parser.serialize(person, null, fos);
     * }
     * }</pre>
     *
     * @param obj the object to serialize (may be {@code null}; an empty result is written in that case)
     * @param config the serialization configuration to use (may be {@code null} for default behavior)
     * @param output the output stream to write to (must not be {@code null})
     * @throws ParsingException if {@code ignoredPropNames} is specified in {@code config}, or if JAXB marshalling fails
     * @throws IllegalArgumentException if {@code output} is null
     * @throws RuntimeException if the JAXB context or marshaller for a non-null object cannot be created
     * @throws UncheckedIOException if writing XML to {@code output} or flushing it fails, including an I/O cause reported by the JAXB
     *         marshaller
     */
    @Override
    public void serialize(final Object obj, final XmlSerConfig config, final OutputStream output)
            throws ParsingException, IllegalArgumentException, RuntimeException, UncheckedIOException {
        write(obj, config, output);
    }

    /**
     * Serializes an object to a writer.
     *
     * <p>The writer is not closed after writing, allowing the caller to manage writer
     * lifecycle. The writer will be flushed after serialization. The writer is automatically
     * buffered if it's not already a BufferedWriter.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Person person = new Person("Dave", 40);
     * StringWriter sw = new StringWriter();
     * parser.serialize(person, null, sw);
     * String xml = sw.toString();
     * }</pre>
     *
     * @param obj the object to serialize (may be {@code null}; an empty result is written in that case)
     * @param config the serialization configuration to use (may be {@code null} for default behavior)
     * @param output the writer to write to (must not be {@code null})
     * @throws ParsingException if {@code ignoredPropNames} is specified in {@code config}, or if JAXB marshalling fails
     * @throws IllegalArgumentException if {@code output} is null
     * @throws RuntimeException if the JAXB context or marshaller for a non-null object cannot be created
     * @throws UncheckedIOException if writing XML to {@code output} or flushing it fails, including an I/O cause reported by the JAXB
     *         marshaller
     */
    @Override
    public void serialize(final Object obj, final XmlSerConfig config, final Writer output)
            throws ParsingException, IllegalArgumentException, RuntimeException, UncheckedIOException {
        checkSerializationConfig(config);
        N.checkArgNotNull(output, cs.output);

        final boolean isBufferedWriter = IOUtil.isBufferedWriter(output);
        final Writer bw = isBufferedWriter ? output : Objectory.createBufferedWriter(output);
        Throwable primaryFailure = null;

        try {
            write(obj, config, bw);
        } catch (final Throwable e) {
            primaryFailure = e;
            throw e;
        } finally {
            if (!isBufferedWriter) {
                // Keep Objectory.recycle(...) in finally so pooled buffers are never leaked, but attach
                // any secondary flush failure as suppressed instead of masking the primary failure.
                try {
                    Objectory.recycle((BufferedWriter) bw);
                } catch (final Throwable recycleFailure) {
                    if (primaryFailure != null) {
                        // A writer that throws the same exception instance again during cleanup would make addSuppressed throw
                        // IllegalArgumentException ("Self-suppression not permitted") instead of the original failure.
                        if (recycleFailure != primaryFailure) {
                            primaryFailure.addSuppressed(recycleFailure);
                        }
                    } else {
                        throw recycleFailure;
                    }
                }
            }
        }
    }

    /**
     * Internal method to write an object as XML to a writer.
     *
     * <p>This method handles the actual JAXB marshalling process. It creates a
     * JAXB marshaller for the object's class and uses it to convert the object
     * to XML.</p>
     *
     * @param obj the object to serialize
     * @param config the XML serialization configuration (optional)
     * @param output the writer to write to
     * @throws ParsingException if ignoredPropNames is specified in config or if JAXB marshalling fails
     * @throws IllegalArgumentException if {@code output} is null
     * @throws RuntimeException if the JAXB context or marshaller for a non-null object cannot be created
     * @throws UncheckedIOException if writing XML to {@code output} or flushing it fails, including an I/O cause reported by the JAXB
     *         marshaller
     */
    void write(final Object obj, final XmlSerConfig config, final Writer output)
            throws ParsingException, IllegalArgumentException, RuntimeException, UncheckedIOException {
        checkSerializationConfig(config);
        N.checkArgNotNull(output, cs.output);

        if (obj == null) {
            try {
                IOUtil.write(Strings.EMPTY, output);
                output.flush();
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }

            return;
        }

        final Marshaller marshaller = createJaxbMarshaller(obj);

        try {
            marshaller.marshal(obj, output);

            output.flush();
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } catch (final JAXBException e) {
            throw toParsingOrIoException(e);
        }
    }

    /**
     * Writes an object directly to a byte stream. Passing the stream to JAXB is important:
     * adapting it through a platform-default {@link Writer} can produce bytes in one encoding
     * while the XML declaration names another.
     *
     * @param obj the object to serialize
     * @param config the XML serialization configuration (optional)
     * @param output the stream to write to; it is flushed but not closed
     * @throws ParsingException if {@code ignoredPropNames} is specified or JAXB marshalling fails
     * @throws IllegalArgumentException if {@code output} is null
     * @throws RuntimeException if the JAXB context or marshaller for a non-null object cannot be created
     * @throws UncheckedIOException if writing to or flushing the stream fails, including a failure JAXB
     *         reports as a {@code MarshalException}
     */
    void write(final Object obj, final XmlSerConfig config, final OutputStream output)
            throws ParsingException, IllegalArgumentException, RuntimeException, UncheckedIOException {
        checkSerializationConfig(config);
        N.checkArgNotNull(output, cs.output);

        try {
            if (obj != null) {
                final Marshaller marshaller = createJaxbMarshaller(obj);
                marshaller.marshal(obj, output);
            }

            output.flush();
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } catch (final JAXBException e) {
            throw toParsingOrIoException(e);
        }
    }

    /**
     * Maps a JAXB failure to the documented exception: the JAXB runtime wraps a failing stream's
     * {@link IOException} in a {@code MarshalException} (write) or an {@code UnmarshalException} (read),
     * which the serialize and deserialize contracts both promise as {@link UncheckedIOException};
     * every other failure stays a {@link ParsingException}.
     *
     * <p>A {@link CharConversionException} is the exception to that rule. Xerces reports undecodable bytes with
     * {@code MalformedByteSequenceException}, which extends it: nothing failed to arrive, the document itself
     * cannot be decoded, so it is a malformed document and not an I/O failure to retry. Every other XML backend
     * in this package reports the same bytes as a {@link ParsingException}.</p>
     *
     * @param e the JAXB failure
     * @return the exception to throw
     */
    private static RuntimeException toParsingOrIoException(final JAXBException e) {
        final IOException ioe = ExceptionUtil.findCause(e, IOException.class).orElseNull();

        return ioe == null || ioe instanceof CharConversionException ? new ParsingException(e) : new UncheckedIOException(ioe);
    }

    /**
     * Deserializes an XML string to an object of the specified type using JAXB unmarshalling.
     * Delegates to {@link #deserialize(String, XmlDeserConfig, Class)} via {@code targetType.javaType()}.
     *
     * @param <T> the type of the target object
     * @param source the XML string to deserialize; if {@code null} or empty, returns the default value for the target type
     * @param config the deserialization configuration (may be {@code null} for default behavior);
     *        note that {@code ignoredPropNames} is not supported by JAXB
     * @param targetType the {@link Type} descriptor of the object to create
     * @return the deserialized object instance, or the default value for {@code targetType} if {@code source} is {@code null} or empty
     * @throws ParsingException if ignored property names are configured, or JAXB cannot unmarshal the XML into the target class
     * @throws IllegalArgumentException if {@code targetType} is null
     * @throws RuntimeException if the JAXB context or unmarshaller for the target class, or the hardened SAX parser, cannot be created
     * @throws UncheckedIOException if JAXB or a delegated value reader reports an I/O failure while consuming the XML
     */
    @Override
    public <T> T deserialize(final String source, final XmlDeserConfig config, final Type<? extends T> targetType)
            throws ParsingException, IllegalArgumentException, RuntimeException, UncheckedIOException {
        checkDeserializationConfig(config);
        N.checkArgNotNull(targetType, cs.targetType);

        return deserialize(source, config, targetType.javaType());
    }

    /**
     * Deserializes an XML string to an object of the specified class using JAXB unmarshalling.
     * Returns the default value for {@code targetClass} if {@code source} is {@code null} or empty.
     *
     * @param <T> the type of the target object
     * @param source the XML string to deserialize; if {@code null} or empty, returns the default value for the target class
     * @param config the deserialization configuration (may be {@code null} for default behavior);
     *        note that {@code ignoredPropNames} is not supported by JAXB
     * @param targetClass the class of the object to create; must be properly annotated with JAXB annotations
     * @return the deserialized object instance, or the default value for {@code targetClass} if {@code source} is {@code null} or empty
     * @throws ParsingException if ignored property names are configured, or JAXB cannot unmarshal the XML into the target class
     * @throws IllegalArgumentException if {@code targetClass} is null
     * @throws RuntimeException if the JAXB context or unmarshaller for the target class, or the hardened SAX parser, cannot be created
     * @throws UncheckedIOException if JAXB or a delegated value reader reports an I/O failure while consuming the XML
     */
    @Override
    public <T> T deserialize(final String source, final XmlDeserConfig config, final Class<? extends T> targetClass)
            throws ParsingException, IllegalArgumentException, RuntimeException, UncheckedIOException {
        checkDeserializationConfig(config);
        N.checkArgNotNull(targetClass, cs.targetClass);

        if (Strings.isEmpty(source)) {
            return N.defaultValueOf(targetClass);
        }

        return unmarshal(new InputSource(new java.io.StringReader(source)), targetClass);
    }

    /**
     * Deserializes XML content from a file to an object of the specified type using JAXB unmarshalling.
     * Delegates to {@link #deserialize(File, XmlDeserConfig, Class)} via {@code targetType.javaType()}.
     *
     * @param <T> the type of the target object
     * @param source the file containing XML data to deserialize (must not be {@code null} and must exist)
     * @param config the deserialization configuration (may be {@code null} for default behavior)
     * @param targetType the {@link Type} descriptor of the object to create
     * @return the deserialized object instance
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is null, or {@code source} is a directory
     * @throws ParsingException if ignored property names are configured, or JAXB cannot unmarshal the XML into the target class
     * @throws UncheckedIOException if opening, reading or closing {@code source} fails, including an I/O cause reported by JAXB
     * @throws RuntimeException if the JAXB context or unmarshaller for the target class, or the hardened SAX parser, cannot be created
     */
    @Override
    public <T> T deserialize(final File source, final XmlDeserConfig config, final Type<? extends T> targetType)
            throws IllegalArgumentException, ParsingException, UncheckedIOException, RuntimeException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgument(!source.isDirectory(), "source must not be a directory: %s", source);
        checkDeserializationConfig(config);
        N.checkArgNotNull(targetType, cs.targetType);

        return deserialize(source, config, targetType.javaType());
    }

    /**
     * Deserializes XML content from a file to an object of the specified class using JAXB unmarshalling.
     *
     * @param <T> the type of the target object
     * @param source the file containing XML data to deserialize (must not be {@code null} and must exist)
     * @param config the deserialization configuration (may be {@code null} for default behavior);
     *        note that {@code ignoredPropNames} is not supported by JAXB
     * @param targetClass the class of the object to create; must be properly annotated with JAXB annotations
     * @return the deserialized object instance
     * @throws IllegalArgumentException if {@code source} or {@code targetClass} is null, or {@code source} is a directory
     * @throws ParsingException if ignored property names are configured, or JAXB cannot unmarshal the XML into the target class
     * @throws UncheckedIOException if opening, reading or closing {@code source} fails, including an I/O cause reported by JAXB
     * @throws RuntimeException if the JAXB context or unmarshaller for the target class, or the hardened SAX parser, cannot be created
     */
    @Override
    public <T> T deserialize(final File source, final XmlDeserConfig config, final Class<? extends T> targetClass)
            throws IllegalArgumentException, ParsingException, UncheckedIOException, RuntimeException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgument(!source.isDirectory(), "source must not be a directory: %s", source);
        checkDeserializationConfig(config);
        N.checkArgNotNull(targetClass, cs.targetClass);

        // Xerces reads the XML declaration one byte at a time before it switches to 8 KB chunks; on a raw
        // file stream every one of those bytes is a read call, on the buffered stream they come from one fill.
        try (InputStream is = IOUtil.newBufferedInputStream(source)) {
            return deserialize(is, config, targetClass);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Deserializes XML content from an input stream to an object of the specified type using JAXB unmarshalling.
     * Delegates to {@link #deserialize(InputStream, XmlDeserConfig, Class)} via {@code targetType.javaType()}.
     *
     * @param <T> the type of the target object
     * @param source the input stream containing XML data (must not be {@code null}); it is consumed to the end
     *        of the document but not closed, so the caller keeps ownership of the handle
     * @param config the deserialization configuration (may be {@code null} for default behavior)
     * @param targetType the {@link Type} descriptor of the object to create
     * @return the deserialized object instance
     * @throws IllegalArgumentException if {@code source} is null, or {@code targetType} is null
     * @throws ParsingException if ignored property names are configured, or JAXB cannot unmarshal the XML into the target class
     * @throws RuntimeException if the JAXB context or unmarshaller for the target class, or the hardened SAX parser, cannot be created
     * @throws UncheckedIOException if JAXB or a delegated value reader reports an I/O failure while consuming the XML
     */
    @Override
    public <T> T deserialize(final InputStream source, final XmlDeserConfig config, final Type<? extends T> targetType)
            throws IllegalArgumentException, ParsingException, RuntimeException, UncheckedIOException {
        N.checkArgNotNull(source, cs.source);
        checkDeserializationConfig(config);
        N.checkArgNotNull(targetType, cs.targetType);

        return deserialize(source, config, targetType.javaType());
    }

    /**
     * Deserializes XML content from an input stream to an object of the specified class using JAXB unmarshalling.
     *
     * @param <T> the type of the target object
     * @param source the input stream containing XML data (must not be {@code null}); it is consumed to the end
     *        of the document but not closed, so the caller keeps ownership of the handle
     * @param config the deserialization configuration (may be {@code null} for default behavior);
     *        note that {@code ignoredPropNames} is not supported by JAXB
     * @param targetClass the class of the object to create; must be properly annotated with JAXB annotations
     * @return the deserialized object instance
     * @throws IllegalArgumentException if {@code source} is null, or {@code targetClass} is null
     * @throws ParsingException if ignored property names are configured, or JAXB cannot unmarshal the XML into the target class
     * @throws RuntimeException if the JAXB context or unmarshaller for the target class, or the hardened SAX parser, cannot be created
     * @throws UncheckedIOException if JAXB or a delegated value reader reports an I/O failure while consuming the XML
     */
    @Override
    public <T> T deserialize(final InputStream source, final XmlDeserConfig config, final Class<? extends T> targetClass)
            throws IllegalArgumentException, ParsingException, RuntimeException, UncheckedIOException {
        N.checkArgNotNull(source, cs.source);
        checkDeserializationConfig(config);
        N.checkArgNotNull(targetClass, cs.targetClass);

        return read(source, config, targetClass);
    }

    /**
     * Deserializes XML content from a reader to an object of the specified type using JAXB unmarshalling.
     * Delegates to {@link #deserialize(Reader, XmlDeserConfig, Class)} via {@code targetType.javaType()}.
     *
     * @param <T> the type of the target object
     * @param source the reader containing XML data (must not be {@code null}); it is consumed to the end of
     *        the document but not closed, so the caller keeps ownership of the handle
     * @param config the deserialization configuration (may be {@code null} for default behavior)
     * @param targetType the {@link Type} descriptor of the object to create
     * @return the deserialized object instance
     * @throws IllegalArgumentException if {@code source} is null, or {@code targetType} is null
     * @throws ParsingException if ignored property names are configured, or JAXB cannot unmarshal the XML into the target class
     * @throws RuntimeException if the JAXB context or unmarshaller for the target class, or the hardened SAX parser, cannot be created
     * @throws UncheckedIOException if JAXB or a delegated value reader reports an I/O failure while consuming the XML
     */
    @Override
    public <T> T deserialize(final Reader source, final XmlDeserConfig config, final Type<? extends T> targetType)
            throws IllegalArgumentException, ParsingException, RuntimeException, UncheckedIOException {
        N.checkArgNotNull(source, cs.source);
        checkDeserializationConfig(config);
        N.checkArgNotNull(targetType, cs.targetType);

        return deserialize(source, config, targetType.javaType());
    }

    /**
     * Deserializes XML content from a reader to an object of the specified class using JAXB unmarshalling.
     *
     * @param <T> the type of the target object
     * @param source the reader containing XML data (must not be {@code null}); it is consumed to the end of
     *        the document but not closed, so the caller keeps ownership of the handle
     * @param config the deserialization configuration (may be {@code null} for default behavior);
     *        note that {@code ignoredPropNames} is not supported by JAXB
     * @param targetClass the class of the object to create; must be properly annotated with JAXB annotations
     * @return the deserialized object instance
     * @throws IllegalArgumentException if {@code source} is null, or {@code targetClass} is null
     * @throws ParsingException if ignored property names are configured, or JAXB cannot unmarshal the XML into the target class
     * @throws RuntimeException if the JAXB context or unmarshaller for the target class, or the hardened SAX parser, cannot be created
     * @throws UncheckedIOException if JAXB or a delegated value reader reports an I/O failure while consuming the XML
     */
    @Override
    public <T> T deserialize(final Reader source, final XmlDeserConfig config, final Class<? extends T> targetClass)
            throws IllegalArgumentException, ParsingException, RuntimeException, UncheckedIOException {
        N.checkArgNotNull(source, cs.source);
        checkDeserializationConfig(config);
        N.checkArgNotNull(targetClass, cs.targetClass);

        return read(source, config, targetClass);
    }

    /**
     * Deserialization from a DOM {@link Node} is not supported by this JAXB-based parser.
     *
     * @param <T> the type of the target object
     * @param source the DOM node (not used)
     * @param config the deserialization configuration (not used)
     * @param targetType the target type (not used)
     * @return never returns normally
     * @throws UnsupportedOperationException always
     */
    @Override
    public <T> T deserialize(final Node source, final XmlDeserConfig config, final Type<? extends T> targetType) throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    /**
     * Deserialization from a DOM {@link Node} is not supported by this JAXB-based parser.
     *
     * @param <T> the type of the target object
     * @param source the DOM node (not used)
     * @param config the deserialization configuration (not used)
     * @param targetClass the target class (not used)
     * @return never returns normally
     * @throws UnsupportedOperationException always
     */
    @Override
    public <T> T deserialize(final Node source, final XmlDeserConfig config, final Class<? extends T> targetClass) throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    /**
     * Internal method to read XML from an input stream and unmarshal it to an object.
     *
     * <p>This method handles the actual JAXB unmarshalling process. It creates a
     * JAXB unmarshaller for the target class and uses it to convert XML to
     * a Java object.</p>
     *
     * <p>Note: The <i>ignoredPropNames</i> configuration option is not supported by JAXB
     * and will throw a {@link ParsingException} if specified.</p>
     *
     * @param <T> the type of the object to deserialize to
     * @param source the input stream containing XML data; consumed to the end of the document, not closed
     * @param config the XML deserialization configuration (optional)
     * @param targetClass the class of the object to create
     * @return the deserialized object
     * @throws IllegalArgumentException if {@code source} is null, or {@code targetClass} is null
     * @throws ParsingException if ignored property names are configured, or JAXB cannot unmarshal the XML into the target class
     * @throws RuntimeException if the JAXB context or unmarshaller for the target class, or the hardened SAX parser, cannot be created
     * @throws UncheckedIOException if JAXB or a delegated value reader reports an I/O failure while consuming the XML
     */
    <T> T read(final InputStream source, final XmlDeserConfig config, final Class<? extends T> targetClass)
            throws IllegalArgumentException, ParsingException, RuntimeException, UncheckedIOException {
        N.checkArgNotNull(source, cs.source);
        checkDeserializationConfig(config);
        N.checkArgNotNull(targetClass, cs.targetClass);

        // Wrap in a SAXSource backed by the hardened SAXParser so JAXB doesn't fall back to
        // its own internal SAX factory. Without this wrap, attacker-controlled XML can read
        // local files, do SSRF, or trigger entity-expansion denial of service.
        // Xerces closes the InputSource's stream at end of document (and on a parse failure);
        // the documented contract leaves the caller's stream open, so hand it a non-closing view.
        return unmarshal(new InputSource(nonClosingInputStream(source)), targetClass);
    }

    /**
     * Internal method to read XML from a reader and unmarshal it to an object.
     *
     * <p>This method handles the actual JAXB unmarshalling process. It creates a
     * JAXB unmarshaller for the target class and uses it to convert XML to
     * a Java object.</p>
     *
     * <p>Note: The <i>ignoredPropNames</i> configuration option is not supported by JAXB
     * and will throw a {@link ParsingException} if specified.</p>
     *
     * @param <T> the type of the object to deserialize to
     * @param source the reader containing XML data; consumed to the end of the document, not closed
     * @param config the XML deserialization configuration (optional)
     * @param targetClass the class of the object to create
     * @return the deserialized object
     * @throws IllegalArgumentException if {@code source} is null, or {@code targetClass} is null
     * @throws ParsingException if ignored property names are configured, or JAXB cannot unmarshal the XML into the target class
     * @throws RuntimeException if the JAXB context or unmarshaller for the target class, or the hardened SAX parser, cannot be created
     * @throws UncheckedIOException if JAXB or a delegated value reader reports an I/O failure while consuming the XML
     */
    <T> T read(final Reader source, final XmlDeserConfig config, final Class<? extends T> targetClass)
            throws IllegalArgumentException, ParsingException, RuntimeException, UncheckedIOException {
        N.checkArgNotNull(source, cs.source);
        checkDeserializationConfig(config);
        N.checkArgNotNull(targetClass, cs.targetClass);

        // See InputStream overload above for the XXE and the non-closing rationale.
        return unmarshal(new InputSource(nonClosingReader(source)), targetClass);
    }

    /**
     * Returns a view of {@code input} whose {@code close()} does nothing, so the SAX parser behind JAXB,
     * which closes its source at end of document, leaves the caller's stream open as documented.
     *
     * <p>Deliberately a private copy rather than a call into {@code AvroParser}: Avro and JAXB are
     * independent optional dependencies, so reaching into the Avro parser would make this method fail with
     * {@code NoClassDefFoundError} on a classpath that has JAXB but no Avro.</p>
     *
     * @param input the caller's stream
     * @return a stream over {@code input} that ignores {@code close()}
     */
    private static InputStream nonClosingInputStream(final InputStream input) {
        return new FilterInputStream(input) {
            @Override
            public void close() {
                // no-op: caller owns the source stream lifecycle
            }
        };
    }

    /**
     * Returns a view of {@code reader} whose {@code close()} does nothing; the Reader twin of
     * {@link #nonClosingInputStream(InputStream)}.
     *
     * @param reader the caller's reader
     * @return a reader over {@code reader} that ignores {@code close()}
     */
    private static Reader nonClosingReader(final Reader reader) {
        return new FilterReader(reader) {
            @Override
            public void close() {
                // no-op: caller owns the source reader lifecycle
            }
        };
    }

    /**
     * Creates the marshaller for a non-null value. Context and marshaller creation failures surface as the
     * {@link RuntimeException} that {@link XmlUtil#createMarshaller(Class)} throws, with or without a bound registry.
     *
     * @param obj the value to marshal
     * @return a marshaller bound to the value's model, its registries and, for a {@link JAXBElement}, its declared type
     * @throws RuntimeException if the JAXB context or marshaller cannot be created
     */
    private static Marshaller createJaxbMarshaller(final Object obj) throws RuntimeException {
        if (obj instanceof JAXBElement<?> element) {
            final Class<?> declared = element.getDeclaredType();
            return JaxbBinding.of(declared).createMarshaller(element.getValue() == null ? declared : element.getValue().getClass());
        }
        return JaxbBinding.of(obj.getClass()).createMarshaller();
    }

    /**
     * Unmarshals the given input with an XMLReader obtained from the
     * already-hardened {@code SAXParserFactory} held by {@link XmlUtil} (FEATURE_SECURE_PROCESSING,
     * disallow-doctype-decl, external-general/parameter-entities=false, no-load-external-dtd).
     * The parser is handed back to {@link XmlUtil} after the synchronous JAXB call, also when it fails: JAXB parses
     * through the pooled parser's {@link SAXParser#getXMLReader() XMLReader} view, which records a failed parse, so a
     * parser that failed is discarded rather than pooled (see {@link XmlUtil#recycleSAXParser(SAXParser)}).
     *
     * @param <T> the target type
     * @param is the input source containing the XML payload
     * @param targetClass the expected target class
     * @return the unmarshalled value
     * @throws RuntimeException if the hardened SAX parser cannot be created because its configuration is invalid, or the JAXB
     *         context or unmarshaller cannot be created (the same exception {@link XmlUtil#createUnmarshaller(Class)} throws)
     * @throws ParsingException if a hardened SAX parser or XMLReader cannot be obtained, JAXB unmarshalling fails,
     *         or the unmarshalled root object is not assignable to {@code targetClass}
     * @throws UncheckedIOException if reading the source fails, including a failure JAXB reports as an
     *         {@code UnmarshalException}
     */
    @SuppressWarnings("unchecked")
    private static <T> T unmarshal(final InputSource is, final Class<? extends T> targetClass) throws RuntimeException, ParsingException, UncheckedIOException {
        SAXParser sp = null;

        try {
            sp = XmlUtil.createSAXParser();
            Object result = JaxbBinding.of(targetClass).unmarshal(new SAXSource(sp.getXMLReader(), is));
            // Bug fix: the unmarshalled object used to be returned through an unchecked cast. A root declared through
            // an ObjectFactory (@XmlElementDecl) arrives wrapped in a JAXBElement, and a document whose root maps to
            // another class of the context arrives as that class; both escaped as a ClassCastException at the
            // caller's assignment. The wrapper is now unwrapped (unless a JAXBElement was requested) and a root of
            // the wrong type is rejected here with a ParsingException.
            if (result instanceof JAXBElement<?> el && !JAXBElement.class.isAssignableFrom(targetClass)) {
                result = el.getValue();
            }
            if (result != null && !ClassUtil.wrap(targetClass).isInstance(result)) {
                throw new ParsingException("Cannot unmarshal XML root element of type " + result.getClass().getName() + " into " + targetClass.getName());
            }
            return (T) result;
        } catch (final SAXException e) {
            // Only obtaining the XMLReader reports a SAXException here; parse failures arrive as an UnmarshalException.
            throw new ParsingException(e);
        } catch (final JAXBException e) {
            // A failing source surfaces as an UnmarshalException wrapping the IOException, on the registry path and the
            // plain path alike; the deserialize contracts promise UncheckedIOException for that, exactly as the marshal
            // side does. Undecodable bytes (a CharConversionException) remain a ParsingException.
            throw toParsingOrIoException(e);
        } finally {
            // A failed parse was recorded by the reader view; recycling then discards the parser instead of pooling it.
            XmlUtil.recycleSAXParser(sp);
        }
    }

    /**
     * Rejects the serialization option that JAXB cannot honor. This check intentionally runs
     * before null short-circuits and before file destinations are opened.
     *
     * @param config the serialization configuration, or {@code null}
     * @throws ParsingException if ignored property names are configured
     */
    private void checkSerializationConfig(final XmlSerConfig config) throws ParsingException {
        if (hasIgnoredPropNames(check(config))) {
            throw new ParsingException("'ignoredPropNames' is not supported");
        }
    }

    /**
     * Resolves the effective deserialization configuration and rejects the option JAXB cannot honor.
     * This must run before empty-input short-circuits as well as before unmarshalling.
     *
     * @param config the per-call configuration, or {@code null} to use this parser's default
     * @throws ParsingException if ignored property names are configured
     */
    private void checkDeserializationConfig(final XmlDeserConfig config) throws ParsingException {
        final XmlDeserConfig configToUse = check(config);

        if (hasIgnoredPropNames(configToUse)) {
            throw new ParsingException("'ignoredPropNames' is not supported");
        }
    }

    private static boolean hasIgnoredPropNames(final ParserConfig<?> config) {
        final var ignoredMap = config.getIgnoredPropNames();
        if (N.isEmpty(ignoredMap)) {
            return false;
        }
        for (final var names : ignoredMap.values()) {
            if (N.notEmpty(names)) {
                return true;
            }
        }
        return false;
    }
}
