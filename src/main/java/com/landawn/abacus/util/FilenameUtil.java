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

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import com.landawn.abacus.annotation.MayReturnNull;

/**
 * General filename and filepath manipulation utilities.
 *
 * <p>This class helps avoid problems when moving between Windows and Unix-based systems
 * by providing platform-independent filename operations. It's copied from Apache Commons IO
 * developed at The Apache Software Foundation under the Apache License 2.0.</p>
 *
 * <p>This class defines six components within a filename (example C:\dev\project\file.txt):</p>
 * <ul>
 * <li>the prefix - C:\</li>
 * <li>the path - dev\project\</li>
 * <li>the full path - C:\dev\project\</li>
 * <li>the name - file.txt</li>
 * <li>the base name - file</li>
 * <li>the extension - txt</li>
 * </ul>
 *
 * <p>Most methods work with both Unix and Windows separators and prefixes.</p>
 *
 * <p><b>The six components do not always partition the input.</b> {@link #getName(String)} and
 * {@link #getBaseName(String)} are defined purely as the text after the last separator, while
 * {@link #getPrefix(String)} and {@link #getFullPath(String)} understand prefixes. When a prefix does
 * not itself end in a separator the two overlap, so {@code getFullPath(f) + getName(f)} reconstructs
 * {@code f} only when the prefix is separator-terminated:</p>
 * <pre>{@code
 * FilenameUtil.getFullPath("a/b.txt");  // "a/"      + getName "b.txt"  -> "a/b.txt"   (reconstructs)
 * FilenameUtil.getFullPath("C:a");      // "C:"      + getName "C:a"    -> "C:C:a"     (does not)
 * FilenameUtil.getFullPath("~user");    // "~user/"  + getName "~user"  -> "~user/~user" (does not)
 * }</pre>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Get file extension
 * String ext = FilenameUtil.getExtension("report.pdf");   // returns "pdf"
 *
 * // Get base name without extension
 * String base = FilenameUtil.getBaseName("/docs/report.pdf");   // returns "report"
 *
 * // Normalize path (output uses the system separator)
 * String normalized = FilenameUtil.normalize("/foo/../bar/./file.txt");   // returns "/bar/file.txt" on Unix, "\\bar\\file.txt" on Windows
 *
 * // Check if file matches wildcard pattern
 * boolean matches = FilenameUtil.wildcardMatch("test.java", "*.java");   // returns true
 * }</pre>
 *
 * <p>Origin of code: Excalibur, Alexandria, Tomcat, Commons-Utils.</p>
 */
public final class FilenameUtil {

    private static final int NOT_FOUND = -1;

    /**
     * The extension separator character.
     * This is always a period/dot character: '.'
     */
    public static final char EXTENSION_SEPARATOR = '.';

    /**
     * The extension separator as a {@code String}.
     * This is always a single period/dot character: {@code "."}
     */
    public static final String EXTENSION_SEPARATOR_STR = Character.toString(EXTENSION_SEPARATOR);

    /**
     * The Unix separator character.
     */
    private static final char UNIX_SEPARATOR = '/';

    /**
     * The Windows separator character.
     */
    private static final char WINDOWS_SEPARATOR = '\\';

    /**
     * The system separator character.
     */
    private static final char SYSTEM_SEPARATOR = File.separatorChar;

    private FilenameUtil() {
        // Utility class - prevent instantiation
    }

    //-----------------------------------------------------------------------

    static boolean isSeparator(final char ch) {
        return ch == UNIX_SEPARATOR || ch == WINDOWS_SEPARATOR;
    }

    //-----------------------------------------------------------------------

    /**
     * Normalizes a path, removing double and single dot path steps.
     *
     * <p>This method normalizes a path to a standard format.
     * The input may contain separators in either Unix or Windows format.
     * The output will contain separators in the format of the system.</p>
     *
     * <p>A trailing slash will be retained.
     * A double slash <i>inside</i> a path will be merged to a single slash.
     * A single dot path segment will be removed.
     * A double dot will cause that path segment and the one before to be removed.
     * If the double dot has no parent path segment, {@code null} is returned.</p>
     *
     * <p>A <b>leading</b> double slash is not merged: it is treated as a Windows UNC prefix, so
     * {@code "//server/share/x"} keeps its {@code //}. A UNC prefix whose host component is empty, is not
     * followed by a separator, or is {@code "."} or {@code ".."}, is rejected: {@code normalize("//foo")},
     * {@code normalize("///foo")} and {@code normalize("//../foo")} all return {@code null}. This also
     * applies on Unix, where {@code "//foo"} would otherwise be an ordinary absolute path.</p>
     *
     * <p><b>Not idempotent in general.</b> The prefix is decided from the <i>first</i> characters of the
     * input, so removing a leading {@code "./"} can expose a prefix that was not there before, and
     * normalizing the result again gives a different answer:</p>
     * <ul>
     *   <li>{@code normalize("./~user")} is {@code "~user"}, but {@code normalize("~user")} is
     *       {@code "~user/"} — once {@code ~} is first it becomes a home-directory prefix, and a prefix
     *       always ends with a separator (see {@link #getPrefixLength(String)}).</li>
     *   <li>{@code normalize("./:")} is {@code ":"}, but {@code normalize(":")} is {@code null} — a
     *       leading {@code ':'} is not a legal prefix, even though it is a legal file name on Unix.</li>
     * </ul>
     * <p>Feed user input through this method once; do not treat its output as a fixed point.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Unix-style outputs shown; the actual output uses the system separator,
     * // e.g., normalize("/foo//") returns "\\foo\\" on Windows.
     * FilenameUtil.normalize("/foo//");              // returns "/foo/"
     * FilenameUtil.normalize("/foo/./");             // returns "/foo/"
     * FilenameUtil.normalize("/foo/../bar");         // returns "/bar"
     * FilenameUtil.normalize("/foo/../bar/");        // returns "/bar/"
     * FilenameUtil.normalize("/foo/../bar/../baz");  // returns "/baz"
     * FilenameUtil.normalize("/../");                // returns null
     * FilenameUtil.normalize("C:\\foo\\..\\bar");    // returns "C:\\bar" on Windows
     *
     * // A doubled separator is merged wherever it occurs, including immediately after the prefix,
     * // so it cannot hide a ".." that escapes the root:
     * FilenameUtil.normalize("C://a");     // returns "C:/a"
     * FilenameUtil.normalize("C://../a");  // returns null, exactly like "C:/../a"
     * }</pre>
     *
     * @param filename the filename to normalize, {@code null} returns {@code null}
     * @return the normalized filename, or {@code null} if it is invalid (for example, a leading {@code ..} with no parent)
     * @throws IllegalArgumentException if the filename contains a {@code null} byte.
     * @see IOUtil#simplifyPath(String)
     */
    @MayReturnNull
    public static String normalize(final String filename) throws IllegalArgumentException {
        return doNormalize(filename, SYSTEM_SEPARATOR, true);
    }

    /**
     * Normalizes a path with control over the separator character.
     *
     * <p>This method normalizes a path to a standard format.
     * The input may contain separators in either Unix or Windows format.
     * The output will contain separators in the format specified.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Force Unix separators
     * FilenameUtil.normalize("C:\\foo\\bar", true);   // returns "C:/foo/bar"
     *
     * // Force Windows separators
     * FilenameUtil.normalize("/foo/bar", false);   // returns "\\foo\\bar"
     * }</pre>
     *
     * @param filename the filename to normalize, {@code null} returns {@code null}
     * @param unixSeparator {@code true} if a unix separator should be used,
     *                      {@code false} if a windows separator should be used
     * @return the normalized filename, or {@code null} if it is invalid (for example, a leading {@code ..} with no parent)
     * @throws IllegalArgumentException if the filename contains a {@code null} byte.
     * @see IOUtil#simplifyPath(String)
     */
    @MayReturnNull
    public static String normalize(final String filename, final boolean unixSeparator) throws IllegalArgumentException {
        final char separator = unixSeparator ? UNIX_SEPARATOR : WINDOWS_SEPARATOR;
        return doNormalize(filename, separator, true);
    }

