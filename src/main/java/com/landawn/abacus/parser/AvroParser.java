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

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Array;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.apache.avro.Schema;
import org.apache.avro.Schema.Field;
import org.apache.avro.file.DataFileStream;
import org.apache.avro.file.DataFileWriter;
import org.apache.avro.generic.GenericData;
import org.apache.avro.generic.GenericData.Record;
import org.apache.avro.generic.GenericDatumReader;
import org.apache.avro.generic.GenericDatumWriter;
import org.apache.avro.generic.GenericEnumSymbol;
import org.apache.avro.generic.GenericFixed;
import org.apache.avro.generic.GenericRecord;
import org.apache.avro.io.DatumReader;
import org.apache.avro.io.DatumWriter;
import org.apache.avro.io.Encoder;
import org.apache.avro.specific.SpecificDatumReader;
import org.apache.avro.specific.SpecificDatumWriter;
import org.apache.avro.specific.SpecificRecord;
import org.apache.avro.util.ClassSecurityValidator;

import com.landawn.abacus.annotation.JsonXmlField;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.parser.ParserUtil.BeanInfo;
import com.landawn.abacus.parser.ParserUtil.PropInfo;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.ByteArrayOutputStream;
import com.landawn.abacus.util.IOUtil;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.cs;

/**
 * Parser implementation for Apache Avro format serialization and deserialization.
 *
 * <p>This parser handles Avro data serialization with special encoding rules:</p>
 * <ul>
 *   <li>Content is Base64 encoded when output is a String (via {@link #serialize(Object, AvroSerConfig)})</li>
 *   <li>Content is NOT Base64 encoded when output is File or OutputStream (raw binary, for performance)</li>
 *   <li>Input must be Base64 encoded when source is a String</li>
 *   <li>Input must NOT be Base64 encoded when source is File or InputStream</li>
 *   <li>Writer output and Reader input are not supported and throw {@link UnsupportedOperationException}</li>
 * </ul>
 *
 * <p>The reason for not encoding content with Base64 for File/OutputStream is to provide
 * a higher performance solution for binary data handling.</p>
 *
 * <p>Collection targets use the requested collection implementation and recursively convert
 * declared/configured element types, including nested collections and maps. Untyped Object values
 * retain their Avro representations. An array datum supplies the collection contents (only the first
 * array datum is read); record datums supply successive collection elements. A configured element
 * type overrides the outer declared element type. Scalar conversions use the target Type's range checks.
 * A Map target reads a record datum by field name, or the map datum written under a root {@code map} schema,
 * whose keys and values are converted to the declared key/value types (untyped keys and values keep their Avro
 * representations, for example {@code Utf8} keys). Any other datum for a bean or Map target, such as an array
 * datum, is rejected with {@code IllegalArgumentException}. A schema field without a matching bean property is skipped while the inherited
 * {@code ignoreUnmatchedProperty} option is enabled (the default) and rejected with a
 * {@link ParsingException} otherwise. A schema field naming a read-only bean property (one with no write path, such
 * as a computed getter, whose value serialization does write) is skipped, as the JSON and XML parsers skip it - unless
 * its field is annotated {@code @JsonXmlField(direction = DESERIALIZE_ONLY)}: that property is not serialize-only, so a
 * schema field naming it is rejected with an {@code IllegalArgumentException} (it has nothing to write the value to).</p>
 *
 * <p>Serialization applies the same Type range checks to {@code Number} values written to {@code int} and
 * {@code long} fields, array items and map values: {@code Integer}/{@code Short}/{@code Byte} (and {@code Long}
 * for a {@code long} field) are written as they are, any other {@code Number} is converted through the target
 * Type, so a {@code Long} of 5,000,000,000 for an {@code int} field fails with {@code ArithmeticException} and a
 * floating-point or decimal value such as {@code 3.7} fails with {@code NumberFormatException} instead of being
 * silently truncated. {@code double} values written to a {@code float} field are narrowed without a range check
 * (an out-of-range value becomes infinity), as on the read side. Non-{@code Number} values such as a
 * {@code String} for an {@code int} field are still rejected by Avro. Java {@code Enum} constants and symbol
 * names are converted to Avro enum symbols for {@code enum} fields; an undefined symbol fails with
 * {@code IllegalArgumentException}. A {@code byte[]} value is written to a {@code bytes} field, or to a {@code fixed}
 * field when its length is exactly the fixed size (otherwise {@code IllegalArgumentException}); a {@code bytes} or
 * {@code fixed} datum is read back into a {@code byte[]} property, element or map value. Java object and primitive arrays
 * such as {@code String[]} or {@code int[]} (and {@code byte[]} for an {@code array} schema) are written to an {@code array}
 * field like a collection of their elements, and an {@code array} datum is read into an array-typed property, element or map
 * value as an array of its component type, converting each item like a collection element (a null item leaves the default,
 * such as {@code 0}, in a primitive array; an Avro {@code bytes} item read into a primitive numeric
 * or wrapper component such as {@code int[]} or {@code Long[]} fails with {@code NumberFormatException}).
 * Bean properties and map keys that are not fields of the record schema (as well as excess positional elements when
 * serializing a {@code Collection} onto a record schema) are rejected by default, including null-valued properties and
 * keys; {@link AvroSerConfig#setIgnoreUnknownFields(boolean) setIgnoreUnknownFields(true)} explicitly enables
 * projection that discards those unknown fields and excess positional elements, including in nested records. A map key names its field by
 * its {@code toString()} text, as Avro's own map writer writes map keys, so an Avro {@code Utf8} key or an enum constant
 * can name a field. For both records and map datums, distinct key texts are preserved even when the Java keys compare
 * equal. When several keys have the same text, the value of the last one iterated is written. Avro rejects a null key
 * in a map datum. An enum key is matched by {@code toString()} while an enum value in an {@code enum} field is converted by
 * {@code name()}, so the two differ for an enum that overrides {@code toString()}: the key {@code ChronoUnit.DAYS}
 * names a field {@code Days}, not {@code DAYS}, whereas the value {@code ChronoUnit.DAYS} is written as the symbol
 * {@code DAYS}.</p>
 *
 * <p>For serialization with a supplied schema, a collection under a record schema writes zero or
 * more record datums; an array schema writes exactly one array datum, including for an empty collection.
 * Nested beans/maps/collections/arrays are converted using their field, value and element schemas.
 * When a {@link GenericRecord} uses a different schema, the writer looks up the requested fields
 * by name so reordering fields preserves their values. This also applies to nested records. Nullable
 * unions with one non-null branch use that branch; other unions use Avro's datum-based resolution.
 * An explicit array schema is honored for SpecificRecord collections; otherwise their record schema
 * is inferred as before. Without an explicit array schema, inferred SpecificRecord collections must
 * contain one record class and no null elements. A recursive schema may describe a tree.
 * Cycles encountered while converting a Java bean, map or positional collection to a record
 * cause an {@link IllegalArgumentException}. Shared subtrees are written at each occurrence.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // With SpecificRecord
 * User user = new User("John", 30);
 * AvroParser parser = new AvroParser();
 *
 * // Serialize to file (not Base64 encoded)
 * parser.serialize(user, new File("user.avro"));
 *
 * // Serialize to string (Base64 encoded)
 * String encoded = parser.serialize(user);
 *
 * // With generic records and schema
 * Schema schema = new Schema.Parser().parse(schemaJson);
 * AvroSerConfig config = new AvroSerConfig().setSchema(schema);
 *
 * Map<String, Object> data = Map.of("name", "John", "age", 30);
 * parser.serialize(data, config, outputStream);
 * }</pre>
 *
 * @see AvroSerConfig
 * @see AvroDeserConfig
 * @see ParserFactory#createAvroParser()
 */
public final class AvroParser extends AbstractParser<AvroSerConfig, AvroDeserConfig> {

    private static final Object AVRO_CLASS_TRUST_LOCK = new Object();

    // Record/enum/fixed classes referenced by each SpecificRecord class's reader schema, collected on first use by
    // trustSpecificSchemaTypes. Values use JDK-only types and WeakReference so entries never pin classes or loaders.
    private static final ClassValue<java.util.concurrent.atomic.AtomicReference<List<java.lang.ref.WeakReference<Class<?>>>>> SPECIFIC_SCHEMA_TYPES = new ClassValue<>() {
        @Override
        protected java.util.concurrent.atomic.AtomicReference<List<java.lang.ref.WeakReference<Class<?>>>> computeValue(final Class<?> type) {
            return new java.util.concurrent.atomic.AtomicReference<>();
        }
    };

    /**
     * Constructs a new AvroParser instance.
     * This parser can be used to serialize and deserialize objects to/from Apache Avro format.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * AvroParser parser = new AvroParser();  // creates a ready-to-use parser
     *
     * Schema schema = new Schema.Parser().parse(schemaJson);
     * AvroSerConfig config = new AvroSerConfig().setSchema(schema);
     * Map<String, Object> data = Map.of("name", "John", "age", 30);
     * String encoded = parser.serialize(data, config);  // returns a Base64 encoded string
     * }</pre>
     *
     */
    public AvroParser() {
        // Default constructor
    }

    /**
     * Serializes an object to a Base64 encoded string representation.
     *
     * <p>This method converts the object to Avro binary format, then encodes the result
     * as a Base64 string suitable for text-based transmission. The output is Base64 encoded
     * to make it suitable for text-based storage and transmission.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 30);
     * AvroSerConfig config = new AvroSerConfig()
     *     .setSchema(User.getClassSchema());
     * String base64Encoded = parser.serialize(user, config);
     * }</pre>
     *
     * @param obj the object to serialize (may be {@code null}; serializes nothing in that case)
     * @param config the serialization configuration to use (must contain a schema unless {@code obj} is a
     *        {@code SpecificRecord} or a collection of {@code SpecificRecord}s)
     * @return the Base64 encoded string representation of the serialized object, or an empty string if
     *         {@code obj} is {@code null}
     * @throws IllegalArgumentException if a required schema is missing, the source type is unsupported, an
     *         inferred {@code SpecificRecord} collection contains nulls or more than one record class, or an
     *         enum value is not one of the schema's symbols, or a {@code byte[]} length differs from its {@code fixed} field's size,
     *         or a bean property or map key is not a field of its record schema and unknown fields are not ignored,
     *         or a circular reference is encountered while converting a recursive record.
     * @throws ArithmeticException if a {@code Number} does not fit an {@code int}/{@code long} field
     * @throws NumberFormatException if a floating-point or decimal {@code Number} is written to an {@code int}/{@code long} field
     */
    @Override
    public String serialize(final Object obj, final AvroSerConfig config) throws IllegalArgumentException, ArithmeticException, NumberFormatException {
        if (obj == null) {
            return Strings.EMPTY;
        }

        final ByteArrayOutputStream os = Objectory.createByteArrayOutputStream();

        try {
            serialize(obj, config, os);

            return BinaryParserSupport.encodeBase64(os);
        } finally {
            Objectory.recycle(os);
        }
    }

