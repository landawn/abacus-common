/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.landawn.abacus.util;

import java.io.IOException;
import java.io.StringWriter;
import java.io.Writer;
import java.util.Arrays;
import java.util.BitSet;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import com.landawn.abacus.annotation.MayReturnNull;

/**
 * Utility class for escaping and unescaping {@code String}s for
 * Java, JavaScript (EcmaScript), JSON, HTML, XML, and CSV contexts.
 *
 * <p>This class is thread-safe as all methods are stateless.</p>
 *
 * <p><b>Attribution:</b>
 * This class includes code adapted from Apache Commons Lang, Google Guava, and other
 * open source projects under the Apache License 2.0. Methods from these libraries may have been
 * modified for consistency, performance optimization, and null-safety enhancement.</p>
 */
@SuppressWarnings({ "java:S100", "java:S3878", "UnnecessaryUnicodeEscape", "SpellCheckingInspection" })
public final class EscapeUtil {
    /**
     * The linefeed character LF, <code>&#92;u000a</code> (Java escape {@code '\n'}).
     *
     * @see <a href="http://docs.oracle.com/javase/specs/jls/se7/html/jls-3.html#jls-3.10.6">JLS: Escape Sequences
     *      for Character and String Literals</a>
     */
    static final char LF = '\n';

    /**
     * The carriage-return character CR, <code>&#92;u000d</code> (Java escape {@code '\r'}).
     *
     * @see <a href="http://docs.oracle.com/javase/specs/jls/se7/html/jls-3.html#jls-3.10.6">JLS: Escape Sequences
     *      for Character and String Literals</a>
     */
    static final char CR = '\r';

    /* ESCAPE TRANSLATORS */

    private static final JavaStyleEscaper JAVA_ESCAPER = JavaStyleEscaper.of(new String[][] { { "\"", "\\\"" }, { "\\", "\\\\" } });
    private static final JavaStyleEscaper ECMASCRIPT_ESCAPER = JavaStyleEscaper
            .of(new String[][] { { "'", "\\'" }, { "\"", "\\\"" }, { "\\", "\\\\" }, { "/", "\\/" } });
    private static final JavaStyleEscaper JSON_ESCAPER = JavaStyleEscaper.of(new String[][] { { "\"", "\\\"" }, { "\\", "\\\\" }, { "/", "\\/" } });

    /**
     * Translator object for escaping Java.
     *
     * <p>While {@link #escapeJava(String)} is the expected method of use, this
     * object allows the Java escaping functionality to be used
     * as the foundation for a custom translator.</p>
     */
    public static final CharSequenceTranslator ESCAPE_JAVA = JAVA_ESCAPER;

    /**
     * Translator object for escaping EcmaScript/JavaScript.
     *
     * <p>While {@link #escapeEcmaScript(String)} is the expected method of use, this
     * object allows the EcmaScript escaping functionality to be used
     * as the foundation for a custom translator.</p>
     */
    public static final CharSequenceTranslator ESCAPE_ECMASCRIPT = ECMASCRIPT_ESCAPER;

    /**
     * Translator object for escaping JSON.
     *
     * <p>While {@link #escapeJson(String)} is the expected method of use, this
     * object allows the JSON escaping functionality to be used
     * as the foundation for a custom translator.</p>
     */
    public static final CharSequenceTranslator ESCAPE_JSON = JSON_ESCAPER;

    /**
     * Translator object for escaping XML 1.0.
     *
     * <p>While {@link #escapeXml10(String)} is the expected method of use, this
     * object allows the XML escaping functionality to be used
     * as the foundation for a custom translator.</p>
     */
    public static final CharSequenceTranslator ESCAPE_XML10 = new AggregateTranslator(
            new LookupTranslator(mergeTables(EntityArrays.basicEscape(), EntityArrays.aposEscape(),
                    new String[][] { { "\u0000", Strings.EMPTY }, { "\u0001", Strings.EMPTY }, { "\u0002", Strings.EMPTY }, { "\u0003", Strings.EMPTY },
                            { "\u0004", Strings.EMPTY }, { "\u0005", Strings.EMPTY }, { "\u0006", Strings.EMPTY }, { "\u0007", Strings.EMPTY },
                            { "\u0008", Strings.EMPTY }, { "\u000b", Strings.EMPTY }, { "\u000c", Strings.EMPTY }, { "\u000e", Strings.EMPTY },
                            { "\u000f", Strings.EMPTY }, { "\u0010", Strings.EMPTY }, { "\u0011", Strings.EMPTY }, { "\u0012", Strings.EMPTY },
                            { "\u0013", Strings.EMPTY }, { "\u0014", Strings.EMPTY }, { "\u0015", Strings.EMPTY }, { "\u0016", Strings.EMPTY },
                            { "\u0017", Strings.EMPTY }, { "\u0018", Strings.EMPTY }, { "\u0019", Strings.EMPTY }, { "\u001a", Strings.EMPTY },
                            { "\u001b", Strings.EMPTY }, { "\u001c", Strings.EMPTY }, { "\u001d", Strings.EMPTY }, { "\u001e", Strings.EMPTY },
                            { "\u001f", Strings.EMPTY }, { "\ufffe", Strings.EMPTY }, { "\uffff", Strings.EMPTY } })),
            NumericEntityEscaper.between(0x7f, 0x84), NumericEntityEscaper.between(0x86, 0x9f), new UnicodeUnpairedSurrogateRemover());

    /**
     * Translator object for escaping XML 1.1.
     *
     * <p>While {@link #escapeXml11(String)} is the expected method of use, this
     * object allows the XML escaping functionality to be used
     * as the foundation for a custom translator.</p>
     */
    public static final CharSequenceTranslator ESCAPE_XML11 = new AggregateTranslator(
            new LookupTranslator(mergeTables(EntityArrays.basicEscape(), EntityArrays.aposEscape(),
                    new String[][] { { "\u0000", Strings.EMPTY }, { "\u000b", "&#11;" }, { "\u000c", "&#12;" }, { "\ufffe", Strings.EMPTY },
                            { "\uffff", Strings.EMPTY } })),
            NumericEntityEscaper.between(0x1, 0x8), NumericEntityEscaper.between(0xe, 0x1f), NumericEntityEscaper.between(0x7f, 0x84),
            NumericEntityEscaper.between(0x86, 0x9f), new UnicodeUnpairedSurrogateRemover());

    /**
     * Translator object for escaping HTML version 3.0.
     *
     * <p>While {@link #escapeHtml3(String)} is the expected method of use, this
     * object allows the HTML escaping functionality to be used
     * as the foundation for a custom translator.</p>
     */
    public static final CharSequenceTranslator ESCAPE_HTML3 = new LookupTranslator(mergeTables(EntityArrays.basicEscape(), EntityArrays.iso8859_1Escape()));

    /**
     * Translator object for escaping HTML version 4.0.
     *
     * <p>While {@link #escapeHtml4(String)} is the expected method of use, this
     * object allows the HTML escaping functionality to be used
     * as the foundation for a custom translator.</p>
     */
    public static final CharSequenceTranslator ESCAPE_HTML4 = new LookupTranslator(
            mergeTables(EntityArrays.basicEscape(), EntityArrays.iso8859_1Escape(), EntityArrays.html40ExtendedEscape()));

    /**
     * Translator object for escaping individual Comma Separated Values.
     *
     * <p>While {@link #escapeCsv(String)} is the expected method of use, this
     * object allows the CSV escaping functionality to be used
     * as the foundation for a custom translator.</p>
     */
    public static final CharSequenceTranslator ESCAPE_CSV = new CsvEscaper();

    /* UNESCAPE TRANSLATORS */

    /**
     * Translator object for unescaping escaped Java.
     *
     * <p>While {@link #unescapeJava(String)} is the expected method of use, this
     * object allows the Java unescaping functionality to be used
     * as the foundation for a custom translator.</p>
     */
    public static final CharSequenceTranslator UNESCAPE_JAVA = new AggregateTranslator(new OctalUnescaper(), new UnicodeUnescaper(), new LookupTranslator(
            mergeTables(EntityArrays.javaCtrlCharsUnescape(), new String[][] { { "\\\\", "\\" }, { "\\\"", "\"" }, { "\\'", "'" }, { "\\", "" } })));

    /**
     * Translator object for unescaping escaped EcmaScript.
     *
     * <p>While {@link #unescapeEcmaScript(String)} is the expected method of use, this
     * object allows the EcmaScript unescaping functionality to be used
     * as the foundation for a custom translator.</p>
     */
    public static final CharSequenceTranslator UNESCAPE_ECMASCRIPT = UNESCAPE_JAVA;

    /**
     * Translator object for unescaping escaped JSON.
     *
     * <p>While {@link #unescapeJson(String)} is the expected method of use, this
     * object allows the JSON unescaping functionality to be used
     * as the foundation for a custom translator.</p>
     */
    public static final CharSequenceTranslator UNESCAPE_JSON = UNESCAPE_JAVA;

    /**
     * Translator object for unescaping escaped HTML 3.0.
     *
     * <p>While {@link #unescapeHtml3(String)} is the expected method of use, this
     * object allows the HTML unescaping functionality to be used
     * as the foundation for a custom translator.</p>
     */
    public static final CharSequenceTranslator UNESCAPE_HTML3 = new AggregateTranslator(
            new LookupTranslator(mergeTables(EntityArrays.basicUnescape(), EntityArrays.iso8859_1Unescape())), new NumericEntityUnescaper());

    /**
     * Translator object for unescaping escaped HTML 4.0.
     *
     * <p>While {@link #unescapeHtml4(String)} is the expected method of use, this
     * object allows the HTML unescaping functionality to be used
     * as the foundation for a custom translator.</p>
     */
    public static final CharSequenceTranslator UNESCAPE_HTML4 = new AggregateTranslator(
            new LookupTranslator(mergeTables(EntityArrays.basicUnescape(), EntityArrays.iso8859_1Unescape(), EntityArrays.html40ExtendedUnescape())),
            new NumericEntityUnescaper());

    /**
     * Translator object for unescaping escaped XML.
     *
     * <p>While {@link #unescapeXml(String)} is the expected method of use, this
     * object allows the XML unescaping functionality to be used
     * as the foundation for a custom translator.</p>
     */
    public static final CharSequenceTranslator UNESCAPE_XML = new AggregateTranslator(
            new LookupTranslator(mergeTables(EntityArrays.basicUnescape(), EntityArrays.aposUnescape())), new NumericEntityUnescaper());

    /**
     * Translator object for unescaping escaped Comma Separated Value entries.
     *
     * <p>While {@link #unescapeCsv(String)} is the expected method of use, this
     * object allows the CSV unescaping functionality to be used
     * as the foundation for a custom translator.</p>
     */
    public static final CharSequenceTranslator UNESCAPE_CSV = new CsvUnescaper();

    /* Helper functions */

    /**
     * Private constructor to prevent instantiation of this utility class.
     *
     * <p>Instead, the class should be used as:</p>
     * <pre>{@code EscapeUtil.escapeJava("foo"); }</pre>
     */
    private EscapeUtil() {

    }

    /**
     * Escapes characters in a string using Java String literal rules, converting special characters
     * to their escaped representations (e.g., newline to {@code \n}, tab to {@code \t}).
     *
     * <p>This method properly handles quotes and control characters including tab, backslash, carriage return,
     * form feed, and others. Characters outside the ASCII range U+0020 through U+007F are converted to
     * Unicode escape sequences (<code>&#92;uXXXX</code>).</p>
     *
     * <p>The resulting string can be safely embedded in Java source code as a string literal.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String line = EscapeUtil.escapeJava("Hello\nWorld");     // returns "Hello\\nWorld"
     * String quote = EscapeUtil.escapeJava("He said \"Hi\"");  // returns "He said \\\"Hi\\\""
     * String path = EscapeUtil.escapeJava("C:\\temp\\file");   // returns "C:\\\\temp\\\\file"
     * String absent = EscapeUtil.escapeJava(null);             // returns null
     * }</pre>
     *
     * @param input the string to escape, which may be null
     * @return the escaped string safe for use in Java code, or {@code null} if {@code null} input
     * @throws ArithmeticException if the escaped text exceeds the maximum supported array length
     * @see #unescapeJava(String)
     * @see #escapeEcmaScript(String)
     */
    @MayReturnNull
    public static String escapeJava(final String input) throws ArithmeticException {
        return JAVA_ESCAPER.escape(input);
    }

    /**
     * Escapes characters in a string using EcmaScript (JavaScript/ActionScript) String rules,
     * converting special characters to their escaped representations.
     *
     * <p>This method escapes single quotes, double quotes, forward slashes, and control characters.
     * Like {@link #escapeJava(String)}, it handles tab, backslash, carriage return, form feed, etc.
     * The key difference is that EcmaScript also escapes single quotes ({@code '}) and
     * forward slashes ({@code /}).</p>
     *
     * <p>The result is the content of a single-quoted or double-quoted JavaScript or ActionScript string
     * literal; surrounding quotes are not added. It is not an encoder for template literals.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String apostrophe = EscapeUtil.escapeEcmaScript("Don't stop");  // returns "Don\\'t stop"
     * String scriptEnd = EscapeUtil.escapeEcmaScript("</script>");    // returns "<\\/script>"
     * String quote = EscapeUtil.escapeEcmaScript("He said \"Hi\"");   // returns "He said \\\"Hi\\\""
     * String absent = EscapeUtil.escapeEcmaScript(null);              // returns null
     * }</pre>
     *
     * @param input the string to escape, which may be null
     * @return the escaped string safe for use in EcmaScript code, or {@code null} if {@code null} input
     * @throws ArithmeticException if the escaped text exceeds the maximum supported array length
     * @see #unescapeEcmaScript(String)
     * @see #escapeJava(String)
     */
    @MayReturnNull
    public static String escapeEcmaScript(final String input) throws ArithmeticException {
        return ECMASCRIPT_ESCAPER.escape(input);
    }

    /**
     * Escapes characters in a string using JSON String rules as defined in RFC 4627,
     * converting special characters to their JSON-safe escaped representations.
     *
     * <p>This method escapes double quotes, backslashes, forward slashes, and control characters.
     * Control characters (tab, newline, carriage return, etc.) are converted to their escape sequences
     * (e.g., {@code \t}, {@code \n}, {@code \r}). Characters outside the range U+0020 through U+007F are
     * converted to Unicode escape sequences; the DEL character U+007F itself is left as-is, which JSON permits.</p>
     *
     * <p>The resulting string can be safely embedded as a JSON string value.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String line = EscapeUtil.escapeJson("Hello\nWorld");    // returns "Hello\\nWorld"
     * String path = EscapeUtil.escapeJson("path/to/file");    // returns "path\\/to\\/file"
     * String quote = EscapeUtil.escapeJson("Say \"Hello\"");  // returns "Say \\\"Hello\\\""
     * String absent = EscapeUtil.escapeJson(null);            // returns null
     * }</pre>
     *
     * @param input the string to escape, which may be null
     * @return the escaped string safe for use in JSON, or {@code null} if {@code null} input
     * @throws ArithmeticException if the escaped text exceeds the maximum supported array length
     * @see <a href="http://www.ietf.org/rfc/rfc4627.txt">RFC 4627 - JSON</a>
     * @see #unescapeJson(String)
     */
    @MayReturnNull
    public static String escapeJson(final String input) throws ArithmeticException {
        return JSON_ESCAPER.escape(input);
    }