    //-----------------------------------------------------------------------

    /**
     * Normalizes a path, removing double and single dot path steps,
     * and removing a final directory separator unless it is part of the prefix.
     *
     * <p>This method is similar to {@link #normalize(String)} but removes
     * the trailing slash if present beyond the prefix. Root and home-directory prefixes retain
     * their separator; for example, {@code "/"}, {@code "C:/"}, and {@code "~/"} remain prefixes.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Unix-style outputs shown; the actual output uses the system separator,
     * // e.g., normalizeNoEndSeparator("/foo//") returns "\\foo" on Windows.
     * FilenameUtil.normalizeNoEndSeparator("/foo//");       // returns "/foo"
     * FilenameUtil.normalizeNoEndSeparator("/foo/./");      // returns "/foo"
     * FilenameUtil.normalizeNoEndSeparator("/foo/../bar");  // returns "/bar"
     * FilenameUtil.normalizeNoEndSeparator("/foo/bar/");    // returns "/foo/bar"
     * }</pre>
     *
     * @param filename the filename to normalize, {@code null} returns {@code null}
     * @return the normalized filename without trailing separator, or {@code null} if it is invalid
     * @throws IllegalArgumentException if the filename contains a {@code null} byte.
     */
    @MayReturnNull
    public static String normalizeNoEndSeparator(final String filename) throws IllegalArgumentException {
        return doNormalize(filename, SYSTEM_SEPARATOR, false);
    }

    /**
     * Normalizes a path with control over the separator and trailing slash.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Unix separators, no trailing slash
     * FilenameUtil.normalizeNoEndSeparator("C:\\foo\\bar\\", true);   // returns "C:/foo/bar"
     * }</pre>
     *
     * @param filename the filename to normalize, {@code null} returns {@code null}
     * @param unixSeparator {@code true} if a unix separator should be used,
     *                      {@code false} if a windows separator should be used
     * @return the normalized filename without trailing separator, or {@code null} if it is invalid
     * @throws IllegalArgumentException if the filename contains a {@code null} byte.
     */
    @MayReturnNull
    public static String normalizeNoEndSeparator(final String filename, final boolean unixSeparator) throws IllegalArgumentException {
        final char separator = unixSeparator ? UNIX_SEPARATOR : WINDOWS_SEPARATOR;
        return doNormalize(filename, separator, false);
    }

    private static String doNormalize(final String filename, final char separator, final boolean keepSeparator) {
        if (filename == null) {
            return null;
        }

        failIfNullBytePresent(filename);

        int size = filename.length();
        if (size == 0) {
            return filename;
        }
        final int prefix = getPrefixLength(filename);
        if (prefix < 0) {
            return null;
        }
        if (prefix > size) {
            return filename + separator; // A bare home-directory name such as "~user".
        }

        final char otherSeparator = separator == UNIX_SEPARATOR ? WINDOWS_SEPARATOR : UNIX_SEPARATOR;
        final int firstOther = filename.indexOf(otherSeparator);
        int compactFrom = prefix;
        if (firstOther == NOT_FOUND) {
            // A clean path needs no temporary array. A later ".." can still remove an
            // earlier segment because the compaction pass copies the whole prefix.
            while (compactFrom < size) {
                final int next = filename.indexOf(separator, compactFrom);
                final int length = (next == NOT_FOUND ? size : next) - compactFrom;
                if (length == 0 || length <= 2 && filename.charAt(compactFrom) == '.' && (length == 1 || filename.charAt(compactFrom + 1) == '.')) {
                    break;
                }
                if (next == NOT_FOUND) {
                    return filename;
                }
                compactFrom = next + 1;
            }
            if (compactFrom == size) {
                return keepSeparator || size == prefix ? filename : filename.substring(0, size - 1);
            }
        }

        final char[] array = new char[size + 1]; // Room for a final separator.
        filename.getChars(0, size, array, 0);
        if (firstOther != NOT_FOUND) {
            for (int i = firstOther; i < size; i++) {
                if (array[i] == otherSeparator) {
                    array[i] = separator;
                }
            }
        }

        // add extra separator on the end to simplify code below
        boolean lastIsDirectory = true;
        if (array[size - 1] != separator) {
            array[size++] = separator;
            lastIsDirectory = false;
        }

        // Compact complete segments in place. Each character is copied once; a backward
        // scan for a parent segment only visits characters being removed, so total work is linear.
        int write = compactFrom;
        for (int read = compactFrom; read < size;) {
            int end = read;
            while (end < size && array[end] != separator) {
                end++;
            }
            final int length = end - read;
            if (length == 1 && array[read] == '.') {
                if (end == size - 1) {
                    lastIsDirectory = true;
                }
            } else if (length == 2 && array[read] == '.' && array[read + 1] == '.') {
                if (write == prefix) {
                    return null;
                }
                if (end == size - 1) {
                    lastIsDirectory = true;
                }
                write -= 2; // Skip the preceding segment's terminating separator.
                while (write >= prefix && array[write] != separator) {
                    write--;
                }
                write++;
            } else if (length != 0) {
                if (read != write) {
                    System.arraycopy(array, read, array, write, length);
                }
                write += length;
                array[write++] = separator;
            }
            read = end + 1;
        }
        size = write;

        if (size <= 0) { // should never be less than 0
            return "";
        }
        if ((size <= prefix) || (lastIsDirectory && keepSeparator)) {
            return new String(array, 0, size); // keep trailing separator
        }
        return new String(array, 0, size - 1); // lose trailing separator
    }

    //-----------------------------------------------------------------------

    /**
     * Concatenates a filename to a base path using normal command line style rules.
     *
     * <p>The effect is equivalent to changing directory to the first argument,
     * followed by changing directory to the second argument.</p>
     *
     * <p>If {@code fullFilenameToAdd} is absolute, it will be normalized and returned.
     * Otherwise, the paths will be joined, normalized and returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Unix-style outputs shown; the result is normalized, so the actual
     * // output uses the system separator (e.g., "\\foo\\bar" on Windows).
     * FilenameUtil.concat("/foo/", "bar");        // returns "/foo/bar"
     * FilenameUtil.concat("/foo", "bar");         // returns "/foo/bar"
     * FilenameUtil.concat("/foo", "/bar");        // returns "/bar"
     * FilenameUtil.concat("/foo", "C:/bar");      // returns "C:/bar"
     * FilenameUtil.concat("/foo/a/", "../bar");   // returns "/foo/bar"
     * FilenameUtil.concat("/foo/", "../../bar");  // returns null
     * }</pre>
     *
     * @param basePath the base path to attach to, always treated as a path; {@code null} returns
     *        {@code null} unless {@code fullFilenameToAdd} already has an absolute/prefixed path
     * @param fullFilenameToAdd the filename (or path) to attach to the base, {@code null} returns {@code null}
     * @return the concatenated and normalized path, or {@code null} if the result is invalid
     * @throws IllegalArgumentException if the path selected for normalization contains a null byte; {@code basePath} is ignored
     *         when {@code fullFilenameToAdd} already has a prefix
     */
    @MayReturnNull
    public static String concat(final String basePath, final String fullFilenameToAdd) throws IllegalArgumentException {
        final int prefix = getPrefixLength(fullFilenameToAdd);
        if (prefix < 0) {
            return null;
        }
        if (prefix > 0) {
            return normalize(fullFilenameToAdd);
        }
        if (basePath == null) {
            return null;
        }
        final int len = basePath.length();
        if (len == 0) {
            return normalize(fullFilenameToAdd);
        }
        final char ch = basePath.charAt(len - 1);
        if (isSeparator(ch)) {
            return normalize(basePath + fullFilenameToAdd);
        } else {
            return normalize(basePath + '/' + fullFilenameToAdd);
        }
    }

