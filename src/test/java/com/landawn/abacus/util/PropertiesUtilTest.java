package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;

public class PropertiesUtilTest extends TestBase {

    @TempDir
    Path tempDir;

    private File testPropertiesFile;
    private File testXmlFile;
    private File testInvalidXmlFile;
    private File testComplexXmlFile;

    public static class CustomProperties extends Properties<String, Object> {
        public CustomProperties() {
            super();
        }
    }

    public static class TypedProperties extends Properties<String, Object> {

        public NestedProperties getNested() {
            return (NestedProperties) super.get("nested");
        }

        public void setNested(final NestedProperties nested) {
            super.put("nested", nested);
        }
    }

    public static class NestedProperties extends Properties<String, Object> {

        public String getName() {
            return (String) super.get("name");
        }

        public void setName(final String name) {
            super.put("name", name);
        }
    }

    @BeforeEach
    public void setUp() throws IOException {
        testPropertiesFile = tempDir.resolve("test.properties").toFile();
        try (FileWriter writer = new FileWriter(testPropertiesFile)) {
            writer.write("key1=value1\n");
            writer.write("key2=value2\n");
            writer.write("key3=value3\n");
            writer.write("nested.key=nested.value\n");
        }

        testXmlFile = tempDir.resolve("test.xml").toFile();
        try (FileWriter writer = new FileWriter(testXmlFile)) {
            writer.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
            writer.write("<config>\n");
            writer.write("  <database>\n");
            writer.write("    <url>jdbc:mysql://localhost/test</url>\n");
            writer.write("    <username>admin</username>\n");
            writer.write("    <port type=\"int\">3306</port>\n");
            writer.write("  </database>\n");
            writer.write("  <timeout type=\"long\">5000</timeout>\n");
            writer.write("  <enabled type=\"boolean\">true</enabled>\n");
            writer.write("</config>\n");
        }

        testInvalidXmlFile = tempDir.resolve("invalid.xml").toFile();
        try (FileWriter writer = new FileWriter(testInvalidXmlFile)) {
            writer.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
            writer.write("<config>\n");
            writer.write("  <unclosed>\n");
            writer.write("</config>\n");
        }

        testComplexXmlFile = tempDir.resolve("complex.xml").toFile();
        try (FileWriter writer = new FileWriter(testComplexXmlFile)) {
            writer.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
            writer.write("<application>\n");
            writer.write("  <name>TestApp</name>\n");
            writer.write("  <version type=\"int\">1</version>\n");
            writer.write("  <settings>\n");
            writer.write("    <debug type=\"boolean\">true</debug>\n");
            writer.write("    <maxConnections type=\"int\">100</maxConnections>\n");
            writer.write("  </settings>\n");
            writer.write("</application>\n");
        }
    }

    @AfterEach
    public void tearDown() {
        PropertiesUtil.stopAllAutoRefresh();
    }

    @Test
    public void readingSimplePropertiesNeedsNoSchedulerXmlSerializerOrLoggingBackend() throws Exception {
        // Exercise a cold load even when another test has already registered a watched file.
        final URL[] classes = { PropertiesUtil.class.getProtectionDomain().getCodeSource().getLocation(),
                Properties.class.getProtectionDomain().getCodeSource().getLocation() };
        try (var loader = new URLClassLoader(classes, ClassLoader.getPlatformClassLoader()) {
            boolean hasLoaded(final Class<?> type) {
                return findLoadedClass(type.getName()) != null;
            }
        }) {
            final Class<?> api = Class.forName(PropertiesUtil.class.getName(), true, loader);
            assertEquals(Map.of("v", "one"), api.getMethod("load", Reader.class).invoke(null, new StringReader("v=one")));
            final InputStream bytes = new ByteArrayInputStream("v=two".getBytes(StandardCharsets.US_ASCII));
            assertEquals(Map.of("v", "two"), api.getMethod("load", InputStream.class).invoke(null, bytes));
            assertEquals(0, api.getMethod("stopAllAutoRefresh").invoke(null));
            assertFalse(loader.hasLoaded(MoreExecutors.class));
            assertFalse(loader.hasLoaded(com.landawn.abacus.parser.XmlSerConfig.class));
            assertFalse(loader.hasLoaded(com.landawn.abacus.logging.LoggerFactory.class));
        }
    }

    @Test
    public void loadRetriesOneStallBeforeAndBetweenProperties() {
        final String input = "a=1\nb=2\n";
        final Map<String, String> expected = Map.of("a", "1", "b", "2");
        for (final int position : new int[] { 0, 4 }) {
            assertEquals(expected, PropertiesUtil.load(stallingReader(input, position, 1)));
            assertEquals(expected, PropertiesUtil.load(stallingStream(input, position, 1)));
        }
    }

    @Test
    public void loadRejectsRepeatedStallsWithoutReturningPartialProperties() {
        final String input = "a=1\nb=2\n";
        assertThrows(UncheckedIOException.class, () -> PropertiesUtil.load(stallingReader(input, 4, 2)));
        assertThrows(UncheckedIOException.class, () -> PropertiesUtil.load(stallingStream(input, 4, 2)));
    }

    @Test
    public void xmlLoadHandlesStallsWithoutClosingTheOriginalSource() {
        final String text = "value".repeat(128);
        final String xml = "<root><key>" + text + "</key></root>";
        assertEquals(text, PropertiesUtil.loadFromXml(stallingReader(xml, 0, 1)).get("key"));
        assertEquals(text, PropertiesUtil.loadFromXml(stallingStream(xml, 0, 1)).get("key"));
        assertThrows(UncheckedIOException.class, () -> PropertiesUtil.loadFromXml(stallingReader(xml, 0, 2)));
        assertThrows(UncheckedIOException.class, () -> PropertiesUtil.loadFromXml(stallingStream(xml, 0, 2)));
    }

    private static Reader stallingReader(final String text, final int position, final int stalls) {
        return new StringReader(text) {
            private int consumed;
            private int remaining = stalls;

            @Override
            public int read(final char[] buffer, final int offset, final int length) throws IOException {
                if (consumed >= position && remaining-- > 0) {
                    return 0;
                }
                final int count = super.read(buffer, offset, consumed < position ? Math.min(position - consumed, length) : length);
                consumed += Math.max(0, count);
                return count;
            }

            @Override
            public void close() {
                throw new AssertionError("Closed caller's reader");
            }
        };
    }