    /** The String path and the composable Writer path share the same punctuation and control mappings. */
    private static final class JavaStyleEscaper extends AggregateTranslator {
        // Zero passes the ASCII unit through. 'u' introduces a four-digit Unicode escape.
        private final char[] suffixes = new char[128];

        static JavaStyleEscaper of(final String[][] punctuation) {
            return new JavaStyleEscaper(mergeTables(punctuation, EntityArrays.javaCtrlCharsEscape()));
        }

        private JavaStyleEscaper(final String[][] pairs) {
            super(new LookupTranslator(pairs), JavaUnicodeEscaper.outsideOf(32, 0x7f));
            Arrays.fill(suffixes, 0, 32, 'u');

            for (final String[] pair : pairs) {
                suffixes[pair[0].charAt(0)] = pair[1].charAt(1);
            }
        }

        private char suffix(final char ch) {
            return ch < suffixes.length ? suffixes[ch] : 'u';
        }

        @MayReturnNull
        String escape(final String input) {
            if (input == null) {
                return null;
            }

            final int len = input.length();
            if (len == 0) {
                return Strings.EMPTY;
            }

            int first = 0;
            while (first < len && suffix(input.charAt(first)) == 0) {
                first++;
            }

            if (first == len) {
                return new String(input); // Preserve the fresh result while sharing immutable storage.
            }

            // Each UTF-16 unit has its own escape, even in a surrogate pair. Count before allocating
            // to avoid buffer growth and a temporary String for every supplementary code point.
            long size = len;
            for (int i = first; i < len; i++) {
                final char suffix = suffix(input.charAt(i));
                if (suffix != 0) {
                    size += suffix == 'u' ? 5 : 1;
                }
            }

            final StringBuilder result = new StringBuilder(N.checkedResultSize(size));
            result.append(input, 0, first);

            for (int i = first; i < len; i++) {
                final char ch = input.charAt(i);
                final char suffix = suffix(ch);

                if (suffix == 0) {
                    result.append(ch);
                } else if (suffix == 'u') {
                    appendUnicodeEscape(result, ch);
                } else {
                    result.append('\\').append(suffix);
                }
            }

            return result.toString();
        }
    }

    /**
     * Unescapes a string containing Java String literal escape sequences, converting them back to
     * their original characters (e.g., {@code \n} to newline, {@code \t} to tab).
     *
     * <p>This method reverses the escaping performed by {@link #escapeJava(String)}. It processes
     * standard Java escape sequences including {@code \t}, {@code \n}, {@code \r}, {@code \f},
     * {@code \\}, {@code \"}, {@code \'}, octal sequences ({@code \0} to {@code \377}), and
     * Unicode sequences (<code>&#92;uXXXX</code>). Unknown escape sequences lose the
     * backslash. A trailing backslash is discarded.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String line = EscapeUtil.unescapeJava("Hello\\nWorld");                         // contains a newline
     * String quote = EscapeUtil.unescapeJava("He said \\\"Hi\\\"");                   // returns "He said \"Hi\""
     * String hello = EscapeUtil.unescapeJava("\\u0048\\u0065\\u006C\\u006C\\u006F");  // returns "Hello"
     * String absent = EscapeUtil.unescapeJava(null);                                  // returns null
     * }</pre>
     *
     * @param input the string to unescape, which may be null
     * @return the unescaped string, or {@code null} if {@code null} input
     * @throws IllegalArgumentException if the input contains a malformed Unicode escape (fewer than 4 hex digits, or
     *         non-hex digits, after <code>&#92;u</code>).
     * @see #escapeJava(String)
     */
    @MayReturnNull
    public static String unescapeJava(final String input) throws IllegalArgumentException {
        if (isUnchangedByJavaStyleUnescaper(input)) {
            return new String(input); // the same fresh String the translator path would build, without the char-by-char copy
        }

        return UNESCAPE_JAVA.translate(input);
    }

    // True if UNESCAPE_JAVA (also UNESCAPE_ECMASCRIPT and UNESCAPE_JSON) would copy the non-empty input unchanged: each
    // of its translators (octal, unicode, and the two lookup tables) consumes input only at a backslash, so for input
    // without one the translator path copies every char into a fresh String and can throw nothing. null and "" keep the
    // translator path. Keep this in step with the UNESCAPE_JAVA definition.
    private static boolean isUnchangedByJavaStyleUnescaper(final String input) {
        return input != null && !input.isEmpty() && input.indexOf('\\') < 0;
    }

    /**
     * Unescapes a string containing EcmaScript (JavaScript/ActionScript) escape sequences,
     * converting them back to their original characters.
     *
     * <p>This method reverses the escaping performed by {@link #escapeEcmaScript(String)}.
     * It processes escape sequences including {@code \'}, {@code \"}, {@code \/}, {@code \\},
     * {@code \t}, {@code \n}, {@code \r}, {@code \f}, and Unicode sequences.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String apostrophe = EscapeUtil.unescapeEcmaScript("Don\\'t stop");  // returns "Don't stop"
     * String scriptEnd = EscapeUtil.unescapeEcmaScript("<\\/script>");    // returns "</script>"
     * String absent = EscapeUtil.unescapeEcmaScript(null);                // returns null
     * }</pre>
     *
     * @param input the string to unescape, which may be null
     * @return the unescaped string, or {@code null} if {@code null} input
     * @throws IllegalArgumentException if the input contains a malformed Unicode escape (fewer than 4 hex digits, or
     *         non-hex digits, after <code>&#92;u</code>).
     * @see #escapeEcmaScript(String)
     * @see #unescapeJava(String)
     */
    @MayReturnNull
    public static String unescapeEcmaScript(final String input) throws IllegalArgumentException {
        if (isUnchangedByJavaStyleUnescaper(input)) {
            return new String(input); // the same fresh String the translator path would build, without the char-by-char copy
        }

        return UNESCAPE_ECMASCRIPT.translate(input);
    }

    /**
     * Unescapes a string containing JSON-style escape sequences.
     *
     * <p>This method reverses the escaping performed by {@link #escapeJson(String)}.
     * It processes JSON escape sequences including {@code \"}, {@code \/}, {@code \\},
     * {@code \b}, {@code \f}, {@code \n}, {@code \r}, {@code \t}, and Unicode sequences
     * (<code>&#92;uXXXX</code>). For compatibility this method shares the Java unescaper, so it is
     * deliberately permissive and also accepts forms (including octal escapes and {@code \'})
     * that strict JSON syntax rejects. It is a text transformation, not a JSON validator.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String line = EscapeUtil.unescapeJson("Hello\\nWorld");       // contains a newline
     * String path = EscapeUtil.unescapeJson("path\\/to\\/file");    // returns "path/to/file"
     * String quote = EscapeUtil.unescapeJson("Say \\\"Hello\\\"");  // returns "Say \"Hello\""
     * String absent = EscapeUtil.unescapeJson(null);                // returns null
     * }</pre>
     *
     * @param input the string to unescape, which may be null
     * @return the unescaped string, or {@code null} if {@code null} input
     * @throws IllegalArgumentException if the input contains a malformed Unicode escape (fewer than 4 hex digits, or
     *         non-hex digits, after <code>&#92;u</code>).
     * @see #escapeJson(String)
     * @see #unescapeJava(String)
     */
    @MayReturnNull
    public static String unescapeJson(final String input) throws IllegalArgumentException {
        if (isUnchangedByJavaStyleUnescaper(input)) {
            return new String(input); // the same fresh String the translator path would build, without the char-by-char copy
        }

        return UNESCAPE_JSON.translate(input);
    }

    // HTML and XML
    //--------------------------------------------------------------------------

    /**
     * Escapes characters in a string using HTML 4.0 entities, converting special characters
     * to their HTML entity representations (e.g., {@code <} to {@code &lt;}, {@code &} to {@code &amp;}).
     *
     * <p>This method supports all known HTML 4.0 entities including basic entities ({@code <}, {@code >},
     * {@code &}, {@code "}), ISO-8859-1 characters, and extended HTML 4.0 entities for symbols,
     * mathematical characters, Greek letters, etc.</p>
     *
     * <p>Note: The apostrophe entity ({@code &apos;}) is not a legal HTML 4.0 entity and is not used.
     * For XML escaping that includes {@code &apos;}, use {@link #escapeXml10(String)} or
     * {@link #escapeXml11(String)}.</p>
     *
     * <p><b>Not sufficient for every HTML context.</b> Because {@code '} is left as-is, the result is
     * <i>not</i> safe to drop into a single-quoted or unquoted attribute value, where an apostrophe
     * closes the attribute. It is also not safe inside {@code <script>}, {@code <style>}, a URL, or a
     * comment, none of which are ordinary HTML text. Use a context-aware encoder for those; use this
     * for element text and double-quoted attribute values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String element = EscapeUtil.escapeHtml4("<p>Hello</p>");      // returns "&lt;p&gt;Hello&lt;/p&gt;"
     * String ampersand = EscapeUtil.escapeHtml4("bread & butter");  // returns "bread &amp; butter"
     * String quote = EscapeUtil.escapeHtml4("\"quoted\"");          // returns "&quot;quoted&quot;"
     * String absent = EscapeUtil.escapeHtml4(null);                 // returns null
     * }</pre>
     *
     * @param input the string to escape, which may be null
     * @return the escaped string, suitable as HTML 4.0 <i>element text</i>, or {@code null} if
     *         {@code null} input
     * @see <a href="http://www.w3.org/TR/html401/charset.html#h-5.3">HTML 4.01 Character References</a>
     * @see #unescapeHtml4(String)
     * @see #escapeHtml3(String)
     */
    @MayReturnNull
    public static String escapeHtml4(final String input) {
        if (input != null && !input.isEmpty() && isUnchangedByHtmlEscaper(input)) {
            return new String(input);
        }

        return ESCAPE_HTML4.translate(input);
    }

    /**
     * Escapes characters in a string using HTML 3.0 entities, a subset of HTML 4.0 entities.
     *
     * <p>This method supports only HTML 3.0 entities, which include basic entities ({@code <}, {@code >},
     * {@code &}, {@code "}) and ISO-8859-1 characters. For more comprehensive entity support including
     * symbols, mathematical characters, and Greek letters, use {@link #escapeHtml4(String)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String element = EscapeUtil.escapeHtml3("<div>");    // returns "&lt;div&gt;"
     * String ampersand = EscapeUtil.escapeHtml3("A & B");  // returns "A &amp; B"
     * String absent = EscapeUtil.escapeHtml3(null);        // returns null
     * }</pre>
     *
     * @param input the string to escape, which may be null
     * @return the escaped string, suitable as HTML 3.0 <i>element text</i>, or {@code null} if
     *         {@code null} input
     * @see #unescapeHtml3(String)
     * @see #escapeHtml4(String)
     */
    @MayReturnNull
    public static String escapeHtml3(final String input) {
        if (input != null && !input.isEmpty() && isUnchangedByHtmlEscaper(input)) {
            return new String(input);
        }

        return ESCAPE_HTML3.translate(input);
    }

    // Every key in basicEscape is '"', '&', '<', or '>', and every key in iso8859_1Escape and html40ExtendedEscape
    // has char value >= 0xA0. Keep in step with ESCAPE_HTML3 and ESCAPE_HTML4.
    private static boolean isUnchangedByHtmlEscaper(final String input) {
        for (int i = 0, len = input.length(); i < len; i++) {
            final char ch = input.charAt(i);

            if (ch >= 0xA0 || ch == '"' || ch == '&' || ch == '<' || ch == '>') {
                return false;
            }
        }

        return true;
    }

    //-----------------------------------------------------------------------

    /**
     * Unescapes a string containing HTML 4.0 entities, converting them back to their
     * corresponding Unicode characters.
     *
     * <p>This method reverses the escaping performed by {@link #escapeHtml4(String)}.
     * It supports all HTML 4.0 entities including basic entities, ISO-8859-1 entities,
     * and extended HTML 4.0 entities. It also handles numeric character references
     * (e.g., {@code &#65;} or {@code &#x41;}).</p>
     *
     * <p>Unrecognized entities are left unchanged in the output string.</p>
     *
     * <p><b>&#9888;&#65039; Note:</b> Numeric character references that parse to an integer above
     * Unicode's maximum code point ({@code 0x10FFFF}) throw {@link IllegalArgumentException}
     * during code point conversion; non-numeric or overflowing numeric references are left unchanged.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String element = EscapeUtil.unescapeHtml4("<p>Hello</p>");          // unchanged
     * String ampersand = EscapeUtil.unescapeHtml4("bread &amp; butter");  // returns "bread & butter"
     * String copyright = EscapeUtil.unescapeHtml4("&copy; 2024");         // returns the copyright sign followed by 2024
     * String letter = EscapeUtil.unescapeHtml4("&#65;");                  // returns "A"
     * String absent = EscapeUtil.unescapeHtml4(null);                     // returns null
     * }</pre>
     *
     * @param input the string to unescape, which may be null
     * @return the unescaped string, or {@code null} if {@code null} input
     * @throws IllegalArgumentException if a numeric character reference parses above Unicode's maximum code point.
     *         Note that a reference to a surrogate code point (for example {@code &#xD800;}) is <i>not</i>
     *         rejected: it produces an unpaired surrogate, which is not a Unicode scalar value and which
     *         strict encoders reject.
     * @see #escapeHtml4(String)
     */
    @MayReturnNull
    public static String unescapeHtml4(final String input) throws IllegalArgumentException {
        if (isUnchangedByEntityUnescaper(input)) {
            return new String(input);
        }

        return UNESCAPE_HTML4.translate(input);
    }

    /**
     * Unescapes a string containing HTML 3.0 entities, converting them back to their
     * corresponding Unicode characters.
     *
     * <p>This method reverses the escaping performed by {@link #escapeHtml3(String)}.
     * It supports only HTML 3.0 entities (basic entities and ISO-8859-1 entities) and
     * numeric character references. For extended HTML 4.0 entities, use {@link #unescapeHtml4(String)}.</p>
     *
     * <p><b>&#9888;&#65039; Note:</b> Numeric character references that parse to an integer above
     * Unicode's maximum code point ({@code 0x10FFFF}) throw {@link IllegalArgumentException}
     * during code point conversion; non-numeric or overflowing numeric references are left unchanged.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String element = EscapeUtil.unescapeHtml3("<div>");        // unchanged
     * String ampersand = EscapeUtil.unescapeHtml3("A &amp; B");  // returns "A & B"
     * String absent = EscapeUtil.unescapeHtml3(null);            // returns null
     * }</pre>
     *
     * @param input the string to unescape, which may be null
     * @return the unescaped string, or {@code null} if {@code null} input
     * @throws IllegalArgumentException if a numeric character reference parses above Unicode's maximum code point.
     *         Note that a reference to a surrogate code point (for example {@code &#xD800;}) is <i>not</i>
     *         rejected: it produces an unpaired surrogate, which is not a Unicode scalar value and which
     *         strict encoders reject.
     * @see #escapeHtml3(String)
     * @see #unescapeHtml4(String)
     */
    @MayReturnNull
    public static String unescapeHtml3(final String input) throws IllegalArgumentException {
        if (isUnchangedByEntityUnescaper(input)) {
            return new String(input);
        }

        return UNESCAPE_HTML3.translate(input);
    }