    /**
     * Determines whether the parent directory contains the child element (a file or directory).
     *
     * <p><b>This is a purely lexical string test, not a filesystem test.</b> Nothing is normalized,
     * canonicalized or resolved here, and symbolic links are not followed, so the caller must pass
     * already-canonical paths (for example from {@link java.io.File#getCanonicalPath()}) - hence the
     * parameter names. Passing raw user input makes this unsafe as a containment/security check:
     * {@code directoryContains("/home/a", "/home/a/../b")} returns {@code true}.</p>
     *
     * <p>Comparison uses {@link IOCase#SYSTEM}, so it is case-sensitive on Unix and case-insensitive
     * on Windows. Only platform-valid separators delimit descendants: {@code /} on Unix,
     * and either {@code /} or {@code \} on Windows.</p>
     *
     * <p>Edge cases:</p>
     * <ul>
     * <li>A directory must not be null: if {@code null}, throws IllegalArgumentException</li>
     * <li>A directory does not contain itself: returns false</li>
     * <li>A {@code null} child file is not contained in any parent: returns false</li>
     * <li>An <b>empty</b> parent is treated as containing every non-empty child: returns true</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FilenameUtil.directoryContains("/Users/john", "/Users/john/documents");  // returns true
     * FilenameUtil.directoryContains("/Users/john", "/Users/jane/documents");  // returns false
     * FilenameUtil.directoryContains("/Users/john", "/Users/john");            // returns false
     * }</pre>
     *
     * @param canonicalParent the file to consider as the parent, must not be {@code null}
     * @param canonicalChild the file to consider as the child, {@code null} returns {@code false}
     * @return {@code true} if the child is under the parent directory, {@code false} otherwise
     * @throws IllegalArgumentException if {@code canonicalParent} is {@code null}.
     */
    public static boolean directoryContains(final String canonicalParent, final String canonicalChild) throws IllegalArgumentException {

        // Fail fast against NullPointerException
        if (canonicalParent == null) {
            throw new IllegalArgumentException("Directory must not be null");
        }

        if (canonicalChild == null || canonicalChild.length() <= canonicalParent.length() || !IOCase.SYSTEM.checkStartsWith(canonicalChild, canonicalParent)) {
            return false;
        }

        if (canonicalParent.isEmpty()) {
            return true;
        }

        final char lastParentChar = canonicalParent.charAt(canonicalParent.length() - 1);
        // Canonical Unix paths may contain literal backslashes, which must not create a boundary.
        if (lastParentChar == '/' || lastParentChar == File.separatorChar) {
            return true;
        }

        final char boundary = canonicalChild.charAt(canonicalParent.length());
        return boundary == '/' || boundary == File.separatorChar;
    }

    //-----------------------------------------------------------------------

    /**
     * Converts all separators to the Unix separator of forward slash.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FilenameUtil.separatorsToUnix("C:\\docs\\file.txt");  // returns "C:/docs/file.txt"
     * FilenameUtil.separatorsToUnix("/already/unix");       // returns "/already/unix"
     * }</pre>
     *
     * @param path the path to be changed, {@code null} returns {@code null}
     * @return the updated path with Unix separators, or the same reference if no changes were made
     */
    @MayReturnNull
    public static String separatorsToUnix(final String path) {
        return path == null ? null : path.replace(WINDOWS_SEPARATOR, UNIX_SEPARATOR);
    }

    /**
     * Converts all separators to the Windows separator of backslash.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FilenameUtil.separatorsToWindows("/docs/file.txt");        // returns "\\docs\\file.txt"
     * FilenameUtil.separatorsToWindows("C:\\already\\windows");  // returns "C:\\already\\windows"
     * }</pre>
     *
     * @param path the path to be changed, {@code null} returns {@code null}
     * @return the updated path with Windows separators, or the same reference if no changes were made
     */
    @MayReturnNull
    public static String separatorsToWindows(final String path) {
        return path == null ? null : path.replace(UNIX_SEPARATOR, WINDOWS_SEPARATOR);
    }

    /**
     * Converts all separators to the system separator.
     * Calls either {@link #separatorsToUnix(String)} or {@link #separatorsToWindows(String)}
     * based on the current operating system.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // On Windows:
     * FilenameUtil.separatorsToSystem("/docs/file.txt");   // returns "\\docs\\file.txt"
     *
     * // On Unix/Linux/Mac:
     * FilenameUtil.separatorsToSystem("C:\\docs\\file.txt");   // returns "C:/docs/file.txt"
     * }</pre>
     *
     * @param path the path to be changed, {@code null} returns {@code null}
     * @return the updated path with system separators, or the same reference if no changes were made
     */
    @MayReturnNull
    public static String separatorsToSystem(final String path) {
        return SYSTEM_SEPARATOR == WINDOWS_SEPARATOR ? separatorsToWindows(path) : separatorsToUnix(path);
    }

    //-----------------------------------------------------------------------

    /**
     * Returns the length of the filename prefix, such as {@code C:/} or {@code ~/}.
     *
     * <p>This method handles files in either Unix or Windows format.
     * The prefix length includes the first slash in the full filename if applicable.</p>
     *
     * <p>For a filename that consists solely of a home-directory reference and has no
     * separator (for example {@code "~"} or {@code "~user"}), the returned length is
     * deliberately one greater than the input length, because the prefix conceptually
     * ends with a separator that is not present in the input. Callers must therefore not
     * assume the result is a valid index into the filename.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Windows:
     * a\b\c.txt           → 0     (relative)
     * \a\b\c.txt          → 1     (current drive absolute)
     * C:a\b\c.txt         → 2     (drive relative)
     * C:\a\b\c.txt        → 3     (absolute)
     * \\server\a\b\c.txt  → 9     (UNC)
     * \\.\a\b\c.txt       → -1    (invalid: "." is not a UNC hostname)
     * \\..\a\b\c.txt      → -1    (invalid: ".." is not a UNC hostname)
     *
     * Unix:
     * a/b/c.txt           → 0     (relative)
     * /a/b/c.txt          → 1     (absolute)
     * ~/a/b/c.txt         → 2     (current user)
     * ~user/a/b/c.txt     → 6     (named user)
     * //../a/b/c.txt      → -1    (invalid: ".." is not a UNC hostname)
     * }</pre>
     *
     * @param filename the filename to find the prefix in, {@code null} returns -1
     * @return the length of the prefix, -1 if {@code null} or invalid. A filename is invalid if it begins with
     *         {@code ':'}, if its drive designator is not an ASCII letter ({@code 'A'}–{@code 'Z'} or {@code 'a'}–{@code 'z'},
     *         for example {@code "1:\a"}), or if a UNC host is empty, lacks its terminating separator,
     *         or is a dot segment ({@code "."} or {@code ".."}). For example, {@code "//../foo"} and
     *         {@code "\\.\foo"} return -1. Other hostname components are not otherwise validated.
     *         A leading separator followed by {@code ':'} (for example {@code "/:a"} or {@code "\:a"}) is not
     *         a drive designator at all: it is an ordinary absolute path of prefix length 1, and both
     *         separator spellings answer alike. This deliberately diverges from Apache Commons IO, which answers 1
     *         for {@code "/:a"} but -1 for {@code "\:a"}: normalization reads the prefix length from the raw text
     *         before it rewrites one separator into the other, so disagreeing verdicts let it turn an accepted
     *         path into a rejected one, and made {@link #equalsNormalized(String, String)} throw for that pair.
     */
    public static int getPrefixLength(final String filename) {
        if (filename == null) {
            return NOT_FOUND;
        }
        final int len = filename.length();
        if (len == 0) {
            return 0;
        }
        final char ch0 = filename.charAt(0);
        if (ch0 == ':') {
            return NOT_FOUND;
        }
        if (ch0 == '~') {
            final int end = firstSeparator(filename, 1);
            return end == NOT_FOUND ? len + 1 : end + 1;
        }
        if (len == 1) {
            return isSeparator(ch0) ? 1 : 0;
        }

        final char ch1 = filename.charAt(1);
        if (ch1 == ':') {
            // Check ASCII drive letters directly; Character.toUpperCase('\u017F') folds 'ſ' to 'S'.
            if ((ch0 >= 'a' && ch0 <= 'z') || (ch0 >= 'A' && ch0 <= 'Z')) {
                return len > 2 && isSeparator(filename.charAt(2)) ? 3 : 2;
            }
            // Prefixes are read before separator conversion. Treat both spellings identically.
            return isSeparator(ch0) ? 1 : NOT_FOUND;
        }
        if (isSeparator(ch0) && isSeparator(ch1)) {
            final int pos = firstSeparator(filename, 2);
            if (pos <= 2) {
                return NOT_FOUND;
            }

            // A UNC "hostname" of "." or ".." is a path-traversal vector, not a host
            // (CVE-2021-29425 in the upstream Commons IO copy): treat the filename as invalid
            // so normalize("//../foo") returns null per its documented contract.
            if ((pos == 3 && filename.charAt(2) == '.') || (pos == 4 && filename.startsWith("..", 2))) {
                return NOT_FOUND;
            }

            return pos + 1;
        }
        return isSeparator(ch0) ? 1 : 0;
    }

