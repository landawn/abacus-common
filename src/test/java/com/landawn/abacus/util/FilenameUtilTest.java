package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;

import org.apache.commons.io.FilenameUtils;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class FilenameUtilTest extends TestBase {

    @Test
    public void normalizationReusesCleanPathsAndCanRemoveAnEarlierSegment() {
        for (final String path : new String[] { "/", "C:/", "C:archive.bin", "//host/share/dir", "~user/.settings", ".git/file.txt" }) {
            assertSame(path, FilenameUtil.normalize(path, true));
            assertSame(path, FilenameUtil.normalizeNoEndSeparator(path, true));
            final String windows = path.replace('/', '\\');
            assertSame(windows, FilenameUtil.normalize(windows, false));
            assertSame(windows, FilenameUtil.normalizeNoEndSeparator(windows, false));
        }

        assertEquals("C:archive.bin", FilenameUtil.normalize("C:dir/../archive.bin", true));
        assertEquals("//host/share/x", FilenameUtil.normalize("//host/share/dir//../x", true));
        assertEquals("~user/", FilenameUtil.normalizeNoEndSeparator("~user", true));
        assertEquals("a/.settings", FilenameUtil.normalizeNoEndSeparator("a/.settings/", true));
        assertEquals("a/.settings/", FilenameUtil.normalize("a/.settings/.", true));
        assertNull(FilenameUtil.normalize("C:dir/../..", true));
    }

    @Test
    public void extensionChecksHandleCompactCopiesAndDottedDirectories() {
        assertEquals("file", FilenameUtil.getBaseName("root.v2/dir\\file"));
        assertEquals("file.old", FilenameUtil.getBaseName("root.v2/dir\\file.old."));
        assertEquals("", FilenameUtil.getBaseName("root.v2/.env"));
        assertFalse(FilenameUtil.isExtension("file.csv", Collections.nCopies(1_000_000, "txt")));
        assertTrue(FilenameUtil.isExtension("file.csv", Collections.nCopies(1_000_000, "csv")));
    }

    @Test
    public void testEmptyStringHandling() {
        String empty = "";
        assertEquals("", FilenameUtil.normalize(empty));
        assertEquals("", FilenameUtil.normalizeNoEndSeparator(empty));
        assertEquals(0, FilenameUtil.getPrefixLength(empty));
        assertEquals(-1, FilenameUtil.indexOfLastSeparator(empty));
        assertEquals(-1, FilenameUtil.indexOfExtension(empty));
        assertEquals("", FilenameUtil.getPrefix(empty));
        assertEquals("", FilenameUtil.getPath(empty));
        assertEquals("", FilenameUtil.getPathNoEndSeparator(empty));
        assertEquals("", FilenameUtil.getFullPath(empty));
        assertEquals("", FilenameUtil.getFullPathNoEndSeparator(empty));
        assertEquals("", FilenameUtil.getName(empty));
        assertEquals("", FilenameUtil.getBaseName(empty));
        assertEquals("", FilenameUtil.getExtension(empty));
        assertEquals("", FilenameUtil.removeExtension(empty));
        assertEquals(".txt", FilenameUtil.changeExtension(empty, "txt"));
        assertEquals("", FilenameUtil.separatorsToUnix(empty));
        assertEquals("", FilenameUtil.separatorsToWindows(empty));
        assertEquals("", FilenameUtil.separatorsToSystem(empty));
    }

    @Test
    public void testNullByteRejected() {
        String poisonedFilename = "report" + '\0' + ".txt";
        String poisonedPath = "safe" + File.separator + "bad" + '\0' + File.separator + "report.txt";

        assertThrows(IllegalArgumentException.class, () -> FilenameUtil.normalize("foo" + '\0' + "bar"));
        assertThrows(IllegalArgumentException.class, () -> FilenameUtil.getName(poisonedFilename));
        assertThrows(IllegalArgumentException.class, () -> FilenameUtil.getBaseName(poisonedFilename));
        assertThrows(IllegalArgumentException.class, () -> FilenameUtil.removeExtension(poisonedFilename));
        assertThrows(IllegalArgumentException.class, () -> FilenameUtil.indexOfExtension(poisonedFilename));
        assertThrows(IllegalArgumentException.class, () -> FilenameUtil.getExtension(poisonedFilename));
        assertThrows(IllegalArgumentException.class, () -> FilenameUtil.isExtension(poisonedFilename, "txt"));
        assertThrows(IllegalArgumentException.class, () -> FilenameUtil.isExtension(poisonedFilename, new String[] { "txt" }));
        assertThrows(IllegalArgumentException.class, () -> FilenameUtil.isExtension(poisonedFilename, Arrays.asList("txt")));
        assertThrows(IllegalArgumentException.class, () -> FilenameUtil.changeExtension("report.txt", "log" + '\0'));
        assertThrows(IllegalArgumentException.class, () -> FilenameUtil.getFullPath(poisonedPath));
        assertThrows(IllegalArgumentException.class, () -> FilenameUtil.getFullPathNoEndSeparator(poisonedPath));
    }

    @Test
    public void testDirectoryContains() {
        assertTrue(FilenameUtil.directoryContains("/Users/john", "/Users/john/documents"));
        assertTrue(FilenameUtil.directoryContains("/a/b", "/a/b/c/d/e"));
        assertEquals(java.io.File.separatorChar == '\\', FilenameUtil.directoryContains("C:\\Users", "C:\\Users\\john"));
        assertFalse(FilenameUtil.directoryContains("/Users/john", "/Users/jane"));
        assertFalse(FilenameUtil.directoryContains("/a/b/c", "/a/b"));
        assertFalse(FilenameUtil.directoryContains("/Users/john", "/Users/john"));
        assertFalse(FilenameUtil.directoryContains("/Users/john", null));
        assertThrows(IllegalArgumentException.class, () -> FilenameUtil.directoryContains(null, "/Users/john"));

        if (IOUtil.IS_OS_WINDOWS) {
            assertTrue(FilenameUtil.directoryContains("C:\\Users\\JOHN", "C:\\Users\\john\\docs"));
        } else {
            assertFalse(FilenameUtil.directoryContains("/Users/JOHN", "/Users/john/docs"));
        }
    }

    @Test
    public void testChangeExtension() {
        assertEquals("file.log", FilenameUtil.changeExtension("file.txt", "log"));
        assertEquals("file.log", FilenameUtil.changeExtension("file.txt", ".log"));
        assertEquals("a/b/c.md", FilenameUtil.changeExtension("a/b/c.txt", "md"));
        assertEquals("file", FilenameUtil.changeExtension("file.txt", ""));
        assertEquals("file.txt", FilenameUtil.changeExtension("file", "txt"));
        assertEquals("archive.tar.gz", FilenameUtil.changeExtension("archive.tar.bz2", "gz"));
        assertNull(FilenameUtil.changeExtension(null, "txt"));
    }

    @Test
    public void testGetName_EdgeCase() {
        assertEquals("", FilenameUtil.getName("a/b/c/"));
        assertEquals("", FilenameUtil.getName("a/b/c\\"));
        assertEquals("file.txt", FilenameUtil.getName("C:\\foo\\bar\\file.txt"));
        assertEquals("file.txt", FilenameUtil.getName("C:/foo/bar/file.txt"));
        assertEquals(".gitignore", FilenameUtil.getName(".gitignore"));
        assertEquals("", FilenameUtil.getBaseName(".gitignore"));
        assertEquals("gitignore", FilenameUtil.getExtension(".gitignore"));
        assertEquals("gz", FilenameUtil.getExtension("archive.tar.gz"));
        assertEquals("archive.tar", FilenameUtil.getBaseName("archive.tar.gz"));
        assertEquals("", FilenameUtil.getExtension("README"));
        assertEquals("", FilenameUtil.getExtension("a.b/c"));
        assertEquals("", FilenameUtil.getExtension("a.b\\c"));
    }

    @Test
    public void testConcat_EdgeCase() {
        assertEquals(FilenameUtil.separatorsToSystem("/bar"), FilenameUtil.concat("/foo", "/bar"));
        assertEquals(FilenameUtil.separatorsToSystem("/foo/bar"), FilenameUtil.concat("/foo", "bar"));
        assertEquals(FilenameUtil.separatorsToSystem("/foo/bar"), FilenameUtil.concat("/foo/", "bar"));
        assertNull(FilenameUtil.concat("/foo/", "../../bar"));
        assertNull(FilenameUtil.concat(null, null));
    }

    @Test
    public void testNormalize_EdgeCase() {
        assertNull(FilenameUtil.normalize("/../"));
        assertNull(FilenameUtil.normalize("../foo"));
        assertEquals(FilenameUtil.separatorsToSystem("/"), FilenameUtil.normalize("/foo/bar/../.."));
        assertEquals("C:/foo/bar/baz", FilenameUtil.normalize("C:\\foo\\bar\\baz", true));
        assertEquals("\\foo\\bar", FilenameUtil.normalize("/foo/./bar", false));
        assertEquals("C:/foo/bar", FilenameUtil.normalizeNoEndSeparator("C:\\foo\\bar\\", true));
        assertEquals("\\foo\\bar", FilenameUtil.normalizeNoEndSeparator("/foo/bar/", false));
    }

    @Test
    public void testSeparatorsToUnix() {
        assertEquals("C:/Program Files/Java", FilenameUtil.separatorsToUnix("C:\\Program Files\\Java"));
        String unix = "/foo/bar/baz";
        assertSame(unix, FilenameUtil.separatorsToUnix(unix));
        assertNull(FilenameUtil.separatorsToUnix(null));
        assertEquals("C:\\foo\\bar", FilenameUtil.separatorsToWindows("C:/foo/bar"));
        assertNull(FilenameUtil.separatorsToWindows(null));
        assertNull(FilenameUtil.separatorsToSystem(null));
    }

    @Test
    public void testGetPrefixLength_TildeWithoutSeparator() {
        assertEquals("~user".length() + 1, FilenameUtil.getPrefixLength("~user"));
        assertEquals("~username".length() + 1, FilenameUtil.getPrefixLength("~username"));
        assertEquals(-1, FilenameUtil.getPrefixLength("//"));
        assertEquals(-1, FilenameUtil.getPrefixLength("//server"));
        assertEquals(9, FilenameUtil.getPrefixLength("//server/share"));
    }

    @Test
    public void testWildcardMatch() {
        assertTrue(FilenameUtil.wildcardMatch("file.txt", "file.txt"));
        assertTrue(FilenameUtil.wildcardMatch("file.txt", "*.txt"));
        assertTrue(FilenameUtil.wildcardMatch("file.txt", "file.*"));
        assertTrue(FilenameUtil.wildcardMatch("file.txt", "*"));
        assertTrue(FilenameUtil.wildcardMatch("cat", "c?t"));
        assertFalse(FilenameUtil.wildcardMatch("cat", "c??t"));
        assertTrue(FilenameUtil.wildcardMatch("file123.txt", "file*.tx?"));
        assertTrue(FilenameUtil.wildcardMatch("a/b/c.txt", "a/b/*"));
        assertTrue(FilenameUtil.wildcardMatch("a/b/c.txt", "a/*/c.txt"));
        assertTrue(FilenameUtil.wildcardMatch("file.txt.bak", "file*"));
        assertTrue(FilenameUtil.wildcardMatch("abcccd", "*ccd"));
        assertTrue(FilenameUtil.wildcardMatch("mississipissippi", "*issip*"));
        assertTrue(FilenameUtil.wildcardMatch("abcabczzzde", "*abc*de"));
        assertTrue(FilenameUtil.wildcardMatch("aaabbbaaabbb", "*aaa*bbb"));
        assertTrue(FilenameUtil.wildcardMatch("aaaaab", "a*ab"));
        assertFalse(FilenameUtil.wildcardMatch("aaaaac", "a*ab"));
        assertTrue(FilenameUtil.wildcardMatch("abcdefghi", "a*c*f*i"));
        assertTrue(FilenameUtil.wildcardMatch("file.txt", "****.txt"));
        assertTrue(FilenameUtil.wildcardMatch(null, null));
        assertFalse(FilenameUtil.wildcardMatch("file.txt", null));
        assertFalse(FilenameUtil.wildcardMatch(null, "*.txt"));
        assertTrue(FilenameUtil.wildcardMatch("", ""));
        assertTrue(FilenameUtil.wildcardMatch("", "*"));
        assertFalse(FilenameUtil.wildcardMatch("", "?"));
        assertFalse(FilenameUtil.wildcardMatch("file", ""));
    }

    @Test
    public void testWildcardMatch_CaseSensitivity() {
        assertTrue(FilenameUtil.wildcardMatch("file.txt", "*.txt", IOCase.SENSITIVE));
        assertFalse(FilenameUtil.wildcardMatch("FILE.TXT", "*.txt", IOCase.SENSITIVE));
        assertTrue(FilenameUtil.wildcardMatch("FILE.TXT", "*.txt", IOCase.INSENSITIVE));
        assertTrue(FilenameUtil.wildcardMatch("file.txt", "*.txt", null));
        assertFalse(FilenameUtil.wildcardMatch("FILE.TXT", "*.txt", null));
        assertTrue(FilenameUtil.wildcardMatch(null, null, IOCase.SENSITIVE));
        assertFalse(FilenameUtil.wildcardMatch("file", null, IOCase.SENSITIVE));

        if (IOUtil.IS_OS_WINDOWS) {
            assertTrue(FilenameUtil.wildcardMatchOnSystem("FILE.TXT", "*.txt"));
        } else {
            assertFalse(FilenameUtil.wildcardMatchOnSystem("FILE.TXT", "*.txt"));
            assertTrue(FilenameUtil.wildcardMatchOnSystem("file.txt", "*.txt"));
        }
        assertTrue(FilenameUtil.wildcardMatchOnSystem(null, null));
        assertFalse(FilenameUtil.wildcardMatchOnSystem("file", null));
    }

    @Test
    public void testIsExtension_EdgeCase() {
        assertTrue(FilenameUtil.isExtension("file.txt", "txt"));
        assertFalse(FilenameUtil.isExtension("file.txt", "doc"));
        assertTrue(FilenameUtil.isExtension("file", ""));
        assertFalse(FilenameUtil.isExtension("file.txt", (String) null));
        assertTrue(FilenameUtil.isExtension("file", (String) null));
        assertFalse(FilenameUtil.isExtension(null, "txt"));
        assertTrue(FilenameUtil.isExtension("file.txt", new String[] { "doc", "txt" }));
        assertFalse(FilenameUtil.isExtension("file.txt", new String[0]));
        assertFalse(FilenameUtil.isExtension(null, new String[] { "txt" }));
        Collection<String> exts = Arrays.asList("txt", "doc");
        assertTrue(FilenameUtil.isExtension("file.txt", exts));
        assertFalse(FilenameUtil.isExtension("file.pdf", exts));
        assertFalse(FilenameUtil.isExtension("file.txt", Collections.emptyList()));
        assertFalse(FilenameUtil.isExtension(null, exts));
    }

    @Test
    public void testEquals_EdgeCase() {
        assertTrue(FilenameUtil.equals(null, null));
        assertFalse(FilenameUtil.equals("a", null));
        assertTrue(FilenameUtil.equals("a/b", "a/b"));
        assertTrue(FilenameUtil.equalsNormalized("a/./b", "a/b"));
        assertFalse(FilenameUtil.equals("file.txt", "FILE.TXT"));
        assertNotNull(Boolean.valueOf(FilenameUtil.equalsOnSystem("FILE.TXT", "file.txt")));
        assertNotNull(Boolean.valueOf(FilenameUtil.equalsNormalizedOnSystem("a/./b", "a/b")));
        assertTrue(FilenameUtil.equals("a/b", "a/b", false, IOCase.SENSITIVE));
        assertTrue(FilenameUtil.equals("A/B", "a/b", false, IOCase.INSENSITIVE));
        assertTrue(FilenameUtil.equals("a/./b", "a/b", true, null));
        assertThrows(IllegalArgumentException.class, () -> FilenameUtil.equals("a/../../c", "c", true, IOCase.SENSITIVE));
    }

    // Finding 135 (2026-09-08): getPrefixLength already rejects "." and ".." as a UNC hostname (the
    // CVE-2021-29425 traversal vector), but the worked-example block and the @return prose never mentioned it.
    // Pin the examples the javadoc now lists, in both separator styles.
    @Test
    public void reviewFixes20260908_uncHostDotAndDotDotAreInvalidPrefixes() {
        assertEquals(-1, FilenameUtil.getPrefixLength("//./a/b/c.txt"));
        assertEquals(-1, FilenameUtil.getPrefixLength("//../a/b/c.txt"));
        assertEquals(-1, FilenameUtil.getPrefixLength("\\\\.\\a\\b\\c.txt"));
        assertEquals(-1, FilenameUtil.getPrefixLength("\\\\..\\a\\b\\c.txt"));
        assertEquals(-1, FilenameUtil.getPrefixLength("//../foo"));
        assertEquals(-1, FilenameUtil.getPrefixLength("\\\\.\\foo"));

        // A real hostname is still accepted, and one that merely contains dots is not otherwise validated.
        assertEquals(9, FilenameUtil.getPrefixLength("//server/a/b/c.txt"));
        assertEquals(6, FilenameUtil.getPrefixLength("//.../foo"));

        // normalize / getPrefix / getFullPath all route through getPrefixLength, so they reject it too.
        assertNull(FilenameUtil.normalize("//../foo"));
        assertNull(FilenameUtil.getPrefix("//../foo"));
        assertNull(FilenameUtil.getFullPath("//../foo"));
        assertNull(FilenameUtil.getPath("//../foo"));
    }

    /**
     * A doubled separator immediately after the prefix must be merged like any other doubled separator.
     *
     * <p>The adjoining-slash pass tests the pair {@code (i-1, i)}, and used to start at {@code prefix + 1}, so the
     * pair straddling the end of the prefix was never examined.</p>
     */
    @Test
    public void testNormalize_DoubledSeparatorRightAfterPrefix() {
        assertEquals(FilenameUtil.separatorsToSystem("/a/b"), FilenameUtil.normalize("/a//b"));
        assertEquals(FilenameUtil.separatorsToSystem("C:/a"), FilenameUtil.normalize("C://a"));
        assertEquals(FilenameUtil.separatorsToSystem("C:/"), FilenameUtil.normalize("C://"));
        assertEquals(FilenameUtil.separatorsToSystem("~/"), FilenameUtil.normalize("~//"));
        assertEquals(FilenameUtil.separatorsToSystem("a/b"), FilenameUtil.normalize("a//b"));
    }

    /**
     * A {@code ..} that escapes the root must be rejected whether or not a doubled separator precedes it.
     *
     * <p>With the doubled separator left unmerged, the {@code ..} pass no longer saw it at {@code prefix + 2} and
     * so absorbed it into the prefix instead of returning {@code null}: {@code normalize("C://../a")} answered
     * {@code "C:/a"} while {@code normalize("C:/../a")} correctly answered {@code null}.</p>
     */
    @Test
    public void testNormalize_RootEscapeAfterDoubledSeparator() {
        assertNull(FilenameUtil.normalize("C:/../a"));
        assertNull(FilenameUtil.normalize("C://../a"));
        assertNull(FilenameUtil.normalize("/../a"));
        assertNull(FilenameUtil.normalize("~/../a"));
        assertNull(FilenameUtil.normalize("~//../a"));
    }

    /** A leading UNC {@code //} is a prefix, not a doubled separator, and must survive. */
    @Test
    public void testNormalize_UncPrefixIsNotMerged() {
        assertEquals(FilenameUtil.separatorsToSystem("//server/share/x"), FilenameUtil.normalize("//server/share/x"));
        assertEquals(FilenameUtil.separatorsToSystem("//server/share/x"), FilenameUtil.normalize("//server/share//x"));
    }

    /**
     * The sibling entry points share {@code doNormalize}, so they inherit the same correction.
     *
     * <p>Worth pinning separately: the fix is one line inside the shared private routine, and these four public
     * methods are the only way callers reach it.</p>
     */
    @Test
    public void testNormalize_SiblingEntryPointsAgreeAfterPrefix() {
        assertEquals(FilenameUtil.separatorsToSystem("C:/a"), FilenameUtil.normalizeNoEndSeparator("C://a"));
        assertNull(FilenameUtil.normalizeNoEndSeparator("C://../a"));

        assertEquals("C:/a", FilenameUtil.normalize("C://a", true));
        assertEquals("C:" + '\\' + "a", FilenameUtil.normalize("C://a", false));
        assertEquals("C:/a", FilenameUtil.normalizeNoEndSeparator("C://a", true));
    }

    /**
     * The {@code <separator>:} special case must not depend on WHICH separator spells the leading slash:
     * {@code doNormalize} reads the prefix from the raw text and only afterwards rewrites one separator into the
     * other, so the two spellings are the same path.
     */
    @Test
    public void testGetPrefixLength_LeadingSeparatorBeforeColon() {
        assertEquals(1, FilenameUtil.getPrefixLength("/:a"));
        assertEquals(1, FilenameUtil.getPrefixLength("\\:a"));
        assertEquals(1, FilenameUtil.getPrefixLength("/:"));
        assertEquals(1, FilenameUtil.getPrefixLength("\\:"));

        assertEquals("/", FilenameUtil.getPrefix("/:a"));
        assertEquals("\\", FilenameUtil.getPrefix("\\:a"));

        // unrelated shapes keep their verdicts
        assertEquals(3, FilenameUtil.getPrefixLength("C:\\a"));
        assertEquals(2, FilenameUtil.getPrefixLength("C:a"));
        assertEquals(-1, FilenameUtil.getPrefixLength("1:\\a"));
        assertEquals(-1, FilenameUtil.getPrefixLength(":"));
        assertEquals(-1, FilenameUtil.getPrefixLength("\\\\.\\foo"));
    }

    /**
     * Pins the divergence from Apache Commons IO that {@link FilenameUtil#getPrefixLength(String)} now documents.
     * Commons accepts the {@code '/'} spelling of {@code <separator>:} and rejects the {@code '\'} one, so
     * normalizing the spelling it accepts produces the spelling it rejects; this class answers 1 for both.
     */
    @Test
    public void testGetPrefixLength_LeadingSeparatorBeforeColon_divergesFromCommonsIo() {
        assertEquals(1, FilenameUtils.getPrefixLength("/:a"), "commons-io changed: re-check the getPrefixLength javadoc");
        assertEquals(-1, FilenameUtils.getPrefixLength("\\:a"), "commons-io changed: re-check the getPrefixLength javadoc");

        assertEquals(1, FilenameUtil.getPrefixLength("/:a"));
        assertEquals(1, FilenameUtil.getPrefixLength("\\:a"));

        // why the commons pair of verdicts cannot hold: normalization rewrites the accepted spelling into the
        // rejected one, so normalize is not idempotent there and equalsNormalized is not even reflexive
        assertEquals("\\:a", FilenameUtils.normalize("/:a", false));
        assertNull(FilenameUtils.normalize("\\:a", false));
        assertFalse(FilenameUtils.equalsNormalized("\\:a", "\\:a"));

        // this class is self-consistent instead: both spellings normalize alike and compare equal
        assertEquals("\\:a", FilenameUtil.normalize("/:a", false));
        assertEquals("\\:a", FilenameUtil.normalize("\\:a", false));
        assertTrue(FilenameUtil.equalsNormalized("\\:a", "\\:a"));
        assertTrue(FilenameUtil.equalsNormalized("/:a", "\\:a"));
    }

    /**
     * Before the fix {@code equalsNormalized} on the two spellings of {@code <separator>:} did not merely disagree,
     * it THREW, because one of them normalized to {@code null}.
     */
    @Test
    public void testNormalize_LeadingSeparatorBeforeColon() {
        final String expected = FilenameUtil.separatorsToSystem("/:a");
        assertEquals(expected, FilenameUtil.normalize("/:a"));
        assertEquals(expected, FilenameUtil.normalize("\\:a"));
        assertEquals("/:a", FilenameUtil.normalize("\\:a", true));
        assertEquals("\\:a", FilenameUtil.normalize("/:a", false));
        assertTrue(FilenameUtil.equalsNormalized("/:a", "\\:a"));
    }

    /**
     * Contract pin for the documented asymmetry of {@code getFullPathNoEndSeparator}: when the filename has a
     * name part, a prefix-terminating separator is dropped like any other trailing separator, so among those
     * only a bare leading separator survives; a filename that is nothing but a prefix is instead returned
     * unchanged. This matches Apache Commons IO byte-for-byte, and the javadoc now says so.
     */
    @Test
    public void testGetFullPathNoEndSeparator_DropsPrefixTerminatingSeparator() {
        assertEquals("C:", FilenameUtil.getFullPathNoEndSeparator("C:\\a"));
        assertEquals("C:", FilenameUtil.getFullPathNoEndSeparator("C:/a"));
        assertEquals("~", FilenameUtil.getFullPathNoEndSeparator("~/a"));
        assertEquals("~user", FilenameUtil.getFullPathNoEndSeparator("~user/a"));
        assertEquals("//host", FilenameUtil.getFullPathNoEndSeparator("//host/a"));
        assertEquals("/", FilenameUtil.getFullPathNoEndSeparator("/a"));

        // the UNC answer is not itself a valid filename: getPrefixLength rejects it and normalize returns null
        assertEquals(-1, FilenameUtil.getPrefixLength("//host"));
        assertNull(FilenameUtil.normalize("//host"));

        // getFullPath keeps the root separator in every one of those cases
        assertEquals("C:\\", FilenameUtil.getFullPath("C:\\a"));
        assertEquals("C:/", FilenameUtil.getFullPath("C:/a"));
        assertEquals("~/", FilenameUtil.getFullPath("~/a"));
        assertEquals("~user/", FilenameUtil.getFullPath("~user/a"));
        assertEquals("//host/", FilenameUtil.getFullPath("//host/a"));
        assertEquals("/", FilenameUtil.getFullPath("/a"));

        // a filename that is NOTHING BUT a prefix has no name part: doGetFullPath returns it unchanged, so the
        // prefix-terminating separator is kept here even without the separator - the javadoc example
        // getFullPathNoEndSeparator("C:\\") -> "C:\\" is this case, not an inconsistency
        assertEquals("C:\\", FilenameUtil.getFullPathNoEndSeparator("C:\\"));
        assertEquals("C:/", FilenameUtil.getFullPathNoEndSeparator("C:/"));
        assertEquals("~/", FilenameUtil.getFullPathNoEndSeparator("~/"));
        assertEquals("//host/", FilenameUtil.getFullPathNoEndSeparator("//host/"));
        assertEquals("/", FilenameUtil.getFullPathNoEndSeparator("/"));
        assertEquals("C:", FilenameUtil.getFullPathNoEndSeparator("C:"));
    }

    @Test
    public void testNullInputs() {
        assertNull(FilenameUtil.normalize(null));
        assertNull(FilenameUtil.concat(null, "a"));
        assertEquals(-1, FilenameUtil.indexOfLastSeparator(null));
        assertEquals(-1, FilenameUtil.indexOfExtension(null));
        assertNull(FilenameUtil.getPrefix(null));
        assertNull(FilenameUtil.getPath(null));
        assertNull(FilenameUtil.getPathNoEndSeparator(null));
        assertNull(FilenameUtil.getFullPath(null));
        assertNull(FilenameUtil.getName(null));
        assertNull(FilenameUtil.getExtension(null));
        assertNull(FilenameUtil.removeExtension(null));
    }

    @Test
    public void testConcatEmptyBase() {
        assertEquals(FilenameUtil.normalize("a/b"), FilenameUtil.concat("", "a/b"));
    }

    @Test
    public void testDirectoryContainsShorterChild() {
        assertFalse(FilenameUtil.directoryContains("/a/b", "/a"));
        assertTrue(FilenameUtil.directoryContains("/a", "/a/b"));
    }

    @Test
    public void testGetPath() {
        assertEquals("a/b/", FilenameUtil.getPath("a/b/c.txt"));
        assertEquals("a/b", FilenameUtil.getPathNoEndSeparator("a/b/c.txt"));
    }

    @Test
    public void testIsExtensionNoMatch() {
        assertFalse(FilenameUtil.isExtension("file.atxt", "txt"));
        assertFalse(FilenameUtil.isExtension("file.tar.gz", new String[] { "tar.gz", "z" }));
        assertTrue(FilenameUtil.isExtension("file.tar.gz", Arrays.asList("tar.gz", "gz")));
        assertFalse(FilenameUtil.isExtension("a.txt", new String[] { "doc", "pdf" }));
        assertTrue(FilenameUtil.isExtension("a.txt", new String[] { "doc", "txt" }));
    }

    @Test
    public void testGetPrefixLengthRejectsNonAsciiLongS() {
        // U+017F ('ſ') uppercases to ASCII 'S' under Character.toUpperCase, but is not an ASCII drive letter.
        assertEquals(-1, FilenameUtil.getPrefixLength("\u017F:"));
        assertEquals(-1, FilenameUtil.getPrefixLength("\u017F:a"));
        assertEquals(-1, FilenameUtil.getPrefixLength("\u017F:\\a"));
        assertNull(FilenameUtil.getPrefix("\u017F:\\a"));
        assertNull(FilenameUtil.normalize("\u017F:\\a"));

        // ASCII letter boundaries
        assertEquals(2, FilenameUtil.getPrefixLength("a:file.txt"));
        assertEquals(2, FilenameUtil.getPrefixLength("z:file.txt"));
        assertEquals(3, FilenameUtil.getPrefixLength("A:\\file.txt"));
        assertEquals(3, FilenameUtil.getPrefixLength("Z:\\file.txt"));
        assertEquals(-1, FilenameUtil.getPrefixLength("@:file.txt"));
        assertEquals(-1, FilenameUtil.getPrefixLength("[:file.txt"));
        assertEquals(-1, FilenameUtil.getPrefixLength("`:file.txt"));
        assertEquals(-1, FilenameUtil.getPrefixLength("{:file.txt"));
    }

    @Test
    public void testGetPrefixUnixTildeWithoutSeparatorRejectsNullByte() {
        assertEquals("~user/", FilenameUtil.getPrefix("~user"));
        assertThrows(IllegalArgumentException.class, () -> FilenameUtil.getPrefix("~us\0er"));
    }

    @Test
    public void testWildcardMatchAndSplitOnTokensEdgeCases() {
        assertTrue(FilenameUtil.wildcardMatch("", ""));
        assertTrue(FilenameUtil.wildcardMatch("", "*"));
        assertTrue(FilenameUtil.wildcardMatch("", "***"));
        assertFalse(FilenameUtil.wildcardMatch("", "?"));
        assertFalse(FilenameUtil.wildcardMatch("", "*a"));

        assertTrue(FilenameUtil.wildcardMatch("plain.txt", "plain.txt", IOCase.SENSITIVE));
        assertFalse(FilenameUtil.wildcardMatch("PLAIN.TXT", "plain.txt", IOCase.SENSITIVE));
        assertTrue(FilenameUtil.wildcardMatch("PLAIN.TXT", "plain.txt", IOCase.INSENSITIVE));

        assertTrue(FilenameUtil.wildcardMatch("ab", "ab***"));
        assertTrue(FilenameUtil.wildcardMatch("abXcd", "ab*cd***"));
        assertTrue(FilenameUtil.wildcardMatch("abXXcdYYef", "ab*cd*ef"));
        assertTrue(FilenameUtil.wildcardMatch("zzaXb", "*a?b"));
        assertFalse(FilenameUtil.wildcardMatch("zzaXb", "*a?bc"));
        assertFalse(FilenameUtil.wildcardMatch("short", "*much_longer_literal"));

        final String emojiName = "a\uD83D\uDE00b";
        assertTrue(FilenameUtil.wildcardMatch(emojiName, "a??b"));
        assertFalse(FilenameUtil.wildcardMatch(emojiName, "a?b"));
        assertTrue(FilenameUtil.wildcardMatch(emojiName, "A*B", IOCase.INSENSITIVE));

        assertArrayEquals(new String[] { "" }, FilenameUtil.splitOnTokens(""));
        assertArrayEquals(new String[] { "plain" }, FilenameUtil.splitOnTokens("plain"));
        assertArrayEquals(new String[] { "*" }, FilenameUtil.splitOnTokens("*"));
        assertArrayEquals(new String[] { "*" }, FilenameUtil.splitOnTokens("***"));
        assertArrayEquals(new String[] { "*", ".txt" }, FilenameUtil.splitOnTokens("*.txt"));
        assertArrayEquals(new String[] { "file", "?", ".txt" }, FilenameUtil.splitOnTokens("file?.txt"));
        assertArrayEquals(new String[] { "a", "*", "b" }, FilenameUtil.splitOnTokens("a**b"));
        assertArrayEquals(new String[] { "a", "*", "?", "*", "b" }, FilenameUtil.splitOnTokens("a*?*b"));
    }

    @Test
    public void testWildcardFinalStarAnchorsFixedWidthSuffix() {
        final String repeated = "a".repeat(4096);
        final String filename = "prefix" + repeated + repeated + "XY.txt";
        assertTrue(FilenameUtil.wildcardMatch(filename, "p*fi?***" + repeated + "??.txt"));
        assertFalse(FilenameUtil.wildcardMatch(filename, "p*fi?***" + repeated + "b?.txt"));
        assertFalse(FilenameUtil.wildcardMatch("abc", "ab*bc"));
        assertTrue(FilenameUtil.wildcardMatch("abc", "ab*?"));
        assertFalse(FilenameUtil.wildcardMatch("abc", "ab*??"));

        // Deseret letters fold as code points, while '?' still consumes a single UTF-16 unit.
        final String suffix = "\uD801\uDC00.txt";
        assertTrue(FilenameUtil.wildcardMatch("x\uD801\uDC28.TXT", "***?" + suffix, IOCase.INSENSITIVE));
        assertFalse(FilenameUtil.wildcardMatch("x\uD801\uDC28.TXT", "***??" + suffix, IOCase.INSENSITIVE));
    }

    @Test
    public void testWildcardMatch_repeatedMismatchAfterStarOnLongInput() {
        // Correctness only. The former "< 500 ms" wall-clock bound does not belong in the unit suite (machine-dependent),
        // and this input runs in linear time both before and after the literal-segment change, so it never told them apart.
        final int n = 20_000;
        final String text = "a".repeat(2 * n);
        final String pattern = "*" + "b".repeat(n);

        assertFalse(FilenameUtil.wildcardMatch(text, pattern));
        assertFalse(FilenameUtil.wildcardMatch(text, pattern, IOCase.INSENSITIVE));

        // Positive match at the end of a long mismatched prefix still succeeds.
        assertTrue(FilenameUtil.wildcardMatch(text + "b".repeat(100), "*" + "b".repeat(100)));
    }

    @Test
    public void testIsExtensionArrayAndCollectionConsistentWithSingleElementOverload() {
        // Trailing-dot filenames have an extension separator (indexOfExtension >= 0), so empty/null extension must not match.
        assertFalse(FilenameUtil.isExtension("file.", ""));
        assertFalse(FilenameUtil.isExtension("file.", new String[] { "" }));
        assertFalse(FilenameUtil.isExtension("file.", java.util.List.of("")));
        assertFalse(FilenameUtil.isExtension("file.", (String) null));
        assertFalse(FilenameUtil.isExtension("file.", new String[] { null }));
        assertFalse(FilenameUtil.isExtension("file.", Collections.singletonList(null)));

        // Extensionless filenames match both "" and null elements across all three overloads.
        assertTrue(FilenameUtil.isExtension("file", (String) null));
        assertTrue(FilenameUtil.isExtension("file", new String[] { null }));
        assertTrue(FilenameUtil.isExtension("file", Collections.singletonList(null)));
        assertTrue(FilenameUtil.isExtension("file", new String[] { "txt", "" }));
        assertTrue(FilenameUtil.isExtension("file", Arrays.asList("txt", null)));

        // Null-byte filenames still throw IllegalArgumentException.
        assertThrows(IllegalArgumentException.class, () -> FilenameUtil.isExtension("file\0.txt", new String[] { "txt" }));
        assertThrows(IllegalArgumentException.class, () -> FilenameUtil.isExtension("file\0.txt", java.util.List.of("txt")));
    }
}
