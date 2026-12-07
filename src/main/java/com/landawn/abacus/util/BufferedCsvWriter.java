/*
 * Copyright (C) 2025 HaiYang Li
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

import java.io.OutputStream;
import java.io.Writer;

/**
 * A specialized writer for efficient CSV output with character escaping through
 * {@link #writeCharacter(char)} and the other {@code writeCharacter(...)} overloads.
 * This class extends {@link CharacterWriter} and provides optimized writing of CSV content
 * with RFC 4180 double-quote escaping or optional backslash escaping.
 *
 * <p>The {@code writeCharacter(...)} methods handle the following CSV escaping rules:</p>
 * <ul>
 *   <li>Double quotes ({@code "}) are escaped as {@code ""} or {@code \"} depending on configuration</li>
 *   <li>Backslashes ({@code \}) are passed through literally in the default (RFC 4180) mode; in
 *       backslash-escape mode they are escaped as {@code \\} (the backslash is the escape character there)</li>
 *   <li>Newlines and carriage returns are preserved literally within quoted field content</li>
 *   <li>Tabs, backspaces, form-feeds, other control characters, and Unicode line/paragraph separators
 *       are also preserved literally; CSV has no Unicode-escape decoding rule. Some of these
 *       characters fall outside RFC 4180's grammar, so callers requiring strict conformance
 *       must validate their field values separately.</li>
 * </ul>
 *
 * <p>The escape mode (double-quote vs backslash) is determined by the
 * {@code CsvUtil.isBackSlashEscapeCharForWrite()} setting.</p>
 *
 * <p>The ordinary {@code write(...)} methods write their arguments verbatim. Use them for CSV
 * structure such as delimiters and enclosing quotes, and use {@code writeCharacter(...)} for
 * field content that must be escaped.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * BufferedCsvWriter writer = Objectory.createBufferedCsvWriter();
 * try {
 *     writer.write("Name,Description\r\n");
 *     writer.write("Product A,\"");
 *     writer.writeCharacter("Contains a \"quoted\" value");
 *     writer.write("\"\r\n");
 *     String csv = writer.toString();
 * } finally {
 *     Objectory.recycle(writer);
 * }
 * }</pre>
 *
 * @see CsvUtil
 * @see CharacterWriter
 */
public final class BufferedCsvWriter extends CharacterWriter {
    /** Backslash-escape sequence used for double quotes when backslash escaping is enabled ({@code \"}). */
    private static final char[] BACK_SLASH_CHAR_ARRAY = "\\\"".toCharArray();
    // start
    // ======================================================================================================>>>
    /*
     * Copyright (C) 2010 Google Inc.
     *
     * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance
     * with the License. You may obtain a copy of the License at
     *
     * https://www.apache.org/licenses/LICENSE-2.0
     *
     * Unless required by applicable law or agreed to in writing, software distributed under the License is distributed
     * on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for
     * the specific language governing permissions and limitations under the License.
     */

    /**
     * Standard CSV character replacement mappings (RFC 4180 double-quote escaping).
     * Double quotes are escaped as {@code ""}; all other characters are preserved literally.
     * This includes control characters and Unicode line/paragraph separators.
     */
    static final char[][] REPLACEMENT_CHARS;

    /**
     * CSV character replacement mappings using backslash escaping.
     * Double quotes are escaped as {@code \"} instead of the RFC 4180 {@code ""} form,
     * and literal backslashes are escaped as {@code \\} (since the backslash is the
     * escape character in this mode).
     */
    static final char[][] REPLACEMENT_CHARS_BACK_SLASH;

    static {
        final int length = 128;
        REPLACEMENT_CHARS = new char[length][];

        // A CSV parser does not decode Unicode escapes. Preserve character data and escape only quotes.
        REPLACEMENT_CHARS['"'] = "\"\"".toCharArray();

        REPLACEMENT_CHARS_BACK_SLASH = REPLACEMENT_CHARS.clone();
        REPLACEMENT_CHARS_BACK_SLASH['"'] = BACK_SLASH_CHAR_ARRAY;
        // In backslash-escape mode the backslash IS the escape character, so a literal
        // backslash in the data must itself be escaped as \\. Leaving it unescaped corrupts
        // round-trips: "a\\b" would be read back as "a\b", and a literal backslash right
        // before a quote would merge with the \" escape and break the field structure.
        REPLACEMENT_CHARS_BACK_SLASH['\\'] = "\\\\".toCharArray();

    }

    /** The maximum index in the {@code REPLACEMENT_CHARS} array. */
    static final int LENGTH_OF_REPLACEMENT_CHARS = REPLACEMENT_CHARS.length - 1;