    private static int firstSeparator(final String filename, final int from) {
        for (int i = from; i < filename.length(); i++) {
            if (isSeparator(filename.charAt(i))) {
                return i;
            }
        }
        return NOT_FOUND;
    }

    /**
     * Returns the index of the last directory separator character.
     *
     * <p>This method handles files in either Unix or Windows format.
     * The position of the last forward or backslash is returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FilenameUtil.indexOfLastSeparator("a/b/c.txt");    // returns 3
     * FilenameUtil.indexOfLastSeparator("a\\b\\c.txt");  // returns 3
     * FilenameUtil.indexOfLastSeparator("file.txt");     // returns -1
     * }</pre>
     *
     * @param filename the filename to find the last path separator in, {@code null} returns -1
     * @return the index of the last separator character, or -1 if there is no such character or if {@code null}
     */
    public static int indexOfLastSeparator(final String filename) {
        if (filename == null) {
            return NOT_FOUND;
        }
        for (int i = filename.length() - 1; i >= 0; i--) {
            if (isSeparator(filename.charAt(i))) {
                return i;
            }
        }
        return NOT_FOUND;
    }

    /**
     * Returns the index of the last extension separator character (dot).
     *
     * <p>This method checks that there is no directory separator after the last dot.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FilenameUtil.indexOfExtension("file.txt");      // returns 4
     * FilenameUtil.indexOfExtension("a/b/file.txt");  // returns 8
     * FilenameUtil.indexOfExtension("a.txt/b");       // returns -1 (no extension)
     * FilenameUtil.indexOfExtension("a/b/c");         // returns -1
     * }</pre>
     *
     * @param filename the filename to find the last extension separator in, {@code null} returns -1
     * @return the index of the last extension separator character, or -1 if there is no such character or if {@code null}
     * @throws IllegalArgumentException if the supplied filename contains a {@code null} byte.
     */
    public static int indexOfExtension(final String filename) throws IllegalArgumentException {
        if (filename == null) {
            return NOT_FOUND;
        }

        failIfNullBytePresent(filename);

        for (int i = filename.length() - 1; i >= 0; i--) {
            final char ch = filename.charAt(i);
            if (ch == EXTENSION_SEPARATOR) {
                return i;
            }
            if (isSeparator(ch)) {
                break;
            }
        }
        return NOT_FOUND;
    }

    //-----------------------------------------------------------------------

    /**
     * Gets the prefix from a full filename, such as {@code C:/} or {@code ~/}.
     *
     * <p>This method includes the first slash in the full filename where applicable.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FilenameUtil.getPrefix("C:\\a\\b\\c.txt");  // returns "C:\\"
     * FilenameUtil.getPrefix("/a/b/c.txt");       // returns "/"
     * FilenameUtil.getPrefix("~/a/b/c.txt");      // returns "~/"
     * FilenameUtil.getPrefix("a/b/c.txt");        // returns ""
     * }</pre>
     *
     * @param filename the filename to query, {@code null} returns {@code null}
     * @return the prefix of the file, or {@code null} if the filename is {@code null} or invalid
     * @throws IllegalArgumentException if the returned prefix contains a {@code null} byte.
     */
    @MayReturnNull
    public static String getPrefix(final String filename) throws IllegalArgumentException {
        if (filename == null) {
            return null;
        }
        final int len = getPrefixLength(filename);
        if (len < 0) {
            return null;
        }
        if (len > filename.length()) {
            failIfNullBytePresent(filename);
            return filename + UNIX_SEPARATOR;
        }
        final String path = filename.substring(0, len);
        failIfNullBytePresent(path);
        return path;
    }

    /**
     * Gets the path from a full filename, which excludes the prefix.
     *
     * <p>This method returns the text before and including the last forward or backslash.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FilenameUtil.getPath("C:\\a\\b\\c.txt");  // returns "a\\b\\"
     * FilenameUtil.getPath("~/a/b/c.txt");      // returns "a/b/"
     * FilenameUtil.getPath("a.txt");            // returns ""
     * FilenameUtil.getPath("a/b/c");            // returns "a/b/"
     * }</pre>
     *
     * @param filename the filename to query, {@code null} returns {@code null}
     * @return the path of the file, an empty string if none exists, or {@code null} if the filename
     *         is {@code null} or invalid
     * @throws IllegalArgumentException if the resolved path contains a {@code null} byte.
     * @see #getFullPath(String)
     */
    @MayReturnNull
    public static String getPath(final String filename) throws IllegalArgumentException {
        return doGetPath(filename, 1);
    }

    /**
     * Gets the path from a full filename, excluding the prefix and final directory separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FilenameUtil.getPathNoEndSeparator("C:\\a\\b\\c.txt");  // returns "a\\b"
     * FilenameUtil.getPathNoEndSeparator("~/a/b/c.txt");      // returns "a/b"
     * FilenameUtil.getPathNoEndSeparator("a.txt");            // returns ""
     * FilenameUtil.getPathNoEndSeparator("a/b/c/");           // returns "a/b/c"
     * }</pre>
     *
     * @param filename the filename to query, {@code null} returns {@code null}
     * @return the path of the file without trailing separator, an empty string if none exists,
     *         or {@code null} if the filename is {@code null} or invalid
     * @throws IllegalArgumentException if the resolved path contains a {@code null} byte.
     * @see #getFullPathNoEndSeparator(String)
     */
    @MayReturnNull
    public static String getPathNoEndSeparator(final String filename) throws IllegalArgumentException {
        return doGetPath(filename, 0);
    }

