package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.Writer;
import java.nio.ByteBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.ReadableByteChannel;
import java.nio.channels.WritableByteChannel;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.util.stream.Stream;

public class IOUtilTest extends IOUtilTestSupport {

    @Test
    public void testBytes2Chars_Default() {
        byte[] bytes = TEST_CONTENT.getBytes(UTF_8);
        char[] chars = IOUtil.bytesToChars(bytes);
        assertNotNull(chars);
        assertEquals(TEST_CONTENT, new String(chars));
    }

    @Test
    public void testBytes2Chars_EmptyArray() {
        byte[] bytes = new byte[0];
        char[] chars = IOUtil.bytesToChars(bytes);
        assertNotNull(chars);
        assertEquals(0, chars.length);
    }

    @Test
    public void testBytes2Chars_NullArray() {
        assertArrayEquals(new char[] {}, IOUtil.bytesToChars(null));
    }

    @Test
    public void testBytes2Chars_UnicodeBytes() {
        byte[] bytes = UNICODE_CONTENT.getBytes(UTF_8);
        char[] chars = IOUtil.bytesToChars(bytes, UTF_8);
        assertNotNull(chars);
        assertEquals(UNICODE_CONTENT, new String(chars));
    }

    @Test
    public void testBytes2Chars_WithCharset() {
        byte[] bytes = TEST_CONTENT.getBytes(UTF_8);
        char[] chars = IOUtil.bytesToChars(bytes, UTF_8);
        assertNotNull(chars);
        assertEquals(TEST_CONTENT, new String(chars));
    }

    @Test
    public void testBytes2Chars_WithCharsetUTF16() {
        byte[] bytes = TEST_CONTENT.getBytes(UTF_16);
        char[] chars = IOUtil.bytesToChars(bytes, UTF_16);
        assertNotNull(chars);
        assertEquals(TEST_CONTENT, new String(chars));
    }

    @Test
    public void testBytes2Chars_WithOffsetAndLength() {
        byte[] bytes = "0123456789".getBytes(UTF_8);
        char[] chars = IOUtil.bytesToChars(bytes, 2, 5, UTF_8);
        assertNotNull(chars);
        assertEquals("23456", new String(chars));
    }

    @Test
    public void testBytes2Chars_ZeroLength() {
        byte[] bytes = "0123456789".getBytes(UTF_8);
        char[] chars = IOUtil.bytesToChars(bytes, 5, 0, UTF_8);
        assertNotNull(chars);
        assertEquals(0, chars.length);
    }

    // bytesToChars

    @Test
    public void testBytesToChars_EmptyInput() {
        char[] result = IOUtil.bytesToChars(new byte[0]);
        assertEquals(0, result.length);
    }

    @Test
    public void testBytesToChars_NullInput() {
        char[] result = IOUtil.bytesToChars(null);
        assertEquals(0, result.length);
    }

    @Test
    public void testBytesToChars_outOfRangeThrowsIndexOutOfBounds() {
        final byte[] bytes = new byte[] { 1, 2, 3 };
        assertThrows(IndexOutOfBoundsException.class, () -> IOUtil.bytesToChars(bytes, 5, 1, UTF_8));
        assertThrows(IndexOutOfBoundsException.class, () -> IOUtil.bytesToChars(bytes, 1, 10, UTF_8));
    }

    @Test
    public void testBytesToChars_WithOffsetAndCount() {
        byte[] bytes = "Hello World".getBytes(UTF_8);
        char[] result = IOUtil.bytesToChars(bytes, 6, 5, UTF_8);
        assertEquals("World", new String(result));
    }

    @Test
    public void testBytesToChars_WithZeroCount() {
        byte[] bytes = "Hello".getBytes(UTF_8);
        char[] result = IOUtil.bytesToChars(bytes, 0, 0, UTF_8);
        assertEquals(0, result.length);
    }

    @Test
    public void testChars2Bytes_Default() {
        char[] chars = TEST_CONTENT.toCharArray();
        byte[] bytes = IOUtil.charsToBytes(chars);
        assertNotNull(bytes);
        assertEquals(TEST_CONTENT, new String(bytes, UTF_8));
    }

    @Test
    public void testChars2Bytes_EmptyArray() {
        char[] chars = new char[0];
        byte[] bytes = IOUtil.charsToBytes(chars);
        assertNotNull(bytes);
        assertEquals(0, bytes.length);
    }

    @Test
    public void testChars2Bytes_NullArray() {
        assertArrayEquals(new byte[] {}, IOUtil.charsToBytes(null));
    }

    @Test
    public void testChars2Bytes_UnicodeChars() {
        char[] chars = UNICODE_CONTENT.toCharArray();
        byte[] bytes = IOUtil.charsToBytes(chars, UTF_8);
        assertNotNull(bytes);
        assertEquals(UNICODE_CONTENT, new String(bytes, UTF_8));
    }

    @Test
    public void testChars2Bytes_WithCharset() {
        char[] chars = TEST_CONTENT.toCharArray();
        byte[] bytes = IOUtil.charsToBytes(chars, UTF_8);
        assertNotNull(bytes);
        assertEquals(TEST_CONTENT, new String(bytes, UTF_8));
    }

    @Test
    public void testChars2Bytes_WithCharsetUTF16() {
        char[] chars = TEST_CONTENT.toCharArray();
        byte[] bytes = IOUtil.charsToBytes(chars, UTF_16);
        assertNotNull(bytes);
        assertEquals(TEST_CONTENT, new String(bytes, UTF_16));
    }

    @Test
    public void testChars2Bytes_WithOffsetAndLength() {
        char[] chars = "0123456789".toCharArray();
        byte[] bytes = IOUtil.charsToBytes(chars, 2, 5, UTF_8);
        assertNotNull(bytes);
        assertEquals("23456", new String(bytes, UTF_8));
    }

    @Test
    public void testChars2Bytes_ZeroLength() {
        char[] chars = "0123456789".toCharArray();
        byte[] bytes = IOUtil.charsToBytes(chars, 5, 0, UTF_8);
        assertNotNull(bytes);
        assertEquals(0, bytes.length);
    }

    // charsToBytes

    @Test
    public void testCharsToBytes_outOfRangeThrowsIndexOutOfBounds() {
        final char[] chars = new char[] { 'a', 'b', 'c' };
        assertThrows(IndexOutOfBoundsException.class, () -> IOUtil.charsToBytes(chars, 5, 1, UTF_8));
        assertThrows(IndexOutOfBoundsException.class, () -> IOUtil.charsToBytes(chars, 2, 5, UTF_8));
    }

    @Test
    public void testCharsToBytes_WithDifferentCharset() {
        char[] chars = "Hello".toCharArray();
        byte[] utf8Result = IOUtil.charsToBytes(chars, 0, 5, UTF_8);
        byte[] isoResult = IOUtil.charsToBytes(chars, 0, 5, ISO_8859_1);
        // Both should produce 5 bytes for ASCII chars
        assertEquals(5, utf8Result.length);
        assertEquals(5, isoResult.length);
    }

    @Test
    public void testCharsToBytes_WithOffsetAndCount() {
        char[] chars = "Hello World".toCharArray();
        byte[] result = IOUtil.charsToBytes(chars, 6, 5, UTF_8);
        assertEquals("World", new String(result, UTF_8));
    }

    @Test
    public void testCharsToBytes_WithZeroCount() {
        char[] chars = "Hello".toCharArray();
        byte[] result = IOUtil.charsToBytes(chars, 0, 0, UTF_8);
        assertEquals(0, result.length);
    }

    @Test
    public void testRoundTrip_CharsToBytes() {
        char[] original = UNICODE_CONTENT.toCharArray();
        byte[] bytes = IOUtil.charsToBytes(original, UTF_8);
        char[] result = IOUtil.bytesToChars(bytes, UTF_8);
        assertArrayEquals(original, result);
    }

    @Test
    public void testCheckDestDirectory_ExistingFile_ThrowsException() throws Exception {
        // copyToDirectory should throw when destDir is a file
        assertThrows(Exception.class, () -> IOUtil.copyToDirectory(tempFile, tempFile));
    }

    @Test
    public void testCheckDestDirectory_NonExistingDirectory() throws Exception {
        File newDir = new File(tempFolder.toFile(), "newSubDir");
        assertFalse(newDir.exists());
        // copyToDirectory will call checkDestDirectory internally
        File srcFile = tempFile;
        IOUtil.copyToDirectory(srcFile, newDir);
        assertTrue(newDir.exists());
    }