    private static InputStream stallingStream(final String text, final int position, final int stalls) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII)) {
            private int remaining = stalls;

            @Override
            public int read(final byte[] buffer, final int offset, final int length) {
                if (pos >= position && remaining-- > 0) {
                    return 0;
                }
                return super.read(buffer, offset, pos < position ? Math.min(position - pos, length) : length);
            }

            @Override
            public void close() {
                throw new AssertionError("Closed caller's stream");
            }
        };
    }

    public static class WatchedProperties extends Properties<String, Object> {
        static volatile Consumer<String> onSet;

        public String getMode() {
            return (String) get("mode");
        }

        public void setMode(final String mode) {
            final Consumer<String> action = onSet;
            if (action != null) {
                action.accept(mode);
            }
            put("mode", mode);
        }
    }

    private static void pauseSetter(final CountDownLatch entered, final CountDownLatch resume) {
        entered.countDown();
        try {
            assertTrue(resume.await(20, TimeUnit.SECONDS), "setter was never released");
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    @Test
    public void initialXmlLoadCoalescesTheSameResourceWithoutBlockingOtherFiles() throws Exception {
        final File xml = tempDir.resolve("slow-load.xml").toFile();
        Files.writeString(xml.toPath(), "<root><mode>paused</mode></root>");
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch resume = new CountDownLatch(1);
        final AtomicInteger calls = new AtomicInteger();
        WatchedProperties.onSet = mode -> {
            calls.incrementAndGet();
            pauseSetter(entered, resume);
        };

        try (var workers = Executors.newFixedThreadPool(3)) {
            final var initial = workers.submit(() -> PropertiesUtil.loadFromXml(xml, true, WatchedProperties.class));
            try {
                assertTrue(entered.await(10, TimeUnit.SECONDS));
                final var duplicate = workers.submit(() -> PropertiesUtil.loadFromXml(xml, true, WatchedProperties.class));
                final var other = workers.submit(() -> PropertiesUtil.load(testPropertiesFile, true));
                assertEquals("value1", other.get(5, TimeUnit.SECONDS).get("key1"));
                resume.countDown();
                assertSame(initial.get(10, TimeUnit.SECONDS), duplicate.get(10, TimeUnit.SECONDS));
                assertEquals(1, calls.get());
                assertEquals(2, PropertiesUtil.stopAllAutoRefresh());
            } finally {
                resume.countDown();
            }
        } finally {
            WatchedProperties.onSet = null;
        }
    }

    @Test
    public void stoppingDuringReloadDiscardsTheOldResultEvenAfterRegisteringThePathAgain() throws Exception {
        final File xml = tempDir.resolve("slow-reload.xml").toFile();
        Files.writeString(xml.toPath(), "<root><mode>initial</mode></root>");
        final WatchedProperties original = PropertiesUtil.loadFromXml(xml, true, WatchedProperties.class);
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch resume = new CountDownLatch(1);
        WatchedProperties.onSet = mode -> {
            if ("paused".equals(mode)) {
                pauseSetter(entered, resume);
            }
        };

        try (var worker = Executors.newSingleThreadExecutor()) {
            try {
                Files.writeString(xml.toPath(), "<root><mode>paused</mode></root>");
                assertTrue(xml.setLastModified(System.currentTimeMillis() + 5000));
                assertTrue(entered.await(15, TimeUnit.SECONDS));
                assertTrue(worker.submit(() -> PropertiesUtil.stopAutoRefresh(xml)).get(5, TimeUnit.SECONDS));

                Files.writeString(xml.toPath(), "<root><mode>replacement</mode></root>");
                final WatchedProperties replacement = PropertiesUtil.loadFromXml(xml, true, WatchedProperties.class);
                assertNotSame(original, replacement);
                assertEquals("replacement", replacement.getMode());
                resume.countDown();

                // Observing the next poll proves the single scheduler finished the old reload.
                Files.writeString(xml.toPath(), "<root><mode>latest</mode></root>");
                assertTrue(xml.setLastModified(System.currentTimeMillis() + 10_000));
                final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
                while (!"latest".equals(replacement.getMode()) && System.nanoTime() - deadline < 0) {
                    Thread.sleep(20);
                }
                assertEquals("latest", replacement.getMode());
                assertEquals("initial", original.getMode());
            } finally {
                resume.countDown();
            }
        } finally {
            WatchedProperties.onSet = null;
        }
    }

    public static class RejectingProperties extends Properties<String, Object> {
        static volatile Runnable onRejection;

        @Override
        public Object put(final String key, final Object value) {
            if ("reject".equals(value)) {
                final Runnable callback = onRejection;
                if (callback != null) {
                    callback.run();
                }
                throw new AssertionError("Rejected property");
            }
            return super.put(key, value);
        }
    }

    @Test
    public void failedReloadsBackOffWithoutReplacingTheLastGoodValuesOrBlockingOtherRegistrations() throws Exception {
        final File xml = tempDir.resolve("retry.xml").toFile();
        Files.writeString(xml.toPath(), "<root><mode>first</mode></root>");
        final RejectingProperties watched = PropertiesUtil.loadFromXml(xml, true, RejectingProperties.class);
        final Properties<String, String> other = PropertiesUtil.load(testPropertiesFile, true);
        final long[] attempts = new long[3];
        final CountDownLatch failed = new CountDownLatch(attempts.length);
        RejectingProperties.onRejection = () -> {
            final int index = attempts.length - (int) failed.getCount();
            if (index < attempts.length) {
                attempts[index] = System.currentTimeMillis();
                failed.countDown();
            }
        };

        try {
            final long changed = System.currentTimeMillis() + 10_000;
            Files.writeString(testPropertiesFile.toPath(), "key1=other\n");
            assertTrue(testPropertiesFile.setLastModified(changed));
            // Publish the new contents with one timestamp even if execution pauses during setup.
            final Path update = Files.writeString(tempDir.resolve("update.xml"), "<root><mode>reject</mode></root>");
            assertTrue(update.toFile().setLastModified(changed));
            Files.move(update, xml.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);

            assertTrue(failed.await(25, TimeUnit.SECONDS));
            // The second consecutive failure doubles the one-second retry delay.
            assertTrue(attempts[2] - attempts[1] >= 2_000, java.util.Arrays.toString(attempts));
            assertEquals("first", watched.get("mode"));
            assertSame(watched, PropertiesUtil.loadFromXml(xml, true, RejectingProperties.class));
            assertEquals("other", other.get("key1"));

            Files.writeString(xml.toPath(), "<root><mode>corrected</mode></root>");
            assertTrue(xml.setLastModified(changed + 10_000));
            final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            while (!"corrected".equals(watched.get("mode")) && System.nanoTime() - deadline < 0) {
                Thread.sleep(20);
            }
            assertEquals("corrected", watched.get("mode"));
            assertTrue(PropertiesUtil.stopAutoRefresh(xml));
            assertEquals(1, PropertiesUtil.stopAllAutoRefresh());
        } finally {
            RejectingProperties.onRejection = null;
        }
    }

    @Test
    public void failedOrRecursiveInitialLoadLeavesNoPendingRegistration() throws Exception {
        final File xml = tempDir.resolve("retry-load.xml").toFile();
        Files.writeString(xml.toPath(), "<root><mode>initial</mode></root>");
        final AtomicInteger calls = new AtomicInteger();
        WatchedProperties.onSet = mode -> {
            if (calls.getAndIncrement() == 0) {
                PropertiesUtil.loadFromXml(xml, true, WatchedProperties.class);
            }
        };

        try {
            assertThrows(RuntimeException.class, () -> PropertiesUtil.loadFromXml(xml, true, WatchedProperties.class));
            assertEquals(0, PropertiesUtil.stopAllAutoRefresh());
        } finally {
            WatchedProperties.onSet = null;
        }
        assertEquals("initial", PropertiesUtil.loadFromXml(xml, true, WatchedProperties.class).getMode());
    }

    @Test
    public void circularSettersAcrossThreadsFailWithoutBlockingFutureLoads() throws Exception {
        final File a = tempDir.resolve("a.xml").toFile();
        final File b = tempDir.resolve("b.xml").toFile();
        Files.writeString(a.toPath(), "<root><mode>A</mode></root>");
        Files.writeString(b.toPath(), "<root><mode>B</mode></root>");
        final CountDownLatch bothEntered = new CountDownLatch(2);
        WatchedProperties.onSet = mode -> {
            pauseSetter(bothEntered, bothEntered);
            PropertiesUtil.loadFromXml("A".equals(mode) ? b : a, true, WatchedProperties.class);
        };

        // Daemon workers and bounded waits keep a regression from hanging the test process.
        final var workers = Executors.newFixedThreadPool(2, Thread.ofPlatform().daemon(true).factory());
        try {
            final var first = workers.submit(() -> PropertiesUtil.loadFromXml(a, true, WatchedProperties.class));
            final var second = workers.submit(() -> PropertiesUtil.loadFromXml(b, true, WatchedProperties.class));
            assertTrue(bothEntered.await(10, TimeUnit.SECONDS));
            assertThrows(ExecutionException.class, () -> first.get(5, TimeUnit.SECONDS));
            assertThrows(ExecutionException.class, () -> second.get(5, TimeUnit.SECONDS));
            assertEquals(0, PropertiesUtil.stopAllAutoRefresh());
        } finally {
            WatchedProperties.onSet = null;
            workers.shutdownNow();
        }

        assertEquals("A", PropertiesUtil.loadFromXml(a, true, WatchedProperties.class).getMode());
        assertEquals("B", PropertiesUtil.loadFromXml(b, true, WatchedProperties.class).getMode());
    }

    @Test
    public void testGetCommonConfigPaths_PathsExist() {
        java.util.List<String> paths = PropertiesUtil.getCommonConfigPaths();
        assertNotNull(paths);
        for (String path : paths) {
            assertNotNull(path);
            assertTrue(path.length() > 0);
            File dir = new File(path);
            assertTrue(dir.exists());
            assertTrue(dir.isDirectory());
        }
    }

    @Test
    public void testFormatPath_ExistingFileUnchanged() {
        File result = PropertiesUtil.formatPath(testPropertiesFile);
        assertNotNull(result);
        assertEquals(testPropertiesFile.getAbsolutePath(), result.getAbsolutePath());
        assertEquals(testPropertiesFile, PropertiesUtil.formatPath(testPropertiesFile));
    }

    @Test
    public void testFormatPath_NonExistingFile() {
        File nonExisting = new File(tempDir.toFile(), "nonexistent_file.txt");
        File result = PropertiesUtil.formatPath(nonExisting);
        assertNotNull(result);
    }

    @Test
    public void testFormatPath_NonExistingWithNoEncodedSpaces() {
        File nonExisting = new File("/nonexistent/path/file.txt");
        File result = PropertiesUtil.formatPath(nonExisting);
        assertNotNull(result);
        assertEquals(nonExisting, result);
    }

    @Test
    public void testFormatPath_WithEncodedSpaces() throws IOException {
        File dirWithSpace = new File(tempDir.toFile(), "dir with space");
        dirWithSpace.mkdirs();
        File fileInDir = new File(dirWithSpace, "file.txt");
        fileInDir.createNewFile();

        File encodedFile = new File(dirWithSpace.getAbsolutePath().replace(" ", "%20"), "file.txt");
        File result = PropertiesUtil.formatPath(encodedFile);
        assertNotNull(result);
        assertTrue(result.exists());
    }

    // ==================== findDir(String) ====================

    @Test
    public void testFindDir() {
        File result = PropertiesUtil.findDir("com");

        File nonExisting = PropertiesUtil.findDir("non-existing-dir-12345");
        assertNull(nonExisting);
    }

    @Test
    public void testFindDir_Null() {
        assertThrows(RuntimeException.class, () -> PropertiesUtil.findDir(null));
    }

    @Test
    public void testFindDir_Empty() {
        assertThrows(RuntimeException.class, () -> PropertiesUtil.findDir(""));
    }

    @Test
    public void testFindDir_DoesNotReturnExistingRegularFile() {
        assertNull(PropertiesUtil.findDir(testPropertiesFile.getAbsolutePath()));
    }

    // ==================== findFile(String) ====================

    @Test
    public void testFindFile() {
        File result = PropertiesUtil.findFile("PropertiesUtil.java");

        File nonExisting = PropertiesUtil.findFile("non-existing-file-12345.txt");
        assertNull(nonExisting);
    }

    @Test
    public void testFindFile_Null() {
        assertThrows(RuntimeException.class, () -> PropertiesUtil.findFile(null));
    }

    @Test
    public void testFindFile_Empty() {
        assertThrows(RuntimeException.class, () -> PropertiesUtil.findFile(""));
    }

    @Test
    public void testFindFile_DoesNotReturnExistingDirectory() {
        assertNull(PropertiesUtil.findFile(tempDir.toFile().getAbsolutePath()));
    }

    @Test
    public void testFindFile_WithPathSeparators() {
        assertDoesNotThrow(() -> {
            // Test with path separators in the filename
            File result = PropertiesUtil.findFile("com/landawn/abacus/util/PropertiesUtil.java");
            // May or may not find it depending on the environment
            // Just ensure it doesn't throw
        });
    }

    // ==================== findFile/findDir edge cases ====================

    @Test
    public void testFindFile_CurrentDirFile() throws IOException {
        // Create a temp file and search for it — using just filename search in findFileInDir
        File subDir = new File(tempDir.toFile(), "searchtest");
        subDir.mkdirs();
        File target = new File(subDir, "uniquesearchfile12345.txt");
        target.createNewFile();

        File result = PropertiesUtil.findFileInDir("uniquesearchfile12345.txt", tempDir.toFile(), false);
        assertNotNull(result);
        assertTrue(result.exists());
        assertEquals("uniquesearchfile12345.txt", result.getName());
    }

    @Test
    public void testFindFileRelativeTo_NullSrcFile() {
        File result = PropertiesUtil.findFileRelativeTo(null, "nonexistent_file_xyz123.txt");
        assertTrue(result == null || !result.exists());
    }

    @Test
    public void testFindFileRelativeTo_DoesNotReturnDirectory() {
        assertNull(PropertiesUtil.findFileRelativeTo(null, tempDir.toFile().getAbsolutePath()));
    }

    @Test
    public void testFindFileRelativeTo_NonExistingSrcFile() {
        File srcFile = new File(tempDir.toFile(), "nonexistent_src.txt");
        File result = PropertiesUtil.findFileRelativeTo(srcFile, "nonexistent_target_xyz123.txt");
        assertTrue(result == null || !result.exists());
    }

    // ==================== findFileRelativeTo(File, String) ====================

    @Test
    public void testFindFileRelativeTo() throws IOException {
        File srcFile = testPropertiesFile;
        File targetFile = tempDir.resolve("relative-target.txt").toFile();
        targetFile.createNewFile();

        File result = PropertiesUtil.findFileRelativeTo(srcFile, targetFile.getAbsolutePath());
        assertNotNull(result);
        assertTrue(result.exists());
    }

    @Test
    public void testFindFileRelativeTo_ExistingAbsoluteTarget() throws IOException {
        File targetFile = tempDir.resolve("absolute-target.txt").toFile();
        targetFile.createNewFile();

        File result = PropertiesUtil.findFileRelativeTo(testPropertiesFile, targetFile.getAbsolutePath());
        assertNotNull(result);
        assertTrue(result.exists());
    }

    @Test
    public void testFindFileRelativeTo_RelativeTargetInSameDir() throws IOException {
        File targetFile = tempDir.resolve("same-dir-target.txt").toFile();
        targetFile.createNewFile();

        File result = PropertiesUtil.findFileRelativeTo(testPropertiesFile, "same-dir-target.txt");
        assertNotNull(result);
    }

    @Test
    public void testFindFileInDir_FileNotExists() {
        File result = PropertiesUtil.findFileInDir("nonexistent_xyz123.txt", tempDir.toFile(), false);
        assertTrue(result == null || !result.exists());
    }

    @Test
    public void testFindFileInDir_NullDir() {
        File result = PropertiesUtil.findFileInDir("something.txt", null, false);
        assertNull(result);
    }

    // ==================== findFileInDir(String, File, boolean) ====================

    @Test
    public void searchChecksDirectEntriesBeforeDescendingAndDoesNotReturnTheRoot() throws IOException {
        final Path nested = Files.createDirectories(tempDir.resolve("a").resolve("child"));
        final File deeper = Files.createFile(nested.resolve("settings.xml")).toFile();
        final File direct = Files.createFile(tempDir.resolve("settings.xml")).toFile();

        assertEquals(direct.getCanonicalFile(), PropertiesUtil.findFileInDir("SETTINGS.xml", tempDir.toFile(), false));
        assertEquals(deeper.getCanonicalFile(), PropertiesUtil.findFileInDir("A/CHILD/settings.xml", tempDir.toFile(), false));
        assertNull(PropertiesUtil.findFileInDir("settings.xml", direct, false));
        assertNull(PropertiesUtil.findFileInDir("child", nested.toFile(), true));
    }

    @Test
    public void searchListsReadableDirectoriesWhenRealPathResolutionIsDenied() throws IOException {
        final Path folder = Files.createDirectory(tempDir.resolve("nested"));
        final File target = Files.createFile(folder.resolve("settings.xml")).toFile();

        // Windows can allow a directory listing even when resolving a parent via toRealPath is denied.
        final File root = new File(tempDir.toString()) {
            @Override
            public Path toPath() {
                return (Path) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { Path.class }, (proxy, method, args) -> {
                    if ("toRealPath".equals(method.getName())) {
                        throw new java.nio.file.AccessDeniedException(getPath());
                    }
                    return method.invoke(tempDir, args);
                });
            }
        };

        assertEquals(target.getCanonicalFile(), PropertiesUtil.findFileInDir("nested/settings.xml", root, false));
        assertNull(PropertiesUtil.findFileInDir("absent.xml", root, false));
    }

    @Test
    public void searchCanMatchVersionControlDirectoriesWithoutVisitingTheirContents() throws IOException {
        for (final String name : List.of(".git", ".svn", ".cvs")) {
            final Path folder = Files.createDirectory(tempDir.resolve(name));
            Files.createFile(folder.resolve("hidden.xml"));
            assertEquals(folder.toFile().getCanonicalFile(), PropertiesUtil.findFileInDir(name, tempDir.toFile(), true));
        }

        assertNull(PropertiesUtil.findFileInDir("hidden.xml", tempDir.toFile(), false));
    }

    @Test
    public void searchFollowsDirectoryAliasesOnceAndSkipsDanglingLinks() throws IOException {
        final Path root = Files.createDirectory(tempDir.resolve("root"));
        final Path outside = Files.createDirectory(tempDir.resolve("outside"));
        final Path target = Files.createFile(outside.resolve("present.txt"));

        try {
            Files.createSymbolicLink(root.resolve("alias"), outside);
            Files.createSymbolicLink(outside.resolve("loop"), root);
            Files.createSymbolicLink(root.resolve("dangling.txt"), tempDir.resolve("absent"));
        } catch (final IOException | UnsupportedOperationException e) {
            org.junit.jupiter.api.Assumptions.abort("Symbolic links unavailable: " + e);
        }

        assertTrue(Files.isSameFile(target, PropertiesUtil.findFileInDir("present.txt", root.toFile(), false).toPath()));
        assertNull(PropertiesUtil.findFileInDir("dangling.txt", root.toFile(), false));
        assertNull(PropertiesUtil.findFileInDir("absent.txt", root.toFile(), false));
    }

    @Test
    public void testFindFileInDir() throws IOException {
        File subDir = new File(tempDir.toFile(), "subdir");
        subDir.mkdirs();
        File targetFile = new File(subDir, "findme.txt");
        targetFile.createNewFile();

        File result = PropertiesUtil.findFileInDir("findme.txt", tempDir.toFile(), false);
        assertNotNull(result);
        assertTrue(result.exists());
    }

    @Test
    public void testFindFileInDir_DirectorySearch() throws IOException {
        File subDir = new File(tempDir.toFile(), "findthisdir");
        subDir.mkdirs();

        File result = PropertiesUtil.findFileInDir("findthisdir", tempDir.toFile(), true);
        assertNotNull(result);
        assertTrue(result.exists());
        assertTrue(result.isDirectory());
    }

    @Test
    public void testFindFileInDir_NullFileName() {
        assertThrows(RuntimeException.class, () -> PropertiesUtil.findFileInDir(null, tempDir.toFile(), false));
    }

    @Test
    public void testFindFileInDir_EmptyFileName() {
        assertThrows(RuntimeException.class, () -> PropertiesUtil.findFileInDir("", tempDir.toFile(), false));
    }

    @Test
    public void testFindFileInDir_WithRelativePath() throws IOException {
        File subDir = new File(tempDir.toFile(), "config");
        subDir.mkdirs();
        File targetFile = new File(subDir, "app.conf");
        targetFile.createNewFile();

        File result = PropertiesUtil.findFileInDir("config/app.conf", tempDir.toFile(), false);
        assertNotNull(result);
        assertTrue(result.exists());
    }

    @Test
    public void testFindFileInDir_RelativePathRequiresFolderBoundary() throws IOException {
        File similarlyNamedDir = new File(tempDir.toFile(), "myconfig");
        assertTrue(similarlyNamedDir.mkdirs());
        File targetFile = new File(similarlyNamedDir, "app.conf");
        assertTrue(targetFile.createNewFile());

        assertNull(PropertiesUtil.findFileInDir("config/app.conf", tempDir.toFile(), false));
    }

    @Test
    public void testFindFileInDir_PreservesHiddenFolderName() throws IOException {
        File hiddenConfigDir = new File(tempDir.toFile(), ".config");
        assertTrue(hiddenConfigDir.mkdirs());
        File targetFile = new File(hiddenConfigDir, "app.conf");
        assertTrue(targetFile.createNewFile());

        File result = PropertiesUtil.findFileInDir(".config/app.conf", tempDir.toFile(), false);
        assertNotNull(result);
        assertEquals(targetFile.getCanonicalFile(), result.getCanonicalFile());
    }

    @Test
    public void testFindFileInDir_IgnoresGitDir() throws IOException {
        File gitDir = new File(tempDir.toFile(), ".git");
        gitDir.mkdirs();
        File hiddenFile = new File(gitDir, "hidden.txt");
        hiddenFile.createNewFile();

        File result = PropertiesUtil.findFileInDir("hidden.txt", tempDir.toFile(), false);
        assertTrue(result == null || !result.getParentFile().getName().equals(".git"));
    }

    @Test
    public void testFindFileInDir_NestedDirectory() throws IOException {
        File level1 = new File(tempDir.toFile(), "level1");
        level1.mkdirs();
        File level2 = new File(level1, "level2");
        level2.mkdirs();
        File deepFile = new File(level2, "deepfile.txt");
        deepFile.createNewFile();

        File result = PropertiesUtil.findFileInDir("deepfile.txt", tempDir.toFile(), false);
        assertNotNull(result);
        assertTrue(result.exists());
    }

    @Test
    public void testFindFileInDir_EmptyDir() throws IOException {
        File emptyDir = new File(tempDir.toFile(), "emptydir");
        emptyDir.mkdirs();

        File result = PropertiesUtil.findFileInDir("anything.txt", emptyDir, false);
        assertNull(result);
    }

    @Test
    public void testFindFileInDir_IgnoresSvnDir() throws IOException {
        File svnDir = new File(tempDir.toFile(), ".svn");
        svnDir.mkdirs();
        File svnFile = new File(svnDir, "svnfile.txt");
        svnFile.createNewFile();

        File result = PropertiesUtil.findFileInDir("svnfile.txt", tempDir.toFile(), false);
        assertTrue(result == null || !result.getParentFile().getName().equals(".svn"));
    }

    // ==================== load(File) ====================

    @Test
    public void testLoad_File() {
        Properties<String, String> props = PropertiesUtil.load(testPropertiesFile);

        assertNotNull(props);
        assertEquals("value1", props.get("key1"));
        assertEquals("value2", props.get("key2"));
        assertEquals("value3", props.get("key3"));
        assertEquals("nested.value", props.get("nested.key"));
    }

    @Test
    public void testLoad_FileWithoutAutoRefresh() {
        Properties<String, String> props = PropertiesUtil.load(testPropertiesFile, false);

        assertNotNull(props);
        assertEquals("value1", props.get("key1"));
    }

    @Test
    public void testLoad_FileNonExistent() {
        File nonExistent = new File(tempDir.toFile(), "nonexistent.properties");
        assertThrows(UncheckedIOException.class, () -> {
            PropertiesUtil.load(nonExistent);
        });
    }

    @Test
    public void testLoad_EmptyFile() throws IOException {
        File emptyFile = tempDir.resolve("empty.properties").toFile();
        emptyFile.createNewFile();

        Properties<String, String> props = PropertiesUtil.load(emptyFile);
        assertNotNull(props);
        assertTrue(props.isEmpty());
    }

    // ==================== load(File, boolean) ====================

    @Test
    public void testLoad_FileWithAutoRefresh() throws IOException, InterruptedException {
        Properties<String, String> props = PropertiesUtil.load(testPropertiesFile, true);

        assertNotNull(props);
        assertEquals("value1", props.get("key1"));

        Thread.sleep(100);
        try (FileWriter writer = new FileWriter(testPropertiesFile)) {
            writer.write("key1=newValue1\n");
            writer.write("key2=value2\n");
        }

        // Poll the 1-second auto-refresh instead of sleeping a fixed 3 seconds.
        final long deadline = System.currentTimeMillis() + 10_000;

        while (!"newValue1".equals(props.get("key1")) && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
        }

        assertEquals("newValue1", props.get("key1"));
        assertEquals("value2", props.get("key2"));
    }

    @Test
    public void testLoad_FileAutoRefreshSameInstance() throws IOException {
        Properties<String, String> props1 = PropertiesUtil.load(testPropertiesFile, true);
        Properties<String, String> props2 = PropertiesUtil.load(testPropertiesFile, true);

        Assertions.assertSame(props1, props2);
    }

    @Test
    public void testLoad_FileAutoRefreshNormalizesPathAliases() throws IOException {
        Path aliasDirectory = Files.createDirectory(tempDir.resolve("alias"));
        File alias = aliasDirectory.resolve("..").resolve(testPropertiesFile.getName()).toFile();

        Properties<String, String> props1 = PropertiesUtil.load(testPropertiesFile, true);
        Properties<String, String> props2 = PropertiesUtil.load(alias, true);

        Assertions.assertSame(props1, props2);
    }

    @Test
    public void testLoad_MultipleAutoRefreshProperties() throws IOException, InterruptedException {
        File file1 = tempDir.resolve("auto1.properties").toFile();
        File file2 = tempDir.resolve("auto2.properties").toFile();

        try (FileWriter writer = new FileWriter(file1)) {
            writer.write("file1.key=value1\n");
        }

        try (FileWriter writer = new FileWriter(file2)) {
            writer.write("file2.key=value2\n");
        }

        Properties<String, String> props1 = PropertiesUtil.load(file1, true);
        Properties<String, String> props2 = PropertiesUtil.load(file2, true);

        Assertions.assertEquals("value1", props1.get("file1.key"));
        Assertions.assertEquals("value2", props2.get("file2.key"));

        Properties<String, String> props1Again = PropertiesUtil.load(file1, true);
        Assertions.assertSame(props1, props1Again);
    }

    // ==================== load(InputStream) ====================

    @Test
    public void testLoad_InputStream() throws IOException {
        try (InputStream is = new FileInputStream(testPropertiesFile)) {
            Properties<String, String> props = PropertiesUtil.load(is);

            assertNotNull(props);
            assertEquals("value1", props.get("key1"));
            assertEquals("value2", props.get("key2"));
        }
    }

    @Test
    public void testLoad_InputStreamEmpty() throws IOException {
        String emptyProps = "";
        try (InputStream is = new ByteArrayInputStream(emptyProps.getBytes())) {
            Properties<String, String> props = PropertiesUtil.load(is);
            assertNotNull(props);
            assertTrue(props.isEmpty());
        }
    }

    @Test
    public void testLoad_InputStreamWithComments() throws IOException {
        String propsContent = "# This is a comment\nkey1=value1\n! Another comment\nkey2=value2\n";
        try (InputStream is = new ByteArrayInputStream(propsContent.getBytes())) {
            Properties<String, String> props = PropertiesUtil.load(is);
            assertNotNull(props);
            assertEquals("value1", props.get("key1"));
            assertEquals("value2", props.get("key2"));
        }
    }

    @Test
    public void testLoad_InputStreamWithWhitespace() throws IOException {
        String propsContent = "  key1  =  value1  \n  key2=value2\n";
        try (InputStream is = new ByteArrayInputStream(propsContent.getBytes())) {
            Properties<String, String> props = PropertiesUtil.load(is);
            assertNotNull(props);
            // Java properties trims keys and leading whitespace in values
            assertNotNull(props.get("key1"));
        }
    }

    // ==================== load(Reader) ====================

    @Test
    public void testLoad_Reader() throws IOException {
        try (Reader reader = new FileReader(testPropertiesFile)) {
            Properties<String, String> props = PropertiesUtil.load(reader);

            assertNotNull(props);
            assertEquals("value1", props.get("key1"));
            assertEquals("value2", props.get("key2"));
        }
    }

    @Test
    public void testLoad_ReaderEmpty() throws IOException {
        try (Reader reader = new StringReader("")) {
            Properties<String, String> props = PropertiesUtil.load(reader);
            assertNotNull(props);
            assertTrue(props.isEmpty());
        }
    }

    @Test
    public void testLoad_ReaderWithSpecialChars() throws IOException {
        String propsContent = "key.with.dots=value\nkey\\:with\\:colons=value2\n";
        try (Reader reader = new StringReader(propsContent)) {
            Properties<String, String> props = PropertiesUtil.load(reader);
            assertNotNull(props);
            assertEquals("value", props.get("key.with.dots"));
        }
    }

    @Test
    public void testLoad_ReaderWithComments() throws IOException {
        String propsContent = "# Comment line\nkey=value\n";
        try (Reader reader = new StringReader(propsContent)) {
            Properties<String, String> props = PropertiesUtil.load(reader);
            assertEquals("value", props.get("key"));
        }
    }

    @Test
    public void testLoad_ReaderWithMultilineValues() throws IOException {
        String propsContent = "key1=value1\\\n  continued\nkey2=value2\n";
        try (Reader reader = new StringReader(propsContent)) {
            Properties<String, String> props = PropertiesUtil.load(reader);
            assertNotNull(props);
            assertNotNull(props.get("key1"));
        }
    }

    @Test
    public void testLoadFromNonExistentFile() {
        File nonExistentFile = new File("non-existent-file.properties");
        Assertions.assertThrows(UncheckedIOException.class, () -> {
            PropertiesUtil.load(nonExistentFile);
        });
    }

    @Test
    public void testLoad_ReaderWithEqualsInValue() throws IOException {
        String propsContent = "url=jdbc:mysql://localhost:3306/db?param=value&other=test\n";
        try (Reader reader = new StringReader(propsContent)) {
            Properties<String, String> props = PropertiesUtil.load(reader);
            assertNotNull(props);
            assertEquals("jdbc:mysql://localhost:3306/db?param=value&other=test", props.get("url"));
        }
    }

    @Test
    public void testLoad_InputStreamWithUnicodeEscapes() throws IOException {
        String propsContent = "greeting=Hello\\u0020World\n";
        try (InputStream is = new ByteArrayInputStream(propsContent.getBytes())) {
            Properties<String, String> props = PropertiesUtil.load(is);
            assertNotNull(props);
            assertEquals("Hello World", props.get("greeting"));
        }
    }

    // ==================== loadFromXml(File) ====================

    @Test
    public void testLoadFromXml_File() {
        Properties<String, Object> props = PropertiesUtil.loadFromXml(testXmlFile);

        assertNotNull(props);
        assertNotNull(props.get("database"));
        assertNotNull(props.get("timeout"));
        assertEquals(true, props.get("enabled"));
    }

    // ==================== loadFromXml(File, boolean) ====================

    @Test
    public void testLoadFromXml_FileWithAutoRefresh() {
        Properties<String, Object> props = PropertiesUtil.loadFromXml(testXmlFile, true);

        assertNotNull(props);
        assertNotNull(props.get("database"));
    }

    @Test
    public void testLoadFromXml_FileWithoutAutoRefresh() {
        Properties<String, Object> props = PropertiesUtil.loadFromXml(testXmlFile, false);

        assertNotNull(props);
        assertNotNull(props.get("database"));
    }

    @Test
    public void testLoadFromXml_FileAutoRefreshSameInstance() {
        Properties<String, Object> props1 = PropertiesUtil.loadFromXml(testXmlFile, true);
        Properties<String, Object> props2 = PropertiesUtil.loadFromXml(testXmlFile, true);
        Assertions.assertSame(props1, props2);
    }

    // ==================== loadFromXml(File, Class) ====================

    @Test
    public void testLoadFromXml_FileWithClass() {
        Properties<String, Object> props = PropertiesUtil.loadFromXml(testXmlFile, Properties.class);

        assertNotNull(props);
        assertNotNull(props.get("database"));
    }

    @Test
    public void testLoadFromXml_FileWithCustomClass() {
        CustomProperties props = PropertiesUtil.loadFromXml(testXmlFile, CustomProperties.class);

        assertNotNull(props);
        assertTrue(props instanceof CustomProperties);
        assertEquals(5000L, props.get("timeout"));
    }

    // ==================== loadFromXml(File, boolean, Class) ====================

    @Test
    public void testLoadFromXml_FileWithAutoRefreshAndClass() {
        Properties<String, Object> props = PropertiesUtil.loadFromXml(testXmlFile, true, Properties.class);

        assertNotNull(props);
        assertNotNull(props.get("database"));
    }

    @Test
    public void testLoadFromXml_FileWithoutAutoRefreshAndClass() {
        Properties<String, Object> props = PropertiesUtil.loadFromXml(testXmlFile, false, Properties.class);

        assertNotNull(props);
        assertNotNull(props.get("database"));
    }

    @Test
    public void testLoadFromXml_FileInvalid() {
        assertThrows(ParsingException.class, () -> {
            PropertiesUtil.loadFromXml(testInvalidXmlFile);
        });
    }

    @Test
    public void testLoadFromXml_FileNonExistent() {
        File nonExistent = new File(tempDir.toFile(), "nonexistent.xml");
        assertThrows(Exception.class, () -> PropertiesUtil.loadFromXml(nonExistent));
    }

    @Test
    public void testLoadFromXml_FileWithAutoRefreshUtf16() throws Exception {
        File utf16XmlFile = tempDir.resolve("utf16-auto-refresh.xml").toFile();
        Files.writeString(utf16XmlFile.toPath(), "<?xml version=\"1.0\" encoding=\"UTF-16\"?><root><message>v1</message></root>", StandardCharsets.UTF_16);

        Properties<String, Object> props = PropertiesUtil.loadFromXml(utf16XmlFile, true);
        assertEquals("v1", props.get("message"));

        Thread.sleep(1100);

        Files.writeString(utf16XmlFile.toPath(), "<?xml version=\"1.0\" encoding=\"UTF-16\"?><root><message>v2</message></root>", StandardCharsets.UTF_16);

        boolean refreshed = false;
        long deadline = System.currentTimeMillis() + 8000;

        while (System.currentTimeMillis() < deadline) {
            if ("v2".equals(props.get("message"))) {
                refreshed = true;
                break;
            }

            Thread.sleep(200);
        }

        assertTrue(refreshed, "Expected auto-refresh to update UTF-16 XML properties");
    }

    // ==================== loadFromXml(InputStream) ====================

    @Test
    public void testLoadFromXml_InputStream() throws IOException {
        try (InputStream is = new FileInputStream(testXmlFile)) {
            Properties<String, Object> props = PropertiesUtil.loadFromXml(is);

            assertNotNull(props);
            assertNotNull(props.get("database"));
        }
    }

    @Test
    public void testLoadFromXml_InputStreamWithLeadingComment() throws IOException {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><!-- leading comment --><root><name>test</name></root>";

        try (InputStream is = new ByteArrayInputStream(xml.getBytes(Charsets.UTF_8))) {
            Properties<String, Object> props = PropertiesUtil.loadFromXml(is);
            assertEquals("test", props.get("name"));
        }
    }

    @Test
    public void testLoadFromXml_InputStreamInvalid() throws IOException {
        String invalidXml = "<?xml version=\"1.0\"?><root><unclosed></root>";
        try (InputStream is = new ByteArrayInputStream(invalidXml.getBytes())) {
            assertThrows(ParsingException.class, () -> {
                PropertiesUtil.loadFromXml(is);
            });
        }
    }

    @Test
    public void testLoadFromXml_InputStreamEmpty() throws IOException {
        String xml = "<?xml version=\"1.0\"?><root></root>";
        try (InputStream is = new ByteArrayInputStream(xml.getBytes())) {
            Properties<String, Object> props = PropertiesUtil.loadFromXml(is);
            assertNotNull(props);
        }
    }

    @Test
    public void testLoadFromXml_InputStreamWithTypeAttributes() throws IOException {
        String xml = "<?xml version=\"1.0\"?><root><doubleVal type=\"double\">3.14</doubleVal></root>";
        try (InputStream is = new ByteArrayInputStream(xml.getBytes())) {
            Properties<String, Object> props = PropertiesUtil.loadFromXml(is);
            assertEquals(3.14, (Double) props.get("doubleVal"), 0.001);
        }
    }

    // ==================== loadFromXml(Reader) ====================

    @Test
    public void testLoadFromXml_Reader() throws IOException {
        try (Reader reader = new FileReader(testXmlFile)) {
            Properties<String, Object> props = PropertiesUtil.loadFromXml(reader);

            assertNotNull(props);
            assertNotNull(props.get("database"));
        }
    }

    @Test
    public void testLoadFromXml_ReaderWithLeadingComment() throws IOException {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><!-- leading comment --><root><name>reader</name></root>";

        try (Reader reader = new StringReader(xml)) {
            Properties<String, Object> props = PropertiesUtil.loadFromXml(reader);
            assertEquals("reader", props.get("name"));
        }
    }

    @Test
    public void testLoadFromXml_ReaderEmpty() throws IOException {
        String xml = "<?xml version=\"1.0\"?><root></root>";
        try (Reader reader = new StringReader(xml)) {
            Properties<String, Object> props = PropertiesUtil.loadFromXml(reader);
            assertNotNull(props);
        }
    }

    @Test
    public void testLoadFromXml_ReaderWithTypeAttributes() throws IOException {
        String xml = "<?xml version=\"1.0\"?><root>" + "<intVal type=\"int\">42</intVal>" + "<longVal type=\"long\">123456789</longVal>"
                + "<boolVal type=\"boolean\">true</boolVal>" + "</root>";
        try (Reader reader = new StringReader(xml)) {
            Properties<String, Object> props = PropertiesUtil.loadFromXml(reader);
            assertEquals(42, props.get("intVal"));
            assertEquals(123456789L, props.get("longVal"));
            assertEquals(true, props.get("boolVal"));
        }
    }

    @Test
    public void testLoadFromXml_ReaderInvalid() {
        String xml = "<?xml version=\"1.0\"?><root><unclosed></root>";
        assertThrows(ParsingException.class, () -> {
            try (Reader reader = new StringReader(xml)) {
                PropertiesUtil.loadFromXml(reader);
            }
        });
    }

    @Test
    public void testLoadFromXml_FileWithClassNonExistent() {
        File nonExistent = new File(tempDir.toFile(), "nonexistent.xml");
        assertThrows(Exception.class, () -> PropertiesUtil.loadFromXml(nonExistent, Properties.class));
    }

    @Test
    public void testLoadFromXml_FileWithCustomClassAndAutoRefresh() throws IOException, InterruptedException {
        CustomProperties props = PropertiesUtil.loadFromXml(testXmlFile, true, CustomProperties.class);

        assertNotNull(props);
        assertTrue(props instanceof CustomProperties);
        assertEquals(5000L, props.get("timeout"));
    }

    @Test
    public void testLoadFromXml_FileWithAutoRefreshAndClassNonExistent() {
        File nonExistent = new File(tempDir.toFile(), "nonexistent.xml");
        assertThrows(Exception.class, () -> PropertiesUtil.loadFromXml(nonExistent, true, Properties.class));
    }

    // ==================== loadFromXml(InputStream, Class) ====================

    @Test
    public void testLoadFromXml_InputStreamWithClass() throws IOException {
        try (InputStream is = new FileInputStream(testXmlFile)) {
            Properties<String, Object> props = PropertiesUtil.loadFromXml(is, Properties.class);

            assertNotNull(props);
            assertNotNull(props.get("database"));
        }
    }

    @Test
    public void testLoadFromXml_InputStreamWithCustomClass() throws IOException {
        try (InputStream is = new FileInputStream(testXmlFile)) {
            CustomProperties props = PropertiesUtil.loadFromXml(is, CustomProperties.class);

            assertNotNull(props);
            assertTrue(props instanceof CustomProperties);
            assertEquals(5000L, props.get("timeout"));
        }
    }

    // ==================== loadFromXml(Reader, Class) ====================

    @Test
    public void testLoadFromXml_ReaderWithClass() throws IOException {
        try (Reader reader = new FileReader(testXmlFile)) {
            Properties<String, Object> props = PropertiesUtil.loadFromXml(reader, Properties.class);

            assertNotNull(props);
            assertNotNull(props.get("database"));
        }
    }

    @Test
    public void testLoadFromXml_ReaderWithCustomClass() throws IOException {
        try (Reader reader = new FileReader(testXmlFile)) {
            CustomProperties props = PropertiesUtil.loadFromXml(reader, CustomProperties.class);

            assertNotNull(props);
            assertTrue(props instanceof CustomProperties);
            assertEquals(5000L, props.get("timeout"));
        }
    }

    // ==================== Complex types and edge cases ====================

    @Test
    public void testLoadFromXml_WithDuplicatedProperties() throws IOException {
        String xml = "<?xml version=\"1.0\"?><root><item>value1</item><item>value2</item></root>";

        assertThrows(RuntimeException.class, () -> {
            try (Reader reader = new StringReader(xml)) {
                PropertiesUtil.loadFromXml(reader);
            }
        });
    }

    @Test
    public void testLoadFromXml_WithAutoRefresh() throws IOException {
        Properties<String, Object> testProps = new Properties<>();
        testProps.put("key1", "value1");

        File xmlFile = File.createTempFile("test", ".xml");
        try {
            PropertiesUtil.storeToXml(testProps, "root", true, xmlFile);

            Properties<String, Object> loaded = PropertiesUtil.loadFromXml(xmlFile, true);
            Assertions.assertEquals("value1", loaded.get("key1"));
        } finally {
            xmlFile.delete();
        }
    }

    @Test
    public void testXmlWithComplexTypes() throws IOException {
        File complexXml = tempDir.resolve("complex-types.xml").toFile();
        try (FileWriter writer = new FileWriter(complexXml)) {
            writer.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
            writer.write("<config>\n");
            writer.write("  <stringValue>test string</stringValue>\n");
            writer.write("  <intValue type=\"int\">42</intValue>\n");
            writer.write("  <longValue type=\"long\">1234567890123</longValue>\n");
            writer.write("  <doubleValue type=\"double\">3.14159</doubleValue>\n");
            writer.write("  <floatValue type=\"float\">2.718</floatValue>\n");
            writer.write("  <booleanValue type=\"boolean\">true</booleanValue>\n");
            writer.write("  <byteValue type=\"byte\">127</byteValue>\n");
            writer.write("  <shortValue type=\"short\">32767</shortValue>\n");
            writer.write("</config>\n");
        }

        Properties<String, Object> props = PropertiesUtil.loadFromXml(complexXml);

        Assertions.assertEquals("test string", props.get("stringValue"));
        Assertions.assertEquals(42, props.get("intValue"));
        Assertions.assertEquals(1234567890123L, props.get("longValue"));
        Assertions.assertEquals(3.14159, (Double) props.get("doubleValue"), 0.00001);
        Assertions.assertEquals(2.718f, (Float) props.get("floatValue"), 0.001f);
        Assertions.assertEquals(true, props.get("booleanValue"));
        Assertions.assertEquals((byte) 127, props.get("byteValue"));
        Assertions.assertEquals((short) 32767, props.get("shortValue"));
    }

    @Test
    public void testXmlWithDuplicatedPropertyNames() throws IOException {
        File duplicatedXml = tempDir.resolve("duplicated.xml").toFile();
        try (FileWriter writer = new FileWriter(duplicatedXml)) {
            writer.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
            writer.write("<config>\n");
            writer.write("  <item>first</item>\n");
            writer.write("  <item>second</item>\n");
            writer.write("</config>\n");
        }

        Assertions.assertThrows(RuntimeException.class, () -> {
            PropertiesUtil.loadFromXml(duplicatedXml);
        });
    }

    @Test
    public void testLoadFromXml_InputStream_DefaultClass() throws IOException {
        String xmlContent = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<config>\n  <key1>value1</key1>\n  <key2>value2</key2>\n</config>\n";
        try (InputStream is = new ByteArrayInputStream(xmlContent.getBytes(StandardCharsets.UTF_8))) {
            Properties<String, Object> props = PropertiesUtil.loadFromXml(is, Properties.class);
            assertNotNull(props);
            assertEquals("value1", props.get("key1"));
            assertEquals("value2", props.get("key2"));
        }
    }

    @Test
    public void testLoadFromXml_Reader_DefaultClass() throws IOException {
        String xmlContent = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<config>\n  <host>localhost</host>\n  <port>8080</port>\n</config>\n";
        try (Reader reader = new StringReader(xmlContent)) {
            Properties<String, Object> props = PropertiesUtil.loadFromXml(reader, Properties.class);
            assertNotNull(props);
            assertEquals("localhost", props.get("host"));
        }
    }

    @Test
    public void testLoadFromXml_InputStream_InvalidXml() {
        String invalidXml = "this is not xml";
        InputStream is = new ByteArrayInputStream(invalidXml.getBytes(StandardCharsets.UTF_8));
        assertThrows(Exception.class, () -> PropertiesUtil.loadFromXml(is, Properties.class));
    }

    // ==================== loadFromXml merge path (output != null) ====================

    @Test
    public void testLoadFromXml_refreshMerge_removesOldKeys() throws IOException {
        // Create initial XML with two keys
        String xmlV1 = "<?xml version=\"1.0\"?><root><key1>v1</key1><key2>v2</key2></root>";
        Properties<String, Object> loaded = PropertiesUtil.loadFromXml(new java.io.ByteArrayInputStream(xmlV1.getBytes()), Properties.class);
        assertEquals("v1", loaded.get("key1"));
        assertEquals("v2", loaded.get("key2"));
    }

    @Test
    public void testLoadFromXml_WithCustomProperties_multipleKeys() throws IOException {
        String xml = "<?xml version=\"1.0\"?><config>" + "<host>localhost</host>" + "<port type=\"int\">8080</port>" + "<ssl type=\"boolean\">true</ssl>"
                + "</config>";

        java.io.StringReader reader = new java.io.StringReader(xml);
        CustomProperties props = PropertiesUtil.loadFromXml(reader, CustomProperties.class);

        assertNotNull(props);
        assertTrue(props instanceof CustomProperties);
        assertEquals("localhost", props.get("host"));
        assertEquals(8080, props.get("port"));
        assertEquals(true, props.get("ssl"));
    }

    @Test
    public void testLoadFromXml_WithPropertiesSubclassSetterForNestedProperty() throws IOException {
        final String xml = "<?xml version=\"1.0\"?><config><nested><name>alpha</name></nested></config>";

        final TypedProperties props = PropertiesUtil.loadFromXml(new StringReader(xml), TypedProperties.class);

        assertNotNull(props.getNested());
        assertEquals(NestedProperties.class, props.getNested().getClass());
        assertEquals("alpha", props.getNested().getName());
    }

    // ==================== store(Properties, String, File) ====================

    @Test
    public void testStore_File() throws IOException {
        Properties<String, String> props = new Properties<>();
        props.put("testKey1", "testValue1");
        props.put("testKey2", "testValue2");

        File outputFile = tempDir.resolve("output.properties").toFile();
        PropertiesUtil.store(props, "Test Properties", outputFile);

        assertTrue(outputFile.exists());

        Properties<String, String> loaded = PropertiesUtil.load(outputFile);
        assertEquals("testValue1", loaded.get("testKey1"));
        assertEquals("testValue2", loaded.get("testKey2"));
    }

    @Test
    public void testStore_FileWithNullComments() throws IOException {
        Properties<String, String> props = new Properties<>();
        props.put("key", "value");

        File outputFile = tempDir.resolve("output2.properties").toFile();
        PropertiesUtil.store(props, null, outputFile);

        assertTrue(outputFile.exists());
    }

    @Test
    public void testStore_FileEmptyProperties() throws IOException {
        Properties<String, String> props = new Properties<>();
        File outputFile = tempDir.resolve("empty-output.properties").toFile();
        PropertiesUtil.store(props, "Empty", outputFile);

        assertTrue(outputFile.exists());
        Properties<String, String> loaded = PropertiesUtil.load(outputFile);
        assertTrue(loaded.isEmpty());
    }

    // ==================== store(Properties, String, OutputStream) ====================

    @Test
    public void testStore_OutputStream() throws IOException {
        Properties<String, String> props = new Properties<>();
        props.put("testKey", "testValue");

        try (ByteArrayOutputStream os = new ByteArrayOutputStream()) {
            PropertiesUtil.store(props, "Test", os);

            String output = os.toString();
            assertTrue(output.contains("testKey"));
            assertTrue(output.contains("testValue"));
        }
    }

    @Test
    public void testStore_OutputStreamEmpty() throws IOException {
        Properties<String, String> props = new Properties<>();

        try (ByteArrayOutputStream os = new ByteArrayOutputStream()) {
            PropertiesUtil.store(props, "Empty", os);
            assertNotNull(os.toString());
        }
    }

    @Test
    public void testStore_OutputStreamNullComments() throws IOException {
        Properties<String, String> props = new Properties<>();
        props.put("key", "value");
        try (ByteArrayOutputStream os = new ByteArrayOutputStream()) {
            PropertiesUtil.store(props, null, os);
            String output = os.toString();
            assertTrue(output.contains("key"));
        }
    }

    // ==================== store(Properties, String, Writer) ====================

    @Test
    public void testStore_Writer() throws IOException {
        Properties<String, String> props = new Properties<>();
        props.put("testKey", "testValue");

        try (StringWriter writer = new StringWriter()) {
            PropertiesUtil.store(props, "Test", writer);

            String output = writer.toString();
            assertTrue(output.contains("testKey"));
            assertTrue(output.contains("testValue"));
        }
    }

    @Test
    public void testStore_WriterMultipleProperties() throws IOException {
        Properties<String, String> props = new Properties<>();
        props.put("key1", "value1");
        props.put("key2", "value2");
        props.put("key3", "value3");

        try (StringWriter writer = new StringWriter()) {
            PropertiesUtil.store(props, "Multiple", writer);

            String output = writer.toString();
            assertTrue(output.contains("key1"));
            assertTrue(output.contains("key2"));
            assertTrue(output.contains("key3"));
        }
    }

    @Test
    public void testStore_WriterNullComments() throws IOException {
        Properties<String, String> props = new Properties<>();
        props.put("key", "value");
        try (StringWriter writer = new StringWriter()) {
            PropertiesUtil.store(props, null, writer);
            String output = writer.toString();
            assertTrue(output.contains("key"));
        }
    }

    @Test
    public void testStore_WriterEmptyProperties() throws IOException {
        Properties<String, String> props = new Properties<>();
        try (StringWriter writer = new StringWriter()) {
            PropertiesUtil.store(props, "Empty", writer);
            assertNotNull(writer.toString());
        }
    }

    // ==================== Round trip tests ====================

    @Test
    public void testStoreAndLoadRoundTrip() throws IOException {
        Properties<String, String> original = new Properties<>();
        original.put("key1", "value1");
        original.put("key2", "value2");
        original.put("key3", "value3");

        File tempFile = tempDir.resolve("roundtrip.properties").toFile();
        PropertiesUtil.store(original, "Round trip test", tempFile);

        Properties<String, String> loaded = PropertiesUtil.load(tempFile);

        assertEquals(original.size(), loaded.size());
        assertEquals(original.get("key1"), loaded.get("key1"));
        assertEquals(original.get("key2"), loaded.get("key2"));
        assertEquals(original.get("key3"), loaded.get("key3"));
    }

    @Test
    public void testStoreAndLoadRoundTrip_Unicode() throws IOException {
        Properties<String, String> original = new Properties<>();
        original.put("greeting", "Hello, \u4f60\u597d, caf\u00e9");

        File tempFile = tempDir.resolve("roundtrip-unicode.properties").toFile();
        PropertiesUtil.store(original, "Unicode round trip test", tempFile);

        Properties<String, String> loaded = PropertiesUtil.load(tempFile);
        assertEquals(original.get("greeting"), loaded.get("greeting"));
    }

    @Test
    public void testStoreAndLoadConsistency() throws IOException {
        Properties<String, Object> originalProps = new Properties<>();
        originalProps.put("string", "value");
        originalProps.put("integer", 123);
        originalProps.put("long", 456L);
        originalProps.put("boolean", true);
        originalProps.put("double", 3.14);

        Properties<String, Object> nestedProps = new Properties<>();
        nestedProps.put("nested.string", "nested value");
        nestedProps.put("nested.int", 789);
        originalProps.put("nested", nestedProps);

        File xmlFile = tempDir.resolve("consistency.xml").toFile();
        PropertiesUtil.storeToXml(originalProps, "test", true, xmlFile);

        Properties<String, Object> loadedProps = PropertiesUtil.loadFromXml(xmlFile);

        Assertions.assertEquals(originalProps.get("string"), loadedProps.get("string"));
        Assertions.assertEquals(originalProps.get("integer"), loadedProps.get("integer"));
        Assertions.assertEquals(originalProps.get("long"), loadedProps.get("long"));
        Assertions.assertEquals(originalProps.get("boolean"), loadedProps.get("boolean"));
        Assertions.assertEquals(originalProps.get("double"), loadedProps.get("double"));

        Properties<String, Object> loadedNested = (Properties<String, Object>) loadedProps.get("nested");
        Properties<String, Object> originalNested = (Properties<String, Object>) originalProps.get("nested");
        Assertions.assertEquals(originalNested.get("nested.string"), loadedNested.get("nested.string"));
        Assertions.assertEquals(originalNested.get("nested.int"), loadedNested.get("nested.int"));
    }

    @Test
    public void testPropertiesWithSpecialCharacters() throws IOException {
        Properties<String, String> props = new Properties<>();
        props.put("key.with.dots", "value with spaces");
        props.put("key:with:colons", "value=with=equals");
        props.put("key\\with\\backslashes", "value\nwith\nnewlines");

        File outputFile = tempDir.resolve("special.properties").toFile();
        PropertiesUtil.store(props, "Special Characters Test", outputFile);

        Properties<String, String> loadedProps = PropertiesUtil.load(outputFile);
        Assertions.assertEquals("value with spaces", loadedProps.get("key.with.dots"));
        Assertions.assertEquals("value=with=equals", loadedProps.get("key:with:colons"));
        Assertions.assertTrue(loadedProps.get("key\\with\\backslashes").contains("with"));
    }

    // ==================== store with various property types ====================

    @Test
    public void testStore_OutputStream_LargeProperties() throws IOException {
        Properties<String, String> props = new Properties<>();
        for (int i = 0; i < 100; i++) {
            props.put("key" + i, "value" + i);
        }

        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
        PropertiesUtil.store(props, "Large properties test", baos);
        String output = baos.toString();

        assertTrue(output.contains("key0"));
        assertTrue(output.contains("key99"));
        assertTrue(output.contains("value0"));
        assertTrue(output.contains("value99"));
    }

    @Test
    public void testStore_Writer_WithSpecialCharacters() throws IOException {
        Properties<String, String> props = new Properties<>();
        props.put("message", "Hello, World!");
        props.put("url", "http://example.com/path?a=1&b=2");

        java.io.StringWriter sw = new java.io.StringWriter();
        PropertiesUtil.store(props, "Special characters", sw);
        String output = sw.toString();

        assertTrue(output.contains("message"));
        assertTrue(output.contains("url"));
    }

    // ==================== storeToXml(Properties, String, boolean, File) ====================

    @Test
    public void collisionsAreRejectedBeforeEitherFormatTouchesTheDestination() throws IOException {
        final Properties<Object, Object> text = new Properties<>().set(1, "first").set("1", "second");
        final Properties<Object, Object> nested = new Properties<>().set("retry-count", "1").set("retryCount", "2");
        final Properties<Object, Object> xml = new Properties<>().set("nested", nested);
        final File file = tempDir.resolve("preserve.txt").toFile();
        Files.writeString(file.toPath(), "original");
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final StringWriter chars = new StringWriter();

        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.store(text, null, file));
        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.store(text, null, bytes));
        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.store(text, null, chars));
        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.storeToXml(xml, "root", true, file));
        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.storeToXml(xml, "root", false, bytes));
        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.storeToXml(xml, "root", true, chars));
        assertEquals("original", Files.readString(file.toPath()));
        assertEquals(0, bytes.size());
        assertEquals("", chars.toString());

        // Only emitted names participate. Each sibling group has its own namespace.
        nested.put("retry-count", null);
        xml.put("retryCount", "root value");
        PropertiesUtil.storeToXml(xml, "root", true, chars);
        final Properties<?, ?> loaded = PropertiesUtil.loadFromXml(new StringReader(chars.toString()));
        assertEquals("root value", loaded.get("retryCount"));
        assertEquals("2", ((Properties<?, ?>) loaded.get("nested")).get("retryCount"));
    }

    @Test
    public void xmlAlsoChecksRenderedKeysWithNonstandardMaps() {
        final Properties<Object, Object> identity = new Properties<>(new java.util.IdentityHashMap<>());
        identity.put(new String("key"), "a");
        identity.put(new String("key"), "b");
        final StringWriter writer = new StringWriter();
        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.storeToXml(identity, "root", true, writer));

        // A non-string key can render exactly like an earlier, unchanged string key.
        final Properties<Object, Object> mixed = new Properties<>().set("key", 1).set(new StringBuilder("key"), 2);
        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.storeToXml(mixed, "root", false, writer));
        assertEquals("", writer.toString());
    }

    @Test
    public void xmlUsesTheValidatedKeyAndAllowsSharedNestedObjects() {
        final AtomicInteger reads = new AtomicInteger();
        final Object key = new Object() {
            @Override
            public String toString() {
                return reads.incrementAndGet() == 1 ? "name" : "other";
            }
        };
        final Properties<Object, Object> shared = new Properties<>().set(key, "one");
        final Properties<Object, Object> source = new Properties<>().set("first", shared).set("second", shared);
        final StringWriter text = new StringWriter();
        PropertiesUtil.storeToXml(source, "root", true, text);
        final Properties<?, ?> restored = PropertiesUtil.loadFromXml(new StringReader(text.toString()));
        assertEquals(1, reads.get());
        assertEquals(Map.of("name", "one"), restored.get("first"));
        assertEquals(restored.get("first"), restored.get("second"));
    }

    @Test
    public void directXmlWritersDeclareTheirActualEncodingAndStayOpen() throws IOException {
        final Properties<String, String> source = new Properties<String, String>().set("title", "caf\u00e9");
        for (final var charset : List.of(StandardCharsets.ISO_8859_1, StandardCharsets.UTF_8, StandardCharsets.UTF_16, StandardCharsets.UTF_16BE,
                StandardCharsets.UTF_16LE)) {
            final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (final var writer = new java.io.OutputStreamWriter(bytes, charset)) {
                PropertiesUtil.storeToXml(source, "root", true, writer);
                assertEquals(source, PropertiesUtil.loadFromXml(new ByteArrayInputStream(bytes.toByteArray())), charset.name());
                writer.write(" ");
            }
        }
    }

    @Test
    public void xmlWritersPreserveTextBeyondTheDestinationCharset() throws IOException {
        final String value = "caf\u00e9 <&> \u20ac \uD83C\uDF31 \u4E2D";
        final Properties<String, Object> source = new Properties<>();
        source.set("title", value).set("details", new Properties<String, String>().set("longText", value.repeat(4_000)));
        for (final var charset : List.of(StandardCharsets.US_ASCII, StandardCharsets.ISO_8859_1)) {
            final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            // A strict encoder catches an accidental write of an unrepresentable character before the default replacement can mask it.
            try (final var writer = new java.io.OutputStreamWriter(bytes, charset.newEncoder())) {
                PropertiesUtil.storeToXml(source, "root", true, writer);
                assertEquals(source, PropertiesUtil.loadFromXml(new ByteArrayInputStream(bytes.toByteArray())), charset.name());
                writer.write(" ");
            }
        }
    }

    @Test
    public void xmlWritersPreserveAsciiInLegacyEncodings() throws IOException {
        final Properties<String, String> source = new Properties<String, String>().set("value", "100% <&> [x] \\ ^~");
        for (final String name : List.of("IBM420", "IBM864", "x-IBM1097", "x-IBM943")) {
            if (!Charset.isSupported(name)) {
                continue;
            }
            final Charset charset = Charset.forName(name);
            final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (final var writer = new java.io.OutputStreamWriter(bytes, charset.newEncoder())) {
                PropertiesUtil.storeToXml(source, "root", true, writer);
            }
            // Decode with the supplied charset so the XML reader need not recognize an optional encoding by name.
            final String xml = bytes.toString(charset);
            assertTrue(xml.startsWith("<?xml version=\"1.0\" encoding=\"" + charset.name() + "\"?>"), name);
            assertEquals(source, PropertiesUtil.loadFromXml(new StringReader(xml)), name);
        }
    }

    @Test
    public void xmlWritersRejectUnrepresentableElementNamesBeforeWriting() throws IOException {
        final Properties<String, Object> source = new Properties<>();
        source.set("name", "text");
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (final var writer = new java.io.OutputStreamWriter(bytes, StandardCharsets.US_ASCII)) {
            assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.storeToXml(source, "caf\u00e9", false, writer));
            source.set("nested", new Properties<String, String>().set("\u4E2D", "text"));
            assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.storeToXml(source, "root", true, writer));
            writer.flush();
            assertEquals(0, bytes.size());
        }
    }

    @Test
    public void xmlWritersPreserveCharactersWithAmbiguousByteMappings() throws IOException {
        // Both yen and backslash encode as 0x5c in Shift_JIS. canEncode alone misses that distinction.
        final Properties<String, String> source = new Properties<String, String>().set("\u672c", "\u00a5 \\ \u4e2d");
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (final var writer = new java.io.OutputStreamWriter(bytes, "Shift_JIS")) {
            PropertiesUtil.storeToXml(source, "root", true, writer);
            assertEquals(source, PropertiesUtil.loadFromXml(new ByteArrayInputStream(bytes.toByteArray())));
        }
    }

    @Test
    public void deepXmlWritingAndCycleChecksAvoidRecursion() {
        final int depth = 10_000;
        final Properties<String, Object> root = new Properties<>();
        Properties<String, Object> leaf = root;
        for (int i = 0; i < depth; i++) {
            final Properties<String, Object> child = new Properties<>();
            leaf.put("p", child);
            leaf = child;
        }
        leaf.put("v", "ok");

        final StringWriter output = new StringWriter();
        PropertiesUtil.storeToXml(root, "r", false, output);
        assertTrue(output.toString().endsWith("<r>" + "<p>".repeat(depth) + "<v>ok</v>" + "</p>".repeat(depth) + "</r>"));

        leaf.put("v", root);
        final StringWriter empty = new StringWriter();
        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.storeToXml(root, "r", true, empty));
        assertEquals("", empty.toString());
    }

    @Test
    public void testStoreToXml_File() throws IOException {
        Properties<String, Object> props = new Properties<>();
        props.put("key1", "value1");
        props.put("key2", 123);

        File outputFile = tempDir.resolve("output.xml").toFile();
        PropertiesUtil.storeToXml(props, "config", true, outputFile);

        assertTrue(outputFile.exists());

        Properties<String, Object> loaded = PropertiesUtil.loadFromXml(outputFile);
        assertEquals("value1", loaded.get("key1"));
    }

    @Test
    public void testStoreToXml_FileWithoutTypeInfo() throws IOException {
        Properties<String, Object> props = new Properties<>();
        props.put("key1", "value1");

        File outputFile = tempDir.resolve("output_no_type.xml").toFile();
        PropertiesUtil.storeToXml(props, "config", false, outputFile);

        assertTrue(outputFile.exists());
    }

    @Test
    public void testStoreToXml_FileEmptyProperties() throws IOException {
        Properties<String, Object> props = new Properties<>();
        File outputFile = tempDir.resolve("empty-output.xml").toFile();
        PropertiesUtil.storeToXml(props, "empty", true, outputFile);

        assertTrue(outputFile.exists());
        assertTrue(outputFile.length() > 0);
    }

    @Test
    public void testStoreToXml_FileNestedProperties() throws IOException {
        Properties<String, Object> props = new Properties<>();
        Properties<String, Object> nested = new Properties<>();
        nested.put("nestedKey", "nestedValue");
        props.put("nested", nested);

        File outputFile = tempDir.resolve("nested-output.xml").toFile();
        PropertiesUtil.storeToXml(props, "config", true, outputFile);

        assertTrue(outputFile.exists());
        String content = Files.readString(outputFile.toPath());
        assertTrue(content.contains("nested"));
        assertTrue(content.contains("nestedKey"));
    }

    // ==================== storeToXml(Properties, String, boolean, OutputStream) ====================

    @Test
    public void testStoreToXml_OutputStream() throws IOException {
        Properties<String, Object> props = new Properties<>();
        props.put("key1", "value1");
        props.put("key2", true);

        try (ByteArrayOutputStream os = new ByteArrayOutputStream()) {
            PropertiesUtil.storeToXml(props, "config", true, os);

            String output = os.toString();
            assertTrue(output.contains("key1"));
            assertTrue(output.contains("value1"));
        }
    }

    @Test
    public void testStoreToXml_OutputStreamWithTypeInfo() throws IOException {
        Properties<String, Object> props = new Properties<>();
        props.put("port", 8080);

        try (ByteArrayOutputStream os = new ByteArrayOutputStream()) {
            PropertiesUtil.storeToXml(props, "config", true, os);

            String output = os.toString();
            assertTrue(output.contains("port"));
            assertTrue(output.contains("type="));
        }
    }

    @Test
    public void testStoreToXml_OutputStreamWithoutTypeInfo() throws IOException {
        Properties<String, Object> props = new Properties<>();
        props.put("key", "value");
        props.put("num", 42);

        try (ByteArrayOutputStream os = new ByteArrayOutputStream()) {
            PropertiesUtil.storeToXml(props, "config", false, os);
            String output = os.toString();
            assertTrue(output.contains("key"));
        }
    }

    @Test
    public void testStoreToXml_OutputStreamEmptyProperties() throws IOException {
        Properties<String, Object> props = new Properties<>();
        try (ByteArrayOutputStream os = new ByteArrayOutputStream()) {
            PropertiesUtil.storeToXml(props, "empty", true, os);
            assertTrue(os.toString().contains("<?xml"));
        }
    }

    // ==================== storeToXml(Properties, String, boolean, Writer) ====================

    @Test
    public void testStoreToXml_Writer() throws IOException {
        Properties<String, Object> props = new Properties<>();
        props.put("key1", "value1");

        try (StringWriter writer = new StringWriter()) {
            PropertiesUtil.storeToXml(props, "config", true, writer);

            String output = writer.toString();
            assertTrue(output.contains("key1"));
            assertTrue(output.contains("value1"));
            assertTrue(output.contains("<?xml"));
        }
    }

    @Test
    public void testStoreToXml_WriterNestedProperties() throws IOException {
        Properties<String, Object> props = new Properties<>();
        Properties<String, Object> nested = new Properties<>();
        nested.put("nestedKey", "nestedValue");
        props.put("nested", nested);

        try (StringWriter writer = new StringWriter()) {
            PropertiesUtil.storeToXml(props, "config", true, writer);

            String output = writer.toString();
            assertTrue(output.contains("nested"));
        }
    }

    @Test
    public void testStoreToXml_WriterWithoutTypeInfo() throws IOException {
        Properties<String, Object> props = new Properties<>();
        props.put("key", "value");

        try (StringWriter writer = new StringWriter()) {
            PropertiesUtil.storeToXml(props, "config", false, writer);
            String output = writer.toString();
            assertTrue(output.contains("key"));
            assertTrue(output.contains("<?xml"));
        }
    }

    @Test
    public void testStoreToXml_WriterWithVariousTypes() throws IOException {
        Properties<String, Object> props = new Properties<>();
        props.put("strVal", "hello");
        props.put("intVal", 42);
        props.put("boolVal", true);
        props.put("longVal", 123456L);
        props.put("doubleVal", 3.14);

        try (StringWriter writer = new StringWriter()) {
            PropertiesUtil.storeToXml(props, "root", true, writer);
            String output = writer.toString();
            assertTrue(output.contains("strVal"));
            assertTrue(output.contains("intVal"));
            assertTrue(output.contains("boolVal"));
        }
    }

    @Test
    public void testStoreToXmlAndLoadRoundTrip() throws IOException {
        Properties<String, Object> original = new Properties<>();
        original.put("stringKey", "stringValue");
        original.put("intKey", 42);
        original.put("boolKey", true);

        File tempFile = tempDir.resolve("roundtrip.xml").toFile();
        PropertiesUtil.storeToXml(original, "root", true, tempFile);

        Properties<String, Object> loaded = PropertiesUtil.loadFromXml(tempFile);

        assertNotNull(loaded);
        assertEquals("stringValue", loaded.get("stringKey"));
    }

    @Test
    public void testStoreToXmlAndLoadRoundTrip_Unicode() throws IOException {
        Properties<String, Object> original = new Properties<>();
        original.put("greeting", "Hello, \u4f60\u597d, caf\u00e9");

        File tempFile = tempDir.resolve("roundtrip-unicode.xml").toFile();
        PropertiesUtil.storeToXml(original, "root", true, tempFile);

        String xmlContent = Files.readString(tempFile.toPath(), Charsets.UTF_8);
        assertTrue(xmlContent.contains("encoding=\"UTF-8\""));
        assertTrue(xmlContent.contains("\u4f60\u597d"));

        Properties<String, Object> loaded = PropertiesUtil.loadFromXml(tempFile);
        assertEquals(original.get("greeting"), loaded.get("greeting"));
    }

    @Test
    public void testStoreToXml_RoundTripWithNestedAndSimple() throws IOException {
        Properties<String, Object> props = new Properties<>();
        props.put("name", "app");
        Properties<String, Object> db = new Properties<>();
        db.put("host", "localhost");
        db.put("port", 3306);
        props.put("database", db);

        File xmlFile = tempDir.resolve("nested-roundtrip.xml").toFile();
        PropertiesUtil.storeToXml(props, "config", true, xmlFile);

        Properties<String, Object> loaded = PropertiesUtil.loadFromXml(xmlFile);
        assertEquals("app", loaded.get("name"));
        assertNotNull(loaded.get("database"));
    }

    @Test
    public void testStoreToXml_OutputStreamWithNullValue() throws IOException {
        Properties<String, Object> props = new Properties<>();
        props.put("key1", "value1");
        // null values should be skipped in storeToXml

        try (ByteArrayOutputStream os = new ByteArrayOutputStream()) {
            PropertiesUtil.storeToXml(props, "config", true, os);
            String output = os.toString();
            assertTrue(output.contains("<?xml"));
            assertTrue(output.contains("key1"));
        }
    }

    @Test
    public void testStoreToXml_Writer_AndLoadBack() throws IOException {
        Properties<String, Object> props = new Properties<>();
        props.put("app", "test-app");
        props.put("version", "1.0");

        StringWriter sw = new StringWriter();
        PropertiesUtil.storeToXml(props, "root", true, sw);
        String xmlOutput = sw.toString();
        assertTrue(xmlOutput.contains("app"));
        assertTrue(xmlOutput.contains("test-app"));
        assertTrue(xmlOutput.contains("version"));
        assertTrue(xmlOutput.contains("1.0"));
    }

    // ==================== storeToXml with null value (skipped) ====================

    @Test
    public void testStoreToXml_Writer_NullValueSkipped() throws IOException {
        // A null value in the properties should be skipped (not serialized)
        Properties<String, Object> props = new Properties<>();
        props.put("key1", "value1");
        props.put("key2", null); // null value — should be skipped

        StringWriter sw = new StringWriter();
        PropertiesUtil.storeToXml(props, "root", true, sw);
        String xml = sw.toString();
        assertTrue(xml.contains("key1"));
        assertTrue(xml.contains("value1"));
        // key2 with null value should not appear as an element
        assertFalse(xml.contains("<key2>null</key2>"));
    }

    @Test
    public void testStoreToXml_Writer_ListProperty_isSerializedWithoutDiscardingScalar() throws IOException {
        // A paired "name"/"nameList" mapping must remain two distinct mappings. Emitting the list
        // as repeated <name> elements both discarded the scalar and produced XML loadFromXml rejects.
        Properties<String, Object> props = new Properties<>();
        props.put("server", "last");
        props.put("serverList", new java.util.ArrayList<>(java.util.Arrays.asList("alpha", "beta")));

        StringWriter sw = new StringWriter();
        PropertiesUtil.storeToXml(props, "root", true, sw);
        String xml = sw.toString();

        Properties<String, Object> reloaded = PropertiesUtil.loadFromXml(new java.io.StringReader(xml));
        assertEquals("last", reloaded.get("server"));
        assertEquals(java.util.Arrays.asList("alpha", "beta"), reloaded.get("serverList"));
    }

    @Test
    public void testStoreToXml_Writer_CustomProperties_typeInfo() throws IOException {
        // When the property value is a custom Properties subclass, it should serialize with type info
        CustomProperties nested = new CustomProperties();
        nested.put("innerKey", "innerValue");

        Properties<String, Object> props = new Properties<>();
        props.put("sub", nested);

        StringWriter sw = new StringWriter();
        PropertiesUtil.storeToXml(props, "root", true, sw);
        String xml = sw.toString();
        assertTrue(xml.contains("sub"));
        assertTrue(xml.contains("innerKey"));
        assertTrue(xml.contains("innerValue"));
    }

    @Test
    public void testStoreToXml_Writer_StringValue_noTypeInfo() throws IOException {
        Properties<String, Object> props = new Properties<>();
        props.put("name", "Alice");

        StringWriter sw = new StringWriter();
        PropertiesUtil.storeToXml(props, "config", false, sw);
        String xml = sw.toString();
        // Without type info, no type attribute
        assertFalse(xml.contains("type=\"String\""));
        assertTrue(xml.contains("<name>Alice</name>"));
    }

    @Test
    public void testStoreToXml_Writer_FloatValue() throws IOException {
        Properties<String, Object> props = new Properties<>();
        props.put("ratio", 0.5f);

        StringWriter sw = new StringWriter();
        PropertiesUtil.storeToXml(props, "root", true, sw);
        String xml = sw.toString();
        assertTrue(xml.contains("ratio"));
        assertTrue(xml.contains("type=\"float\""));
    }

    @Test
    public void testStoreToXml_Writer_NonPrimitiveType() throws IOException {
        // A java.util.Date is not a primitive wrapper, so declaringName() should be used for type info
        java.util.Date date = new java.util.Date(0);
        Properties<String, Object> props = new Properties<>();
        props.put("startDate", date);

        StringWriter sw = new StringWriter();
        // Should not throw even for date types
        PropertiesUtil.storeToXml(props, "root", true, sw);
        String xml = sw.toString();
        assertTrue(xml.contains("startDate"));
    }

    @Test
    public void testStoreToXml_OutputStream_LongStringValue() throws IOException {
        StringBuilder longValue = new StringBuilder();
        for (int i = 0; i < 1000; i++) {
            longValue.append("x");
        }
        Properties<String, Object> props = new Properties<>();
        props.put("longKey", longValue.toString());

        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
        PropertiesUtil.storeToXml(props, "root", true, baos);
        String xml = baos.toString();

        assertTrue(xml.contains("longKey"));
        assertTrue(xml.contains(longValue.toString()));
    }

    @Test
    public void testStoreToXml_Writer_WithTypeInfoRootAttribute() throws IOException {
        Properties<String, Object> props = new Properties<>();
        props.put("port", 8080);
        props.put("enabled", true);

        java.io.StringWriter writer = new java.io.StringWriter();
        PropertiesUtil.storeToXml(props, "config", true, writer);

        String xml = writer.toString();
        assertTrue(xml.contains("<config>"));
        assertTrue(xml.contains("<port type=\"int\">8080</port>"));
        assertTrue(xml.contains("<enabled type=\"boolean\">true</enabled>"));

        Properties<String, Object> loaded = PropertiesUtil.loadFromXml(new java.io.StringReader(xml), Properties.class);
        assertEquals(8080, loaded.get("port"));
        assertEquals(true, loaded.get("enabled"));
    }

    // ==================== xmlToJava(String, ...) ====================

    @Test
    public void testXmlToJava_FromString() throws IOException {
        String xml = "<?xml version=\"1.0\"?><config><name>Test</name><version type=\"int\">1</version></config>";

        String srcPath = tempDir.resolve("src").toFile().getAbsolutePath();
        new File(srcPath).mkdirs();

        PropertiesUtil.xmlToJava(xml, srcPath, "com.test", "TestConfig", false);

        File generatedFile = new File(srcPath + File.separator + "com" + File.separator + "test", "TestConfig.java");
        assertTrue(generatedFile.exists());

        String content = new String(Files.readAllBytes(generatedFile.toPath()));
        assertTrue(content.contains("package com.test;"));
        assertTrue(content.contains("class TestConfig"));
    }

    @Test
    public void testXmlToJava_FromStringWithPublicFields() throws IOException {
        String xml = "<?xml version=\"1.0\"?><app><title>MyApp</title></app>";

        String srcPath = tempDir.resolve("src2").toFile().getAbsolutePath();
        new File(srcPath).mkdirs();

        PropertiesUtil.xmlToJava(xml, srcPath, "com.test2", "AppConfig", true);

        File generatedFile = new File(srcPath + File.separator + "com" + File.separator + "test2", "AppConfig.java");
        assertTrue(generatedFile.exists());
    }

    @Test
    public void testXmlToJava_FromStringWithDuplicatedPropNames() throws IOException {
        String xml = "<?xml version=\"1.0\"?><root><item>value1</item><item>value2</item></root>";

        String srcPath = tempDir.resolve("src9").toFile().getAbsolutePath();
        new File(srcPath).mkdirs();

        assertThrows(RuntimeException.class, () -> {
            PropertiesUtil.xmlToJava(xml, srcPath, "com.test9", "DupConfig", false);
        });
    }

    // ==================== xmlToJava(File, ...) ====================

    @Test
    public void testXmlToJava_FromFile() throws IOException {
        String srcPath = tempDir.resolve("src3").toFile().getAbsolutePath();
        new File(srcPath).mkdirs();

        PropertiesUtil.xmlToJava(testComplexXmlFile, srcPath, "com.test3", "ComplexConfig", false);

        File generatedFile = new File(srcPath + File.separator + "com" + File.separator + "test3", "ComplexConfig.java");
        assertTrue(generatedFile.exists());

        String content = new String(Files.readAllBytes(generatedFile.toPath()));
        assertTrue(content.contains("package com.test3;"));
        assertTrue(content.contains("class ComplexConfig"));
    }

    @Test
    public void testXmlToJava_FromFileWithNullClassName() throws IOException {
        String srcPath = tempDir.resolve("src4").toFile().getAbsolutePath();
        new File(srcPath).mkdirs();

        PropertiesUtil.xmlToJava(testComplexXmlFile, srcPath, "com.test4", null, false);

        File generatedFile = new File(srcPath + File.separator + "com" + File.separator + "test4", "Application.java");
        assertTrue(generatedFile.exists());
    }

    @Test
    public void testXmlToJava_FromFileWithPublicFields() throws IOException {
        String srcPath = tempDir.resolve("src-public-fields").toFile().getAbsolutePath();
        new File(srcPath).mkdirs();

        PropertiesUtil.xmlToJava(testComplexXmlFile, srcPath, "com.pubfields", "PubConfig", true);

        File generatedFile = new File(srcPath + File.separator + "com" + File.separator + "pubfields", "PubConfig.java");
        assertTrue(generatedFile.exists());
    }

    // ==================== xmlToJava(InputStream, ...) ====================

    @Test
    public void testXmlToJava_FromInputStream() throws IOException {
        String xml = "<?xml version=\"1.0\"?><myapp><setting>value</setting></myapp>";

        String srcPath = tempDir.resolve("src5").toFile().getAbsolutePath();
        new File(srcPath).mkdirs();

        try (InputStream is = new ByteArrayInputStream(xml.getBytes())) {
            PropertiesUtil.xmlToJava(is, srcPath, "com.test5", "MyApp", false);
        }

        File generatedFile = new File(srcPath + File.separator + "com" + File.separator + "test5", "MyApp.java");
        assertTrue(generatedFile.exists());
    }

    @Test
    public void testXmlToJava_FromInputStreamComplex() throws IOException {
        try (InputStream is = new FileInputStream(testComplexXmlFile)) {
            String srcPath = tempDir.resolve("src6").toFile().getAbsolutePath();
            new File(srcPath).mkdirs();

            PropertiesUtil.xmlToJava(is, srcPath, "com.test6", "AppSettings", false);

            File generatedFile = new File(srcPath + File.separator + "com" + File.separator + "test6", "AppSettings.java");
            assertTrue(generatedFile.exists());
        }
    }

    @Test
    public void testXmlToJava_FromInputStreamWithPublicFields() throws IOException {
        String xml = "<?xml version=\"1.0\"?><myapp><setting>value</setting></myapp>";

        String srcPath = tempDir.resolve("src-pub-is").toFile().getAbsolutePath();
        new File(srcPath).mkdirs();

        try (InputStream is = new ByteArrayInputStream(xml.getBytes())) {
            PropertiesUtil.xmlToJava(is, srcPath, "com.pubis", "PubIs", true);
        }

        File generatedFile = new File(srcPath + File.separator + "com" + File.separator + "pubis", "PubIs.java");
        assertTrue(generatedFile.exists());
    }

    // ==================== xmlToJava(Reader, ...) ====================

    @Test
    public void testXmlToJava_FromReader() throws IOException {
        String xml = "<?xml version=\"1.0\"?><system><param>test</param></system>";

        String srcPath = tempDir.resolve("src7").toFile().getAbsolutePath();
        new File(srcPath).mkdirs();

        try (Reader reader = new StringReader(xml)) {
            PropertiesUtil.xmlToJava(reader, srcPath, "com.test7", "SystemConfig", false);
        }

        File generatedFile = new File(srcPath + File.separator + "com" + File.separator + "test7", "SystemConfig.java");
        assertTrue(generatedFile.exists());

        String content = new String(Files.readAllBytes(generatedFile.toPath()));
        assertTrue(content.contains("package com.test7;"));
    }

    @Test
    public void testXmlToJava_FromReaderWithNestedElements() throws IOException {
        String xml = "<?xml version=\"1.0\"?><root><nested><value>test</value></nested></root>";

        String srcPath = tempDir.resolve("src8").toFile().getAbsolutePath();
        new File(srcPath).mkdirs();

        try (Reader reader = new StringReader(xml)) {
            PropertiesUtil.xmlToJava(reader, srcPath, "com.test8", "RootConfig", false);
        }

        File generatedFile = new File(srcPath + File.separator + "com" + File.separator + "test8", "RootConfig.java");
        assertTrue(generatedFile.exists());
    }

    @Test
    public void testXmlToJava_FromReaderWithLeadingCommentAndNullClassName() throws IOException {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><!-- schema comment --><app><title>MyApp</title></app>";

        String srcPath = tempDir.resolve("src10").toFile().getAbsolutePath();
        new File(srcPath).mkdirs();

        try (Reader reader = new StringReader(xml)) {
            PropertiesUtil.xmlToJava(reader, srcPath, "com.test10", null, false);
        }

        File generatedFile = new File(srcPath + File.separator + "com" + File.separator + "test10", "App.java");
        assertTrue(generatedFile.exists());
    }

    @Test
    public void testXmlToJava_FromReaderWithPublicFields() throws IOException {
        String xml = "<?xml version=\"1.0\"?><myapp><setting>value</setting></myapp>";

        String srcPath = tempDir.resolve("src-pub-reader").toFile().getAbsolutePath();
        new File(srcPath).mkdirs();

        try (Reader reader = new StringReader(xml)) {
            PropertiesUtil.xmlToJava(reader, srcPath, "com.pubreader", "PubReader", true);
        }

        File generatedFile = new File(srcPath + File.separator + "com" + File.separator + "pubreader", "PubReader.java");
        assertTrue(generatedFile.exists());
    }

    @Test
    public void testXmlToJava_FromReaderWithTypedProperties() throws IOException {
        String xml = "<?xml version=\"1.0\"?><config><port type=\"int\">8080</port><debug type=\"boolean\">true</debug><name>MyApp</name></config>";

        String srcPath = tempDir.resolve("src-typed").toFile().getAbsolutePath();
        new File(srcPath).mkdirs();

        try (Reader reader = new StringReader(xml)) {
            PropertiesUtil.xmlToJava(reader, srcPath, "com.typed", "TypedConfig", false);
        }

        File generatedFile = new File(srcPath + File.separator + "com" + File.separator + "typed", "TypedConfig.java");
        assertTrue(generatedFile.exists());
        String content = Files.readString(generatedFile.toPath());
        assertTrue(content.contains("int"));
        assertTrue(content.contains("boolean"));
    }

    @Test
    public void testXmlToJava_FromReaderWithDuplicatedPropertyNames() throws IOException {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" + "<config>\n" + "  <item>first</item>\n" + "  <item>second</item>\n" + "</config>";

        String srcPath = tempDir.toString();
        String packageName = "com.test.generated";
        String className = "DuplicatedConfig";

        Assertions.assertThrows(RuntimeException.class, () -> {
            PropertiesUtil.xmlToJava(xml, srcPath, packageName, className, false);
        });
    }

    @Test
    public void testXmlToJava_GeneratesGetterSetterAndRemove() throws IOException {
        String xml = "<?xml version=\"1.0\"?><config><serverName>myserver</serverName></config>";

        String srcPath = tempDir.resolve("src-accessor").toFile().getAbsolutePath();
        new File(srcPath).mkdirs();

        PropertiesUtil.xmlToJava(xml, srcPath, "com.accessor", "AccessorConfig", false);

        File generatedFile = new File(srcPath + File.separator + "com" + File.separator + "accessor", "AccessorConfig.java");
        assertTrue(generatedFile.exists());
        String content = Files.readString(generatedFile.toPath());
        assertTrue(content.contains("getServerName"));
        assertTrue(content.contains("setServerName"));
        assertTrue(content.contains("removeServerName"));
    }

    @Test
    public void testXmlToJava_GeneratesDeprecatedOverrides() throws IOException {
        String xml = "<?xml version=\"1.0\"?><config><name>test</name></config>";

        String srcPath = tempDir.resolve("src-deprecated").toFile().getAbsolutePath();
        new File(srcPath).mkdirs();

        PropertiesUtil.xmlToJava(xml, srcPath, "com.deprecated", "DepConfig", false);

        File generatedFile = new File(srcPath + File.separator + "com" + File.separator + "deprecated", "DepConfig.java");
        String content = Files.readString(generatedFile.toPath());
        assertTrue(content.contains("@java.lang.Deprecated"));
        assertTrue(content.contains("@java.lang.Override"));
    }

    // --- Regression tests for review fixes ---

    @Test
    public void testLoadFromXml_emptyTypedElementDoesNotNpe() throws IOException {
        // Bug fix: previously NPE when an XML text element with a numeric type attribute
        // had empty content (Type.valueOf("") returns null), then propValue.getClass() / toString().
        File xmlFile = tempDir.resolve("empty-typed.xml").toFile();
        try (FileWriter w = new FileWriter(xmlFile)) {
            w.write("<?xml version=\"1.0\"?>\n<config><port type=\"Integer\"></port><name>foo</name></config>");
        }

        Properties<String, Object> props = PropertiesUtil.loadFromXml(xmlFile);
        assertNotNull(props);
        // Empty typed element parses to null without throwing
        assertNull(props.get("port"));
        assertEquals("foo", props.get("name"));
    }

    @Test
    public void testStoreToXml_outputStreamIsFlushed() throws IOException {
        // Bug fix: storeToXml(OutputStream) used to wrap stream in OutputStreamWriter and
        // never flush it — buffered chars were lost when caller closed the underlying stream.
        Properties<String, Object> props = new Properties<>();
        props.put("name", "Alice");
        props.put("port", 8080);

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        PropertiesUtil.storeToXml(props, "config", true, baos);

        String xml = baos.toString(StandardCharsets.UTF_8);
        assertTrue(xml.contains("<config"), "expected root tag, got: " + xml);
        assertTrue(xml.contains(">Alice</name>"), "expected name element, got: " + xml);
        assertTrue(xml.contains("</config>"), "expected closing root, got: " + xml);
    }

    @Test
    public void testXmlToJava_writesUtf8() throws IOException {
        // Bug fix: xmlToJava previously used platform-default charset for the .java file.
        // Generated source must be UTF-8 to ensure non-ASCII identifiers/comments survive.
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><config><name>café</name></config>";

        String srcPath = tempDir.resolve("src-utf8").toFile().getAbsolutePath();
        new File(srcPath).mkdirs();

        PropertiesUtil.xmlToJava(xml, srcPath, "com.utf8", "Utf8Config", false);

        File generatedFile = new File(srcPath + File.separator + "com" + File.separator + "utf8", "Utf8Config.java");
        // Read back as raw bytes and decode as UTF-8 — the file should be valid UTF-8.
        byte[] bytes = Files.readAllBytes(generatedFile.toPath());
        String content = new String(bytes, StandardCharsets.UTF_8);
        assertTrue(content.contains("public class Utf8Config"));
    }

    @Test
    public void testFindFileInDir_leadingSeparator_noStringIndexOutOfBounds() {
        // Regression: a config name starting with a path separator must not throw
        // StringIndexOutOfBoundsException on the empty folder prefix (#45/#46).
        org.junit.jupiter.api.Assertions
                .assertDoesNotThrow(() -> PropertiesUtil.findFileInDir("/nonexistent_abacus_test.properties", new java.io.File("."), false));
    }

    // --- regression tests for 2026-06-11 deep-review fixes ---

    @Test
    public void testStoreToXmlWithTypeInfoForParameterizedTypeIsWellFormed() {
        // regression: the type attribute contained raw '<'/'>' from parameterized declaring names
        // (type="List<Object>"), producing XML that no parser could read back
        final Properties<String, Object> props = new Properties<>();
        props.put("port", 8080);
        props.put("serverList", new java.util.ArrayList<>(java.util.List.of("s1", "s2")));

        final java.io.StringWriter w = new java.io.StringWriter();
        PropertiesUtil.storeToXml(props, "config", true, w);

        final String xml = w.toString();
        org.junit.jupiter.api.Assertions.assertTrue(xml.contains("&lt;") && !xml.matches(".*type=\"[^\"]*<.*"), xml);

        final Properties<String, Object> reloaded = PropertiesUtil.loadFromXml(new java.io.StringReader(xml)); // must parse
        org.junit.jupiter.api.Assertions.assertEquals(8080, reloaded.get("port"));
        org.junit.jupiter.api.Assertions.assertEquals(java.util.List.of("s1", "s2"), reloaded.get("serverList"));
    }

    @Test
    public void testLoadFromXmlRejectsUntrustedTypeAttribute() {
        final String propertyName = "abacus.xml.allowTypeAttrClassForName";
        final String previousValue = System.getProperty(propertyName);

        try {
            System.setProperty(propertyName, "false");
            final String xml = "<config><value type=\"java.lang.ProcessBuilder\">ignored</value></config>";

            assertThrows(ParsingException.class, () -> PropertiesUtil.loadFromXml(new StringReader(xml)));
        } finally {
            if (previousValue == null) {
                System.clearProperty(propertyName);
            } else {
                System.setProperty(propertyName, previousValue);
            }
        }
    }

    // --- regression tests for 2026-06-12 deep-review fixes ---

    @Test
    public void testXmlToJava_compactNestedSingleChild_generatesNestedClass() throws IOException {
        // Bug fix: an element whose ONLY child is a single element (no whitespace text nodes — exactly
        // the shape storeToXml emits and the xmlToJava javadoc example uses) was classified as a String
        // property because the old heuristic was getChildNodes().getLength() > 1, while loadFromXml
        // (XmlUtil.isTextElement) loads it as a nested Properties. The generated accessor type was wrong.
        String xml = "<?xml version=\"1.0\"?><config><database><url>jdbc:mysql://localhost</url></database></config>";

        String srcPath = tempDir.resolve("src-compact-nested").toFile().getAbsolutePath();
        new File(srcPath).mkdirs();

        PropertiesUtil.xmlToJava(xml, srcPath, "com.compact", "CompactConfig", false);

        File generatedFile = new File(srcPath + File.separator + "com" + File.separator + "compact", "CompactConfig.java");
        assertTrue(generatedFile.exists());
        String content = Files.readString(generatedFile.toPath());
        assertTrue(content.contains("public Database getDatabase()"), content);
        assertTrue(content.contains("public static class Database extends com.landawn.abacus.util.Properties<java.lang.String, java.lang.Object>"), content);
        assertFalse(content.contains("public java.lang.String getDatabase()"), content);
        // The leaf inside the nested class is still a plain String property
        assertTrue(content.contains("public java.lang.String getUrl()"), content);
    }

    @Test
    public void testXmlToJava_textElementWithCdata_staysStringProperty() throws IOException {
        // Bug fix: a text-only element with two non-element children (text node + CDATA node — the DOM
        // parser does not coalesce them) was misclassified as a complex/nested type by the old
        // getChildNodes().getLength() > 1 heuristic, generating a bogus empty nested class and a getter
        // whose type disagrees with the String value loadFromXml produces for the same document.
        String xml = "<?xml version=\"1.0\"?><config><name>foo<![CDATA[bar]]></name></config>";

        String srcPath = tempDir.resolve("src-text-cdata").toFile().getAbsolutePath();
        new File(srcPath).mkdirs();

        PropertiesUtil.xmlToJava(xml, srcPath, "com.textcdata", "TextCdataConfig", false);

        File generatedFile = new File(srcPath + File.separator + "com" + File.separator + "textcdata", "TextCdataConfig.java");
        assertTrue(generatedFile.exists());
        String content = Files.readString(generatedFile.toPath());
        assertTrue(content.contains("public java.lang.String getName()"), content);
        assertFalse(content.contains("class Name"), content);
    }

    @Test
    public void testXmlToJava_compactDeepDuplicates_rejected() {
        // A single-child chain can contain duplicated names deeper in the document.
        String xml = "<?xml version=\"1.0\"?><root><wrapper><a><item>1</item><item>2</item></a></wrapper></root>";

        String srcPath = tempDir.resolve("src-deep-dup").toFile().getAbsolutePath();
        new File(srcPath).mkdirs();

        assertThrows(RuntimeException.class, () -> PropertiesUtil.xmlToJava(xml, srcPath, "com.deepdup", "DeepDupConfig", false));
    }

    @Test
    public void testLoadAutoRefreshReturnsRegisteredInstanceWhenFileIsTemporarilyMissing() throws IOException {
        final Properties<String, String> first = PropertiesUtil.load(testPropertiesFile, true);
        assertTrue(testPropertiesFile.delete());

        final Properties<String, String> second = PropertiesUtil.load(testPropertiesFile, true);
        Assertions.assertSame(first, second);
    }

    @Test
    public void testStoreConvertsNonStringKeysAndValues() throws IOException {
        final Properties<Integer, Object> props = new Properties<>();
        props.put(7, 42L);

        final StringWriter writer = new StringWriter();
        PropertiesUtil.store(props, null, writer);

        final java.util.Properties reloaded = new java.util.Properties();
        reloaded.load(new StringReader(writer.toString()));
        assertEquals("42", reloaded.getProperty("7"));
    }

    @Test
    public void testStoreToXmlRejectsInvalidNamesBeforeWriting() {
        final Properties<String, Object> props = new Properties<>();
        props.put("not an xml name", "value");
        final StringWriter writer = new StringWriter();

        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.storeToXml(props, "config", true, writer));
        assertEquals("", writer.toString());
        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.storeToXml(new Properties<>(), "bad:unboundPrefix", true, writer));
    }

    @Test
    public void testStoreToXmlRejectsNestedPropertiesCycleBeforeWriting() {
        final Properties<String, Object> props = new Properties<>();
        props.put("self", props);
        final StringWriter writer = new StringWriter();

        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.storeToXml(props, "config", true, writer));
        assertEquals("", writer.toString());
    }

    @Test
    public void testXmlToJavaNormalizesRootAndNestedClassNamesAndCompiles() throws Exception {
        final String xml = "<app-config><database-settings><retry-count type=\"int\">3</retry-count></database-settings></app-config>";
        final Path sourceRoot = Files.createDirectories(tempDir.resolve("normalized-source"));

        PropertiesUtil.xmlToJava(xml, sourceRoot.toString(), "com.normalized", null, false);

        final Path generated = sourceRoot.resolve("com/normalized/AppConfig.java");
        final String content = Files.readString(generated);
        assertTrue(content.contains("class AppConfig"), content);
        assertTrue(content.contains("class DatabaseSettings"), content);
        assertTrue(content.contains("getRetryCount"), content);

        assertGeneratedSourceCompiles(generated);
    }

    @Test
    public void testXmlToJavaSupportsNestedClassesThatShadowJavaLangTypes() throws Exception {
        final String xml = "<config><string><value>x</value></string><object><value>y</value></object>"
                + "<override><value>z</value></override><deprecated><value>q</value></deprecated></config>";
        final Path sourceRoot = Files.createDirectories(tempDir.resolve("shadowed-types-source"));
        PropertiesUtil.xmlToJava(xml, sourceRoot.toString(), "com.shadowedtypes", "Config", false);

        assertGeneratedSourceCompiles(sourceRoot.resolve("com/shadowedtypes/Config.java"));

        try (java.net.URLClassLoader loader = new java.net.URLClassLoader(new java.net.URL[] { sourceRoot.toUri().toURL() }, getClass().getClassLoader())) {
            final Class<? extends Properties<String, Object>> configClass = (Class<? extends Properties<String, Object>>) loader
                    .loadClass("com.shadowedtypes.Config");
            final Properties<String, Object> config = PropertiesUtil.loadFromXml(new StringReader(xml), configClass);
            final Object nested = configClass.getMethod("getString").invoke(config);
            assertEquals("x", nested.getClass().getMethod("getValue").invoke(nested));
        }
    }

    // A fresh javac, so earlier in-process compilations in the suite cannot fail this source.
    private static void assertGeneratedSourceCompiles(final Path source) throws Exception {
        final String javac = java.nio.file.Path.of(System.getProperty("java.home"), "bin", "javac").toString();
        final String library = java.nio.file.Path.of(Properties.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        final String classpath = library + File.pathSeparator + System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        final Path log = Files.createTempFile("xml-to-java-javac-", ".log");
        Process process = null;
        try {
            process = new ProcessBuilder(javac, "-encoding", "UTF-8", "-proc:none", "-classpath", classpath, source.toString()).redirectErrorStream(true)
                    .redirectOutput(log.toFile())
                    .start();
            assertTrue(process.waitFor(60, java.util.concurrent.TimeUnit.SECONDS), "javac did not terminate");
            assertEquals(0, process.exitValue(), Files.readString(log));
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
                process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS);
            }
            Files.deleteIfExists(log);
        }
    }

    @Test
    public void testXmlToJavaSupportsDefaultPackage() throws IOException {
        final Path sourceRoot = Files.createDirectories(tempDir.resolve("default-package-source"));
        PropertiesUtil.xmlToJava("<config><name>test</name></config>", sourceRoot.toString(), "", "Config", false);

        final String content = Files.readString(sourceRoot.resolve("Config.java"));
        assertFalse(content.contains("package ;"), content);
        assertTrue(content.contains("public class Config"), content);
    }

    @Test
    public void generatedClassNamesCannotHideRequiredPackages() throws IOException {
        final String xml = "<root><key>value</key></root>";
        for (final String name : List.of("java", "com")) {
            final Path existing = tempDir.resolve(name + ".java");
            Files.writeString(existing, "earlier source");
            assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.xmlToJava(xml, tempDir.toString(), "", name, false));
            assertEquals("earlier source", Files.readString(existing));
        }
    }

    @Test
    public void generatedIdentifiersMustMatchTheirJavaSpelling() {
        final String xml = "<root><key>value</key></root>";
        final String hidden = "A\u200BB";
        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.xmlToJava(xml, tempDir.toString(), null, hidden, false));
        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.xmlToJava(xml, tempDir.toString(), "sample." + hidden, "Config", false));
        assertFalse(Files.exists(tempDir.resolve(hidden + ".java")));
        assertFalse(Files.exists(tempDir.resolve("sample")));
    }

    @Test
    public void generatedTypesCanReuseANestedNameInSeparateBranches() throws IOException {
        final String xml = "<root><left><detail><v/></detail></left><right><detail><v/></detail></right></root>";
        PropertiesUtil.xmlToJava(xml, tempDir.toString(), null, "Branches", true);
        final String source = Files.readString(tempDir.resolve("Branches.java"));
        assertEquals(2, source.lines().filter(line -> line.contains("public static class Detail ")).count());
        assertTrue(source.indexOf("public static class Left ") < source.indexOf("public static class Right "));
    }

    @Test
    public void testXmlToJavaValidationDoesNotOverwriteExistingSource() throws IOException {
        final Path packageDir = Files.createDirectories(tempDir.resolve("preserved-source/com/preserved"));
        final Path existing = packageDir.resolve("Config.java");
        Files.writeString(existing, "original source");

        final String recursiveClassName = "<config><config><value>x</value></config></config>";
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesUtil.xmlToJava(recursiveClassName, tempDir.resolve("preserved-source").toString(), "com.preserved", "Config", false));
        assertEquals("original source", Files.readString(existing));

        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.xmlToJava("<config/>", tempDir.toString(), "com..invalid", "Config", false));
        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.xmlToJava("<config/>", tempDir.toString(), "com.valid", "../Config", false));
    }

    @Test
    public void typedXmlWhitespaceCharactersUseTheirDecimalCodesWithoutChangingStringsOrDigits() {
        final Properties<String, Object> values = new Properties<>();
        for (int cp = Character.MIN_VALUE; cp <= Character.MAX_VALUE; cp++) {
            if (Character.isWhitespace(cp) && BufferedXmlWriter.isXml10Character(cp)) {
                values.put("c" + cp, (char) cp);
            }
        }
        for (char ch = '0'; ch <= '9'; ch++) {
            values.put("digit" + ch, ch);
        }
        values.put("letter", 'a');
        values.put("space", '\u00A0');
        values.put("text", "  spaced  ");

        final StringWriter xml = new StringWriter();
        PropertiesUtil.storeToXml(values, "root", true, xml);
        final String text = xml.toString();
        assertTrue(text.contains("<c9 type=\"char\">09</c9>"));
        assertTrue(text.contains("<c13 type=\"char\">13</c13>"));
        assertTrue(text.contains("<c32 type=\"char\">32</c32>"));
        assertTrue(text.contains("<digit9 type=\"char\">9</digit9>"));
        assertTrue(text.contains("<text type=\"String\">  spaced  </text>"));
        final Properties<String, Object> read = PropertiesUtil.loadFromXml(new StringReader(text));
        final StringWriter untyped = new StringWriter();
        PropertiesUtil.storeToXml(values, "root", false, untyped);
        assertTrue(untyped.toString().contains("<c13>&#xd;</c13>"));
        assertEquals("spaced", read.get("text"));
        values.put("text", "spaced");
        assertEquals(values, read);
    }

    @Test
    public void rawWriterStillHandlesXml11CharacterReferencesAndPreservesCarriageReturns() throws IOException {
        try (BufferedXmlWriter output = new BufferedXmlWriter()) {
            output.write("<?xml version=\"1.1\"?><root><text>");
            output.writeCharacter("a\u0001\rb");
            output.write("</text></root>");
            final String text = output.toString();
            assertTrue(text.contains("a&#x1;&#xd;b"));
            assertEquals("a\u0001\rb", PropertiesUtil.loadFromXml(new StringReader(text)).get("text"));
        }
    }

    @Test
    public void xmlRechecksMutableTextAfterLaterPropertyKeysAreFormatted() {
        final StringBuilder value = new StringBuilder("ok");
        final Object key = new Object() {
            @Override
            public String toString() {
                value.setCharAt(0, '\u0001');
                return "second";
            }
        };
        final Properties<Object, Object> properties = new Properties<>().set("first", value).set(key, "second");
        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.storeToXml(properties, "root", false, new StringWriter()));
    }

    @Test
    public void storeToXmlRejectsInvalidXml10ValuesBeforeOpeningTheFile() throws Exception {
        final File target = tempDir.resolve("keep.xml").toFile();
        Files.writeString(target.toPath(), "previous");
        final Properties<String, Object> nested = new Properties<>();
        final Properties<String, Object> values = new Properties<String, Object>().set("ok", "first").set("nested", nested);

        for (final Object invalid : List.of("a\u0000b", "\u0001", "\uFFFE", "\uFFFF", "x\uD800", "\uDC00", '\u0002', '\uDFFF', new StringBuilder("x\uD800y"),
                new StringBuffer("\u000B"))) {
            nested.put("text", invalid);
            for (final boolean typed : List.of(false, true)) {
                final StringWriter chars = new StringWriter();
                final IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                        () -> PropertiesUtil.storeToXml(values, "root", typed, chars));
                assertTrue(failure.getMessage().contains("text"));
                assertEquals("", chars.toString());

                final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.storeToXml(values, "root", typed, bytes));
                assertEquals(0, bytes.size());
                assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.storeToXml(values, "root", typed, target));
                assertEquals("previous", Files.readString(target.toPath()));
            }
        }

        nested.put("text", MutableChar.of('\u0001'));
        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.storeToXml(values, "root", false, target));
        assertEquals("previous", Files.readString(target.toPath()));
    }

    @Test
    public void storeToXmlKeepsXml10WhitespaceSupplementaryPairsAndEmbeddedJsonEscapes() throws IOException {
        final String text = "a\t\n\r\uD83D\uDE00\uD800\uDC00\uDBFF\uDFFF<&>b";
        final Properties<String, Object> values = new Properties<>();
        final String plain = "word \u03BB";
        values.put("plain", plain);
        values.put("same", plain);
        values.put("text", text);
        values.put("again", text);
        values.put("after", "another");
        values.put("quotes", "'\"\u007F");
        values.put("builder", new StringBuilder(text));
        values.put("buffer", new StringBuffer(text));
        values.put("mark", '\u03BB');
        values.put("chars", new char[] { 'x', '\u0001', '\uD800' });

        for (final java.nio.charset.Charset charset : List.of(StandardCharsets.UTF_8, StandardCharsets.US_ASCII)) {
            final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (var writer = new java.io.OutputStreamWriter(bytes, charset)) {
                PropertiesUtil.storeToXml(values, "root", true, writer);
            }
            final String xml = bytes.toString(charset);
            assertTrue(xml.startsWith("<?xml version=\"1.0\""), xml);
            assertTrue(xml.contains("a&#x9;&#xa;&#xd;"), xml);
            final Properties<String, Object> read = PropertiesUtil.loadFromXml(new ByteArrayInputStream(bytes.toByteArray()));
            assertEquals(plain, read.get("plain"));
            assertEquals(plain, read.get("same"));
            assertEquals(text, read.get("text"));
            assertEquals(text, read.get("again"));
            assertEquals("another", read.get("after"));
            assertEquals(values.get("quotes"), read.get("quotes"));
            assertTrue(xml.contains("&apos;&quot;&#x7f;"));
            assertEquals(text, Assertions.assertInstanceOf(StringBuilder.class, read.get("builder")).toString());
            assertEquals(text, Assertions.assertInstanceOf(StringBuffer.class, read.get("buffer")).toString());
            assertEquals('\u03BB', read.get("mark"));
            Assertions.assertArrayEquals((char[]) values.get("chars"), (char[]) read.get("chars"));
        }
    }

    @Test
    public void storeToXmlSupportsInstantsBeyondTheUtcCalendarRange() {
        final Properties<String, Object> values = new Properties<>();
        values.put("earliest", Instant.MIN);
        values.put("latest", Instant.MAX);
        values.put("whole", Instant.ofEpochSecond(Instant.MAX.getEpochSecond()));

        final StringWriter typed = new StringWriter();
        PropertiesUtil.storeToXml(values, "config", true, typed);
        assertEquals(values, PropertiesUtil.loadFromXml(new StringReader(typed.toString())));

        final StringWriter untyped = new StringWriter();
        PropertiesUtil.storeToXml(values, "config", false, untyped);
        final Properties<String, Object> text = PropertiesUtil.loadFromXml(new StringReader(untyped.toString()));
        assertEquals(Instant.MIN.toString(), text.get("earliest"));
        assertEquals(values.get("whole").toString(), text.get("latest"));
        assertEquals(text.get("whole"), text.get("latest"));
    }

    @Test
    public void storeToXmlWithTypesKeepsSubsecondPrecisionAndZoneRegions() {
        final Instant earlier = Instant.parse("1969-12-31T23:59:59.999999999Z");
        final ZonedDateTime later = ZonedDateTime.parse("2024-11-03T01:30:00.000123-05:00[America/New_York]");
        final Properties<String, Object> values = new Properties<>();
        values.put("whole", Timestamp.from(Instant.EPOCH));
        values.put("date", new java.util.Date(-1));
        values.put("sqlDate", new java.sql.Date(123));
        values.put("time", new java.sql.Time(-1));
        values.put("ts", Timestamp.from(earlier));
        values.put("small", Timestamp.from(Instant.ofEpochSecond(1, 123)));
        values.put("instant", earlier);
        values.put("offset", later.toOffsetDateTime());
        values.put("first", later.withEarlierOffsetAtOverlap().withNano(0));
        values.put("second", later);
        final java.util.GregorianCalendar calendar = java.util.GregorianCalendar.from(later.withNano(456_000_000));
        values.put("calendar", calendar);

        final StringWriter xml = new StringWriter();
        PropertiesUtil.storeToXml(values, "config", true, xml);
        final String text = xml.toString();
        assertTrue(text.contains("<whole type=\"Timestamp\">1970-01-01T00:00:00Z</whole>"), text);
        final Properties<String, Object> loaded = PropertiesUtil.loadFromXml(new StringReader(text));
        for (final String key : values.keySet()) {
            final Object read = loaded.get(key);
            assertEquals(values.get(key).getClass(), read.getClass(), key);
            if ("calendar".equals(key)) {
                assertEquals(calendar.getTimeInMillis(), ((java.util.Calendar) read).getTimeInMillis());
            } else {
                assertEquals(values.get(key), read, key);
            }
        }

        // The untyped format continues to expose the original whole-second text.
        final StringWriter plain = new StringWriter();
        PropertiesUtil.storeToXml(values, "config", false, plain);
        assertTrue(plain.toString().contains("<ts>1969-12-31T23:59:59Z</ts>"));
        assertTrue(plain.toString().contains("<second>2024-11-03T01:30:00-05:00</second>"));
    }

    //
    // ============================ review fixes 2026-09-06 ============================
    //

    public static class SettingsBase extends Properties<String, Object> {
        boolean inheritedCalled;

        public void removeInherited() {
            inheritedCalled = true;
            super.remove("inherited");
        }
    }

    public static class Settings extends SettingsBase {
        int localCalls;

        public void removeLocal() {
            localCalls++;
            super.remove("local");
        }

        public void removeApiKey() {
            super.remove("apiKey");
        }

        public void removeSseta() {
            super.remove("sseta");
        }

        public static void removeOld() {
            throw new AssertionError("A static method is unrelated to the instance");
        }
    }

    public static class PresetSettings extends Properties<String, Object> {
        final Settings settings = new Settings();
        final ArrayList<Integer> ids = new ArrayList<>(List.of(3));
        final java.util.LinkedHashMap<String, Integer> codes = new java.util.LinkedHashMap<>(Map.of("old", 1));

        public PresetSettings() {
            settings.set("inherited", 1).set("local", 2).set("apikey", 3).set("old", 4).set("ApiKey", 5).set("\u00DFeta", 6).set("Local", 7);
            put("settings", settings);
            put("ids", ids);
            put("codes", codes);
        }
    }

    @Test
    public void nestedDefaultsUseOnlyExactInstanceRemoversAndKeepTheNewValue() {
        // A case-insensitive lookup for stale "apikey" used to call removeApiKey(),
        // deleting the newly loaded value and leaving the stale key in its place.
        // Titlecasing maps stale "ApiKey" and "\u00DFeta" to the same accessor names as "apiKey" and "sseta".
        final String xml = "<r><settings><apiKey>new</apiKey><sseta>keep</sseta></settings></r>";
        final PresetSettings read = PropertiesUtil.loadFromXml(new StringReader(xml), PresetSettings.class);
        assertSame(read.settings, read.get("settings"));
        assertEquals(Map.of("apiKey", "new", "sseta", "keep"), read.settings);
        assertEquals(1, read.settings.localCalls);
        assertTrue(read.settings.inheritedCalled);
    }

    @Test
    public void loadingConcreteContainersReusesPresetCollectionsWithTheSameImplementation() {
        final String xml = "<r><ids type=\"ArrayList&lt;Integer&gt;\">[4,5]</ids>"
                + "<codes type=\"LinkedHashMap&lt;String,Integer&gt;\">{\"current\":2}</codes></r>";
        final PresetSettings read = PropertiesUtil.loadFromXml(new StringReader(xml), PresetSettings.class);
        assertSame(read.ids, read.get("ids"));
        assertEquals(List.of(4, 5), read.ids);
        assertSame(read.codes, read.get("codes"));
        assertEquals(Map.of("current", 2), read.codes);
    }

    /** Pre-populates the nested name with a Properties, which is the only way into the reuse path. */
    public static class PreNestedProperties extends Properties<String, Object> {
        public final Properties<String, Object> preset = new Properties<>();

        public PreNestedProperties() {
            preset.put("stale", "1");
            put("a", preset);
        }
    }

    /** Pre-populates the same name with a String, which the reuse path used to choke on. */
    public static class PreStringProperties extends Properties<String, Object> {
        public PreStringProperties() {
            put("a", "x");
        }
    }

    /**
     * Target class for the auto-refresh race. Its constructor runs strictly between "content fully read" and
     * "lastModified() sampled" - loadFromXml(InputStream, Class) parses the whole stream before it
     * instantiates the target class - so it can stand in for a writer that lands inside that window without
     * a real race.
     */
    public static class RaceProperties extends Properties<String, Object> {
        static volatile File watched;
        static volatile long bumpTo;
        static final java.util.concurrent.atomic.AtomicInteger constructions = new java.util.concurrent.atomic.AtomicInteger();

        public RaceProperties() {
            if (constructions.incrementAndGet() == 1 && watched != null) {
                watched.setLastModified(bumpTo);
            }
        }
    }

    @Test
    public void reviewFixes20260906_emptyNestedPropertiesRoundTripsWhenMarked() {
        final Properties<String, Object> source = new Properties<>();
        source.put("nested", new Properties<>());

        // An EMPTY nested Properties has no element children, so XmlUtil.isTextElement() calls it a text node
        // and the loader handed back the String "". storeToXml writes type="Properties" for exactly this case
        // and the xmlToJava generator has always honoured that marker; now the loader does too.
        final StringWriter typed = new StringWriter();
        PropertiesUtil.storeToXml(source, "config", true, typed);
        assertEquals("<?xml version=\"1.0\" encoding=\"UTF-8\"?><config><nested type=\"Properties\"></nested></config>", typed.toString());

        final Object loaded = PropertiesUtil.loadFromXml(new StringReader(typed.toString())).get("nested");
        assertTrue(loaded instanceof Properties, "expected a Properties, was " + loaded.getClass().getName());
        assertTrue(((Properties<?, ?>) loaded).isEmpty());

        // The shape xmlToJava generates - a Properties-typed accessor - no longer sees a String.
        final TypedProperties viaSetter = PropertiesUtil.loadFromXml(
                new StringReader("<?xml version=\"1.0\" encoding=\"UTF-8\"?><config><nested type=\"Properties\"></nested></config>"), TypedProperties.class);
        assertNotNull(viaSetter.getNested());
        assertTrue(viaSetter.getNested().isEmpty());

        // Control: a NON-empty nested Properties was never affected and still round-trips.
        final Properties<String, Object> filled = new Properties<>();
        filled.put("k", "v");
        source.put("nested", filled);
        final StringWriter nonEmpty = new StringWriter();
        PropertiesUtil.storeToXml(source, "config", true, nonEmpty);
        assertEquals("v", ((Properties<?, ?>) PropertiesUtil.loadFromXml(new StringReader(nonEmpty.toString())).get("nested")).get("k"));

        // Control: without the marker the empty element is genuinely ambiguous, and is still read as "".
        // That is the documented limitation of writeTypeInfo=false, not a second bug.
        assertEquals("",
                PropertiesUtil.loadFromXml(new StringReader("<?xml version=\"1.0\" encoding=\"UTF-8\"?><config><nested></nested></config>")).get("nested"));

        // Control: an empty element carrying some OTHER type attribute still goes through that type.
        assertNull(PropertiesUtil.loadFromXml(new StringReader("<r><k type=\"Integer\"></k></r>")).get("k"));
    }

    @Test
    public void reviewFixes20260906_prePopulatedNestedValueIsReusedOrReplaced() {
        // Reuse a nested object created by the constructor and remove keys absent from the XML.
        final PreNestedProperties reused = PropertiesUtil.loadFromXml(new StringReader("<r><a><b>1</b></a></r>"), PreNestedProperties.class);
        Assertions.assertSame(reused.preset, reused.get("a"));
        assertEquals("1", reused.preset.get("b"));
        assertFalse(reused.preset.containsKey("stale"), "keys the new document does not have must be removed");

        // With anything else under that name there is nothing to reuse. The cast to T (bound Properties) is
        // erased to a checkcast, so this used to fail with ClassCastException instead of replacing the value.
        final PreStringProperties replaced = PropertiesUtil.loadFromXml(new StringReader("<r><a><b>1</b></a></r>"), PreStringProperties.class);
        assertTrue(replaced.get("a") instanceof Properties, "expected the String to be replaced, was " + replaced.get("a"));
        assertEquals("1", ((Properties<?, ?>) replaced.get("a")).get("b"));

        // Control: a target class with an empty constructor is unaffected.
        final CustomProperties plain = PropertiesUtil.loadFromXml(new StringReader("<r><a><b>1</b></a></r>"), CustomProperties.class);
        assertEquals("1", ((Properties<?, ?>) plain.get("a")).get("b"));
    }

    @Test
    public void reviewFixes20260906_autoRefreshSeesAWriteThatLandsDuringTheInitialLoad() throws Exception {
        // The initial load sampled lastModified() AFTER reading the content, so a write that landed while the
        // load was in flight was recorded as already loaded and every later poll short-circuited on
        // "lastModified <= lastLoadTime". refreshIfNeeded had always sampled first; now both do.
        final File cfg = tempDir.resolve("race.xml").toFile();
        Files.writeString(cfg.toPath(), "<?xml version=\"1.0\" encoding=\"UTF-8\"?><race><k>old</k></race>");

        // Whole seconds, so a coarse-grained file system cannot round the two stamps together.
        final long readAt = (System.currentTimeMillis() - 600_000) / 1000 * 1000;
        assertTrue(cfg.setLastModified(readAt));
        RaceProperties.constructions.set(0);
        RaceProperties.bumpTo = readAt + 300_000;
        RaceProperties.watched = cfg;

        try {
            final RaceProperties props = PropertiesUtil.loadFromXml(cfg, true, RaceProperties.class);
            assertEquals("old", props.get("k"));
            assertEquals(1, RaceProperties.constructions.get(), "the target class must be built inside the window");
            assertEquals(RaceProperties.bumpTo, cfg.lastModified(), "the simulated write must have re-stamped the file");

            // The content that "concurrent" writer meant to publish, under the stamp it already applied.
            Files.writeString(cfg.toPath(), "<?xml version=\"1.0\" encoding=\"UTF-8\"?><race><k>new</k></race>");
            assertTrue(cfg.setLastModified(RaceProperties.bumpTo));

            final long deadline = System.currentTimeMillis() + 15_000;
            while (!"new".equals(props.get("k")) && System.currentTimeMillis() < deadline) {
                Thread.sleep(50);
            }
            assertEquals("new", props.get("k"), "a write that landed during the initial load was never picked up");
        } finally {
            RaceProperties.watched = null;
            PropertiesUtil.stopAutoRefresh(cfg);
        }

        // Control: the ordinary auto-refresh path - no write during the load - still reloads a changed file.
        final File plain = tempDir.resolve("plain.properties").toFile();
        Files.writeString(plain.toPath(), "k=old" + System.lineSeparator());

        try {
            final Properties<String, String> props = PropertiesUtil.load(plain, true);
            assertEquals("old", props.get("k"));

            Files.writeString(plain.toPath(), "k=new" + System.lineSeparator());
            assertTrue(plain.setLastModified(System.currentTimeMillis() + 2_000));

            final long deadline = System.currentTimeMillis() + 15_000;
            while (!"new".equals(props.get("k")) && System.currentTimeMillis() < deadline) {
                Thread.sleep(50);
            }
            assertEquals("new", props.get("k"));
        } finally {
            PropertiesUtil.stopAutoRefresh(plain);
        }
    }

    @Test
    public void reviewFixes20260906_xmlTextValuesAreReadBackStripped() {
        // The writer keeps the whitespace; the loader strips it before (and, for a typed value, on the way
        // into) valueOf. So a String value with surrounding whitespace does not survive the round trip - now
        // stated in the storeToXml javadocs, which previously implied only non-String values were at risk.
        final Properties<String, Object> source = new Properties<>();
        source.put("k", "  v  ");

        for (final boolean writeTypeInfo : new boolean[] { false, true }) {
            final StringWriter w = new StringWriter();
            PropertiesUtil.storeToXml(source, "root", writeTypeInfo, w);
            assertTrue(w.toString().contains(">  v  <"), w.toString());
            assertEquals("v", PropertiesUtil.loadFromXml(new StringReader(w.toString())).get("k"));
        }

        // Control: interior whitespace is untouched, so this is a strip and not a squeeze.
        source.put("k", "a  b");
        final StringWriter inner = new StringWriter();
        PropertiesUtil.storeToXml(source, "root", false, inner);
        assertEquals("a  b", PropertiesUtil.loadFromXml(new StringReader(inner.toString())).get("k"));
    }

    /**
     * A generated class name must be a JLS {@code TypeIdentifier}, so the five restricted identifiers
     * ({@code permits}, {@code record}, {@code sealed}, {@code var}, {@code yield}) cannot name it - while a
     * generated property of the same name stays legal, because they are excluded from {@code TypeIdentifier}
     * only.
     */
    @Test
    public void testXmlToJava_RejectsRestrictedIdentifierAsClassNameButAcceptsItAsPropertyName() throws IOException {
        final String srcPath = tempDir.resolve("restricted").toFile().getAbsolutePath();
        assertTrue(new File(srcPath).mkdirs() || new File(srcPath).isDirectory());

        for (final String restricted : new String[] { "record", "var", "sealed", "permits", "yield" }) {
            final IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> PropertiesUtil.xmlToJava("<config><host>h</host></config>", srcPath, "com.restricted", restricted, false),
                    "className must reject the restricted identifier: " + restricted);
            assertTrue(e.getMessage().contains(restricted), e.getMessage());
            assertFalse(new File(srcPath + File.separator + "com" + File.separator + "restricted", restricted + ".java").exists(),
                    "nothing may be written when generation is refused");
        }

        // A property (field/accessor) named after a restricted identifier is still generated.
        PropertiesUtil.xmlToJava("<config><record>r</record><var>v</var></config>", srcPath, "com.restricted", "Restricted", false);

        final File generated = new File(srcPath + File.separator + "com" + File.separator + "restricted", "Restricted.java");
        assertTrue(generated.exists());

        final String content = new String(Files.readAllBytes(generated.toPath()), StandardCharsets.UTF_8);
        assertTrue(content.contains("class Restricted"), content);
        assertTrue(content.contains("public void setRecord(java.lang.String record)"), content);
        assertTrue(content.contains("public void setVar(java.lang.String var)"), content);
    }

    /**
     * {@code store(Properties, String, File)} used to open - and therefore truncate - the destination before
     * validating anything, so a rejected argument silently destroyed the user's previous configuration. All the
     * validation lives in the conversion to {@code java.util.Properties}, which is now done first, matching the
     * ordering {@code storeToXml(.., File)} has always used.
     */
    @Test
    public void reviewFixes20260911_storeToFileDoesNotDestroyTheTargetWhenAnArgumentIsRejected() throws IOException {
        final File target = tempDir.resolve("precious.properties").toFile();
        final String original = "#PRECIOUS EXISTING CONTENT" + System.lineSeparator() + "keep=me" + System.lineSeparator();
        Files.writeString(target.toPath(), original, StandardCharsets.ISO_8859_1);
        final long originalSize = target.length();
        assertTrue(originalSize > 0);

        // 1. a null VALUE
        final Properties<String, String> nullValue = new Properties<>();
        nullValue.put("a", "1");
        nullValue.put("b", null);
        assertThrows(NullPointerException.class, () -> PropertiesUtil.store(nullValue, "c", target));
        assertEquals(original, Files.readString(target.toPath(), StandardCharsets.ISO_8859_1));

        // 2. a null KEY
        final Properties<String, String> nullKey = new Properties<>();
        nullKey.put(null, "z");
        assertThrows(NullPointerException.class, () -> PropertiesUtil.store(nullKey, "c", target));
        assertEquals(original, Files.readString(target.toPath(), StandardCharsets.ISO_8859_1));

        // 3. a null properties argument
        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.store(null, "c", target));
        assertEquals(original, Files.readString(target.toPath(), StandardCharsets.ISO_8859_1));

        // 4. a rejected argument must not leave a new empty file behind either
        final File absent = tempDir.resolve("never-created.properties").toFile();
        assertFalse(absent.exists());
        assertThrows(NullPointerException.class, () -> PropertiesUtil.store(nullValue, "c", absent));
        assertFalse(absent.exists());

        // 5. a null output file: rejected by IOUtil.createNewFileIfNotExists with IllegalArgumentException,
        // NOT the NullPointerException the @throws tag used to name for it.
        final Properties<String, String> valid = new Properties<>();
        valid.put("a", "1");
        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.store(valid, "c", (File) null));

        // Control: a valid store still replaces the contents.
        final Properties<String, String> good = new Properties<>();
        good.put("a", "1");
        good.put("k", "v");
        PropertiesUtil.store(good, "header", target);

        final Properties<String, String> reloaded = PropertiesUtil.load(target);
        assertEquals("1", reloaded.get("a"));
        assertEquals("v", reloaded.get("k"));
        assertEquals(2, reloaded.size());
    }

    /**
     * Pins the case-insensitivity note now carried in the main description of {@code findDir}/{@code findFile}
     * (it used to sit after the {@code @param} tag, where javadoc renders it inside the parameter table). The
     * recursive search compares names with {@code equalsIgnoreCase} on every platform.
     */
    @Test
    public void reviewFixes20260911_theRecursiveSearchComparesNamesCaseInsensitively() throws IOException {
        final File root = tempDir.resolve("ci-search").toFile();
        final File nested = new File(root, "nested");
        assertTrue(nested.mkdirs());

        final File dir = new File(nested, "config");
        assertTrue(dir.mkdirs());
        final File file = new File(nested, "application.properties");
        assertTrue(file.createNewFile());

        assertEquals(dir.getCanonicalFile(), PropertiesUtil.findFileInDir("Config", root, true).getCanonicalFile());
        assertEquals(dir.getCanonicalFile(), PropertiesUtil.findFileInDir("CONFIG", root, true).getCanonicalFile());
        assertEquals(file.getCanonicalFile(), PropertiesUtil.findFileInDir("Application.Properties", root, false).getCanonicalFile());
        assertEquals(file.getCanonicalFile(), PropertiesUtil.findFileInDir("APPLICATION.PROPERTIES", root, false).getCanonicalFile());

        // Control: a genuinely different name is still not found.
        assertNull(PropertiesUtil.findFileInDir("configs", root, true));

        // All recursive searches compare entry names in Java, independent of filesystem case sensitivity.
        assertNotNull(PropertiesUtil.findDir("com"));
        final File dirIgnoringCase = PropertiesUtil.findDir("COM");
        assertNotNull(dirIgnoringCase, "findDir must match a directory name ignoring case");
        assertTrue(dirIgnoringCase.isDirectory());
        assertTrue(dirIgnoringCase.getName().equalsIgnoreCase("com"), dirIgnoringCase.getAbsolutePath());

        assertNotNull(PropertiesUtil.findFile("PropertiesUtil.java"));
        final File fileIgnoringCase = PropertiesUtil.findFile("PROPERTIESUTIL.JAVA");
        assertNotNull(fileIgnoringCase, "findFile must match a file name ignoring case");
        assertTrue(fileIgnoringCase.isFile());
        assertTrue(fileIgnoringCase.getName().equalsIgnoreCase("PropertiesUtil.java"), fileIgnoringCase.getAbsolutePath());
    }

    /**
     * Pins the auto-refresh identity rule now documented on {@code loadFromXml(File, boolean)}: only the returned
     * ROOT instance keeps its identity across a reload; every nested {@code Properties} is rebuilt, so a cached
     * nested instance goes stale. (The in-file comment used to claim nested identity was preserved - the
     * refresh path always passes {@code output == null}, so it never is.)
     */
    @Test
    public void reviewFixes20260911_autoRefreshRebuildsNestedPropertiesAndKeepsOnlyTheRootIdentity() throws Exception {
        final File cfg = tempDir.resolve("nested-identity.xml").toFile();
        Files.writeString(cfg.toPath(), "<?xml version=\"1.0\" encoding=\"UTF-8\"?><config><db><url>one</url></db></config>");

        try {
            final Properties<String, Object> root = PropertiesUtil.loadFromXml(cfg, true);
            assertSame(root, PropertiesUtil.loadFromXml(cfg, true), "the root instance is shared, not reloaded");

            final Properties<String, Object> nested = (Properties<String, Object>) root.get("db");
            assertEquals("one", nested.get("url"));

            Files.writeString(cfg.toPath(), "<?xml version=\"1.0\" encoding=\"UTF-8\"?><config><db><url>two</url></db></config>");
            assertTrue(cfg.setLastModified(System.currentTimeMillis() + 2_000));

            final long deadline = System.currentTimeMillis() + 30_000;
            while (root.get("db") == nested && System.currentTimeMillis() < deadline) {
                Thread.sleep(50);
            }

            final Object refreshed = root.get("db");
            assertNotSame(nested, refreshed, "a reload must have replaced the nested Properties");
            assertEquals("two", ((Properties<?, ?>) refreshed).get("url"));

            // The cached nested instance is stale - this is exactly what the javadoc warns about.
            assertEquals("one", nested.get("url"));
        } finally {
            PropertiesUtil.stopAutoRefresh(cfg);
        }
    }

    // ---- deep review 2026-11-02 G122b begin ----
    // G122b-01 (pin): loadFromXml, the duplicate-name check and xmlToJava walk child elements through sibling links instead of
    // NodeList.item(i). Comments, processing instructions and whitespace between the children are skipped; values, nesting,
    // order and the generated accessors are unchanged, also when the same nested shape is read again.
    @Test
    public void testLoadFromXmlAndXmlToJava_siblingWalkSkipsNonElementChildren() throws IOException {
        final String nl = "\n";
        final String xml = "<?xml version=\"1.0\"?>" + nl + "<config>" + nl + "  <!-- c --><name>n1</name><?pi a?>" + nl + "  <port type=\"int\">8080</port>"
                + nl + "  <db><!-- c -->" + nl + "    <url>u</url><?pi b?><user>x</user>" + nl + "    <pool><size type=\"int\">4</size><!-- c --></pool>" + nl
                + "  </db>" + nl + "  <empty/><!-- trailing --></config>";

        for (int i = 0; i < 2; i++) {
            final Properties<String, Object> props = PropertiesUtil.loadFromXml(new StringReader(xml));
            assertEquals(java.util.List.of("name", "port", "db", "empty"), new java.util.ArrayList<>(props.keySet()));
            assertEquals("n1", props.get("name"));
            assertEquals(8080, props.get("port"));
            assertEquals("", props.get("empty"));

            final Properties<String, Object> db = (Properties<String, Object>) props.get("db");
            assertEquals(java.util.List.of("url", "user", "pool"), new java.util.ArrayList<>(db.keySet()));
            assertEquals("u", db.get("url"));
            assertEquals("x", db.get("user"));
            assertEquals(4, ((Properties<String, Object>) db.get("pool")).get("size"));
        }

        // A duplicate below a comment-separated nested element is still found, before any value is read.
        assertThrows(RuntimeException.class,
                () -> PropertiesUtil.loadFromXml(new StringReader("<config><db><!-- c --><url>a</url>\n<?pi x?><url>b</url></db></config>")));

        final String srcPath = tempDir.resolve("srcG122b").toFile().getAbsolutePath();
        new File(srcPath).mkdirs();
        PropertiesUtil.xmlToJava(xml, srcPath, "com.g122b", "G122bConfig", false);

        final String content = new String(
                Files.readAllBytes(new File(srcPath + File.separator + "com" + File.separator + "g122b", "G122bConfig.java").toPath()), StandardCharsets.UTF_8);
        final int name = content.indexOf("getName()");
        final int port = content.indexOf("getPort()");
        final int db = content.indexOf("getDb()");
        final int empty = content.indexOf("getEmpty()");
        assertTrue(name > 0 && name < port && port < db && db < empty, content);
        assertTrue(content.contains("public static class Db extends") && content.contains("public static class Pool extends"), content);
        assertTrue(content.contains("getUrl()") && content.contains("getUser()") && content.contains("getPool()") && content.contains("getSize()"), content);
        assertEquals(3, Strings.countMatches(content, "public java.lang.Object put(java.lang.String propName"), content);

        assertThrows(RuntimeException.class, () -> PropertiesUtil.xmlToJava("<root><a>1</a><!-- c --><a>2</a></root>", srcPath, "com.g122b", "Dup", false));
    }

    // G122b-01 (pin): xmlToJava writes the deprecated set/put/putAll/remove overrides only for an element that has child
    // nodes: none for <config/> or a comment-only body (the DOM builder drops comments), but a whitespace-only body gets them.
    @Test
    public void testXmlToJava_mutationOverridesOnlyForElementWithChildNodes() throws IOException {
        final String srcPath = tempDir.resolve("srcG122c").toFile().getAbsolutePath();
        new File(srcPath).mkdirs();
        final String[][] cases = { { "<config/>", "0" }, { "<config></config>", "0" }, { "<config> </config>", "1" }, { "<config><!-- c --></config>", "0" },
                { "<config><a>1</a></config>", "1" } };

        for (int i = 0; i < cases.length; i++) {
            final String className = "G122cConfig" + i;
            PropertiesUtil.xmlToJava(cases[i][0], srcPath, "com.g122c", className, false);

            final String content = new String(
                    Files.readAllBytes(new File(srcPath + File.separator + "com" + File.separator + "g122c", className + ".java").toPath()),
                    StandardCharsets.UTF_8);
            assertEquals(Integer.parseInt(cases[i][1]), Strings.countMatches(content, "public java.lang.Object put(java.lang.String propName"),
                    cases[i][0] + " -> " + content);
        }
    }
    // ---- deep review 2026-11-02 G122b end ----

    @TempDir
    Path tempDir2;

    public static class ListHolderProperties extends Properties<String, Object> {
        public ListHolderProperties() {
            super();
            final List<String> list = new ArrayList<>();
            list.add("old");
            set("items", list);
        }
    }

    public static class MapHolderProperties extends Properties<String, Object> {
        public MapHolderProperties() {
            super();
            final Map<String, String> map = new HashMap<>();
            map.put("old", "x");
            set("items", map);
        }
    }

    public static class NestedChild extends Properties<String, Object> {
        public NestedChild() {
            super();
        }
    }

    public static class HolderWithNestedSetter extends Properties<String, Object> {
        public NestedChild getChild() {
            return (NestedChild) super.get("child");
        }

        public void setChild(final NestedChild child) {
            super.put("child", child);
        }
    }

    @Test
    public void testConfigBeanAccessorsEqualsHashCodeToString() {
        final PropertiesUtil.ConfigBean a = new PropertiesUtil.ConfigBean();
        final Timestamp ts = new Timestamp(1000L);
        final UnifiedStatus status = UnifiedStatus.values()[0];
        a.setId(7L);
        a.setName("n");
        a.setContent("c");
        a.setIncludedServers(List.of("s1"));
        a.setExcludedServers(List.of("s2"));
        a.setStatus(status);
        a.setDescription("d");
        a.setLastUpdateTime(ts);
        a.setCreatedTime(ts);

        assertEquals(7L, a.getId());
        assertEquals("n", a.getName());
        assertEquals("c", a.getContent());
        assertEquals(List.of("s1"), a.getIncludedServers());
        assertEquals(List.of("s2"), a.getExcludedServers());
        assertSame(status, a.getStatus());
        assertEquals("d", a.getDescription());
        assertEquals(ts, a.getLastUpdateTime());
        assertEquals(ts, a.getCreatedTime());

        final PropertiesUtil.ConfigBean b = new PropertiesUtil.ConfigBean();
        b.setId(7L);
        b.setName("n");
        b.setContent("c");
        b.setIncludedServers(List.of("s1"));
        b.setExcludedServers(List.of("s2"));
        b.setStatus(status);
        b.setDescription("d");
        b.setLastUpdateTime(ts);
        b.setCreatedTime(ts);

        assertTrue(a.equals(a));
        assertTrue(a.equals(b));
        assertEquals(a.hashCode(), b.hashCode());
        assertFalse(a.equals("x"));
        b.setName("other");
        assertFalse(a.equals(b));
        assertTrue(a.toString().contains("id=7"));
        assertTrue(a.toString().contains("name=n"));
    }

    @Test
    public void testResourceEqualsAndBackoff() throws IOException {
        final File f = Files.createFile(tempDir2.resolve("r.properties")).toFile();
        final PropertiesUtil.Resource r1 = new PropertiesUtil.Resource(Properties.class, f, PropertiesUtil.ResourceType.PROPERTIES);
        final PropertiesUtil.Resource r2 = new PropertiesUtil.Resource(Properties.class, f, PropertiesUtil.ResourceType.PROPERTIES);
        final PropertiesUtil.Resource r3 = new PropertiesUtil.Resource(Properties.class, f, PropertiesUtil.ResourceType.XML);

        assertTrue(r1.equals(r1));
        assertTrue(r1.equals(r2));
        assertEquals(r1.hashCode(), r2.hashCode());
        assertFalse(r1.equals(r3));
        assertFalse(r1.equals("str"));
        assertTrue(r1.toString().startsWith("{file="));

        assertEquals(0, r1.getNextRetryTime());
        final long first = r1.recordRefreshFailure(10L, 8000L);
        assertEquals(1000L, first);
        assertEquals(10L, r1.getLastFailedModifiedTime());
        assertTrue(r1.getNextRetryTime() > 0);
        assertEquals(2000L, r1.recordRefreshFailure(10L, 8000L));
        assertEquals(4000L, r1.recordRefreshFailure(10L, 8000L));
        assertEquals(8000L, r1.recordRefreshFailure(10L, 8000L));
        assertEquals(8000L, r1.recordRefreshFailure(10L, 8000L));
        // different content resets
        assertEquals(1000L, r1.recordRefreshFailure(20L, 8000L));
        r1.recordRefreshSuccess();
        assertEquals(0, r1.getNextRetryTime());
        assertEquals(0, r1.getLastFailedModifiedTime());
    }

    @Test
    public void testFindFileRelativeToRecursiveMatch() throws IOException {
        final File source = Files.createFile(tempDir2.resolve("source.txt")).toFile();
        final Path sub = Files.createDirectories(tempDir2.resolve("deep").resolve("sub"));
        final File target = Files.createFile(sub.resolve("gapTarget_8312.cfg")).toFile();

        final File found = PropertiesUtil.findFileRelativeTo(source, "gapTarget_8312.cfg");
        assertNotNull(found);
        assertEquals(target.getCanonicalFile(), found.getCanonicalFile());
    }

    @Test
    public void testFindFileRelativeToAbsoluteMissing() throws IOException {
        final File source = Files.createFile(tempDir2.resolve("source2.txt")).toFile();
        final File missing = tempDir2.resolve("noSuchFile_gap_99231.cfg").toFile();
        assertNull(PropertiesUtil.findFileRelativeTo(source, missing.getAbsolutePath()));
    }

    @Test
    public void testLoadFromXmlReplacesPrepopulatedCollectionContents() {
        final String xml = "<root><items type=\"List&lt;String&gt;\">[\"a\", \"b\"]</items></root>";
        final ListHolderProperties props = PropertiesUtil.loadFromXml(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)),
                ListHolderProperties.class);
        final Object items = props.get("items");
        assertTrue(items instanceof List);
        assertEquals(List.of("a", "b"), items);
    }

    @Test
    public void testLoadFromXmlEmptyNestedPropertiesSetter() {
        final String xml = "<root><child></child></root>";
        final HolderWithNestedSetter props = PropertiesUtil.loadFromXml(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)),
                HolderWithNestedSetter.class);
        assertNotNull(props.getChild());
        assertTrue(props.getChild().isEmpty());
    }

    @Test
    public void testLoadFromXmlReplacesPrepopulatedMapContents() {
        final String xml = "<root><items type=\"Map&lt;String, String&gt;\">{\"k\": \"v\"}</items></root>";
        final MapHolderProperties props = PropertiesUtil.loadFromXml(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), MapHolderProperties.class);
        final Object items = props.get("items");
        assertTrue(items instanceof Map);
        assertEquals(Map.of("k", "v"), items);
    }

    @Test
    public void testXmlToJavaRejectsDisallowedTypeAttribute() throws IOException {
        final String propertyName = "abacus.xml.allowTypeAttrClassForName";
        final String previousValue = System.getProperty(propertyName);
        final Path srcPath = Files.createDirectories(tempDir.resolve("src-disallowed-type"));

        try {
            System.setProperty(propertyName, "false");
            final String xml = "<config><value type=\"java.lang.ProcessBuilder\">ignored</value></config>";

            assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.xmlToJava(xml, srcPath.toString(), "com.disallowed", "DisallowedConfig", false));
            assertFalse(srcPath.resolve("com/disallowed/DisallowedConfig.java").toFile().exists());
        } finally {
            if (previousValue == null) {
                System.clearProperty(propertyName);
            } else {
                System.setProperty(propertyName, previousValue);
            }
        }
    }

    @Test
    public void testXmlToJavaAcceptsWhitespaceTrimmedPropertiesTypeAttr() throws IOException {
        final Path srcPath = Files.createDirectories(tempDir.resolve("src-trimmed-props"));
        final String xml = "<config><nested type=\" Properties \"></nested><port type=\" int \">8080</port></config>";

        PropertiesUtil.xmlToJava(xml, srcPath.toString(), "com.trimmed", "TrimmedConfig", false);

        final Path generated = srcPath.resolve("com/trimmed/TrimmedConfig.java");
        assertTrue(Files.exists(generated));
        final String content = Files.readString(generated, StandardCharsets.UTF_8);
        assertTrue(content.contains("public com.landawn.abacus.util.Properties<java.lang.String, java.lang.Object> getNested()"), content);
        assertTrue(content.contains("public int getPort()"), content);
    }

    @Test
    public void testLoadFromXmlAutoRefreshNullTargetClassSharesRegistrationWithPropertiesClass() {
        final Properties<String, Object> fromNullClass = PropertiesUtil.loadFromXml(testXmlFile, true, null);
        final Properties<String, Object> fromDefault = PropertiesUtil.loadFromXml(testXmlFile, true);

        assertSame(fromNullClass, fromDefault);
    }

    @Test
    public void testStopAutoRefreshAndStopAllAutoRefresh() throws IOException {
        PropertiesUtil.stopAllAutoRefresh();
        assertEquals(0, PropertiesUtil.stopAllAutoRefresh());

        final File f1 = tempDir.resolve("stop1.properties").toFile();
        final File f2 = tempDir.resolve("stop2.properties").toFile();
        Files.writeString(f1.toPath(), "a=1\n", StandardCharsets.ISO_8859_1);
        Files.writeString(f2.toPath(), "b=2\n", StandardCharsets.ISO_8859_1);

        final Properties<String, String> p1 = PropertiesUtil.load(f1, true);
        PropertiesUtil.load(f2, true);

        assertTrue(PropertiesUtil.stopAutoRefresh(f1));
        assertFalse(PropertiesUtil.stopAutoRefresh(f1));
        assertNotSame(p1, PropertiesUtil.load(f1, true));
        assertEquals(2, PropertiesUtil.stopAllAutoRefresh());
    }

    public static class NestedXmlChildBean {
        private String host;

        public String getHost() {
            return host;
        }

        public void setHost(final String host) {
            this.host = host;
        }
    }

    public static class XmlTargetWithBeanAndImmutableContainers extends Properties<String, Object> {
        private NestedXmlChildBean db;
        private List<String> tags = List.of("initial");
        private Map<String, String> labels = java.util.Collections.unmodifiableMap(Map.of("old", "v"));

        public NestedXmlChildBean getDb() {
            return db;
        }

        public void setDb(final NestedXmlChildBean db) {
            this.db = db;
        }

        public List<String> getTags() {
            return tags;
        }

        public void setTags(final List<String> tags) {
            this.tags = tags;
        }

        public Map<String, String> getLabels() {
            return labels;
        }

        public void setLabels(final Map<String, String> labels) {
            this.labels = labels;
        }
    }

    @Test
    public void testFindFileInDirTrailingSeparatorsDotDotNamesAndLoadFromXmlNestedBeanAndUnmodifiableContainers() throws IOException {
        final File subSlash = new File(tempDir.toFile(), "cfgSub");
        assertTrue(subSlash.mkdirs());
        assertEquals(subSlash.getCanonicalFile(), PropertiesUtil.findFileInDir("cfgSub/", tempDir.toFile(), true).getCanonicalFile());
        assertEquals(subSlash.getCanonicalFile(), PropertiesUtil.findFileInDir("cfgSub\\", tempDir.toFile(), true).getCanonicalFile());

        final File dotDotNamedDir = new File(tempDir.toFile(), "..foo");
        assertTrue(dotDotNamedDir.mkdirs());
        final File dotDotProp = new File(dotDotNamedDir, "app.properties");
        Files.writeString(dotDotProp.toPath(), "k=v\n", StandardCharsets.ISO_8859_1);
        assertEquals(dotDotProp.getCanonicalFile(), PropertiesUtil.findFileInDir("..foo/app.properties", tempDir.toFile(), false).getCanonicalFile());

        final String xml = "<root>" + "<db><host>db.local</host></db>" + "<tags type=\"List&lt;String&gt;\">[&quot;t1&quot;,&quot;t2&quot;]</tags>"
                + "<labels type=\"Map&lt;String, String&gt;\">{&quot;env&quot;:&quot;prod&quot;}</labels>" + "</root>";
        final XmlTargetWithBeanAndImmutableContainers loaded = PropertiesUtil.loadFromXml(new java.io.StringReader(xml),
                XmlTargetWithBeanAndImmutableContainers.class);
        assertNotNull(loaded.getDb());
        assertEquals("db.local", loaded.getDb().getHost());
        assertEquals(List.of("t1", "t2"), loaded.getTags());
        assertEquals(Map.of("env", "prod"), loaded.getLabels());
    }

    @Test
    public void testStoreAndStoreToXmlValidateNullArgumentsUpFront() {
        final Properties<String, Object> withNullValue = new Properties<>();
        withNullValue.put("nullableKey", null);
        final File outFile = tempDir.resolve("out.properties").toFile();

        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.store(null, "c", outFile));
        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.store(null, "c", new ByteArrayOutputStream()));
        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.store(null, "c", new StringWriter()));
        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.store(withNullValue, "c", (File) null));
        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.store(withNullValue, "c", (java.io.OutputStream) null));
        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.store(withNullValue, "c", (java.io.Writer) null));

        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.storeToXml(null, "root", false, outFile));
        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.storeToXml(null, "root", false, new ByteArrayOutputStream()));
        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.storeToXml(null, "root", false, new StringWriter()));
        // storeToXml accepts a null value, so the ordering is checked with what its validation does reject (a null key with a
        // value, NullPointerException): the null output is still reported first.
        final Properties<String, Object> xmlInvalid = new Properties<>();
        xmlInvalid.put(null, "v");
        assertThrows(NullPointerException.class, () -> PropertiesUtil.storeToXml(xmlInvalid, "root", false, new StringWriter()));
        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.storeToXml(xmlInvalid, "root", false, (File) null));
        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.storeToXml(xmlInvalid, "root", false, (java.io.OutputStream) null));
        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.storeToXml(xmlInvalid, "root", false, (java.io.Writer) null));
        assertThrows(NullPointerException.class, () -> PropertiesUtil.store(withNullValue, "c", new StringWriter()));
    }

    @Test
    public void testStoreToXmlResetsBufferedWriterOnFailureWithoutFlushingPartialOutputOrMaskingPrimaryException() {
        final Properties<String, Object> failingProps = new Properties<>();
        failingProps.put("ok", "1");
        failingProps.put("bad", new Object() {
            @Override
            public String toString() {
                throw new IllegalStateException("serialize boom");
            }
        });

        final StringWriter partialWriter = new StringWriter();
        final IllegalStateException ex1 = assertThrows(IllegalStateException.class,
                () -> PropertiesUtil.storeToXml(failingProps, "root", false, partialWriter));
        assertEquals("serialize boom", ex1.getMessage());
        assertEquals("", partialWriter.toString());

        final java.io.Writer rejectingWriter = new java.io.Writer() {
            @Override
            public void write(final char[] cbuf, final int off, final int len) throws IOException {
                throw new IOException("target write failed");
            }

            @Override
            public void flush() throws IOException {
                throw new IOException("target flush failed");
            }

            @Override
            public void close() {
            }
        };

        final IllegalStateException ex2 = assertThrows(IllegalStateException.class,
                () -> PropertiesUtil.storeToXml(failingProps, "root", false, rejectingWriter));
        assertEquals("serialize boom", ex2.getMessage());

        final Properties<String, Object> cleanProps = new Properties<>();
        cleanProps.put("ok", "1");
        assertThrows(UncheckedIOException.class, () -> PropertiesUtil.storeToXml(cleanProps, "root", false, rejectingWriter));

        final StringWriter cleanWriter = new StringWriter();
        PropertiesUtil.storeToXml(cleanProps, "root", false, cleanWriter);
        assertEquals("<?xml version=\"1.0\" encoding=\"UTF-8\"?><root><ok>1</ok></root>", cleanWriter.toString());
    }

    @Test
    public void refreshDelayHonorsShortCapOnFirstAttemptAndNewVersion() {
        final PropertiesUtil.Resource resource = new PropertiesUtil.Resource(Properties.class, tempDir.toFile(), PropertiesUtil.ResourceType.PROPERTIES);
        assertEquals(100L, resource.recordRefreshFailure(1, 100));
        assertEquals(100L, resource.recordRefreshFailure(1, 100));
        assertEquals(100L, resource.recordRefreshFailure(2, 100));
    }

    @Test
    public void emptyTypeAttributeOnTextElementIsNotAnAbsentType() {
        final String input = "<root><name type=''>text</name></root>";
        assertThrows(ParsingException.class, () -> PropertiesUtil.loadFromXml(new StringReader(input)));
        assertThrows(ParsingException.class, () -> PropertiesUtil.loadFromXml(new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8))));
        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.xmlToJava(input, tempDir.toString(), null, "Config", false));
        assertEquals("text", PropertiesUtil.loadFromXml(new StringReader("<root><name>text</name></root>")).get("name"));
    }

    @Test
    public void testLoadFromXmlIgnoresTypeAttributeOnNestedElementNodes() {
        // Owner decision 2026-11-28 (r162 behaviour): a type attribute on an element (nested) node is ignored by loadFromXml,
        // so legacy files carrying one still load; only text nodes are checked against the type allowlist.
        final String srcDir = tempDir.resolve("gen-src").toFile().getAbsolutePath();
        final String[] typedElementDocs = { "<root><section type=\"   \"><k>v</k></section></root>",
                "<root><section type=\"com.evil.Gadget\"><k>v</k></section></root>", "<root><section type=\"List\"><k>v</k></section></root>",
                "<root><section type=\"java.util.Properties\"><k>v</k></section></root>", "<root><section type=\"Properties\"><k>v</k></section></root>" };

        for (final String xml : typedElementDocs) {
            final Properties<String, Object> loaded = PropertiesUtil.loadFromXml(new StringReader(xml));
            assertTrue(loaded.get("section") instanceof Properties, xml);
            assertEquals("v", ((Properties<?, ?>) loaded.get("section")).get("k"), xml);
        }

        assertDoesNotThrow(
                () -> PropertiesUtil.xmlToJava("<root><section type=\"Properties\"><k>v</k></section></root>", srcDir, "testpkg", "ValidGeneratedCfg", false));
    }

    @Test
    public void testFindFileRelativeToExistingAbsoluteDirectoryReturnsNull() throws IOException {
        final File sourceDir = tempDir.resolve("srcDir").toFile();
        final File otherDir = tempDir.resolve("otherDir").toFile();
        assertTrue(sourceDir.mkdirs());
        assertTrue(otherDir.mkdirs());

        final File sourceFile = new File(sourceDir, "main.xml");
        Files.writeString(sourceFile.toPath(), "<root/>", StandardCharsets.UTF_8);

        // Same simple name "sharedName": an existing directory under otherDir, and a regular file under sourceDir.
        final File absTargetDir = new File(otherDir, "sharedName");
        assertTrue(absTargetDir.mkdirs());
        final File sameNameSiblingFile = new File(sourceDir, "sharedName");
        Files.writeString(sameNameSiblingFile.toPath(), "k=v\n", StandardCharsets.UTF_8);

        assertNull(PropertiesUtil.findFileRelativeTo(sourceFile, absTargetDir.getAbsolutePath()));

        final File absTargetFile = new File(otherDir, "exact.properties");
        Files.writeString(absTargetFile.toPath(), "a=b\n", StandardCharsets.UTF_8);
        assertEquals(absTargetFile, PropertiesUtil.findFileRelativeTo(sourceFile, absTargetFile.getAbsolutePath()));
    }

    @Test
    public void testXmlToJavaDeclaresAPropertiesTypeAttributeWithItsTypeArgumentsShortOrQualified() throws IOException {
        // type="Properties" and the fully qualified type="com.landawn.abacus.util.Properties" both declare the nested
        // property as Properties<java.lang.String, java.lang.Object> in the generated source. The qualified name is not on
        // the XML type allowlist (rejected by default), so it is resolved only with the trusted-legacy switch on.
        final java.nio.file.Path srcDir = tempDir.resolve("gen-props-type");
        final String qualified = "com.landawn.abacus.util.Properties";

        assertThrows(IllegalArgumentException.class, () -> PropertiesUtil.xmlToJava("<root><section type=\"" + qualified + "\"><k>v</k></section></root>",
                srcDir.toString(), "testpkg", "RejectedTypeCfg", false));

        final String switchName = "abacus.xml.allowTypeAttrClassForName";
        final String previous = System.getProperty(switchName);

        try {
            for (final String[] c : new String[][] { { "Properties", "ShortTypeCfg", "false" }, { qualified, "QualifiedTypeCfg", "true" } }) {
                System.setProperty(switchName, c[2]);
                PropertiesUtil.xmlToJava("<root><section type=\"" + c[0] + "\"><k>v</k></section></root>", srcDir.toString(), "testpkg", c[1], false);

                final java.nio.file.Path generated = srcDir.resolve("testpkg").resolve(c[1] + ".java");
                assertTrue(Files.exists(generated), generated.toString());
                final String source = Files.readString(generated, StandardCharsets.UTF_8);
                assertTrue(source.contains("Properties<java.lang.String, java.lang.Object>"), c[0] + ":\n" + source);
            }
        } finally {
            if (previous == null) {
                System.clearProperty(switchName);
            } else {
                System.setProperty(switchName, previous);
            }
        }
    }

    @Test
    public void testFindFileInDirKeepsLiteralEncodedSpaceInDirectoryName() throws IOException {
        final File directory = Files.createDirectory(tempDir.resolve("team%20settings")).toFile();
        final File target = Files.createFile(directory.toPath().resolve("app.properties")).toFile();

        assertEquals(target, PropertiesUtil.findFileInDir("team%20settings/app.properties", tempDir.toFile(), false));
        assertNull(PropertiesUtil.findFileInDir("team settings/app.properties", tempDir.toFile(), false));
        assertEquals(directory, PropertiesUtil.findFileInDir("team%20settings" + "/\\".repeat(1000), tempDir.toFile(), true));
    }

    @Test
    public void testFindFileInDirNormalizesDotAndParentSegmentsAndXmlToJavaRejectsCapitalizationCollisions() throws IOException {
        final java.nio.file.Path root = tempDir.resolve("find-norm");
        final java.nio.file.Path sub = root.resolve("a").resolve("b");
        Files.createDirectories(sub);
        final File target = sub.resolve("app.properties").toFile();
        Files.writeString(target.toPath(), "k=v\n", StandardCharsets.UTF_8);

        assertEquals(target, PropertiesUtil.findFileInDir("../b/app.properties", root.toFile(), false));
        assertEquals(target, PropertiesUtil.findFileInDir(".././b/app.properties", root.toFile(), false));
        assertEquals(target, PropertiesUtil.findFileInDir("a/./b/app.properties", root.toFile(), false));
        assertEquals(target, PropertiesUtil.findFileInDir("a//b/app.properties", root.toFile(), false));
        assertNull(PropertiesUtil.findFileInDir("..foo/app.properties", root.toFile(), false));

        final String collidingXml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><config><\u00DFeta>1</\u00DFeta><sseta>2</sseta></config>";
        final java.nio.file.Path outDir = tempDir.resolve("gen-collide");
        assertThrows(RuntimeException.class, () -> PropertiesUtil.xmlToJava(collidingXml, outDir.toString(), "testpkg", "CollidingCfg", false));
        assertFalse(Files.exists(outDir.resolve("testpkg").resolve("CollidingCfg.java")));

        final Properties<String, Object> loaded = PropertiesUtil.loadFromXml(new StringReader(collidingXml));
        assertEquals("1", loaded.get("\u00DFeta"));
        assertEquals("2", loaded.get("sseta"));
    }
}