    private static String doGetPath(final String filename, final int separatorAdd) {
        if (filename == null) {
            return null;
        }
        final int prefix = getPrefixLength(filename);
        if (prefix < 0) {
            return null;
        }
        final int index = indexOfLastSeparator(filename);
        final int endIndex = index + separatorAdd;
        if (prefix >= filename.length() || index < 0 || prefix >= endIndex) {
            return "";
        }
        final String path = filename.substring(prefix, endIndex);
        failIfNullBytePresent(path);
        return path;
    }

    /**
     * Gets the full path from a full filename, which is the prefix + path.
     *
     * <p>This method returns the text before and including the last forward or backslash.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FilenameUtil.getFullPath("C:\\a\\b\\c.txt");  // returns "C:\\a\\b\\"
     * FilenameUtil.getFullPath("~/a/b/c.txt");      // returns "~/a/b/"
     * FilenameUtil.getFullPath("a.txt");            // returns ""
     * FilenameUtil.getFullPath("C:");               // returns "C:"
     * }</pre>
     *
     * @param filename the filename to query, {@code null} returns {@code null}
     * @return the full path of the file, an empty string if none exists, or {@code null} if the
     *         filename is {@code null} or invalid
     * @throws IllegalArgumentException if the resolved full path contains a null byte
     */
    @MayReturnNull
    public static String getFullPath(final String filename) throws IllegalArgumentException {
        return doGetFullPath(filename, true);
    }

    /**
     * Gets the full path from a full filename, excluding the final directory separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FilenameUtil.getFullPathNoEndSeparator("C:\\a\\b\\c.txt");  // returns "C:\\a\\b"
     * FilenameUtil.getFullPathNoEndSeparator("~/a/b/c.txt");      // returns "~/a/b"
     * FilenameUtil.getFullPathNoEndSeparator("a.txt");            // returns ""
     * FilenameUtil.getFullPathNoEndSeparator("a/b/c/");           // returns "a/b/c"
     * FilenameUtil.getFullPathNoEndSeparator("C:\\");             // returns "C:\\"
     * }</pre>
     *
     * <p>When the filename has a name part and its last separator is the one that terminates the prefix, that
     * separator is removed like any other trailing separator, so the result is the prefix <i>without</i> its
     * root separator: {@code getFullPathNoEndSeparator("C:\\a")} is {@code "C:"} (drive-relative, not the drive
     * root {@code "C:\\"}), {@code getFullPathNoEndSeparator("~/a")} is {@code "~"}, and
     * {@code getFullPathNoEndSeparator("//host/a")} is {@code "//host"} - which is not itself a valid filename
     * per {@link #getPrefixLength(String)}. The sole exception among those is a single leading separator, where
     * {@code "/a"} yields {@code "/"}. A filename that is <i>nothing but</i> a prefix has no name part and is
     * returned unchanged, separator and all: {@code "C:\\"}, {@code "~/"} and {@code "//host/"} each answer
     * themselves, as the {@code "C:\\"} example above shows. Use {@link #getFullPath(String)} when the root
     * separator must be kept. This matches Apache Commons IO.</p>
     *
     * @param filename the filename to query, {@code null} returns {@code null}
     * @return the full path of the file without trailing separator, an empty string if none exists,
     *         or {@code null} if the filename is {@code null} or invalid
     * @throws IllegalArgumentException if the resolved full path contains a {@code null} byte.
     * @see #getFullPath(String)
     */
    @MayReturnNull
    public static String getFullPathNoEndSeparator(final String filename) throws IllegalArgumentException {
        return doGetFullPath(filename, false);
    }

    private static String doGetFullPath(final String filename, final boolean includeSeparator) {
        if (filename == null) {
            return null;
        }
        final int prefix = getPrefixLength(filename);
        if (prefix < 0) {
            return null;
        }
        if (prefix >= filename.length()) {
            if (includeSeparator) {
                return getPrefix(filename); // add end slash if necessary
            } else {
                failIfNullBytePresent(filename);
                return filename;
            }
        }
        final int index = indexOfLastSeparator(filename);
        if (index < 0) {
            final String path = filename.substring(0, prefix);
            failIfNullBytePresent(path);
            return path;
        }
        int end = index + (includeSeparator ? 1 : 0);
        if (end == 0) {
            end++;
        }
        final String path = filename.substring(0, end);
        failIfNullBytePresent(path);
        return path;
    }

    /**
     * Gets the name minus the path from a full filename.
     *
     * <p>This method returns the text after the last forward or backslash. It does <b>not</b> understand
     * prefixes: when the filename has a prefix that is not separator-terminated, that prefix is part of
     * the result ({@code getName("C:a")} is {@code "C:a"}, {@code getName("~user")} is {@code "~user"}).
     * Use {@link #getPrefix(String)} to strip it.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FilenameUtil.getName("a/b/c.txt");  // returns "c.txt"
     * FilenameUtil.getName("a.txt");      // returns "a.txt"
     * FilenameUtil.getName("a/b/c");      // returns "c"
     * FilenameUtil.getName("a/b/c/");     // returns ""
     * FilenameUtil.getName("C:a");        // returns "C:a" (the drive prefix is not removed)
     * }</pre>
     *
     * @param filename the filename to query, {@code null} returns {@code null}
     * @return the name of the file without the path, an empty string if the filename ends
     *         with a separator (no name part), or {@code null} if the filename is {@code null}
     * @throws IllegalArgumentException if the supplied filename contains a {@code null} byte.
     */
    @MayReturnNull
    public static String getName(final String filename) throws IllegalArgumentException {
        if (filename == null) {
            return null;
        }
        failIfNullBytePresent(filename);
        final int index = indexOfLastSeparator(filename);
        return filename.substring(index + 1);
    }

    /**
     * Checks the input for {@code null} bytes, a sign of unsanitized data being passed to file-level functions.
     *
     * <p>An embedded {@code null} byte has no legitimate use in a path and is a known vector
     * for poison-byte injection attacks, so its presence is rejected outright.</p>
     *
     * @param path the path to check, must not be {@code null}
     * @throws IllegalArgumentException if {@code path} contains a {@code null} byte.
     */
    private static void failIfNullBytePresent(final String path) throws IllegalArgumentException {
        // String.indexOf is a vectorized intrinsic; it scans much faster than a charAt loop.
        if (path.indexOf(0) >= 0) {
            throw new IllegalArgumentException("Null byte present in file/path name. There are no "
                    + "known legitimate use cases for such data, but several injection attacks may use it");
        }
    }

    /**
     * Gets the base name minus the full path and extension from a full filename.
     *
     * <p>This method returns the text after the last separator and before the last dot. Like
     * {@link #getName(String)} it does not understand prefixes, so {@code getBaseName("C:a.txt")} is
     * {@code "C:a"}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FilenameUtil.getBaseName("a/b/c.txt");  // returns "c"
     * FilenameUtil.getBaseName("a.txt");      // returns "a"
     * FilenameUtil.getBaseName("a/b/c");      // returns "c"
     * FilenameUtil.getBaseName("a/b/c/");     // returns ""
     * }</pre>
     *
     * @param filename the filename to query, {@code null} returns {@code null}
     * @return the name of the file without path or extension, an empty string if the filename
     *         ends with a separator (no name part), or {@code null} if the filename is {@code null}
     * @throws IllegalArgumentException if the supplied filename contains a {@code null} byte.
     * @see #getName(String)
     * @see #getExtension(String)
     * @see #removeExtension(String)
     */
    @MayReturnNull
    public static String getBaseName(final String filename) throws IllegalArgumentException {
        if (filename == null) {
            return null;
        }
        final int dot = indexOfExtension(filename);
        return filename.substring(indexOfLastSeparator(filename) + 1, dot == NOT_FOUND ? filename.length() : dot);
    }