    // All named and numeric character references in UNESCAPE_HTML3, UNESCAPE_HTML4, and UNESCAPE_XML start with '&'.
    private static boolean isUnchangedByEntityUnescaper(final String input) {
        return input != null && !input.isEmpty() && input.indexOf('&') < 0;
    }

    /**
     * Escapes characters in a string using XML 1.0 entities and removes characters that are
     * invalid in XML 1.0.
     *
     * <p>This method converts special characters to their XML entity representations:
     * {@code <} to {@code &lt;}, {@code >} to {@code &gt;}, {@code &} to {@code &amp;},
     * {@code "} to {@code &quot;}, and {@code '} to {@code &apos;}.</p>
     *
     * <p>XML 1.0 is a text-only format that cannot represent certain control characters
     * or unpaired Unicode surrogate codepoints. This method removes characters outside
     * the valid XML 1.0 ranges:</p>
     * <ul>
     * <li>Valid: {@code #x9 | #xA | #xD | [#x20-#xD7FF] | [#xE000-#xFFFD] | [#x10000-#x10FFFF]}</li>
     * <li>Additionally escapes: {@code [#x7F-#x84] | [#x86-#x9F]}</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String element = EscapeUtil.escapeXml10("<root>data</root>");  // returns "&lt;root&gt;data&lt;/root&gt;"
     * String ampersand = EscapeUtil.escapeXml10("A & B");            // returns "A &amp; B"
     * String quotes = EscapeUtil.escapeXml10("It's \"cool\"");       // returns "It&apos;s &quot;cool&quot;"
     * String absent = EscapeUtil.escapeXml10(null);                  // returns null
     * }</pre>
     *
     * @param input the string to escape, which may be null
     * @return the escaped string safe for XML 1.0, or {@code null} if {@code null} input
     * @see #unescapeXml(String)
     * @see #escapeXml11(String)
     */
    @MayReturnNull
    public static String escapeXml10(final String input) {
        if (input != null && !input.isEmpty() && isUnchangedByXmlEscaper(input)) {
            return new String(input);
        }

        return ESCAPE_XML10.translate(input);
    }

    /**
     * Escapes characters in a string using XML 1.1 entities and removes/escapes characters
     * according to XML 1.1 rules.
     *
     * <p>This method converts special characters to their XML entity representations:
     * {@code <} to {@code &lt;}, {@code >} to {@code &gt;}, {@code &} to {@code &amp;},
     * {@code "} to {@code &quot;}, and {@code '} to {@code &apos;}.</p>
     *
     * <p>XML 1.1 allows more control characters than XML 1.0 but still cannot represent
     * the {@code null} byte ({@code #x0}) or unpaired Unicode surrogate codepoints. This method:</p>
     * <ul>
     * <li>Removes invalid characters: {@code #x0}, {@code #xFFFE}, {@code #xFFFF}, and unpaired surrogates</li>
     * <li>Valid range: {@code [#x1-#xD7FF] | [#xE000-#xFFFD] | [#x10000-#x10FFFF]}</li>
     * <li>Escapes control characters: {@code [#x1-#x8] | [#xB-#xC] | [#xE-#x1F] | [#x7F-#x84] | [#x86-#x9F]}</li>
     * </ul>
     *
     * <p><strong>Note:</strong> The result is only valid for XML 1.1 documents. Do not use for XML 1.0.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String element = EscapeUtil.escapeXml11("<tag>value</tag>");  // returns "&lt;tag&gt;value&lt;/tag&gt;"
     * String ampersand = EscapeUtil.escapeXml11("A & B");           // returns "A &amp; B"
     * String absent = EscapeUtil.escapeXml11(null);                 // returns null
     * }</pre>
     *
     * @param input the string to escape, which may be null
     * @return the escaped string safe for XML 1.1, or {@code null} if {@code null} input
     * @see #unescapeXml(String)
     * @see #escapeXml10(String)
     */
    @MayReturnNull
    public static String escapeXml11(final String input) {
        if (input != null && !input.isEmpty() && isUnchangedByXmlEscaper(input)) {
            return new String(input);
        }

        return ESCAPE_XML11.translate(input);
    }

    // Printable ASCII below DEL (0x20..0x7E) excluding the five XML special chars passes through both XML 1.0 and 1.1.
    private static boolean isUnchangedByXmlEscaper(final String input) {
        for (int i = 0, len = input.length(); i < len; i++) {
            final char ch = input.charAt(i);

            if (ch < 0x20 || ch >= 0x7F || ch == '"' || ch == '&' || ch == '\'' || ch == '<' || ch == '>') {
                return false;
            }
        }

        return true;
    }

    //-----------------------------------------------------------------------

    /**
     * Unescapes a string containing XML entity escapes, converting them back to their
     * corresponding Unicode characters.
     *
     * <p>This method decodes the escapes produced by {@link #escapeXml10(String)} and
     * {@link #escapeXml11(String)}; characters those methods remove cannot be recovered.
     * It supports the five basic XML entities ({@code &lt;},
     * {@code &gt;}, {@code &quot;}, {@code &amp;}, {@code &apos;}) and numeric character
     * references (decimal {@code &#65;} or hexadecimal {@code &#x41;}).</p>
     *
     * <p>The method decodes recognized references but does not otherwise validate that the output
     * is legal XML for a particular XML version or document context.</p>
     *
     * <p>Note: This method does not support DTDs or external entities for security reasons.</p>
     *
     * <p><b>&#9888;&#65039; Note:</b> Numeric character references that parse to an integer above
     * Unicode's maximum code point ({@code 0x10FFFF}) throw {@link IllegalArgumentException}
     * during code point conversion; non-numeric or overflowing numeric references are left unchanged.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String element = EscapeUtil.unescapeXml("<root>");             // unchanged
     * String ampersand = EscapeUtil.unescapeXml("A &amp; B");        // returns "A & B"
     * String quoted = EscapeUtil.unescapeXml("&apos;quoted&apos;");  // returns "'quoted'"
     * String letter = EscapeUtil.unescapeXml("&#65;");               // returns "A"
     * String absent = EscapeUtil.unescapeXml(null);                  // returns null
     * }</pre>
     *
     * @param input the string to unescape, which may be null
     * @return the unescaped string, or {@code null} if {@code null} input
     * @throws IllegalArgumentException if a numeric character reference parses above Unicode's maximum code point.
     *         Note that a reference to a surrogate code point (for example {@code &#xD800;}) is <i>not</i>
     *         rejected: it produces an unpaired surrogate, which is not a Unicode scalar value and which
     *         strict encoders reject.
     * @see #escapeXml10(String)
     * @see #escapeXml11(String)
     */
    @MayReturnNull
    public static String unescapeXml(final String input) throws IllegalArgumentException {
        if (isUnchangedByEntityUnescaper(input)) {
            return new String(input);
        }

        return UNESCAPE_XML.translate(input);
    }

    //-----------------------------------------------------------------------

    /**
     * Escapes a CSV column value according to RFC 4180 rules by enclosing it in double quotes if necessary
     * and escaping embedded double quotes.
     *
     * <p>If the input contains a comma, newline (CR or LF), or double quote character, the entire value
     * is enclosed in double quotes. Any double quote characters within the value are escaped by doubling
     * them (e.g., {@code "} becomes {@code ""}).</p>
     *
     * <p>If the input does not contain any special CSV characters (comma, newline, or double quote),
     * it is returned unchanged without quotes.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String simple = EscapeUtil.escapeCsv("simple");      // returns "simple"
     * String comma = EscapeUtil.escapeCsv("hello,world");  // returns "\"hello,world\""
     * String quote = EscapeUtil.escapeCsv("say \"hi\"");   // returns "\"say \"\"hi\"\"\""
     * String absent = EscapeUtil.escapeCsv(null);          // returns null
     * }</pre>
     *
     * @param input the input CSV column String, which may be null
     * @return the escaped CSV string with quotes if needed, or {@code null} if {@code null} input
     * @see <a href="https://tools.ietf.org/html/rfc4180">RFC 4180</a>
     * @see <a href="http://en.wikipedia.org/wiki/Comma-separated_values">CSV on Wikipedia</a>
     * @see #unescapeCsv(String)
     */
    @MayReturnNull
    public static String escapeCsv(final String input) {
        if (input == null) {
            return null;
        }

        if (input.isEmpty()) {
            return Strings.EMPTY;
        }

        if (Strings.containsNone(input, CsvEscaper.CSV_SEARCH_CHARS)) {
            return new String(input);
        }

        return CsvEscaper.CSV_QUOTE + Strings.replaceAll(input, CsvEscaper.CSV_QUOTE_STR, CsvEscaper.CSV_ESCAPED_QUOTE_STR) + CsvEscaper.CSV_QUOTE;
    }

    /**
     * Unescapes a CSV column value by removing surrounding double quotes and unescaping internal
     * double quotes according to RFC 4180 rules.
     *
     * <p>If the input is enclosed in double quotes, the surrounding quotes are stripped and any
     * escaped double quotes (represented as {@code ""}) within the value are converted back to single
     * double quotes ({@code "}).</p>
     *
     * <p>Quoted plain and empty fields are decoded too. Input without both enclosing quotes,
     * including a lone double quote, is returned unchanged. Malformed internal quoting is not validated.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String simple = EscapeUtil.unescapeCsv("simple");             // returns "simple"
     * String quotedSimple = EscapeUtil.unescapeCsv("\"simple\"");   // returns "simple"
     * String comma = EscapeUtil.unescapeCsv("\"hello,world\"");     // returns "hello,world"
     * String quote = EscapeUtil.unescapeCsv("\"say \"\"hi\"\"\"");  // returns "say \"hi\""
     * String absent = EscapeUtil.unescapeCsv(null);                 // returns null
     * }</pre>
     *
     * @param input the input CSV column String, which may be null
     * @return the unescaped CSV string with surrounding quotes removed and doubled internal quotes unescaped;
     *         otherwise the input unchanged,
     *         or {@code null} if {@code null} input
     * @see <a href="https://tools.ietf.org/html/rfc4180">RFC 4180</a>
     * @see <a href="http://en.wikipedia.org/wiki/Comma-separated_values">CSV on Wikipedia</a>
     * @see #escapeCsv(String)
     */
    @MayReturnNull
    public static String unescapeCsv(final String input) {
        if (input == null) {
            return null;
        }

        if (input.isEmpty()) {
            return Strings.EMPTY;
        }

        if (input.length() < 2 || input.charAt(0) != CsvUnescaper.CSV_QUOTE || input.charAt(input.length() - 1) != CsvUnescaper.CSV_QUOTE) {
            return new String(input);
        }

        return Strings.replaceAll(input.substring(1, input.length() - 1), CsvUnescaper.CSV_ESCAPED_QUOTE_STR, CsvUnescaper.CSV_QUOTE_STR);
    }

    // Concatenates lookup tables in reverse order so earlier tables retain precedence if any key ever overlaps.
    private static String[][] mergeTables(final String[][]... tables) {
        int totalLength = 0;

        for (final String[][] table : tables) {
            totalLength += table.length;
        }

        final String[][] merged = new String[totalLength][];
        int offset = 0;

        for (int i = tables.length - 1; i >= 0; i--) {
            final String[][] table = tables[i];
            System.arraycopy(table, 0, merged, offset, table.length);
            offset += table.length;
        }

        return merged;
    }

    /**
     * An API for translating text.
     * Its core use is to escape and unescape text. Because escaping and unescaping
     * is completely contextual, the API does not present two separate signatures.
     */
    public abstract static class CharSequenceTranslator {

        /**
         * Constructor for CharSequenceTranslator.
         */
        protected CharSequenceTranslator() {
            // Protected constructor for subclasses
        }

