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

import org.apache.avro.Schema;

import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.util.N;

/**
 * Configuration class for Apache Avro deserialization operations.
 * Supply a reader {@link Schema} unless the target is a {@code SpecificRecord} or a collection
 * whose declared or configured element type is a {@code SpecificRecord}.
 *
 * <p><b>Settings applied by {@link AvroParser}:</b> {@link #getSchema()}/{@link #setSchema(Schema)},
 * the inherited element type ({@link #setElementType(Class)} and overloads) used when deserializing
 * collections, and {@link #setIgnoreUnmatchedProperty(boolean)}: while it is enabled (the default) a schema
 * field without a matching bean property is skipped, otherwise it is rejected with a
 * {@link com.landawn.abacus.exception.ParsingException}. Other inherited deserialization options (for
 * example map key/value types) are not consulted by the current Avro implementation.</p>
 *
 * <p>A configured element type overrides the declared element type of the outer collection.
 * For example, {@code setElementType(String.class)} converts Avro text values to Java strings
 * even when the target is a raw {@link java.util.List}.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * Schema schema = new Schema.Parser().parse(schemaString);
 * AvroDeserConfig config = AvroDeserConfig.create()
 *     .setSchema(schema)
 *     .setElementType(Person.class);
 *
 * List<Person> people = parser.deserialize(inputStream, config, List.class);
 * }</pre>
 *
 * @see DeserializationConfig
 * @see AvroSerConfig
 * @see AvroParser
 */
public class AvroDeserConfig extends DeserializationConfig<AvroDeserConfig> {
    private Schema schema;

    /**
     * Creates a new instance of {@code AvroDeserConfig} with default settings.
     */
    public AvroDeserConfig() {

    }

    /**
     * Gets the Avro schema used for deserialization.
     * The schema defines the expected structure of the data to be deserialized.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * AvroDeserConfig config = AvroDeserConfig.create();
     * Schema none = config.getSchema();  // returns null (not set)
     *
     * Schema schema = new Schema.Parser().parse(schemaJson);
     * config.setSchema(schema);
     * Schema current = config.getSchema();  // returns the configured schema
     * }</pre>
     *
     * @return the Avro schema, or {@code null} if not set
     */
    public Schema getSchema() {
        return schema;
    }

    /**
     * Sets the Avro schema for deserialization.
     * The schema is required unless the target is a {@code SpecificRecord} or a collection with a declared/configured {@code SpecificRecord} element type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String schemaJson = "{\"type\":\"record\",\"name\":\"User\"," +
     *     "\"fields\":[{\"name\":\"name\",\"type\":\"string\"}," +
     *     "{\"name\":\"age\",\"type\":\"int\"}]}";
     * Schema schema = new Schema.Parser().parse(schemaJson);
     * config.setSchema(schema);
     * }</pre>
     *
     * @param schema the Avro schema to use for deserialization
     * @return this instance for method chaining
     */
    public AvroDeserConfig setSchema(final Schema schema) {
        this.schema = schema;

        return this;
    }

    /**
     * Computes a hash code for this configuration based on its settings.
     *
     * <p>The hash code combines the schema setting with the hash code of the settings
     * inherited from the parent class.</p>
     *
     * @return a hash code value for this configuration
     */
    @Override
    public int hashCode() {
        return 31 * super.hashCode() + N.hashCode(schema);
    }

    /**
     * Compares this configuration with another object for equality.
     * Two configurations are considered equal if they are of exactly the same class, all settings
     * inherited from the parent class are equal (see {@link DeserializationConfig#equals(Object)}),
     * and they have the same schema.
     *
     * @param obj the object to compare with
     * @return {@code true} if the objects are equal, {@code false} otherwise
     */
    @SuppressFBWarnings
    @Override
    public boolean equals(final Object obj) {
        return this == obj || (obj instanceof AvroDeserConfig other && super.equals(obj) && N.equals(schema, other.schema));
    }

    /**
     * Returns a string representation of this configuration.
     *
     * <p>The string includes all configuration settings in the format:
     * {@code {ignoredPropNames=..., ignoreUnmatchedProperty=..., elementType=..., mapKeyType=..., mapValueType=..., valueTypeMap=..., beanInfoForValueTypes=..., schema=...}},
     * where {@code beanInfoForValueTypes=} uses the backing field name and prints the registered bean
     * {@link java.lang.reflect.Type} rather than the full {@code BeanInfo} descriptor.</p>
     *
     * @return a string representation of this configuration
     */
    @Override
    public String toString() {
        return "{ignoredPropNames=" + N.toString(getIgnoredPropNames()) + ", ignoreUnmatchedProperty=" + N.toString(isIgnoreUnmatchedProperty())
                + ", elementType=" + N.toString(elementType) + ", mapKeyType=" + N.toString(mapKeyType) + ", mapValueType=" + N.toString(mapValueType)
                + ", valueTypeMap=" + N.toString(valueTypeMap) + ", beanInfoForValueTypes=" + N.toString(beanTypeForValueTypes()) + ", schema="
                + N.toString(schema) + "}";
    }

    /**
     * Creates a new instance of {@code AvroDeserConfig} with default settings.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * AvroDeserConfig config = AvroDeserConfig.create()
     *     .setSchema(schema)
     *     .setElementType(Person.class);
     * }</pre>
     *
     * @return a new {@code AvroDeserConfig} instance
     */
    public static AvroDeserConfig create() {
        return new AvroDeserConfig();
    }
}