    /**
     * Gets the extension of a filename.
     *
     * <p>This method returns the text after the last dot. There must be no directory separator after the dot.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FilenameUtil.getExtension("foo.txt");    // returns "txt"
     * FilenameUtil.getExtension("a/b/c.jpg");  // returns "jpg"
     * FilenameUtil.getExtension("a/b.txt/c");  // returns ""
     * FilenameUtil.getExtension("a/b/c");      // returns ""
     * }</pre>
     *
     * @param filename the filename to retrieve the extension of, {@code null} returns {@code null}
     * @return the extension of the file or an empty string if none exists,
     *         or {@code null} if the filename is {@code null}
     * @throws IllegalArgumentException if the supplied filename contains a {@code null} byte.
     * @see #getBaseName(String)
     * @see #removeExtension(String)
     */
    @MayReturnNull
    public static String getExtension(final String filename) throws IllegalArgumentException {
        if (filename == null) {
            return null;
        }
        final int index = indexOfExtension(filename);
        if (index == NOT_FOUND) {
            return "";
        } else {
            return filename.substring(index + 1);
        }
    }

    //-----------------------------------------------------------------------

    /**
     * Removes the file extension from a filename.
     *
     * <p>This method removes the extension (the suffix starting from the last dot '.')
     * from the given filename. If no extension is found, the original filename is returned
     * unchanged.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FilenameUtil.removeExtension("foo.txt");      // returns "foo"
     * FilenameUtil.removeExtension("a\\b\\c.jpg");  // returns "a\\b\\c"
     * FilenameUtil.removeExtension("a\\b\\c");      // returns "a\\b\\c"
     * FilenameUtil.removeExtension("a.b\\c");       // returns "a.b\\c"
     * FilenameUtil.removeExtension(null);           // returns null
     * }</pre>
     *
     * @param filename the filename to query, {@code null} returns {@code null}
     * @return the filename minus the extension, or {@code null} if the filename is {@code null}
     * @throws IllegalArgumentException if the supplied filename contains {@code null} bytes.
     * @see #getBaseName(String)
     * @see #getExtension(String)
     */
    @MayReturnNull
    public static String removeExtension(final String filename) throws IllegalArgumentException {
        if (filename == null) {
            return null;
        }

        final int index = indexOfExtension(filename);
        if (index == NOT_FOUND) {
            return filename;
        } else {
            return filename.substring(0, index);
        }
    }

    /**
     * Changes the extension of a filename to the specified new extension.
     *
     * <p>This method first removes any existing extension (via {@link #removeExtension(String)}) and
     * then appends the new extension. A leading dot ('.') in {@code extension} is accepted and not
     * duplicated, so both {@code "txt"} and {@code ".txt"} produce the same result. If {@code extension}
     * is {@code null} or empty, the extension is simply removed (no trailing dot is added).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FilenameUtil.changeExtension("foo.txt", "log");   // returns "foo.log"
     * FilenameUtil.changeExtension("foo.txt", ".log");  // returns "foo.log"
     * FilenameUtil.changeExtension("foo", "log");       // returns "foo.log"
     * FilenameUtil.changeExtension("foo.txt", "");      // returns "foo"
     * FilenameUtil.changeExtension("foo.txt", null);    // returns "foo"
     * FilenameUtil.changeExtension(null, "log");        // returns null
     * }</pre>
     *
     * @param filename the filename to modify, {@code null} returns {@code null}
     * @param extension the new extension (with or without a leading dot); {@code null} or empty removes the extension
     * @return the filename with the new extension, or {@code null} if the filename is {@code null}
     * @throws IllegalArgumentException if {@code filename} is non-null and the supplied filename or new extension
     *         contains {@code null} bytes.
     * @see #removeExtension(String)
     * @see #getExtension(String)
     */
    @MayReturnNull
    public static String changeExtension(final String filename, final String extension) throws IllegalArgumentException {
        if (filename == null) {
            return null;
        }

        final String withoutExtension = removeExtension(filename);

        if (Strings.isEmpty(extension)) {
            return withoutExtension;
        }

        failIfNullBytePresent(extension);

        if (extension.charAt(0) == EXTENSION_SEPARATOR) {
            return withoutExtension + extension;
        }

        return withoutExtension + EXTENSION_SEPARATOR_STR + extension;
    }

    //-----------------------------------------------------------------------

    /**
     * Checks whether two filenames are equal exactly.
     *
     * <p>No processing is performed on the filenames other than comparison.
     * This is a null-safe case-sensitive equals.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FilenameUtil.equals("file.txt", "file.txt");  // returns true
     * FilenameUtil.equals("file.txt", "FILE.TXT");  // returns false
     * FilenameUtil.equals(null, null);              // returns true
     * }</pre>
     *
     * @param filename1 the first filename to query, {@code null} is allowed
     * @param filename2 the second filename to query, {@code null} is allowed
     * @return {@code true} if the filenames are equal; two {@code null} values are considered equal
     * @see IOCase#SENSITIVE
     */
    public static boolean equals(final String filename1, final String filename2) {
        return equals(filename1, filename2, false, IOCase.SENSITIVE);
    }

    /**
     * Checks whether two filenames are equal using the case rules of the system.
     *
     * <p>The check is case-sensitive on Unix and case-insensitive on Windows.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // On Windows:
     * FilenameUtil.equalsOnSystem("file.txt", "FILE.TXT");   // returns true
     *
     * // On Unix/Linux:
     * FilenameUtil.equalsOnSystem("file.txt", "FILE.TXT");   // returns false
     * }</pre>
     *
     * @param filename1 the first filename to query, {@code null} is allowed
     * @param filename2 the second filename to query, {@code null} is allowed
     * @return {@code true} if the filenames are equal; two {@code null} values are considered equal
     * @see IOCase#SYSTEM
     */
    public static boolean equalsOnSystem(final String filename1, final String filename2) {
        return equals(filename1, filename2, false, IOCase.SYSTEM);
    }

    //-----------------------------------------------------------------------

    /**
     * Checks whether two filenames are equal after both have been normalized.
     *
     * <p>Both filenames are first passed to {@link #normalize(String)}.
     * The check is then performed in a case-sensitive manner.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FilenameUtil.equalsNormalized("/foo/bar", "/foo/./bar");       // returns true
     * FilenameUtil.equalsNormalized("/foo/bar", "/foo/../foo/bar");  // returns true
     * }</pre>
     *
     * @param filename1 the first filename to query, {@code null} is allowed
     * @param filename2 the second filename to query, {@code null} is allowed
     * @return {@code true} if the filenames are equal after normalization; two {@code null} values are considered equal
     * @throws IllegalArgumentException if both filenames are non-null and either contains a null byte or cannot be normalized to a valid path
     * @see IOCase#SENSITIVE
     */
    public static boolean equalsNormalized(final String filename1, final String filename2) throws IllegalArgumentException {
        return equals(filename1, filename2, true, IOCase.SENSITIVE);
    }

    /**
     * Checks whether two filenames are equal after normalization and using system case rules.
     *
     * <p>Both filenames are first normalized, then compared using system case sensitivity.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // On Windows:
     * FilenameUtil.equalsNormalizedOnSystem("/foo/bar", "/FOO/./BAR");   // returns true
     *
     * // On Unix:
     * FilenameUtil.equalsNormalizedOnSystem("/foo/bar", "/FOO/./BAR");   // returns false
     * }</pre>
     *
     * @param filename1 the first filename to query, {@code null} is allowed
     * @param filename2 the second filename to query, {@code null} is allowed
     * @return {@code true} if the filenames are equal after normalization; two {@code null} values are considered equal
     * @throws IllegalArgumentException if both filenames are non-null and either contains a null byte or cannot be normalized to a valid path
     * @see IOCase#SYSTEM
     */
    public static boolean equalsNormalizedOnSystem(final String filename1, final String filename2) throws IllegalArgumentException {
        return equals(filename1, filename2, true, IOCase.SYSTEM);
    }