        /** Upper-case hexadecimal digit characters used for producing Unicode escape sequences. */
        static final char[] HEX_DIGITS = { '0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'A', 'B', 'C', 'D', 'E', 'F' };

        /**
         * Translates a set of codepoints, represented by an int index into a CharSequence,
         * into another set of codepoints. The number of codepoints consumed must be returned,
         * and the only IOExceptions thrown must be from interacting with the Writer so that
         * the top level API may reliably ignore StringWriter IOExceptions.
         *
         * <p>A return value of {@code 0} means the codepoint at {@code index} was not handled by this
         * translator (nothing is written); the caller then copies that complete Unicode code point
         * through unchanged and advances by its UTF-16 width.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * java.io.StringWriter out = new java.io.StringWriter();
         *
         * // A character that this translator handles: ESCAPE_JAVA escapes a double quote
         * int consumed = EscapeUtil.ESCAPE_JAVA.translate("\"abc", 0, out);  // returns 1 (one codepoint consumed)
         * out.toString();                                                    // returns "\\\"" (a backslash followed by a quote)
         *
         * // A character it does not handle: nothing is consumed or written
         * java.io.StringWriter out2 = new java.io.StringWriter();
         * int consumed2 = EscapeUtil.ESCAPE_JAVA.translate("abc", 0, out2);  // returns 0 (not handled here)
         * out2.toString();                                                   // returns "" (empty; caller passes the char through)
         * }</pre>
         *
         * @param input CharSequence that is being translated
         * @param index the UTF-16 character index at which translation starts
         * @param out Writer to translate the text to
         * @return int count of codepoints consumed
         * @throws IOException if and only if the Writer produces an IOException
         */
        public abstract int translate(CharSequence input, int index, Writer out) throws IOException;

        /**
         * Translates the input CharSequence and returns the result as a String.
         * This is a convenience method for translation without requiring an explicit Writer.
         *
         * <p>This method internally uses a {@link StringWriter} to collect the translated output,
         * which eliminates the need for callers to manage Writer instances.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * String line = EscapeUtil.ESCAPE_JAVA.translate("Hello\nWorld");  // returns "Hello\\nWorld"
         * String element = EscapeUtil.UNESCAPE_HTML4.translate("<p>");     // unchanged
         * String field = EscapeUtil.ESCAPE_CSV.translate("hello,world");   // returns "\"hello,world\""
         * String absent = EscapeUtil.ESCAPE_JAVA.translate(null);          // returns null
         * }</pre>
         *
         * @param input CharSequence to be translated, may be null
         * @return the translated String, or {@code null} if the input is {@code null}
         * @throws RuntimeException if the selected translator rejects input; an IOException raised during translation is wrapped in a RuntimeException
         */
        @MayReturnNull
        public final String translate(final CharSequence input) throws RuntimeException {
            if (input == null) {
                return null;
            }
            if (input.isEmpty()) {
                return Strings.EMPTY;
            }
            try {
                // A virtual sequence may have billions of characters and translate to a tiny result.
                // Bound the estimate before doubling and grow only as the translator writes.
                final StringWriter writer = new StringWriter(Math.min(input.length(), 32 * 1024) * 2);
                translate(input, writer);
                return writer.toString();
            } catch (final IOException ioe) {
                // this should never ever happen while writing to a StringWriter
                throw new RuntimeException(ioe);
            }
        }

        /**
         * Translates an input onto a Writer. This is intentionally final as its algorithm is
         * tightly coupled with the abstract method of this class.
         *
         * <p>If {@code input} is {@code null}, this method returns immediately without writing
         * anything. If {@code out} is {@code null}, an {@link IllegalArgumentException} is thrown.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * java.io.StringWriter sw = new java.io.StringWriter();
         * EscapeUtil.ESCAPE_JAVA.translate("Hello\nWorld", sw);
         * String escaped = sw.toString();   // "Hello\\nWorld"
         * }</pre>
         *
         * @param input the CharSequence to be translated; may be {@code null}, in which case nothing is written
         * @param out the Writer to translate the text to; must not be {@code null}
         * @throws IllegalArgumentException if {@code out} is {@code null}, or if this translator rejects malformed
         *         {@code input} (for example an incomplete <code>&#92;u</code> escape, or a numeric character reference
         *         above Unicode's maximum code point).
         * @throws IllegalStateException if a translator reports a negative count or more code points than remain
         * @throws IOException if a translator or the output writer raises an I/O exception
         */
        public final void translate(final CharSequence input, final Writer out) throws IllegalArgumentException, IOException {
            if (out == null) {
                throw new IllegalArgumentException("The Writer must not be null");
            }
            if (input == null) {
                return;
            }
            final CharSequenceTranslator translator = AggregateTranslator.forInput(this);
            int pos = 0;
            final int len = input.length();
            while (pos < len) {
                final int consumed = translator.translate(input, pos, out);
                if (consumed == 0) {
                    // inlined implementation of Character.toChars(Character.codePointAt(input, pos))
                    // avoids allocating temp char arrays and duplicate checks
                    final char c1 = input.charAt(pos);
                    out.write(c1);
                    pos++;
                    if (Character.isHighSurrogate(c1) && pos < len) {
                        final char c2 = input.charAt(pos);
                        if (Character.isLowSurrogate(c2)) {
                            out.write(c2);
                            pos++;
                        }
                    }
                    continue;
                }
                // Negative counts leave pos unchanged. Reject them before the driver repeats the same translation forever.
                if (consumed < 0) {
                    throw new IllegalStateException("Translator returned a negative code point count at index " + pos);
                }
                for (int pt = 0; pt < consumed; pt++) {
                    if (pos >= len) {
                        throw new IllegalStateException("Translator consumed more code points than remain");
                    }
                    pos += Character.charCount(Character.codePointAt(input, pos));
                }
            }
        }

        /**
         * Helper method to create a merger of this translator with another set of
         * translators. Useful in customizing the standard functionality.
         * Each position is offered to this translator first, then to each supplied translator
         * in order until one consumes input. A shared translator is tried at every occurrence
         * reached. Repeated calls can form deep chains without requiring a call frame per link.
         * Combining a translator with itself repeatedly can require exponentially many calls
         * when every translator declines a code point. Stack storage grows only with nesting depth.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Chain translators: first HTML escape, then fall back to Java escape
         * EscapeUtil.CharSequenceTranslator combined = EscapeUtil.ESCAPE_HTML4.with(EscapeUtil.ESCAPE_JAVA);
         * String escaped = combined.translate("<tag>\n"); // returns "&lt;tag&gt;\\n"
         *
         * // Multiple translators can be chained in one call
         * EscapeUtil.CharSequenceTranslator triple = EscapeUtil.ESCAPE_HTML4
         *         .with(EscapeUtil.ESCAPE_JAVA, EscapeUtil.ESCAPE_ECMASCRIPT);
         * }</pre>
         *
         * @param translators CharSequenceTranslator array of translators to merge with this one
         * @return CharSequenceTranslator merging this translator with the others
         * @throws IllegalArgumentException if {@code translators} is {@code null}
         */
        public final CharSequenceTranslator with(final CharSequenceTranslator... translators) throws IllegalArgumentException {
            N.checkArgNotNull(translators, cs.translators);

            final CharSequenceTranslator[] newArray = new CharSequenceTranslator[translators.length + 1];
            newArray[0] = this;
            System.arraycopy(translators, 0, newArray, 1, translators.length);
            return new AggregateTranslator(newArray, false);
        }

        /**
         * <p>Returns an upper case hexadecimal {@code String} for the given
         * character.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * String zero = EscapeUtil.CharSequenceTranslator.hex(0);       // "0"
         * String fifteen = EscapeUtil.CharSequenceTranslator.hex(15);   // "F"
         * String byteMax = EscapeUtil.CharSequenceTranslator.hex(255);  // "FF"
         * }</pre>
         *
         * @param codepoint The codepoint to convert.
         * @return An upper case hexadecimal {@code String}
         */
        public static String hex(final int codepoint) {
            return Integer.toHexString(codepoint).toUpperCase(Locale.ENGLISH);
        }

        /**
         * Appends {@code \}{@code uXXXX} for one UTF-16 code unit, zero-padded to four hex digits.
         *
         * <p>{@link #hex(int)} is deliberately unpadded (it is public and documented that way), so a
         * code unit below {@code 0x1000} formatted with it alone yields an invalid escape such as
         * {@code \}{@code uA}.</p>
         *
         * @param sb the buffer to append to
         * @param unit the UTF-16 code unit to escape
         */
        static void appendUnicodeEscape(final StringBuilder sb, final char unit) {
            sb.append("\\u")
                    .append(HEX_DIGITS[(unit >> 12) & 15])
                    .append(HEX_DIGITS[(unit >> 8) & 15])
                    .append(HEX_DIGITS[(unit >> 4) & 15])
                    .append(HEX_DIGITS[unit & 15]);
        }
    }

    /**
     * Executes a sequence of translators one after the other. Execution ends whenever
     * the first translator consumes codepoints from the input.
     */
    static class AggregateTranslator extends CharSequenceTranslator {

        /** The ordered array of translators to try in sequence. */
        private final CharSequenceTranslator[] translators;
        private final int depth;
        private static final int DIRECT_DEPTH = 32;

        /**
         * Constructs an {@code AggregateTranslator} with the specified translators applied in order.
         *
         * @param translators CharSequenceTranslator array to aggregate
         */
        public AggregateTranslator(final CharSequenceTranslator... translators) {
            this(translators, true);
        }

        private AggregateTranslator(final CharSequenceTranslator[] translators, final boolean copy) {
            this.translators = copy ? N.clone(translators) : translators;
            int maximum = 0;

            if (this.translators != null) {
                for (final CharSequenceTranslator child : this.translators) {
                    if (child != null && child.getClass() == AggregateTranslator.class) {
                        maximum = Math.max(maximum, ((AggregateTranslator) child).depth);
                    }
                }
            }

            // Count nesting levels once. Shared children may occur on exponentially many paths.
            depth = maximum + 1;
        }

        private static CharSequenceTranslator forInput(final CharSequenceTranslator translator) {
            if (translator.getClass() == AggregateTranslator.class && ((AggregateTranslator) translator).depth > DIRECT_DEPTH) {
                // Reuse the same local stack for every character without sharing mutable state across calls.
                return new Traversal((AggregateTranslator) translator);
            }

            return translator;
        }

        /**
         * The first translator to consume codepoints from the input is the <i>winner</i>.
         * Execution stops with the number of consumed codepoints being returned.
         * {@inheritDoc}
         *
         * @param input the character sequence to translate
         * @param index the current index in the input sequence
         * @param out the destination writer for translated output
         * @return the number of code points consumed by the winning translator, or {@code 0} if none match
         * @throws NullPointerException if the translator array or a reached translator is null, or if a reached
         *         translator dereferences a {@code null} {@code input} or {@code out}
         * @throws IndexOutOfBoundsException if a translator is reached and {@code index} is outside the input character range
         * @throws IllegalArgumentException if a reached translator rejects the input at {@code index} (for example an
         *         incomplete <code>&#92;u</code> escape, or a numeric character reference above Unicode's maximum code point)
         * @throws IOException if writing translated output fails
         */
        @Override
        public int translate(final CharSequence input, final int index, final Writer out)
                throws NullPointerException, IndexOutOfBoundsException, IllegalArgumentException, IOException {
            if (depth > DIRECT_DEPTH) {
                return new Traversal(this).translate(input, index, out);
            }

            for (final CharSequenceTranslator translator : translators) {
                final int consumed = translator.translate(input, index, out);
                if (consumed != 0) {
                    return consumed;
                }
            }
            return 0;
        }

        // Flattening a shared chain eagerly can expand exponentially, even when the first
        // translator always succeeds. Keep only the path to the current occurrence, and
        // enter exact aggregates only so an overriding translate() method still runs.
        private static final class Traversal extends CharSequenceTranslator {
            private final AggregateTranslator root;
            private final AggregateTranslator[] parents;
            private final int[] offsets;

            Traversal(final AggregateTranslator root) {
                this.root = root;
                parents = new AggregateTranslator[root.depth - 1];
                offsets = new int[parents.length];
            }

            @Override
            public int translate(final CharSequence input, final int index, final Writer out) throws IOException {
                AggregateTranslator node = root;
                int level = 0;
                int next = 0;

                while (true) {
                    if (next == node.translators.length) {
                        if (level == 0) {
                            return 0;
                        }

                        node = parents[--level];
                        next = offsets[level];
                        continue;
                    }

                    final CharSequenceTranslator child = node.translators[next++];
                    if (child.getClass() == AggregateTranslator.class) {
                        parents[level] = node;
                        offsets[level++] = next;
                        node = (AggregateTranslator) child;
                        next = 0;
                    } else {
                        final int consumed = child.translate(input, index, out);
                        if (consumed != 0) {
                            return consumed;
                        }
                    }
                }
            }
        }
    }

    /**
     * Translates codepoints to their Unicode escaped value suitable for Java source.
     */
    static class JavaUnicodeEscaper extends UnicodeEscaper {

        /**
         * <p>
         * Constructs a {@code JavaUnicodeEscaper} above the specified value (exclusive).
         * </p>
         *
         * @param codepoint above which to escape
         * @return a {@code JavaUnicodeEscaper} that escapes all codepoints above the specified value
         */
        public static JavaUnicodeEscaper above(final int codepoint) {
            return outsideOf(0, codepoint);
        }

        /**
         * <p>
         * Constructs a {@code JavaUnicodeEscaper} below the specified value (exclusive).
         * </p>
         *
         * @param codepoint below which to escape
         * @return a {@code JavaUnicodeEscaper} that escapes all codepoints below the specified value
         */
        public static JavaUnicodeEscaper below(final int codepoint) {
            return outsideOf(codepoint, Integer.MAX_VALUE);
        }

        /**
         * <p>
         * Constructs a {@code JavaUnicodeEscaper} between the specified values (inclusive).
         * </p>
         *
         * @param codepointLow the lower boundary (inclusive) of the codepoint range to escape
         * @param codepointHigh the upper boundary (inclusive) of the codepoint range to escape
         * @return a {@code JavaUnicodeEscaper} that escapes all codepoints between the specified values (inclusive)
         */
        public static JavaUnicodeEscaper between(final int codepointLow, final int codepointHigh) {
            return new JavaUnicodeEscaper(codepointLow, codepointHigh, true);
        }

        /**
         * <p>
         * Constructs a {@code JavaUnicodeEscaper} outside the specified values (exclusive).
         * </p>
         *
         * @param codepointLow below which to escape
         * @param codepointHigh above which to escape
         * @return a {@code JavaUnicodeEscaper} that escapes all codepoints outside the specified range (exclusive)
         */
        public static JavaUnicodeEscaper outsideOf(final int codepointLow, final int codepointHigh) {
            return new JavaUnicodeEscaper(codepointLow, codepointHigh, false);
        }

        /**
         * <p>
         * Constructs a {@code JavaUnicodeEscaper} for the specified range. This is the underlying method for the
         * other constructors/builders. The {@code below} and {@code above} boundaries are inclusive when
         * {@code between} is {@code true} and exclusive when it is {@code false}.
         * </p>
         *
         * @param below int value representing the lowest codepoint boundary
         * @param above int value representing the highest codepoint boundary
         * @param between whether to escape between the boundaries or outside them
         */
        public JavaUnicodeEscaper(final int below, final int above, final boolean between) {
            super(below, above, between);
        }
    }

    /**
     * Translates codepoints to their XML numeric character reference.
     */
    static class NumericEntityEscaper extends CodePointTranslator {

        /** Lower boundary of the codepoint range (inclusive when {@code between} is {@code true}). */
        private final int below;

        /** Upper boundary of the codepoint range (inclusive when {@code between} is {@code true}). */
        private final int above;

        /** If {@code true}, escape codepoints within [below, above]; if {@code false}, escape outside that range. */
        private final boolean between;

        /**
         * <p>Constructs a {@code NumericEntityEscaper} for the specified range. This is
         * the underlying method for the other constructors/builders. The {@code below}
         * and {@code above} boundaries are inclusive when {@code between} is
         * {@code true} and exclusive when it is {@code false}. </p>
         *
         * @param below int value representing the lowest codepoint boundary
         * @param above int value representing the highest codepoint boundary
         * @param between whether to escape between the boundaries or outside them
         */
        private NumericEntityEscaper(final int below, final int above, final boolean between) {
            this.below = below;
            this.above = above;
            this.between = between;
        }

        /**
         * <p>Constructs a {@code NumericEntityEscaper} for all characters. </p>
         */
        public NumericEntityEscaper() {
            this(0, Integer.MAX_VALUE, true);
        }

        /**
         * <p>Constructs a {@code NumericEntityEscaper} below the specified value (exclusive). </p>
         *
         * @param codepoint below which to escape
         * @return a {@code NumericEntityEscaper} that escapes all codepoints below the specified value
         */
        public static NumericEntityEscaper below(final int codepoint) {
            return outsideOf(codepoint, Integer.MAX_VALUE);
        }

        /**
         * <p>Constructs a {@code NumericEntityEscaper} above the specified value (exclusive). </p>
         *
         * @param codepoint above which to escape
         * @return a {@code NumericEntityEscaper} that escapes all codepoints above the specified value
         */
        public static NumericEntityEscaper above(final int codepoint) {
            return outsideOf(0, codepoint);
        }

        /**
         * <p>Constructs a {@code NumericEntityEscaper} between the specified values (inclusive). </p>
         *
         * @param codepointLow the lower boundary (inclusive) of the codepoint range to escape
         * @param codepointHigh the upper boundary (inclusive) of the codepoint range to escape
         * @return a {@code NumericEntityEscaper} that escapes all codepoints between the specified values (inclusive)
         */
        public static NumericEntityEscaper between(final int codepointLow, final int codepointHigh) {
            return new NumericEntityEscaper(codepointLow, codepointHigh, true);
        }

        /**
         * <p>Constructs a {@code NumericEntityEscaper} outside the specified values (exclusive). </p>
         *
         * @param codepointLow below which to escape
         * @param codepointHigh above which to escape
         * @return a {@code NumericEntityEscaper} that escapes all codepoints outside the specified range (exclusive)
         */
        public static NumericEntityEscaper outsideOf(final int codepointLow, final int codepointHigh) {
            return new NumericEntityEscaper(codepointLow, codepointHigh, false);
        }

