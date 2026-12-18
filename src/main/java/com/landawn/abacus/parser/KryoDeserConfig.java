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

/**
 * Configuration class for Kryo deserialization operations.
 * This class extends {@link DeserializationConfig} so Kryo shares the same configuration type
 * hierarchy as other parsers.
 *
 * <p><b>Note:</b> {@link KryoParser} does <i>not</i> apply inherited settings such as
 * {@code ignoreUnmatchedProperty}, element/map types, or value-type maps. Kryo reconstructs
 * objects from binary class metadata (or the caller-supplied target type). The config type exists
 * for API symmetry and future extension; passing {@code null} is equivalent for current behavior.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * KryoParser parser = ParserFactory.createKryoParser();
 * String base64 = parser.serialize("Hello");
 * String value = parser.deserialize(base64, KryoDeserConfig.create(), String.class);
 * }</pre>
 *
 * @see DeserializationConfig
 * @see KryoParser
 */
public class KryoDeserConfig extends DeserializationConfig<KryoDeserConfig> {

    /**
     * Constructs a new {@code KryoDeserConfig} with default settings.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * KryoDeserConfig config = new KryoDeserConfig();
     * }</pre>
     *
     */
    public KryoDeserConfig() {
    }

    /**
     * Creates a new instance of {@code KryoDeserConfig} with default settings.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * KryoParser parser = ParserFactory.createKryoParser();
     * KryoDeserConfig config = KryoDeserConfig.create();
     * java.io.ByteArrayOutputStream data = new java.io.ByteArrayOutputStream();
     * parser.serialize("Hello", null, data);
     * String value = parser.deserialize(new java.io.ByteArrayInputStream(data.toByteArray()), config, String.class);
     * }</pre>
     *
     * @return a new {@code KryoDeserConfig} instance
     */
    public static KryoDeserConfig create() {
        return new KryoDeserConfig();
    }
}