    /**
     * Checks whether two filenames are equal with full control over processing and case sensitivity.
     *
     * <p>This method provides comprehensive control over filename comparison by allowing
     * normalization and custom case sensitivity rules. When normalization is enabled,
     * both filenames are normalized before comparison using {@link #normalize(String)}.</p>
     *
     * <p>The comparison can be case-sensitive or case-insensitive based on the provided
     * {@code IOCase} parameter. If {@code null} is provided, defaults to case-sensitive.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FilenameUtil.equals("/foo/bar", "/foo/./bar", true, IOCase.SENSITIVE);   // returns true
     * FilenameUtil.equals("file.txt", "FILE.TXT", false, IOCase.INSENSITIVE);  // returns true
     * }</pre>
     *
     * @param filename1 the first filename to query, {@code null} is allowed
     * @param filename2 the second filename to query, {@code null} is allowed
     * @param normalized whether to normalize the filenames before comparison
     * @param caseSensitivity what case sensitivity rule to use, {@code null} means case-sensitive
     * @return {@code true} if the filenames are equal; two {@code null} values are considered equal
     * @throws IllegalArgumentException if both filenames are non-null, {@code normalized} is {@code true}, and either filename
     *         contains a null byte or cannot be normalized to a valid path
     */
    public static boolean equals(String filename1, String filename2, final boolean normalized, IOCase caseSensitivity) throws IllegalArgumentException {
        if (filename1 == null || filename2 == null) {
            return filename1 == null && filename2 == null;
        }
        if (normalized) {
            filename1 = normalize(filename1);
            filename2 = normalize(filename2);
            if (filename1 == null || filename2 == null) {
                throw new IllegalArgumentException("Error normalizing one or both of the file names");
            }
        }
        if (caseSensitivity == null) {
            caseSensitivity = IOCase.SENSITIVE;
        }
        return caseSensitivity.checkEquals(filename1, filename2);
    }

    //-----------------------------------------------------------------------

    /**
     * Checks whether the extension of the filename is that specified.
     *
     * <p>This method obtains the extension as the text after the last dot.
     * The extension check is case-sensitive on all platforms. A trailing dot counts as
     * an extension separator, so {@code "name."} does not match a null or empty extension.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FilenameUtil.isExtension("file.txt", "txt");          // returns true
     * FilenameUtil.isExtension("file.txt", "TXT");          // returns false
     * FilenameUtil.isExtension("file", "");                 // returns true
     * FilenameUtil.isExtension("file.txt", (String) null);  // returns false
     * }</pre>
     *
     * @param filename the filename to query, {@code null} returns {@code false}
     * @param extension the extension to check for, {@code null} or empty checks for no extension
     * @return {@code true} if the filename has the specified extension
     * @throws IllegalArgumentException if the supplied filename contains {@code null} bytes.
     */
    public static boolean isExtension(final String filename, final String extension) throws IllegalArgumentException {
        if (filename == null) {
            return false;
        }

        return matchesExtension(filename, indexOfExtension(filename), extension);
    }

    private static boolean matchesExtension(final String filename, final int extIdx, final String extension) {
        // A trailing dot counts as an extension separator. Only a missing separator matches null or empty.
        if (extension == null || extension.isEmpty()) {
            return extIdx == NOT_FOUND;
        }
        return extIdx != NOT_FOUND && filename.length() - extIdx - 1 == extension.length() && filename.endsWith(extension);
    }