        /**
         * {@inheritDoc}
         *
         * @param codepoint the Unicode code point to evaluate and optionally escape
         * @param out the destination writer for escaped output
         * @return {@code true} if the code point is escaped; otherwise {@code false}
         * @throws NullPointerException if {@code out} is null and the code point is selected for escaping
         * @throws IOException if writing escaped output fails
         */
        @Override
        public boolean translate(final int codepoint, final Writer out) throws NullPointerException, IOException {
            if (between) {
                if (codepoint < below || codepoint > above) {
                    return false;
                }
            } else {
                if (codepoint >= below && codepoint <= above) {
                    return false;
                }
            }

            out.write("&#");
            out.write(Integer.toString(codepoint, 10));
            out.write(';');
            return true;
        }
    }

    /**
     * Helper subclass to CharSequenceTranslator to remove unpaired surrogates.
     */
    static class UnicodeUnpairedSurrogateRemover extends CodePointTranslator {
        /**
         * Implementation of translate that throws out unpaired surrogates.
         * {@inheritDoc}
         *
         * @param codepoint the Unicode code point to evaluate
         * @param out the destination writer (unused when dropping unpaired surrogates)
         * @return {@code true} if the code point is an unpaired surrogate and is consumed
         */
        @Override
        public boolean translate(final int codepoint, final Writer out) {
            // It's a surrogate. Write nothing and say we've translated.
            return codepoint >= Character.MIN_SURROGATE && codepoint <= Character.MAX_SURROGATE;
        }
    }

    /**
     * Translates escaped Unicode values of the form <code>&#92;u+\d\d\d\d</code> back to Unicode.
     * It supports multiple {@code 'u'} characters and will work with or without the {@code +}.
     *
     * <p>Only ASCII hex digits ({@code 0}-{@code 9}, {@code A}-{@code F}, {@code a}-{@code f}) are accepted,
     * matching the Java Language Specification's own <code>&#92;u</code> escape.</p>
     */
    static class UnicodeUnescaper extends CharSequenceTranslator {

        /**
         * {@inheritDoc}
         *
         * @param input the character sequence to translate
         * @param index the current index in the input sequence
         * @param out the destination writer for translated output
         * @return the number of consumed characters for a recognized unicode escape, or {@code 0} if no escape is found
         * @throws NullPointerException if {@code input} is null, or {@code out} is null when this translator writes output
         * @throws IndexOutOfBoundsException if {@code index} is outside the input character range
         * @throws IllegalArgumentException if a <code>&#92;u</code> prefix is found but is not followed by four valid hex
         *         digits, or if the sequence ends prematurely.
         * @throws IOException if writing translated output fails
         */
        @Override
        public int translate(final CharSequence input, final int index, final Writer out)
                throws NullPointerException, IndexOutOfBoundsException, IllegalArgumentException, IOException {
            if (input.charAt(index) == '\\' && index + 1 < input.length() && input.charAt(index + 1) == 'u') {
                // consume optional additional 'u' chars
                int i = 2;
                while (index + i < input.length() && input.charAt(index + i) == 'u') {
                    i++;
                }

                if (index + i < input.length() && input.charAt(index + i) == '+') {
                    i++;
                }

                // Compare the remaining length to avoid overflowing a valid offset near Integer.MAX_VALUE.
                if (input.length() - index - i >= 4) {
                    // The 4 hex digits are input[start, start + 4); they are read in place, and a subsequence is built
                    // only for the error message, so a valid escape allocates nothing here.
                    final int start = index + i;

                    // Each escape requires exactly four ASCII hexadecimal digits, without a sign.
                    int value = 0;
                    for (int k = 0; k < 4; k++) {
                        final int digit = Hex.asciiDigit(input.charAt(start + k));
                        if (digit < 0) {
                            throw new IllegalArgumentException("Unable to parse unicode value: " + input.subSequence(start, start + 4));
                        }

                        value = (value << 4) + digit;
                    }

                    out.write((char) value);

                    return i + 4;
                }
                throw new IllegalArgumentException(
                        "Less than 4 hex digits in unicode value: '" + input.subSequence(index, input.length()) + "' due to end of CharSequence");
            }
            return 0;
        }
    }

    /**
     * Translates codepoints to their Unicode escaped value.
     */
    static class UnicodeEscaper extends CodePointTranslator {

        /** Lower boundary of the codepoint range (inclusive when {@code between} is {@code true}). */
        private final int below;

        /** Upper boundary of the codepoint range (inclusive when {@code between} is {@code true}). */
        private final int above;

        /** If {@code true}, escape codepoints within [below, above]; if {@code false}, escape outside that range. */
        private final boolean between;

        /**
         * <p>Constructs a {@code UnicodeEscaper} for all characters. </p>
         */
        public UnicodeEscaper() {
            this(0, Integer.MAX_VALUE, true);
        }

        /**
         * <p>Constructs a {@code UnicodeEscaper} for the specified range. This is
         * the underlying method for the other constructors/builders. The {@code below}
         * and {@code above} boundaries are inclusive when {@code between} is
         * {@code true} and exclusive when it is {@code false}. </p>
         *
         * @param below int value representing the lowest codepoint boundary
         * @param above int value representing the highest codepoint boundary
         * @param between whether to escape between the boundaries or outside them
         */
        protected UnicodeEscaper(final int below, final int above, final boolean between) {
            this.below = below;
            this.above = above;
            this.between = between;
        }

        /**
         * <p>Constructs a {@code UnicodeEscaper} below the specified value (exclusive). </p>
         *
         * @param codepoint below which to escape
         * @return a {@code UnicodeEscaper} that escapes all codepoints below the specified value
         */
        public static UnicodeEscaper below(final int codepoint) {
            return outsideOf(codepoint, Integer.MAX_VALUE);
        }

        /**
         * <p>Constructs a {@code UnicodeEscaper} above the specified value (exclusive). </p>
         *
         * @param codepoint above which to escape
         * @return a {@code UnicodeEscaper} that escapes all codepoints above the specified value
         */
        public static UnicodeEscaper above(final int codepoint) {
            return outsideOf(0, codepoint);
        }

        /**
         * <p>Constructs a {@code UnicodeEscaper} outside the specified values (exclusive). </p>
         *
         * @param codepointLow below which to escape
         * @param codepointHigh above which to escape
         * @return a {@code UnicodeEscaper} that escapes all codepoints outside the specified range (exclusive)
         */
        public static UnicodeEscaper outsideOf(final int codepointLow, final int codepointHigh) {
            return new UnicodeEscaper(codepointLow, codepointHigh, false);
        }

        /**
         * <p>Constructs a {@code UnicodeEscaper} between the specified values (inclusive). </p>
         *
         * @param codepointLow the lower boundary (inclusive) of the codepoint range to escape
         * @param codepointHigh the upper boundary (inclusive) of the codepoint range to escape
         * @return a {@code UnicodeEscaper} that escapes all codepoints between the specified values (inclusive)
         */
        public static UnicodeEscaper between(final int codepointLow, final int codepointHigh) {
            return new UnicodeEscaper(codepointLow, codepointHigh, true);
        }

        /**
         * {@inheritDoc}
         *
         * @param codepoint the Unicode code point to evaluate and optionally escape
         * @param out the destination writer for escaped output
         * @return {@code true} if the code point is escaped; otherwise {@code false}
         * @throws IllegalArgumentException if the code point is selected for escaping and is negative or exceeds the maximum Unicode code point
         * @throws NullPointerException if {@code out} is null and the code point is selected for escaping
         * @throws IOException if writing escaped output fails
         */
        @Override
        public boolean translate(final int codepoint, final Writer out) throws IllegalArgumentException, NullPointerException, IOException {
            if (between) {
                if (codepoint < below || codepoint > above) {
                    return false;
                }
            } else {
                if (codepoint >= below && codepoint <= above) {
                    return false;
                }
            }

            if (codepoint < 0 || codepoint > 0xffff) {
                out.write(toUtf16Escape(codepoint));
            } else {
                out.write("\\u");
                out.write(HEX_DIGITS[(codepoint >> 12) & 15]);
                out.write(HEX_DIGITS[(codepoint >> 8) & 15]);
                out.write(HEX_DIGITS[(codepoint >> 4) & 15]);
                out.write(HEX_DIGITS[(codepoint) & 15]);
            }
            return true;
        }

        /**
         * Converts the given codepoint to a Unicode escape string. For BMP codepoints
         * ({@code <= 0xFFFF}) this returns a string of the form {@code "\\uXXXX"};
         * for supplementary codepoints ({@code > 0xFFFF}) this returns two surrogate-pair
         * escape sequences of the form {@code "\\uXXXX\\uXXXX"}.
         *
         * @param codepoint a Unicode code point
         * @return the Unicode escape string representation of the codepoint
         * @throws IllegalArgumentException if {@code codepoint} is outside the valid Unicode code-point range
         */
        protected String toUtf16Escape(final int codepoint) throws IllegalArgumentException {
            // hex() is unpadded, so building the escape from it alone produced "\\uA" rather than
            // "\\u000A" for code points below 0x1000, contradicting the contract just above.
            final StringBuilder sb = new StringBuilder(12);

            for (final char unit : Character.toChars(codepoint)) {
                appendUnicodeEscape(sb, unit);
            }

            return sb.toString();
        }
    }

    /**
     * Translates escaped octal Strings back to their octal values.
     *
     * <p>For example, the Java string {@code "\\45"} is translated to {@code "%"}.</p>
     *
     * <p>Note that this currently only supports the viable range of octal for Java; namely
     * 0 to 377. This is because parsing Java is the main use case.</p>
     */
    static class OctalUnescaper extends CharSequenceTranslator {

        /**
         * {@inheritDoc}
         *
         * @param input the character sequence to translate
         * @param index the current index in the input sequence
         * @param out the destination writer for translated output
         * @return the number of consumed characters for a recognized octal escape, or {@code 0} if no escape is found
         * @throws NullPointerException if {@code input} is null, or {@code out} is null when this translator writes output
         * @throws IndexOutOfBoundsException if {@code index} is outside the input character range
         * @throws IOException if writing translated output fails
         */
        @Override
        public int translate(final CharSequence input, final int index, final Writer out) throws NullPointerException, IndexOutOfBoundsException, IOException {
            final int remaining = input.length() - index - 1; // how many characters left, ignoring the first \
            if (input.charAt(index) == '\\' && remaining > 0 && isOctalDigit(input.charAt(index + 1))) {
                final char first = input.charAt(index + 1);
                int value = first - '0';
                int consumed = 2;

                // Java permits a third octal digit only after 0-3. Accumulate directly so the
                // translator creates no temporary builder or String while scanning each code point.
                if (remaining > 1 && isOctalDigit(input.charAt(index + 2))) {
                    value = (value << 3) + input.charAt(index + 2) - '0';
                    consumed++;

                    if (remaining > 2 && isZeroToThree(first) && isOctalDigit(input.charAt(index + 3))) {
                        value = (value << 3) + input.charAt(index + 3) - '0';
                        consumed++;
                    }
                }

                out.write(value);
                return consumed;
            }
            return 0;
        }

        /**
         * Checks if the given char is an octal digit. Octal digits are the character representations of the digits 0 to 7.
         * @param ch the char to check
         * @return {@code true} if the given char is the character representation of one of the digits from 0 to 7
         */
        private boolean isOctalDigit(final char ch) {
            return ch >= '0' && ch <= '7';
        }

        /**
         * Checks if the given char is the character representation of one of the digits from 0 to 3.
         * @param ch the char to check
         * @return {@code true} if the given char is the character representation of one of the digits from 0 to 3
         */
        private boolean isZeroToThree(final char ch) {
            return ch >= '0' && ch <= '3';
        }
    }

    /**
     * Translates decimal references such as {@code &#65;} and hexadecimal references such as
     * {@code &#x41;} back to their corresponding code points. Whether the trailing semicolon is required, optional,
     * or causes an error is controlled by the {@link NumericEntityUnescaper.OPTION} passed to
     * the constructor; the default is {@link NumericEntityUnescaper.OPTION#semiColonRequired}.
     */
    static class NumericEntityUnescaper extends CharSequenceTranslator {

        /**
         * Options controlling how a trailing semicolon on a numeric character entity is handled
         * during unescaping. One or more values are supplied to the enclosing unescaper's constructor
         * to select the semicolon-handling policy.
         *
         * @see NumericEntityUnescaper#NumericEntityUnescaper(OPTION...)
         */
        public enum OPTION {

            /** Numeric entities must be terminated with {@code ;}; those without are left untranslated. */
            semiColonRequired,
            /** Numeric entities without a trailing {@code ;} are still translated. */
            semiColonOptional,
            /** Numeric entities without a trailing {@code ;} cause an {@link IllegalArgumentException} to be thrown. */
            errorIfNoSemiColon
        }

        /** The active set of options controlling semicolon handling during unescaping. */
        private final EnumSet<OPTION> options;

        /**
         * Creates a {@code NumericEntityUnescaper} with the specified options.
         *
         * <p>The constructor takes a list of options controlling how the trailing semicolon
         * of a numeric entity is handled:</p>
         * <ul>
         *   <li>{@link OPTION#semiColonRequired} (default) — entities without {@code ;} are left untranslated</li>
         *   <li>{@link OPTION#semiColonOptional} — entities without {@code ;} are still translated</li>
         *   <li>{@link OPTION#errorIfNoSemiColon} — entities without {@code ;} throw {@link IllegalArgumentException}</li>
         * </ul>
         *
         * <p>Example usage:</p>
         * <pre>{@code
         * // Support numeric entities without trailing ';'
         * NumericEntityUnescaper optional = new NumericEntityUnescaper(NumericEntityUnescaper.OPTION.semiColonOptional);
         * // Throw an exception when ';' is missing
         * NumericEntityUnescaper strict = new NumericEntityUnescaper(NumericEntityUnescaper.OPTION.errorIfNoSemiColon);
         * }</pre>
         *
         * @param options the options to apply to this unescaper; if none are supplied,
         *                {@link OPTION#semiColonRequired} is used by default
         * @throws NullPointerException if {@code options} is {@code null} or contains a null option
         */
        public NumericEntityUnescaper(final OPTION... options) throws NullPointerException {
            if (options.length > 0) {
                this.options = EnumSet.copyOf(Arrays.asList(options));
            } else {
                this.options = EnumSet.of(OPTION.semiColonRequired);
            }
        }

        /**
         * Returns whether the specified option is currently set on this unescaper.
         *
         * @param option the option to check
         * @return {@code true} if the option is set; {@code false} otherwise
         */
        public boolean isSet(final OPTION option) {
            return options.contains(option);
        }

