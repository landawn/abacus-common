/*
 * Copyright (C) 2024 HaiYang Li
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

import com.landawn.abacus.annotation.Internal;

/**
 * A specialized writer for efficient XML output with character escaping through the
 * {@code writeCharacter(...)} methods.
 * This class extends {@link CharacterWriter} and provides optimized writing of XML content
 * with proper escaping of special XML characters.
 *
 * <p>The following characters are escaped by the {@code writeCharacter(...)} methods:</p>
 * <ul>
 *   <li>{@code &} becomes {@code &amp;}</li>
 *   <li>{@code <} becomes {@code &lt;}</li>
 *   <li>{@code >} becomes {@code &gt;}</li>
 *   <li>{@code "} becomes {@code &quot;}</li>
 *   <li>{@code '} becomes {@code &apos;}</li>
 *   <li>Control characters (0x00-0x1F) and the DEL character (0x7F) are escaped as numeric character references</li>
 * </ul>
 *
 * <p>This writer is designed for high-performance XML generation and automatically handles the
 * configured character substitutions. Escaping alone does not validate a complete XML document,
 * and callers remain responsible for choosing characters permitted by their XML version. It
 * provides three modes of operation: internal buffering, writing to an OutputStream, or writing
 * to another Writer.</p>
 *
 * <p>Note that escaping is performed only by the {@code writeCharacter(...)} methods
 * inherited from {@link CharacterWriter}. The plain {@code write(...)} methods write
 * their argument verbatim without escaping.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * BufferedXmlWriter writer = Objectory.createBufferedXmlWriter();
 * try {
 *     writer.write("<root><item>");
 *     writer.writeCharacter("Value with & special < > characters");
 *     writer.write("</item></root>");
 *     String xml = writer.toString();
 *     // Result: <root><item>Value with &amp; special &lt; &gt; characters</item></root>
 * } finally {
 *     Objectory.recycle(writer);
 * }
 * }</pre>
 *
 * @see CharacterWriter
 */
public final class BufferedXmlWriter extends CharacterWriter {

    // start
    // ======================================================================================================>>>
    /*
     * Copyright (C) 2010 Google Inc.
     *
     * Licensed under the Apache License, Version 2.0 (the "License"); you may
     * not use this file except in compliance with the License. You may obtain a
     * copy of the License at
     *
     * https://www.apache.org/licenses/LICENSE-2.0
     *
     * Unless required by applicable law or agreed to in writing, software
     * distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
     * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the
     * License for the specific language governing permissions and limitations
     * under the License.
     */

    /**
     * XML character replacement mappings.
     * The predefined XML entities are used for quotes, apostrophes, angle brackets, and ampersands.
     * Other control characters (U+0000 through U+001F and U+007F) are escaped as XML numeric character
     * references of the form <code>&amp;#xNN;</code> (for example U+001F becomes <code>&amp;#x1f;</code>).
     */
    static final char[][] REPLACEMENT_CHARS;

    static {
        REPLACEMENT_CHARS = new char[128][];

        for (int i = 0; i < Ascii.SP; i++) {
            REPLACEMENT_CHARS[i] = getHexString(i).toCharArray();
        }
        REPLACEMENT_CHARS[Ascii.DEL] = getHexString(Ascii.DEL).toCharArray();

        REPLACEMENT_CHARS['"'] = "&quot;".toCharArray();
        REPLACEMENT_CHARS['\''] = "&apos;".toCharArray();
        REPLACEMENT_CHARS['<'] = "&lt;".toCharArray();
        REPLACEMENT_CHARS['>'] = "&gt;".toCharArray();
        REPLACEMENT_CHARS['&'] = "&amp;".toCharArray();
    }

    /**
     * Tests whether a Unicode code point can occur in XML 1.0 character data.
     * A numeric character reference cannot make a forbidden code point legal.
     * The writer's escaping methods remain independent of the XML version.
     *
     * @param cp the code point to check
     * @return {@code true} for a permitted code point, including tab, LF, CR and supplementary characters
     */
    @Internal
    public static boolean isXml10Character(final int cp) {
        // Most text is in the first interval.
        return cp >= 0x20 && cp <= 0xD7FF || cp == 9 || cp == 10 || cp == 13 || cp >= 0xE000 && cp <= 0xFFFD || cp >= 0x10000 && cp <= 0x10FFFF;
    }