    /**
     * Checks whether the extension of the filename is one of those specified.
     *
     * <p>The extension check is case-sensitive on all platforms.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] exts = {"txt", "xml", "json"};
     * FilenameUtil.isExtension("file.txt", exts);  // returns true
     * FilenameUtil.isExtension("file.doc", exts);  // returns false
     * }</pre>
     *
     * @param filename the filename to query, {@code null} returns {@code false}
     * @param extensions the extensions to check for, {@code null} or empty array checks for no extension
     * @return {@code true} if the filename has one of the specified extensions
     * @throws IllegalArgumentException if the supplied filename contains {@code null} bytes.
     */
    public static boolean isExtension(final String filename, final String[] extensions) throws IllegalArgumentException {
        if (filename == null) {
            return false;
        }

        final int extIdx = indexOfExtension(filename);
        if (extensions == null || extensions.length == 0) {
            return extIdx == NOT_FOUND;
        }
        for (final String extension : extensions) {
            if (matchesExtension(filename, extIdx, extension)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Checks whether the extension of the filename is one of those specified.
     *
     * <p>The extension check is case-sensitive on all platforms.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Collection<String> exts = Arrays.asList("txt", "xml", "json");
     * FilenameUtil.isExtension("file.txt", exts);  // returns true
     * FilenameUtil.isExtension("file.doc", exts);  // returns false
     * }</pre>
     *
     * @param filename the filename to query, {@code null} returns {@code false}
     * @param extensions the extensions to check for, {@code null} or empty collection checks for no extension
     * @return {@code true} if the filename has one of the specified extensions
     * @throws IllegalArgumentException if the supplied filename contains {@code null} bytes.
     */
    public static boolean isExtension(final String filename, final Collection<String> extensions) throws IllegalArgumentException {
        if (filename == null) {
            return false;
        }

        final int extIdx = indexOfExtension(filename);
        if (extensions == null || extensions.isEmpty()) {
            return extIdx == NOT_FOUND;
        }
        // Multiplicity cannot affect a match. Compact collections can represent billions of copies.
        for (final String extension : CommonUtil.setElements(extensions)) {
            if (matchesExtension(filename, extIdx, extension)) {
                return true;
            }
        }
        return false;
    }

    //-----------------------------------------------------------------------

    /**
     * Checks a filename to see if it matches the specified wildcard matcher.
     *
     * <p>The wildcard matcher uses '?' and '*' to represent single or multiple wildcard characters.
     * The check is case-sensitive always.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FilenameUtil.wildcardMatch("c.txt", "*.txt");      // returns true
     * FilenameUtil.wildcardMatch("c.txt", "*.jpg");      // returns false
     * FilenameUtil.wildcardMatch("a/b/c.txt", "a/b/*");  // returns true
     * FilenameUtil.wildcardMatch("c.txt", "*.???");      // returns true
     * FilenameUtil.wildcardMatch("c.txt", "*.????");     // returns false
     * }</pre>
     *
     * @param filename the filename to match on, {@code null} returns {@code true} only if wildcardMatcher is also {@code null}
     * @param wildcardMatcher the wildcard string to match against, {@code null} returns {@code true} only if filename is also {@code null}
     * @return {@code true} if the filename matches the wildcard string; two {@code null} values are considered a match
     * @see IOCase#SENSITIVE
     */
    public static boolean wildcardMatch(final String filename, final String wildcardMatcher) {
        return wildcardMatch(filename, wildcardMatcher, IOCase.SENSITIVE);
    }

    /**
     * Checks a filename against a wildcard matcher using system case rules.
     *
     * <p>The check is case-sensitive on Unix and case-insensitive on Windows.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // On Windows:
     * FilenameUtil.wildcardMatchOnSystem("file.TXT", "*.txt");   // returns true
     *
     * // On Unix:
     * FilenameUtil.wildcardMatchOnSystem("file.TXT", "*.txt");   // returns false
     * }</pre>
     *
     * @param filename the filename to match on, {@code null} returns {@code true} only if wildcardMatcher is also {@code null}
     * @param wildcardMatcher the wildcard string to match against, {@code null} returns {@code true} only if filename is also {@code null}
     * @return {@code true} if the filename matches the wildcard string; two {@code null} values are considered a match
     * @see IOCase#SYSTEM
     */
    public static boolean wildcardMatchOnSystem(final String filename, final String wildcardMatcher) {
        return wildcardMatch(filename, wildcardMatcher, IOCase.SYSTEM);
    }

    /**
     * Checks a filename against a wildcard matcher with full control over case-sensitivity.
     *
     * <p>The wildcard matcher uses the characters '?' and '*' to represent a
     * single or multiple (zero or more) wildcard characters. This method provides
     * complete control over case sensitivity rules during matching.</p>
     *
     * <p>Wildcard semantics:</p>
     * <ul>
     * <li>'?' matches exactly one UTF-16 {@code char} (one code unit)</li>
     * <li>'*' matches zero or more characters</li>
     * <li>All other characters match themselves</li>
     * </ul>
     *
     * <p>The suffix after the last {@code *} is matched once at the end of the filename.
     * Each literal character or {@code ?} in that suffix occupies one UTF-16 code unit.
     * Matching uses constant extra space.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FilenameUtil.wildcardMatch("file.txt", "*.txt", IOCase.SENSITIVE);    // returns true
     * FilenameUtil.wildcardMatch("FILE.TXT", "*.txt", IOCase.INSENSITIVE);  // returns true
     * FilenameUtil.wildcardMatch("FILE.TXT", "*.txt", IOCase.SENSITIVE);    // returns false
     * }</pre>
     *
     * @param filename the filename to match on, {@code null} returns {@code true} only if wildcardMatcher is also {@code null}
     * @param wildcardMatcher the wildcard string to match against, {@code null} returns {@code true} only if filename is also {@code null}
     * @param caseSensitivity what case sensitivity rule to use, {@code null} means case-sensitive
     * @return {@code true} if the filename matches the wildcard string; two {@code null} values are considered a match
     * @see IOCase
     */
    public static boolean wildcardMatch(final String filename, final String wildcardMatcher, IOCase caseSensitivity) {
        if (filename == null && wildcardMatcher == null) {
            return true;
        }
        if (filename == null || wildcardMatcher == null) {
            return false;
        }
        if (caseSensitivity == null) {
            caseSensitivity = IOCase.SENSITIVE;
        }
        final int lastStar = wildcardMatcher.lastIndexOf('*');
        if (lastStar == NOT_FOUND) {
            if (filename.length() != wildcardMatcher.length()) {
                return false;
            }
            if (wildcardMatcher.indexOf('?') == NOT_FOUND) {
                return caseSensitivity.checkEquals(filename, wildcardMatcher);
            }
        }

        // Match directly on pattern indices without tokenizing into a String[] on every call.
        final boolean ignoreCase = !caseSensitivity.isCaseSensitive();
        final int textLen = filename.length();
        final int patLen = wildcardMatcher.length();

        int textIdx = 0;
        int patIdx = 0;
        int starPatIdx = NOT_FOUND;
        int starTextIdx = 0;
        int cachedLitPatIdx = NOT_FOUND;
        int cachedLitEnd = 0;

        while (textIdx < textLen) {
            if (patIdx < patLen) {
                final char pch = wildcardMatcher.charAt(patIdx);

                if (pch == '*') {
                    while (patIdx < patLen && wildcardMatcher.charAt(patIdx) == '*') {
                        patIdx++;
                    }
                    if (patIdx == patLen) {
                        return true;
                    }
                    if (patIdx > lastStar) {
                        // All remaining tokens have fixed width. Anchor them at the end instead of
                        // retrying a long, nearly matching suffix at every possible text position.
                        final int suffixStart = textLen - (patLen - patIdx);
                        if (suffixStart < textIdx) {
                            return false;
                        }
                        textIdx = suffixStart;
                        starPatIdx = NOT_FOUND;
                    } else {
                        starPatIdx = patIdx;
                        starTextIdx = textIdx;
                    }
                    continue;
                }

                if (pch == '?') {
                    textIdx++;
                    patIdx++;
                    continue;
                }

                // Keep matching whole literal segments with regionMatches (do not compare one char at a time): it
                // case-folds supplementary letters (surrogate pairs, e.g. U+10400 / U+10428), which per-char
                // toUpperCase/toLowerCase cannot. The fit check below ends the match at once when the literal is longer
                // than the rest of the text. A mismatched literal between two '*' wildcards can still be
                // retried at each possible position (O(text length * literal length) in the worst case).
                // Cache the literal segment end for patIdx so backtracking retries after '*' do not
                // rescan the entire literal segment on every mismatched text position (which would be O(n^2)).
                final int litEnd;
                if (patIdx == cachedLitPatIdx) {
                    litEnd = cachedLitEnd;
                } else {
                    int end = patIdx + 1;
                    while (end < patLen) {
                        final char c = wildcardMatcher.charAt(end);
                        if (c == '?' || c == '*') {
                            break;
                        }
                        end++;
                    }
                    cachedLitPatIdx = patIdx;
                    cachedLitEnd = end;
                    litEnd = end;
                }
                final int litLen = litEnd - patIdx;
                if (litLen > textLen - textIdx) {
                    // Only fixed-length literals and '?' appear since starPatIdx, so advancing starTextIdx cannot fit litLen.
                    return false;
                }
                if (filename.regionMatches(ignoreCase, textIdx, wildcardMatcher, patIdx, litLen)) {
                    textIdx += litLen;
                    patIdx = litEnd;
                    continue;
                }
            }

            if (starPatIdx == NOT_FOUND) {
                return false;
            }

            patIdx = starPatIdx;
            textIdx = ++starTextIdx;
        }

        while (patIdx < patLen && wildcardMatcher.charAt(patIdx) == '*') {
            patIdx++;
        }

        return patIdx == patLen;
    }

    /**
     * Splits a wildcard pattern string into a sequence of tokens.
     *
     * <p>This method tokenizes wildcard patterns by splitting on the special
     * characters '?' and '*'.</p>
     *
     * <p>Tokenization rules:</p>
     * <ul>
     * <li>Text between wildcards becomes a literal token</li>
     * <li>Each '?' becomes a separate "?" token</li>
     * <li>Each '*' becomes a separate "*" token</li>
     * <li>Multiple consecutive '*' characters are collapsed into a single "*" token</li>
     * <li>If no wildcards exist, returns the original text as a single-element array</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * splitOnTokens("*.txt");      // returns ["*", ".txt"]
     * splitOnTokens("file?.txt");  // returns ["file", "?", ".txt"]
     * splitOnTokens("a**b");       // returns ["a", "*", "b"]
     * splitOnTokens("plain");      // returns ["plain"]
     * }</pre>
     *
     * @param text the wildcard pattern text to split, must not be {@code null}
     * @return the array of tokens representing the pattern, never {@code null}
     */
    static String[] splitOnTokens(final String text) {
        if (text.indexOf('?') == NOT_FOUND && text.indexOf('*') == NOT_FOUND) {
            return new String[] { text };
        }

        final int len = text.length();
        final List<String> list = new ArrayList<>();
        int tokenStart = 0;
        char prevChar = 0;
        for (int i = 0; i < len; i++) {
            final char ch = text.charAt(i);
            if (ch == '?' || ch == '*') {
                if (tokenStart < i) {
                    list.add(text.substring(tokenStart, i));
                }
                if (ch == '?') {
                    list.add("?");
                } else if (prevChar != '*') {
                    list.add("*");
                }
                tokenStart = i + 1;
            }
            prevChar = ch;
        }
        if (tokenStart < len) {
            list.add(text.substring(tokenStart, len));
        }

        return list.toArray(N.EMPTY_STRING_ARRAY);
    }
}