        /**
         * {@inheritDoc}
         *
         * @param input the character sequence to translate
         * @param index the current index in the input sequence
         * @param out the destination writer for translated output
         * @return the number of consumed characters for a recognized numeric entity, or {@code 0} if no entity is found
         * @throws NullPointerException if {@code input} is null, or {@code out} is null when this translator writes output
         * @throws IndexOutOfBoundsException if {@code index} is outside the input character range
         * @throws IllegalArgumentException if a numeric entity parses above the maximum Unicode code point, or lacks a trailing semicolon when {@link OPTION#errorIfNoSemiColon} is enabled and {@link OPTION#semiColonRequired} is not enabled.
         * @throws IOException if writing translated output fails
         */
        @Override
        public int translate(final CharSequence input, final int index, final Writer out)
                throws NullPointerException, IndexOutOfBoundsException, IllegalArgumentException, IOException {
            final int seqEnd = input.length();
            // Uses -2 to ensure there is something after the &#
            if (input.charAt(index) == '&' && index < seqEnd - 2 && input.charAt(index + 1) == '#') {
                int start = index + 2;
                boolean isHex = false;

                final char firstChar = input.charAt(start);
                if (firstChar == 'x' || firstChar == 'X') {
                    start++;
                    isHex = true;

                    // Check there's more than just an x after the &#
                    if (start == seqEnd) {
                        return 0;
                    }
                }

                final int radix = isHex ? 16 : 10;
                long value = 0;
                int end = start;

                while (end < seqEnd) {
                    final int digit = Hex.asciiDigit(input.charAt(end));
                    if (digit < 0 || digit >= radix) {
                        break;
                    }

                    // Keep scanning to enforce the semicolon policy after overflow. Stop
                    // accumulating before the long can wrap and avoid an exception whose
                    // message would copy the entire digit sequence just to discard it.
                    if (value <= Integer.MAX_VALUE) {
                        value = value * radix + digit;
                    }
                    end++;
                }

                // Zero digits after &# or &#x is not a numeric entity (e.g., "&#foo" or "&#;").
                if (end == start) {
                    return 0;
                }

                final boolean semiNext = end != seqEnd && input.charAt(end) == ';';

                if (!semiNext) {
                    if (isSet(OPTION.semiColonRequired)) {
                        return 0;
                    } else if (isSet(OPTION.errorIfNoSemiColon)) {
                        throw new IllegalArgumentException("Semicolon required at end of numeric entity");
                    }
                }

                if (value > Integer.MAX_VALUE) {
                    return 0;
                }

                final int entityValue = (int) value;
                if (entityValue > 0xFFFF) {
                    final char[] chrs = Character.toChars(entityValue);
                    out.write(chrs[0]);
                    out.write(chrs[1]);
                } else {
                    out.write(entityValue);
                }

                return end - index + (semiNext ? 1 : 0);
            }
            return 0;
        }
    }

    /**
     * Translates a value using a lookup table.
     */
    static class LookupTranslator extends CharSequenceTranslator {

        /** Map from source sequence string to its replacement string. */
        private final Map<String, String> lookupMap;

        /** First characters of all registered source sequences (bit {@code c} is set for char {@code c}), used for fast pre-filtering without boxing. */
        private final BitSet prefixSet;

        /** Last characters of all registered source sequences, used to skip candidate lengths that cannot match without allocating a substring. */
        private final BitSet suffixSet;

        /** Length of the shortest source sequence in the lookup table. */
        private final int shortest;

        /** Length of the longest source sequence in the lookup table. */
        private final int longest;

        /**
         * The sorted keys of a table whose keys are all one char long, or {@code null} for any other table. With
         * {@code singleCharValues} it lets {@code translate} find a replacement without allocating a one-char key
         * {@code String} for every match.
         */
        private final char[] singleCharKeys;

        /**
         * The replacements of {@code singleCharKeys}, each at the position of its key, or {@code null} for any other table.
         */
        private final String[] singleCharValues;

        /**
         * Defines the lookup table to be used in translation.
         *
         * <p>Each entry in {@code lookup} must be a two-element array where the first element
         * is the sequence to match and the second is its replacement. Keys are internally
         * converted to {@link String} to support {@code hashCode} and {@code equals}, allowing
         * them to be used as keys in a {@link java.util.HashMap}.</p>
         *
         * @param lookup a two-dimensional array of {@code CharSequence} pairs of the form
         *               {@code [n][2]}, where index 0 is the key and index 1 is the replacement value;
         *               may be {@code null} or empty, producing a translator that never matches.
         *               Each row must have at least two non-{@code null} elements, and each key must
         *               be non-empty. A match cannot end between the two units of a surrogate pair.
         * @throws NullPointerException if a lookup entry or either of its first two elements is null
         * @throws IndexOutOfBoundsException if a lookup entry has fewer than two elements or its search sequence is empty
         */
        public LookupTranslator(final CharSequence[]... lookup) throws NullPointerException, IndexOutOfBoundsException {
            final HashMap<String, String> map = lookup == null || lookup.length == 0 ? new HashMap<>(0) : HashMap.newHashMap(lookup.length);
            prefixSet = new BitSet();
            final BitSet suffixes = new BitSet();
            int _shortest = Integer.MAX_VALUE; // NOSONAR
            int _longest = 0; // NOSONAR
            if (lookup != null) {
                for (final CharSequence[] seq : lookup) {
                    final String key = seq[0].toString();
                    map.put(key, seq[1].toString());
                    prefixSet.set(key.charAt(0));
                    final int sz = key.length();
                    suffixes.set(key.charAt(sz - 1));
                    if (sz < _shortest) {
                        _shortest = sz;
                    }
                    if (sz > _longest) {
                        _longest = sz;
                    }
                }
            }
            // Single-char tables have identical prefix and suffix sets: share one BitSet instead of keeping two equal copies.
            suffixSet = suffixes.equals(prefixSet) ? prefixSet : suffixes;
            shortest = _shortest;
            longest = _longest;

            if (_longest == 1) {
                // Every key is one char long (all the escape tables): keep the keys sorted, with each replacement at the
                // position of its key, so that translate finds a match by binary search instead of building a one-char
                // String per escaped char just to probe lookupMap, and release lookupMap instead of pinning a dead table.
                final char[] keys = new char[map.size()];
                int count = 0;

                for (final String key : map.keySet()) {
                    keys[count++] = key.charAt(0);
                }
                singleCharKeys = keys;
                Arrays.sort(singleCharKeys);
                singleCharValues = new String[count];

                for (int i = 0; i < count; i++) {
                    singleCharValues[i] = map.get(String.valueOf(singleCharKeys[i]));
                }

                lookupMap = null;
            } else {
                singleCharKeys = null;
                singleCharValues = null;
                lookupMap = map;
            }
        }

        /**
         * {@inheritDoc}
         *
         * @param input the character sequence to translate
         * @param index the current index in the input sequence
         * @param out the destination writer for translated output
         * @return the number of consumed Unicode code points for the matched lookup key, or {@code 0} if no key matches
         * @throws NullPointerException if {@code input} is null, or {@code out} is null when this translator writes output
         * @throws IndexOutOfBoundsException if {@code index} is outside the input character range
         * @throws IOException if writing translated output fails
         */
        @Override
        public int translate(final CharSequence input, final int index, final Writer out) throws NullPointerException, IndexOutOfBoundsException, IOException {
            final char first = input.charAt(index);

            // check if translation exists for the input at position index
            if (prefixSet.get(first)) {
                if (singleCharKeys != null) {
                    // One-char keys only: no longer key exists, so a miss here is final.
                    final int keyIndex = Arrays.binarySearch(singleCharKeys, first);

                    if (keyIndex >= 0 && !splitsPair(input, first, index + 1)) {
                        out.write(singleCharValues[keyIndex]);
                        return 1; // one char, hence one code point
                    }

                    return 0;
                }

                final int max = Math.min(longest, input.length() - index);
                // implement greedy algorithm by trying maximum match first
                for (int i = max; i >= shortest; i--) {
                    final char last = input.charAt(index + i - 1);
                    if (!suffixSet.get(last) || splitsPair(input, last, index + i)) {
                        continue;
                    }

                    final CharSequence subSeq = input.subSequence(index, index + i);
                    final String result = lookupMap.get(subSeq.toString());

                    if (result != null) {
                        out.write(result);
                        // Caller advances by codepoint count, not char count. For BMP-only keys
                        // these are equal, but a key containing a surrogate pair (1 codepoint,
                        // 2 chars) would otherwise cause the driver loop to over-advance by an
                        // extra codepoint, skipping characters. The bundled tables only use BMP
                        // keys so this only matters for user-supplied tables — but the contract
                        // applies regardless.
                        return Character.codePointCount(input, index, index + i);
                    }
                }
            }
            return 0;
        }

        // The driver advances by code points. Matching just a high surrogate at
        // the end of a key would also consume the following low surrogate.
        private static boolean splitsPair(final CharSequence input, final char last, final int end) {
            return Character.isHighSurrogate(last) && end < input.length() && Character.isLowSurrogate(input.charAt(end));
        }
    }

    /**
     * Helper subclass to CharSequenceTranslator to allow for translations that
     * will replace up to one character at a time.
     */
    abstract static class CodePointTranslator extends CharSequenceTranslator {

        /**
         * Implementation of translate that maps onto the abstract translate (int, Writer) method.
         * {@inheritDoc}
         *
         * @param input the character sequence to translate
         * @param index the current index in the input sequence
         * @param out the destination writer for translated output
         * @return {@code 1} if translation occurs for the current code point; otherwise {@code 0}
         * @throws NullPointerException if {@code input} is null, or {@code out} is null when this translator writes output
         * @throws IndexOutOfBoundsException if {@code index} is outside the input character range
         * @throws IOException if writing translated output fails
         */
        @Override
        public final int translate(final CharSequence input, final int index, final Writer out)
                throws NullPointerException, IndexOutOfBoundsException, IOException {
            final int codepoint = Character.codePointAt(input, index);
            final boolean consumed = translate(codepoint, out);
            return consumed ? 1 : 0;
        }

        /**
         * Translates the specified codepoint into another.
         *
         * @param codepoint int character input to translate
         * @param out Writer to optionally push the translated output to
         * @return boolean whether translation occurred or not
         * @throws IOException if and only if the Writer produces an IOException
         */
        public abstract boolean translate(int codepoint, Writer out) throws IOException;

    }

    /**
     * Translator backing {@link EscapeUtil#ESCAPE_CSV}: quotes a single CSV field when it contains
     * a comma, a double quote, CR, or LF, doubling any embedded double quotes. Consumes the whole
     * input in one pass, so it must be invoked with {@code index == 0}.
     */
    static class CsvEscaper extends CharSequenceTranslator {

        /** The Constant CSV_DELIMITER. */
        private static final char CSV_DELIMITER = ',';

        /** The Constant CSV_QUOTE. */
        static final char CSV_QUOTE = '"';

        /** The Constant CSV_QUOTE_STR. */
        static final String CSV_QUOTE_STR = "\"";

        /** The Constant CSV_ESCAPED_QUOTE_STR. */
        static final String CSV_ESCAPED_QUOTE_STR = "\"\"";

        /** The Constant CSV_SEARCH_CHARS. */
        static final char[] CSV_SEARCH_CHARS = { CSV_DELIMITER, CSV_QUOTE, CR, LF };

        /**
         * Translates the entire input as a single CSV field, enclosing it in double quotes
         * and escaping embedded double quotes if the input contains any CSV special characters
         * (comma, double quote, CR, or LF). This translator always processes the full input
         * in one pass; {@code index} must be {@code 0}.
         *
         * @param input the CharSequence being translated
         * @param index the index of the current character in the sequence; must be {@code 0}
         * @param out the Writer to write the escaped output to
         * @return the number of Unicode code points in the complete {@code input}, which may be less than its UTF-16 length
         * @throws IllegalStateException if {@code index} is not {@code 0}
         * @throws NullPointerException if {@code input} or {@code out} is null and {@code index} is zero
         * @throws IOException if writing escaped characters to the supplied output fails
         */
        @Override
        public int translate(final CharSequence input, final int index, final Writer out) throws IllegalStateException, NullPointerException, IOException {

            if (index != 0) {
                throw new IllegalStateException("CsvEscaper should never reach the [1] index");
            }

            final String str = input.toString();

            if (Strings.containsNone(str, CSV_SEARCH_CHARS)) {
                out.write(str);
            } else {
                out.write(CSV_QUOTE);
                out.write(Strings.replaceAll(str, CSV_QUOTE_STR, CSV_ESCAPED_QUOTE_STR));
                out.write(CSV_QUOTE);
            }
            return Character.codePointCount(input, 0, input.length());
        }
    }

    /**
     * Translator backing {@link EscapeUtil#UNESCAPE_CSV}: strips the surrounding double quotes of a
     * single CSV field and collapses doubled double quotes, including plain and empty quoted fields.
     * Consumes the whole input in one pass, so it must
     * be invoked with {@code index == 0}.
     */
    static class CsvUnescaper extends CharSequenceTranslator {

        /** The Constant CSV_QUOTE. */
        static final char CSV_QUOTE = '"';

        /** The Constant CSV_QUOTE_STR. */
        static final String CSV_QUOTE_STR = "\"";

        /** The Constant CSV_ESCAPED_QUOTE_STR. */
        static final String CSV_ESCAPED_QUOTE_STR = "\"\"";

        /**
         * Translates the entire input as a single CSV field, stripping surrounding double quotes
         * and unescaping doubled double quotes ({@code ""} to {@code "}) if the input is
         * enclosed in double quotes. If the input is
         * not quoted, it is written to {@code out} unchanged. This translator always processes
         * the full input in one pass; {@code index} must be {@code 0}.
         *
         * @param input the CharSequence being translated
         * @param index the index of the current character in the sequence; must be {@code 0}
         * @param out the Writer to write the unescaped output to
         * @return the number of Unicode code points in the complete {@code input}, which may be less than its UTF-16 length
         * @throws IllegalStateException if {@code index} is not {@code 0}
         * @throws NullPointerException if {@code input} or {@code out} is null and {@code index} is zero
         * @throws IOException if writing escaped characters to the supplied output fails
         */
        @Override
        public int translate(final CharSequence input, final int index, final Writer out) throws IllegalStateException, NullPointerException, IOException {

            if (index != 0) {
                throw new IllegalStateException("CsvUnescaper should never reach the [1] index");
            }

            // length < 2: a single '"' satisfies both charAt checks (same character), but it is
            // not an enclosed-in-quotes value and subSequence(1, 0) would throw.
            if (input.length() < 2 || input.charAt(0) != CSV_QUOTE || input.charAt(input.length() - 1) != CSV_QUOTE) {
                out.write(input.toString());
                return Character.codePointCount(input, 0, input.length());
            }

            // strip quotes
            final String quoteless = input.subSequence(1, input.length() - 1).toString();

            // CSV permits optional quoting even when the field contains no delimiter or escape.
            out.write(Strings.replaceAll(quoteless, CSV_ESCAPED_QUOTE_STR, CSV_QUOTE_STR));
            return Character.codePointCount(input, 0, input.length());
        }
    }

    /**
     * Class holding the character-entity lookup tables for HTML and XML - generally for use with
     * the {@link LookupTranslator}.
     * All arrays are of length [*][2], where index 0 is the key and index 1 is the replacement.
     *
     * <p>Every accessor below returns a <i>shallow</i> copy: the outer array is new, but the
     * two-element rows are shared with the internal constant table. Callers may reorder or drop
     * rows, but must not modify a row in place.</p>
     */
    static class EntityArrays {
        private EntityArrays() {

        }

        /**
         * Mapping to escape <a href="https://secure.wikimedia.org/wikipedia/en/wiki/ISO/IEC_8859-1">ISO-8859-1</a>
         * characters to their named HTML 3.x equivalents.
         * @return the mapping array for ISO-8859-1 character escape sequences
         */
        public static String[][] iso8859_1Escape() {
            return ISO8859_1_ESCAPE.clone();
        }