    /**
     * Finds the first UTF-16 code unit that cannot be represented in XML 1.0.
     * A valid surrogate pair encodes a permitted supplementary character.
     *
     * @param text the character data before escaping, or {@code null}
     * @return the first invalid code unit, or {@code -1} if the text is valid or {@code null}
     */
    @Internal
    public static int firstInvalidXml10Character(final CharSequence text) {
        if (text != null) {
            for (int i = 0, len = text.length(); i < len; i++) {
                final char ch = text.charAt(i);
                if (isXml10Character(ch)) {
                    continue;
                }
                if (!Character.isHighSurrogate(ch) || i + 1 == len || !Character.isLowSurrogate(text.charAt(i + 1))) {
                    return ch;
                }
                i++;
            }
        }

        return -1;
    }

    // A true result certifies both XML 1.0 validity and direct output without any
    // substitutions. Check surrogate pairs and less common code units on the full path.
    static boolean isSimpleXml10Text(final String value) {
        for (int i = 0, len = value.length(); i < len; i++) {
            final char ch = value.charAt(i);
            if (ch < REPLACEMENT_CHARS.length ? REPLACEMENT_CHARS[ch] != null : ch >= 0xD800) {
                return false;
            }
        }
        return true;
    }

    /**
     * Creates a new BufferedXmlWriter with an internal buffer.
     * The content is stored in memory and can be retrieved using {@link #toString()}.
     *
     * <p>This constructor is package-private. Outside this package, obtain an
     * instance from the pool via {@link Objectory#createBufferedXmlWriter()}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BufferedXmlWriter writer = Objectory.createBufferedXmlWriter();
     * try {
     *     writer.write("<element>content</element>");
     *     String xml = writer.toString();
     * } finally {
     *     Objectory.recycle(writer);
     * }
     * }</pre>
     *
     */
    BufferedXmlWriter() {
        super(REPLACEMENT_CHARS);
    }

    /**
     * Creates a new BufferedXmlWriter that writes to the specified OutputStream.
     * Characters are encoded as UTF-8 ({@link IOUtil#DEFAULT_CHARSET}), independent of the
     * JVM's platform-default charset.
     *
     * <p>The {@code writeCharacter(...)} methods escape XML special characters; the ordinary
     * {@code write(...)} methods write verbatim. Closing this writer also closes the underlying
     * {@code OutputStream}.</p>
     *
     * <p>This constructor is package-private. Outside this package, obtain an
     * instance from the pool via {@link Objectory#createBufferedXmlWriter(OutputStream)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (FileOutputStream fos = new FileOutputStream("output.xml")) {
     *     BufferedXmlWriter writer = Objectory.createBufferedXmlWriter(fos);
     *     try {
     *         writer.write("<?xml version=\"1.0\"?>");
     *         writer.write("<root>content</root>");
     *     } finally {
     *         Objectory.recycle(writer);
     *     }
     * }
     * }</pre>
     *
     * @param os the OutputStream to write to
     * @throws IllegalArgumentException if {@code os} is {@code null}
     */
    BufferedXmlWriter(final OutputStream os) throws IllegalArgumentException {
        super(os, REPLACEMENT_CHARS);
    }

    /**
     * Creates a new BufferedXmlWriter that writes to the specified Writer.
     *
     * <p>The {@code writeCharacter(...)} methods escape XML special characters; the ordinary
     * {@code write(...)} methods write verbatim. Closing this writer also closes the underlying
     * {@code Writer}.</p>
     *
     * <p>This constructor is package-private. Outside this package, obtain an
     * instance from the pool via {@link Objectory#createBufferedXmlWriter(Writer)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (FileWriter fw = new FileWriter("output.xml", Charsets.UTF_8)) {
     *     BufferedXmlWriter writer = Objectory.createBufferedXmlWriter(fw);
     *     try {
     *         writer.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>");
     *         writer.write("<root>content</root>");
     *     } finally {
     *         Objectory.recycle(writer);
     *     }
     * }
     * }</pre>
     *
     * @param writer the Writer to write to
     * @throws NullPointerException if {@code writer} is {@code null}
     */
    BufferedXmlWriter(final Writer writer) throws NullPointerException {
        super(writer, REPLACEMENT_CHARS);
    }

    /**
     * Returns {@link SK#CHAR_ZERO} (the {@code null} character, {@code '\0'}), meaning "no quotation
     * character" for XML element text content.
     *
     * <p>Nothing in this library currently calls this method; it has no effect on the output of this
     * writer or of XML serialization (it is unrelated to
     * {@link com.landawn.abacus.parser.XmlSerConfig#getCharQuotation()}).</p>
     *
     * @return {@link SK#CHAR_ZERO} (the {@code null} character {@code '\0'})
     */
    @SuppressWarnings("SameReturnValue")
    char getCharQuotation() {
        return SK.CHAR_ZERO;
    }
}