    // end

    // <<<======================================================================================================

    /**
     * Creates a new BufferedCsvWriter with an internal buffer.
     * The escape mode (double quote vs backslash) is determined by the
     * current CsvUtil configuration.
     *
     * <p>This constructor is package-private. Outside this package, obtain an instance
     * from the pool via {@link Objectory#createBufferedCsvWriter()}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BufferedCsvWriter writer = Objectory.createBufferedCsvWriter();
     * try {
     *     writer.write("field1,field2\n");
     *     writer.write("\"quoted value\",normal value\n");
     *     String csv = writer.toString();
     * } finally {
     *     Objectory.recycle(writer);
     * }
     * }</pre>
     *
     */
    BufferedCsvWriter() {
        super(CsvUtil.isBackSlashEscapeCharForWrite() ? REPLACEMENT_CHARS_BACK_SLASH : REPLACEMENT_CHARS);
    }

    /**
     * Creates a new BufferedCsvWriter that writes to the specified OutputStream.
     * Characters are encoded as UTF-8 ({@link IOUtil#DEFAULT_CHARSET}), independent of the
     * JVM's platform-default charset.
     * The escape mode is determined by the current CsvUtil configuration.
     *
     * <p>The {@code writeCharacter(...)} methods escape CSV special characters; the ordinary
     * {@code write(...)} methods write verbatim. Closing this writer also closes the underlying
     * {@code OutputStream}.</p>
     *
     * <p>This constructor is package-private. Outside this package, obtain an
     * instance from the pool via {@link Objectory#createBufferedCsvWriter(OutputStream)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (FileOutputStream fos = new FileOutputStream("data.csv")) {
     *     BufferedCsvWriter writer = Objectory.createBufferedCsvWriter(fos);
     *     try {
     *         writer.write("Name,Age,City\n");
     *         writer.write("John Doe,30,New York\n");
     *     } finally {
     *         Objectory.recycle(writer);
     *     }
     * }
     * }</pre>
     *
     * @param os the OutputStream to write to
     * @throws IllegalArgumentException if {@code os} is {@code null}
     */
    BufferedCsvWriter(final OutputStream os) throws IllegalArgumentException {
        super(os, CsvUtil.isBackSlashEscapeCharForWrite() ? REPLACEMENT_CHARS_BACK_SLASH : REPLACEMENT_CHARS);
    }

    /**
     * Creates a new BufferedCsvWriter that writes to the specified Writer.
     * The escape mode is determined by the current CsvUtil configuration.
     *
     * <p>The {@code writeCharacter(...)} methods escape CSV special characters; the ordinary
     * {@code write(...)} methods write verbatim. Closing this writer also closes the underlying
     * {@code Writer}.</p>
     *
     * <p>This constructor is package-private. Outside this package, obtain an
     * instance from the pool via {@link Objectory#createBufferedCsvWriter(Writer)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (FileWriter fw = new FileWriter("data.csv")) {
     *     BufferedCsvWriter writer = Objectory.createBufferedCsvWriter(fw);
     *     try {
     *         writer.write("Product,Price,Description\n");
     *         writer.write("Widget,19.99,\"A useful widget\"\n");
     *     } finally {
     *         Objectory.recycle(writer);
     *     }
     * }
     * }</pre>
     *
     * @param writer the Writer to write to
     * @throws NullPointerException if {@code writer} is {@code null}
     */
    BufferedCsvWriter(final Writer writer) throws NullPointerException {
        super(writer, CsvUtil.isBackSlashEscapeCharForWrite() ? REPLACEMENT_CHARS_BACK_SLASH : REPLACEMENT_CHARS);
    }

    /**
     * Checks if the writer is using backslash escaping for double quotes.
     *
     * <p>When {@code true}, double quotes are escaped as {@code \"} (backslash-quote) and
     * backslashes are escaped as {@code \\}.
     * When {@code false}, double quotes are escaped as {@code ""} (double-double-quote),
     * which is the standard RFC 4180 CSV escaping method.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BufferedCsvWriter writer = Objectory.createBufferedCsvWriter();
     * try {
     *     if (writer.isBackSlash()) {
     *         // Double quotes will be escaped as \"
     *     } else {
     *         // Double quotes will be escaped as ""
     *     }
     * } finally {
     *     Objectory.recycle(writer);
     * }
     * }</pre>
     *
     * @return {@code true} if using backslash escaping, {@code false} if using double-quote escaping
     */
    boolean isBackSlash() {
        return replacementsForChars['"'] == BACK_SLASH_CHAR_ARRAY;
    }
}
