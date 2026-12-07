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

package com.landawn.abacus.http;

/**
 * Enum representing various content formats for HTTP requests and responses.
 * Each format specifies a content type and content encoding combination.
 *
 * <p>This enum is used to define how data should be serialized/deserialized
 * and compressed/decompressed during HTTP communication.</p>
 *
 * <p><b>Matrix coverage (intentional limitations):</b> Compression variants
 * ({@code _LZ4}/{@code _SNAPPY}/{@code _GZIP}/{@code _BR}) are provided only for the
 * {@code JSON} and {@code XML} serialization formats. {@link #FORM_URL_ENCODED} and
 * {@link #KRYO} intentionally expose only their base (uncompressed) members; the enum cannot
 * represent a combined form/Kryo-plus-compression format. The compression-only members describe
 * compressed raw content, not a second format that can be combined with another enum value.
 * Brotli ({@code _BR}/{@link #BR}) is supported
 * on the <i>decode</i> (response) path only — see {@link HttpUtil#wrapOutputStream}, which
 * rejects Brotli on the encode (request) path because there is no bundled Brotli encoder.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * ContentFormat format = ContentFormat.JSON_GZIP;
 * String contentType = format.contentType();   // returns "application/json"
 * String encoding = format.contentEncoding();  // returns "gzip"
 * }</pre>
 *
 * @see HttpUtil#getContentFormat(String, String)
 * @see HttpSettings#setContentFormat(ContentFormat)
 */
public enum ContentFormat {
    /** No content format specified. */
    NONE("", ""), //
    /** JSON content format without compression. */
    JSON("application/json", ""), // //NOSONAR
    /** JSON content format with LZ4 compression. */
    JSON_LZ4("application/json", "lz4"), //
    /** JSON content format with Snappy compression. */
    JSON_SNAPPY("application/json", "snappy"), // //NOSONAR
    /** JSON content format with GZIP compression. */
    JSON_GZIP("application/json", "gzip"), //
    /** JSON content format with Brotli compression. */
    JSON_BR("application/json", "br"), //
    /** XML content format without compression. */
    XML("application/xml", ""), // //NOSONAR
    /** XML content format with LZ4 compression. */
    XML_LZ4("application/xml", "lz4"), //
    /** XML content format with Snappy compression. */
    XML_SNAPPY("application/xml", "snappy"), //
    /** XML content format with GZIP compression. */
    XML_GZIP("application/xml", "gzip"), //
    /** XML content format with Brotli compression. */
    XML_BR("application/xml", "br"), //
    /** Form URL encoded content format. */
    FORM_URL_ENCODED("application/x-www-form-urlencoded", ""), //
    /** Kryo serialization format. */
    KRYO("", "kryo"), //
    /** LZ4 compression only. */
    LZ4("", "lz4"), //
    /** Snappy compression only. */
    SNAPPY("", "snappy"), //
    /** GZIP compression only. */
    GZIP("", "gzip"), //
    /** Brotli compression only. */
    BR("", "br");

    private final String contentType;
    private final String contentEncoding;

    ContentFormat(final String contentType, final String contentEncoding) {
        this.contentType = contentType;
        this.contentEncoding = contentEncoding;
    }

    /**
     * Returns the MIME content type associated with this format.
     *
     * <p>The content type indicates the media type of the resource, such as
     * {@code "application/json"} for JSON data or {@code "application/xml"} for XML data.
     * An empty string is returned for formats that don't have a specific content type.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String json = ContentFormat.JSON_GZIP.contentType();  // returns "application/json"
     * String xml = ContentFormat.XML.contentType();         // returns "application/xml"
     * String none = ContentFormat.GZIP.contentType();       // returns "" (compression-only format)
     * }</pre>
     *
     * @return the content type string, or an empty string if not applicable
     */
    public String contentType() {
        return contentType;
    }

    /**
     * Returns the content encoding token associated with this format.
     *
     * <p>The content encoding typically indicates how the content has been compressed, such as
     * {@code "gzip"} for GZIP compression, {@code "lz4"} for LZ4 compression, or {@code "br"} for Brotli compression.
     * {@link #KRYO} returns {@code "kryo"}; an empty string is returned for all other uncompressed formats.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String gzip = ContentFormat.JSON_GZIP.contentEncoding();  // returns "gzip"
     * String br = ContentFormat.XML_BR.contentEncoding();       // returns "br"
     * String none = ContentFormat.JSON.contentEncoding();       // returns "" (no compression)
     * }</pre>
     *
     * @return the content encoding string ({@code "kryo"} for {@link #KRYO}), or an empty string if no content encoding is used
     */
    public String contentEncoding() {
        return contentEncoding;
    }
}