    /**
     * Serializes an object to a file with raw binary content (NOT Base64 encoded).
     *
     * <p>The file will be created if it doesn't exist, or overwritten if it does.
     * Missing parent directories are created automatically. The content
     * is written in raw binary format without Base64 encoding for optimal performance.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<User> users = List.of(
     *     new User("John", 30),
     *     new User("Jane", 25)
     * );
     * // SpecificRecord collections carry their own schema, so no config is required.
     * parser.serialize(users, null, new File("users.avro"));
     * }</pre>
     *
     * <p><b>Implementation note:</b> The source type and required schema are validated before the
     * destination is opened, so these validation failures do not truncate an existing file.</p>
     *
     * @param obj the object to serialize (may be {@code null}; serializes nothing in that case)
     * @param config the serialization configuration to use (may be {@code null} for default behavior)
     * @param output the output file to write to (must not be {@code null})
     * @throws IllegalArgumentException if a required schema is missing, the source type is unsupported, an
     *         inferred {@code SpecificRecord} collection contains nulls or more than one record class, or an
     *         enum value is not one of the schema's symbols, or a {@code byte[]} length differs from its {@code fixed} field's size,
     *         or a bean property or map key is not a field of its record schema and unknown fields are not ignored,
     *         or a circular reference is encountered while converting a recursive record;
     *         or {@code output} is {@code null} or a directory.
     * @throws UncheckedIOException if creating or opening the output file, writing the Avro container, or flushing the output fails.
     * @throws ArithmeticException if a {@code Number} does not fit an {@code int}/{@code long} field
     * @throws NumberFormatException if a floating-point or decimal {@code Number} is written to an {@code int}/{@code long} field
     */
    @Override
    public void serialize(final Object obj, final AvroSerConfig config, final File output)
            throws IllegalArgumentException, UncheckedIOException, ArithmeticException, NumberFormatException {
        final WritePlan plan = validateSerialization(obj, config);
        N.checkArgNotNull(output, cs.output);

        try {
            createNewFileIfNotExists(output);

            try (OutputStream os = IOUtil.newFileOutputStream(output)) {
                serializeValidated(obj, os, plan);
            }
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Serializes an object to an output stream with raw binary content (NOT Base64 encoded).
     *
     * <p>The stream is not closed after writing, allowing the caller to manage stream
     * lifecycle. The stream will be flushed after serialization. The content is written
     * in raw binary format without Base64 encoding for optimal performance.</p>
     *
     * <p>This method supports:</p>
     * <ul>
     *   <li>SpecificRecord instances (Avro generated classes)</li>
     *   <li>Collections of SpecificRecord</li>
     *   <li>GenericRecord instances (requires schema in config)</li>
     *   <li>Regular Java beans and Maps (requires schema in config)</li>
     * </ul>
     *
     * <p>For beans and Maps, properties or keys that are not fields of the record schema are rejected unless
     * {@link AvroSerConfig#setIgnoreUnknownFields(boolean) setIgnoreUnknownFields(true)} enables projection.
     * {@code Number} values for {@code int}/{@code long} fields are range-checked (see the class
     * documentation) and Java {@code Enum} constants or symbol names are converted for {@code enum} fields.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // With SpecificRecord
     * User user = new User("John", 30);
     * try (OutputStream os = new FileOutputStream("user.avro")) {
     *     parser.serialize(user, null, os);
     * }
     *
     * // With regular bean and schema
     * Person person = new Person("John", 30);
     * AvroSerConfig config = new AvroSerConfig()
     *     .setSchema(personSchema);
     * parser.serialize(person, config, outputStream);
     * }</pre>
     *
     * @param obj the object to serialize (may be {@code null}; serializes nothing in that case)
     * @param config the serialization configuration to use (may be {@code null} for default behavior)
     * @param output the output stream to write to; may be {@code null} only when {@code obj} is {@code null}
     * @throws IllegalArgumentException if a required schema is missing, the source type is unsupported, an
     *         inferred {@code SpecificRecord} collection contains nulls or more than one record class, or an
     *         enum value is not one of the schema's symbols, or a {@code byte[]} length differs from its {@code fixed} field's size,
     *         or a bean property or map key is not a field of its record schema and unknown fields are not ignored,
     *         or a circular reference is encountered while converting a recursive record;
     *         or {@code obj} is non-null and {@code output} is {@code null}.
     * @throws UncheckedIOException if writing the Avro container header or records, or flushing the output fails.
     * @throws ArithmeticException if a {@code Number} does not fit an {@code int}/{@code long} field
     * @throws NumberFormatException if a floating-point or decimal {@code Number} is written to an {@code int}/{@code long} field
     */
    @SuppressFBWarnings
    @Override
    public void serialize(final Object obj, final AvroSerConfig config, final OutputStream output)
            throws IllegalArgumentException, UncheckedIOException, ArithmeticException, NumberFormatException {
        serializeValidated(obj, InternalUtil.checkedOutput(output), validateSerialization(obj, config));
    }

    @SuppressFBWarnings
    private void serializeValidated(final Object obj, final OutputStream output, final WritePlan plan)
            throws IllegalArgumentException, UncheckedIOException, ArithmeticException, NumberFormatException {
        if (obj == null) {
            if (output != null) {
                try {
                    output.flush();
                } catch (final IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
            return;
        }

        N.checkArgNotNull(output, cs.output);

        final OutputStream targetOutput = nonClosingOutputStream(output);
        final Schema schema = plan.schema;
        final SpecificRecord specificRecord = plan.specificRecord;

        if (specificRecord != null) {
            final DatumWriter<SpecificRecord> datumWriter = new SpecificDatumWriter<>((Class<SpecificRecord>) specificRecord.getClass());

            try (final DataFileWriter<SpecificRecord> dataFileWriter = new DataFileWriter<>(datumWriter).create(schema, targetOutput)) {
                if (obj == specificRecord) {
                    dataFileWriter.append(specificRecord);
                } else {
                    for (final SpecificRecord e : (Collection<SpecificRecord>) obj) {
                        dataFileWriter.append(e);
                    }
                }
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }
        } else {
            final DatumWriter<Object> datumWriter = new FieldNameDatumWriter(schema);

            try (final DataFileWriter<Object> dataFileWriter = new DataFileWriter<>(datumWriter).create(schema, targetOutput)) {
                // The file schema fixes the datum shape even when there are no elements to inspect.
                // A record batch must apply the unknown-field policy to every record, not just its first element.
                if (obj instanceof Collection<?> collection && schema.getType() == Schema.Type.RECORD) {
                    for (final Object element : collection) {
                        dataFileWriter.append(toAvroDatum(element, schema, plan.ignoreUnknownFields, null));
                    }
                } else {
                    dataFileWriter.append(toAvroDatum(obj, schema, plan.ignoreUnknownFields, null));
                }
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    // GenericDatumWriter reads each field by the writer schema's position. A supplied record can have the
    // same names at different positions, even inside another record whose own schema matches exactly.
    private static final class FieldNameDatumWriter extends GenericDatumWriter<Object> {
        FieldNameDatumWriter(final Schema schema) {
            super(schema);
        }

        @Override
        protected void writeRecord(final Schema schema, final Object datum, final Encoder out) throws IOException {
            if (datum instanceof GenericRecord record && !schema.equals(record.getSchema())) {
                final Record aligned = new Record(schema);
                for (final Field field : schema.getFields()) {
                    aligned.put(field.pos(), record.get(field.name()));
                }
                super.writeRecord(schema, aligned, out);
            } else {
                super.writeRecord(schema, datum, out);
            }
        }
    }

    // Use exactly the schema validated before opening a file for every datum in the batch.
    private record WritePlan(Schema schema, SpecificRecord specificRecord, boolean ignoreUnknownFields) {
    }

    /**
     * Validates failures that can be detected without writing an Avro container header. Keeping
     * this check separate allows file overloads to preserve an existing destination on invalid input.
     *
     * @param obj the source object, or {@code null}
     * @param config the serialization configuration, or {@code null}
     * @return the schema and writer settings, or {@code null} for empty output
     * @throws IllegalArgumentException if a required schema is missing, the source type is unsupported, or an
     *         inferred {@code SpecificRecord} collection is heterogeneous.
     */
    private static WritePlan validateSerialization(final Object obj, final AvroSerConfig config) throws IllegalArgumentException {
        if (obj == null) {
            return null;
        }
        if (obj instanceof SpecificRecord record) {
            return new WritePlan(record.getSchema(), record, false);
        }

        final Type<Object> type = Type.of(obj.getClass());
        final Schema schema = config == null ? null : config.getSchema();

        if (type.isCollection() && (schema == null || schema.getType() != Schema.Type.ARRAY) && !((Collection<?>) obj).isEmpty()
                && ((Collection<?>) obj).iterator().next() instanceof SpecificRecord first) {
            for (final Object element : (Collection<?>) obj) {
                if (!(element instanceof SpecificRecord) || element.getClass() != first.getClass()) {
                    throw new IllegalArgumentException("A SpecificRecord collection must contain only one record type");
                }
            }

            return new WritePlan(first.getSchema(), first, false);
        }

        if (schema == null) {
            throw new IllegalArgumentException("Schema is not specified");
        }

        if (!(obj instanceof GenericRecord) && !type.isBean() && !type.isMap() && !type.isCollection()) {
            throw new IllegalArgumentException("Unsupported type: " + type.name());
        }

        return new WritePlan(schema, null, config.isIgnoreUnknownFields());
    }

    private static final Type<Integer> INT_TYPE = Type.of(int.class);

    private static final Type<Long> LONG_TYPE = Type.of(long.class);

    // Recursive Avro schemas can only refer back to named types. Track records along the active
    // path, pairing source identity with schema identity so finite projections remain valid.
    private record RecordPath(Object value, Schema schema, RecordPath parent) {
        RecordPath {
            for (RecordPath node = parent; node != null; node = node.parent) {
                if (node.value == value && node.schema == schema) {
                    throw new IllegalArgumentException("Circular reference in Avro record " + schema.getFullName());
                }
            }
        }
    }

    /**
     * Converts nested Java containers (including Java arrays for an {@code array} schema) according to their datum schema, range-checks {@code Number} values for
     * {@code int}/{@code long} schemas with the same {@link Type} conversion the read side uses, and converts
     * enum values to Avro symbols and {@code byte[]} values to the {@code ByteBuffer}/{@code GenericFixed} a {@code bytes}/{@code fixed}
     * schema requires.
     * Other scalar validation is left to Avro.
     *
     * @param value the Java value, or {@code null}
     * @param schema the schema for this value
     * @param ignoreUnknownFields whether bean/map fields outside a record schema may be discarded, at every nesting level
     * @param path records being converted, or {@code null} at the root
     * @return a datum with schema-shaped containers, or {@code null} for a null value
     * @throws ArithmeticException if a {@code Number} does not fit an {@code int}/{@code long} schema
     * @throws NumberFormatException if a numeric value's string representation cannot be parsed as an integer for its
     *         Avro {@code int} or {@code long} schema
     * @throws IllegalArgumentException if an enum value is not one of the schema's symbols, a {@code byte[]} length differs from its
     *         {@code fixed} schema's size, or converting a nested record encounters an unsupported type, an unknown field when not ignored,
     *         or a circular reference
     */
    private Object toAvroDatum(final Object value, final Schema schema, final boolean ignoreUnknownFields, final RecordPath path)
            throws ArithmeticException, NumberFormatException, IllegalArgumentException {
        if (value == null) {
            return null;
        }
        // Forward the caller's projection policy through every container/union branch. It only controls
        // unknown record fields; declared fields still undergo their normal conversion and validation.
        switch (schema.getType()) {
            case INT:
                // GenericDatumWriter narrows with Number.intValue() and never range-checks, so a Long/Double/
                // BigDecimal that does not fit was silently truncated. Widening wrappers pass through untouched;
                // any other Number takes the read side's Type conversion. Non-Numbers (String "5") stay with Avro.
                return value instanceof Integer || value instanceof Short || value instanceof Byte || !(value instanceof Number) ? value
                        : INT_TYPE.valueOf(value);
            case LONG:
                return value instanceof Long || value instanceof Integer || value instanceof Short || value instanceof Byte || !(value instanceof Number)
                        ? value
                        : LONG_TYPE.valueOf(value);
            case BYTES:
                // GenericDatumWriter requires a ByteBuffer for a bytes schema; the natural Java form of a bean property
                // or map value is byte[], which failed the whole write with a ClassCastException.
                return value instanceof byte[] bytes ? ByteBuffer.wrap(bytes) : value;
            case FIXED:
                if (value instanceof byte[] bytes) {
                    // GenericDatumWriter requires a GenericFixed and writes exactly getFixedSize() bytes of it.
                    if (bytes.length != schema.getFixedSize()) {
                        throw new IllegalArgumentException("A byte[] of length " + bytes.length + " cannot be written to fixed " + schema.getFullName()
                                + " of size " + schema.getFixedSize());
                    }

                    return new GenericData.Fixed(schema, bytes);
                }
                return value;
            case ENUM:
                // GenericDatumWriter accepts only GenericEnumSymbol (Java enums are a SpecificDatumWriter feature),
                // while the read side already maps a symbol back to a Java enum through Type.valueOf.
                return value instanceof GenericEnumSymbol ? value : toEnumSymbol(value, schema);
            case RECORD:
                return value instanceof GenericRecord || value instanceof SpecificRecord ? value : toGenericRecord(value, schema, ignoreUnknownFields, path);
            case ARRAY:
                if (value instanceof Collection<?> collection) {
                    final Collection<Object> result = new ArrayList<>(collection.size());
                    for (final Object element : collection) {
                        result.add(toAvroDatum(element, schema.getElementType(), ignoreUnknownFields, path));
                    }
                    return result;
                }
                // Object arrays (String[], bean arrays, Object[][] ...) are converted element by element here instead
                // of through the reflective Array.get loop below, which previously handled every array and is now left
                // for primitive arrays only. The resulting collection is the same; only the per-element access differs.
                if (value instanceof Object[] objArray) {
                    final Collection<Object> result = new ArrayList<>(objArray.length);
                    for (final Object element : objArray) {
                        result.add(toAvroDatum(element, schema.getElementType(), ignoreUnknownFields, path));
                    }
                    return result;
                }
                if (value.getClass().isArray()) {
                    // GenericDatumWriter requires a Collection for an array schema, so a String[]/int[] (any object or
                    // primitive array, byte[] included) bean property or map value failed the write with a ClassCastException.
                    final int length = Array.getLength(value);
                    final Collection<Object> result = new ArrayList<>(length);
                    for (int i = 0; i < length; i++) {
                        result.add(toAvroDatum(Array.get(value, i), schema.getElementType(), ignoreUnknownFields, path));
                    }
                    return result;
                }
                return value;
            case MAP:
                if (value instanceof Map<?, ?> map) {
                    // Key by the text Avro writes. Copying the Java keys into an ordinary hash map can merge
                    // distinct entries from an identity or sorted map before Avro ever sees their names.
                    final Map<String, Object> result = LinkedHashMap.newLinkedHashMap(map.size());
                    for (final Map.Entry<?, ?> entry : map.entrySet()) {
                        result.put(keyText(entry.getKey()), toAvroDatum(entry.getValue(), schema.getValueType(), ignoreUnknownFields, path));
                    }
                    return result;
                }
                return value;
            case UNION:
                Schema nonNullBranch = null;
                int nonNullCount = 0;
                for (final Schema branch : schema.getTypes()) {
                    if (branch.getType() != Schema.Type.NULL) {
                        nonNullBranch = branch;
                        nonNullCount++;
                    }
                }
                // A nullable record may be represented by a Java Map before conversion. With more
                // than one non-null branch, preserve Avro's resolution rather than guessing a record.
                return toAvroDatum(value, nonNullCount == 1 ? nonNullBranch : schema.getTypes().get(GenericData.get().resolveUnion(schema, value)),
                        ignoreUnknownFields, path);
            default:
                return value;
        }
    }

    // Keep null distinct from the literal "null": Avro rejects it for maps and record projection may ignore it.
    private static String keyText(final Object key) {
        return key == null ? null : key.toString();
    }

    /**
     * Converts a Java {@code Enum} constant or a symbol name to the Avro symbol of {@code schema}.
     *
     * @param value the enum constant or symbol name (not {@code null})
     * @param schema the enum schema
     * @return the Avro enum symbol
     * @throws IllegalArgumentException if the symbol is not defined by {@code schema}
     */
    private static GenericData.EnumSymbol toEnumSymbol(final Object value, final Schema schema) throws IllegalArgumentException {
        final String symbol = value instanceof Enum<?> e ? e.name() : value.toString();

        // Schema.getEnumOrdinal unboxes a null for an unknown symbol, which would surface as an NPE from Avro.
        if (!schema.hasEnumSymbol(symbol)) {
            throw new IllegalArgumentException("Symbol '" + symbol + "' is not defined in enum " + schema.getFullName() + ": " + schema.getEnumSymbols());
        }

        return new GenericData.EnumSymbol(schema, symbol);
    }

    /**
     * Serialization to Writer is not supported for Avro format.
     * Use {@link #serialize(Object, AvroSerConfig)} to get Base64 encoded string
     * or {@link #serialize(Object, AvroSerConfig, OutputStream)} for binary output.
     *
     * @param obj the object to serialize
     * @param config the serialization configuration
     * @param output the writer (not supported)
     * @throws UnsupportedOperationException always thrown as this operation is not supported
     * @deprecated This method is deprecated and will always throw UnsupportedOperationException.
     */
    @Deprecated
    @Override
    public void serialize(final Object obj, final AvroSerConfig config, final Writer output) throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    /**
     * Converts a Java object to an Avro GenericRecord.
     * Supports beans, named map fields, and positional collection fields, recursively converting
     * each supplied field with its schema. Bean properties and map keys that are not fields of the
     * schema are rejected, even when null-valued, unless explicit projection is enabled.
     *
     * @param obj the object to convert (a bean, map or collection)
     * @param schema the Avro schema defining the structure
     * @param ignoreUnknownFields whether unknown bean/map fields may be discarded, including nested and null-valued fields
     * @param parent records being converted, or {@code null} at the root
     * @return GenericRecord representation of the object
     * @throws IllegalArgumentException if the object type is not supported, a circular reference is encountered while converting
     *         a recursive record, a bean property or map key is not a field of the schema (or a positional collection has excess
     *         elements) and unknown fields are not ignored, or a nested field value fails schema validation
     * @throws ArithmeticException if a numeric field value does not fit its Avro int or long schema
     * @throws NumberFormatException if a numeric value's string representation cannot be parsed as an integer for its
     *         Avro {@code int} or {@code long} schema
     */
    private GenericRecord toGenericRecord(final Object obj, final Schema schema, final boolean ignoreUnknownFields, final RecordPath parent)
            throws IllegalArgumentException, ArithmeticException, NumberFormatException {
        final RecordPath path = new RecordPath(obj, schema, parent);

        final Class<?> cls = obj.getClass();
        final Type<Object> type = Type.of(cls);

        if (type.isBean()) {
            final List<PropInfo> properties = ParserUtil.getBeanInfo(cls).propInfoList;
            final Object[] values = new Object[properties.size()];

            // Beans.beanToMap evaluated every getter before schema validation/conversion. Retain that
            // order, including null properties, without allocating a map table and one node per property.
            for (int i = 0; i < values.length; i++) {
                values[i] = properties.get(i).getPropValue(obj);
            }

            final Record localRecord = new Record(schema);
            for (int i = 0; i < values.length; i++) {
                final String name = properties.get(i).name;
                final Field field = schema.getField(name);

                if (field == null && !ignoreUnknownFields) {
                    throw new IllegalArgumentException("Unknown source field '" + name + "' for Avro record " + schema.getFullName());
                }
                if (field != null) {
                    localRecord.put(field.pos(), toAvroDatum(values[i], field.schema(), ignoreUnknownFields, path));
                }
            }

            return localRecord;
        } else if (type.isMap()) {
            final Map<?, ?> m = (Map<?, ?>) obj;
            final Record localRecord = new Record(schema);

            for (final Map.Entry<?, ?> entry : m.entrySet()) {
                // A key names its field by its text, as Avro's own map writer names map keys: a key that is not a
                // String (a Utf8 read back from Avro, an enum constant, an Integer) failed with a ClassCastException.
                final String name = keyText(entry.getKey());
                final Field field = schema.getField(name);

                if (field == null && !ignoreUnknownFields) {
                    throw new IllegalArgumentException("Unknown source field '" + name + "' for Avro record " + schema.getFullName());
                }
                if (field != null) {
                    localRecord.put(field.pos(), toAvroDatum(entry.getValue(), field.schema(), ignoreUnknownFields, path));
                }
            }

            return localRecord;
        } else if (type.isCollection()) {
            final Collection<Object> c = (Collection<Object>) obj;
            final Record localRecord = new Record(schema);
            final List<Field> fields = schema.getFields();

            int index = 0;
            for (final Object e : c) {
                if (index >= fields.size()) {
                    if (!ignoreUnknownFields) {
                        throw new IllegalArgumentException(
                                "Collection size " + c.size() + " exceeds Avro record field count " + fields.size() + " for " + schema.getFullName());
                    }
                    break;
                }
                // Positional fields can themselves contain named records, so they must retain the projection policy.
                localRecord.put(index, toAvroDatum(e, fields.get(index).schema(), ignoreUnknownFields, path));
                index++;
            }

            return localRecord;
        } else {
            throw new IllegalArgumentException("Unsupported type: " + type.name());
        }
    }

    /**
     * Deserializes an object from a Base64 encoded string representation.
     *
     * <p>This method decodes the Base64 string and uses Avro deserialization to convert
     * the binary data back to an object. The input string must be Base64 encoded Avro binary data.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * AvroParser parser = new AvroParser();
     * User original = new User("John", 30);
     * AvroSerConfig serConfig = new AvroSerConfig()
     *     .setSchema(User.getClassSchema());
     * String base64Data = parser.serialize(original, serConfig);
     * AvroDeserConfig config = AvroDeserConfig.create()
     *     .setSchema(User.getClassSchema());
     * User user = parser.deserialize(base64Data, config, Type.of(User.class));
     * }</pre>
     *
     * @param <T> the target type
     * @param source the Base64 encoded string to deserialize from (must not be {@code null}); an empty string,
     *        which is what {@link #serialize(Object, AvroSerConfig)} returns for a {@code null} object, yields
     *        the default value of the target type
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param targetType the type of the object to create (must not be {@code null})
     * @return the deserialized object instance, the default value of {@code targetType} ({@code null} for
     *         beans, maps and collections) if {@code source} is empty, or {@code null} for an empty Avro container
     *         on single-datum or root {@code array}-schema targets (or for a {@code null} datum)
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is {@code null}; if {@code source} is not valid Base64;
     *         or, for nonempty input, a required schema is absent or the target is neither a supported record, bean, map nor collection
     * @throws UncheckedIOException if the nonempty Base64-decoded bytes have an invalid Avro container header or a truncated
     *         container encountered while reading (single-record targets and root {@code array}-schema reads validate through the
     *         first datum and do not inspect unread trailing blocks; record-stream collection targets validate the entire container)
     * @throws ParsingException if a schema field has no matching bean property and
     *         {@code ignoreUnmatchedProperty} is disabled
     * @throws ArithmeticException if a decoded integral value does not fit the numeric type of its target element, property or map entry
     */
    @Override
    public <T> T deserialize(String source, AvroDeserConfig config, Type<? extends T> targetType)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, ArithmeticException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgNotNull(targetType, cs.targetType);

        if (source.isEmpty()) {
            // serialize(null, ..) yields "", which is not an Avro container; mirror the JSON/JAXB parsers and
            // hand back the target's default instead of an UncheckedIOException("Not an Avro data file").
            return targetType.defaultValue();
        }

        return deserialize(new ByteArrayInputStream(Strings.base64Decode(source)), config, targetType);
    }

    /**
     * Deserializes an object from a Base64 encoded string representation.
     *
     * <p>This method decodes the Base64 string and uses Avro deserialization to convert
     * the binary data back to an object. The input string must be Base64 encoded Avro binary data.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * AvroParser parser = new AvroParser();
     * User original = new User("John", 30);
     * AvroSerConfig serConfig = new AvroSerConfig()
     *     .setSchema(User.getClassSchema());
     * String base64Data = parser.serialize(original, serConfig);
     * AvroDeserConfig config = AvroDeserConfig.create()
     *     .setSchema(User.getClassSchema());
     * User user = parser.deserialize(base64Data, config, User.class);
     * }</pre>
     *
     * @param <T> the target type
     * @param source the Base64 encoded string to deserialize from (must not be {@code null}); an empty string,
     *        which is what {@link #serialize(Object, AvroSerConfig)} returns for a {@code null} object, yields
     *        the default value of the target class
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param targetClass the class of the object to create (must not be {@code null})
     * @return the deserialized object instance, the default value of {@code targetClass} ({@code null} for
     *         beans, maps and collections) if {@code source} is empty, or {@code null} for an empty Avro container
     *         on single-datum or root {@code array}-schema targets (or for a {@code null} datum)
     * @throws IllegalArgumentException if {@code source} or {@code targetClass} is {@code null}; if {@code source} is not valid Base64;
     *         or, for nonempty input, a required schema is absent or the target is neither a supported record, bean, map nor collection
     * @throws UncheckedIOException if the nonempty Base64-decoded bytes have an invalid Avro container header or a truncated
     *         container encountered while reading (single-record targets and root {@code array}-schema reads validate through the
     *         first datum and do not inspect unread trailing blocks; record-stream collection targets validate the entire container)
     * @throws ParsingException if a schema field has no matching bean property and
     *         {@code ignoreUnmatchedProperty} is disabled
     * @throws ArithmeticException if a decoded integral value does not fit the numeric type of its target element, property or map entry
     */
    @Override
    public <T> T deserialize(final String source, final AvroDeserConfig config, final Class<? extends T> targetClass)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, ArithmeticException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgNotNull(targetClass, cs.targetClass);

        if (source.isEmpty()) {
            return N.defaultValueOf(targetClass);
        }

        return deserialize(new ByteArrayInputStream(Strings.base64Decode(source)), config, targetClass);
    }

    /**
     * Deserializes an object from a file containing raw binary data (NOT Base64 encoded).
     *
     * <p>This method reads binary Avro data from the specified file and deserializes it
     * to an object instance. The file should contain raw binary Avro data (not Base64 encoded).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * File avroFile = new File("users.avro");
     * AvroDeserConfig config = AvroDeserConfig.create().setElementType(User.class);
     * List<User> users = parser.deserialize(avroFile, config, Type.of("List<User>"));
     * }</pre>
     *
     * @param <T> the target type
     * @param source the source file to read from (must not be {@code null} and must exist)
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param targetType the type of the object to create (must not be {@code null})
     * @return the deserialized object instance, or {@code null} for an empty Avro container on single-datum or root
     *         {@code array}-schema targets (or for a {@code null} datum)
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is {@code null}, or {@code source} is a directory;
     *         or a required schema is absent or the target is neither a supported record, bean, map nor collection
     * @throws UncheckedIOException if opening, reading or closing {@code source} fails, including a missing file, invalid Avro
     *         container data, or a truncated container encountered while reading (single-record targets and root {@code array}-schema
     *         reads validate through the first datum and do not inspect unread trailing blocks; record-stream collection targets
     *         validate the entire container)
     * @throws ParsingException if a schema field has no matching bean property and
     *         {@code ignoreUnmatchedProperty} is disabled
     * @throws ArithmeticException if a decoded integral value does not fit the numeric type of its target element, property or map entry
     */
    @Override
    public <T> T deserialize(File source, AvroDeserConfig config, Type<? extends T> targetType)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, ArithmeticException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgument(!source.isDirectory(), "source must not be a directory: %s", source);
        N.checkArgNotNull(targetType, cs.targetType);

        try (InputStream is = IOUtil.newFileInputStream(source)) {
            return deserialize(is, config, targetType);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Deserializes an object from a file containing raw binary data (NOT Base64 encoded).
     *
     * <p>This method reads binary Avro data from the specified file and deserializes it
     * to an object instance. The file should contain raw binary Avro data (not Base64 encoded).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * File avroFile = new File("users.avro");
     * AvroDeserConfig config = AvroDeserConfig.create().setElementType(User.class);
     * List<User> users = parser.deserialize(avroFile, config, List.class);
     * }</pre>
     *
     * @param <T> the target type
     * @param source the source file to read from (must not be {@code null} and must exist)
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param targetClass the class of the object to create (must not be {@code null})
     * @return the deserialized object instance, or {@code null} for an empty Avro container on single-datum or root
     *         {@code array}-schema targets (or for a {@code null} datum)
     * @throws IllegalArgumentException if {@code source} or {@code targetClass} is {@code null}, or {@code source} is a directory;
     *         or a required schema is absent or the target is neither a supported record, bean, map nor collection
     * @throws UncheckedIOException if opening, reading or closing {@code source} fails, including a missing file, invalid Avro
     *         container data, or a truncated container encountered while reading (single-record targets and root {@code array}-schema
     *         reads validate through the first datum and do not inspect unread trailing blocks; record-stream collection targets
     *         validate the entire container)
     * @throws ParsingException if a schema field has no matching bean property and
     *         {@code ignoreUnmatchedProperty} is disabled
     * @throws ArithmeticException if a decoded integral value does not fit the numeric type of its target element, property or map entry
     */
    @Override
    public <T> T deserialize(final File source, final AvroDeserConfig config, final Class<? extends T> targetClass)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, ArithmeticException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgument(!source.isDirectory(), "source must not be a directory: %s", source);
        N.checkArgNotNull(targetClass, cs.targetClass);

        try (InputStream is = IOUtil.newFileInputStream(source)) {
            return deserialize(is, config, targetClass);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Deserializes an object from an input stream containing raw binary data (NOT Base64 encoded).
     *
     * <p>The stream is not closed after reading, allowing the caller to manage stream lifecycle.
     * The stream should contain raw binary Avro data (not Base64 encoded).</p>
     *
     * <p>This method supports:</p>
     * <ul>
     *   <li>SpecificRecord classes (Avro generated classes)</li>
     *   <li>Collections of SpecificRecord</li>
     *   <li>GenericRecord (requires schema in config)</li>
     *   <li>Regular Java beans and Maps (requires schema in config)</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Deserialize to SpecificRecord
     * try (InputStream is = new FileInputStream("user.avro")) {
     *     User user = parser.deserialize(is, null, Type.of(User.class));
     * }
     *
     * // Deserialize to regular bean with schema
     * AvroDeserConfig config = AvroDeserConfig.create()
     *     .setSchema(schema)
     *     .setElementType(Person.class);
     * List<Person> people = parser.deserialize(inputStream, config, Type.of("List<Person>"));
     * }</pre>
     *
     * <p>When the target is a bean, a schema field without a matching bean property is skipped while the
     * inherited {@code ignoreUnmatchedProperty} option is enabled (the default) and rejected with a
     * {@link ParsingException} otherwise.</p>
     *
     * @param <T> the target type
     * @param source the input stream to read from (must not be {@code null}); an empty stream is not a
     *        valid Avro container
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param targetType the type of the object to create (must not be {@code null})
     * @return the deserialized object instance, or {@code null} for an empty Avro container on single-datum or root
     *         {@code array}-schema targets (or for a {@code null} datum)
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is {@code null};
     *         or a required schema is absent or the target is neither a supported record, bean, map nor collection
     * @throws UncheckedIOException if reading the Avro container header or records from {@code source} fails, including an empty
     *         or invalid container, or a truncated container encountered while reading (single-record targets and root {@code array}-schema
     *         reads validate through the first datum and do not inspect unread trailing blocks; record-stream collection targets
     *         validate the entire container)
     * @throws ParsingException if a schema field has no matching bean property and {@code ignoreUnmatchedProperty} is disabled
     * @throws ArithmeticException if a decoded integral value does not fit the numeric type of its target element, property or map entry
     */
    @Override
    public <T> T deserialize(InputStream source, AvroDeserConfig config, Type<? extends T> targetType)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, ArithmeticException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgNotNull(targetType, cs.targetType);

        final AvroNonClosingInputStream targetInput = nonClosingInputStream(source);
        final Class<? extends T> targetClass = targetType.javaType();
        final boolean ignoreUnmatchedProperty = config == null || config.isIgnoreUnmatchedProperty();
        final Type<?> configuredElement = config == null ? null : config.getElementType();
        final Type<?> eleType = configuredElement == null && targetType.isCollection() ? targetType.elementType() : configuredElement;

        if (SpecificRecord.class.isAssignableFrom(targetClass)) {
            trustSpecificRecordClass(targetClass);
            final SpecificDatumReader<T> datumReader = new SpecificDatumReader<>((Class<T>) targetClass);
            trustSpecificSchemaTypes(datumReader.getExpected(), targetClass);
            T bean = null;

            try (DataFileStream<T> dataFileReader = new DataFileStream<>(targetInput, datumReader)) {
                if (dataFileReader.hasNext()) {
                    bean = nextAvroDatum(dataFileReader, targetInput);
                } else {
                    targetInput.verifyCompleteContainer();
                }
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            } catch (final org.apache.avro.AvroRuntimeException e) {
                throw toAvroIoOrRuntimeException(e);
            }

            return bean;
        } else if (targetType.isCollection() && eleType != null && SpecificRecord.class.isAssignableFrom(eleType.javaType())) {
            final Class<Object> eleClass = (Class<Object>) eleType.javaType();
            trustSpecificRecordClass(eleClass);
            final SpecificDatumReader<Object> datumReader = new SpecificDatumReader<>(eleClass);
            trustSpecificSchemaTypes(datumReader.getExpected(), eleClass);

            try (DataFileStream<Object> dataFileReader = new DataFileStream<>(targetInput, datumReader)) {
                if (dataFileReader.getSchema().getType() == Schema.Type.ARRAY) {
                    // The class-based reader starts with a record schema. Preserve nullable array items
                    // when wrapping it, otherwise a null written by this parser cannot be read back.
                    final Schema recordSchema = datumReader.getExpected();
                    final Schema elementSchema = dataFileReader.getSchema().getElementType().isNullable()
                            ? Schema.createUnion(Schema.create(Schema.Type.NULL), recordSchema)
                            : recordSchema;
                    datumReader.setExpected(Schema.createArray(elementSchema));
                    if (!dataFileReader.hasNext()) {
                        targetInput.verifyCompleteContainer();
                        return null;
                    }
                    return (T) convertAvroCollection((Collection<?>) nextAvroDatum(dataFileReader, targetInput), targetType, eleType, ignoreUnmatchedProperty);
                }
                final Collection<Object> c = newAvroCollection(targetType);
                while (dataFileReader.hasNext()) {
                    c.add(nextAvroDatum(dataFileReader, targetInput));
                }
                targetInput.verifyCompleteContainer();
                return (T) finishAvroCollection(c, targetType);
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            } catch (final org.apache.avro.AvroRuntimeException e) {
                throw toAvroIoOrRuntimeException(e);
            }
        } else {
            final Schema schema = config == null ? null : config.getSchema();
            if (schema == null) {
                throw new IllegalArgumentException("Schema is not specified");
            }

            final DatumReader<Object> datumReader = new GenericDatumReader<>(schema);

            try (DataFileStream<Object> dataFileReader = new DataFileStream<>(targetInput, datumReader)) {
                if (GenericRecord.class.isAssignableFrom(targetClass)) {
                    if (!dataFileReader.hasNext()) {
                        targetInput.verifyCompleteContainer();
                        return null;
                    }
                    final Object datum = nextAvroDatum(dataFileReader, targetInput);
                    if (datum != null && !targetClass.isInstance(datum)) {
                        throw new IllegalArgumentException(
                                "Can't convert an Avro " + dataFileReader.getSchema().getType() + " datum to target type: " + targetType.name());
                    }
                    return (T) datum;
                } else if (targetType.isBean() || targetType.isMap()) {
                    if (!dataFileReader.hasNext()) {
                        targetInput.verifyCompleteContainer();
                        return null;
                    }

                    final Object datum = nextAvroDatum(dataFileReader, targetInput);

                    if (datum == null) {
                        return null;
                    } else if (datum instanceof GenericRecord genericRecord) {
                        return fromGenericRecord(genericRecord, targetType, ignoreUnmatchedProperty);
                    } else if (targetType.isMap() && datum instanceof Map) {
                        // A root map schema (which serialize writes for a Map) yields a map datum, not a record:
                        // convert it exactly like a nested map value instead of failing with a ClassCastException.
                        return (T) convertAvroValue(datum, targetType, ignoreUnmatchedProperty);
                    } else {
                        throw new IllegalArgumentException(
                                "Can't convert an Avro " + dataFileReader.getSchema().getType() + " datum to target type: " + targetType.name());
                    }
                } else if (targetType.isCollection()) {
                    // An array is one datum, whereas record collections are a sequence of datums.
                    // Inspect the datum before dispatching on its requested element type.
                    final boolean arraySchema = dataFileReader.getSchema().getType() == Schema.Type.ARRAY;
                    if (!dataFileReader.hasNext()) {
                        targetInput.verifyCompleteContainer();
                        return arraySchema ? null : (T) finishAvroCollection(newAvroCollection(targetType), targetType);
                    }
                    final Object first = nextAvroDatum(dataFileReader, targetInput);
                    if (arraySchema || first instanceof Collection) {
                        return (T) convertAvroCollection((Collection<?>) first, targetType, eleType, ignoreUnmatchedProperty);
                    }

                    final Collection<Object> result = newAvroCollection(targetType);
                    result.add(convertAvroValue(first, eleType, ignoreUnmatchedProperty));
                    while (dataFileReader.hasNext()) {
                        result.add(convertAvroValue(nextAvroDatum(dataFileReader, targetInput), eleType, ignoreUnmatchedProperty));
                    }
                    targetInput.verifyCompleteContainer();
                    return (T) finishAvroCollection(result, targetType);
                } else {
                    throw new IllegalArgumentException("Unsupported type: " + targetType.name());
                }
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            } catch (final org.apache.avro.AvroRuntimeException e) {
                throw toAvroIoOrRuntimeException(e);
            }
        }
    }

    private static <D> D nextAvroDatum(final DataFileStream<D> dataFileReader, final AvroNonClosingInputStream targetInput) {
        try {
            return dataFileReader.next();
        } catch (final NullPointerException e) {
            // Avro's DataFileStream.hasNextBlock() leaves blockRemaining > 0 with datumIn == null when EOF occurs mid-block-header.
            // Only reclassify when EOF was actually observed on targetInput so genuine NPEs on valid >8 KB streams are not masked.
            if (targetInput.isEofSeen() && !targetInput.endsWithHeaderSync()) {
                final java.io.EOFException eof = new java.io.EOFException("Truncated Avro data block");
                eof.initCause(e);
                throw new UncheckedIOException(eof);
            }
            throw e;
        }
    }

    /**
     * Avro 1.12.2+ refuses to instantiate SpecificRecord types that are not on its trust list.
     * Trust the class the caller asked to deserialize, composing with any existing global predicate.
     */
    private static void trustSpecificRecordClass(final Class<?> targetClass) {
        final ClassSecurityValidator.ClassSecurityPredicate global = ClassSecurityValidator.getGlobal();
        if (global != null && global.isTrusted(targetClass)) {
            return;
        }
        synchronized (AVRO_CLASS_TRUST_LOCK) {
            final ClassSecurityValidator.ClassSecurityPredicate current = ClassSecurityValidator.getGlobal();
            if (current != null && current.isTrusted(targetClass)) {
                return;
            }
            if (current instanceof SpecificRecordTrustPredicate trusted) {
                trusted.trust(targetClass);
            } else {
                // Keep one flat per-Class identity set instead of a new recursive composite/stream pipeline for each class.
                // Inspect the installed predicate each time so an application replacement remains authoritative.
                ClassSecurityValidator.setGlobal(new SpecificRecordTrustPredicate(current, targetClass));
            }
        }
    }

    /**
     * Trusts the exact record, enum and fixed {@link Class} objects named by {@code schema} (the root record and every
     * nested type resolved through {@code specificClass}'s class loader), so a nested SpecificRecord type is not
     * rejected by Avro's class security validator without extending trust across class loaders by binary name alone.
     *
     * <p>Bug fix: a class the application's predicate already trusts is not added to the cached trust set. Adding it
     * latched the trust: if the application's predicate later rejected the class, the cached entry still granted access,
     * whereas an already-trusted type must stay under the application predicate's control.</p>
     *
     * @param schema the reader schema of {@code specificClass}; {@code null} is ignored
     * @param specificClass the SpecificRecord class being read; its class loader is the one the reader resolves the
     *        specific classes with
     */
    private static void trustSpecificSchemaTypes(final Schema schema, final Class<?> specificClass) {
        if (schema == null) {
            return;
        }

        final List<Class<?>> schemaTypes = resolveSpecificSchemaTypes(schema, specificClass);

        if (schemaTypes.isEmpty()) {
            return;
        }

        final ClassSecurityValidator.ClassSecurityPredicate global = ClassSecurityValidator.getGlobal();
        if (global instanceof SpecificRecordTrustPredicate installed) {
            if (installed.areAllLocallyTrustedOrTrustedByApplication(schemaTypes)) {
                return;
            }
        } else if (areAllTrustedByApplication(global, schemaTypes)) {
            return;
        }

        synchronized (AVRO_CLASS_TRUST_LOCK) {
            final ClassSecurityValidator.ClassSecurityPredicate current = ClassSecurityValidator.getGlobal();
            final ClassSecurityValidator.ClassSecurityPredicate applicationPredicate = current instanceof SpecificRecordTrustPredicate trusted
                    ? trusted.previous
                    : current;

            final List<Class<?>> classesToTrust = new ArrayList<>(schemaTypes.size());
            for (final Class<?> cls : schemaTypes) {
                if (!isTrustedByApplication(applicationPredicate, cls)) {
                    classesToTrust.add(cls);
                }
            }

            if (classesToTrust.isEmpty()) {
                return;
            }

            if (current instanceof SpecificRecordTrustPredicate trusted) {
                for (final Class<?> cls : classesToTrust) {
                    trusted.trust(cls);
                }
            } else {
                final SpecificRecordTrustPredicate predicate = new SpecificRecordTrustPredicate(current, classesToTrust.get(0));
                for (int i = 1, size = classesToTrust.size(); i < size; i++) {
                    predicate.trust(classesToTrust.get(i));
                }
                ClassSecurityValidator.setGlobal(predicate);
            }
        }
    }

    private static boolean areAllTrustedByApplication(final ClassSecurityValidator.ClassSecurityPredicate applicationPredicate,
            final List<Class<?>> schemaTypes) {
        if (applicationPredicate == null) {
            return false;
        }
        for (final Class<?> cls : schemaTypes) {
            if (!isTrustedByApplication(applicationPredicate, cls)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isTrustedByApplication(final ClassSecurityValidator.ClassSecurityPredicate applicationPredicate, final Class<?> targetClass) {
        return applicationPredicate != null && applicationPredicate.isTrusted(targetClass);
    }

    private static List<Class<?>> resolveSpecificSchemaTypes(final Schema schema, final Class<?> specificClass) {
        final java.util.concurrent.atomic.AtomicReference<List<java.lang.ref.WeakReference<Class<?>>>> cachedRefs = SPECIFIC_SCHEMA_TYPES.get(specificClass);
        final List<java.lang.ref.WeakReference<Class<?>>> existingRefs = cachedRefs.get();

        if (existingRefs != null) {
            final List<Class<?>> resolved = new ArrayList<>(existingRefs.size());
            boolean allPresent = true;
            for (final java.lang.ref.WeakReference<Class<?>> ref : existingRefs) {
                final Class<?> cls = ref.get();
                if (cls == null) {
                    allPresent = false;
                    break;
                }
                resolved.add(cls);
            }
            if (allPresent) {
                return resolved;
            }
        }

        final List<String> collectedNames = new ArrayList<>();
        collectSpecificSchemaTypeNames(schema, java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()), collectedNames);

        final ClassLoader classLoader = specificClass.getClassLoader();
        final List<Class<?>> resolved = new ArrayList<>(collectedNames.size());
        final List<java.lang.ref.WeakReference<Class<?>>> refs = new ArrayList<>(collectedNames.size());
        for (final String name : collectedNames) {
            try {
                // Resolve without initializing: Avro loads the same class through the same loader when it reads the datum.
                final Class<?> cls = Class.forName(name, false, classLoader);
                resolved.add(cls);
                refs.add(new java.lang.ref.WeakReference<>(cls));
            } catch (final ClassNotFoundException | LinkageError e) {
                // Unresolvable through specificClass's loader: Avro cannot instantiate it as a specific class anyway.
            }
        }

        cachedRefs.set(List.copyOf(refs));
        return resolved;
    }

    private static void collectSpecificSchemaTypeNames(final Schema schema, final Set<Schema> visited, final List<String> names) {
        if (schema == null || !visited.add(schema)) {
            return;
        }
        switch (schema.getType()) {
            case RECORD -> {
                final String recordName = org.apache.avro.specific.SpecificData.getClassName(schema);
                if (recordName != null && !recordName.isEmpty()) {
                    names.add(recordName);
                }
                for (final Field field : schema.getFields()) {
                    collectSpecificSchemaTypeNames(field.schema(), visited, names);
                }
            }
            case ENUM, FIXED -> {
                final String typeName = org.apache.avro.specific.SpecificData.getClassName(schema);
                if (typeName != null && !typeName.isEmpty()) {
                    names.add(typeName);
                }
            }
            case ARRAY -> collectSpecificSchemaTypeNames(schema.getElementType(), visited, names);
            case MAP -> collectSpecificSchemaTypeNames(schema.getValueType(), visited, names);
            case UNION -> {
                for (final Schema branch : schema.getTypes()) {
                    collectSpecificSchemaTypeNames(branch, visited, names);
                }
            }
            default -> {
            }
        }
    }

    private static final class SpecificRecordTrustPredicate implements ClassSecurityValidator.ClassSecurityPredicate {
        private final ClassSecurityValidator.ClassSecurityPredicate previous;
        // Per-Class identity trust (lock-free, GC-safe, and scoped to the exact ClassLoader that owns the Class).
        private final ClassValue<java.util.concurrent.atomic.AtomicBoolean> trustedClasses = new ClassValue<>() {
            @Override
            protected java.util.concurrent.atomic.AtomicBoolean computeValue(final Class<?> type) {
                return new java.util.concurrent.atomic.AtomicBoolean(false);
            }
        };

        private SpecificRecordTrustPredicate(final ClassSecurityValidator.ClassSecurityPredicate previous, final Class<?> targetClass) {
            this.previous = previous;
            trust(targetClass);
        }

        private void trust(final Class<?> targetClass) {
            trustedClasses.get(targetClass).set(true);
        }

        private boolean areAllLocallyTrustedOrTrustedByApplication(final List<Class<?>> classes) {
            for (final Class<?> cls : classes) {
                if (!trustedClasses.get(cls).get() && !isTrustedByApplication(previous, cls)) {
                    return false;
                }
            }
            return true;
        }

        @Override
        public boolean isTrusted(final Class<?> targetClass) {
            // Preserve the prior predicate's evaluation order, including dynamic policy and failure behavior.
            return previous != null && previous.isTrusted(targetClass) || trustedClasses.get(targetClass).get();
        }
    }

    private static OutputStream nonClosingOutputStream(final OutputStream output) {
        return new FilterOutputStream(output) {
            @Override
            public void write(final byte[] b, final int off, final int length) throws IOException {
                // FilterOutputStream's default bulk write loops byte-by-byte through write(int);
                // delegate directly to avoid one syscall per byte for every Avro block.
                out.write(b, off, length);
            }

            @Override
            public void close() throws IOException {
                flush();
            }
        };
    }

    /**
     * Returns a view of {@code input} whose {@code close()} does nothing (because Avro's
     * {@code DataFileStream} closes its source at end of file although the parser contract leaves the
     * stream to the caller) while tracking the trailing 16 bytes read so truncated Avro blocks (where
     * {@code DataFileStream.hasNext()} swallows {@code EOFException} on wrapped streams) are detected.
     * Each container read stops at the first EOF, including a partial block.
     *
     * @param input the caller's stream
     * @return a stream over {@code input} that ignores {@code close()}
     */
    private static AvroNonClosingInputStream nonClosingInputStream(final InputStream input) {
        return new AvroNonClosingInputStream(input);
    }

    private static final class AvroNonClosingInputStream extends FilterInputStream {
        private static final byte[] AVRO_MAGIC = { 'O', 'b', 'j', 1 };
        private static final int STATE_MAGIC = 0;
        private static final int STATE_MAP_COUNT = 1;
        private static final int STATE_MAP_BYTE_SIZE = 2;
        private static final int STATE_BYTES_LEN = 3;
        private static final int STATE_BYTES_SKIP = 4;
        private static final int STATE_SYNC = 5;
        private static final int STATE_DONE = 6;
        private static final int STATE_INVALID = 7;

        private final byte[] headerSync = new byte[16];
        private final byte[] tail = new byte[16];
        private int tailPos;
        private long totalRead;
        private boolean eofSeen;
        private int headerState = STATE_MAGIC;
        private int syncIndex;
        private long skipRemaining = 4;
        private long remainingEntries;
        private long varlongRaw;
        private int varlongShift;

        AvroNonClosingInputStream(final InputStream in) {
            super(in);
        }

        private void observeByte(final byte b) {
            tail[tailPos] = b;
            tailPos = (tailPos + 1) & 15;
            totalRead++;

            if (headerState == STATE_DONE || headerState == STATE_INVALID) {
                return;
            }
            switch (headerState) {
                case STATE_MAGIC -> {
                    if (b != AVRO_MAGIC[(int) (4 - skipRemaining)]) {
                        headerState = STATE_INVALID;
                    } else if (--skipRemaining == 0) {
                        headerState = STATE_MAP_COUNT;
                    }
                }
                case STATE_MAP_COUNT, STATE_MAP_BYTE_SIZE, STATE_BYTES_LEN -> {
                    // Reject malformed varlongs with >= 10 continuation bytes or invalid 10th-byte high bits
                    // instead of wrapping shift counts mod 64 or overflowing entry counts.
                    if (varlongShift >= 64 || (varlongShift == 63 && (b & 0xFE) != 0)) {
                        headerState = STATE_INVALID;
                        return;
                    }
                    varlongRaw |= (long) (b & 0x7F) << varlongShift;
                    if ((b & 0x80) != 0) {
                        varlongShift += 7;
                    } else {
                        final long decoded = (varlongRaw >>> 1) ^ -(varlongRaw & 1L);
                        varlongRaw = 0;
                        varlongShift = 0;
                        if (headerState == STATE_MAP_COUNT) {
                            if (decoded == 0) {
                                headerState = STATE_SYNC;
                            } else if (decoded < 0) {
                                // Guard against Long.MIN_VALUE negation overflow and * 2 overflow without leaking ArithmeticException.
                                if (decoded < -(Long.MAX_VALUE / 2L)) {
                                    headerState = STATE_INVALID;
                                } else {
                                    remainingEntries = (-decoded) * 2L;
                                    headerState = STATE_MAP_BYTE_SIZE;
                                }
                            } else if (decoded > Long.MAX_VALUE / 2L) {
                                headerState = STATE_INVALID;
                            } else {
                                remainingEntries = decoded * 2L;
                                headerState = STATE_BYTES_LEN;
                            }
                        } else if (headerState == STATE_MAP_BYTE_SIZE) {
                            if (decoded < 0) {
                                headerState = STATE_INVALID;
                            } else {
                                headerState = STATE_BYTES_LEN;
                            }
                        } else {
                            if (decoded < 0) {
                                headerState = STATE_INVALID;
                            } else if (decoded == 0) {
                                advanceAfterMetaItem();
                            } else {
                                skipRemaining = decoded;
                                headerState = STATE_BYTES_SKIP;
                            }
                        }
                    }
                }
                case STATE_BYTES_SKIP -> {
                    if (--skipRemaining == 0) {
                        advanceAfterMetaItem();
                    }
                }
                case STATE_SYNC -> {
                    headerSync[syncIndex++] = b;
                    if (syncIndex == 16) {
                        headerState = STATE_DONE;
                    }
                }
                default -> {
                }
            }
        }

        private void advanceAfterMetaItem() {
            if (--remainingEntries == 0) {
                headerState = STATE_MAP_COUNT;
            } else {
                headerState = STATE_BYTES_LEN;
            }
        }

        @Override
        public int read() throws IOException {
            if (eofSeen) {
                return -1;
            }
            final int b = in.read();
            if (b >= 0) {
                observeByte((byte) b);
            } else {
                eofSeen = true;
            }
            return b;
        }

        @Override
        public int read(final byte[] b, final int off, final int len) throws IOException {
            // Avro can probe again when the last block is incomplete. Reading through an
            // earlier EOF could use the next input to finish this block's sync marker.
            if (eofSeen || len == 0) {
                Objects.checkFromIndexSize(off, len, b.length);
                return len == 0 ? 0 : -1;
            }

            // A single-byte fallback on stalled reads still goes through the header and tail tracking below.
            final int n = InternalUtil.readWithProgress(in, b, off, len);
            if (n < 0) {
                eofSeen = true;
                return -1;
            }

            final int end = off + n;
            int pos = off;
            while (pos < end && headerState != STATE_DONE && headerState != STATE_INVALID) {
                observeByte(b[pos++]);
            }

            // A single read often spans the entire header and most of the first
            // block. After the sync marker only the trailing bytes are needed.
            if (end - pos >= tail.length) {
                System.arraycopy(b, end - tail.length, tail, 0, tail.length);
                tailPos = 0;
                totalRead += end - pos;
            } else {
                while (pos < end) {
                    observeByte(b[pos++]);
                }
            }
            return n;
        }

        @Override
        public int available() throws IOException {
            return eofSeen ? 0 : in.available();
        }

        @Override
        public long skip(final long n) throws IOException {
            if (eofSeen || n <= 0) {
                return 0;
            }
            // Route skip through read(...) so header/tail/EOF tracking is never bypassed.
            long remaining = n;
            final byte[] buf = new byte[(int) Math.min(remaining, 2048)];
            while (remaining > 0) {
                final int read = read(buf, 0, (int) Math.min(remaining, buf.length));
                if (read <= 0) {
                    break;
                }
                remaining -= read;
            }
            return n - remaining;
        }

        @Override
        public void close() {
            // no-op: caller owns the source stream lifecycle
        }

        boolean isEofSeen() {
            return eofSeen;
        }

        boolean endsWithHeaderSync() {
            if (headerState != STATE_DONE || totalRead < 16) {
                return false;
            }
            for (int i = 0; i < 16; i++) {
                if (tail[(tailPos + i) & 15] != headerSync[i]) {
                    return false;
                }
            }
            return true;
        }

        void verifyCompleteContainer() {
            if (!endsWithHeaderSync()) {
                throw new UncheckedIOException(new java.io.EOFException("Truncated Avro container"));
            }
        }
    }

    /**
     * Deserializes an object from an input stream containing raw binary data (NOT Base64 encoded).
     *
     * <p>The stream is not closed after reading, allowing the caller to manage stream lifecycle.
     * The stream should contain raw binary Avro data (not Base64 encoded).</p>
     *
     * <p>This method supports:</p>
     * <ul>
     *   <li>SpecificRecord classes (Avro generated classes)</li>
     *   <li>Collections of SpecificRecord</li>
     *   <li>GenericRecord (requires schema in config)</li>
     *   <li>Regular Java beans and Maps (requires schema in config)</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Deserialize to SpecificRecord
     * try (InputStream is = new FileInputStream("user.avro")) {
     *     User user = parser.deserialize(is, null, User.class);
     * }
     *
     * // Deserialize to regular bean with schema
     * AvroDeserConfig config = AvroDeserConfig.create()
     *     .setSchema(schema)
     *     .setElementType(Person.class);
     * List<Person> people = parser.deserialize(inputStream, config, List.class);
     * }</pre>
     *
     * <p>When the target is a bean, a schema field without a matching bean property is skipped while the
     * inherited {@code ignoreUnmatchedProperty} option is enabled (the default) and rejected with a
     * {@link ParsingException} otherwise.</p>
     *
     * @param <T> the target type
     * @param source the input stream to read from (must not be {@code null}); an empty stream is not a
     *        valid Avro container
     * @param config the deserialization configuration to use (may be {@code null} for default behavior)
     * @param targetClass the class of the object to create (must not be {@code null})
     * @return the deserialized object instance, or {@code null} for an empty Avro container on single-datum or root
     *         {@code array}-schema targets (or for a {@code null} datum)
     * @throws IllegalArgumentException if {@code source} or {@code targetClass} is {@code null};
     *         or a required schema is absent or the target is neither a supported record, bean, map nor collection
     * @throws UncheckedIOException if reading the Avro container header or records from {@code source} fails, including an empty
     *         or invalid container, or a truncated container encountered while reading (single-record targets and root {@code array}-schema
     *         reads validate through the first datum and do not inspect unread trailing blocks; record-stream collection targets
     *         validate the entire container)
     * @throws ParsingException if a schema field has no matching bean property and
     *         {@code ignoreUnmatchedProperty} is disabled
     * @throws ArithmeticException if a decoded integral value does not fit the numeric type of its target element, property or map entry
     */
    @Override
    public <T> T deserialize(final InputStream source, final AvroDeserConfig config, final Class<? extends T> targetClass)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, ArithmeticException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgNotNull(targetClass, cs.targetClass);

        return deserialize(source, config, Type.of(targetClass));
    }

    /**
     * Deserialization from Reader is not supported for Avro format.
     * Use {@link #deserialize(String, AvroDeserConfig, Type)} for Base64 encoded input
     * or {@link #deserialize(InputStream, AvroDeserConfig, Type)} for binary input.
     *
     * @param <T> the target type
     * @param source the reader (not supported)
     * @param config the deserialization configuration
     * @param targetType the target type
     * @return never returns
     * @throws UnsupportedOperationException always thrown as this operation is not supported
     * @deprecated This method is deprecated and will always throw UnsupportedOperationException.
     */
    @Deprecated
    @Override
    public <T> T deserialize(Reader source, AvroDeserConfig config, Type<? extends T> targetType) throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    /**
     * Deserialization from Reader is not supported for Avro format.
     * Use {@link #deserialize(String, AvroDeserConfig, Class)} for Base64 encoded input
     * or {@link #deserialize(InputStream, AvroDeserConfig, Class)} for binary input.
     *
     * @param <T> the target type
     * @param source the reader (not supported)
     * @param config the deserialization configuration
     * @param targetClass the target class
     * @return never returns
     * @throws UnsupportedOperationException always thrown as this operation is not supported
     * @deprecated This method is deprecated and will always throw UnsupportedOperationException.
     */
    @Deprecated
    @Override
    public <T> T deserialize(final Reader source, final AvroDeserConfig config, final Class<? extends T> targetClass) throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    private static RuntimeException toAvroIoOrRuntimeException(final org.apache.avro.AvroRuntimeException e) {
        if (e.getCause() instanceof IOException ioe) {
            return new UncheckedIOException(ioe);
        }
        final String msg = e.getMessage();
        if (msg != null && (msg.contains("Invalid sync") || msg.contains("Not a data file") || msg.contains("Malformed data"))) {
            return new UncheckedIOException(new IOException(msg, e));
        }
        return e;
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static Collection<Object> newAvroCollection(final Type<?> type) {
        final var creatorAndConverter = collectionCreatorAndConverter(type.javaType(), true);
        if (creatorAndConverter != null) {
            return (Collection<Object>) creatorAndConverter._1.apply(type.javaType());
        }
        return N.newCollection((Class<Collection>) type.javaType());
    }

    private static Collection<Object> finishAvroCollection(final Collection<Object> values, final Type<?> targetType) {
        final var creatorAndConverter = collectionCreatorAndConverter(targetType.javaType(), true);
        if (creatorAndConverter != null) {
            return (Collection<Object>) creatorAndConverter._2.apply(values);
        }
        return values;
    }

    /**
     * @throws IllegalArgumentException if an element cannot be converted to {@code elementType}
     * @throws ParsingException if an element record contains an unmatched property and {@code ignoreUnmatchedProperty} is false
     * @throws ArithmeticException if a decoded integral value does not fit the numeric type of its target element, property or map entry
     */
    private Collection<Object> convertAvroCollection(final Collection<?> source, final Type<?> targetType, final Type<?> elementType,
            final boolean ignoreUnmatchedProperty) throws IllegalArgumentException, ParsingException, ArithmeticException {
        if (source == null) {
            return null;
        }
        final Collection<Object> result = newAvroCollection(targetType);
        for (final Object value : source) {
            result.add(convertAvroValue(value, elementType, ignoreUnmatchedProperty));
        }
        return finishAvroCollection(result, targetType);
    }

    // Container assignability alone is insufficient: a List<String> may still hold Avro Utf8 values.
    /**
     * @throws IllegalArgumentException if a non-null value required to become a collection is not an Avro array or cannot be converted to its target type
     * @throws ParsingException if a record contains an unmatched property and unmatched properties are not ignored
     * @throws ArithmeticException if a decoded integral value does not fit the numeric type of its target element, property or map entry
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    private Object convertAvroValue(final Object value, final Type<?> targetType, final boolean ignoreUnmatchedProperty)
            throws IllegalArgumentException, ParsingException, ArithmeticException {
        if (value == null || targetType == null || targetType.javaType() == Object.class) {
            return value;
        }
        if (targetType.isCollection()) {
            if (!(value instanceof Collection<?> collection)) {
                throw new IllegalArgumentException("Expected an Avro array for collection type: " + targetType.name());
            }
            return convertAvroCollection(collection, targetType, targetType.elementType(), ignoreUnmatchedProperty);
        }
        if (value instanceof GenericRecord record) {
            return fromGenericRecord(record, targetType, ignoreUnmatchedProperty);
        }
        if (targetType.isMap() && value instanceof Map<?, ?> map) {
            final Class<?> mapClass = targetType.javaType();
            final Type<?> keyType = targetType.parameterTypes().get(0);
            final Type<?> valueType = targetType.parameterTypes().get(1);
            final var creatorAndConverter = mapOfCreatorAndConverterForTargetType.get(mapClass);
            final Map<Object, Object> result = creatorAndConverter != null ? (Map<Object, Object>) creatorAndConverter._1.apply(mapClass)
                    : (java.util.EnumMap.class.isAssignableFrom(mapClass) ? newEnumMap(mapClass, keyType, null) : N.newMap((Class<Map>) mapClass));
            for (final Map.Entry<?, ?> entry : map.entrySet()) {
                result.put(convertAvroValue(entry.getKey(), keyType, ignoreUnmatchedProperty),
                        convertAvroValue(entry.getValue(), valueType, ignoreUnmatchedProperty));
            }
            return creatorAndConverter != null ? creatorAndConverter._2.apply(result) : result;
        }
        // Type.isArray(), not javaType().isArray(): scalar types over byte[] (Bytes, Base64Encoded) have no element type.
        if (value instanceof Collection<?> collection && targetType.isArray()) {
            return convertAvroArray(collection, targetType, ignoreUnmatchedProperty);
        }
        if (value instanceof ByteBuffer buffer && targetType.javaType() == byte[].class) {
            // An Avro bytes datum: Type.valueOf(Object) goes through the buffer's toString() and silently answered null.
            final byte[] bytes = new byte[buffer.remaining()];
            buffer.get(buffer.position(), bytes);
            return bytes;
        }
        if (value instanceof GenericFixed fixed && targetType.javaType() == byte[].class) {
            // An Avro fixed datum: Type.valueOf(Object) would treat it as a bean and fail.
            return fixed.bytes().clone();
        }
        if (targetType.javaType().isInstance(value)) {
            return value;
        }
        if (targetType.isObject()) {
            // Non-Object ObjectType<X> (e.g. GenericRecord or an interface) has no reconstructor; avoid unchecked String cast in valueOf.
            throw new IllegalArgumentException("Can't convert " + value.getClass().getName() + " to target type: " + targetType.name());
        }
        return targetType.valueOf(value);
    }

    /**
     * Converts an Avro array datum to a Java array of the component type of {@code targetType}, converting each
     * item like a collection element.
     *
     * @throws IllegalArgumentException if an item cannot be converted to the component type
     * @throws NumberFormatException if an Avro {@code bytes} item is read into a {@code byte}/{@code short}/{@code int}/{@code long}/
     *         {@code float}/{@code double} (or wrapper) component
     * @throws ParsingException if an item record contains an unmatched property and {@code ignoreUnmatchedProperty} is false
     * @throws ArithmeticException if a decoded integral value does not fit the numeric component type
     */
    private Object convertAvroArray(final Collection<?> source, final Type<?> targetType, final boolean ignoreUnmatchedProperty)
            throws IllegalArgumentException, ParsingException, ArithmeticException {
        // Type.valueOf(Object) went through the datum's string form, which only worked for numeric/boolean items
        // (Utf8, record, enum and bytes items failed or were lost), so convert item by item instead.
        // Deliberately stricter than that string round trip: each item follows the same rules as a List element or a
        // single field (a long 1/0 is not a boolean, 1.5 is not a BigInteger) instead of being re-parsed as text.
        final Type<?> elementType = targetType.elementType();
        final Object result = Array.newInstance(targetType.javaType().getComponentType(), source.size());
        int index = 0;

        for (final Object element : source) {
            // Type.valueOf(ByteBuffer) answers null for a numeric type, which would silently store 0/null here; the
            // string-based conversion this replaced threw NumberFormatException for such items, so keep failing.
            if (element instanceof ByteBuffer && isPrimitiveNumberClass(elementType.javaType())) {
                throw new NumberFormatException("An Avro bytes item cannot be converted to " + elementType.name());
            }

            final Object converted = convertAvroValue(element, elementType, ignoreUnmatchedProperty);

            // A null item keeps the primitive default (0, false, '\0') of a primitive array, as the
            // string-based conversion did and as a null primitive bean property does.
            if (converted != null) {
                Array.set(result, index, converted);
            }

            index++;
        }

        return result;
    }

    private static boolean isPrimitiveNumberClass(final Class<?> cls) {
        return cls == int.class || cls == Integer.class || cls == long.class || cls == Long.class || cls == double.class || cls == Double.class
                || cls == byte.class || cls == Byte.class || cls == short.class || cls == Short.class || cls == float.class || cls == Float.class;
    }

    /**
     * Converts an Avro record using the complete requested type, preserving explicit GenericRecord
     * targets and recursively converting typed bean properties or map values.
     *
     * @param <T> the result type
     * @param source the Avro record, or {@code null}
     * @param targetType the complete requested Java type
     * @param ignoreUnmatchedProperty whether a schema field without a matching bean property is skipped
     *        ({@code true}) or rejected ({@code false})
     * @return the converted value, or {@code null} for a null record
     * @throws IllegalArgumentException if the record cannot be converted to the target type
     * @throws ParsingException if a schema field has no matching bean property and
     *         {@code ignoreUnmatchedProperty} is {@code false}
     * @throws ArithmeticException if a decoded integral value does not fit the numeric type of its target element, property or map entry
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    private <T> T fromGenericRecord(final GenericRecord source, final Type<? extends T> targetType, final boolean ignoreUnmatchedProperty)
            throws IllegalArgumentException, ParsingException, ArithmeticException {
        if (source == null || targetType.javaType().isAssignableFrom(source.getClass())) {
            return (T) source;
        }

        if (targetType.isBean()) {
            final BeanInfo beanInfo = ParserUtil.getBeanInfo(targetType.reflectType());
            final Object result = beanInfo.createBeanResult();
            for (final Field field : source.getSchema().getFields()) {
                final PropInfo property = beanInfo.getPropInfo(field.name());

                // A schema that evolved by adding a field is read into the older bean: honour the configured
                // policy here, because BeanInfo.setPropValue(obj, name, value) fails for an unknown name anyway.
                if (property == null) {
                    if (!ignoreUnmatchedProperty) {
                        throw new ParsingException("Unknown property: " + field.name() + " in class: " + targetType.name());
                    }

                    continue;
                }

                // A read-only property (a computed getter on an @Entity, an @AccessFieldByMethod field without a setter)
                // is written by toGenericRecord but has no write path: skip its value as the JSON/XML readers skip a
                // serialize-only property. BeanInfo.setPropValue would reject it whatever ignoreUnmatchedProperty says.
                // A read-only property whose field declares DESERIALIZE_ONLY is not serialize-only and is still rejected
                // there (documented in the class description).
                if (property.isReadOnlyProperty && property.jsonXmlExpose == JsonXmlField.Direction.SERIALIZE_ONLY) {
                    continue;
                }

                // The value is read by field position, not by name: get(String) makes the record look the name up in
                // its schema again for every field (and answers null for a name it does not find), while the position
                // of a field taken from source.getSchema() addresses that field's slot directly.
                final Object value = source.get(field.pos());
                // A schema field with a null value is present, so it must replace any constructor/builder
                // default. PropInfo also supplies the Java default when the destination is primitive.
                if (property.isReadOnlyProperty) {
                    beanInfo.setPropValue(result, field.name(), convertAvroValue(value, property.jsonXmlType, ignoreUnmatchedProperty));
                } else {
                    property.setPropValue(result, convertAvroValue(value, property.jsonXmlType, ignoreUnmatchedProperty));
                }
            }
            return beanInfo.finishBeanResult(result);
        } else if (targetType.isMap()) {
            final Class<?> mapClass = targetType.javaType();
            final Type<?> keyType = targetType.parameterTypes().get(0);
            final Type<?> valueType = targetType.parameterTypes().get(1);
            final var creatorAndConverter = mapOfCreatorAndConverterForTargetType.get(mapClass);
            final Map<Object, Object> result = creatorAndConverter != null ? (Map<Object, Object>) creatorAndConverter._1.apply(mapClass)
                    : (java.util.EnumMap.class.isAssignableFrom(mapClass) ? newEnumMap(mapClass, keyType, null) : N.newMap((Class<Map>) mapClass));
            for (final Field field : source.getSchema().getFields()) {
                // Read by position rather than by name, as in the bean branch above: no per-field name lookup.
                result.put(convertAvroValue(field.name(), keyType, ignoreUnmatchedProperty),
                        convertAvroValue(source.get(field.pos()), valueType, ignoreUnmatchedProperty));
            }
            return (T) (creatorAndConverter != null ? creatorAndConverter._2.apply(result) : result);
        } else {
            throw new IllegalArgumentException("Unsupported record target type: " + targetType.name());
        }
    }
}