        /** The Constant ISO8859_1_ESCAPE. */
        private static final String[][] ISO8859_1_ESCAPE = { { "\u00A0", "&nbsp;" }, // non-breaking space
                { "\u00A1", "&iexcl;" }, // inverted exclamation mark
                { "\u00A2", "&cent;" }, // cent sign
                { "\u00A3", "&pound;" }, // pound sign
                { "\u00A4", "&curren;" }, // currency sign
                { "\u00A5", "&yen;" }, // yen sign = yuan sign
                { "\u00A6", "&brvbar;" }, // broken bar = broken vertical bar
                { "\u00A7", "&sect;" }, // section sign
                { "\u00A8", "&uml;" }, // diaeresis = spacing diaeresis
                { "\u00A9", "&copy;" }, // © - copyright sign
                { "\u00AA", "&ordf;" }, // feminine ordinal indicator
                { "\u00AB", "&laquo;" }, // left-pointing double angle quotation mark = left pointing guillemet
                { "\u00AC", "&not;" }, // not sign
                { "\u00AD", "&shy;" }, // soft hyphen = discretionary hyphen
                { "\u00AE", "&reg;" }, // ® - registered trademark sign
                { "\u00AF", "&macr;" }, // macron = spacing macron = overline = APL overbar
                { "\u00B0", "&deg;" }, // degree sign
                { "\u00B1", "&plusmn;" }, // plus-minus sign = plus-or-minus sign
                { "\u00B2", "&sup2;" }, // superscript two = superscript digit two = squared
                { "\u00B3", "&sup3;" }, // superscript three = superscript digit three = cubed
                { "\u00B4", "&acute;" }, // acute accent = spacing acute
                { "\u00B5", "&micro;" }, // micro sign
                { "\u00B6", "&para;" }, // pilcrow sign = paragraph sign
                { "\u00B7", "&middot;" }, // middle dot = Georgian comma = Greek middle dot
                { "\u00B8", "&cedil;" }, // cedilla = spacing cedilla
                { "\u00B9", "&sup1;" }, // superscript one = superscript digit one
                { "\u00BA", "&ordm;" }, // masculine ordinal indicator
                { "\u00BB", "&raquo;" }, // right-pointing double angle quotation mark = right pointing guillemet
                { "\u00BC", "&frac14;" }, // vulgar fraction one quarter = fraction one quarter
                { "\u00BD", "&frac12;" }, // vulgar fraction one half = fraction one half
                { "\u00BE", "&frac34;" }, // vulgar fraction three quarters = fraction three quarters
                { "\u00BF", "&iquest;" }, // inverted question mark = turned question mark
                { "\u00C0", "&Agrave;" }, //  - uppercase A, grave accent
                { "\u00C1", "&Aacute;" }, //  - uppercase A, acute accent
                { "\u00C2", "&Acirc;" }, //  - uppercase A, circumflex accent
                { "\u00C3", "&Atilde;" }, //  - uppercase A, tilde
                { "\u00C4", "&Auml;" }, //  - uppercase A, umlaut
                { "\u00C5", "&Aring;" }, //  - uppercase A, ring
                { "\u00C6", "&AElig;" }, //  - uppercase AE
                { "\u00C7", "&Ccedil;" }, // Ç - uppercase C, cedilla
                { "\u00C8", "&Egrave;" }, // È - uppercase E, grave accent
                { "\u00C9", "&Eacute;" }, // É - uppercase E, acute accent
                { "\u00CA", "&Ecirc;" }, // Ê - uppercase E, circumflex accent
                { "\u00CB", "&Euml;" }, // Ë - uppercase E, umlaut
                { "\u00CC", "&Igrave;" }, // Ì - uppercase I, grave accent
                { "\u00CD", "&Iacute;" }, //  - uppercase I, acute accent
                { "\u00CE", "&Icirc;" }, //  - uppercase I, circumflex accent
                { "\u00CF", "&Iuml;" }, //  - uppercase I, umlaut
                { "\u00D0", "&ETH;" }, //  - uppercase Eth, Icelandic
                { "\u00D1", "&Ntilde;" }, // Ñ - uppercase N, tilde
                { "\u00D2", "&Ograve;" }, // Ò - uppercase O, grave accent
                { "\u00D3", "&Oacute;" }, // Ó - uppercase O, acute accent
                { "\u00D4", "&Ocirc;" }, // Ô - uppercase O, circumflex accent
                { "\u00D5", "&Otilde;" }, // Õ - uppercase O, tilde
                { "\u00D6", "&Ouml;" }, // Ö - uppercase O, umlaut
                { "\u00D7", "&times;" }, // multiplication sign
                { "\u00D8", "&Oslash;" }, // Ø - uppercase O, slash
                { "\u00D9", "&Ugrave;" }, // Ù - uppercase U, grave accent
                { "\u00DA", "&Uacute;" }, // Ú - uppercase U, acute accent
                { "\u00DB", "&Ucirc;" }, // Û - uppercase U, circumflex accent
                { "\u00DC", "&Uuml;" }, // Ü - uppercase U, umlaut
                { "\u00DD", "&Yacute;" }, //  - uppercase Y, acute accent
                { "\u00DE", "&THORN;" }, // Þ - uppercase THORN, Icelandic
                { "\u00DF", "&szlig;" }, // ß - lowercase sharps, German
                { "\u00E0", "&agrave;" }, // à - lowercase a, grave accent
                { "\u00E1", "&aacute;" }, // á - lowercase a, acute accent
                { "\u00E2", "&acirc;" }, // â - lowercase a, circumflex accent
                { "\u00E3", "&atilde;" }, // ã - lowercase a, tilde
                { "\u00E4", "&auml;" }, // ä - lowercase a, umlaut
                { "\u00E5", "&aring;" }, // å - lowercase a, ring
                { "\u00E6", "&aelig;" }, // æ - lowercase ae
                { "\u00E7", "&ccedil;" }, // ç - lowercase c, cedilla
                { "\u00E8", "&egrave;" }, // è - lowercase e, grave accent
                { "\u00E9", "&eacute;" }, // é - lowercase e, acute accent
                { "\u00EA", "&ecirc;" }, // ê - lowercase e, circumflex accent
                { "\u00EB", "&euml;" }, // ë - lowercase e, umlaut
                { "\u00EC", "&igrave;" }, // ì - lowercase i, grave accent
                { "\u00ED", "&iacute;" }, // í - lowercase i, acute accent
                { "\u00EE", "&icirc;" }, // î - lowercase i, circumflex accent
                { "\u00EF", "&iuml;" }, // ï - lowercase i, umlaut
                { "\u00F0", "&eth;" }, // ð - lowercase eth, Icelandic
                { "\u00F1", "&ntilde;" }, // ñ - lowercase n, tilde
                { "\u00F2", "&ograve;" }, // ò - lowercase o, grave accent
                { "\u00F3", "&oacute;" }, // ó - lowercase o, acute accent
                { "\u00F4", "&ocirc;" }, // ô - lowercase o, circumflex accent
                { "\u00F5", "&otilde;" }, // õ - lowercase o, tilde
                { "\u00F6", "&ouml;" }, // ö - lowercase o, umlaut
                { "\u00F7", "&divide;" }, // division sign
                { "\u00F8", "&oslash;" }, // ø - lowercase o, slash
                { "\u00F9", "&ugrave;" }, // ù - lowercase u, grave accent
                { "\u00FA", "&uacute;" }, // ú - lowercase u, acute accent
                { "\u00FB", "&ucirc;" }, // û - lowercase u, circumflex accent
                { "\u00FC", "&uuml;" }, // ü - lowercase u, umlaut
                { "\u00FD", "&yacute;" }, // ý - lowercase y, acute accent
                { "\u00FE", "&thorn;" }, // þ - lowercase thorn, Icelandic
                { "\u00FF", "&yuml;" }, // ÿ - lowercase y, umlaut
        };

        /**
         * Reverse of {@link #iso8859_1Escape()} for unescaping purposes.
         * @return the mapping array for ISO-8859-1 character unescape sequences
         */
        public static String[][] iso8859_1Unescape() {
            return ISO8859_1_UNESCAPE.clone();
        }

        /** The Constant ISO8859_1_UNESCAPE. */
        private static final String[][] ISO8859_1_UNESCAPE = invert(ISO8859_1_ESCAPE);

        /**
         * Mapping to escape additional <a href="http://www.w3.org/TR/REC-html40/sgml/entities.html">character entity
         * references</a>. Note that this must be used with {@link #iso8859_1Escape()} to get the full list of
         * HTML 4.0 character entities.
         * @return the mapping array for HTML 4.0 extended character escape sequences
         */
        public static String[][] html40ExtendedEscape() {
            return HTML40_EXTENDED_ESCAPE.clone();
        }