    /**
     * C-031: {@code close(AutoCloseable, Consumer)} was the only member of the close family that let an
     * {@code InterruptedException} pass to the handler without restoring the thread's interrupt status.
     */
    @Test
    public void testClose_WithHandlerRestoresTheInterruptStatus() {
        Thread.interrupted(); // clear

        // Each assertion below leaves an interrupt pending on the way in and clears it as a side effect of
        // Thread.interrupted(). That is only true when they all pass: a failure part-way through would leave
        // the flag set on a thread surefire reuses, so one real failure would be followed by unrelated ones.
        try {
            final java.util.concurrent.atomic.AtomicReference<Exception> seen = new java.util.concurrent.atomic.AtomicReference<>();
            IOUtil.close(() -> {
                throw new InterruptedException();
            }, seen::set);

            assertTrue(Thread.interrupted(), "close(closeable, handler) must not swallow the interrupt");
            assertNotNull(seen.get());
            assertTrue(seen.get() instanceof InterruptedException);

            // the siblings it now matches
            Thread.interrupted();
            IOUtil.closeQuietly(() -> {
                throw new InterruptedException();
            });
            assertTrue(Thread.interrupted());

            Thread.interrupted();
            assertThrows(RuntimeException.class, () -> IOUtil.closeAll(CommonUtil.asList((AutoCloseable) () -> {
                throw new InterruptedException();
            })));
            assertTrue(Thread.interrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    public void testLazyFileLineIteratorNextAfterCloseThrowsNoSuchElementException() throws Exception {
        final Class<?> iteratorClass = java.util.Arrays.stream(IOUtil.class.getDeclaredClasses())
                .filter(it -> it.getSimpleName().equals("LazyFileLineIterator"))
                .findFirst()
                .orElseThrow();
        final java.lang.reflect.Constructor<?> constructor = iteratorClass.getDeclaredConstructor(File.class, java.nio.charset.Charset.class);
        constructor.setAccessible(true);
        final Object iterator = constructor.newInstance(emptyFile, UTF_8);

        ((AutoCloseable) iterator).close();

        assertThrows(NoSuchElementException.class, () -> ((Iterator<?>) iterator).next());
    }

    @Test
    public void testCompressedFileExtensionIsCaseInsensitive() throws Exception {
        final File gzip = tempFolder.resolve("text.GZ").toFile();
        try (java.util.zip.GZIPOutputStream output = new java.util.zip.GZIPOutputStream(new FileOutputStream(gzip))) {
            output.write("hello".getBytes(UTF_8));
        }

        assertEquals("hello", IOUtil.readAllToString(gzip));
    }

    // G044-01: the bulk comparison must answer, and read both streams, exactly as the per-position loop did.
    @Test
    public void testContentEqualsInputStream_matchesPerPositionReferenceIncludingReadPattern() throws IOException {
        final int bufferSize = Objectory.BUFFER_SIZE;
        long seed = 1;

        for (final byte[][] pair : g044DataPairs()) {
            for (final int maxChunk : new int[] { 1, 7, 1000, bufferSize, 3 * bufferSize }) {
                seed++;

                final G044ChunkedInputStream expected1 = new G044ChunkedInputStream(pair[0], seed, maxChunk);
                final G044ChunkedInputStream expected2 = new G044ChunkedInputStream(pair[1], seed * 31, maxChunk / 2 + 1);
                final boolean expected = g044ReferenceContentEquals(expected1, expected2, bufferSize);

                final G044ChunkedInputStream actual1 = new G044ChunkedInputStream(pair[0], seed, maxChunk);
                final G044ChunkedInputStream actual2 = new G044ChunkedInputStream(pair[1], seed * 31, maxChunk / 2 + 1);
                final boolean actual = IOUtil.contentEquals(actual1, actual2);

                final String context = "lengths " + pair[0].length + "/" + pair[1].length + ", maxChunk " + maxChunk;
                assertEquals(expected, actual, context);
                assertEquals(Arrays.equals(pair[0], pair[1]), actual, context);
                assertEquals(expected1.position, actual1.position, context);
                assertEquals(expected2.position, actual2.position, context);
                assertEquals(expected1.readCalls, actual1.readCalls, context);
                assertEquals(expected2.readCalls, actual2.readCalls, context);
            }
        }
    }

    // G044-02: the Reader twin of the test above.
    @Test
    public void testContentEqualsReader_matchesPerPositionReferenceIncludingReadPattern() throws IOException {
        final int bufferSize = Objectory.BUFFER_SIZE;
        long seed = 1;

        for (final byte[][] pair : g044DataPairs()) {
            final char[] chars1 = new char[pair[0].length];
            final char[] chars2 = new char[pair[1].length];

            for (int i = 0; i < chars1.length; i++) {
                chars1[i] = (char) (pair[0][i] * 257);
            }

            for (int i = 0; i < chars2.length; i++) {
                chars2[i] = (char) (pair[1][i] * 257);
            }

            for (final int maxChunk : new int[] { 1, 7, 1000, bufferSize, 3 * bufferSize }) {
                seed++;

                final G044ChunkedReader expected1 = new G044ChunkedReader(chars1, seed, maxChunk);
                final G044ChunkedReader expected2 = new G044ChunkedReader(chars2, seed * 31, maxChunk / 2 + 1);
                final boolean expected = g044ReferenceContentEquals(expected1, expected2, bufferSize);

                final G044ChunkedReader actual1 = new G044ChunkedReader(chars1, seed, maxChunk);
                final G044ChunkedReader actual2 = new G044ChunkedReader(chars2, seed * 31, maxChunk / 2 + 1);
                final boolean actual = IOUtil.contentEquals(actual1, actual2);

                final String context = "lengths " + chars1.length + "/" + chars2.length + ", maxChunk " + maxChunk;
                assertEquals(expected, actual, context);
                assertEquals(Arrays.equals(chars1, chars2), actual, context);
                assertEquals(expected1.position, actual1.position, context);
                assertEquals(expected2.position, actual2.position, context);
                assertEquals(expected1.readCalls, actual1.readCalls, context);
                assertEquals(expected2.readCalls, actual2.readCalls, context);
            }
        }
    }

    /**
     * C-002: {@code File.listFiles()} answers {@code null} on an I/O error, which is not an empty directory.
     * {@code copyDirectory} used to route the listing through {@code listFiles(File)}, whose walk semantics fold
     * that into "no entries", so it reported a successful copy of a source it had not read - the failure mode a
     * caller of the documented copy-then-delete idiom loses data to. {@code doCopyDirectory} always guarded it.
     */
    @Test
    public void testCopyDirectory_RejectsAnUnlistableSourceInsteadOfCopyingNothing() throws Exception {
        final Path realSource = tempFolder.resolve("c002-src");
        Files.createDirectories(realSource);
        Files.writeString(realSource.resolve("a.txt"), "payload");

        final File unlistable = new File(realSource.toFile().getAbsolutePath()) {
            private static final long serialVersionUID = 1L;

            @Override
            public File[] listFiles() {
                return null; // what the JDK returns when the directory cannot be read
            }
        };

        final File destination = tempFolder.resolve("c002-dest").toFile();

        final IOException e = assertThrows(IOException.class, () -> IOUtil.copyDirectory(unlistable, destination));
        assertTrue(e.getMessage().contains("Failed to list contents of"), "unexpected message: " + e.getMessage());

        // and the ordinary path is untouched
        final File destination2 = tempFolder.resolve("c002-dest2").toFile();
        IOUtil.copyDirectory(realSource.toFile(), destination2);
        assertEquals("payload", IOUtil.readAllToString(new File(destination2, "a.txt")));
    }

    /**
     * C-003: when neither move can replace the destination (the documented Windows case - a reader holds it
     * without {@code FILE_SHARE_DELETE}), {@code replaceWith} writes the downloaded content over the
     * destination in place. That write succeeding means the destination holds the whole download, so the
     * operation succeeded; the trailing removal of the {@code .part} sibling used to be unguarded, and a
     * failure there propagated out as an {@code IOException} describing a transfer that had in fact worked.
     * It is now logged instead.
     *
     * <p>The scenario is reproduced with a live memory mapping, which on Windows blocks both {@code rename}
     * and {@code delete} while allowing reads - so both moves fail, the in-place write succeeds, and the
     * cleanup fails. The method is reached by reflection because it is private and the public
     * {@code copyURLToFile} cannot be steered onto this branch: the {@code .part} name it generates is a
     * fresh random hex string that a test cannot lock in advance.</p>
     */
    @Test
    public void testCopyURLToFile_ReplaceWithReportsSuccessWhenOnlyTempCleanupFails() throws Exception {
        // Deliberately NOT under @TempDir: on Windows a live MappedByteBuffer keeps the file locked, which
        // would break the temp-directory cleanup. The mapping is released explicitly in the finally below -
        // deleteOnExit could not do it, because its shutdown hook runs while this JVM still holds the mapping.
        final File part = File.createTempFile("c003-download", ".part");
        final File target = File.createTempFile("c003-download", ".txt");
        MappedByteBuffer mapping = null;

        try {
            IOUtil.write("NEW CONTENT", part);
            IOUtil.write("OLD CONTENT", target);

            mapping = IOUtil.map(part);
            assertNotNull(mapping);

            // Only a platform where a live mapping locks the file can reach the in-place fallback at all;
            // where it does not, both moves succeed and there is nothing to test.
            assumeTrue(aLiveMappingLocksFiles(), "a live memory mapping does not lock files on this platform");

            final java.lang.reflect.Method replaceWith = IOUtil.class.getDeclaredMethod("replaceWith", File.class, File.class);
            replaceWith.setAccessible(true);

            // must NOT throw: the destination already holds the whole download
            replaceWith.invoke(null, part, target);

            assertEquals("NEW CONTENT", IOUtil.readAllToString(target));
            assertTrue(part.exists(), "the temporary sibling survives - its removal failed and was only logged");
        } finally {
            // Unmapping is what releases the lock, and the call also keeps `mapping` reachable through the
            // scenario above: a buffer whose last use is assertNotNull is collectable from that point on, and
            // a cleaner running early would unlock the file and defeat the whole test.
            unmap(mapping);
            part.delete();
            target.delete();
        }
    }

    // createFileIfNotExists

    @Test
    public void testCreateFileIfNotExists_ExistingFile() throws Exception {
        File file = Files.createTempFile(tempFolder, "existing", ".txt").toFile();
        assertTrue(file.exists());

        boolean result = IOUtil.createFileIfNotExists(file);

        assertTrue(!result);
        assertTrue(file.exists());
    }

    @Test
    public void testCreateFileIfNotExists_InNewSubDirectory() throws Exception {
        File newDir = new File(tempFolder.toFile(), "subdir_for_test");
        File newFile = new File(newDir, "new_file.txt");
        assertFalse(newFile.exists());
        boolean created = IOUtil.createFileIfNotExists(newFile);
        assertTrue(created);
        assertTrue(newFile.exists());
    }

    @Test
    public void testCreateFileIfNotExists_NewFile() throws Exception {
        File file = new File(tempFolder.toFile(), "new_file.txt");
        assertTrue(!file.exists());

        boolean result = IOUtil.createFileIfNotExists(file);

        assertTrue(result);
        assertTrue(file.exists());
    }

    @Test
    public void testCreateFileIfNotExists_WithNonExistingParent() throws Exception {
        File parentDir = new File(tempFolder.toFile(), "new_parent");
        File file = new File(parentDir, "new_file.txt");
        assertTrue(!file.exists());

        boolean result = IOUtil.createFileIfNotExists(file);

        assertTrue(result);
        assertTrue(file.exists());
        assertTrue(parentDir.exists());
    }

    @Test
    public void testCreateParentDirectoriesAcceptsParentlessRelativeFile() throws Exception {
        final java.lang.reflect.Method method = IOUtil.class.getDeclaredMethod("createParentDirectories", File.class);
        method.setAccessible(true);

        assertEquals(Boolean.TRUE, method.invoke(null, new File("parentless-file.txt")));
    }

    @Test
    public void testEmptyFileCollectionsInvokeCompletion() throws Exception {
        java.util.concurrent.atomic.AtomicInteger completions = new java.util.concurrent.atomic.AtomicInteger();

        IOUtil.forEachLine(java.util.Collections.emptyList(),
                IOUtil.LineIterationOptions.builder().offset(0).count(Long.MAX_VALUE).processThreads(0).queueSize(1).build(), line -> {
                }, completions::incrementAndGet);
        IOUtil.forEachLine(java.util.Collections.emptyList(),
                IOUtil.LineIterationOptions.builder().offset(0).count(Long.MAX_VALUE).readThreads(1).processThreads(0).queueSize(1).build(), line -> {
                }, completions::incrementAndGet);

        assertEquals(2, completions.get());
    }

    @Test
    public void testErrorMessagesUseAbsolutePaths() throws Exception {
        final File relative = new File("no-such-relative-file.txt");

        // checkFileExists / checkDirectoryExists / checkDestDirectory all report the absolute path, so a
        // failure on a relative File still says which file on disk was meant.
        final Exception missingFile = assertThrows(Exception.class, () -> IOUtil.sizeOf(relative));
        assertTrue(missingFile.getMessage().contains(relative.getAbsolutePath()),
                "message should identify the file by absolute path but was: " + missingFile.getMessage());

        final Exception missingDir = assertThrows(Exception.class, () -> IOUtil.sizeOfDirectory(relative));
        assertTrue(missingDir.getMessage().contains(relative.getAbsolutePath()),
                "message should identify the directory by absolute path but was: " + missingDir.getMessage());

        final File existingFile = Files.createTempFile(tempFolder, "not-a-dir", ".txt").toFile();
        final Exception notADir = assertThrows(IllegalArgumentException.class, () -> IOUtil.copyToDirectory(existingFile, existingFile));
        assertTrue(notADir.getMessage().contains(existingFile.getAbsolutePath()),
                "message should identify the destination by absolute path but was: " + notADir.getMessage());

        // A null File is rendered as "null" rather than dereferenced.
        final Exception nullFile = assertThrows(Exception.class, () -> IOUtil.sizeOf(null));
        assertTrue(nullFile.getMessage().contains("null"), "message should render a null file as \"null\" but was: " + nullFile.getMessage());
    }

    @Test
    public void testCheckFileExists_NonExistingFile_ViaRead() throws Exception {
        File nonExistent = new File(tempFolder.toFile(), "does_not_exist.txt");
        assertFalse(nonExistent.exists());
        // readAllLines calls checkFileExists internally
        assertThrows(Exception.class, () -> IOUtil.readAllLines(nonExistent));
    }

    @Test
    public void testFileFactoriesValidateBeforeOpeningAndUseDefaultForNullCharset() throws Exception {
        final File output = tempFolder.resolve("buffer_size_target.txt").toFile();
        IOUtil.write("KEEP", output);

        assertThrows(IllegalArgumentException.class, () -> IOUtil.newBufferedOutputStream(output, 0));
        assertEquals("KEEP", IOUtil.readAllToString(output));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.newBufferedInputStream(output, 0));

        try (FileReader reader = IOUtil.newFileReader(output, null)) {
            assertEquals("KEEP", IOUtil.readAllToString(reader));
        }

        try (Writer writer = IOUtil.newFileWriter(output, null)) {
            writer.write("UTF-8");
        }
        assertEquals("UTF-8", IOUtil.readAllToString(output));

        try (java.io.BufferedReader reader = IOUtil.newBufferedReader(output.toPath(), null)) {
            assertEquals("UTF-8", reader.readLine());
        }
    }

    @Test
    public void testFreeDiskSpaceKb_Default() {
        long freeSpace = IOUtil.freeDiskSpaceInKB();

        assertTrue(freeSpace > 0);
    }

    @Test
    public void testFreeDiskSpaceKb_WithPath() throws Exception {
        String path = tempFolder.toFile().getAbsolutePath();
        long freeSpace = IOUtil.freeDiskSpaceInKB(path);

        assertTrue(freeSpace > 0);
    }

    @Test
    public void testFreeDiskSpaceKb_WithPathAndTimeout() throws Exception {
        String path = tempFolder.toFile().getAbsolutePath();
        long freeSpace = IOUtil.freeDiskSpaceInKB(path, 5000);

        assertTrue(freeSpace > 0);
    }

    @Test
    public void testFreeDiskSpaceKb_WithTimeout() {
        long freeSpace = IOUtil.freeDiskSpaceInKB(5000);

        assertTrue(freeSpace > 0);
    }

    @Test
    public void testGZIPCompressDecompress() throws Exception {
        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
        try (java.util.zip.GZIPOutputStream gzipOut = IOUtil.newGZIPOutputStream(baos, 8192)) {
            gzipOut.write(MULTILINE_CONTENT.getBytes(UTF_8));
        }

        try (InputStream is = new ByteArrayInputStream(baos.toByteArray());
             java.util.zip.GZIPInputStream gzipIn = IOUtil.newGZIPInputStream(is, 8192)) {
            byte[] buffer = new byte[1024];
            int bytesRead = gzipIn.read(buffer);
            assertEquals(MULTILINE_CONTENT, new String(buffer, 0, bytesRead, UTF_8));
        }
    }

    @Test
    public void testLineOperations_FirstLastAndIndex() throws IOException {
        File multilineFile = Files.createTempFile(tempFolder, "multiline", ".txt").toFile();
        Files.write(multilineFile.toPath(), "First\nSecond\nThird\nFourth\nFifth".getBytes(UTF_8));

        String first = IOUtil.readFirstLine(multilineFile);
        assertEquals("First", first);

        String last = IOUtil.readLastLine(multilineFile);
        assertEquals("Fifth", last);

        String third = IOUtil.readLine(multilineFile, 2);
        assertEquals("Third", third);
    }

    @Test
    public void testLineOperations_PartialRead() throws IOException {
        File multilineFile = Files.createTempFile(tempFolder, "multiline", ".txt").toFile();
        Files.write(multilineFile.toPath(), "Line0\nLine1\nLine2\nLine3\nLine4\nLine5".getBytes(UTF_8));

        java.util.List<String> lines = IOUtil.readLines(multilineFile, 2, 3);
        assertEquals(3, lines.size());
        assertEquals("Line2", lines.get(0));
        assertEquals("Line3", lines.get(1));
        assertEquals("Line4", lines.get(2));
    }

    @Test
    public void testLineRoundTrip_WriteAndRead() throws IOException {
        File outputFile = Files.createTempFile(tempFolder, "roundtrip", ".txt").toFile();
        java.util.List<String> originalLines = java.util.Arrays.asList("First", "Second", "Third");

        IOUtil.writeLines(originalLines, outputFile);
        java.util.List<String> readLines = IOUtil.readAllLines(outputFile);

        assertEquals(originalLines.size(), readLines.size());
        assertEquals("First", readLines.get(0));
        assertEquals("Second", readLines.get(1));
        assertEquals("Third", readLines.get(2));
    }

    @Test
    public void testLineWritersAndAppendersHonourAnExplicitCharset() throws IOException {
        // writeLine/writeLines gained the Charset overloads that appendLine/appendLines already had, so the two
        // families are now mirror images. Latin-1 makes the charset observable: "é" is one byte there and two in
        // UTF-8.
        final java.nio.charset.Charset latin1 = java.nio.charset.StandardCharsets.ISO_8859_1;
        final byte[] cafeLatin1 = { 'c', 'a', 'f', (byte) 0xE9, '\n' };

        final File file = new File(tempFolder.toFile(), "charset-writers.txt");

        IOUtil.writeLine("café", latin1, file);
        assertArrayEquals(cafeLatin1, IOUtil.readAllBytes(file));

        // Each write REPLACES, so the file holds only the latest content - never appended to.
        IOUtil.writeLines(CommonUtil.asList("café"), latin1, file);
        assertArrayEquals(cafeLatin1, IOUtil.readAllBytes(file));

        IOUtil.writeLines(CommonUtil.asList("café").iterator(), latin1, file);
        assertArrayEquals(cafeLatin1, IOUtil.readAllBytes(file));

        // ...and an empty source still truncates, matching every other write to a File.
        IOUtil.writeLines(CommonUtil.<String> emptyList(), latin1, file);
        assertEquals(0, file.length());

        // appendLines(Iterator, ..) is the new mirror of writeLines(Iterator, ..): it never truncates.
        final File log = new File(tempFolder.toFile(), "charset-appends.txt");
        IOUtil.appendLines(CommonUtil.asList("a", "b").iterator(), log);
        IOUtil.appendLines(CommonUtil.asList("café").iterator(), latin1, log);

        final byte[] expected = { 'a', '\n', 'b', '\n', 'c', 'a', 'f', (byte) 0xE9, '\n' };
        assertArrayEquals(expected, IOUtil.readAllBytes(log));

        // An empty or null iterator appends nothing but still creates a missing file - and never truncates.
        // The cast is required: appendLines(null, ..) is ambiguous now that both an Iterable and an Iterator
        // overload exist at this arity, exactly as writeLines(null, ..) already was.
        IOUtil.appendLines(CommonUtil.<String> emptyList().iterator(), log);
        IOUtil.appendLines((Iterator<String>) null, latin1, log);
        assertArrayEquals(expected, IOUtil.readAllBytes(log));

        final File created = new File(tempFolder.toFile(), "created-by-append/nested.txt");
        IOUtil.appendLines(CommonUtil.<String> emptyList().iterator(), created);
        assertTrue(created.exists());
        assertEquals(0, created.length());

        // A null charset means the default, not a NullPointerException.
        IOUtil.writeLine("hi", null, file);
        assertEquals("hi\n", IOUtil.readAllToString(file));
    }

    // listDirectories

    @Test
    public void testListDirectories_EmptyDirectory() throws Exception {
        File emptyDir = Files.createTempDirectory(tempFolder, "empty-for-dirs").toFile();

        java.util.List<File> dirs = IOUtil.listDirectories(emptyDir);

        assertNotNull(dirs);
        assertEquals(0, dirs.size());
    }

    @Test
    public void testListDirectories_NonExistingDirectory() throws Exception {
        File nonExistent = new File(tempFolder.toFile(), "nonexistent_listdir");
        java.util.List<File> dirs = IOUtil.listDirectories(nonExistent);
        assertNotNull(dirs);
        assertTrue(dirs.isEmpty());
    }

    @Test
    public void testListDirectories_NonRecursive() throws Exception {
        File dir = Files.createTempDirectory(tempFolder, "list-dirs").toFile();
        File subDir1 = new File(dir, "subdir1");
        File subDir2 = new File(dir, "subdir2");
        subDir1.mkdir();
        subDir2.mkdir();

        File file1 = new File(dir, "file1.txt");
        Files.write(file1.toPath(), "Content".getBytes(UTF_8));

        java.util.List<File> dirs = IOUtil.listDirectories(dir);

        assertNotNull(dirs);
        assertEquals(2, dirs.size());
        for (File d : dirs) {
            assertTrue(d.isDirectory());
        }
    }

    @Test
    public void testListDirectories_NullPath() throws Exception {
        java.util.List<File> dirs = IOUtil.listDirectories(null);
        assertNotNull(dirs);
        assertTrue(dirs.isEmpty());
    }

    @Test
    public void testListDirectories_Recursive() throws Exception {
        File dir = Files.createTempDirectory(tempFolder, "list-dirs-rec").toFile();
        File subDir1 = new File(dir, "level1");
        subDir1.mkdir();
        File subDir2 = new File(subDir1, "level2");
        subDir2.mkdir();

        java.util.List<File> dirs = IOUtil.listDirectories(dir, true);

        assertNotNull(dirs);
        assertTrue(dirs.size() >= 2);
        for (File d : dirs) {
            assertTrue(d.isDirectory());
        }
    }

    // listFiles

    @Test
    public void testListFiles_DeepNesting() throws Exception {
        File root = Files.createTempDirectory(tempFolder, "deep").toFile();
        File current = root;

        for (int i = 0; i < 5; i++) {
            current = new File(current, "level" + i);
            current.mkdir();
            File file = new File(current, "file" + i + ".txt");
            Files.write(file.toPath(), ("Content " + i).getBytes(UTF_8));
        }

        java.util.List<File> files = IOUtil.listFiles(root, true, true);

        assertNotNull(files);
        assertTrue(files.size() >= 5);
    }

    @Test
    public void testListFiles_EmptyDirectory() throws Exception {
        File emptyDir = Files.createTempDirectory(tempFolder, "empty-dir").toFile();

        java.util.List<File> files = IOUtil.listFiles(emptyDir);

        assertNotNull(files);
        assertEquals(0, files.size());
    }

    @Test
    public void testListFiles_ExcludeDirectories() throws Exception {
        File dir = Files.createTempDirectory(tempFolder, "exclude-dirs").toFile();
        File subDir = new File(dir, "subdir");
        subDir.mkdir();

        File file1 = new File(dir, "file1.txt");
        Files.write(file1.toPath(), "Content1".getBytes(UTF_8));

        java.util.List<File> files = IOUtil.listFiles(dir, true, true);

        assertNotNull(files);
        for (File f : files) {
            assertTrue(f.isFile());
        }
    }

    @Test
    public void testListFiles_NonExistingDirectory() throws Exception {
        File nonExistent = new File(tempFolder.toFile(), "nonexistent_list_dir");
        java.util.List<File> files = IOUtil.listFiles(nonExistent);
        assertNotNull(files);
        assertTrue(files.isEmpty());
    }

    @Test
    public void testListFiles_NonRecursive() throws Exception {
        File dir = Files.createTempDirectory(tempFolder, "list-files").toFile();
        File file1 = new File(dir, "file1.txt");
        File file2 = new File(dir, "file2.txt");
        Files.write(file1.toPath(), "Content1".getBytes(UTF_8));
        Files.write(file2.toPath(), "Content2".getBytes(UTF_8));

        java.util.List<File> files = IOUtil.listFiles(dir);

        assertNotNull(files);
        assertEquals(2, files.size());
    }

    @Test
    public void testListFiles_nullParentReturnsEmptyNotNpe() {
        java.util.List<File> files = IOUtil.listFiles(null, true, false);
        assertNotNull(files);
        assertTrue(files.isEmpty());
    }

    @Test
    public void testListFiles_NullPath() throws Exception {
        java.util.List<File> files = IOUtil.listFiles(null);
        assertNotNull(files);
        assertTrue(files.isEmpty());
    }

    @Test
    public void testListFiles_Recursive() throws Exception {
        File dir = Files.createTempDirectory(tempFolder, "list-recursive").toFile();
        File subDir = new File(dir, "subdir");
        subDir.mkdir();

        File file1 = new File(dir, "file1.txt");
        File file2 = new File(subDir, "file2.txt");
        Files.write(file1.toPath(), "Content1".getBytes(UTF_8));
        Files.write(file2.toPath(), "Content2".getBytes(UTF_8));

        java.util.List<File> files = IOUtil.listFiles(dir, true, false);

        assertNotNull(files);
        assertTrue(files.size() >= 2);
    }

    @Test
    public void testListFiles_recursive_doesNotFollowSymlinkCycle() throws Exception {
        File root = Files.createTempDirectory(tempFolder, "symlink-cycle").toFile();
        File sub = new File(root, "sub");
        assertTrue(sub.mkdir());
        Files.write(new File(sub, "leaf.txt").toPath(), "leaf".getBytes(UTF_8));

        // sub/loop -> root  (cycle: root/sub/loop/sub/loop/sub/...)
        Path loop = sub.toPath().resolve("loop");
        assumeTrue(trySymlink(loop, root.toPath()), SYMLINK_UNSUPPORTED);

        // Must complete (no StackOverflowError / no hang).
        java.util.List<File> files = IOUtil.listFiles(root, true, false);
        assertNotNull(files);
        // The symlink itself is reported, but its contents are NOT recursed into.
        // Therefore "leaf.txt" should appear at most twice (real file, possibly via the link).
        long leafCount = files.stream().filter(f -> "leaf.txt".equals(f.getName())).count();
        assertTrue(leafCount <= 2, "leaf.txt appeared " + leafCount + " times — symlink was followed recursively");
    }

    @Test
    public void testListFiles_RecursiveWithFilter() throws Exception {
        File dir = Files.createTempDirectory(tempFolder, "recursive-filter-test").toFile();
        File subDir = new File(dir, "sub");
        subDir.mkdir();
        File txtFile = new File(dir, "top.txt");
        File csvFile = new File(dir, "top.csv");
        File subTxtFile = new File(subDir, "nested.txt");
        Files.write(txtFile.toPath(), "txt".getBytes(UTF_8));
        Files.write(csvFile.toPath(), "csv".getBytes(UTF_8));
        Files.write(subTxtFile.toPath(), "nested".getBytes(UTF_8));

        java.util.List<File> files = IOUtil.listFiles(dir, true, (parent, f) -> f.getName().endsWith(".txt"));
        assertNotNull(files);
        assertEquals(2, files.size());
    }

    @Test
    public void testListFiles_WithFilter() throws Exception {
        File dir = Files.createTempDirectory(tempFolder, "filter-files").toFile();
        File txtFile = new File(dir, "file1.txt");
        File csvFile = new File(dir, "file2.csv");
        Files.write(txtFile.toPath(), "Text content".getBytes(UTF_8));
        Files.write(csvFile.toPath(), "CSV content".getBytes(UTF_8));

        java.util.List<File> files = IOUtil.listFiles(dir, false, (parent, f) -> f.getName().endsWith(".txt"));

        assertNotNull(files);
        assertEquals(1, files.size());
        assertTrue(files.get(0).getName().endsWith(".txt"));
    }

    @Test
    public void testLZ4BlockCompressDecompress() throws Exception {
        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
        try (LZ4BlockOutputStream lz4Out = IOUtil.newLZ4BlockOutputStream(baos, 8192)) {
            lz4Out.write(MULTILINE_CONTENT.getBytes(UTF_8));
        }

        try (InputStream is = new ByteArrayInputStream(baos.toByteArray());
             LZ4BlockInputStream lz4In = IOUtil.newLZ4BlockInputStream(is)) {
            byte[] buffer = new byte[1024];
            int bytesRead = lz4In.read(buffer);
            assertEquals(MULTILINE_CONTENT, new String(buffer, 0, bytesRead, UTF_8));
        }
    }

    // map

    @Test
    public void testMap_DefaultMode() throws IOException {
        File mapFile = Files.createTempFile(tempFolder, "map", ".bin").toFile();
        byte[] data = "Memory mapped file".getBytes(UTF_8);
        Files.write(mapFile.toPath(), data);

        java.nio.MappedByteBuffer buffer = IOUtil.map(mapFile);

        assertNotNull(buffer);
        assertEquals(data.length, buffer.remaining());

        byte[] read = new byte[data.length];
        buffer.get(read);
        assertArrayEquals(data, read);

        unmap(buffer);
    }

    @Test
    public void testMap_EmptyFile() throws IOException {
        File mapFile = Files.createTempFile(tempFolder, "map", ".bin").toFile();

        java.nio.MappedByteBuffer buffer = IOUtil.map(mapFile, java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, 0);

        assertNotNull(buffer);
        assertEquals(0, buffer.remaining());
    }

    @Test
    public void testMap_LargeFile() throws IOException {
        File mapFile = Files.createTempFile(tempFolder, "map", ".bin").toFile();
        byte[] largeData = new byte[10000];
        for (int i = 0; i < largeData.length; i++) {
            largeData[i] = (byte) (i % 256);
        }
        Files.write(mapFile.toPath(), largeData);

        java.nio.MappedByteBuffer buffer = IOUtil.map(mapFile);

        assertNotNull(buffer);
        assertEquals(largeData.length, buffer.remaining());

        unmap(buffer);
    }

    @Test
    public void testMap_NonexistentFile() {
        File nonexistent = new File(tempFolder.toFile(), "nonexistent.bin");

        // A missing source is a FileNotFoundException wrapped in UncheckedIOException, per the class contract -
        // and the whole map(..) family agrees on that, whichever overload is called.
        assertThrows(UncheckedIOException.class, () -> IOUtil.map(nonexistent));
        assertThrows(UncheckedIOException.class, () -> IOUtil.map(nonexistent, java.nio.channels.FileChannel.MapMode.READ_ONLY));
        assertThrows(UncheckedIOException.class, () -> IOUtil.map(nonexistent, java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, 4));

        // The whole-file overloads never create the file, not even for READ_WRITE: there would be nothing to map.
        assertThrows(UncheckedIOException.class, () -> IOUtil.map(nonexistent, java.nio.channels.FileChannel.MapMode.READ_WRITE));
        assertFalse(nonexistent.exists());

        // Only the explicitly-sized overload creates and extends a missing file, as its javadoc promises.
        File created = new File(tempFolder.toFile(), "created-by-map.bin");
        unmap(IOUtil.map(created, java.nio.channels.FileChannel.MapMode.READ_WRITE, 0, 8));
        assertTrue(created.exists());
        assertEquals(8, created.length());

        // A null argument is still a bad argument, not an I/O failure.
        assertThrows(IllegalArgumentException.class, () -> IOUtil.map(null));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.map(nonexistent, null));
    }

    @Test
    public void testMap_ReadOnlyMode() throws IOException {
        File mapFile = Files.createTempFile(tempFolder, "map", ".bin").toFile();
        byte[] data = "Read only mapping".getBytes(UTF_8);
        Files.write(mapFile.toPath(), data);

        java.nio.MappedByteBuffer buffer = IOUtil.map(mapFile, java.nio.channels.FileChannel.MapMode.READ_ONLY);

        assertNotNull(buffer);
        assertTrue(buffer.isReadOnly());
        assertEquals(data.length, buffer.remaining());
        unmap(buffer);
    }

    @Test
    public void testMap_ReadWriteMode() throws IOException {
        File mapFile = Files.createTempFile(tempFolder, "map", ".bin").toFile();
        byte[] data = "Read write mapping".getBytes(UTF_8);
        Files.write(mapFile.toPath(), data);

        java.nio.MappedByteBuffer buffer = IOUtil.map(mapFile, java.nio.channels.FileChannel.MapMode.READ_WRITE);

        assertNotNull(buffer);
        assertEquals(data.length, buffer.remaining());

        buffer.put(0, (byte) 'X');
        buffer.force();

        unmap(buffer);
    }

    @Test
    public void testMap_ReturnsUsableBufferAfterFileHandleClosed() throws IOException {
        // Deliberately NOT under @TempDir: on Windows a MappedByteBuffer keeps the file locked until the
        // mapping is released by the garbage collector, which would break the temp-directory cleanup.
        final File file = File.createTempFile("map-src", ".bin");
        file.deleteOnExit();

        try {
            Files.write(file.toPath(), "mapped-content".getBytes(UTF_8));

            final MappedByteBuffer buffer = IOUtil.map(file);
            final byte[] read = new byte[(int) file.length()];
            buffer.get(read);

            assertEquals("mapped-content", new String(read, UTF_8));
        } finally {
            file.delete(); // best effort: fails while the mapping is still held, hence deleteOnExit above
        }
    }

    @Test
    public void testMap_WithOffsetAndCount() throws IOException {
        File mapFile = Files.createTempFile(tempFolder, "map", ".bin").toFile();
        byte[] data = "0123456789ABCDEFGHIJ".getBytes(UTF_8);
        Files.write(mapFile.toPath(), data);

        java.nio.MappedByteBuffer buffer = IOUtil.map(mapFile, java.nio.channels.FileChannel.MapMode.READ_ONLY, 5, 10);

        assertNotNull(buffer);
        assertEquals(10, buffer.remaining());

        byte[] read = new byte[10];
        buffer.get(read);
        assertEquals("56789ABCDE", new String(read, UTF_8));

        unmap(buffer);
    }

    @Test
    public void testMapRejectsADirectoryAsABadArgument() throws IOException {
        // The class contract splits the two failures: a path that does not exist is FileNotFoundException
        // (wrapped, since map is unchecked), while a path that exists but is the WRONG KIND is
        // IllegalArgumentException. Left to RandomAccessFile a directory surfaced as an UncheckedIOException
        // whose text is platform-dependent - "Access is denied" on Windows, "Is a directory" on Unix.
        final File directory = Files.createDirectory(tempFolder.resolve("map-a-directory")).toFile();

        assertThrows(IllegalArgumentException.class, () -> IOUtil.map(directory));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.map(directory, java.nio.channels.FileChannel.MapMode.READ_ONLY));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.map(directory, java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, 4));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.map(directory, java.nio.channels.FileChannel.MapMode.READ_WRITE, 0, 4));

        // The not-found case is unchanged, and a real file still maps.
        assertThrows(UncheckedIOException.class, () -> IOUtil.map(new File(tempFolder.toFile(), "no-such-file.bin")));

        final File file = new File(tempFolder.toFile(), "mappable.bin");
        IOUtil.write("abcd", file);

        final java.nio.MappedByteBuffer buffer = IOUtil.map(file);
        assertEquals(4, buffer.remaining());
        // A live mapping keeps a Windows file lock, which would break @TempDir cleanup.
        unmap(buffer);

        // MapMode has THREE values, not two. PRIVATE is copy-on-write and still needs write access, so it opens
        // the file exactly as READ_WRITE does - which means the whole-file overloads must refuse to create a
        // missing file for it, while the explicitly-sized one creates it.
        final File missingPrivate = new File(tempFolder.toFile(), "private-missing.bin");
        assertThrows(UncheckedIOException.class, () -> IOUtil.map(missingPrivate, java.nio.channels.FileChannel.MapMode.PRIVATE));
        assertFalse(missingPrivate.exists(), "the whole-file overloads never create the file");
        assertThrows(IllegalArgumentException.class, () -> IOUtil.map(directory, java.nio.channels.FileChannel.MapMode.PRIVATE));

        final File createdByPrivate = new File(tempFolder.toFile(), "private-created.bin");
        unmap(IOUtil.map(createdByPrivate, java.nio.channels.FileChannel.MapMode.PRIVATE, 0, 8));
        assertTrue(createdByPrivate.exists());
        assertEquals(8, createdByPrivate.length());
    }

    @Test
    public void testMaxMemoryInMb_isPositive() {
        assertTrue(IOUtil.MAX_MEMORY_IN_MB > 0, "MAX_MEMORY_IN_MB must never be negative: " + IOUtil.MAX_MEMORY_IN_MB);
    }

    // merge

    @Test
    public void testMerge_Collection() throws Exception {
        File file1 = Files.createTempFile(tempFolder, "merge-c1", ".txt").toFile();
        File file2 = Files.createTempFile(tempFolder, "merge-c2", ".txt").toFile();

        Files.write(file1.toPath(), "First".getBytes(UTF_8));
        Files.write(file2.toPath(), "Second".getBytes(UTF_8));

        java.util.List<File> sourceFiles = java.util.Arrays.asList(file1, file2);
        File destFile = Files.createTempFile(tempFolder, "merged-collection", ".txt").toFile();

        long totalBytes = IOUtil.merge(sourceFiles, destFile);

        assertTrue(totalBytes > 0);
        String merged = IOUtil.readAllToString(destFile);
        assertEquals("FirstSecond", merged);
    }

    @Test
    public void testMerge_destAmongSources_isRejectedWithoutDataLoss() throws IOException {
        // Regression: merge(...) truncates destFile up front (newFileOutputStream), so a source
        // that is the same file as the destination was silently wiped (or read back the freshly
        // merged bytes) instead of being merged. It must be rejected before the destination is opened.
        final File other = Files.createTempFile(tempFolder, "mergeSrc", ".txt").toFile();
        IOUtil.write("other-content", other);
        final long originalLen = tempFile.length();
        assertTrue(originalLen > 0);
        assertThrows(IllegalArgumentException.class, () -> IOUtil.merge(CommonUtil.asList(tempFile), new byte[0], tempFile));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.merge(CommonUtil.asList(other, tempFile), new byte[0], tempFile));
        assertEquals(originalLen, tempFile.length());
        assertEquals(TEST_CONTENT, IOUtil.readAllToString(tempFile));
    }

    @Test
    public void testMerge_EmptyFiles() throws Exception {
        File file1 = Files.createTempFile(tempFolder, "empty1", ".txt").toFile();
        File file2 = Files.createTempFile(tempFolder, "empty2", ".txt").toFile();

        File[] sourceFiles = { file1, file2 };
        File destFile = Files.createTempFile(tempFolder, "merged-empty", ".txt").toFile();

        long totalBytes = IOUtil.merge(sourceFiles, destFile);

        assertEquals(0, totalBytes);
    }

    @Test
    public void testMerge_FileArray() throws Exception {
        File file1 = Files.createTempFile(tempFolder, "merge1", ".txt").toFile();
        File file2 = Files.createTempFile(tempFolder, "merge2", ".txt").toFile();
        File file3 = Files.createTempFile(tempFolder, "merge3", ".txt").toFile();

        Files.write(file1.toPath(), "Part1".getBytes(UTF_8));
        Files.write(file2.toPath(), "Part2".getBytes(UTF_8));
        Files.write(file3.toPath(), "Part3".getBytes(UTF_8));

        File[] sourceFiles = { file1, file2, file3 };
        File destFile = Files.createTempFile(tempFolder, "merged", ".txt").toFile();

        long totalBytes = IOUtil.merge(sourceFiles, destFile);

        assertTrue(totalBytes > 0);
        String merged = IOUtil.readAllToString(destFile);
        assertEquals("Part1Part2Part3", merged);
    }

    @Test
    public void testMerge_LargeFiles() throws Exception {
        File file1 = Files.createTempFile(tempFolder, "large-merge1", ".txt").toFile();
        File file2 = Files.createTempFile(tempFolder, "large-merge2", ".txt").toFile();

        StringBuilder content = new StringBuilder();
        for (int i = 0; i < 1000; i++) {
            content.append("Line ").append(i).append("\n");
        }

        Files.write(file1.toPath(), content.toString().getBytes(UTF_8));
        Files.write(file2.toPath(), content.toString().getBytes(UTF_8));

        File[] sourceFiles = { file1, file2 };
        File destFile = Files.createTempFile(tempFolder, "large-merged", ".txt").toFile();

        long totalBytes = IOUtil.merge(sourceFiles, destFile);

        assertTrue(totalBytes > 0);
        assertEquals(file1.length() + file2.length(), totalBytes);
    }

    @Test
    public void testMerge_NonExistentSource_DoesNotTruncateExistingDest() throws Exception {
        File okSource = Files.createTempFile(tempFolder, "merge-ok", ".txt").toFile();
        Files.write(okSource.toPath(), "ok".getBytes(UTF_8));
        File missingSource = new File(tempFolder.toFile(), "missing-merge-source.txt");

        File destFile = Files.createTempFile(tempFolder, "merged-existing", ".txt").toFile();
        Files.write(destFile.toPath(), "precious existing content".getBytes(UTF_8));

        // merge is checked now, like its split/splitBySize counterparts.
        assertThrows(java.io.FileNotFoundException.class, () -> IOUtil.merge(java.util.Arrays.asList(okSource, missingSource), destFile));

        // The existing destination file must not be truncated when any source is invalid.
        assertEquals("precious existing content", new String(Files.readAllBytes(destFile.toPath()), UTF_8));
    }

    @Test
    public void testMerge_SingleFile() throws Exception {
        File file1 = Files.createTempFile(tempFolder, "single", ".txt").toFile();
        Files.write(file1.toPath(), "OnlyOne".getBytes(UTF_8));

        File[] sourceFiles = { file1 };
        File destFile = Files.createTempFile(tempFolder, "merged-single", ".txt").toFile();

        long totalBytes = IOUtil.merge(sourceFiles, destFile);

        assertTrue(totalBytes > 0);
        assertEquals("OnlyOne", IOUtil.readAllToString(destFile));
    }

    @Test
    public void testMerge_WithDelimiter() throws Exception {
        File file1 = Files.createTempFile(tempFolder, "delim1", ".txt").toFile();
        File file2 = Files.createTempFile(tempFolder, "delim2", ".txt").toFile();

        Files.write(file1.toPath(), "Line1".getBytes(UTF_8));
        Files.write(file2.toPath(), "Line2".getBytes(UTF_8));

        java.util.List<File> sourceFiles = java.util.Arrays.asList(file1, file2);
        File destFile = Files.createTempFile(tempFolder, "merged-delim", ".txt").toFile();

        byte[] delimiter = "\n".getBytes(UTF_8);
        long totalBytes = IOUtil.merge(sourceFiles, delimiter, destFile);

        assertTrue(totalBytes > 0);
        String merged = IOUtil.readAllToString(destFile);
        assertEquals("Line1\nLine2", merged);
    }

    @Test
    public void testMissingFileIsNeverNewer() throws IOException {
        File missing = tempFolder.resolve("missing-file.txt").toFile();
        File existingReference = Files.createFile(tempFolder.resolve("before-epoch-reference.txt")).toFile();
        File beforeEpochReference = new File(existingReference.getPath()) {
            private static final long serialVersionUID = 1L;

            @Override
            public long lastModified() {
                return -1;
            }
        };

        // A file that does not exist is neither newer nor older, even against a pre-epoch reference time.
        assertFalse(IOUtil.isFileNewer(missing, new java.util.Date(-1)));
        assertFalse(IOUtil.isFileOlder(missing, new java.util.Date(-1)));
        assertFalse(IOUtil.isFileNewer(missing, beforeEpochReference));
        assertFalse(IOUtil.isFileOlder(missing, beforeEpochReference));
    }

    @Test
    public void testMissingReferenceIsRejected() throws IOException {
        File existing = Files.createFile(tempFolder.resolve("reference-subject.txt")).toFile();
        File missingReference = tempFolder.resolve("no-such-reference.txt").toFile();

        // File.lastModified() reports 0 for an absent file, so without a guard every existing file would silently
        // test as "newer than" a reference that was never created. Rejected as a bad argument instead, matching
        // Apache Commons-IO.
        assertThrows(IllegalArgumentException.class, () -> IOUtil.isFileNewer(existing, missingReference));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.isFileOlder(existing, missingReference));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.isFileNewer(existing, (File) null));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.isFileOlder(existing, (File) null));

        // A Date reference has no existence to check, so it is unaffected.
        assertFalse(IOUtil.isFileNewer(existing, new java.util.Date(Long.MAX_VALUE)));
    }

    // mkdirIfNotExists

    @Test
    public void testMkdirIfNotExists_ExistingDirectory() throws Exception {
        File dir = Files.createTempDirectory(tempFolder, "existing_dir").toFile();
        assertTrue(dir.exists());

        boolean result = IOUtil.mkdirIfNotExists(dir);

        assertTrue(!result);
        assertTrue(dir.exists());
    }

    @Test
    public void testMkdirIfNotExists_ExistingFile() throws Exception {
        File file = Files.createTempFile(tempFolder, "file", ".txt").toFile();
        assertTrue(file.exists());
        assertTrue(!file.isDirectory());

        boolean result = IOUtil.mkdirIfNotExists(file);

        assertTrue(!result);
    }

    @Test
    public void testMkdirIfNotExists_NewDirectory() throws Exception {
        File dir = new File(tempFolder.toFile(), "new_dir");
        assertTrue(!dir.exists());

        boolean result = IOUtil.mkdirIfNotExists(dir);

        assertTrue(result);
        assertTrue(dir.exists());
        assertTrue(dir.isDirectory());
    }

    @Test
    public void testMkdirIfNotExistsRejectsNull() throws IOException {
        // A null path is a programming error and is reported as IllegalArgumentException, like every other
        // null-path argument in this class - not as a bare NullPointerException from File.isDirectory().
        assertThrows(IllegalArgumentException.class, () -> IOUtil.mkdirIfNotExists(null));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.mkdirsIfNotExists(null));

        final File dir = new File(tempFolder.toFile(), "made-once");
        assertTrue(IOUtil.mkdirIfNotExists(dir));
        assertTrue(dir.isDirectory());
        assertFalse(IOUtil.mkdirIfNotExists(dir), "already existing is reported as false, not as an error");

        final File nested = new File(tempFolder.toFile(), "made/deeply/nested");
        assertTrue(IOUtil.mkdirsIfNotExists(nested));
        assertTrue(nested.isDirectory());
    }

    // mkdirsIfNotExists

    @Test
    public void testMkdirsIfNotExists_ExistingDirectory() throws Exception {
        File dir = Files.createTempDirectory(tempFolder, "existing_dirs").toFile();
        assertTrue(dir.exists());

        boolean result = IOUtil.mkdirsIfNotExists(dir);

        assertTrue(!result);
        assertTrue(dir.exists());
    }

    @Test
    public void testMkdirsIfNotExists_NewDirectoryHierarchy() throws Exception {
        File dir = new File(tempFolder.toFile(), "parent/child/grandchild");
        assertTrue(!dir.exists());

        boolean result = IOUtil.mkdirsIfNotExists(dir);

        assertTrue(result);
        assertTrue(dir.exists());
        assertTrue(dir.isDirectory());
    }

    @Test
    public void testMkdirsIfNotExists_SingleDirectory() throws Exception {
        File dir = new File(tempFolder.toFile(), "single_dir");
        assertTrue(!dir.exists());

        boolean result = IOUtil.mkdirsIfNotExists(dir);

        assertTrue(result);
        assertTrue(dir.exists());
    }

    /**
     * C-001: the deprecated {@code move(File, File, CopyOption...)} javadoc claimed {@code IllegalArgumentException}
     * for a missing source; the code has always thrown {@code FileNotFoundException}, like its two-argument twin
     * and like {@code moveToDirectory}. The javadoc was corrected, and this pins the behaviour it now describes.
     */
    @Test
    public void testMove_MissingSourceIsFileNotFound() throws Exception {
        final File missing = tempFolder.resolve("c001-missing.txt").toFile();
        final File destination = tempFolder.resolve("c001-dest").toFile();

        assertThrows(java.io.FileNotFoundException.class, () -> IOUtil.move(missing, destination));
        assertThrows(java.io.FileNotFoundException.class, () -> IOUtil.move(missing, destination, java.nio.file.StandardCopyOption.REPLACE_EXISTING));
    }

    @Test
    public void testMove_PathToPath() throws Exception {
        File srcFile = Files.createTempFile(tempFolder, "move_src", ".txt").toFile();
        Files.write(srcFile.toPath(), "Path move content".getBytes());

        Path target = tempFolder.resolve("moved_file.txt");

        Path result = IOUtil.move(srcFile.toPath(), target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);

        assertNotNull(result);
        assertTrue(Files.exists(target));
        assertTrue(!Files.exists(srcFile.toPath()));
    }

    @Test
    public void testMove_FileToDirectory() throws Exception {
        File srcFile = Files.createTempFile(tempFolder, "move_src", ".txt").toFile();
        Files.write(srcFile.toPath(), "Move content".getBytes());

        File destDir = Files.createTempDirectory(tempFolder, "move_dest").toFile();

        IOUtil.moveToDirectory(srcFile, destDir);

        File movedFile = new File(destDir, srcFile.getName());
        assertTrue(movedFile.exists());
        assertTrue(!srcFile.exists());
        assertEquals("Move content", IOUtil.readAllToString(movedFile));
    }

    @Test
    public void testMove_FileToDirectoryWithOptions() throws Exception {
        File srcFile = Files.createTempFile(tempFolder, "move_src", ".txt").toFile();
        Files.write(srcFile.toPath(), "Move content with options".getBytes());

        File destDir = Files.createTempDirectory(tempFolder, "move_dest").toFile();

        IOUtil.moveToDirectory(srcFile, destDir, java.nio.file.StandardCopyOption.REPLACE_EXISTING);

        File movedFile = new File(destDir, srcFile.getName());
        assertTrue(movedFile.exists());
        assertTrue(!srcFile.exists());
    }

    @Test
    public void testMutatingOperationsStayChecked() throws Exception {
        // Inverse pairs must agree, so a round trip needs one catch rather than two shapes.
        final File missing = new File(tempFolder.toFile(), "no-such-source.bin");
        final File target = new File(tempFolder.toFile(), "round-trip-target.zip");

        assertThrows(IOException.class, () -> IOUtil.zip(missing, target));
        assertThrows(IOException.class, () -> IOUtil.unzip(missing, tempFolder.toFile()));
        assertThrows(IOException.class, () -> IOUtil.merge(new File[] { missing }, target));
        assertThrows(IOException.class, () -> IOUtil.split(missing, 2, tempFolder.toFile()));
        assertThrows(IOException.class, () -> IOUtil.splitBySize(missing, 2, tempFolder.toFile()));
    }

    /**
     * C-033: the {@code String}-taking and size-taking {@code newXxx} factories reject a directory with
     * {@code IllegalArgumentException} exactly as their {@code File} twins do; only the twins said so.
     */
    @Test
    public void testNewFileInputStream_RejectsADirectory() {
        final File dir = tempFolder.toFile();

        assertThrows(IllegalArgumentException.class, () -> IOUtil.newFileInputStream(dir.getAbsolutePath()));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.newFileOutputStream(dir.getAbsolutePath()));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.newFileOutputStream(dir.getAbsolutePath(), true));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.newBufferedInputStream(dir, 1024));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.newBufferedOutputStream(dir, 1024));
    }

    @Test
    public void testNullSourceCollectionNeverTouchesTheDestination() throws IOException {
        // Array.asList(null) yields an EMPTY list, so merge((File[]) null, dest) used to mean "merge zero files"
        // - which truncates dest. A null must be a bad argument, and must be rejected before anything opens the
        // destination.
        final File dest = new File(tempFolder.toFile(), "null-source-dest.txt");
        Files.write(dest.toPath(), "PRE-EXISTING".getBytes(UTF_8));

        assertThrows(IllegalArgumentException.class, () -> IOUtil.merge((File[]) null, dest));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.merge((java.util.Collection<File>) null, dest));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.merge(null, new byte[] { ',' }, dest));
        assertEquals("PRE-EXISTING", IOUtil.readAllToString(dest));

        assertThrows(IllegalArgumentException.class, () -> IOUtil.zip((java.util.Collection<File>) null, dest));
        assertEquals("PRE-EXISTING", IOUtil.readAllToString(dest));

        // An EMPTY collection is still a real request to replace the destination with nothing.
        assertEquals(0, IOUtil.merge(java.util.Collections.<File> emptyList(), dest));
        assertTrue(dest.exists());
        assertEquals(0, dest.length());
    }

    @Test
    public void testNullStreamAndReaderSourcesDoNotTouchTargets() throws Exception {
        final File byteTarget = tempFolder.resolve("null_stream_target.txt").toFile();
        IOUtil.write("KEEP", byteTarget);
        assertThrows(IllegalArgumentException.class, () -> IOUtil.write((InputStream) null, byteTarget));
        assertEquals("KEEP", IOUtil.readAllToString(byteTarget));

        final File charTarget = tempFolder.resolve("null_reader_target.txt").toFile();
        IOUtil.write("KEEP", charTarget);
        assertThrows(IllegalArgumentException.class, () -> IOUtil.write((Reader) null, charTarget));
        assertEquals("KEEP", IOUtil.readAllToString(charTarget));

        final File appendByteTarget = tempFolder.resolve("null_stream_append.txt").toFile();
        assertThrows(IllegalArgumentException.class, () -> IOUtil.append((InputStream) null, appendByteTarget));
        assertFalse(appendByteTarget.exists());

        final File appendCharTarget = tempFolder.resolve("null_reader_append.txt").toFile();
        assertThrows(IllegalArgumentException.class, () -> IOUtil.append((Reader) null, appendCharTarget));
        assertFalse(appendCharTarget.exists());
    }

    @Test
    public void testOpenFile_CorruptGzipReleasesTheFileHandle() throws IOException {
        // The gzip branch of openFile opens the FileInputStream and only then constructs the GZIPInputStream.
        // When that construction fails the stream must still be closed, or the handle leaks.
        final File corrupt = tempFolder.resolve("corrupt.gz").toFile();
        Files.write(corrupt.toPath(), "not actually gzip".getBytes(UTF_8));

        assertThrows(UncheckedIOException.class, () -> IOUtil.readAllToString(corrupt));

        // On Windows an open handle prevents deletion, so this asserts the handle was released.
        assertTrue(corrupt.delete(), "the file handle must be released when the gzip stream cannot be built");
    }

    @Test
    public void testOpenFile_ZipAndGzipViaReflection() throws Exception {
        java.lang.reflect.Method method = IOUtil.class.getDeclaredMethod("openFile", File.class, Holder.class);
        method.setAccessible(true);

        File gzipFile = Files.createTempFile(tempFolder, "io-util-open", ".gz").toFile();
        try (java.util.zip.GZIPOutputStream out = new java.util.zip.GZIPOutputStream(Files.newOutputStream(gzipFile.toPath()))) {
            out.write("gzip-content".getBytes(UTF_8));
        }

        Holder<java.util.zip.ZipFile> gzipHolder = Holder.of(null);
        try (java.io.InputStream in = (java.io.InputStream) method.invoke(null, gzipFile, gzipHolder)) {
            assertEquals("gzip-content", new String(IOUtil.readAllBytes(in), UTF_8));
            assertNull(gzipHolder.value());
        }

        File zipFile = Files.createTempFile(tempFolder, "io-util-open", ".zip").toFile();
        try (java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(Files.newOutputStream(zipFile.toPath()))) {
            out.putNextEntry(new java.util.zip.ZipEntry("entry.txt"));
            out.write("zip-content".getBytes(UTF_8));
            out.closeEntry();
        }

        Holder<java.util.zip.ZipFile> zipHolder = Holder.of(null);
        try (java.io.InputStream in = (java.io.InputStream) method.invoke(null, zipFile, zipHolder)) {
            assertEquals("zip-content", new String(IOUtil.readAllBytes(in), UTF_8));
            assertNotNull(zipHolder.value());
        } finally {
            IOUtil.close(zipHolder.value());
        }
    }

    // read

    @Test
    public void testBufferRead_PartialContent() throws IOException {
        byte[] byteBuffer = new byte[5];
        int bytesRead = IOUtil.read(tempFile, byteBuffer);
        assertEquals(5, bytesRead);

        char[] charBuffer = new char[5];
        int charsRead = IOUtil.read(tempFile, charBuffer);
        assertEquals(5, charsRead);

        assertEquals(new String(byteBuffer, UTF_8), new String(charBuffer));
    }

    @Test
    public void testLineIterationProcessingWorkersReadSingleReader() throws Exception {
        Thread caller = Thread.currentThread();

        for (int processThreads : new int[] { 0, 2 }) {
            java.util.Set<Thread> readers = java.util.concurrent.ConcurrentHashMap.newKeySet();
            java.util.concurrent.atomic.AtomicInteger processed = new java.util.concurrent.atomic.AtomicInteger();
            Reader source = new java.io.StringReader("one\ntwo\nthree\nfour\n") {
                @Override
                public int read(char[] chars, int offset, int count) throws IOException {
                    readers.add(Thread.currentThread());
                    return super.read(chars, offset, count);
                }
            };

            IOUtil.forEachLine(source, IOUtil.LineIterationOptions.builder().readThreads(0).processThreads(processThreads).build(),
                    line -> processed.incrementAndGet());

            assertEquals(4, processed.get());
            assertFalse(readers.isEmpty());
            assertEquals(processThreads == 0, readers.contains(caller));
            if (processThreads == 0) {
                assertEquals(java.util.Set.of(caller), readers);
            }
        }
    }

    @Test
    public void testString2Reader() throws IOException {
        Reader reader = IOUtil.stringToReader(TEST_CONTENT);
        assertNotNull(reader);
        char[] buffer = new char[TEST_CONTENT.length()];
        int read = reader.read(buffer);
        assertEquals(TEST_CONTENT.length(), read);
        assertEquals(TEST_CONTENT, new String(buffer));
        reader.close();
    }

    @Test
    public void testString2Reader_EmptyString() throws IOException {
        Reader reader = IOUtil.stringToReader("");
        assertNotNull(reader);
        char[] buffer = new char[10];
        int read = reader.read(buffer);
        assertEquals(-1, read);
        reader.close();
    }

    @Test
    public void testString2Reader_MultilineContent() throws IOException {
        Reader reader = IOUtil.stringToReader(MULTILINE_CONTENT);
        assertNotNull(reader);
        char[] buffer = new char[MULTILINE_CONTENT.length()];
        int read = reader.read(buffer);
        assertEquals(MULTILINE_CONTENT.length(), read);
        assertEquals(MULTILINE_CONTENT, new String(buffer));
        reader.close();
    }

    @Test
    public void testString2Reader_NullString() {
        try (Reader reader = IOUtil.stringToReader(null)) {
            char[] buffer = new char[10];
            int read = reader.read(buffer);
            assertEquals(-1, read);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    public void testString2Reader_UnicodeContent() throws IOException {
        Reader reader = IOUtil.stringToReader(UNICODE_CONTENT);
        assertNotNull(reader);
        char[] buffer = new char[UNICODE_CONTENT.length()];
        int read = reader.read(buffer);
        assertEquals(UNICODE_CONTENT.length(), read);
        assertEquals(UNICODE_CONTENT, new String(buffer));
        reader.close();
    }

    /**
     * C-005: a {@code null} {@code InputStream} used to reach {@code newInputStreamReader}, which reports the
     * internal parameter name {@code 'is'}, and only after the offset/count checks - while the byte readers and
     * every {@code Reader} overload report {@code 'source'} first. All three families now agree.
     */
    @Test
    public void testRead_NullInputStreamIsReportedAsSource() {
        for (final org.junit.jupiter.api.function.Executable call : new org.junit.jupiter.api.function.Executable[] {
                () -> IOUtil.readAllChars((InputStream) null), //
                () -> IOUtil.readAllLines((InputStream) null), //
                () -> IOUtil.readChars((InputStream) null, 0, 8), //
                () -> IOUtil.readToString((InputStream) null, 0, 8), //
                () -> IOUtil.readLines((InputStream) null, 0, 8) }) {
            final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, call);
            assertTrue(e.getMessage().contains("source"), "should name the caller's argument, was: " + e.getMessage());
        }

        // the stream is checked BEFORE offset/count, exactly as readBytes(InputStream, long, int) does
        for (final org.junit.jupiter.api.function.Executable call : new org.junit.jupiter.api.function.Executable[] {
                () -> IOUtil.readChars((InputStream) null, -1, 8), //
                () -> IOUtil.readToString((InputStream) null, -1, 8), //
                () -> IOUtil.readLines((InputStream) null, -1, 8) }) {
            final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, call);
            assertTrue(e.getMessage().contains("source"), "the source must be reported first, was: " + e.getMessage());
        }

        // a negative offset is still reported when the stream itself is fine
        final IllegalArgumentException offsetFailure = assertThrows(IllegalArgumentException.class,
                () -> IOUtil.readChars(new ByteArrayInputStream(new byte[0]), -1, 8));
        assertTrue(offsetFailure.getMessage().contains("offset"), offsetFailure.getMessage());
    }

    // renameTo

    @Test
    public void testRenameTo_DifferentName() throws Exception {
        File srcFile = Files.createTempFile(tempFolder, "original", ".txt").toFile();
        String newName = "new_name.txt";

        boolean result = IOUtil.renameTo(srcFile, newName);

        assertTrue(result);
        File renamedFile = new File(srcFile.getParent(), newName);
        assertTrue(renamedFile.exists());
    }

    @Test
    public void testRenameTo_NonExistentFile() throws Exception {
        File nonExistent = new File(tempFolder.toFile(), "nonexistent.txt");
        boolean result = IOUtil.renameTo(nonExistent, "newname.txt");
        assertFalse(result);
    }

    @Test
    public void testRenameTo_NullFile() {
        boolean result = IOUtil.renameTo(null, "newname.txt");
        assertFalse(result);
    }

    @Test
    public void testRenameTo_RejectsPathElements() throws Exception {
        File srcFile = Files.createTempFile(tempFolder, "rename_path", ".txt").toFile();

        assertThrows(IllegalArgumentException.class, () -> IOUtil.renameTo(srcFile, "subdir/name.txt"));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.renameTo(srcFile, "subdir\\name.txt"));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.renameTo(srcFile, ".."));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.renameTo(srcFile, "."));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.renameTo(srcFile, ""));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.renameTo(srcFile, null));
        assertTrue(srcFile.exists());
    }

    @Test
    public void testRenameTo_PlatformSpecificPathsAreValidatedEvenForANullSource() {
        for (final String name : List.of("C:other.txt", "c:", "...", ".. ", ". .")) {
            if (IOUtil.IS_OS_WINDOWS) {
                assertThrows(IllegalArgumentException.class, () -> IOUtil.renameTo(null, name), name);
            } else {
                assertFalse(IOUtil.renameTo(null, name), name);
            }
        }
    }

    @Test
    public void testRenameTo_Success() throws Exception {
        File srcFile = Files.createTempFile(tempFolder, "rename_src", ".txt").toFile();
        Files.write(srcFile.toPath(), "Rename content".getBytes());

        boolean result = IOUtil.renameTo(srcFile, "renamed_file.txt");

        assertTrue(result);
        File renamedFile = new File(srcFile.getParent(), "renamed_file.txt");
        assertTrue(renamedFile.exists());
        assertTrue(!srcFile.exists());
    }

    /**
     * C-004: {@code appendLine}/{@code appendLines} accept a {@code null} charset and resolve it to UTF-8, which
     * their javadoc did not say (every {@code writeLine}/{@code writeLines} sibling does). Pins the behaviour the
     * corrected javadoc now documents.
     */
    @Test
    public void testAppend_NullCharsetResolvesToUtf8() throws Exception {
        final File target = tempFolder.resolve("c004-append.txt").toFile();

        IOUtil.appendLine("premier", (Charset) null, target);
        IOUtil.appendLines(CommonUtil.asList("deuxieme", "troisieme"), (Charset) null, target);

        assertEquals(CommonUtil.asList("premier", "deuxieme", "troisieme"), IOUtil.readAllLines(target, StandardCharsets.UTF_8));
    }

    @Test
    public void testSameFileGuardsRejectHardLinkAliases() throws IOException {
        final byte[] original = "same-file-content".getBytes(UTF_8);

        Path writeSource = tempFolder.resolve("write-source.txt");
        Path writeAlias = tempFolder.resolve("write-alias.txt");
        Files.write(writeSource, original);
        Files.createLink(writeAlias, writeSource);
        assertThrows(IllegalArgumentException.class, () -> IOUtil.write(writeSource.toFile(), 0, original.length, writeAlias.toFile()));
        assertArrayEquals(original, Files.readAllBytes(writeSource));

        Path appendSource = tempFolder.resolve("append-source.txt");
        Path appendAlias = tempFolder.resolve("append-alias.txt");
        Files.write(appendSource, original);
        Files.createLink(appendAlias, appendSource);
        assertThrows(IllegalArgumentException.class, () -> IOUtil.append(appendSource.toFile(), 0, 1, appendAlias.toFile()));
        assertArrayEquals(original, Files.readAllBytes(appendSource));

        Path mergeSource = tempFolder.resolve("merge-source.txt");
        Path mergeAlias = tempFolder.resolve("merge-alias.txt");
        Files.write(mergeSource, original);
        Files.createLink(mergeAlias, mergeSource);
        assertThrows(IllegalArgumentException.class, () -> IOUtil.merge(java.util.Collections.singletonList(mergeSource.toFile()), null, mergeAlias.toFile()));
        assertArrayEquals(original, Files.readAllBytes(mergeSource));
    }

    // simplifyPath

    @ParameterizedTest(name = "simplifyPath({0}) -> {1}")
    @MethodSource("simplifyPathCases")
    public void testSimplifyPath(final String input, final String expected) {
        assertEquals(expected, IOUtil.simplifyPath(input));
    }

    @Test
    public void testSimplifyPath_absoluteAndWindowsRootsAreStable() {
        assertEquals("/a/b/c", IOUtil.simplifyPath("/a/./b/./c/"));
        assertEquals("/", IOUtil.simplifyPath("/.."));
        assertEquals("/a", IOUtil.simplifyPath("/../a"));
        assertEquals("C:/b", IOUtil.simplifyPath("C:/a/../../b"));
        assertEquals("C:/", IOUtil.simplifyPath("C:/"));
        assertEquals("../a", IOUtil.simplifyPath("../a"));
        assertEquals(".", IOUtil.simplifyPath(""));
    }

    @Test
    public void testSimplifyPath_preservesUncPrefix() {
        assertEquals("//host/share/x", IOUtil.simplifyPath("//host/share/./x"));
        assertEquals("//host/share/x", IOUtil.simplifyPath("//host/share/y/../x"));
        assertEquals("//host/share", IOUtil.simplifyPath("//host/share/"));
        assertEquals("//host/share", IOUtil.simplifyPath("\\\\host\\share"));
        // A UNC root cannot be ascended above.
        assertEquals("//host/share", IOUtil.simplifyPath("//host/share/../.."));
    }

    @Test
    public void testSimplifyPath_threeOrMoreLeadingSlashesAreNotUnc() {
        assertEquals("/a", IOUtil.simplifyPath("///a"));
        assertEquals("/a", IOUtil.simplifyPath("////a"));
        // A bare "//" names no host, so it is not a UNC root and collapses like any other run of separators.
        assertEquals("/", IOUtil.simplifyPath("//"));
        assertEquals("/", IOUtil.simplifyPath("/"));
        // ...but two slashes followed by a host are kept.
        assertEquals("//a", IOUtil.simplifyPath("//a"));
    }

    @Test
    public void testSimplifyPathDoesNotTrimComponents() {
        // regression: trimResults() stripped spaces from path components, which could fabricate
        // parent-directory traversal (" .. " -> "..") and merge distinct names ("b " -> "b")
        assertEquals("a/b /c", IOUtil.simplifyPath("a/b /c"));
        assertEquals("a/ .. /b", IOUtil.simplifyPath("a/ .. /b"));

        // documented behavior unchanged
        assertEquals("b", IOUtil.simplifyPath("a/../b"));
        assertEquals(".", IOUtil.simplifyPath(""));
        assertEquals("a/b", IOUtil.simplifyPath("a//b/"));
    }

    @Test
    public void testSimplifyPathKeepsWindowsDriveRoot() {
        assertEquals("C:/file.txt", IOUtil.simplifyPath("C:/../file.txt"));
        assertEquals("C:/", IOUtil.simplifyPath("C:/folder/../.."));
    }

    @Test
    public void testSnappyCompressDecompress() throws Exception {
        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
        try (SnappyOutputStream snappyOut = IOUtil.newSnappyOutputStream(baos, 8192)) {
            snappyOut.write(MULTILINE_CONTENT.getBytes(UTF_8));
        }

        try (InputStream is = new ByteArrayInputStream(baos.toByteArray());
             SnappyInputStream snappyIn = IOUtil.newSnappyInputStream(is)) {
            byte[] buffer = new byte[1024];
            int bytesRead = snappyIn.read(buffer);
            assertEquals(MULTILINE_CONTENT, new String(buffer, 0, bytesRead, UTF_8));
        }
    }

    @Test
    public void testString2InputStream_Default() throws IOException {
        InputStream is = IOUtil.stringToInputStream(TEST_CONTENT);
        assertNotNull(is);
        byte[] bytes = is.readAllBytes();
        assertEquals(TEST_CONTENT, new String(bytes, UTF_8));
        is.close();
    }

    @Test
    public void testString2InputStream_EmptyString() throws IOException {
        InputStream is = IOUtil.stringToInputStream("");
        assertNotNull(is);
        byte[] bytes = is.readAllBytes();
        assertEquals(0, bytes.length);
        is.close();
    }

    @Test
    public void testString2InputStream_MultilineContent() throws IOException {
        InputStream is = IOUtil.stringToInputStream(MULTILINE_CONTENT);
        assertNotNull(is);
        byte[] bytes = is.readAllBytes();
        assertEquals(MULTILINE_CONTENT, new String(bytes, UTF_8));
        is.close();
    }

    @Test
    public void testString2InputStream_NullString() {
        try (InputStream is = IOUtil.stringToInputStream(null)) {
            byte[] bytes = is.readAllBytes();
            assertEquals(0, bytes.length);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }

    }

    @Test
    public void testString2InputStream_UnicodeContent() throws IOException {
        InputStream is = IOUtil.stringToInputStream(UNICODE_CONTENT, UTF_8);
        assertNotNull(is);
        byte[] bytes = is.readAllBytes();
        assertEquals(UNICODE_CONTENT, new String(bytes, UTF_8));
        is.close();
    }

    @Test
    public void testString2InputStream_WithCharset() throws IOException {
        InputStream is = IOUtil.stringToInputStream(TEST_CONTENT, UTF_16);
        assertNotNull(is);
        byte[] bytes = is.readAllBytes();
        assertEquals(TEST_CONTENT, new String(bytes, UTF_16));
        is.close();
    }

    @Test
    public void testRoundTrip_StringToInputStreamToString() throws IOException {
        InputStream is = IOUtil.stringToInputStream(UNICODE_CONTENT, UTF_8);
        String result = IOUtil.readAllToString(is, UTF_8);
        assertEquals(UNICODE_CONTENT, result);
    }

    @Test
    public void testRoundTrip_StringToReaderToString() throws IOException {
        Reader reader = IOUtil.stringToReader(UNICODE_CONTENT);
        String result = IOUtil.readAllToString(reader);
        assertEquals(UNICODE_CONTENT, result);
    }

    // touch

    @Test
    public void testTouch_Directory() throws Exception {
        File dir = Files.createTempDirectory(tempFolder, "touch-dir").toFile();

        IOUtil.touch(dir);

        assertTrue(dir.isDirectory());
    }

    @Test
    public void testTouch_ExistingFile() throws Exception {
        File file = Files.createTempFile(tempFolder, "touch-existing", ".txt").toFile();
        Files.write(file.toPath(), "keep me".getBytes(UTF_8));
        long originalModified = file.lastModified();

        Thread.sleep(100);

        IOUtil.touch(file);

        assertTrue(file.lastModified() >= originalModified);
        // touch only stamps the time; it must not truncate an existing file.
        assertEquals("keep me", new String(Files.readAllBytes(file.toPath()), UTF_8));
    }

    @Test
    public void testTouch_NonexistentFile_CreatesMissingParentDirectories() throws Exception {
        File newFile = new File(tempFolder.toFile(), "touch-parent/nested/created.txt");
        assertFalse(newFile.exists());

        IOUtil.touch(newFile);

        assertTrue(newFile.exists());
        assertTrue(newFile.getParentFile().isDirectory());
    }

    @Test
    public void testTouch_NonexistentFile_IsCreated() throws Exception {
        File newFile = new File(tempFolder.toFile(), "new-touch-file.txt");
        assertFalse(newFile.exists());

        IOUtil.touch(newFile);

        assertTrue(newFile.exists());
        assertEquals(0, newFile.length());
    }

    @Test
    public void testTouch_NullFile() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> IOUtil.touch(null));
    }

    // transfer

    @Test
    public void testTransfer_Channels() throws IOException {
        File sourceFile = Files.createTempFile(tempFolder, "source", ".bin").toFile();
        File targetFile = Files.createTempFile(tempFolder, "target", ".bin").toFile();

        byte[] testData = "Transfer test data".getBytes(UTF_8);
        Files.write(sourceFile.toPath(), testData);

        try (FileInputStream fis = new FileInputStream(sourceFile);
             FileOutputStream fos = new FileOutputStream(targetFile)) {

            long transferred = IOUtil.transfer(fis.getChannel(), fos.getChannel());

            assertEquals(testData.length, transferred);
            assertArrayEquals(testData, Files.readAllBytes(targetFile.toPath()));
        }
    }

    @Test
    public void testTransfer_EmptyChannel() throws IOException {
        File sourceFile = Files.createTempFile(tempFolder, "source", ".bin").toFile();
        File targetFile = Files.createTempFile(tempFolder, "target", ".bin").toFile();

        try (FileInputStream fis = new FileInputStream(sourceFile);
             FileOutputStream fos = new FileOutputStream(targetFile)) {

            long transferred = IOUtil.transfer(fis.getChannel(), fos.getChannel());

            assertEquals(0, transferred);
        }
    }

    @Test
    public void testTransfer_LargeData() throws IOException {
        File sourceFile = Files.createTempFile(tempFolder, "source", ".bin").toFile();
        File targetFile = Files.createTempFile(tempFolder, "target", ".bin").toFile();

        byte[] largeData = new byte[100000];
        for (int i = 0; i < largeData.length; i++) {
            largeData[i] = (byte) (i % 256);
        }
        Files.write(sourceFile.toPath(), largeData);

        try (FileInputStream fis = new FileInputStream(sourceFile);
             FileOutputStream fos = new FileOutputStream(targetFile)) {

            long transferred = IOUtil.transfer(fis.getChannel(), fos.getChannel());

            assertEquals(largeData.length, transferred);
            assertArrayEquals(largeData, Files.readAllBytes(targetFile.toPath()));
        }
    }

    @Test
    public void testTransferHonoursChannelPositionsAndFallsBackForNonFileSources() throws IOException {
        // transfer() gained a FileChannel-to-FileChannel fast path built on transferFrom(..). These are the
        // scenarios that path can get wrong and the existing whole-file tests cannot see.
        final File source = new File(tempFolder.toFile(), "transfer-src.bin");
        Files.write(source.toPath(), "ABCDEFGH".getBytes(UTF_8));

        // 1. A source positioned mid-stream must transfer only the remainder, not the whole file.
        final File midDest = new File(tempFolder.toFile(), "transfer-mid.bin");

        try (FileInputStream fis = new FileInputStream(source);
             FileOutputStream fos = new FileOutputStream(midDest)) {
            fis.getChannel().position(3);
            assertEquals(5, IOUtil.transfer(fis.getChannel(), fos.getChannel()));
        }

        assertEquals("DEFGH", IOUtil.readAllToString(midDest));

        // 2. A destination positioned mid-stream must write AT that position and leave it after the last byte.
        final File posDest = new File(tempFolder.toFile(), "transfer-pos.bin");
        Files.write(posDest.toPath(), "0123456789".getBytes(UTF_8));

        try (FileInputStream fis = new FileInputStream(source);
             java.nio.channels.FileChannel out = java.nio.channels.FileChannel.open(posDest.toPath(), java.nio.file.StandardOpenOption.WRITE)) {
            out.position(1);
            assertEquals(8, IOUtil.transfer(fis.getChannel(), out));
            assertEquals(9, out.position());
        }

        assertEquals("0ABCDEFGH9", IOUtil.readAllToString(posDest));

        // 3. An APPEND-mode destination must still append rather than overwrite - transferFrom takes an absolute
        //    position, so getting this wrong would silently clobber the existing content.
        final File appendDest = new File(tempFolder.toFile(), "transfer-append.bin");
        Files.write(appendDest.toPath(), "EXISTING:".getBytes(UTF_8));

        try (FileInputStream fis = new FileInputStream(source);
             java.nio.channels.FileChannel out = java.nio.channels.FileChannel.open(appendDest.toPath(), java.nio.file.StandardOpenOption.WRITE,
                     java.nio.file.StandardOpenOption.APPEND)) {
            assertEquals(8, IOUtil.transfer(fis.getChannel(), out));
        }

        assertEquals("EXISTING:ABCDEFGH", IOUtil.readAllToString(appendDest));

        // 4. A non-file source takes the buffered fallback: a zero-byte transferFrom cannot be told apart from
        //    end-of-input there, so the fast path is deliberately not used.
        final File fallbackDest = new File(tempFolder.toFile(), "transfer-fallback.bin");

        try (InputStream in = new ByteArrayInputStream("from-a-pipe".getBytes(UTF_8));
             FileOutputStream fos = new FileOutputStream(fallbackDest)) {
            assertEquals(11, IOUtil.transfer(java.nio.channels.Channels.newChannel(in), fos.getChannel()));
        }

        assertEquals("from-a-pipe", IOUtil.readAllToString(fallbackDest));
    }

    // unzip

    @Test
    public void testUnzip_Basic() throws Exception {
        File sourceFile = Files.createTempFile(tempFolder, "source", ".txt").toFile();
        Files.write(sourceFile.toPath(), "Content to unzip".getBytes(UTF_8));

        File zipFile = Files.createTempFile(tempFolder, "archive", ".zip").toFile();
        IOUtil.zip(sourceFile, zipFile);

        File targetDir = Files.createTempDirectory(tempFolder, "unzip-target").toFile();
        IOUtil.unzip(zipFile, targetDir);

        assertTrue(targetDir.exists());
        assertTrue(targetDir.isDirectory());
        File[] unzippedFiles = targetDir.listFiles();
        assertNotNull(unzippedFiles);
        assertTrue(unzippedFiles.length > 0);
    }

    @Test
    public void testUnzip_DirectoryStructure() throws Exception {
        File sourceDir = Files.createTempDirectory(tempFolder, "nested").toFile();
        File subDir = new File(sourceDir, "subdir");
        subDir.mkdir();

        File file1 = new File(sourceDir, "file1.txt");
        File file2 = new File(subDir, "file2.txt");
        Files.write(file1.toPath(), "Root content".getBytes(UTF_8));
        Files.write(file2.toPath(), "Nested content".getBytes(UTF_8));

        File zipFile = Files.createTempFile(tempFolder, "nested-archive", ".zip").toFile();
        IOUtil.zip(sourceDir, zipFile);

        File targetDir = Files.createTempDirectory(tempFolder, "unzip-nested").toFile();
        IOUtil.unzip(zipFile, targetDir);

        assertTrue(targetDir.exists());
        File[] unzippedFiles = targetDir.listFiles();
        assertNotNull(unzippedFiles);
        assertTrue(unzippedFiles.length > 0);
    }

    @Test
    public void testUnzip_NonexistentZipFile() throws IOException {
        File nonexistentZip = new File(tempFolder.toFile(), "nonexistent.zip");
        File targetDir = Files.createTempDirectory(tempFolder, "unzip-fail").toFile();

        assertThrows(Exception.class, () -> IOUtil.unzip(nonexistentZip, targetDir));
    }

    @Test
    public void testUnzipRejectsAbsoluteEntriesAndSourceArchiveOverwrite() throws Exception {
        final File rootedArchive = tempFolder.resolve("rooted-entry.zip").toFile();
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(new FileOutputStream(rootedArchive))) {
            zip.putNextEntry(new java.util.zip.ZipEntry("/outside/"));
            zip.closeEntry();
        }

        assertThrows(IOException.class, () -> IOUtil.unzip(rootedArchive, tempFolder.resolve("rooted-target").toFile()));

        final File backslashTraversalArchive = tempFolder.resolve("backslash-traversal.zip").toFile();
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(new FileOutputStream(backslashTraversalArchive))) {
            zip.putNextEntry(new java.util.zip.ZipEntry("..\\outside.txt"));
            zip.write(1);
            zip.closeEntry();
        }

        assertThrows(IOException.class, () -> IOUtil.unzip(backslashTraversalArchive, tempFolder.resolve("backslash-traversal-target").toFile()));

        final Path targetDir = Files.createDirectory(tempFolder.resolve("archive-self-target"));
        final File selfArchive = targetDir.resolve("self.zip").toFile();
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(new FileOutputStream(selfArchive))) {
            zip.putNextEntry(new java.util.zip.ZipEntry("self.zip"));
            zip.write("replacement".getBytes(UTF_8));
            zip.closeEntry();
        }

        final byte[] originalArchive = Files.readAllBytes(selfArchive.toPath());
        assertThrows(IOException.class, () -> IOUtil.unzip(selfArchive, targetDir.toFile()));
        assertArrayEquals(originalArchive, Files.readAllBytes(selfArchive.toPath()));
    }

    // updateLastModified

    @Test
    public void testUpdateLastModified_Directory() throws Exception {
        File dir = Files.createTempDirectory(tempFolder, "update-dir").toFile();

        assertTrue(IOUtil.updateLastModified(dir));
    }

    @Test
    public void testUpdateLastModified_ExistingFile() throws Exception {
        File file = Files.createTempFile(tempFolder, "update-existing", ".txt").toFile();
        long originalModified = file.lastModified();

        Thread.sleep(100);

        assertTrue(IOUtil.updateLastModified(file));
        assertTrue(file.lastModified() >= originalModified);
    }

    @Test
    public void testUpdateLastModified_NonexistentFile_DoesNotCreate() throws Exception {
        File newFile = new File(tempFolder.toFile(), "never-created.txt");

        assertFalse(IOUtil.updateLastModified(newFile));
        assertFalse(newFile.exists());
    }

    @Test
    public void testUpdateLastModified_NullFile() throws Exception {
        assertFalse(IOUtil.updateLastModified(null));
    }

    // walk

    @Test
    public void testWalk_Basic() throws Exception {
        File dir = Files.createTempDirectory(tempFolder, "walk-basic").toFile();
        File file1 = new File(dir, "file1.txt");
        Files.write(file1.toPath(), "Content".getBytes(UTF_8));

        com.landawn.abacus.util.stream.Stream<File> stream = IOUtil.walk(dir);

        assertNotNull(stream);
        long count = stream.count();
        assertTrue(count > 0);
    }

    @Test
    public void testWalk_EmptyDirectory() throws Exception {
        File emptyDir = Files.createTempDirectory(tempFolder, "walk-empty").toFile();

        com.landawn.abacus.util.stream.Stream<File> stream = IOUtil.walk(emptyDir);

        assertNotNull(stream);
        long count = stream.count();
        assertEquals(0, count);
    }

    @Test
    public void testWalk_ExcludeDirectories() throws Exception {
        File dir = Files.createTempDirectory(tempFolder, "walk-exclude").toFile();
        File subDir = new File(dir, "subdir");
        subDir.mkdir();

        File file1 = new File(dir, "file1.txt");
        Files.write(file1.toPath(), "Content".getBytes(UTF_8));

        com.landawn.abacus.util.stream.Stream<File> stream = IOUtil.walk(dir, true, true);

        assertNotNull(stream);
        java.util.List<File> files = stream.toList();
        for (File f : files) {
            assertTrue(f.isFile());
        }
    }

    @Test
    public void testWalk_Recursive() throws Exception {
        File dir = Files.createTempDirectory(tempFolder, "walk-rec").toFile();
        File subDir = new File(dir, "subdir");
        subDir.mkdir();

        File file1 = new File(dir, "file1.txt");
        File file2 = new File(subDir, "file2.txt");
        Files.write(file1.toPath(), "Content1".getBytes(UTF_8));
        Files.write(file2.toPath(), "Content2".getBytes(UTF_8));

        com.landawn.abacus.util.stream.Stream<File> stream = IOUtil.walk(dir, true, false);

        assertNotNull(stream);
        long count = stream.count();
        assertTrue(count >= 2);
    }

    @Test
    public void testWalk_WithFileFilter() throws Exception {
        File dir = Files.createTempDirectory(tempFolder, "walk-filter").toFile();
        File txtFile = new File(dir, "file.txt");
        File csvFile = new File(dir, "file.csv");
        Files.write(txtFile.toPath(), "Text".getBytes(UTF_8));
        Files.write(csvFile.toPath(), "CSV".getBytes(UTF_8));

        com.landawn.abacus.util.stream.Stream<File> stream = IOUtil.walk(dir, false, false);
        long txtCount = stream.filter(f -> f.getName().endsWith(".txt")).count();

        assertEquals(1, txtCount);
    }

    // write

    @Test
    public void testPrimitiveWriteToWriter_charIsTextEveryOtherPrimitiveIsDecimal() throws Exception {
        // The family rule now documented on all nine overloads: the value's natural *text* form.
        assertEquals("A", writeToString(w -> IOUtil.write((char) 65, w)));
        assertEquals("65", writeToString(w -> IOUtil.write((byte) 65, w)));
        assertEquals("65", writeToString(w -> IOUtil.write((short) 65, w)));
        assertEquals("65", writeToString(w -> IOUtil.write(65, w)));
        assertEquals("65", writeToString(w -> IOUtil.write(65L, w)));
        assertEquals("true", writeToString(w -> IOUtil.write(true, w)));

        // Boxed values fall through to write(Object, Writer) and are rendered by toString().
        assertEquals("A", writeToString(w -> IOUtil.write(Character.valueOf('A'), w)));
        assertEquals("65", writeToString(w -> IOUtil.write(Byte.valueOf((byte) 65), w)));
        assertEquals("null", writeToString(w -> IOUtil.write((Object) null, w)));

        // Non-finite and signed-zero floats keep their Float/Double.toString rendering.
        assertEquals("NaN", writeToString(w -> IOUtil.write(Float.NaN, w)));
        assertEquals("Infinity", writeToString(w -> IOUtil.write(Float.POSITIVE_INFINITY, w)));
        assertEquals("-0.0", writeToString(w -> IOUtil.write(-0.0f, w)));
        assertEquals("NaN", writeToString(w -> IOUtil.write(Double.NaN, w)));
        assertEquals("-0.0", writeToString(w -> IOUtil.write(-0.0d, w)));
    }

    @Test
    public void testRepeatedCharsetWritesUseSeparateEncodingSessions() throws IOException {
        java.io.ByteArrayOutputStream encoded = new java.io.ByteArrayOutputStream();
        IOUtil.write(new char[] { 'A' }, StandardCharsets.UTF_16, encoded);
        IOUtil.write(new char[] { 'B' }, StandardCharsets.UTF_16, encoded);
        assertEquals("A\uFEFFB", encoded.toString(StandardCharsets.UTF_16));

        encoded.reset();
        try (Writer writer = IOUtil.newOutputStreamWriter(encoded, StandardCharsets.UTF_16)) {
            IOUtil.write(new char[] { 'A' }, writer);
            IOUtil.write(new char[] { 'B' }, writer);
        }
        assertEquals("AB", encoded.toString(StandardCharsets.UTF_16));

        if (Charset.isSupported("UTF-32")) {
            Charset utf32 = Charset.forName("UTF-32");
            encoded.reset();
            IOUtil.write(new char[] { 'A' }, utf32, encoded);
            IOUtil.write(new char[] { 'B' }, utf32, encoded);
            java.io.ByteArrayOutputStream expected = new java.io.ByteArrayOutputStream();
            expected.write("A".getBytes(utf32));
            expected.write("B".getBytes(utf32));
            assertArrayEquals(expected.toByteArray(), encoded.toByteArray());
        }
    }

    @Test
    public void testRoundTrip_FileWriteRead() throws IOException {
        File testFile = Files.createTempFile(tempFolder, "roundtrip", ".txt").toFile();
        Files.write(testFile.toPath(), UNICODE_CONTENT.getBytes(UTF_8));

        String result = IOUtil.readAllToString(testFile, UTF_8);
        assertEquals(UNICODE_CONTENT, result);
    }

    @Test
    public void testStringBuilder2Writer() throws IOException {
        StringBuilder sb = new StringBuilder();
        Writer writer = IOUtil.newStringWriter(sb);
        assertNotNull(writer);
        writer.write(TEST_CONTENT);
        writer.flush();
        assertEquals(TEST_CONTENT, sb.toString());
        writer.close();
    }

    @Test
    public void testStringBuilder2Writer_EmptyWrite() throws IOException {
        StringBuilder sb = new StringBuilder();
        Writer writer = IOUtil.newStringWriter(sb);
        writer.write("");
        writer.flush();
        assertEquals("", sb.toString());
        writer.close();
    }

    @Test
    public void testStringBuilder2Writer_MultilineContent() throws IOException {
        StringBuilder sb = new StringBuilder();
        Writer writer = IOUtil.newStringWriter(sb);
        writer.write(MULTILINE_CONTENT);
        writer.flush();
        assertEquals(MULTILINE_CONTENT, sb.toString());
        writer.close();
    }

    @Test
    public void testStringBuilder2Writer_MultipleWrites() throws IOException {
        StringBuilder sb = new StringBuilder();
        Writer writer = IOUtil.newStringWriter(sb);
        writer.write("Hello");
        writer.write(" ");
        writer.write("World");
        writer.flush();
        assertEquals("Hello World", sb.toString());
        writer.close();
    }

    @Test
    public void testStringBuilder2Writer_UnicodeContent() throws IOException {
        StringBuilder sb = new StringBuilder();
        Writer writer = IOUtil.newStringWriter(sb);
        writer.write(UNICODE_CONTENT);
        writer.flush();
        assertEquals(UNICODE_CONTENT, sb.toString());
        writer.close();
    }

    /**
     * Array writes and appends validate their slice before the destination argument.
     */
    @Test
    public void testWrite_CharArrayValidatesTheRangeBeforeTheDestination() {
        for (final org.junit.jupiter.api.function.Executable call : new org.junit.jupiter.api.function.Executable[] {
                () -> IOUtil.write(new char[] { 'a' }, 0, 5, (File) null), //
                () -> IOUtil.write(new char[] { 'a' }, 0, 5, StandardCharsets.UTF_8, (File) null), //
                () -> IOUtil.write(new byte[] { 1 }, 0, 5, (File) null), //
                () -> IOUtil.append(new char[] { 'a' }, 0, 5, (File) null) }) {
            assertThrows(IndexOutOfBoundsException.class, call);
        }

        assertTrue(assertThrows(IllegalArgumentException.class, () -> IOUtil.write(new char[] { 'a' }, -1, 1, (File) null)).getMessage().contains("offset"));

        // a bad slice with a valid destination is still an IndexOutOfBoundsException
        assertThrows(IndexOutOfBoundsException.class, () -> IOUtil.write(new char[] { 'a' }, 0, 5, tempFolder.resolve("c032.txt").toFile()));
    }

    @Test
    public void testWriteLinesPreservesPrimaryFailureWhenDrainingFails() {
        for (boolean iterable : new boolean[] { false, true }) {
            for (boolean sameFailure : new boolean[] { false, true }) {
                RuntimeException primary = new IllegalStateException("iteration failure");
                RuntimeException secondary = sameFailure ? primary : new IllegalStateException("writer failure");
                java.util.concurrent.atomic.AtomicInteger writeAttempts = new java.util.concurrent.atomic.AtomicInteger();
                Iterator<String> lines = new Iterator<>() {
                    boolean emitted;

                    @Override
                    public boolean hasNext() {
                        if (emitted) {
                            throw primary;
                        }
                        return true;
                    }

                    @Override
                    public String next() {
                        emitted = true;
                        return "one";
                    }
                };
                Writer writer = new Writer() {
                    @Override
                    public void write(char[] chars, int offset, int count) {
                        writeAttempts.incrementAndGet();
                        throw secondary;
                    }

                    @Override
                    public void flush() {
                    }

                    @Override
                    public void close() {
                    }
                };

                RuntimeException actual = assertThrows(RuntimeException.class, () -> {
                    if (iterable) {
                        IOUtil.writeLines((Iterable<String>) () -> lines, writer, false);
                    } else {
                        IOUtil.writeLines(lines, writer, false);
                    }
                });
                org.junit.jupiter.api.Assertions.assertSame(primary, actual);
                assertEquals(1, writeAttempts.get());
                assertArrayEquals(sameFailure ? new Throwable[0] : new Throwable[] { secondary }, actual.getSuppressed());
            }
        }
    }

    // zip

    @Test
    public void testZip_Collection_NonExistentSource_DoesNotTruncateExistingTarget() throws Exception {
        File okSource = Files.createTempFile(tempFolder, "ok-source", ".txt").toFile();
        Files.write(okSource.toPath(), "ok".getBytes(UTF_8));
        File missingSource = new File(tempFolder.toFile(), "missing-zip-source2.txt");

        File zipFile = Files.createTempFile(tempFolder, "existing-archive2", ".zip").toFile();
        Files.write(zipFile.toPath(), "precious existing content".getBytes(UTF_8));

        assertThrows(java.io.FileNotFoundException.class, () -> IOUtil.zip(java.util.Arrays.asList(okSource, missingSource), zipFile));

        // The existing target file must not be truncated when any source is invalid.
        assertEquals("precious existing content", new String(Files.readAllBytes(zipFile.toPath()), UTF_8));
    }

    @Test
    public void testZip_CollectionOfFiles() throws Exception {
        File file1 = Files.createTempFile(tempFolder, "file1", ".txt").toFile();
        File file2 = Files.createTempFile(tempFolder, "file2", ".txt").toFile();
        File file3 = Files.createTempFile(tempFolder, "file3", ".txt").toFile();

        Files.write(file1.toPath(), "Content 1".getBytes(UTF_8));
        Files.write(file2.toPath(), "Content 2".getBytes(UTF_8));
        Files.write(file3.toPath(), "Content 3".getBytes(UTF_8));

        java.util.List<File> sourceFiles = java.util.Arrays.asList(file1, file2, file3);
        File zipFile = Files.createTempFile(tempFolder, "multi-archive", ".zip").toFile();

        IOUtil.zip(sourceFiles, zipFile);

        assertTrue(zipFile.exists());
        assertTrue(zipFile.length() > 0);
    }

    @Test
    public void testZip_Directory() throws Exception {
        File sourceDir = Files.createTempDirectory(tempFolder, "source-dir").toFile();
        File file1 = new File(sourceDir, "file1.txt");
        File file2 = new File(sourceDir, "file2.txt");
        Files.write(file1.toPath(), "Content 1".getBytes(UTF_8));
        Files.write(file2.toPath(), "Content 2".getBytes(UTF_8));

        File zipFile = Files.createTempFile(tempFolder, "dir-archive", ".zip").toFile();
        IOUtil.zip(sourceDir, zipFile);

        assertTrue(zipFile.exists());
        assertTrue(zipFile.length() > 0);
    }

    @Test
    public void testZip_DirectorySourceToAbsentTarget() throws Exception {
        final File sourceDir = tempFolder.resolve("zip-absent-target-src").toFile();
        assertTrue(new File(sourceDir, "nested").mkdirs());
        Files.write(new File(sourceDir, "a.txt").toPath(), "A".getBytes(UTF_8));
        Files.write(new File(sourceDir, "nested/b.txt").toPath(), "B".getBytes(UTF_8));

        final File zipFile = tempFolder.resolve("zip-absent-target.zip").toFile();
        assertFalse(zipFile.exists());

        IOUtil.zip(Arrays.asList(sourceDir), zipFile);

        assertTrue(zipFile.exists());

        final File extracted = tempFolder.resolve("zip-absent-target-out").toFile();
        IOUtil.unzip(zipFile, extracted);

        final File root = new File(extracted, sourceDir.getName());
        assertEquals("A", IOUtil.readAllToString(new File(root, "a.txt")));
        assertEquals("B", IOUtil.readAllToString(new File(root, "nested/b.txt")));
    }

    @Test
    public void testZip_DuplicateBasenameRejectedBeforeTruncate() throws Exception {
        File dir1 = tempFolder.resolve("zip-dup-1").toFile();
        File dir2 = tempFolder.resolve("zip-dup-2").toFile();
        assertTrue(dir1.mkdirs());
        assertTrue(dir2.mkdirs());
        File a1 = new File(dir1, "same.txt");
        File a2 = new File(dir2, "same.txt");
        Files.write(a1.toPath(), "one".getBytes(UTF_8));
        Files.write(a2.toPath(), "two".getBytes(UTF_8));

        File zipFile = Files.createTempFile(tempFolder, "dup-archive", ".zip").toFile();
        Files.write(zipFile.toPath(), "precious existing content".getBytes(UTF_8));

        assertThrows(IllegalArgumentException.class, () -> IOUtil.zip(java.util.Arrays.asList(a1, a2), zipFile));
        assertEquals("precious existing content", new String(Files.readAllBytes(zipFile.toPath()), UTF_8));
    }

    @Test
    public void testZip_EmptyCollection() throws Exception {
        java.util.List<File> emptyList = new java.util.ArrayList<>();
        File zipFile = Files.createTempFile(tempFolder, "empty-collection", ".zip").toFile();

        IOUtil.zip(emptyList, zipFile);

        assertTrue(zipFile.exists());
    }

    @Test
    public void testZip_EmptyFile() throws Exception {
        File emptySource = Files.createTempFile(tempFolder, "empty", ".txt").toFile();
        File zipFile = Files.createTempFile(tempFolder, "empty-archive", ".zip").toFile();

        IOUtil.zip(emptySource, zipFile);

        assertTrue(zipFile.exists());
        assertTrue(zipFile.length() > 0);
    }

    @Test
    public void testZip_LargeFile() throws Exception {
        File largeSource = Files.createTempFile(tempFolder, "large-source", ".txt").toFile();
        StringBuilder largeContent = new StringBuilder();
        for (int i = 0; i < 10000; i++) {
            largeContent.append("This is line ").append(i).append(" with some content to make it larger.\n");
        }
        Files.write(largeSource.toPath(), largeContent.toString().getBytes(UTF_8));

        File zipFile = Files.createTempFile(tempFolder, "large-zip", ".zip").toFile();
        IOUtil.zip(largeSource, zipFile);

        assertTrue(zipFile.exists());
        assertTrue(zipFile.length() > 0);
        assertTrue(zipFile.length() < largeSource.length());
    }

    @Test
    public void testZip_NonExistentSource_DoesNotTruncateExistingTarget() throws Exception {
        File missingSource = new File(tempFolder.toFile(), "missing-zip-source.txt");
        File zipFile = Files.createTempFile(tempFolder, "existing-archive", ".zip").toFile();
        Files.write(zipFile.toPath(), "precious existing content".getBytes(UTF_8));

        // zip is checked now, like its unzip counterpart.
        assertThrows(java.io.FileNotFoundException.class, () -> IOUtil.zip(missingSource, zipFile));

        // The existing target file must not be truncated when the source is invalid.
        assertEquals("precious existing content", new String(Files.readAllBytes(zipFile.toPath()), UTF_8));
    }

    @Test
    public void testZip_SingleFile() throws Exception {
        File sourceFile = Files.createTempFile(tempFolder, "source", ".txt").toFile();
        File zipFile = Files.createTempFile(tempFolder, "archive", ".zip").toFile();
        Files.write(sourceFile.toPath(), "Test content for zipping".getBytes(UTF_8));

        IOUtil.zip(sourceFile, zipFile);

        assertTrue(zipFile.exists());
        assertTrue(zipFile.length() > 0);
    }

    @Test
    public void testZip_TargetInsideSourceDirectoryIsNotArchived() throws Exception {
        final File sourceDir = tempFolder.resolve("zip-target-inside").toFile();
        assertTrue(sourceDir.mkdirs());
        Files.write(new File(sourceDir, "a.txt").toPath(), "A".getBytes(UTF_8));

        final File zipFile = new File(sourceDir, "inside.zip");
        IOUtil.zip(Arrays.asList(sourceDir), zipFile);

        final File extracted = tempFolder.resolve("zip-target-inside-out").toFile();
        IOUtil.unzip(zipFile, extracted);

        final File root = new File(extracted, sourceDir.getName());
        assertTrue(new File(root, "a.txt").exists());
        assertFalse(new File(root, "inside.zip").exists(), "the archive must not contain itself");
    }

    @Test
    public void testZipMergeRoundTripNeedsOneCatch() throws IOException {
        // Compiles only because zip/unzip/split/merge all declare the same checked IOException.
        final File src = new File(tempFolder.toFile(), "round-trip.txt");
        Files.write(src.toPath(), "round-trip-content".getBytes(UTF_8));

        final File archive = new File(tempFolder.toFile(), "round-trip.zip");
        final File extractDir = new File(tempFolder.toFile(), "round-trip-out");

        IOUtil.zip(src, archive);
        IOUtil.unzip(archive, extractDir);

        assertEquals("round-trip-content", IOUtil.readAllToString(new File(extractDir, "round-trip.txt")));

        final File partsDir = new File(tempFolder.toFile(), "round-trip-parts");
        IOUtil.split(src, 3, partsDir);
        final File[] parts = partsDir.listFiles();
        assertNotNull(parts);
        Arrays.sort(parts);

        final File merged = new File(tempFolder.toFile(), "round-trip-merged.txt");
        IOUtil.merge(parts, merged);
        assertEquals("round-trip-content", IOUtil.readAllToString(merged));
    }

    @Test
    public void testZipRejectsSameFileBeforeOpeningTarget() throws IOException {
        final byte[] original = "zip-source-content".getBytes(UTF_8);
        Path source = tempFolder.resolve("zip-source.txt");
        Files.write(source, original);

        assertThrows(IllegalArgumentException.class, () -> IOUtil.zip(source.toFile(), source.toFile()));
        assertArrayEquals(original, Files.readAllBytes(source));

        Path aliasSource = tempFolder.resolve("zip-alias-source.txt");
        Path alias = tempFolder.resolve("zip-alias-target.txt");
        Files.write(aliasSource, original);
        Files.createLink(alias, aliasSource);
        assertThrows(IllegalArgumentException.class, () -> IOUtil.zip(aliasSource.toFile(), alias.toFile()));
        assertArrayEquals(original, Files.readAllBytes(aliasSource));
    }

    @Test
    public void testZipSingleSegmentRelativeDirectory() throws Exception {
        final File srcDir = new File("io_util_relative_zip_dir_" + System.nanoTime());
        final File child = new File(srcDir, "child.txt");
        final File zip = tempFolder.resolve("relative-dir.zip").toFile();

        try {
            assertTrue(srcDir.mkdir());
            IOUtil.write("child", child);

            assertDoesNotThrow(() -> IOUtil.zip(srcDir, zip));

            try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(zip)) {
                assertNotNull(zf.getEntry(srcDir.getName() + "/"));
                assertNotNull(zf.getEntry(srcDir.getName() + "/child.txt"));
            }
        } finally {
            IOUtil.deleteRecursivelyIfExists(srcDir);
        }
    }

    @Test
    public void testZipSkipsHardLinkAliasesOfArchiveInsideSourceDirectory() throws Exception {
        final Path sourceDir = Files.createDirectory(tempFolder.resolve("zip-source-with-alias"));
        Files.write(sourceDir.resolve("data.txt"), "data".getBytes(UTF_8));
        final Path archive = sourceDir.resolve("archive.zip");
        Files.write(archive, new byte[] { 1 });
        final Path alias = sourceDir.resolve("archive-alias.zip");
        Files.createLink(alias, archive);

        IOUtil.zip(sourceDir.toFile(), archive.toFile());

        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(archive.toFile())) {
            final String root = sourceDir.getFileName() + "/";
            assertNotNull(zip.getEntry(root + "data.txt"));
            assertNull(zip.getEntry(root + "archive.zip"));
            assertNull(zip.getEntry(root + "archive-alias.zip"));
        }
    }

    @Test
    public void testZipMultipleEntries() throws Exception {
        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream zipOut = IOUtil.newZipOutputStream(baos)) {
            java.util.zip.ZipEntry entry1 = new java.util.zip.ZipEntry("file1.txt");
            zipOut.putNextEntry(entry1);
            zipOut.write("Content 1".getBytes(UTF_8));
            zipOut.closeEntry();

            java.util.zip.ZipEntry entry2 = new java.util.zip.ZipEntry("file2.txt");
            zipOut.putNextEntry(entry2);
            zipOut.write("Content 2".getBytes(UTF_8));
            zipOut.closeEntry();
        }

        try (InputStream is = new ByteArrayInputStream(baos.toByteArray());
             java.util.zip.ZipInputStream zipIn = IOUtil.newZipInputStream(is)) {
            java.util.zip.ZipEntry entry1 = zipIn.getNextEntry();
            assertEquals("file1.txt", entry1.getName());

            java.util.zip.ZipEntry entry2 = zipIn.getNextEntry();
            assertEquals("file2.txt", entry2.getName());
        }
    }

    /**
     * A stream that hands out its bytes in pseudo-random chunk sizes (sometimes 0, sometimes more than one
     * buffer's worth requested) and records how many read calls it served and how many bytes it gave away.
     */
    private static final class G044ChunkedInputStream extends InputStream {
        private final byte[] data;
        private final java.util.Random random;
        private final int maxChunk;
        private int position;
        private int readCalls;

        G044ChunkedInputStream(final byte[] data, final long seed, final int maxChunk) {
            this.data = data;
            this.random = new java.util.Random(seed);
            this.maxChunk = maxChunk;
        }

        @Override
        public int read() {
            readCalls++;
            return position < data.length ? data[position++] & 0xFF : -1;
        }

        @Override
        public int read(final byte[] b, final int offset, final int length) {
            readCalls++;

            if (position >= data.length) {
                return -1;
            }

            final int chunk = Math.min(Math.min(length, random.nextInt(maxChunk + 1)), data.length - position);
            System.arraycopy(data, position, b, offset, chunk);
            position += chunk;
            return chunk;
        }
    }

    /**
     * The Reader twin of {@link G044ChunkedInputStream}.
     */
    private static final class G044ChunkedReader extends Reader {
        private final char[] data;
        private final java.util.Random random;
        private final int maxChunk;
        private int position;
        private int readCalls;

        G044ChunkedReader(final char[] data, final long seed, final int maxChunk) {
            this.data = data;
            this.random = new java.util.Random(seed);
            this.maxChunk = maxChunk;
        }

        @Override
        public int read() {
            readCalls++;
            return position < data.length ? data[position++] : -1;
        }

        @Override
        public int read(final char[] b, final int offset, final int length) {
            readCalls++;

            if (position >= data.length) {
                return -1;
            }

            final int chunk = Math.min(Math.min(length, random.nextInt(maxChunk + 1)), data.length - position);
            System.arraycopy(data, position, b, offset, chunk);
            position += chunk;
            return chunk;
        }

        @Override
        public void close() {
        }
    }

    /**
     * The per-position algorithm contentEquals(InputStream, InputStream) used before G044-01, kept as the oracle.
     */
    private static boolean g044ReferenceContentEquals(final InputStream input1, final InputStream input2, final int bufferSize) throws IOException {
        final byte[] buffer1 = new byte[bufferSize];
        final byte[] buffer2 = new byte[bufferSize];
        int pos1 = 0, pos2 = 0, count1 = 0, count2 = 0;

        while (true) {
            pos1 = 0;
            pos2 = 0;

            for (int index = 0; index < bufferSize; index++) {
                if (pos1 == index) {
                    count1 = input1.read(buffer1, pos1, bufferSize - pos1);

                    if (count1 == 0) {
                        final int value = input1.read();
                        count1 = value == -1 ? -1 : 1;

                        if (value != -1) {
                            buffer1[pos1] = (byte) value;
                        }
                    }

                    if (count1 == -1) {
                        return pos2 == index && input2.read() == -1;
                    }

                    pos1 += count1;
                }

                if (pos2 == index) {
                    count2 = input2.read(buffer2, pos2, bufferSize - pos2);

                    if (count2 == 0) {
                        final int value = input2.read();
                        count2 = value == -1 ? -1 : 1;

                        if (value != -1) {
                            buffer2[pos2] = (byte) value;
                        }
                    }

                    if (count2 == -1) {
                        return pos1 == index && input1.read() == -1;
                    }

                    pos2 += count2;
                }

                if (buffer1[index] != buffer2[index]) {
                    return false;
                }
            }
        }
    }

    /**
     * The Reader twin of {@link #g044ReferenceContentEquals(InputStream, InputStream, int)}.
     */
    private static boolean g044ReferenceContentEquals(final Reader input1, final Reader input2, final int bufferSize) throws IOException {
        final char[] buffer1 = new char[bufferSize];
        final char[] buffer2 = new char[bufferSize];
        int pos1 = 0, pos2 = 0, count1 = 0, count2 = 0;

        while (true) {
            pos1 = 0;
            pos2 = 0;

            for (int index = 0; index < bufferSize; index++) {
                if (pos1 == index) {
                    count1 = input1.read(buffer1, pos1, bufferSize - pos1);

                    if (count1 == 0) {
                        final int value = input1.read();
                        count1 = value == -1 ? -1 : 1;

                        if (value != -1) {
                            buffer1[pos1] = (char) value;
                        }
                    }

                    if (count1 == -1) {
                        return pos2 == index && input2.read() == -1;
                    }

                    pos1 += count1;
                }

                if (pos2 == index) {
                    count2 = input2.read(buffer2, pos2, bufferSize - pos2);

                    if (count2 == 0) {
                        final int value = input2.read();
                        count2 = value == -1 ? -1 : 1;

                        if (value != -1) {
                            buffer2[pos2] = (char) value;
                        }
                    }

                    if (count2 == -1) {
                        return pos1 == index && input1.read() == -1;
                    }

                    pos2 += count2;
                }

                if (buffer1[index] != buffer2[index]) {
                    return false;
                }
            }
        }
    }

    /**
     * The data pairs of the differential tests: lengths around the pooled buffer size, with a difference at the
     * start, the middle, the end, either side of the buffer boundary, a length difference, or none at all.
     */
    private static java.util.List<byte[][]> g044DataPairs() {
        final int bufferSize = Objectory.BUFFER_SIZE;
        final java.util.Random random = new java.util.Random(20260926L);
        final java.util.List<byte[][]> pairs = new java.util.ArrayList<>();

        for (final int length : new int[] { 0, 1, 2, 17, bufferSize - 1, bufferSize, bufferSize + 1, 2 * bufferSize + 13 }) {
            final byte[] data = new byte[length];
            random.nextBytes(data);

            pairs.add(new byte[][] { data, data.clone() });

            if (length > 0) {
                pairs.add(new byte[][] { data, Arrays.copyOf(data, length - 1) });
                pairs.add(new byte[][] { Arrays.copyOf(data, length - 1), data });
                pairs.add(new byte[][] { data, Arrays.copyOf(data, length + 1) });

                for (final int at : new int[] { 0, length / 2, length - 1, Math.min(length - 1, bufferSize - 1), Math.min(length - 1, bufferSize) }) {
                    final byte[] changed = data.clone();
                    changed[at] ^= 0x5A;
                    pairs.add(new byte[][] { data, changed });
                    pairs.add(new byte[][] { changed, data });
                }
            } else {
                pairs.add(new byte[][] { data, new byte[] { 1 } });
                pairs.add(new byte[][] { new byte[] { 1 }, data });
            }
        }

        return pairs;
    }

    // ---- perf review 2026-09-26 G044 end ----

    // ---- deep review 2026-10-16 G048 begin ----

    private File newCaseSensitiveDirectoryOrSkip(final String name) throws Exception {
        assumeTrue(IOUtil.IS_OS_WINDOWS, "Files.isSameFile's case-insensitive shortcut is Windows-only");
        final File directory = tempFolder.resolve(name).toFile();
        assertTrue(directory.mkdirs());
        final Process process;
        try {
            process = new ProcessBuilder("fsutil", "file", "setCaseSensitiveInfo", directory.getAbsolutePath(), "enable").redirectErrorStream(true).start();
        } catch (final IOException e) {
            assumeTrue(false, "fsutil cannot be started: " + e.getMessage());
            throw e;
        }
        process.getInputStream().readAllBytes();
        assumeTrue(process.waitFor() == 0, "fsutil setCaseSensitiveInfo is not available");

        // fsutil also exits 0 when it could not set the flag ("Access is denied", "The directory is not empty"), so check the
        // effect itself: in a case-sensitive directory a file is not found under its other-case spelling.
        final File probe = new File(directory, "case-probe");
        assertTrue(probe.createNewFile());
        final boolean caseSensitive = !new File(directory, "CASE-PROBE").exists();
        assertTrue(probe.delete());
        assumeTrue(caseSensitive, "the directory could not be made case-sensitive");
        return directory;
    }

    private static java.util.List<String> zipEntryNames(final File zip) throws IOException {
        final java.util.List<String> names = new java.util.ArrayList<>();
        try (java.util.zip.ZipFile zipFile = new java.util.zip.ZipFile(zip)) {
            zipFile.stream().forEach(entry -> names.add(entry.getName()));
        }
        return names;
    }

    // G048-01: requireCanonicalPathsNotEquals took two case-sensitive siblings for a hard-link alias (Files.isSameFile shortcut)
    @Test
    public void testCopyFileAndMerge_caseSensitiveSiblingsAreDistinctFiles() throws Exception {
        final File directory = newCaseSensitiveDirectoryOrSkip("g048-copy");
        final File upper = new File(directory, "Case.txt");
        final File lower = new File(directory, "case.txt");
        Files.write(upper.toPath(), "UPPER".getBytes(StandardCharsets.UTF_8));
        Files.write(lower.toPath(), "lower".getBytes(StandardCharsets.UTF_8));
        assumeTrue(directory.list().length == 2, "the directory is not case-sensitive");

        IOUtil.copyFile(upper, lower);
        assertEquals("UPPER", new String(Files.readAllBytes(lower.toPath()), StandardCharsets.UTF_8));

        Files.write(lower.toPath(), "lower".getBytes(StandardCharsets.UTF_8));
        assertEquals(5, IOUtil.merge(Arrays.asList(upper), lower));
        assertEquals("UPPER", new String(Files.readAllBytes(lower.toPath()), StandardCharsets.UTF_8));
        assertEquals("UPPER", new String(Files.readAllBytes(upper.toPath()), StandardCharsets.UTF_8));

        // a real hard link whose name differs only in case is still refused
        final File link = new File(directory, "CASE.txt");
        try {
            Files.createLink(link.toPath(), upper.toPath());
        } catch (final IOException | UnsupportedOperationException e) {
            return;
        }
        assertThrows(IllegalArgumentException.class, () -> IOUtil.copyFile(upper, link));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.merge(Arrays.asList(upper), link));
        assertEquals("UPPER", new String(Files.readAllBytes(upper.toPath()), StandardCharsets.UTF_8));
    }

    // G048-02: unzip refused an entry whose name differs from the source archive's only in case, in a case-sensitive directory
    @Test
    public void testUnzip_entryDifferingOnlyInCaseFromTheSourceArchiveIsExtracted() throws Exception {
        final File directory = newCaseSensitiveDirectoryOrSkip("g048-unzip");
        final File source = new File(directory, "a.zip");
        try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(new FileOutputStream(source))) {
            zos.putNextEntry(new java.util.zip.ZipEntry("A.zip"));
            zos.write("payload".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        IOUtil.unzip(source, directory);

        assertEquals("payload", new String(Files.readAllBytes(new File(directory, "A.zip").toPath()), StandardCharsets.UTF_8));
        assertEquals(2, directory.list().length);

        // the source archive's own name is still refused
        final File selfNamed = new File(directory, "self.zip");
        try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(new FileOutputStream(selfNamed))) {
            zos.putNextEntry(new java.util.zip.ZipEntry("self.zip"));
            zos.write("x".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        assertThrows(IOException.class, () -> IOUtil.unzip(selfNamed, directory));
    }

    // G048-03: zip left a source file or directory out of the archive when its name matched the archive (or the
    // directory created for it) ignoring case, in a case-sensitive directory
    @Test
    public void testZip_caseSensitiveSiblingsOfTheArchiveAreArchived() throws Exception {
        final File source = newCaseSensitiveDirectoryOrSkip("g048-zip");
        Files.write(new File(source, "Out.zip").toPath(), "real source file".getBytes(StandardCharsets.UTF_8));
        assertTrue(new File(source, "sub").mkdir());
        Files.write(new File(source, "sub/b.txt").toPath(), "b".getBytes(StandardCharsets.UTF_8));

        final File target = new File(source, "out.zip");
        IOUtil.zip(source, target);
        final java.util.List<String> names = zipEntryNames(target);
        assertTrue(names.contains("g048-zip/Out.zip"), names.toString());
        assertTrue(names.contains("g048-zip/sub/b.txt"), names.toString());
        assertFalse(names.contains("g048-zip/out.zip"), names.toString());

        final File target2 = new File(source, "Sub/out2.zip");
        IOUtil.zip(source, target2);
        final java.util.List<String> names2 = zipEntryNames(target2);
        assertTrue(names2.contains("g048-zip/sub/b.txt"), names2.toString());
        assertFalse(names2.contains("g048-zip/Sub/"), names2.toString());
    }

    // ---- deep review 2026-10-16 G048 end ----

    // ---- deep review 2026-10-16 verify G120 begin ----

    // G120: two case-sensitive sibling DIRECTORIES (Sub, sub) holding f.txt each are distinct; a hard link spelled through "y/.." is still refused
    @Test
    public void testCopyFile_caseSensitiveParentDirectoriesAreDistinct() throws Exception {
        final File directory = newCaseSensitiveDirectoryOrSkip("g120-parents");
        final File upperDir = new File(directory, "Sub");
        final File lowerDir = new File(directory, "sub");
        assertTrue(upperDir.mkdir());
        assertTrue(lowerDir.mkdir());
        assumeTrue(directory.list().length == 2, "the directory is not case-sensitive");
        final File upper = new File(upperDir, "f.txt");
        final File lower = new File(lowerDir, "f.txt");
        Files.write(upper.toPath(), "UPPER".getBytes(StandardCharsets.UTF_8));
        Files.write(lower.toPath(), "lower".getBytes(StandardCharsets.UTF_8));

        IOUtil.copyFile(upper, lower);
        assertEquals("UPPER", new String(Files.readAllBytes(lower.toPath()), StandardCharsets.UTF_8));

        final File link = new File(upperDir, "F.txt");
        try {
            Files.createLink(link.toPath(), upper.toPath());
        } catch (final IOException | UnsupportedOperationException e) {
            return;
        }
        assertThrows(IllegalArgumentException.class, () -> IOUtil.copyFile(upper, new File(upperDir, "y/../F.txt")));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.copyFile(link, upper));
        assertEquals("UPPER", new String(Files.readAllBytes(upper.toPath()), StandardCharsets.UTF_8));
    }

    // G120: in a case-sensitive directory an entry "A.zip" that is a hard link to the source archive "a.zip" is still refused
    @Test
    public void testUnzip_caseSensitiveHardLinkToTheSourceArchiveIsRefused() throws Exception {
        final File directory = newCaseSensitiveDirectoryOrSkip("g120-unzip");
        final File source = new File(directory, "a.zip");
        try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(new FileOutputStream(source))) {
            zos.putNextEntry(new java.util.zip.ZipEntry("A.zip"));
            zos.write("payload".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        try {
            Files.createLink(new File(directory, "A.zip").toPath(), source.toPath());
        } catch (final IOException | UnsupportedOperationException e) {
            return;
        }
        final long length = source.length();

        assertThrows(IOException.class, () -> IOUtil.unzip(source, directory));
        assertEquals(length, source.length());
        assertEquals(java.util.Arrays.asList("A.zip"), zipEntryNames(source));
    }

    // G120: in an ordinary (case-insensitive) directory, a source spelled in another case than the target still leaves
    // the archive, and the directory created for it, out of the archive (now decided by file identity, not Path.equals)
    @Test
    public void testZip_sourceSpelledInAnotherCaseStillExcludesTheArchive() throws Exception {
        assumeTrue(IOUtil.IS_OS_WINDOWS, "only Windows paths are equal ignoring case");
        final File source = tempFolder.resolve("g120-ZipSrc").toFile();
        assertTrue(source.mkdirs());
        Files.write(new File(source, "f.txt").toPath(), "f".getBytes(StandardCharsets.UTF_8));
        final File upper = tempFolder.resolve("G120-ZIPSRC").toFile();
        final File lower = tempFolder.resolve("g120-zipsrc").toFile();
        assumeTrue(upper.isDirectory() && lower.isDirectory(), "the temp directory is case-sensitive");

        IOUtil.zip(upper, new File(lower, "out.zip"));
        assertEquals(java.util.Arrays.asList("G120-ZIPSRC/", "G120-ZIPSRC/f.txt"), zipEntryNames(new File(source, "out.zip")));

        // again, now that the archive exists, and spelled "OUT.zip"
        IOUtil.zip(upper, new File(lower, "OUT.zip"));
        assertEquals(java.util.Arrays.asList("G120-ZIPSRC/", "G120-ZIPSRC/f.txt"), zipEntryNames(new File(source, "out.zip")));

        IOUtil.zip(upper, new File(lower, "New/o2.zip"));
        final java.util.List<String> names = zipEntryNames(new File(source, "new/o2.zip"));
        assertTrue(names.contains("G120-ZIPSRC/out.zip"), names.toString());
        assertFalse(names.stream().anyMatch(name -> name.toLowerCase().startsWith("g120-zipsrc/new")), names.toString());
    }

    // ---- deep review 2026-10-16 verify G120 end ----

    // ---- deep review 2026-10-16 G155 begin ----

    // G155-T1: in a case-sensitive directory an existing, DISTINCT file "A.zip" beside the source "a.zip" is an ordinary
    // extraction target (overwritten by the entry), not the source archive
    @Test
    public void testUnzip_existingCaseSensitiveSiblingOfTheSourceArchiveIsOverwritten() throws Exception {
        final File directory = newCaseSensitiveDirectoryOrSkip("g155-unzip");
        final File source = new File(directory, "a.zip");
        try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(new FileOutputStream(source))) {
            zos.putNextEntry(new java.util.zip.ZipEntry("A.zip"));
            zos.write("payload".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        final File sibling = new File(directory, "A.zip");
        Files.write(sibling.toPath(), "old".getBytes(StandardCharsets.UTF_8));
        assumeTrue(directory.list().length == 2, "the directory is not case-sensitive");
        final long length = source.length();

        IOUtil.unzip(source, directory);

        assertEquals("payload", new String(Files.readAllBytes(sibling.toPath()), StandardCharsets.UTF_8));
        assertEquals(length, source.length());
        assertEquals(java.util.Arrays.asList("A.zip"), zipEntryNames(source));
    }

    // G155-T2: a case-sensitive sibling "Out.zip" of the archive "out.zip" that shares the archive's creation time passes
    // the creation-time pre-filter, so the file-identity test decides - and it is a different file: archived
    @Test
    public void testZip_caseSensitiveSiblingWithTheArchivesCreationTimeIsArchived() throws Exception {
        final File source = newCaseSensitiveDirectoryOrSkip("g155-zip");
        final File sibling = new File(source, "Out.zip");
        final File target = new File(source, "out.zip");
        Files.write(sibling.toPath(), "real source file".getBytes(StandardCharsets.UTF_8));
        Files.write(target.toPath(), "old archive".getBytes(StandardCharsets.UTF_8));
        assumeTrue(source.list().length == 2, "the directory is not case-sensitive");
        final java.nio.file.attribute.FileTime creationTime = java.nio.file.attribute.FileTime.fromMillis(1_600_000_000_000L);
        Files.setAttribute(sibling.toPath(), "basic:creationTime", creationTime);
        Files.setAttribute(target.toPath(), "basic:creationTime", creationTime);

        IOUtil.zip(source, target);

        final java.nio.file.attribute.BasicFileAttributes targetAttrs = Files.readAttributes(target.toPath(),
                java.nio.file.attribute.BasicFileAttributes.class);
        assumeTrue(creationTime.equals(targetAttrs.creationTime()), "writing the archive changed its creation time");
        assertEquals(java.util.Arrays.asList("g155-zip/", "g155-zip/Out.zip"), zipEntryNames(target));
    }

    // G155-T3: a hard link "T.zip" to the archive "t.zip" in a case-sensitive directory is still the archive: left out
    @Test
    public void testZip_caseSensitiveHardLinkOfTheArchiveIsExcluded() throws Exception {
        final File source = newCaseSensitiveDirectoryOrSkip("g155-zip-link");
        final File target = new File(source, "t.zip");
        Files.write(new File(source, "f.txt").toPath(), "f".getBytes(StandardCharsets.UTF_8));
        Files.write(target.toPath(), "old archive".getBytes(StandardCharsets.UTF_8));
        try {
            Files.createLink(new File(source, "T.zip").toPath(), target.toPath());
        } catch (final IOException | UnsupportedOperationException e) {
            return;
        }
        assumeTrue(source.list().length == 3, "the directory is not case-sensitive");

        IOUtil.zip(source, target);

        assertEquals(java.util.Arrays.asList("g155-zip-link/", "g155-zip-link/f.txt"), zipEntryNames(target));
    }

    // ---- deep review 2026-10-16 G155 end ----

    // ---- deep review 2026-10-26 G048 begin ----

    private static boolean createJunctionG048(final File link, final File target) throws Exception {
        final Process process;
        try {
            process = new ProcessBuilder("cmd", "/c", "mklink", "/J", link.getAbsolutePath(), target.getAbsolutePath()).redirectErrorStream(true).start();
        } catch (final IOException e) {
            return false;
        }
        process.getInputStream().readAllBytes();
        return process.waitFor() == 0 && link.isDirectory();
    }

    // G048-01: unzip's traversal guard compared with Path.startsWith, which folds case on Windows, so in a case-sensitive
    // directory an entry "../OUT/evil.txt" extracted into the target "out" was written into its sibling "OUT"
    @Test
    public void testUnzip_entryEscapingIntoACaseSensitiveSiblingOfTheTargetIsRejected() throws Exception {
        final File directory = newCaseSensitiveDirectoryOrSkip("g048-unzip-slip");
        final File target = new File(directory, "out");
        final File sibling = new File(directory, "OUT");
        assumeTrue(target.mkdir(), "the target directory cannot be created");
        assumeTrue(sibling.mkdir(), "the directory is not case-sensitive");
        assumeTrue(directory.list().length == 2, "the directory is not case-sensitive");

        for (final String entryName : new String[] { "../OUT/evil.txt", "../OUT/d/", "x/../../OUT/evil.txt" }) {
            final File archive = new File(directory, "evil.zip");
            try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(new FileOutputStream(archive))) {
                zos.putNextEntry(new java.util.zip.ZipEntry(entryName));
                zos.closeEntry();
            }

            assertThrows(IOException.class, () -> IOUtil.unzip(archive, target), entryName);
            assertEquals(0, sibling.list().length, entryName);
        }

        // an in-target junction leading to the sibling is refused too; one leading inside the target is not
        final File inside = new File(target, "inside");
        assertTrue(inside.mkdir());
        final File toSibling = new File(target, "toSibling");
        final File toInside = new File(target, "toInside");
        try {
            if (createJunctionG048(toSibling, sibling) && createJunctionG048(toInside, inside)) {
                final File archive = new File(directory, "links.zip");
                try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(new FileOutputStream(archive))) {
                    zos.putNextEntry(new java.util.zip.ZipEntry("toSibling/evil.txt"));
                    zos.closeEntry();
                }
                assertThrows(IOException.class, () -> IOUtil.unzip(archive, target));
                assertEquals(0, sibling.list().length);

                final File archive2 = new File(directory, "links2.zip");
                try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(new FileOutputStream(archive2))) {
                    zos.putNextEntry(new java.util.zip.ZipEntry("toInside/ok.txt"));
                    zos.write("ok".getBytes(StandardCharsets.UTF_8));
                    zos.closeEntry();
                }
                IOUtil.unzip(archive2, target);
                assertEquals("ok", new String(Files.readAllBytes(new File(inside, "ok.txt").toPath()), StandardCharsets.UTF_8));
            }
        } finally {
            Files.deleteIfExists(toSibling.toPath());
            Files.deleteIfExists(toInside.toPath());
        }

        // an entry naming the target itself in the parent's spelling still lands in the target
        final File archive = new File(directory, "ok.zip");
        try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(new FileOutputStream(archive))) {
            zos.putNextEntry(new java.util.zip.ZipEntry("../out/a/b.txt"));
            zos.write("b".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        IOUtil.unzip(archive, target);
        assertEquals("b", new String(Files.readAllBytes(new File(target, "a/b.txt").toPath()), StandardCharsets.UTF_8));
        assertEquals(0, sibling.list().length);
    }

    // G048-02: a junction "J" leading to its case-sensitive sibling "j" was not recognised as a junction (Path.equals folds
    // case on Windows), so deleting the junction emptied the sibling through it and the size/list walks descended into it
    @Test
    public void testIsSymbolicLinkOrJunction_junctionToACaseSensitiveSiblingIsALink() throws Exception {
        final File directory = newCaseSensitiveDirectoryOrSkip("g048-junction");
        final File lower = new File(directory, "j");
        assertTrue(lower.mkdir());
        final File kept = new File(lower, "keep.txt");
        Files.write(kept.toPath(), "keep".getBytes(StandardCharsets.UTF_8));
        final File junction = new File(directory, "J");
        boolean junctionCreated = false;

        try {
            junctionCreated = createJunctionG048(junction, lower);
            assumeTrue(junctionCreated, "a junction cannot be created here");
            assumeTrue(directory.list().length == 2, "the directory is not case-sensitive");

            assertTrue(IOUtil.isSymbolicLinkOrJunction(junction));
            assertFalse(IOUtil.isSymbolicLinkOrJunction(lower));
            assertEquals(4L, IOUtil.sizeOfDirectory(directory));
            assertEquals(Arrays.asList("J", "j", "keep.txt"), IOUtil.listFiles(directory, true, false).stream().map(File::getName).sorted().toList());

            assertTrue(IOUtil.deleteRecursivelyIfExists(junction));
            assertFalse(junction.exists());
            assertEquals("keep", new String(Files.readAllBytes(kept.toPath()), StandardCharsets.UTF_8));
        } finally {
            // Only a junction this test created: without one, "J" may name the existing directory "j" itself.
            if (junctionCreated) {
                Files.deleteIfExists(junction.toPath());
            }
        }
    }

    // ---- deep review 2026-10-26 G048 end ----

    // ---- deep review 2026-10-26 verify G121 begin ----

    private static void zipEntriesG121(final File archive, final String... entryNames) throws IOException {
        try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(new FileOutputStream(archive))) {
            for (final String entryName : entryNames) {
                zos.putNextEntry(new java.util.zip.ZipEntry(entryName));
                if (!entryName.endsWith("/")) {
                    zos.write(entryName.getBytes(StandardCharsets.UTF_8));
                }
                zos.closeEntry();
            }
        }
    }

    // G048-01, second guard alone: an entry written through an in-target junction to a case-sensitive sibling of the target
    // ("out/toSibling" -> "OUT") passed the real-path check, which compared with the case-folding Path.startsWith only
    @Test
    public void testUnzip_entryThroughAJunctionToACaseSensitiveSiblingIsRejected() throws Exception {
        final File directory = newCaseSensitiveDirectoryOrSkip("g121-unzip-junction");
        final File target = new File(directory, "out");
        final File sibling = new File(directory, "OUT");
        assertTrue(target.mkdir());
        assumeTrue(sibling.mkdir() && directory.list().length == 2, "the directory is not case-sensitive");
        final File junction = new File(target, "toSibling");

        try {
            assumeTrue(createJunctionG048(junction, sibling), "a junction cannot be created here");
            final File archive = tempFolder.resolve("g121-junction.zip").toFile();
            zipEntriesG121(archive, "toSibling/evil.txt");

            assertThrows(IOException.class, () -> IOUtil.unzip(archive, target));
            assertEquals(0, sibling.list().length);
        } finally {
            Files.deleteIfExists(junction.toPath());
        }
    }

    // G121-01: a UNC target whose server and share are spelled in another case than the redirector reports them, holding a
    // junction to one of its own subdirectories: an entry under the junction resolves to a real path that spells the root
    // the redirector's way and is still inside the target (on JDK 21 it was refused once the real-path check compared the
    // root as spelled too; only the names below the root may be compared that way)
    @Test
    public void testUnzip_uncTargetSpelledInAnotherCaseKeepsEntriesUnderAnInTargetJunction() throws Exception {
        assumeTrue(IOUtil.IS_OS_WINDOWS, "administrative shares and junctions are Windows-only");
        final File directory = tempFolder.resolve("g121-unc").toFile();
        assertTrue(directory.mkdirs());
        final File inside = new File(directory, "inside");
        assertTrue(inside.mkdir());
        final File junction = new File(directory, "toInside");
        final String absolute = directory.getAbsolutePath();
        assumeTrue(absolute.length() > 2 && absolute.charAt(1) == ':', "the temp dir is not on a drive letter: " + absolute);
        final File uncDirectory = new File("\\\\localhost\\" + absolute.charAt(0) + "$" + absolute.substring(2));

        try {
            assumeTrue(createJunctionG048(junction, inside), "a junction cannot be created here");
            assumeTrue(uncDirectory.isDirectory(), "administrative share not reachable: " + uncDirectory);
            // the redirector keeps the spelling its connection was opened with; the target is spelled the other way round
            final String reportedRoot = new File(uncDirectory, "toInside").toPath().toRealPath().getRoot().toString();
            final String upperRoot = reportedRoot.toUpperCase(java.util.Locale.ROOT);
            final String otherRoot = upperRoot.equals(reportedRoot) ? reportedRoot.toLowerCase(java.util.Locale.ROOT) : upperRoot;
            assumeTrue(!otherRoot.equals(reportedRoot), "no other spelling of " + reportedRoot);
            final File uncTarget = new File(otherRoot + absolute.substring(3));
            assumeTrue(uncTarget.isDirectory(), "administrative share not reachable: " + uncTarget);
            final File archive = tempFolder.resolve("g121-unc.zip").toFile();
            zipEntriesG121(archive, "toInside/a.txt", "b.txt");

            IOUtil.unzip(archive, uncTarget);

            assertEquals("toInside/a.txt", new String(Files.readAllBytes(new File(inside, "a.txt").toPath()), StandardCharsets.UTF_8));
            assertEquals("b.txt", new String(Files.readAllBytes(new File(directory, "b.txt").toPath()), StandardCharsets.UTF_8));
        } finally {
            Files.deleteIfExists(junction.toPath());
        }
    }

    // G048-02: a junction "dir/K" to the same name under a case-sensitive sibling directory ("DIR/K") differs from its
    // unredirected path only in a parent's case: it is still a junction, so the walks and the delete do not go through it
    @Test
    public void testIsSymbolicLinkOrJunction_junctionToTheSameNameUnderACaseSensitiveSiblingIsALink() throws Exception {
        final File directory = newCaseSensitiveDirectoryOrSkip("g121-junction");
        final File lower = new File(directory, "dir");
        final File upper = new File(directory, "DIR");
        assertTrue(lower.mkdir());
        assumeTrue(upper.mkdir() && directory.list().length == 2, "the directory is not case-sensitive");
        final File target = new File(upper, "K");
        assertTrue(target.mkdir());
        final File kept = new File(target, "keep.txt");
        Files.write(kept.toPath(), "keep".getBytes(StandardCharsets.UTF_8));
        final File junction = new File(lower, "K");

        try {
            assumeTrue(createJunctionG048(junction, target), "a junction cannot be created here");

            assertTrue(IOUtil.isSymbolicLinkOrJunction(junction));
            assertFalse(IOUtil.isSymbolicLinkOrJunction(target));
            assertEquals(4L, IOUtil.sizeOfDirectory(directory));
            final java.util.List<String> expected = Arrays.asList("DIR", "K", "K", "dir", "keep.txt");
            assertEquals(expected, com.landawn.abacus.util.stream.Stream.listFiles(directory, true).map(File::getName).sorted().toList());
            assertEquals(expected, Seq.listFiles(directory, true).map(File::getName).sorted().toList());

            assertTrue(IOUtil.deleteRecursivelyIfExists(junction));
            assertFalse(junction.exists());
            assertEquals("keep", new String(Files.readAllBytes(kept.toPath()), StandardCharsets.UTF_8));
        } finally {
            Files.deleteIfExists(junction.toPath());
        }
    }

    // G048-02 neighbours: outside case-sensitive directories the answers are unchanged - a junction is a link in every
    // spelling (other case, lower-case drive letter, 8.3 short name), its target and a plain directory are not
    @Test
    public void testIsSymbolicLinkOrJunction_spellingsOutsideCaseSensitiveDirectoriesUnchanged() throws Exception {
        assumeTrue(IOUtil.IS_OS_WINDOWS, "junctions are Windows-only");
        final File directory = tempFolder.resolve("g121-spellings").toFile();
        assertTrue(directory.mkdirs());
        final File target = new File(directory, "Target");
        assertTrue(target.mkdir());
        final File junction = new File(directory, "LongJunctionName");

        try {
            assumeTrue(createJunctionG048(junction, target), "a junction cannot be created here");

            for (final String spelling : new String[] { "LongJunctionName", "longjunctionname", "LONGJUNCTIONNAME" }) {
                assertTrue(IOUtil.isSymbolicLinkOrJunction(new File(directory, spelling)), spelling);
            }
            final String absolute = junction.getAbsolutePath();
            assertTrue(IOUtil.isSymbolicLinkOrJunction(new File(Character.toLowerCase(absolute.charAt(0)) + absolute.substring(1))));

            for (final String spelling : new String[] { "Target", "target", "TARGET" }) {
                assertFalse(IOUtil.isSymbolicLinkOrJunction(new File(directory, spelling)), spelling);
            }

            final File shortName = new File(directory, "LONGJU~1");
            if (shortName.isDirectory()) { // 8.3 names can be disabled on the volume
                assertTrue(IOUtil.isSymbolicLinkOrJunction(shortName));
            }
        } finally {
            Files.deleteIfExists(junction.toPath());
        }
    }

    // ---- deep review 2026-10-26 verify G121 end ----

    @TempDir
    Path tempDir;

    private static final class FailingInputStream extends InputStream {
        boolean closed;

        @Override
        public int read() throws IOException {
            throw new IOException("boom");
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            throw new IOException("boom");
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private static final class FailingReader extends Reader {
        @Override
        public int read(char[] cbuf, int off, int len) throws IOException {
            throw new IOException("boom");
        }

        @Override
        public void close() {
        }
    }

    /** Returns 0 from every bulk read, -1 from single-byte reads. */
    private static final class ZeroInputStream extends InputStream {
        @Override
        public int read() {
            return -1;
        }

        @Override
        public int read(byte[] b, int off, int len) {
            return 0;
        }
    }

    /** Returns 0 from every bulk read, -1 from single-char reads. */
    private static final class ZeroReader extends Reader {
        @Override
        public int read() {
            return -1;
        }

        @Override
        public int read(char[] cbuf, int off, int len) {
            return 0;
        }

        @Override
        public void close() {
        }
    }

    private static final class FailingOutputStream extends OutputStream {
        @Override
        public void write(int b) throws IOException {
            throw new IOException("boom");
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            throw new IOException("boom");
        }
    }

    /** A charset that is not from java.base, delegating to UTF-8. */
    private static final class CustomUtf8 extends Charset {
        CustomUtf8() {
            super("x-custom-utf8-gap", new String[0]);
        }

        @Override
        public boolean contains(Charset cs) {
            return cs instanceof CustomUtf8;
        }

        @Override
        public CharsetDecoder newDecoder() {
            return StandardCharsets.UTF_8.newDecoder();
        }

        @Override
        public CharsetEncoder newEncoder() {
            return StandardCharsets.UTF_8.newEncoder();
        }
    }

    @Test
    public void testReadBytesInputStreamFailureWrapped() {
        assertThrows(UncheckedIOException.class, () -> IOUtil.readBytes(new FailingInputStream(), 0, 10));
    }

    @Test
    public void testReadLinesReaderFailureWrapped() {
        assertThrows(UncheckedIOException.class, () -> IOUtil.readLines(new FailingReader(), 0, 3));
    }

    @Test
    public void testReadLastLineReaderFailureWrapped() {
        assertThrows(UncheckedIOException.class, () -> IOUtil.readLastLine(new FailingReader()));
    }

    @Test
    public void testReadLineReaderFailureWrapped() {
        assertThrows(UncheckedIOException.class, () -> IOUtil.readLine(new FailingReader(), 1));
    }

    @Test
    public void testZeroProgressReadsTreatedAsEnd() {
        assertEquals(0, IOUtil.readAllBytes(new ZeroInputStream()).length);
        assertEquals(0, IOUtil.readChars(new ZeroReader(), 0, 10).length);
        assertEquals("", IOUtil.readToString(new ZeroReader(), 0, 10));
    }

    @Test
    public void testReadAllToStringWithNonJavaBaseCharset() {
        final String text = "hello é world";
        final String result = IOUtil.readAllToString(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)), new CustomUtf8());
        assertEquals(text, result);
    }

    @Test
    public void testWriteLineNullObject() throws IOException {
        final StringWriter sw = new StringWriter();
        IOUtil.writeLine(null, sw, true);
        assertEquals("null\n", sw.toString());
    }

    @Test
    public void testWriteLinesIteratorFailurePropagates() {
        final Iterable<String> lines = new ArrayList<String>(Arrays.asList("a")) {
            private static final long serialVersionUID = 1L;

            @Override
            public Iterator<String> iterator() {
                throw new IllegalStateException("no iterator");
            }
        };
        final StringWriter sw = new StringWriter();
        assertThrows(IllegalStateException.class, () -> IOUtil.writeLines(lines, sw, true));
        assertEquals("", sw.toString());
    }

    @Test
    public void testWriteEmptyCharArray() throws IOException {
        final ByteArrayOutputStream bos = new ByteArrayOutputStream();
        IOUtil.write(new char[0], bos);
        assertEquals(0, bos.size());

        final StringWriter sw = new StringWriter();
        IOUtil.write(new char[0], sw);
        assertEquals("", sw.toString());
    }

    @Test
    public void testNewFileOutputStreamUnderRegularFileFails() throws IOException {
        final File plain = Files.write(tempDir.resolve("plain.txt"), new byte[] { 1 }).toFile();
        final File child = new File(plain, "child.txt");
        assertThrows(UncheckedIOException.class, () -> IOUtil.newFileOutputStream(child, true));
        assertThrows(UncheckedIOException.class, () -> IOUtil.newFileWriter(child, StandardCharsets.UTF_8));
        assertThrows(UncheckedIOException.class, () -> IOUtil.newFileWriter(child, StandardCharsets.UTF_8, true));
    }

    @Test
    public void testCompressionStreamConstructionFailures() {
        assertThrows(UncheckedIOException.class, () -> IOUtil.newSnappyInputStream(new FailingInputStream()));
        assertThrows(UncheckedIOException.class, () -> IOUtil.newGZIPInputStream(new ByteArrayInputStream(new byte[] { 1, 2, 3, 4 }), 512));
        assertThrows(UncheckedIOException.class, () -> IOUtil.newGZIPOutputStream(new FailingOutputStream()));
        assertThrows(UncheckedIOException.class, () -> IOUtil.newGZIPOutputStream(new FailingOutputStream(), 512));
        assertThrows(UncheckedIOException.class, () -> IOUtil.newBrotliInputStream(new FailingInputStream()));
    }

    @Test
    public void testContentEqualsStreamFailuresWrapped() {
        assertThrows(UncheckedIOException.class, () -> IOUtil.contentEquals(new FailingInputStream(), new ByteArrayInputStream(new byte[] { 1 })));
        assertThrows(UncheckedIOException.class, () -> IOUtil.contentEquals(new FailingReader(), new StringReader("a")));
        assertThrows(UncheckedIOException.class, () -> IOUtil.contentEqualsIgnoreEOL(new FailingReader(), new StringReader("a")));
    }

    @Test
    public void testContentEqualsZeroProgressStreams() {
        assertTrue(IOUtil.contentEquals(new ZeroInputStream(), new ByteArrayInputStream(new byte[0])));
        assertFalse(IOUtil.contentEquals(new ZeroInputStream(), new ByteArrayInputStream(new byte[] { 1 })));
        assertTrue(IOUtil.contentEquals(new ZeroReader(), new StringReader("")));
        assertFalse(IOUtil.contentEquals(new ZeroReader(), new StringReader("x")));
    }

    @Test
    public void testCloseAllQuietlyCollectsErrors() {
        final Error first = new Error("first");
        final Error second = new Error("second");
        final AutoCloseable c1 = () -> {
            throw first;
        };
        final AutoCloseable c2 = () -> {
            throw second;
        };
        final Error thrown = assertThrows(Error.class, () -> IOUtil.closeAllQuietly(Arrays.asList(c1, c2)));
        assertSame(first, thrown);
        assertEquals(1, thrown.getSuppressed().length);
        assertSame(second, thrown.getSuppressed()[0]);
    }

    @Test
    public void testTransferFileChannelsSourceAtEnd() throws IOException {
        final Path src = tempDir.resolve("src.bin");
        final Path dst = tempDir.resolve("dst.bin");
        Files.write(src, new byte[] { 1, 2, 3 });

        try (FileChannel in = FileChannel.open(src, StandardOpenOption.READ);
             FileChannel out = FileChannel.open(dst, StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
            in.position(3);
            assertEquals(0, IOUtil.transfer(in, out));
        }

        assertEquals(0, Files.size(dst));
    }

    @Test
    public void testForEachLineInputStreamFailureDoesNotCloseCaller() {
        final FailingInputStream is = new FailingInputStream();
        final List<String> seen = new ArrayList<>();
        assertThrows(UncheckedIOException.class, () -> IOUtil.forEachLine(is, seen::add));
        assertFalse(is.closed);
        assertTrue(seen.isEmpty());
    }

    @Test
    public void testWalkIteratorExhausted() throws IOException {
        final File dir = Files.createDirectory(tempDir.resolve("walkme")).toFile();
        Files.write(new File(dir, "a.txt").toPath(), new byte[] { 1 });

        try (Stream<File> s = IOUtil.walk(dir, false, false)) {
            final Iterator<File> iter = s.iterator();
            assertTrue(iter.hasNext());
            assertEquals("a.txt", iter.next().getName());
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }
    }

    @Test
    public void testCloseHttpUrlConnectionDisconnects() throws IOException {
        final java.net.URLConnection conn = new java.net.URL("http://localhost:1/never-connected").openConnection();
        assertTrue(conn instanceof java.net.HttpURLConnection);
        IOUtil.close(conn);
        IOUtil.close((java.net.URLConnection) null);
    }

    @Test
    public void testIsSymbolicLinkOrJunctionInvalidPath() {
        assertFalse(IOUtil.isSymbolicLinkOrJunction(new File(tempDir.toFile(), "bad" + (char) 0 + "name")));
    }

    @Test
    public void testContentEqualsFileEdgeCases() throws IOException {
        final File a = Files.write(tempDir.resolve("a.txt"), "x\n".getBytes(StandardCharsets.UTF_8)).toFile();
        final File missing = tempDir.resolve("missing.txt").toFile();
        final File dir = tempDir.toFile();

        assertThrows(IllegalArgumentException.class, () -> IOUtil.contentEquals(a, dir));
        assertFalse(IOUtil.contentEquals(a, missing));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.contentEqualsIgnoreEOL(a, dir, "UTF-8"));
        assertFalse(IOUtil.contentEqualsIgnoreEOL(a, missing, "UTF-8"));
    }

    @Test
    public void testCheckFileExistsRejectsDirectory() {
        final File dir = tempDir.toFile();
        assertThrows(IllegalArgumentException.class, () -> IOUtil.checkFileExists(dir, false, "file"));
    }

    @Test
    public void testReadAllBytesOfOpenedFile_UnderReportedLengthAndZeroMaxLengthShortCircuits() throws Exception {
        final File backing = Files.write(tempDir.resolve("growing.bin"), "abcdefg".getBytes(StandardCharsets.UTF_8)).toFile();
        final File underReporting = new File(backing.getPath()) {
            private static final long serialVersionUID = 1L;

            @Override
            public long length() {
                return 3L;
            }
        };
        assertArrayEquals("abcdefg".getBytes(StandardCharsets.UTF_8), IOUtil.readAllBytes(underReporting));

        final InputStream untouched = new InputStream() {
            @Override
            public int read() {
                throw new AssertionError("InputStream must not be read when maxLength/count is 0");
            }

            @Override
            public int read(final byte[] b, final int off, final int len) {
                throw new AssertionError("InputStream must not be read when maxLength/count is 0");
            }
        };
        assertEquals(0, IOUtil.readChars(untouched, StandardCharsets.UTF_8, 50L, 0).length);
        assertEquals("", IOUtil.readToString(untouched, StandardCharsets.UTF_8, 50L, 0));
        assertTrue(IOUtil.readLines(untouched, StandardCharsets.UTF_8, 50, 0).isEmpty());

        final char[] buf = new char[4];
        assertEquals(0, IOUtil.read(backing, StandardCharsets.UTF_8, buf, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.read(tempDir.toFile(), StandardCharsets.UTF_8, buf, 0, 0));
        assertThrows(IOException.class, () -> IOUtil.read(tempDir.resolve("absent.txt").toFile(), StandardCharsets.UTF_8, buf, 0, 0));
    }

    @Test
    public void testExactLineReader_SkipLineAndTrailingCrAtEofWithoutReset() throws IOException {
        final String content = "l0\nl1\r\nl2\r";

        final Reader strictMarkReader = new Reader() {
            private int pos;
            private int markPos = -1;

            @Override
            public int read(final char[] cbuf, final int off, final int len) {
                if (len == 0) {
                    return 0;
                }
                if (pos >= content.length()) {
                    return -1;
                }
                cbuf[off] = content.charAt(pos++);
                return 1;
            }

            @Override
            public boolean markSupported() {
                return true;
            }

            @Override
            public void mark(final int readAheadLimit) {
                markPos = pos;
            }

            @Override
            public void reset() throws IOException {
                if (pos >= content.length()) {
                    throw new IOException("reset() must not be called at EOF");
                }
                pos = markPos;
            }

            @Override
            public void close() {
            }
        };

        assertEquals(Arrays.asList("l1", "l2"), IOUtil.readLines(strictMarkReader, 1, 5));

        final Reader unbufferedReader = new Reader() {
            private final String text = "a\r\nb\rc\n\nd";
            private int pos;

            @Override
            public int read(final char[] cbuf, final int off, final int len) {
                if (len == 0) {
                    return 0;
                }
                if (pos >= text.length()) {
                    return -1;
                }
                cbuf[off] = text.charAt(pos++);
                return 1;
            }

            @Override
            public void close() {
            }
        };

        assertEquals(Arrays.asList("b", "c", ""), IOUtil.readLines(unbufferedReader, 1, 3));
        final char[] rest = new char[4];
        assertEquals(1, unbufferedReader.read(rest, 0, 4));
        assertEquals('d', rest[0]);

        assertEquals("l2", IOUtil.readLine(new StringReader(content), 2));
        assertNull(IOUtil.readLine(new StringReader(content), 5));
    }

    @Test
    public void testWriteCharSequence_EmptyWritesNothingAndDoesNotCallAppend() throws IOException {
        final java.util.concurrent.atomic.AtomicInteger streamFlushes = new java.util.concurrent.atomic.AtomicInteger();
        final ByteArrayOutputStream baos = new ByteArrayOutputStream() {
            @Override
            public void flush() {
                streamFlushes.incrementAndGet();
            }
        };

        IOUtil.write("", StandardCharsets.UTF_16, baos, false);
        assertEquals(0, baos.size(), "Empty CharSequence with UTF-16 must write no bytes");
        assertEquals(0, streamFlushes.get());

        IOUtil.write("", StandardCharsets.UTF_16, baos, true);
        assertEquals(0, baos.size());
        assertEquals(1, streamFlushes.get());

        IOUtil.write((CharSequence) null, StandardCharsets.UTF_8, baos, false);
        assertEquals("null", baos.toString(StandardCharsets.UTF_8));

        if (Charset.isSupported("ISO-2022-CN")) {
            final Charset decodeOnly = Charset.forName("ISO-2022-CN");
            if (!decodeOnly.canEncode()) {
                assertThrows(UnsupportedOperationException.class, () -> IOUtil.write("", decodeOnly, new ByteArrayOutputStream(), false));
            }
        }

        final java.util.concurrent.atomic.AtomicInteger writerFlushes = new java.util.concurrent.atomic.AtomicInteger();
        final Writer strictEmptyWriter = new Writer() {
            @Override
            public void write(final char[] cbuf, final int off, final int len) {
                throw new AssertionError("write() must not be called for empty CharSequence");
            }

            @Override
            public Writer append(final CharSequence csq) {
                throw new AssertionError("append() must not be called for empty CharSequence");
            }

            @Override
            public void flush() {
                writerFlushes.incrementAndGet();
            }

            @Override
            public void close() {
            }
        };

        IOUtil.write("", strictEmptyWriter, false);
        assertEquals(0, writerFlushes.get());
        IOUtil.write("", strictEmptyWriter, true);
        assertEquals(1, writerFlushes.get());

        final StringWriter sw = new StringWriter();
        IOUtil.write((CharSequence) null, sw, false);
        assertEquals("null", sw.toString());

        final File utf16File = tempDir.resolve("empty-utf16.txt").toFile();
        IOUtil.write("", StandardCharsets.UTF_16, utf16File);
        assertEquals(0L, utf16File.length());
        IOUtil.append("", StandardCharsets.UTF_16, utf16File);
        assertEquals(0L, utf16File.length());
    }

    @Test
    public void testAppendLines_IteratorRejectsDirectoryAndDotSegmentBeforePolling() {
        final Iterator<String> failingIterator = new Iterator<>() {
            @Override
            public boolean hasNext() {
                throw new AssertionError("Iterator must not be polled when targetFile is invalid");
            }

            @Override
            public String next() {
                throw new NoSuchElementException();
            }
        };

        assertThrows(IllegalArgumentException.class, () -> IOUtil.appendLines(failingIterator, StandardCharsets.UTF_8, tempDir.toFile()));

        final File dotSegmentTarget = new File(tempDir.toFile(), "uncreated-dir/.");
        assertThrows(IllegalArgumentException.class, () -> IOUtil.appendLines(failingIterator, StandardCharsets.UTF_8, dotSegmentTarget));
        assertFalse(new File(tempDir.toFile(), "uncreated-dir").exists());
    }

    @Test
    public void testTransfer_RejectsSameChannelInstance() throws IOException {
        final Path file = Files.write(tempDir.resolve("self-transfer.bin"), "hello".getBytes(StandardCharsets.UTF_8));

        try (FileChannel ch = FileChannel.open(file, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            assertThrows(IllegalArgumentException.class, () -> IOUtil.transfer(ch, ch));
            assertEquals(0L, ch.position());
        }

        assertEquals("hello", Files.readString(file));
    }

    @Test
    public void testTransfer_AcceptsSameNonSeekableDuplexChannelInstance() throws IOException {
        final byte[] data = new byte[20000];

        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) (i * 31 + 7);
        }

        final DuplexEchoChannel channel = new DuplexEchoChannel(data);

        assertEquals(data.length, IOUtil.transfer(channel, channel));
        assertArrayEquals(data, channel.sink.toByteArray());
    }

    /** Non-seekable duplex test double: reads come from a fixed byte source, writes go to a separate sink. */
    private static final class DuplexEchoChannel implements ReadableByteChannel, WritableByteChannel {
        private final ByteBuffer source;
        private final ByteArrayOutputStream sink = new ByteArrayOutputStream();
        private boolean open = true;

        DuplexEchoChannel(final byte[] data) {
            source = ByteBuffer.wrap(data);
        }

        @Override
        public int read(final ByteBuffer dst) {
            if (!source.hasRemaining()) {
                return -1;
            }

            final int count = Math.min(dst.remaining(), source.remaining());
            final ByteBuffer slice = source.slice();
            slice.limit(count);
            dst.put(slice);
            source.position(source.position() + count);
            return count;
        }

        @Override
        public int write(final ByteBuffer src) {
            final int count = src.remaining();
            final byte[] bytes = new byte[count];
            src.get(bytes);
            sink.write(bytes, 0, count);
            return count;
        }

        @Override
        public boolean isOpen() {
            return open;
        }

        @Override
        public void close() {
            open = false;
        }
    }

    @Test
    public void testMap_RejectsDotSegmentOnMissingDirectoryInTwoArgOverload() {
        final File missingDot = new File(tempDir.toFile(), "missing-parent/.");
        final File missingDotDot = new File(tempDir.toFile(), "missing-parent/..");

        assertThrows(IllegalArgumentException.class, () -> IOUtil.map(missingDot));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.map(missingDotDot, FileChannel.MapMode.READ_WRITE));
        assertFalse(new File(tempDir.toFile(), "missing-parent").exists());
    }

    @Test
    public void testSimplifyPath_ExtendedUncWithDotAfterQuestionMarkPreservesRoot() {
        assertEquals("//?/UNC/host/share/x", IOUtil.simplifyPath("//?/./UNC/host/share/../../x"));
        assertEquals("//?/UNC/host/share", IOUtil.simplifyPath("\\\\?\\.\\UNC\\host\\share\\..\\.."));
        assertEquals("//./UNC/x", IOUtil.simplifyPath("//./UNC/../x"));
        assertEquals("//./UNC/x", IOUtil.simplifyPath("//./UNC/host/share/../../x"));
    }

    @Test
    public void testCloseSuppressing_AttachesErrorAndRestoresInterruptStatus() {
        final IOException primary1 = new IOException("primary");
        final AssertionError cleanupError = new AssertionError("cleanup error");
        IOUtil.closeSuppressing(() -> {
            throw cleanupError;
        }, primary1);
        assertEquals(1, primary1.getSuppressed().length);
        assertSame(cleanupError, primary1.getSuppressed()[0]);

        final IOException primary2 = new IOException("primary2");
        final InterruptedException interrupted = new InterruptedException("close interrupted");
        try {
            Thread.interrupted();
            IOUtil.closeSuppressing(() -> {
                throw interrupted;
            }, primary2);
            assertTrue(Thread.interrupted(), "Interrupt status must be restored when close() throws InterruptedException");
            assertEquals(1, primary2.getSuppressed().length);
            assertSame(interrupted, primary2.getSuppressed()[0]);
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    public void closeSuppressingValidatesBeforeClosingAndSkipsSelfSuppression() {
        final int[] calls = { 0 };
        assertThrows(IllegalArgumentException.class, () -> IOUtil.closeSuppressing(() -> calls[0]++, null));
        assertEquals(0, calls[0]);

        final IOException primary = new IOException("read and close");
        IOUtil.closeSuppressing(() -> {
            calls[0]++;
            throw primary;
        }, primary);
        assertEquals(1, calls[0]);
        assertEquals(0, primary.getSuppressed().length);
    }

    @Test
    public void testCopyFile_NoFollowLinksDistinctSymlinksDanglingAndDirLinks() throws IOException {
        final Path realFile = Files.writeString(tempDir.resolve("real.txt"), "payload");
        final Path link1 = tempDir.resolve("link1.txt");
        assumeTrue(trySymlink(link1, realFile), SYMLINK_UNSUPPORTED);

        final Path link2 = tempDir.resolve("link2.txt");
        Files.createSymbolicLink(link2, realFile);

        IOUtil.copyFile(link1.toFile(), link2.toFile(), false, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.LinkOption.NOFOLLOW_LINKS);
        assertTrue(Files.isSymbolicLink(link2));
        assertEquals(realFile, Files.readSymbolicLink(link2));

        final Path dangling1 = tempDir.resolve("dangling1");
        final Path dangling2 = tempDir.resolve("dangling2");
        Files.createSymbolicLink(dangling1, Path.of("sub/../absent-target"));
        Files.createSymbolicLink(dangling2, Path.of("absent-target"));
        IOUtil.copyFile(dangling1.toFile(), dangling2.toFile(), false, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.LinkOption.NOFOLLOW_LINKS);
        assertEquals(Files.readSymbolicLink(dangling1), Files.readSymbolicLink(dangling2));

        final Path dirA = Files.createDirectory(tempDir.resolve("dirA"));
        final Path dirB = Files.createDirectory(tempDir.resolve("dirB"));
        final Path dirLink1 = tempDir.resolve("dirLink1");
        final Path dirLink2 = tempDir.resolve("dirLink2");
        Files.createSymbolicLink(dirLink1, dirA);
        Files.createSymbolicLink(dirLink2, dirB);
        IOUtil.copyFile(dirLink1.toFile(), dirLink2.toFile(), false, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.LinkOption.NOFOLLOW_LINKS);
        assertTrue(Files.isSymbolicLink(dirLink2));
        assertEquals(dirA, Files.readSymbolicLink(dirLink2));

        assertThrows(IllegalArgumentException.class, () -> IOUtil.copyFile(link1.toFile(), link1.toFile(), false,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.LinkOption.NOFOLLOW_LINKS));
        final Path sub = Files.createDirectory(tempDir.resolve("sub"));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.copyFile(link1.toFile(), sub.resolve("../link1.txt").toFile(), false,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.LinkOption.NOFOLLOW_LINKS));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.copyFile(dirLink1.toFile(), dirA.toFile(), false,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.LinkOption.NOFOLLOW_LINKS));
    }

    @Test
    public void testCopyFile_NoFollowLinksLinkOntoItsOwnTargetIsRejectedAndKeepsData() throws IOException {
        final Path realFile = Files.writeString(tempDir.resolve("real.txt"), "precious");
        final Path absoluteLink = tempDir.resolve("abs-link.txt");
        assumeTrue(trySymlink(absoluteLink, realFile), SYMLINK_UNSUPPORTED);

        final Path relativeLink = tempDir.resolve("rel-link.txt");
        Files.createSymbolicLink(relativeLink, Path.of("real.txt"));

        final Path sub = Files.createDirectory(tempDir.resolve("other"));
        final Path linkInOtherDir = sub.resolve("link.txt");
        Files.createSymbolicLink(linkInOtherDir, realFile);

        for (final Path link : List.of(absoluteLink, relativeLink, linkInOtherDir)) {
            assertThrows(IllegalArgumentException.class, () -> IOUtil.copyFile(link.toFile(), realFile.toFile(), false,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.LinkOption.NOFOLLOW_LINKS), link.toString());

            assertFalse(Files.isSymbolicLink(realFile), link.toString());
            assertEquals("precious", Files.readString(realFile), link.toString());
        }

        // Not affected: a link copied onto another, unrelated file still replaces it with a link.
        final Path unrelated = Files.writeString(tempDir.resolve("unrelated.txt"), "old");
        IOUtil.copyFile(absoluteLink.toFile(), unrelated.toFile(), false, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.LinkOption.NOFOLLOW_LINKS);
        assertTrue(Files.isSymbolicLink(unrelated));
        assertEquals("precious", Files.readString(realFile));
    }

    // A link copied as a link must not replace an entry of its own chain: link1 -> link2 -> real.txt copied onto link2
    // would leave link2 pointing at itself, and copied onto real.txt would destroy the data.
    @Test
    public void testCopyFile_NoFollowLinksLinkOntoAnEntryOfItsOwnChainIsRejected() throws IOException {
        final Path realFile = Files.writeString(tempDir.resolve("real.txt"), "precious");
        final Path link2 = tempDir.resolve("link2.txt");
        assumeTrue(trySymlink(link2, Path.of("real.txt")), SYMLINK_UNSUPPORTED);

        final Path link1 = tempDir.resolve("link1.txt");
        Files.createSymbolicLink(link1, link2);

        final Path sub = Files.createDirectory(tempDir.resolve("other"));
        final Path relativeLink0 = sub.resolve("link0.txt");
        Files.createSymbolicLink(relativeLink0, Path.of("../link1.txt"));

        for (final Path link : List.of(link1, relativeLink0)) {
            for (final Path destination : List.of(link2, sub.resolve("../link2.txt"), realFile)) {
                final String message = link + " -> " + destination;

                assertThrows(IllegalArgumentException.class, () -> IOUtil.copyFile(link.toFile(), destination.toFile(), false,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.LinkOption.NOFOLLOW_LINKS), message);

                assertEquals(Path.of("real.txt"), Files.readSymbolicLink(link2), message);
                assertFalse(Files.isSymbolicLink(realFile), message);
                assertEquals("precious", Files.readString(realFile), message);
            }
        }

        assertThrows(IllegalArgumentException.class, () -> IOUtil.copyFile(relativeLink0.toFile(), link1.toFile(), false,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.LinkOption.NOFOLLOW_LINKS));
        assertEquals(link2, Files.readSymbolicLink(link1));

        // Not on the chain: a sibling link to the same final target, and a link that points back at the source.
        final Path sibling = tempDir.resolve("sibling.txt");
        Files.createSymbolicLink(sibling, realFile);
        IOUtil.copyFile(link1.toFile(), sibling.toFile(), false, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.LinkOption.NOFOLLOW_LINKS);
        assertEquals(link2, Files.readSymbolicLink(sibling));

        final Path pointsAtSource = tempDir.resolve("points-at-source.txt");
        Files.createSymbolicLink(pointsAtSource, link1);
        IOUtil.copyFile(link1.toFile(), pointsAtSource.toFile(), false, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.LinkOption.NOFOLLOW_LINKS);
        assertEquals(link2, Files.readSymbolicLink(pointsAtSource));
        assertEquals("precious", Files.readString(pointsAtSource));
    }

    @Test
    public void testCopyFile_NoFollowLinksDanglingAndLoopingChains() throws IOException {
        final Path dangling2 = tempDir.resolve("dangling2");
        assumeTrue(trySymlink(dangling2, Path.of("absent-target")), SYMLINK_UNSUPPORTED);

        final Path dangling1 = tempDir.resolve("dangling1");
        Files.createSymbolicLink(dangling1, Path.of("dangling2"));

        // dangling1 -> dangling2 -> (nothing): the chain is still walked as far as its links exist.
        assertThrows(IllegalArgumentException.class, () -> IOUtil.copyFile(dangling1.toFile(), dangling2.toFile(), false,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.LinkOption.NOFOLLOW_LINKS));
        assertEquals(Path.of("absent-target"), Files.readSymbolicLink(dangling2));

        // A second dangling link to the same missing target is not on that chain.
        final Path danglingSibling = tempDir.resolve("dangling-sibling");
        Files.createSymbolicLink(danglingSibling, Path.of("absent-target"));
        IOUtil.copyFile(dangling1.toFile(), danglingSibling.toFile(), false, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.LinkOption.NOFOLLOW_LINKS);
        assertEquals(Path.of("dangling2"), Files.readSymbolicLink(danglingSibling));

        // A chain that loops (loopA -> loopB -> loopA) ends the walk: an entry on it is refused, any other is replaced.
        final Path loopA = tempDir.resolve("loopA");
        final Path loopB = tempDir.resolve("loopB");
        final Path intoLoop = tempDir.resolve("into-loop");
        Files.createSymbolicLink(loopA, Path.of("loopB"));
        Files.createSymbolicLink(loopB, Path.of("loopA"));
        Files.createSymbolicLink(intoLoop, Path.of("loopA"));

        assertThrows(IllegalArgumentException.class, () -> IOUtil.copyFile(intoLoop.toFile(), loopB.toFile(), false,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.LinkOption.NOFOLLOW_LINKS));
        assertEquals(Path.of("loopA"), Files.readSymbolicLink(loopB));

        final Path plain = Files.writeString(tempDir.resolve("plain.txt"), "old");
        IOUtil.copyFile(intoLoop.toFile(), plain.toFile(), false, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.LinkOption.NOFOLLOW_LINKS);
        assertEquals(Path.of("loopA"), Files.readSymbolicLink(plain));
    }

    @Test
    public void testCopyFile_NoFollowLinksLinkOntoLinkedDirectoryOfItsTargetPathIsRejected() throws IOException {
        final Path dir = Files.createDirectory(tempDir.resolve("real-dir"));
        final Path data = Files.writeString(dir.resolve("f.txt"), "payload");

        final Path dirLink = tempDir.resolve("dir-link");
        assumeTrue(trySymlink(dirLink, Path.of("real-dir")), SYMLINK_UNSUPPORTED);

        // through -> dir-link/f.txt: dir-link is not a hop of the chain but a linked directory the target is reached
        // through. Replacing it with a copy of the link would leave dir-link -> dir-link/f.txt, which cannot resolve.
        final Path through = tempDir.resolve("through");
        Files.createSymbolicLink(through, Path.of("dir-link", "f.txt"));

        assertThrows(IllegalArgumentException.class, () -> IOUtil.copyFile(through.toFile(), dirLink.toFile(), false,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.LinkOption.NOFOLLOW_LINKS));
        assertEquals(Path.of("real-dir"), Files.readSymbolicLink(dirLink));
        assertEquals("payload", Files.readString(through));

        // The same when the linked directory is reached through another link (gate -> dir-link) or respelled.
        final Path gate = tempDir.resolve("gate");
        Files.createSymbolicLink(gate, Path.of("dir-link"));
        final Path throughGate = tempDir.resolve("through-gate");
        Files.createSymbolicLink(throughGate, Path.of("gate", "f.txt"));

        assertThrows(IllegalArgumentException.class, () -> IOUtil.copyFile(throughGate.toFile(), dirLink.toFile(), false,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.LinkOption.NOFOLLOW_LINKS));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.copyFile(throughGate.toFile(), gate.toFile(), false,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.LinkOption.NOFOLLOW_LINKS));

        final Path throughDots = tempDir.resolve("through-dots");
        Files.createSymbolicLink(throughDots, Path.of("real-dir", "..", "dir-link", "f.txt"));

        assertThrows(IllegalArgumentException.class, () -> IOUtil.copyFile(throughDots.toFile(), dirLink.toFile(), false,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.LinkOption.NOFOLLOW_LINKS));
        assertEquals(Path.of("real-dir"), Files.readSymbolicLink(dirLink));
        assertEquals(Path.of("dir-link"), Files.readSymbolicLink(gate));
        assertEquals("payload", Files.readString(data));

        // Another link to the same directory is not on the target's path and is still replaced.
        final Path otherDirLink = tempDir.resolve("other-dir-link");
        Files.createSymbolicLink(otherDirLink, Path.of("real-dir"));
        IOUtil.copyFile(through.toFile(), otherDirLink.toFile(), false, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.LinkOption.NOFOLLOW_LINKS);
        assertEquals(Path.of("dir-link", "f.txt"), Files.readSymbolicLink(otherDirLink));
        assertEquals("payload", Files.readString(otherDirLink));
    }

    // A source spelled THROUGH the destination link (ld -> real-dir, source ld/link1) cannot be read once the
    // destination has been removed: the copy must be refused before anything is touched.
    @Test
    public void testCopyFile_NoFollowLinksSourceReachedThroughDestinationLinkIsRejected() throws IOException {
        final Path dir = Files.createDirectory(tempDir.resolve("real-dir"));
        final Path sub = Files.createDirectory(dir.resolve("sub"));
        final Path data = Files.writeString(dir.resolve("real2.txt"), "payload");

        final Path dirLink = tempDir.resolve("ld");
        assumeTrue(trySymlink(dirLink, Path.of("real-dir")), SYMLINK_UNSUPPORTED);

        Files.createSymbolicLink(dir.resolve("link1"), Path.of("real2.txt"));
        Files.createSymbolicLink(sub.resolve("link1"), Path.of("..", "real2.txt"));
        Files.createSymbolicLink(dir.resolve("dangling"), Path.of("nothing"));

        for (final Path source : List.of(dirLink.resolve("link1"), dirLink.resolve("sub").resolve("link1"), dirLink.resolve("dangling"),
                dir.resolve("..").resolve("ld").resolve("link1"))) {
            assertThrows(IllegalArgumentException.class, () -> IOUtil.copyFile(source.toFile(), dirLink.toFile(), false,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.LinkOption.NOFOLLOW_LINKS), source.toString());

            assertEquals(Path.of("real-dir"), Files.readSymbolicLink(dirLink), source.toString());
            assertTrue(Files.isSymbolicLink(source), source.toString());
            assertEquals("payload", Files.readString(data), source.toString());
        }

        // The same when the destination is only a link the source's directory points through: ld2 -> gate/sub, gate -> real-dir.
        final Path gate = tempDir.resolve("gate");
        Files.createSymbolicLink(gate, Path.of("real-dir"));
        final Path dirLink2 = tempDir.resolve("ld2");
        Files.createSymbolicLink(dirLink2, Path.of("gate", "sub"));

        assertThrows(IllegalArgumentException.class, () -> IOUtil.copyFile(dirLink2.resolve("link1").toFile(), gate.toFile(), false,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.LinkOption.NOFOLLOW_LINKS));
        assertEquals(Path.of("real-dir"), Files.readSymbolicLink(gate));
        assertEquals("payload", Files.readString(dirLink2.resolve("link1")));

        // Not affected: the same link spelled through the real directory does not depend on the destination link.
        IOUtil.copyFile(dir.resolve("link1").toFile(), dirLink.toFile(), false, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.LinkOption.NOFOLLOW_LINKS);
        assertEquals(Path.of("real2.txt"), Files.readSymbolicLink(dirLink));
        assertEquals("payload", Files.readString(data));
    }

    // The copied link keeps its text, and a relative text is resolved against the DESTINATION's directory from then on.
    // A source link that does not resolve, copied into another directory onto an entry of its chain, therefore does not
    // end up pointing at itself and is copied, as it always was.
    @Test
    public void testCopyFile_NoFollowLinksRelativeLinkCopiedIntoAnotherDirectoryIsJudgedWhereItLands() throws IOException {
        final Path a = Files.createDirectory(tempDir.resolve("a"));
        final Path real = Files.writeString(tempDir.resolve("real.txt"), "precious");

        // link1 -> a/link2 -> (nothing): copied onto a/link2 the text names a/a/link2.
        final Path link2 = a.resolve("link2");
        assumeTrue(trySymlink(link2, Path.of("missing")), SYMLINK_UNSUPPORTED);
        final Path link1 = tempDir.resolve("link1");
        Files.createSymbolicLink(link1, Path.of("a", "link2"));

        IOUtil.copyFile(link1.toFile(), link2.toFile(), false, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.LinkOption.NOFOLLOW_LINKS);
        assertEquals(Path.of("a", "link2"), Files.readSymbolicLink(link2));
        assertEquals(Path.of("a", "link2"), Files.readSymbolicLink(link1));

        // through -> a/file-link/f with a/file-link -> ../real.txt (a file, so the source does not resolve).
        final Path fileLink = a.resolve("file-link");
        Files.createSymbolicLink(fileLink, Path.of("..", "real.txt"));
        final Path through = tempDir.resolve("through");
        Files.createSymbolicLink(through, Path.of("a", "file-link", "f"));

        IOUtil.copyFile(through.toFile(), fileLink.toFile(), false, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.LinkOption.NOFOLLOW_LINKS);
        assertEquals(Path.of("a", "file-link", "f"), Files.readSymbolicLink(fileLink));
        assertEquals("precious", Files.readString(real));

        // into-loop -> a/loopA, a/loopA -> loopB, a/loopB -> loopA: copied onto a/loopB the text names a/a/loopA.
        final Path loopA = a.resolve("loopA");
        final Path loopB = a.resolve("loopB");
        final Path intoLoop = tempDir.resolve("into-loop");
        Files.createSymbolicLink(loopA, Path.of("loopB"));
        Files.createSymbolicLink(loopB, Path.of("loopA"));
        Files.createSymbolicLink(intoLoop, Path.of("a", "loopA"));

        IOUtil.copyFile(intoLoop.toFile(), loopB.toFile(), false, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.LinkOption.NOFOLLOW_LINKS);
        assertEquals(Path.of("a", "loopA"), Files.readSymbolicLink(loopB));

        // In the SAME directory the copy would name itself, and is still refused.
        final Path sameDirLink2 = a.resolve("same-dir-link2");
        Files.createSymbolicLink(sameDirLink2, Path.of("missing"));
        final Path sameDirLink1 = a.resolve("same-dir-link1");
        Files.createSymbolicLink(sameDirLink1, Path.of("same-dir-link2"));

        assertThrows(IllegalArgumentException.class, () -> IOUtil.copyFile(sameDirLink1.toFile(), sameDirLink2.toFile(), false,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.LinkOption.NOFOLLOW_LINKS));
        assertEquals(Path.of("missing"), Files.readSymbolicLink(sameDirLink2));
    }

    // a/link -> x copied onto an existing b/x would replace b/x with the link b/x -> x: a link to itself, and the data gone.
    @Test
    public void testCopyFile_NoFollowLinksCopyThatWouldPointAtItselfIsRejectedAndKeepsData() throws IOException {
        final Path a = Files.createDirectory(tempDir.resolve("a"));
        final Path b = Files.createDirectory(tempDir.resolve("b"));
        Files.writeString(a.resolve("x"), "source data");
        final Path link = a.resolve("link");
        assumeTrue(trySymlink(link, Path.of("x")), SYMLINK_UNSUPPORTED);

        final Path data = Files.writeString(b.resolve("x"), "precious");

        assertThrows(IllegalArgumentException.class, () -> IOUtil.copyFile(link.toFile(), data.toFile(), false,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.LinkOption.NOFOLLOW_LINKS));
        assertFalse(Files.isSymbolicLink(data));
        assertEquals("precious", Files.readString(data));

        // The same when the landed text only leads back to the destination: b/alias -> other, b/y -> alias, a/link-y -> y.
        final Path other = Files.writeString(b.resolve("other"), "other data");
        final Path alias = b.resolve("alias");
        Files.createSymbolicLink(alias, Path.of("other"));
        Files.createSymbolicLink(b.resolve("y"), Path.of("alias"));
        final Path linkY = a.resolve("link-y");
        Files.createSymbolicLink(linkY, Path.of("y"));

        assertThrows(IllegalArgumentException.class, () -> IOUtil.copyFile(linkY.toFile(), alias.toFile(), false,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.LinkOption.NOFOLLOW_LINKS));
        assertEquals(Path.of("other"), Files.readSymbolicLink(alias));
        assertEquals("other data", Files.readString(other));

        // Not affected: onto another name in b the copied text names b/x and resolves.
        final Path unrelated = Files.writeString(b.resolve("unrelated"), "old");
        IOUtil.copyFile(link.toFile(), unrelated.toFile(), false, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.LinkOption.NOFOLLOW_LINKS);
        assertEquals(Path.of("x"), Files.readSymbolicLink(unrelated));
        assertEquals("precious", Files.readString(unrelated));
    }

    @Test
    public void testCopyURLToFile_NegativeTimeoutsRejectedBeforeOpeningConnection() throws Exception {
        final java.net.URL url = new java.net.URL(null, "custom://test/resource", new java.net.URLStreamHandler() {
            @Override
            protected java.net.URLConnection openConnection(final java.net.URL u) {
                throw new AssertionError("openConnection() must not be called when timeouts are negative");
            }
        });
        final File dest = tempDir.resolve("out.bin").toFile();

        assertThrows(IllegalArgumentException.class, () -> IOUtil.copyURLToFile(url, dest, -1, 100));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.copyURLToFile(url, dest, 100, -1));
        assertFalse(dest.exists());
    }

    @Test
    public void testDeleteFamily_TrailingSelfReferenceOnSymlinkAndJunctionProtectsTarget() throws Exception {
        final Path targetDir = Files.createDirectory(tempDir.resolve("protected-target"));
        final Path precious = Files.writeString(targetDir.resolve("precious.txt"), "keep-me");

        final Path symlink = tempDir.resolve("dir-symlink");
        if (trySymlink(symlink, targetDir)) {
            assertFalse(IOUtil.deleteFilesFromDirectory(new File(symlink.toFile(), ".")));
            assertTrue(Files.exists(precious));
            assertTrue(Files.isSymbolicLink(symlink));

            assertTrue(IOUtil.deleteRecursivelyIfExists(new File(symlink.toFile(), ".")));
            assertFalse(Files.exists(symlink, java.nio.file.LinkOption.NOFOLLOW_LINKS));
            assertTrue(Files.isDirectory(targetDir));
            assertEquals("keep-me", Files.readString(precious));

            Files.createSymbolicLink(symlink, targetDir);
            assertTrue(IOUtil.deleteIfExists(new File(symlink.toFile(), ".")));
            assertFalse(Files.exists(symlink, java.nio.file.LinkOption.NOFOLLOW_LINKS));
            assertTrue(Files.isDirectory(targetDir));
            assertEquals("keep-me", Files.readString(precious));
        }

        if (IOUtil.IS_OS_WINDOWS) {
            final File junction = tempDir.resolve("dir-junction").toFile();
            try {
                if (createJunctionG048(junction, targetDir.toFile())) {
                    assertFalse(IOUtil.deleteFilesFromDirectory(new File(junction, ".")));
                    assertFalse(IOUtil.deleteFilesFromDirectory(new File(junction, "...")));
                    assertEquals("keep-me", Files.readString(precious));

                    assertTrue(IOUtil.deleteRecursivelyIfExists(new File(junction, "...")));
                    assertFalse(Files.exists(junction.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS));
                    assertTrue(Files.isDirectory(targetDir));
                    assertEquals("keep-me", Files.readString(precious));
                }
            } finally {
                Files.deleteIfExists(junction.toPath());
            }
        }
    }

    @Test
    public void testZip_DirectoryToAbsentTargetEnforcesMaxEntryNameBytes() throws IOException {
        final File srcDir = Files.createDirectory(tempDir.resolve("zipsrc")).toFile();
        Files.writeString(new File(srcDir, "abcdefghijklmnopqrstuvwxyz012345.txt").toPath(), "hi");
        final File absentZip = tempDir.resolve("absent-archive.zip").toFile();

        final Charset expandingCharset = new Charset("x-expanding-zip-test", new String[0]) {
            @Override
            public boolean contains(final Charset cs) {
                return cs == this;
            }

            @Override
            public CharsetDecoder newDecoder() {
                return StandardCharsets.UTF_8.newDecoder();
            }

            @Override
            public CharsetEncoder newEncoder() {
                return new CharsetEncoder(this, 2500.0f, 2500.0f) {
                    @Override
                    protected java.nio.charset.CoderResult encodeLoop(final java.nio.CharBuffer in, final java.nio.ByteBuffer out) {
                        while (in.hasRemaining()) {
                            if (out.remaining() < 2500) {
                                return java.nio.charset.CoderResult.OVERFLOW;
                            }
                            in.get();
                            for (int i = 0; i < 2500; i++) {
                                out.put((byte) 'x');
                            }
                        }
                        return java.nio.charset.CoderResult.UNDERFLOW;
                    }
                };
            }
        };

        final IOException ex = assertThrows(IOException.class, () -> IOUtil.zip(srcDir, absentZip, expandingCharset));
        assertTrue(ex.getMessage().contains("too long"), ex.getMessage());
    }

    @Test
    public void testIsFileNewerAndOlder_EpochZeroAndMissingFileSemantics() throws IOException {
        final File existing = Files.writeString(tempDir.resolve("stamped.txt"), "x").toFile();
        final File missing = tempDir.resolve("never-created.txt").toFile();

        assertFalse(IOUtil.isFileNewer(missing, new java.util.Date(-1000L)));
        assertFalse(IOUtil.isFileOlder(missing, new java.util.Date(1000L)));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.isFileNewer(existing, missing));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.isFileOlder(existing, missing));

        if (existing.setLastModified(0L) && existing.lastModified() == 0L) {
            assertTrue(IOUtil.isFileNewer(existing, new java.util.Date(-1000L)));
            assertFalse(IOUtil.isFileNewer(existing, new java.util.Date(0L)));
            assertTrue(IOUtil.isFileOlder(existing, new java.util.Date(1000L)));
            assertFalse(IOUtil.isFileOlder(existing, new java.util.Date(0L)));

            final File newer = Files.writeString(tempDir.resolve("newer.txt"), "y").toFile();
            assertTrue(newer.setLastModified(2000L));
            assertTrue(IOUtil.isFileNewer(newer, existing));
            assertTrue(IOUtil.isFileOlder(existing, newer));
            assertFalse(IOUtil.isFileNewer(missing, existing));
            assertFalse(IOUtil.isFileOlder(missing, existing));
        }
    }

    @Test
    public void testSplitByLine_LargeReportedLengthDoesNotOverflowCeilingDivision() throws IOException {
        final String line = "a".repeat(450) + "\n";
        final StringBuilder sb = new StringBuilder(10005 * 451);
        for (int i = 0; i < 10005; i++) {
            sb.append(line);
        }
        final File realSource = Files.writeString(tempDir.resolve("sample.log"), sb.toString()).toFile();
        final File hugeReported = new File(realSource.getPath()) {
            private static final long serialVersionUID = 1L;

            @Override
            public long length() {
                return Long.MAX_VALUE;
            }
        };
        final File outDir = Files.createDirectory(tempDir.resolve("split-out")).toFile();

        IOUtil.splitByLine(hugeReported, 4, outDir, StandardCharsets.UTF_8);

        final File[] parts = outDir.listFiles();
        assertNotNull(parts);
        assertEquals(1, parts.length, "Overflowing ceiling division would have clamped lineNumOfPart to 1 and produced 4 parts");
        assertEquals(10005, IOUtil.readAllLines(parts[0]).size());
    }

    @Test
    public void testToFile_PercentEncodedAuthoritiesAndMalformedPercentSequences() throws Exception {
        for (final String invalid : new String[] { "file://host%3A80/share/f.txt", "file://%5B%3A%3A1%5D/share/f.txt", "file://server:/share/f.txt",
                "file://localhost:/tmp/a.txt", "file://user%40host/share/f.txt", "file://host%2Fshare/f.txt" }) {
            assertThrows(IllegalArgumentException.class, () -> IOUtil.toFile(new java.net.URL(invalid)), invalid);
        }

        assertEquals(IOUtil.toFile(new java.net.URL("file://localhost/tmp/a.txt")), IOUtil.toFile(new java.net.URL("file://loc%61lhost/tmp/a.txt")));
        assertEquals(IOUtil.toFile(new java.net.URL("file://C:/tmp/a.txt")), IOUtil.toFile(new java.net.URL("file://C%3A/tmp/a.txt")));
        assertEquals(IOUtil.toFile(new java.net.URL("file://C:/tmp/a.txt")), IOUtil.toFile(new java.net.URL("file://%43:/tmp/a.txt")));

        if (IOUtil.IS_OS_WINDOWS) {
            assertThrows(IllegalArgumentException.class, () -> IOUtil.toFile(new java.net.URL("file://C%3A")));
            assertEquals(new File("\\\\host%41\\share\\f.txt"), IOUtil.toFile(new java.net.URL("file://host%2541/share/f.txt")));
        }

        assertTrue(IOUtil.toFile(new java.net.URL("file:///tmp/a%20b%")).getPath().endsWith("a b%"));
        assertTrue(IOUtil.toFile(new java.net.URL("file:///tmp/a%20b%2")).getPath().endsWith("a b%2"));
        assertTrue(IOUtil.toFile(new java.net.URL("file:///tmp/a%20b%zz")).getPath().endsWith("a b%zz"));
        assertTrue(IOUtil.toFile(new java.net.URL("file:///tmp/a%%20b")).getPath().endsWith("a% b"));
        assertTrue(IOUtil.toFile(new java.net.URL("file:///tmp/a%-1b")).getPath().endsWith("a%-1b"));
    }

    @Test
    public void testMoveToDirectory_TrailingDotOnSymlinkAndJunctionMovesLinkNotTarget() throws Exception {
        final Path targetDir = Files.createDirectory(tempDir.resolve("move-protected-target"));
        final Path precious = Files.writeString(targetDir.resolve("precious.txt"), "keep-me");
        final Path regularDir = Files.createDirectory(tempDir.resolve("move-regular-dir"));
        Files.writeString(regularDir.resolve("data.txt"), "regular");
        final Path regularDest = Files.createDirectory(tempDir.resolve("move-regular-dest"));

        IOUtil.moveToDirectory(new File(new File(regularDir.toFile(), "."), "."), regularDest.toFile());
        assertFalse(Files.exists(regularDir, java.nio.file.LinkOption.NOFOLLOW_LINKS));
        assertEquals("regular", Files.readString(regularDest.resolve("move-regular-dir").resolve("data.txt")));

        final Path symlink = tempDir.resolve("move-dir-symlink");
        final Path symlinkDest1 = Files.createDirectory(tempDir.resolve("move-symlink-dest1"));
        final Path symlinkDest2 = Files.createDirectory(tempDir.resolve("move-symlink-dest2"));
        if (trySymlink(symlink, targetDir)) {
            final Path movedLink1 = symlinkDest1.resolve(symlink.getFileName());
            final Path movedLink2 = symlinkDest2.resolve(symlink.getFileName());
            try {
                IOUtil.moveToDirectory(new File(symlink.toFile(), "."), symlinkDest1.toFile());
                assertFalse(Files.exists(symlink, java.nio.file.LinkOption.NOFOLLOW_LINKS));
                assertTrue(Files.isSymbolicLink(movedLink1));
                assertEquals(targetDir, Files.readSymbolicLink(movedLink1));
                assertFalse(Files.exists(symlinkDest1.resolve(targetDir.getFileName()), java.nio.file.LinkOption.NOFOLLOW_LINKS));
                assertTrue(Files.isDirectory(targetDir));
                assertEquals("keep-me", Files.readString(precious));

                IOUtil.moveToDirectory(new File(new File(movedLink1.toFile(), "."), "."), symlinkDest2.toFile());
                assertFalse(Files.exists(movedLink1, java.nio.file.LinkOption.NOFOLLOW_LINKS));
                assertTrue(Files.isSymbolicLink(movedLink2));
                assertEquals(targetDir, Files.readSymbolicLink(movedLink2));
                assertEquals("keep-me", Files.readString(precious));
            } finally {
                Files.deleteIfExists(movedLink2);
                Files.deleteIfExists(movedLink1);
                Files.deleteIfExists(symlink);
            }
        }

        if (IOUtil.IS_OS_WINDOWS) {
            final File junction = tempDir.resolve("move-dir-junction").toFile();
            final Path junctionDest = Files.createDirectory(tempDir.resolve("move-junction-dest"));
            final Path movedJunction = junctionDest.resolve(junction.getName());
            try {
                if (createJunctionG048(junction, targetDir.toFile())) {
                    IOUtil.moveToDirectory(new File(junction, "."), junctionDest.toFile());
                    assertFalse(Files.exists(junction.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS));
                    assertTrue(Files.exists(movedJunction, java.nio.file.LinkOption.NOFOLLOW_LINKS));
                    assertFalse(Files.exists(junctionDest.resolve(targetDir.getFileName()), java.nio.file.LinkOption.NOFOLLOW_LINKS));
                    assertTrue(Files.isDirectory(targetDir));
                    assertEquals("keep-me", Files.readString(precious));
                }
            } finally {
                Files.deleteIfExists(movedJunction);
                Files.deleteIfExists(junction.toPath());
            }

            final File windowsDotsDest = tempDir.resolve("move-windows-dots-dest").toFile();
            final IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> IOUtil.moveToDirectory(new File(targetDir.toFile(), "..."), windowsDotsDest));
            assertTrue(ex.getMessage().contains("has no name to be moved under"), ex.getMessage());
            assertFalse(windowsDotsDest.exists());
            assertEquals("keep-me", Files.readString(precious));
        }
    }

    @Test
    public void testWave9Regression_negativeReadNormalizeUncSimplifyEmptyFileMove(@TempDir final Path tempDir) throws Exception {
        final java.io.InputStream negStream = new java.io.InputStream() {
            @Override
            public int read() {
                return -1;
            }

            @Override
            public int read(final byte[] b, final int off, final int len) {
                return -2;
            }
        };
        assertEquals(-1, IOUtil.read(negStream, new byte[8], 0, 8));

        final java.io.Reader negReader = new java.io.Reader() {
            @Override
            public int read(final char[] cbuf, final int off, final int len) {
                return -3;
            }

            @Override
            public void close() {
            }
        };
        assertEquals(-1, IOUtil.read(negReader, new char[8], 0, 8));

        // 4-component //?/UNC/host/share root must stay intact when '..' precedes UNC.
        assertEquals("//?/UNC/host/share", IOUtil.simplifyPath("//?/../UNC/host/share/.."));

        // Empty-path source file must not alias CWD in moveToDirectory.
        final File destDir = tempDir.resolve("dest").toFile();
        assertTrue(destDir.mkdirs());
        assertThrows(java.io.FileNotFoundException.class, () -> IOUtil.moveToDirectory(new File(""), destDir));
    }

    @Test
    public void testProspectiveSymlinkCycleAndToFileUrlEdgeCases(@TempDir final Path tempDir) throws Exception {
        // URL -> File edge cases: slash-less UNC share path ("file", "server", "share") and share-less mixed-slash UNC rejection on Windows.
        if (IOUtil.IS_OS_WINDOWS) {
            final File uncShare = IOUtil.toFile(new java.net.URL("file", "server", "share/doc.txt"));
            assertEquals(new File("//server/share/doc.txt"), uncShare);
            assertThrows(IllegalArgumentException.class, () -> IOUtil.toFile(new java.net.URL("file:///\\\\server")));
        } else {
            assertThrows(IllegalArgumentException.class, () -> IOUtil.toFile(new java.net.URL("file", "server", "share/doc.txt")));
        }

        // Symlink copy (NOFOLLOW_LINKS) where copied relative target would point to itself at a not-yet-existing destination.
        final Path dirA = Files.createDirectory(tempDir.resolve("dirA"));
        final Path dirB = Files.createDirectory(tempDir.resolve("dirB"));
        final Path selfTargetLink = dirA.resolve("link");
        boolean symlinkCreated = false;
        try {
            Files.createSymbolicLink(selfTargetLink, Path.of("x"));
            symlinkCreated = true;
        } catch (final UnsupportedOperationException | java.nio.file.FileSystemException ignored) {
            // Unprivileged Windows without Developer Mode may disallow file symlinks.
        }

        if (symlinkCreated) {
            final Path absentSelfDest = dirB.resolve("x");
            assertThrows(IllegalArgumentException.class,
                    () -> IOUtil.copyFile(selfTargetLink.toFile(), absentSelfDest.toFile(), false, java.nio.file.LinkOption.NOFOLLOW_LINKS));

            // Intermediate hop at destination is an existing regular file: link pointing to "sub/f" copied onto regular file "dirB/sub".
            final Path nestedLink = dirA.resolve("nestedLink");
            Files.createSymbolicLink(nestedLink, Path.of("sub/f"));
            final Path regularSub = Files.writeString(dirB.resolve("sub"), "plain-file");
            assertThrows(IllegalArgumentException.class,
                    () -> IOUtil.copyFile(nestedLink.toFile(), regularSub.toFile(), false, java.nio.file.LinkOption.NOFOLLOW_LINKS));
            assertEquals("plain-file", Files.readString(regularSub));
        }
    }

    @Test
    public void testZipSymlinkDotDotTraversalAndWindowsTrailingDotSource(@TempDir final Path tempDir) throws Exception {
        final Path realParent = Files.createDirectory(tempDir.resolve("real_parent"));
        final Path subDir = Files.createDirectory(realParent.resolve("sub"));
        Files.writeString(realParent.resolve("only_here.txt"), "payload");
        Files.writeString(tempDir.resolve("outside.txt"), "outside");
        final Path alias = tempDir.resolve("alias");

        if (trySymlink(alias, subDir)) {
            final File dotDotSource = new File(alias.toFile(), "..");
            if (dotDotSource.toPath().toRealPath().equals(realParent.toRealPath())) {
                final File outZip = tempDir.resolve("parent_out.zip").toFile();
                IOUtil.zip(dotDotSource, outZip);
                final Path extracted = Files.createDirectory(tempDir.resolve("extracted_parent"));
                IOUtil.unzip(outZip, extracted.toFile());
                assertTrue(Files.isRegularFile(extracted.resolve("real_parent/only_here.txt")));
                assertFalse(Files.exists(extracted.resolve("outside.txt")));
            }

            final File dotDotTarget = new File(alias.toFile(), "../nested_out_dir/archive.zip");
            IOUtil.zip(realParent.toFile(), dotDotTarget);
            final Path extractedSelf = Files.createDirectory(tempDir.resolve("extracted_self"));
            IOUtil.unzip(dotDotTarget, extractedSelf.toFile());
            assertTrue(Files.isRegularFile(extractedSelf.resolve("real_parent/only_here.txt")));
            assertFalse(Files.exists(extractedSelf.resolve("real_parent/nested_out_dir")));
        }

        if (IOUtil.IS_OS_WINDOWS) {
            final Path winDir = Files.createDirectory(tempDir.resolve("win_src"));
            final Path report = Files.writeString(winDir.resolve("report.txt"), "win-report");

            final File dirZip = tempDir.resolve("win_dir.zip").toFile();
            IOUtil.zip(new File(winDir.toFile(), "..."), dirZip);
            final Path dirUnzip = Files.createDirectory(tempDir.resolve("win_dir_unzip"));
            IOUtil.unzip(dirZip, dirUnzip.toFile());
            assertEquals("win-report", Files.readString(dirUnzip.resolve("win_src/report.txt")));

            final File fileZip = tempDir.resolve("win_file.zip").toFile();
            IOUtil.zip(new File(report.toString() + "."), fileZip);
            final Path fileUnzip = Files.createDirectory(tempDir.resolve("win_file_unzip"));
            IOUtil.unzip(fileZip, fileUnzip.toFile());
            assertEquals("win-report", Files.readString(fileUnzip.resolve("report.txt")));
        }
    }

    @Test
    public void testDeepReview20261205Fixes(@TempDir final Path tempDir) throws Exception {
        // S33-01: broken custom Charset newDecoder()/newEncoder() does not leak file handles or truncate/create targets
        final java.nio.charset.Charset brokenCharset = new java.nio.charset.Charset("X-Broken-Test", null) {
            @Override
            public boolean contains(final java.nio.charset.Charset cs) {
                return false;
            }

            @Override
            public java.nio.charset.CharsetDecoder newDecoder() {
                throw new IllegalStateException("broken decoder");
            }

            @Override
            public java.nio.charset.CharsetEncoder newEncoder() {
                throw new IllegalStateException("broken encoder");
            }
        };
        final Path existingPath = Files.writeString(tempDir.resolve("existing.txt"), "keep-me");
        assertThrows(IllegalStateException.class, () -> IOUtil.newBufferedReader(existingPath.toFile(), brokenCharset));
        assertThrows(IllegalStateException.class, () -> IOUtil.newBufferedReader(existingPath, brokenCharset));
        assertThrows(IllegalStateException.class, () -> IOUtil.newFileReader(existingPath.toFile(), brokenCharset));
        assertThrows(IllegalStateException.class, () -> IOUtil.newFileWriter(existingPath.toFile(), brokenCharset));
        assertThrows(IllegalStateException.class, () -> IOUtil.newBufferedWriter(existingPath.toFile(), brokenCharset));
        assertEquals("keep-me", Files.readString(existingPath));
        Files.delete(existingPath);

        final File missingOut = tempDir.resolve("missing_dir/never_created.txt").toFile();
        assertThrows(IllegalStateException.class, () -> IOUtil.newBufferedWriter(missingOut, brokenCharset));
        assertFalse(missingOut.getParentFile().exists());

        // S33-02: appendLines(Iterator, Charset, File) opens target before polling iterator
        final File blocker = Files.writeString(tempDir.resolve("blocker"), "file").toFile();
        final File badChild = new File(blocker, "child.txt");
        final java.util.concurrent.atomic.AtomicBoolean iterPolled = new java.util.concurrent.atomic.AtomicBoolean(false);
        final java.util.Iterator<String> guardedIter = new java.util.Iterator<>() {
            @Override
            public boolean hasNext() {
                iterPolled.set(true);
                throw new IllegalStateException("should not poll iterator before opening target");
            }

            @Override
            public String next() {
                throw new java.util.NoSuchElementException();
            }
        };
        assertThrows(IOException.class, () -> IOUtil.appendLines(guardedIter, StandardCharsets.UTF_8, badChild));
        assertFalse(iterPolled.get());

        // S33-03: close(AutoCloseable) & closeAll rethrow unwrapped Error instead of wrapping in UncheckedException
        assertThrows(AssertionError.class, () -> IOUtil.close(() -> {
            throw new java.lang.reflect.InvocationTargetException(new AssertionError("close boom"));
        }));
        assertThrows(AssertionError.class, () -> IOUtil.closeAll((AutoCloseable) () -> {
            throw new java.lang.reflect.InvocationTargetException(new AssertionError("closeAll boom"));
        }));

        // S34-01 & S34-03: new File("") rejected as file destination and returns false for LinkOption/link predicates
        final File srcFile = Files.writeString(tempDir.resolve("src.txt"), "hello").toFile();
        final java.net.URL failIfOpened = java.net.URL.of(java.net.URI.create("testnoop://example/item"), new java.net.URLStreamHandler() {
            @Override
            protected java.net.URLConnection openConnection(final java.net.URL u) {
                throw new AssertionError("URLConnection must not be opened for invalid empty File destination");
            }
        });
        assertThrows(IllegalArgumentException.class, () -> IOUtil.copyURLToFile(failIfOpened, new File("")));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.copyFile(srcFile, new File("")));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.zip(srcFile, new File("")));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.touch(new File("")));
        assertFalse(IOUtil.isDirectory(new File(""), new java.nio.file.LinkOption[0]));
        assertFalse(IOUtil.isDirectory(new File(""), java.nio.file.LinkOption.NOFOLLOW_LINKS));
        assertFalse(IOUtil.isRegularFile(new File(""), new java.nio.file.LinkOption[0]));
        assertFalse(IOUtil.isSymbolicLink(new File("")));
        assertFalse(IOUtil.isSymbolicLinkOrJunction(new File("")));

        // S34-02: deleteFilesFromDirectory normalizes trailing self-reference on target
        final File subToClean = tempDir.resolve("clean_me").toFile();
        assertTrue(subToClean.mkdirs());
        Files.writeString(new File(subToClean, "a.txt").toPath(), "a");
        assertTrue(IOUtil.deleteFilesFromDirectory(new File(subToClean, "."), (p, f) -> {
            assertEquals(subToClean, p);
            return true;
        }));
        assertEquals(0, subToClean.list().length);
        if (IOUtil.IS_OS_WINDOWS) {
            Files.writeString(new File(subToClean, "b.txt").toPath(), "b");
            assertTrue(IOUtil.deleteFilesFromDirectory(new File(subToClean, "...")));
            assertEquals(0, subToClean.list().length);
        }

        // S34-04: copy(Path, OutputStream) rejects directory Path with IllegalArgumentException
        assertThrows(IllegalArgumentException.class, () -> IOUtil.copy(tempDir, new java.io.ByteArrayOutputStream()));

        // S34-05: 2-arg split / splitBySize / splitByLine validate file before parent directory
        final File rootDir = tempDir.getRoot().toFile();
        final IllegalArgumentException splitEx = assertThrows(IllegalArgumentException.class, () -> IOUtil.split(rootDir, 2));
        assertFalse(splitEx.getMessage().contains("destination directory"));
        final IllegalArgumentException splitSizeEx = assertThrows(IllegalArgumentException.class, () -> IOUtil.splitBySize(rootDir, 10L));
        assertFalse(splitSizeEx.getMessage().contains("destination directory"));
        final IllegalArgumentException splitLineEx = assertThrows(IllegalArgumentException.class, () -> IOUtil.splitByLine(rootDir, 2));
        assertFalse(splitLineEx.getMessage().contains("destination directory"));
    }
}