        /** The Constant HTML40_EXTENDED_ESCAPE. */
        private static final String[][] HTML40_EXTENDED_ESCAPE = {
                // <!-- Latin Extended-B -->
                { "\u0192", "&fnof;" }, // latin small f with hook = function= florin, U+0192 ISOtech -->
                // <!-- Greek -->
                { "\u0391", "&Alpha;" }, // greek capital letter alpha, U+0391 -->
                { "\u0392", "&Beta;" }, // greek capital letter beta, U+0392 -->
                { "\u0393", "&Gamma;" }, // greek capital letter gamma,U+0393 ISOgrk3 -->
                { "\u0394", "&Delta;" }, // greek capital letter delta,U+0394 ISOgrk3 -->
                { "\u0395", "&Epsilon;" }, // greek capital letter epsilon, U+0395 -->
                { "\u0396", "&Zeta;" }, // greek capital letter zeta, U+0396 -->
                { "\u0397", "&Eta;" }, // greek capital letter eta, U+0397 -->
                { "\u0398", "&Theta;" }, // greek capital letter theta,U+0398 ISOgrk3 -->
                { "\u0399", "&Iota;" }, // greek capital letter iota, U+0399 -->
                { "\u039A", "&Kappa;" }, // greek capital letter kappa, U+039A -->
                { "\u039B", "&Lambda;" }, // greek capital letter lambda,U+039B ISOgrk3 -->
                { "\u039C", "&Mu;" }, // greek capital letter mu, U+039C -->
                { "\u039D", "&Nu;" }, // greek capital letter nu, U+039D -->
                { "\u039E", "&Xi;" }, // greek capital letter xi, U+039E ISOgrk3 -->
                { "\u039F", "&Omicron;" }, // greek capital letter omicron, U+039F -->
                { "\u03A0", "&Pi;" }, // greek capital letter pi, U+03A0 ISOgrk3 -->
                { "\u03A1", "&Rho;" }, // greek capital letter rho, U+03A1 -->
                // <!-- there is no Sigmaf, and no U+03A2 character either -->
                { "\u03A3", "&Sigma;" }, // greek capital letter sigma,U+03A3 ISOgrk3 -->
                { "\u03A4", "&Tau;" }, // greek capital letter tau, U+03A4 -->
                { "\u03A5", "&Upsilon;" }, // greek capital letter upsilon,U+03A5 ISOgrk3 -->
                { "\u03A6", "&Phi;" }, // greek capital letter phi,U+03A6 ISOgrk3 -->
                { "\u03A7", "&Chi;" }, // greek capital letter chi, U+03A7 -->
                { "\u03A8", "&Psi;" }, // greek capital letter psi,U+03A8 ISOgrk3 -->
                { "\u03A9", "&Omega;" }, // greek capital letter omega,U+03A9 ISOgrk3 -->
                { "\u03B1", "&alpha;" }, // greek small letter alpha,U+03B1 ISOgrk3 -->
                { "\u03B2", "&beta;" }, // greek small letter beta, U+03B2 ISOgrk3 -->
                { "\u03B3", "&gamma;" }, // greek small letter gamma,U+03B3 ISOgrk3 -->
                { "\u03B4", "&delta;" }, // greek small letter delta,U+03B4 ISOgrk3 -->
                { "\u03B5", "&epsilon;" }, // greek small letter epsilon,U+03B5 ISOgrk3 -->
                { "\u03B6", "&zeta;" }, // greek small letter zeta, U+03B6 ISOgrk3 -->
                { "\u03B7", "&eta;" }, // greek small letter eta, U+03B7 ISOgrk3 -->
                { "\u03B8", "&theta;" }, // greek small letter theta,U+03B8 ISOgrk3 -->
                { "\u03B9", "&iota;" }, // greek small letter iota, U+03B9 ISOgrk3 -->
                { "\u03BA", "&kappa;" }, // greek small letter kappa,U+03BA ISOgrk3 -->
                { "\u03BB", "&lambda;" }, // greek small letter lambda,U+03BB ISOgrk3 -->
                { "\u03BC", "&mu;" }, // greek small letter mu, U+03BC ISOgrk3 -->
                { "\u03BD", "&nu;" }, // greek small letter nu, U+03BD ISOgrk3 -->
                { "\u03BE", "&xi;" }, // greek small letter xi, U+03BE ISOgrk3 -->
                { "\u03BF", "&omicron;" }, // greek small letter omicron, U+03BF NEW -->
                { "\u03C0", "&pi;" }, // greek small letter pi, U+03C0 ISOgrk3 -->
                { "\u03C1", "&rho;" }, // greek small letter rho, U+03C1 ISOgrk3 -->
                { "\u03C2", "&sigmaf;" }, // greek small letter final sigma,U+03C2 ISOgrk3 -->
                { "\u03C3", "&sigma;" }, // greek small letter sigma,U+03C3 ISOgrk3 -->
                { "\u03C4", "&tau;" }, // greek small letter tau, U+03C4 ISOgrk3 -->
                { "\u03C5", "&upsilon;" }, // greek small letter upsilon,U+03C5 ISOgrk3 -->
                { "\u03C6", "&phi;" }, // greek small letter phi, U+03C6 ISOgrk3 -->
                { "\u03C7", "&chi;" }, // greek small letter chi, U+03C7 ISOgrk3 -->
                { "\u03C8", "&psi;" }, // greek small letter psi, U+03C8 ISOgrk3 -->
                { "\u03C9", "&omega;" }, // greek small letter omega,U+03C9 ISOgrk3 -->
                { "\u03D1", "&thetasym;" }, // greek small letter theta symbol,U+03D1 NEW -->
                { "\u03D2", "&upsih;" }, // greek upsilon with hook symbol,U+03D2 NEW -->
                { "\u03D6", "&piv;" }, // greek pi symbol, U+03D6 ISOgrk3 -->
                // <!-- General Punctuation -->
                { "\u2022", "&bull;" }, // bullet = black small circle,U+2022 ISOpub -->
                // <!-- bullet is NOT the same as bullet operator, U+2219 -->
                { "\u2026", "&hellip;" }, // horizontal ellipsis = three dot leader,U+2026 ISOpub -->
                { "\u2032", "&prime;" }, // prime = minutes = feet, U+2032 ISOtech -->
                { "\u2033", "&Prime;" }, // double prime = seconds = inches,U+2033 ISOtech -->
                { "\u203E", "&oline;" }, // overline = spacing overscore,U+203E NEW -->
                { "\u2044", "&frasl;" }, // fraction slash, U+2044 NEW -->
                // <!-- Letterlike Symbols -->
                { "\u2118", "&weierp;" }, // script capital P = power set= Weierstrass p, U+2118 ISOamso -->
                { "\u2111", "&image;" }, // blackletter capital I = imaginary part,U+2111 ISOamso -->
                { "\u211C", "&real;" }, // blackletter capital R = real part symbol,U+211C ISOamso -->
                { "\u2122", "&trade;" }, // trade mark sign, U+2122 ISOnum -->
                { "\u2135", "&alefsym;" }, // alef symbol = first transfinite cardinal,U+2135 NEW -->
                // <!-- alef symbol is NOT the same as hebrew letter alef,U+05D0 although the
                // same glyph could be used to depict both characters -->
                // <!-- Arrows -->
                { "\u2190", "&larr;" }, // leftwards arrow, U+2190 ISOnum -->
                { "\u2191", "&uarr;" }, // upwards arrow, U+2191 ISOnum-->
                { "\u2192", "&rarr;" }, // rightwards arrow, U+2192 ISOnum -->
                { "\u2193", "&darr;" }, // downwards arrow, U+2193 ISOnum -->
                { "\u2194", "&harr;" }, // left right arrow, U+2194 ISOamsa -->
                { "\u21B5", "&crarr;" }, // downwards arrow with corner leftwards= carriage return, U+21B5 NEW -->
                { "\u21D0", "&lArr;" }, // leftwards double arrow, U+21D0 ISOtech -->
                // <!-- ISO 10646 does not say that lArr is the same as the 'is implied by'
                // arrow but also does not have any other character for that function.
                // So ? lArr canbe used for 'is implied by' as ISOtech suggests -->
                { "\u21D1", "&uArr;" }, // upwards double arrow, U+21D1 ISOamsa -->
                { "\u21D2", "&rArr;" }, // rightwards double arrow,U+21D2 ISOtech -->
                // <!-- ISO 10646 does not say this is the 'implies' character but does not
                // have another character with this function so ?rArr can be used for
                // 'implies' as ISOtech suggests -->
                { "\u21D3", "&dArr;" }, // downwards double arrow, U+21D3 ISOamsa -->
                { "\u21D4", "&hArr;" }, // left right double arrow,U+21D4 ISOamsa -->
                // <!-- Mathematical Operators -->
                { "\u2200", "&forall;" }, // for all, U+2200 ISOtech -->
                { "\u2202", "&part;" }, // partial differential, U+2202 ISOtech -->
                { "\u2203", "&exist;" }, // there exists, U+2203 ISOtech -->
                { "\u2205", "&empty;" }, // empty set = null set = diameter,U+2205 ISOamso -->
                { "\u2207", "&nabla;" }, // nabla = backward difference,U+2207 ISOtech -->
                { "\u2208", "&isin;" }, // element of, U+2208 ISOtech -->
                { "\u2209", "&notin;" }, // not an element of, U+2209 ISOtech -->
                { "\u220B", "&ni;" }, // contains as member, U+220B ISOtech -->
                // <!-- should there be a more memorable name than 'ni'? -->
                { "\u220F", "&prod;" }, // n-ary product = product sign,U+220F ISOamsb -->
                // <!-- prod is NOT the same character as U+03A0 'greek capital letter pi'
                // though the same glyph might be used for both -->
                { "\u2211", "&sum;" }, // n-ary summation, U+2211 ISOamsb -->
                // <!-- sum is NOT the same character as U+03A3 'greek capital letter sigma'
                // though the same glyph might be used for both -->
                { "\u2212", "&minus;" }, // minus sign, U+2212 ISOtech -->
                { "\u2217", "&lowast;" }, // asterisk operator, U+2217 ISOtech -->
                { "\u221A", "&radic;" }, // square root = radical sign,U+221A ISOtech -->
                { "\u221D", "&prop;" }, // proportional to, U+221D ISOtech -->
                { "\u221E", "&infin;" }, // infinity, U+221E ISOtech -->
                { "\u2220", "&ang;" }, // angle, U+2220 ISOamso -->
                { "\u2227", "&and;" }, // logical and = wedge, U+2227 ISOtech -->
                { "\u2228", "&or;" }, // logical or = vee, U+2228 ISOtech -->
                { "\u2229", "&cap;" }, // intersection = cap, U+2229 ISOtech -->
                { "\u222A", "&cup;" }, // union = cup, U+222A ISOtech -->
                { "\u222B", "&int;" }, // integral, U+222B ISOtech -->
                { "\u2234", "&there4;" }, // therefore, U+2234 ISOtech -->
                { "\u223C", "&sim;" }, // tilde operator = varies with = similar to,U+223C ISOtech -->
                // <!-- tilde operator is NOT the same character as the tilde, U+007E,although
                // the same glyph might be used to represent both -->
                { "\u2245", "&cong;" }, // approximately equal to, U+2245 ISOtech -->
                { "\u2248", "&asymp;" }, // almost equal to = asymptotic to,U+2248 ISOamsr -->
                { "\u2260", "&ne;" }, // not equal to, U+2260 ISOtech -->
                { "\u2261", "&equiv;" }, // identical to, U+2261 ISOtech -->
                { "\u2264", "&le;" }, // less-than or equal to, U+2264 ISOtech -->
                { "\u2265", "&ge;" }, // greater-than or equal to,U+2265 ISOtech -->
                { "\u2282", "&sub;" }, // subset of, U+2282 ISOtech -->
                { "\u2283", "&sup;" }, // superset of, U+2283 ISOtech -->
                // <!-- note that nsup, 'not a superset of, U+2283' is not covered by the
                // Symbol font encoding and is not included. Should it be, for symmetry?
                // It is in ISOamsn -->,
                { "\u2284", "&nsub;" }, // not a subset of, U+2284 ISOamsn -->
                { "\u2286", "&sube;" }, // subset of or equal to, U+2286 ISOtech -->
                { "\u2287", "&supe;" }, // superset of or equal to,U+2287 ISOtech -->
                { "\u2295", "&oplus;" }, // circled plus = direct sum,U+2295 ISOamsb -->
                { "\u2297", "&otimes;" }, // circled times = vector product,U+2297 ISOamsb -->
                { "\u22A5", "&perp;" }, // up tack = orthogonal to = perpendicular,U+22A5 ISOtech -->
                { "\u22C5", "&sdot;" }, // dot operator, U+22C5 ISOamsb -->
                // <!-- dot operator is NOT the same character as U+00B7 middle dot -->
                // <!-- Miscellaneous Technical -->
                { "\u2308", "&lceil;" }, // left ceiling = apl upstile,U+2308 ISOamsc -->
                { "\u2309", "&rceil;" }, // right ceiling, U+2309 ISOamsc -->
                { "\u230A", "&lfloor;" }, // left floor = apl downstile,U+230A ISOamsc -->
                { "\u230B", "&rfloor;" }, // right floor, U+230B ISOamsc -->
                { "\u2329", "&lang;" }, // left-pointing angle bracket = bra,U+2329 ISOtech -->
                // <!-- lang is NOT the same character as U+003C 'less than' or U+2039 'single left-pointing angle quotation
                // mark' -->
                { "\u232A", "&rang;" }, // right-pointing angle bracket = ket,U+232A ISOtech -->
                // <!-- rang is NOT the same character as U+003E 'greater than' or U+203A
                // 'single right-pointing angle quotation mark' -->
                // <!-- Geometric Shapes -->
                { "\u25CA", "&loz;" }, // lozenge, U+25CA ISOpub -->
                // <!-- Miscellaneous Symbols -->
                { "\u2660", "&spades;" }, // black spade suit, U+2660 ISOpub -->
                // <!-- black here seems to mean filled as opposed to hollow -->
                { "\u2663", "&clubs;" }, // black club suit = shamrock,U+2663 ISOpub -->
                { "\u2665", "&hearts;" }, // black heart suit = valentine,U+2665 ISOpub -->
                { "\u2666", "&diams;" }, // black diamond suit, U+2666 ISOpub -->

                // <!-- Latin Extended-A -->
                { "\u0152", "&OElig;" }, // -- latin capital ligature OE,U+0152 ISOlat2 -->
                { "\u0153", "&oelig;" }, // -- latin small ligature oe, U+0153 ISOlat2 -->
                // <!-- ligature is a misnomer, this is a separate character in some languages -->
                { "\u0160", "&Scaron;" }, // -- latin capital letter S with caron,U+0160 ISOlat2 -->
                { "\u0161", "&scaron;" }, // -- latin small letter s with caron,U+0161 ISOlat2 -->
                { "\u0178", "&Yuml;" }, // -- latin capital letter Y with diaeresis,U+0178 ISOlat2 -->
                // <!-- Spacing Modifier Letters -->
                { "\u02C6", "&circ;" }, // -- modifier letter circumflex accent,U+02C6 ISOpub -->
                { "\u02DC", "&tilde;" }, // small tilde, U+02DC ISOdia -->
                // <!-- General Punctuation -->
                { "\u2002", "&ensp;" }, // en space, U+2002 ISOpub -->
                { "\u2003", "&emsp;" }, // em space, U+2003 ISOpub -->
                { "\u2009", "&thinsp;" }, // thin space, U+2009 ISOpub -->
                { "\u200C", "&zwnj;" }, // zero width non-joiner,U+200C NEW RFC 2070 -->
                { "\u200D", "&zwj;" }, // zero width joiner, U+200D NEW RFC 2070 -->
                { "\u200E", "&lrm;" }, // left-to-right mark, U+200E NEW RFC 2070 -->
                { "\u200F", "&rlm;" }, // right-to-left mark, U+200F NEW RFC 2070 -->
                { "\u2013", "&ndash;" }, // en dash, U+2013 ISOpub -->
                { "\u2014", "&mdash;" }, // em dash, U+2014 ISOpub -->
                { "\u2018", "&lsquo;" }, // left single quotation mark,U+2018 ISOnum -->
                { "\u2019", "&rsquo;" }, // right single quotation mark,U+2019 ISOnum -->
                { "\u201A", "&sbquo;" }, // single low-9 quotation mark, U+201A NEW -->
                { "\u201C", "&ldquo;" }, // left double quotation mark,U+201C ISOnum -->
                { "\u201D", "&rdquo;" }, // right double quotation mark,U+201D ISOnum -->
                { "\u201E", "&bdquo;" }, // double low-9 quotation mark, U+201E NEW -->
                { "\u2020", "&dagger;" }, // dagger, U+2020 ISOpub -->
                { "\u2021", "&Dagger;" }, // double dagger, U+2021 ISOpub -->
                { "\u2030", "&permil;" }, // per mille sign, U+2030 ISOtech -->
                { "\u2039", "&lsaquo;" }, // single left-pointing angle quotation mark,U+2039 ISO proposed -->
                // <!-- lsaquo is proposed but not yet ISO standardized -->
                { "\u203A", "&rsaquo;" }, // single right-pointing angle quotation mark,U+203A ISO proposed -->
                // <!-- rsaquo is proposed but not yet ISO standardized -->
                { "\u20AC", "&euro;" }, // -- euro sign, U+20AC NEW -->
        };

        /**
         * Reverse of {@link #html40ExtendedEscape()} for unescaping purposes.
         * @return the mapping array for HTML 4.0 extended character unescape sequences
         */
        public static String[][] html40ExtendedUnescape() {
            return HTML40_EXTENDED_UNESCAPE.clone();
        }

        /** The Constant HTML40_EXTENDED_UNESCAPE. */
        private static final String[][] HTML40_EXTENDED_UNESCAPE = invert(HTML40_EXTENDED_ESCAPE);

        /**
         * Mapping to escape the basic XML and HTML character entities.
         *
         * Namely: {@code " & < >}.
         * @return the mapping array for basic XML and HTML character escape sequences
         */
        public static String[][] basicEscape() {
            return BASIC_ESCAPE.clone();
        }

        /** The Constant BASIC_ESCAPE. */
        private static final String[][] BASIC_ESCAPE = { { "\"", "&quot;" }, // " - double-quote
                { "&", "&amp;" }, // & - ampersand
                { "<", "&lt;" }, // < - less-than
                { ">", "&gt;" }, // > - greater-than
        };

        /**
         * Reverse of {@link #basicEscape()} for unescaping purposes.
         * @return the mapping array for basic XML and HTML character unescape sequences
         */
        public static String[][] basicUnescape() {
            return BASIC_UNESCAPE.clone();
        }

        /** The Constant BASIC_UNESCAPE. */
        private static final String[][] BASIC_UNESCAPE = invert(BASIC_ESCAPE);

        /**
         * Mapping to escape the apostrophe character to its XML character entity ({@code &apos;}).
         * @return the mapping array for apostrophe character escape sequences
         */
        public static String[][] aposEscape() {
            return APOS_ESCAPE.clone();
        }

        /** The Constant APOS_ESCAPE. */
        private static final String[][] APOS_ESCAPE = { { "'", "&apos;" }, // XML apostrophe
        };

        /**
         * Reverse of {@link #aposEscape()} for unescaping purposes.
         * @return the mapping array for apostrophe character unescape sequences
         */
        public static String[][] aposUnescape() {
            return APOS_UNESCAPE.clone();
        }

        /** The Constant APOS_UNESCAPE. */
        private static final String[][] APOS_UNESCAPE = invert(APOS_ESCAPE);

        /**
         * Mapping to escape the Java control characters.
         *
         * Namely: {@code \b \n \t \f \r}.
         * @return the mapping array for Java control character escape sequences
         */
        public static String[][] javaCtrlCharsEscape() {
            return JAVA_CTRL_CHARS_ESCAPE.clone();
        }

        /** The Constant JAVA_CTRL_CHARS_ESCAPE. */
        private static final String[][] JAVA_CTRL_CHARS_ESCAPE = { { "\b", "\\b" }, { "\n", "\\n" }, { "\t", "\\t" }, { "\f", "\\f" }, { "\r", "\\r" } };

        /**
         * Reverse of {@link #javaCtrlCharsEscape()} for unescaping purposes.
         * @return the mapping array for Java control character unescape sequences
         */
        public static String[][] javaCtrlCharsUnescape() {
            return JAVA_CTRL_CHARS_UNESCAPE.clone();
        }

        /** The Constant JAVA_CTRL_CHARS_UNESCAPE. */
        private static final String[][] JAVA_CTRL_CHARS_UNESCAPE = invert(JAVA_CTRL_CHARS_ESCAPE);

        /**
         * Inverts an escape mapping array by swapping the source and replacement in each entry,
         * effectively turning an escape table into an unescape table.
         *
         * @param array the two-dimensional {@code String} array to invert; must not be {@code null}
         * @return a new {@code String[][]} where each entry has its key and value swapped
         * @throws NullPointerException if {@code array} or one of its rows is null
         * @throws ArrayIndexOutOfBoundsException if a row contains fewer than two elements
         */
        public static String[][] invert(final String[][] array) throws NullPointerException, ArrayIndexOutOfBoundsException {
            final String[][] newarray = new String[array.length][2];
            for (int i = 0; i < array.length; i++) {
                newarray[i][0] = array[i][1];
                newarray[i][1] = array[i][0];
            }
            return newarray;
        }

    }
}
