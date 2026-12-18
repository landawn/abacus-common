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

package com.landawn.abacus.util;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.StringReader;
import java.io.Writer;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.MalformedInputException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.logging.Logger;
import com.landawn.abacus.logging.LoggerFactory;
import com.landawn.abacus.parser.Exclusion;
import com.landawn.abacus.parser.XmlSerConfig;
import com.landawn.abacus.type.Type;

/**
 * Utility class for working with properties files and XML configuration files.
 * This class provides methods to load, store, and convert between different property formats,
 * as well as support for automatic refresh of properties when files are modified.
 *
 * <p>Key features include:</p>
 * <ul>
 *   <li>Loading properties from files, streams, and readers</li>
 *   <li>Storing properties to files, streams, and writers</li>
 *   <li>Loading/storing properties from/to XML format</li>
 *   <li>Auto-refresh capability for properties when source files are modified</li>
 *   <li>Converting XML configuration to Java classes</li>
 * </ul>
 *
 * <p>This is a final utility class and cannot be instantiated. All methods are static.
 * When auto-refresh is enabled for a loaded resource, a single shared background scheduler
 * polls registered files once per second and reloads any file whose last-modified timestamp
 * has advanced. A failed reload leaves the last successful values in place. Delays between
 * attempts on the same modification time double from one second up to five minutes. A newer
 * timestamp is eligible on the next poll.</p>
 *
 * <p>Loads and XML conversion leave caller-supplied readers and streams open. The first end
 * of input marks the document boundary. A zero count on a positive-length bulk read
 * is retried once. Two consecutive zero counts cause an I/O failure
 * so that a stalled source cannot be mistaken for a complete configuration.</p>
 *
 * <p>When storing XML with type information, direct values of {@link java.util.Date}, the three JDBC
 * date and time classes, {@link java.util.GregorianCalendar}, {@link Instant}, {@link OffsetDateTime}
 * and {@link ZonedDateTime} retain their fractional seconds. The full range of {@code Instant} is
 * supported. Zoned date-times retain their zone IDs.
 * Gregorian calendars store the instant in UTC and do not preserve the calendar settings.
 * Without type information these values use whole-second text. A type attribute alone cannot
 * reconstruct classes without a parsing handler. For example, an unregistered {@link java.time.Year}
 * loads as its text.</p>
 *
 * <p>XML loading strips leading and trailing whitespace. To retain a typed {@link Character}
 * that would be stripped, the writer emits its decimal code (for example {@code 32} for space
 * and {@code 09} for tab). Strings and untyped values keep their literal text.</p>
 *
 * <p>Store operations leave caller-supplied destinations open. With a directly supplied
 * {@link java.io.PrintWriter} or {@link java.io.PrintStream}, a set error flag, including one
 * set before the call, causes {@link UncheckedIOException} when the output is checked.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Load properties from file
 * Properties<String, String> props = PropertiesUtil.load(new File("config.properties"));
 *
 * // Load with auto-refresh
 * Properties<String, String> autoProps = PropertiesUtil.load(new File("config.properties"), true);
 *
 * // Load from XML
 * Properties<String, Object> xmlProps = PropertiesUtil.loadFromXml(new File("config.xml"));
 * }</pre>
 *
 * @see Properties
 */
@SuppressWarnings("java:S1192")
public final class PropertiesUtil {

    // Plain Reader and InputStream loads do not need a logging backend.
    private static final class Logging {
        static final Logger LOGGER = LoggerFactory.getLogger(PropertiesUtil.class);
    }

    private static final String TYPE = "type";

    /** Value of the {@link #TYPE} attribute marking an element as a nested {@code Properties}. */
    private static final String PROPERTIES_TYPE_ATTR = "Properties";

    private static final String GENERATED_PROPERTIES_TYPE = Properties.class.getCanonicalName() + "<java.lang.String, java.lang.Object>";

    // The scheduler installs a JVM shutdown hook. Create it only after a
    // successful auto-refresh registration needs to schedule the first poll.
    private static final class RefreshScheduler {
        static final ScheduledExecutorService EXECUTOR;

        static {
            final ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, task -> MoreExecutors.newThread("abacus-properties-refresh", task));
            executor.setRemoveOnCancelPolicy(true);
            EXECUTOR = MoreExecutors.getExitingScheduledExecutorService(executor);
        }
    }

    /** Poll period of the auto-refresh task, in milliseconds. */
    private static final long REFRESH_PERIOD_MILLIS = 1000;

    /** Upper bound on the back-off applied after repeated reload failures, in milliseconds. */
    private static final long MAX_REFRESH_BACKOFF_MILLIS = 5 * 60 * 1000L;

    // Only lifecycle transitions use the registry lock. XML setters and file I/O can be slow,
    // can load other resources, and can even stop their own registration.
    private static final Map<Resource, Registration> registrations = new ConcurrentHashMap<>();
    private static final Map<Thread, Registration> waitingFor = new IdentityHashMap<>(2);
    private static ScheduledFuture<?> refreshTaskFuture;

    private static final class Registration {
        final Resource resource;
        final CompletableFuture<Properties<String, ?>> initial = new CompletableFuture<>();
        Thread loader = Thread.currentThread(); // Guarded by registrations. Cleared as soon as the read finishes.

        Registration(final Resource resource) {
            this.resource = resource;
        }
    }

    private static void refreshRegistrations() {
        for (final Registration registration : registrations.values()) {
            try {
                // Skip registrations whose initial load is still in progress or completed exceptionally;
                // calling getNow(null) on a failed initial future throws CompletionException and would
                // log a spurious auto-refresh error for a resource that was never registered.
                if (!registration.initial.isDone() || registration.initial.isCompletedExceptionally()) {
                    continue;
                }

                final Properties<String, ?> properties = registration.initial.getNow(null);
                if (properties != null) {
                    refreshIfNeeded(registration, properties);
                }
            } catch (final Throwable failure) { // NOSONAR - an escaped failure disables all future polls.
                try {
                    Logging.LOGGER.error(failure, "Failed to auto-refresh properties from resource: {}", registration.resource);
                } catch (final Throwable ignored) { // NOSONAR - an exception's own diagnostic methods can also fail.
                    // Keep polling the other resources.
                }
            }
        }
    }

    /** The shared scheduler serializes reloads. The registration identity is rechecked before publication. */
    @SuppressWarnings("unchecked")
    private static <V> void refreshIfNeeded(final Registration registration, final Properties<String, V> properties) {
        final Resource resource = registration.resource;
        final File file = resource.getFile();
        final long lastModified = file.lastModified();

        if (lastModified <= resource.getLastLoadTime()) {
            return;
        }

        if (lastModified == resource.getLastFailedModifiedTime() && System.currentTimeMillis() < resource.getNextRetryTime()) {
            // This exact content already failed; wait out the back-off instead of re-reading every second.
            return;
        }

        try {
            final Properties<String, V> loaded = (Properties<String, V>) readResource(resource);
            // A fresh base Properties has no other owner. A subclass can retain its backing
            // map or use a custom implementation, so take the same detached copy as before.
            final Map<String, V> replacement = loaded.getClass() == Properties.class ? loaded.values : new LinkedHashMap<>(loaded.values);

            synchronized (registrations) {
                // An unregister followed by a new load can reuse the same key while the file is being parsed.
                if (registrations.get(resource) == registration) {
                    properties.reset(replacement);
                    resource.setLastLoadTime(lastModified);
                    resource.recordRefreshSuccess();
                }
            }
        } catch (final Throwable e) { // NOSONAR - the scheduler isolates every failed reload.
            // A custom property map may throw an Error directly from put(). Apply
            // the same back-off as for a failure wrapped by a reflective setter.
            final long delay = resource.recordRefreshFailure(lastModified, MAX_REFRESH_BACKOFF_MILLIS);
            Logging.LOGGER.error(e, "Failed to refresh properties from file: {}. Next retry in {} ms", file.getAbsolutePath(), delay);
        }
    }

    @SuppressWarnings("unchecked")
    private static Properties<String, ?> readResource(final Resource resource) {
        try (InputStream input = IOUtil.newFileInputStream(resource.getFile())) {
            return resource.getType() == ResourceType.PROPERTIES ? load(input) : loadFromXml(input, (Class<Properties<String, Object>>) resource.targetClass);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T extends Properties<String, ?>> T loadRegistered(final Resource resource) {
        final Thread caller = Thread.currentThread();
        final Registration registration;
        final boolean first;

        synchronized (registrations) {
            final Registration existing = registrations.get(resource);
            first = existing == null;

            if (first) {
                registration = new Registration(resource);
                registrations.put(resource, registration);
            } else if (existing.loader == null) {
                return (T) existing.initial.join(); // Already complete, including when the file is temporarily missing.
            } else {
                // A setter may request another pending file. Follow the waiting threads while
                // holding the registry lock to catch direct recursion and cross-thread cycles.
                for (Registration dependency = existing; dependency != null && dependency.loader != null; dependency = waitingFor.get(dependency.loader)) {
                    if (dependency.loader == caller) {
                        throw new IllegalStateException("Circular auto-refresh dependency on " + resource.getFile());
                    }
                }

                registration = existing;
                waitingFor.put(caller, existing);
            }
        }

        if (!first) {
            try {
                return (T) registration.initial.join();
            } catch (final CompletionException e) {
                throw ExceptionUtil.toRuntimeException(e.getCause(), false, true);
            } finally {
                synchronized (registrations) {
                    waitingFor.remove(caller);
                }
            }
        }

        try {
            // Sample before reading so a change during parsing remains visible to the next poll.
            final long modified = resource.getFile().lastModified();
            final T loaded = (T) readResource(resource);
            resource.setLastLoadTime(modified);

            synchronized (registrations) {
                if (registrations.get(resource) == registration && refreshTaskFuture == null) {
                    refreshTaskFuture = RefreshScheduler.EXECUTOR.scheduleWithFixedDelay(PropertiesUtil::refreshRegistrations, REFRESH_PERIOD_MILLIS,
                            REFRESH_PERIOD_MILLIS, TimeUnit.MILLISECONDS);
                }

                registration.loader = null;
                registration.initial.complete(loaded);
            }
            return loaded;
        } catch (final Throwable failure) {
            synchronized (registrations) {
                registrations.remove(resource, registration);
                registration.loader = null;
                // Wrap unconditionally in a fresh CompletionException: CompletableFuture.join() rethrows a
                // CompletionException unwrapped, so if failure is itself a CompletionException (especially one
                // with a null cause), waiting callers unwrapping e.getCause() above would lose it or fail.
                registration.initial.completeExceptionally(new CompletionException(null, failure));
                stopRefreshTaskIfIdle();
            }
            throw failure;
        }
    }

    /**
     * Stops auto-refreshing the properties previously loaded from {@code source}, releasing the strong
     * references this class holds to that instance and - for the XML overloads - to its class.
     *
     * <p>Registered resources are held by a static map with no expiry, so without this call an
     * auto-refreshed {@code Properties} instance (and, through the registered target class, the class
     * loader that defined its type) stays reachable for the lifetime of the JVM. Applications that
     * redeploy, or that load configuration for short-lived components, should unregister when done. The
     * shared poll task is cancelled automatically once the last resource is unregistered; the scheduler's
     * idle daemon worker thread, once started, is not terminated.</p>
     *
     * <p>Stopping also removes pending registrations. A read already in progress may finish.
     * Its initial caller can still receive the loaded object, but a stopped registration
     * cannot publish a reload or start polling again.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, String> props = PropertiesUtil.load(configFile, true);
     * // ... later, when the configuration is no longer needed:
     * PropertiesUtil.stopAutoRefresh(configFile);
     * }</pre>
     *
     * @param source the file originally passed to {@code load(File, true)} or
     *        {@code loadFromXml(File, true, ...)}
     * @return {@code true} if at least one registration was removed
     * @throws IllegalArgumentException if {@code source} is {@code null}
     * @see #load(File, boolean)
     * @see #loadFromXml(File, boolean, Class)
     */
    public static boolean stopAutoRefresh(final File source) throws IllegalArgumentException {
        N.checkArgNotNull(source, cs.source);

        final String normalizedPath = normalizeFilePath(source).getPath();

        synchronized (registrations) {
            final boolean removed = registrations.keySet().removeIf(resource -> normalizedPath.equals(resource.getFilePath()));
            stopRefreshTaskIfIdle();
            return removed;
        }
    }

    /**
     * Stops auto-refreshing every registered resource. Intended for container shutdown, and for tests
     * that must not leak registrations into one another.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * PropertiesUtil.stopAllAutoRefresh();   // e.g. from ServletContextListener#contextDestroyed
     * }</pre>
     *
     * @return the number of registrations removed, including initial loads in progress
     * @see #stopAutoRefresh(File)
     */
    public static int stopAllAutoRefresh() {
        synchronized (registrations) {
            final int count = registrations.size();
            registrations.clear();
            stopRefreshTaskIfIdle();

            return count;
        }
    }

    /** Cancels the shared poll task once nothing is registered. The caller holds the registry monitor. */
    private static void stopRefreshTaskIfIdle() {
        if (registrations.isEmpty() && refreshTaskFuture != null) {
            refreshTaskFuture.cancel(false);
            refreshTaskFuture = null;
        }
    }

    private PropertiesUtil() {
        // Utility class - prevent instantiation
    }

    /**
     * Gets a list of common configuration paths where configuration files are typically located.
     * This method returns absolute paths to existing directories from the predefined list of
     * common configuration locations. The search includes Maven/Gradle build directories,
     * resources directories, and standard config/conf directories at both current and parent levels.
     *
     * <p>Each candidate is resolved twice: first relative to the location this class was loaded from,
     * then relative to the current working directory. Paths resolved by both passes therefore appear
     * twice in the returned list, and the list is ordered by search priority rather than alphabetically.
     * Directories that do not exist are skipped, so the result may be empty.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> paths = PropertiesUtil.getCommonConfigPaths();
     * for (String path : paths) {
     *     System.out.println("Config path: " + path);
     * }
     * }</pre>
     *
     * @return a list of absolute paths to existing configuration directories
     */
    public static List<String> getCommonConfigPaths() {
        final String currentLocation = getCurrentSourceCodeLocation().getAbsolutePath();

        if (Logging.LOGGER.isInfoEnabled()) {
            Logging.LOGGER.info("current source location: " + currentLocation);
        }

        final List<String> result = new ArrayList<>();
        addConfigPaths(result, currentLocation);
        addConfigPaths(result, null);
        return result;
    }

    private static void addConfigPaths(final List<String> result, final String root) {
        for (final String path : ConfigSearch.COMMON_PATHS) {
            final File file = new File(root, path);

            if (file.isDirectory()) {
                result.add(file.getAbsolutePath());
            }
        }
    }

    private static File getCurrentSourceCodeLocation() {
        final String classLocation = ClassUtil.getClassLocation(PropertiesUtil.class);

        if (Strings.isEmpty(classLocation)) {
            return new File(IOUtil.CURRENT_DIR);
        }

        File dir = new File(classLocation);

        if (dir.isFile()) {
            final File parentDir = dir.getParentFile();

            if (parentDir != null && parentDir.exists()) {
                dir = parentDir;
            }
        }

        final String path = dir.getAbsolutePath().replace('\\', '/');

        // if the class/library is loaded from local maven repository.
        if (path.contains("/.m2/repository/com/landawn/abacus-core/") || path.contains("/.m2/repository/com/landawn/abacus-common/")
                || path.contains("/.m2/repository/com/landawn/abacus-common-se/") || path.contains("/.m2/repository/com/landawn/abacus-common-se-jdk7/")) {
            return new File(IOUtil.CURRENT_DIR);
        }

        return dir;
    }

    /**
     * Formats a file path by replacing URL-encoded spaces ({@code %20}) with actual spaces.
     * If the original file does not exist but a file at the decoded path does exist,
     * the decoded {@link File} is returned; otherwise the original {@code file} is returned unchanged.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * File file = new File("/path/with%20spaces/file.xml");
     * File formatted = PropertiesUtil.formatPath(file);
     * // Returns File with path "/path/with spaces/file.xml" if that path exists
     * }</pre>
     *
     * @param file the file whose path should be decoded
     * @return a {@code File} with {@code %20} replaced by spaces if the decoded path exists;
     *         the original {@code file} otherwise
     * @throws IllegalArgumentException if {@code file} is {@code null}
     */
    public static File formatPath(final File file) throws IllegalArgumentException {
        N.checkArgNotNull(file, cs.file);

        if (file.getPath().contains("%20") && !file.exists()) {
            final String formattedPath = file.getAbsolutePath().replace("%20", " ");
            final File formattedFile = new File(formattedPath); //NOSONAR

            if (formattedFile.exists()) {
                return formattedFile;
            }
        }

        return file;
    }

    /**
     * Finds the directory with the specified configuration directory name.
     * The name is first tried as given (an absolute path, or a path relative to the working directory);
     * otherwise the directories returned by {@link #getCommonConfigPaths()} and then the working directory
     * are searched recursively. Only the file system is searched: class-path resources packaged inside a
     * JAR are not found.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * File configDir = PropertiesUtil.findDir("config");
     * if (configDir != null && configDir.isDirectory()) {
     *     // Directory found
     * }
     * }</pre>
     *
     * <p>Name comparison during the recursive search is <b>case-insensitive on every platform</b>, so
     * {@code "Config"} also matches a directory named {@code "config"} on Linux.</p>
     *
     * @param configDir the name of the configuration directory to find
     * @return the File object representing the found directory, or {@code null} if not found
     * @throws IllegalArgumentException if {@code configDir} is {@code null} or empty
     * @see #findFile(String)
     */
    @MayReturnNull
    public static File findDir(final String configDir) throws IllegalArgumentException {
        return findFile(configDir, true);
    }

    /**
     * Finds the file with the specified configuration file name.
     * The name is first tried as given (an absolute path, or a path relative to the working directory);
     * otherwise the directories returned by {@link #getCommonConfigPaths()} and then the working directory
     * are searched recursively. Only the file system is searched: class-path resources packaged inside a
     * JAR are not found.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * File configFile = PropertiesUtil.findFile("application.properties");
     * if (configFile != null && configFile.exists()) {
     *     // File found
     * }
     * }</pre>
     *
     * <p>Name comparison during the recursive search is <b>case-insensitive on every platform</b>, so
     * {@code "Application.Properties"} also matches {@code "application.properties"} on Linux.</p>
     *
     * @param configFileName the name of the configuration file to find
     * @return the File object representing the found file, or {@code null} if not found
     * @throws IllegalArgumentException if {@code configFileName} is {@code null} or empty
     * @see #findDir(String)
     * @see #findFileRelativeTo(File, String)
     */
    @MayReturnNull
    public static File findFile(final String configFileName) throws IllegalArgumentException {
        return findFile(configFileName, false);
    }

    private static File findFile(final String configFileName, final boolean isDir) throws IllegalArgumentException {
        if (Strings.isEmpty(configFileName)) {
            throw new IllegalArgumentException("target file name cannot be empty or null: " + configFileName);
        }

        if (Logging.LOGGER.isInfoEnabled()) {
            Logging.LOGGER.info("start to find file " + configFileName);
        }

        // find out the configuration file
        File configurationFile = new File(configFileName);

        if (configurationFile.exists()) {
            if (configurationFile.isDirectory() == isDir) {
                if (Logging.LOGGER.isInfoEnabled()) {
                    Logging.LOGGER.info("Found configuration file: " + configurationFile.getAbsolutePath());
                }

                return configurationFile;
            } else if (configurationFile.isAbsolute()) {
                // An exact absolute path exists but denotes the wrong kind of entry. Do not
                // return a regular file from findDir (or a directory from findFile), and do
                // not turn an absolute path into an unrelated recursive name search.
                return null;
            }
        }

        final String cacheKey = (isDir ? "D:" : "F:") + configFileName;
        final String cachedPath = ConfigSearch.pathCache.get(cacheKey);

        if (cachedPath != null) {
            final File file = new File(cachedPath);

            if (file.exists() && file.isDirectory() == isDir) {
                return file;
            } else {
                ConfigSearch.pathCache.remove(cacheKey, cachedPath);
            }
        }

        final ConfigSearch search = new ConfigSearch(configFileName, isDir);

        for (final String configPath : getCommonConfigPaths()) {
            configurationFile = search.findIn(new File(configPath));

            if (configurationFile != null && configurationFile.exists()) {
                ConfigSearch.cachePath(cacheKey, configurationFile.getAbsolutePath());

                return configurationFile;
            }
        }

        final File dir = new File(IOUtil.CURRENT_DIR);

        if (Logging.LOGGER.isInfoEnabled()) {
            Logging.LOGGER.info("start to find simplified file: '" + search.name + "' from source path: '" + dir.getAbsolutePath()
                    + "'. current folder identified by './' is: '" + IOUtil.CURRENT_DIR + "'.");
        }

        configurationFile = search.findIn(dir);

        if (configurationFile != null && configurationFile.exists()) {
            ConfigSearch.cachePath(cacheKey, configurationFile.getAbsolutePath());

            return configurationFile;
        }

        return null;
    }

    /**
     * Finds a file by searching from the directory of a source file.
     * For a relative target, the exact path under the source file's parent is checked first,
     * followed by recursive searching there, then working-directory and common configuration paths.
     * Existing absolute file targets are returned directly; existing absolute directories return {@code null}.
     * This method is useful for finding related configuration files that are referenced from within another configuration file.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * File mainConfig = new File("/app/config/main.xml");
     * File dbConfig = PropertiesUtil.findFileRelativeTo(mainConfig, "database.xml");
     * // First looks in /app/config/, then searches common paths
     * }</pre>
     *
     * @param sourceFile the source file whose directory will be used as the starting point
     * @param targetFileName the name of the file to find
     * @return the found file, or {@code null} if not found
     * @throws IllegalArgumentException if {@code targetFileName} is {@code null} or empty
     */
    @MayReturnNull
    public static File findFileRelativeTo(final File sourceFile, final String targetFileName) throws IllegalArgumentException {
        N.checkArgNotEmpty(targetFileName, cs.targetFileName);
        File targetFile = new File(targetFileName);

        if (targetFile.exists() && targetFile.isAbsolute()) {
            return targetFile.isFile() ? targetFile : null;
        }

        if (!targetFile.isAbsolute() && sourceFile != null && sourceFile.exists()) {
            final File parent = sourceFile.toPath().toAbsolutePath().normalize().toFile().getParentFile();
            final File exact = new File(parent, targetFileName);
            if (exact.isFile()) {
                return exact;
            }
            // Exact source-relative paths take precedence over recursive suffix matches and global fallbacks.
            final File relative = findFileInDir(targetFileName, parent, false);
            if (relative != null && relative.isFile()) {
                return relative;
            }
        }

        if (!targetFile.isFile()) {
            if (targetFile.isAbsolute() && sourceFile != null && sourceFile.exists()) {
                final File parent = sourceFile.toPath().toAbsolutePath().normalize().toFile().getParentFile();
                targetFile = findFileInDir(targetFileName, parent, false);
            }

            if (targetFile == null || !targetFile.isFile()) {
                return findFile(targetFileName);
            }
        }

        return targetFile;
    }

    /**
     * Finds a file or directory within a specified directory.
     * Each directory's direct entries are checked before its subdirectories are searched
     * in depth-first order. Directory aliases are followed once per canonical path.
     * A directory named {@code .cvs}, {@code .svn} or {@code .git} may itself match a directory
     * search. Its contents are skipped.
     * The file name can include a relative path which will be preserved during the search.
     * Existing directory names are matched literally, including any {@code %20} characters.
     * Name comparison is <b>case-insensitive on every platform</b>.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * File rootDir = new File("/app");
     * File configFile = PropertiesUtil.findFileInDir("config/database.xml", rootDir, false);
     * // Searches for database.xml in config subdirectories under /app
     * }</pre>
     *
     * @param configFileName the name of the file or directory to find (can include relative path)
     * @param directory the directory to search in
     * @param isDir {@code true} if searching for a directory, {@code false} for a file
     * @return the found file or directory, or {@code null} if not found
     * @throws IllegalArgumentException if the target file name is empty or null
     */
    @MayReturnNull
    public static File findFileInDir(final String configFileName, final File directory, final boolean isDir) throws IllegalArgumentException {
        if (Strings.isEmpty(configFileName)) {
            throw new IllegalArgumentException("target file name cannot be empty or null: " + configFileName);
        }

        return directory == null ? null : new ConfigSearch(configFileName, isDir).findIn(directory);
    }

    /**
     * One search, possibly spanning overlapping configuration roots. Visit one level at a time
     * so a direct match takes precedence over any match in a subdirectory.
     */
    private static final class ConfigSearch extends SimpleFileVisitor<Path> {
        private static final String CVS_NAME = ".cvs";
        private static final String SVN_NAME = ".svn";
        private static final String GIT_NAME = ".git";
        private static final List<String> COMMON_PATHS = List.of("./config", "./conf", "./classes", "./classes/config", "./classes/conf",
                "./target/classes/config", "./target/classes/conf", "./build/classes/config", "./build/classes/conf", "./bin/classes/config",
                "./bin/classes/conf", "./target/classes", "./build/classes", "./bin/classes", "./../config", "./../conf", "./../classes", "./../classes/config",
                "./../classes/conf", "./../target/classes/config", "./../target/classes/conf", "./../build/classes/config", "./../build/classes/conf",
                "./../bin/classes/config", "./../bin/classes/conf", "./../target/classes", "./../build/classes", "./../bin/classes", "./resources/config",
                "./resources/conf", "./resources", "./../resources/config", "./../resources/conf", "./../resources");
        private static final int MAX_CONFIG_FILE_PATH_POOL_SIZE = 4096;
        private static final Map<String, String> pathCache = new ConcurrentHashMap<>();

        static void cachePath(final String cacheKey, final String path) {
            if (pathCache.size() < MAX_CONFIG_FILE_PATH_POOL_SIZE || pathCache.containsKey(cacheKey)) {
                pathCache.put(cacheKey, path);
            }
        }

        private final String folderPrefix;
        private final String name;
        private final boolean findDirectory;
        private final Set<Path> visited = N.newHashSet();
        private final List<Path> pending = new ArrayList<>();
        private Path current;
        private boolean matchesPrefix;
        private File match;

        ConfigSearch(final String configFileName, final boolean directory) {
            final String path = normalizeSearchName(configFileName, directory);
            final int index = path.lastIndexOf(File.separatorChar);
            folderPrefix = index < 0 ? Strings.EMPTY : normalizeFolderPrefix(path.substring(0, index));
            name = path.substring(index + 1);
            findDirectory = directory;
        }

        File findIn(final File root) {
            match = null;
            pending.clear();
            final File startDirectory = formatPath(root);

            try {
                pending.add(startDirectory.toPath().toRealPath());
            } catch (final IOException e) {
                // Resolving ancestors can fail even if the requested directory itself is readable.
                pending.add(normalizeFilePath(startDirectory).toPath());
            }

            while (!pending.isEmpty()) {
                current = pending.removeLast();
                final String dirName = current.getFileName() == null ? Strings.EMPTY : current.getFileName().toString();

                if (!visited.add(current) || SVN_NAME.equals(dirName) || GIT_NAME.equals(dirName) || CVS_NAME.equals(dirName)) {
                    continue;
                }

                if (Logging.LOGGER.isInfoEnabled()) {
                    Logging.LOGGER.info("finding file [" + name + "] in directory [" + current + "] ...");
                }

                matchesPrefix = folderPrefix.isEmpty() || pathEndsWithFolderPrefix(current.toString(), folderPrefix);
                final int start = pending.size();

                try {
                    // At depth one, visitFile receives directories too. On Windows these attributes
                    // come from the directory listing, avoiding a separate lookup for every entry.
                    Files.walkFileTree(current, Set.of(), 1, this);
                } catch (final IOException e) {
                    // Keep looking in the other directories if this one cannot be read.
                    pending.subList(start, pending.size()).clear();
                    continue;
                }

                if (match != null) {
                    if (Logging.LOGGER.isInfoEnabled()) {
                        Logging.LOGGER.info("Found configuration file [" + match.getAbsolutePath() + "]");
                    }

                    return match;
                }

                // Push children in reverse encounter order for the same depth-first search as recursion.
                if (pending.size() - start > 1) {
                    Collections.reverse(pending.subList(start, pending.size()));
                }
            }

            return null;
        }

        @Override
        public FileVisitResult visitFile(final Path entry, final BasicFileAttributes attributes) {
            if (entry.equals(current)) {
                // walkFileTree reports a non-directory root as a file. It cannot match itself.
                return FileVisitResult.CONTINUE;
            }

            Path target = entry;
            boolean directory = attributes.isDirectory();

            // An ordinary entry is already under a resolved parent. Resolve only aliases, including
            // Windows reparse points, to avoid walking every ancestor again for every directory.
            if (attributes.isSymbolicLink() || attributes.isOther()) {
                try {
                    target = entry.toRealPath();
                    directory = Files.readAttributes(target, BasicFileAttributes.class).isDirectory();
                } catch (final IOException e) {
                    return FileVisitResult.CONTINUE;
                }
            }

            if (matchesPrefix && directory == findDirectory && entry.getFileName().toString().equalsIgnoreCase(name)) {
                match = entry.toFile();
                return FileVisitResult.TERMINATE;
            }

            if (directory) {
                pending.add(target);
            }

            return FileVisitResult.CONTINUE;
        }

        @Override
        public FileVisitResult visitFileFailed(final Path entry, final IOException error) {
            return FileVisitResult.CONTINUE;
        }
    }

    private static String normalizeSearchName(final String name, final boolean isDirectory) {
        final String path = name.trim().replace('\\', File.separatorChar).replace('/', File.separatorChar);
        int end = path.length();
        if (isDirectory) {
            while (end > 1 && path.charAt(end - 1) == File.separatorChar) {
                end--;
            }
        }

        return path.substring(0, end);
    }

    /**
     * Removes empty, {@code "."} and {@code ".."} path segments on segment boundaries while preserving
     * legitimate directory names such as {@code ".config"} or {@code "..foo"}.
     */
    private static String normalizeFolderPrefix(final String folderPrefix) {
        if (Strings.isEmpty(folderPrefix)) {
            return Strings.EMPTY;
        }

        final int len = folderPrefix.length();
        final StringBuilder sb = new StringBuilder(len);
        int segStart = 0;

        for (int i = 0; i <= len; i++) {
            if (i == len || folderPrefix.charAt(i) == File.separatorChar) {
                final int segLen = i - segStart;
                final boolean skip = segLen == 0 || (segLen == 1 && folderPrefix.charAt(segStart) == '.')
                        || (segLen == 2 && folderPrefix.charAt(segStart) == '.' && folderPrefix.charAt(segStart + 1) == '.');

                if (!skip) {
                    if (!sb.isEmpty()) {
                        sb.append(File.separatorChar);
                    }

                    sb.append(folderPrefix, segStart, i);
                }

                segStart = i + 1;
            }
        }

        return sb.toString();
    }

    /**
     * Tests a directory suffix on a path-segment boundary. For example, {@code config}
     * matches {@code /app/config} but not {@code /app/myconfig}.
     */
    private static boolean pathEndsWithFolderPrefix(final String path, final String folderPrefix) {
        final int prefixStart = path.length() - folderPrefix.length();

        if (prefixStart < 0 || !path.regionMatches(true, prefixStart, folderPrefix, 0, folderPrefix.length())) {
            return false;
        }

        return prefixStart == 0 || isPathSeparator(path.charAt(prefixStart - 1)) || isPathSeparator(folderPrefix.charAt(0));
    }

    private static boolean isPathSeparator(final char ch) {
        return ch == '/' || ch == '\\';
    }

    /**
     * Returns a stable absolute representation so path aliases and symbolic-link cycles do not
     * create duplicate resources or unbounded recursive searches.
     */
    private static File normalizeFilePath(final File file) {
        try {
            return file.getCanonicalFile();
        } catch (final IOException e) {
            return file.getAbsoluteFile().toPath().normalize().toFile();
        }
    }

    /**
     * Loads properties from the specified file.
     * The properties are loaded as key-value pairs of strings in the standard Java properties format
     * (key=value pairs, one per line, with support for comments starting with # or !).
     *
     * <p><b>Character encoding:</b> this byte-oriented overload reads the {@code .properties} wire
     * format, which is ISO-8859-1 with {@code \u005CuXXXX} escapes for every other character - the same
     * rule as {@link java.util.Properties#load(java.io.InputStream)}. Pair it with
     * {@link #store(Properties, String, File)} or {@link #store(Properties, String, OutputStream)}.
     * Text written through a {@code Writer} in another charset will <i>not</i> read back correctly
     * here; use {@link #load(Reader)} with that same charset instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, String> props = PropertiesUtil.load(new File("config.properties"));
     * String dbUrl = props.get("database.url");
     * }</pre>
     *
     * @param source the file from which to load the properties.
     * @return a Properties object containing the loaded properties.
     * @throws IllegalArgumentException if {@code source} is {@code null} or is a directory, or a property key or value contains a
     *         malformed Unicode escape
     * @throws UncheckedIOException if opening or reading the properties source file fails
     * @see #load(File, boolean)
     * @see #load(InputStream)
     * @see #load(Reader)
     */
    public static Properties<String, String> load(final File source) throws IllegalArgumentException, UncheckedIOException {
        return load(source, false);
    }

    /**
     * Loads properties from the specified file with an option for auto-refresh.
     * When auto-refresh is enabled, the returned instance is registered with a shared
     * background scheduler that reloads it whenever the source file's last-modified
     * timestamp advances. If a properties instance for the same file has already been
     * registered for auto-refresh, that same instance is returned instead of loading a new one.
     * Concurrent requests for the same resource share the initial load. Other files may load independently.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Properties that auto-update when file changes
     * Properties<String, String> props = PropertiesUtil.load(new File("config.properties"), true);
     * // Properties will be automatically refreshed when the file is modified
     * }</pre>
     *
     * @param source the file from which to load the properties.
     * @param autoRefresh if {@code true}, the properties will be automatically refreshed when the file is modified.
     *                    A background thread checks the file last modification time every second.
     * @return a Properties object containing the loaded properties.
     * @throws IllegalArgumentException if {@code source} is {@code null} or is a directory, or a property key or value contains a
     *         malformed Unicode escape
     * @throws UncheckedIOException if opening or reading the properties source file fails
     * @see #load(File)
     */
    public static Properties<String, String> load(final File source, final boolean autoRefresh) throws IllegalArgumentException, UncheckedIOException {
        N.checkArgNotNull(source, cs.source);

        if (autoRefresh) {
            return loadRegistered(new Resource(Properties.class, source, ResourceType.PROPERTIES));
        }

        try (InputStream is = IOUtil.newFileInputStream(source)) {
            return load(is);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Loads properties from the specified InputStream.
     * The stream should contain properties in the standard Java properties format
     * (key=value pairs, one per line, with support for comments starting with # or !).
     *
     * <p><b>Character encoding:</b> this byte-oriented overload reads the {@code .properties} wire
     * format, which is ISO-8859-1 with {@code \u005CuXXXX} escapes for every other character - the same
     * rule as {@link java.util.Properties#load(java.io.InputStream)}. Pair it with
     * {@link #store(Properties, String, File)} or {@link #store(Properties, String, OutputStream)}.
     * Text written through a {@code Writer} in another charset will <i>not</i> read back correctly
     * here; use {@link #load(Reader)} with that same charset instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("config.properties")) {
     *     Properties<String, String> props = PropertiesUtil.load(is);
     * }
     * }</pre>
     *
     * @param source the InputStream from which to load the properties; it is not closed by this method.
     * @return a Properties object containing the loaded properties.
     * @throws IllegalArgumentException if {@code source} is {@code null}, or a property key or value contains a malformed Unicode escape
     * @throws UncheckedIOException if reading properties from {@code source} fails
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public static Properties<String, String> load(final InputStream source) throws IllegalArgumentException, UncheckedIOException {
        N.checkArgNotNull(source, cs.source);

        final java.util.Properties tmp = new java.util.Properties();

        try {
            tmp.load(InternalUtil.checkedInput(source, false));
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }

        return new Properties<>(new LinkedHashMap<>((Map) tmp));
    }

    /**
     * Loads properties from the specified Reader.
     * The reader should provide properties in the standard Java properties format
     * (key=value pairs, one per line, with support for comments starting with # or !).
     *
     * <p><b>Character encoding:</b> this character-oriented overload consumes text already decoded by
     * the supplied {@code Reader} and applies no ISO-8859-1 rule of its own. Pair it with
     * {@link #store(Properties, String, Writer)} using the same charset.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Reader reader = new FileReader("config.properties")) {
     *     Properties<String, String> props = PropertiesUtil.load(reader);
     * }
     * }</pre>
     *
     * @param source the Reader from which to load the properties; it is not closed by this method.
     * @return a Properties object containing the loaded properties.
     * @throws IllegalArgumentException if {@code source} is {@code null}, or a property key or value contains a malformed Unicode escape
     * @throws UncheckedIOException if reading properties from {@code source} fails
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public static Properties<String, String> load(final Reader source) throws IllegalArgumentException, UncheckedIOException {
        N.checkArgNotNull(source, cs.source);

        final java.util.Properties tmp = new java.util.Properties();

        try {
            tmp.load(InternalUtil.checkedInput(source, false));
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }

        return new Properties<>(new LinkedHashMap<>((Map) tmp));
    }

    /**
     * Loads properties from the specified XML file.
     * The XML structure should have property names as element names and property values as element content.
     * An optional {@code type} attribute on an element specifies the data type to convert its text content to;
     * if absent, the value is kept as a (stripped) {@code String}. Elements with child elements are loaded
     * recursively into nested {@link Properties} instances. Duplicated sibling element names are not supported.
     * Element names are normalized by {@link Beans#normalizePropName(String)} to form the keys, so {@code <db_url>} is
     * read as {@code "dbUrl"}, {@code <ID>} as {@code "id"} and {@code <class>} as {@code "clazz"}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Object> props = PropertiesUtil.loadFromXml(new File("config.xml"));
     * String url = (String) props.get("url");
     * }</pre>
     *
     * @param source the XML file from which to load the properties.
     * @return a Properties object containing the loaded properties.
     * @throws IllegalArgumentException if {@code source} is {@code null} or is a directory
     * @throws ParsingException if the XML cannot be parsed, has no document element, or declares a disallowed or blank {@code type} on a text element
     * @throws UncheckedIOException if opening or reading the properties source file fails
     * @throws RuntimeException if the XML parser cannot be created, sibling element names collide after property-name
     *         normalization, or constructing, converting, or assigning a property value throws a runtime exception
     * @see #loadFromXml(File, boolean)
     * @see #loadFromXml(File, Class)
     */
    public static Properties<String, Object> loadFromXml(final File source)
            throws IllegalArgumentException, ParsingException, UncheckedIOException, RuntimeException {
        return loadFromXml(source, false);
    }

    /**
     * Loads properties from the specified XML file with an option for auto-refresh.
     * When auto-refresh is enabled, the returned instance is registered with a shared
     * background scheduler that reloads it whenever the source file's last-modified
     * timestamp advances. If a properties instance for the same file has already been
     * registered for auto-refresh, that same instance is returned instead of loading a new one.
     *
     * <p>Only the returned root instance keeps its identity across a reload. A reload replaces every nested
     * {@code Properties} value with a new instance, so do not cache a nested {@code Properties} obtained from
     * {@link Properties#get(Object)}; re-read it from the root instance after each refresh.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Auto-refreshing XML properties
     * Properties<String, Object> props = PropertiesUtil.loadFromXml(new File("config.xml"), true);
     * }</pre>
     *
     * @param source the XML file from which to load the properties.
     * @param autoRefresh if {@code true}, the properties will be automatically refreshed when the file is modified.
     *                    A background thread checks the file last modification time every second.
     * @return a Properties object containing the loaded properties.
     * @throws IllegalArgumentException if {@code source} is {@code null} or is a directory
     * @throws ParsingException if the XML cannot be parsed, has no document element, or declares a disallowed or blank {@code type} on a text element
     * @throws UncheckedIOException if opening or reading the properties source file fails
     * @throws RuntimeException if the XML parser cannot be created, sibling element names collide after property-name
     *         normalization, or constructing, converting, or assigning a property value throws a runtime exception
     * @see #loadFromXml(File)
     */
    public static Properties<String, Object> loadFromXml(final File source, final boolean autoRefresh)
            throws IllegalArgumentException, ParsingException, UncheckedIOException, RuntimeException {
        return loadFromXml(source, autoRefresh, Properties.class);
    }

    /**
     * Loads properties from the specified XML InputStream.
     * The XML structure should have property names as element names and property values as element content.
     * An optional {@code type} attribute on an element specifies the data type to convert its text content to;
     * if absent, the value is kept as a (stripped) {@code String}.
     * Element names are normalized by {@link Beans#normalizePropName(String)} to form the keys, so {@code <db_url>} is
     * read as {@code "dbUrl"}, {@code <ID>} as {@code "id"} and {@code <class>} as {@code "clazz"}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("config.xml")) {
     *     Properties<String, Object> props = PropertiesUtil.loadFromXml(is);
     * }
     * }</pre>
     *
     * @param source the InputStream from which to load the properties; it is not closed by this method.
     * @return a Properties object containing the loaded properties.
     * @throws IllegalArgumentException if {@code source} is {@code null}
     * @throws ParsingException if the XML cannot be parsed, has no document element, or declares a disallowed or blank {@code type} on a text element
     * @throws UncheckedIOException if reading properties from {@code source} fails
     * @throws RuntimeException if the XML parser cannot be created, sibling element names collide after property-name
     *         normalization, or constructing, converting, or assigning a property value throws a runtime exception
     * @see #loadFromXml(InputStream, Class)
     */
    public static Properties<String, Object> loadFromXml(final InputStream source)
            throws IllegalArgumentException, ParsingException, UncheckedIOException, RuntimeException {
        return loadFromXml(source, Properties.class);
    }

    /**
     * Loads properties from the specified XML Reader.
     * The XML structure should have property names as element names and property values as element content.
     * An optional {@code type} attribute on an element specifies the data type to convert its text content to;
     * if absent, the value is kept as a (stripped) {@code String}.
     * Element names are normalized by {@link Beans#normalizePropName(String)} to form the keys, so {@code <db_url>} is
     * read as {@code "dbUrl"}, {@code <ID>} as {@code "id"} and {@code <class>} as {@code "clazz"}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Reader reader = new FileReader("config.xml")) {
     *     Properties<String, Object> props = PropertiesUtil.loadFromXml(reader);
     * }
     * }</pre>
     *
     * @param source the Reader from which to load the properties; it is not closed by this method.
     * @return a Properties object containing the loaded properties.
     * @throws IllegalArgumentException if {@code source} is {@code null}
     * @throws ParsingException if the XML cannot be parsed, has no document element, or declares a disallowed or blank {@code type} on a text element
     * @throws UncheckedIOException if reading properties from {@code source} fails
     * @throws RuntimeException if the XML parser cannot be created, sibling element names collide after property-name
     *         normalization, or constructing, converting, or assigning a property value throws a runtime exception
     * @see #loadFromXml(Reader, Class)
     */
    public static Properties<String, Object> loadFromXml(final Reader source)
            throws IllegalArgumentException, ParsingException, UncheckedIOException, RuntimeException {
        return loadFromXml(source, Properties.class);
    }

    /**
     * Loads properties from the specified XML file into the target properties class.
     * This allows loading into custom Properties subclasses.
     * An optional {@code type} attribute on an element specifies the data type to convert its text content to;
     * if absent, the value is kept as a (stripped) {@code String}.
     * Element names are normalized by {@link Beans#normalizePropName(String)} to form the keys, so {@code <db_url>} is
     * read as {@code "dbUrl"}, {@code <ID>} as {@code "id"} and {@code <class>} as {@code "clazz"}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class Example {
     *     public static class MyProperties extends Properties<String, Object> {
     *         public MyProperties() {
     *         }
     *     }
     *
     *     MyProperties load() {
     *         return PropertiesUtil.loadFromXml(new File("config.xml"), MyProperties.class);
     *     }
     * }
     * }</pre>
     *
     * @param <T> the type of the target properties class, must extend Properties&lt;String, Object&gt;.
     * @param source the XML file from which to load the properties.
     * @param targetClass the class of the target properties; if {@code null}, defaults to {@link Properties}.
     * @return an instance of the target properties class containing the loaded properties.
     * @throws IllegalArgumentException if {@code source} is {@code null} or is a directory
     * @throws ParsingException if the XML cannot be parsed, has no document element, or declares a disallowed or blank {@code type} on a text element
     * @throws UncheckedIOException if opening or reading the properties source file fails
     * @throws RuntimeException if the XML parser cannot be created, sibling element names collide after property-name
     *         normalization, or constructing, converting, or assigning a property value throws a runtime exception
     * @see #loadFromXml(File)
     * @see #loadFromXml(File, boolean, Class)
     */
    public static <T extends Properties<String, Object>> T loadFromXml(final File source, final Class<? extends T> targetClass)
            throws IllegalArgumentException, ParsingException, UncheckedIOException, RuntimeException {
        return loadFromXml(source, false, targetClass);
    }

    /**
     * Loads properties from the specified XML file into the target properties class with an option for auto-refresh.
     * When auto-refresh is enabled, the returned instance is registered with a shared background
     * scheduler that reloads it whenever the source file's last-modified timestamp advances.
     * If a properties instance for the same file and target class has already been registered for
     * auto-refresh, that same instance is returned instead of loading a new one.
     * Concurrent requests for the same file and class share the initial load.
     * Constructors and setters must not recursively request that same registration.
     *
     * <p>Only the returned root instance keeps its identity across a reload. A reload replaces every nested
     * {@code Properties} value with a new instance, so do not cache a nested {@code Properties} obtained from
     * {@link Properties#get(Object)}. Read it from the root instance after each refresh.</p>
     *
     * <p>Store values used by custom accessors in the inherited map. The scheduler constructs a fresh
     * instance and publishes its map to the registered root. Separate fields on that root retain their
     * previous values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class Example {
     *     public static class DatabaseConfig extends Properties<String, Object> {
     *         public DatabaseConfig() {
     *         }
     *     }
     *
     *     DatabaseConfig load() {
     *         // The returned object auto-refreshes when the file changes.
     *         return PropertiesUtil.loadFromXml(new File("db-config.xml"), true, DatabaseConfig.class);
     *     }
     * }
     * }</pre>
     *
     * @param <T> the type of the target properties class, must extend Properties&lt;String, Object&gt;.
     * @param source the XML file from which to load the properties.
     * @param autoRefresh if {@code true}, the properties will be automatically refreshed when the file is modified.
     *                    A background thread checks the file last modification time every second.
     * @param targetClass the class of the target properties; if {@code null}, defaults to {@link Properties}.
     * @return an instance of the target properties class containing the loaded properties.
     * @throws IllegalArgumentException if {@code source} is {@code null} or is a directory
     * @throws ParsingException if the XML cannot be parsed, has no document element, or declares a disallowed or blank {@code type} on a text element
     * @throws UncheckedIOException if opening or reading the properties source file fails
     * @throws RuntimeException if the XML parser cannot be created, sibling element names collide after property-name
     *         normalization, or constructing, converting, or assigning a property value throws a runtime exception
     * @see #loadFromXml(File, Class)
     */
    public static <T extends Properties<String, Object>> T loadFromXml(final File source, final boolean autoRefresh, final Class<? extends T> targetClass)
            throws IllegalArgumentException, ParsingException, UncheckedIOException, RuntimeException {
        N.checkArgNotNull(source, cs.source);

        if (autoRefresh) {
            final Class<?> effectiveTargetClass = targetClass == null ? Properties.class : targetClass;
            return loadRegistered(new Resource(effectiveTargetClass, source, ResourceType.XML));
        }

        try (InputStream is = IOUtil.newFileInputStream(source)) {
            return loadFromXml(is, targetClass);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Loads properties from the specified XML InputStream into the target properties class.
     * This method parses the XML structure and creates an instance of the target class with the loaded properties.
     * An optional {@code type} attribute on an element specifies the data type to convert its text content to;
     * if absent, the value is kept as a (stripped) {@code String}.
     * Element names are normalized by {@link Beans#normalizePropName(String)} to form the keys, so {@code <db_url>} is
     * read as {@code "dbUrl"}, {@code <ID>} as {@code "id"} and {@code <class>} as {@code "clazz"}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class Example {
     *     public static class MyConfig extends Properties<String, Object> {
     *         public MyConfig() {
     *         }
     *     }
     *
     *     MyConfig load() throws IOException {
     *         try (InputStream is = new FileInputStream("config.xml")) {
     *             return PropertiesUtil.loadFromXml(is, MyConfig.class);
     *         }
     *     }
     * }
     * }</pre>
     *
     * @param <T> the type of the target properties class, must extend Properties&lt;String, Object&gt;.
     * @param source the InputStream from which to load the properties; it is not closed by this method.
     * @param targetClass the class of the target properties; if {@code null}, defaults to {@link Properties}.
     * @return an instance of the target properties class containing the loaded properties.
     * @throws IllegalArgumentException if {@code source} is {@code null}
     * @throws ParsingException if the XML cannot be parsed, has no document element, or declares a disallowed or blank {@code type} on a text element
     * @throws UncheckedIOException if reading properties from {@code source} fails
     * @throws RuntimeException if the XML parser cannot be created, sibling element names collide after property-name
     *         normalization, or constructing, converting, or assigning a property value throws a runtime exception
     * @see #loadFromXml(InputStream)
     */
    public static <T extends Properties<String, Object>> T loadFromXml(final InputStream source, final Class<? extends T> targetClass)
            throws IllegalArgumentException, ParsingException, UncheckedIOException, RuntimeException {
        N.checkArgNotNull(source, cs.source);

        return parseXmlProperties(new InputSource(InternalUtil.checkedInput(source, false)), targetClass);
    }

    /**
     * Loads properties from the specified XML Reader into the target properties class.
     * This method parses the XML structure and creates an instance of the target class with the loaded properties.
     * An optional {@code type} attribute on an element specifies the data type to convert its text content to;
     * if absent, the value is kept as a (stripped) {@code String}.
     * Element names are normalized by {@link Beans#normalizePropName(String)} to form the keys, so {@code <db_url>} is
     * read as {@code "dbUrl"}, {@code <ID>} as {@code "id"} and {@code <class>} as {@code "clazz"}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class Example {
     *     public static class AppConfig extends Properties<String, Object> {
     *         public AppConfig() {
     *         }
     *     }
     *
     *     AppConfig load() throws IOException {
     *         try (Reader reader = new FileReader("config.xml")) {
     *             return PropertiesUtil.loadFromXml(reader, AppConfig.class);
     *         }
     *     }
     * }
     * }</pre>
     *
     * @param <T> the type of the target properties class, must extend Properties&lt;String, Object&gt;.
     * @param source the Reader from which to load the properties; it is not closed by this method.
     * @param targetClass the class of the target properties; if {@code null}, defaults to {@link Properties}.
     * @return an instance of the target properties class containing the loaded properties.
     * @throws IllegalArgumentException if {@code source} is {@code null}
     * @throws ParsingException if the XML cannot be parsed, has no document element, or declares a disallowed or blank {@code type} on a text element
     * @throws UncheckedIOException if reading properties from {@code source} fails
     * @throws RuntimeException if the XML parser cannot be created, sibling element names collide after property-name
     *         normalization, or constructing, converting, or assigning a property value throws a runtime exception
     * @see #loadFromXml(Reader)
     */
    public static <T extends Properties<String, Object>> T loadFromXml(final Reader source, final Class<? extends T> targetClass)
            throws IllegalArgumentException, ParsingException, UncheckedIOException, RuntimeException {
        N.checkArgNotNull(source, cs.source);

        return parseXmlProperties(new InputSource(InternalUtil.checkedInput(source, false)), targetClass);
    }

    private static <T extends Properties<String, Object>> T parseXmlProperties(final InputSource source, final Class<? extends T> targetClass) {
        final DocumentBuilder docBuilder = XmlUtil.createContentParser();
        final Document doc;
        try {
            doc = docBuilder.parse(source);
        } catch (final SAXException e) {
            throw new ParsingException(e);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            XmlUtil.recycleContentParser(docBuilder);
        }

        final Node node = doc.getDocumentElement();

        if (node == null) {
            throw new ParsingException("No document element found in XML source");
        }

        return readXmlProperties(node, () -> newXmlProperties(targetClass));
    }

    // Validate all sibling groups before constructing a user-defined target or invoking any setters.
    @SuppressWarnings("unchecked")
    static <T extends Properties<String, Object>> T readXmlProperties(final Node source, final Supplier<T> factory) {
        validateXmlPropertyNames(source);

        final T root = factory.get();
        XmlLoader current = new XmlLoader(null, null, null, root, false, firstElement(source.getFirstChild()));

        while (current != null) {
            final Node element = current.next;
            if (element == null) {
                current.finish();
                current = current.parent;
                continue;
            }

            current.next = firstElement(element.getNextSibling());
            final String name = Beans.normalizePropNameUncached(element.getNodeName());
            final Method setter = getPropSetterForXml(current.properties.getClass(), name);
            final Node child = firstElement(element.getFirstChild());

            if (child == null) {
                current.assign(name, setter, readXmlText(element, setter));
            } else {
                // Owner decision 2026-11-28 (do not change): ignore the type attribute on an
                // element with children. Legacy files can carry a non-Properties type here.
                final Class<?> type = nestedPropertiesClass(setter);
                final Object existing = current.properties.get(name);
                final boolean reuse = type.isInstance(existing);
                final Properties<String, Object> nested = reuse ? (Properties<String, Object>) existing : newXmlProperties(type);
                current = new XmlLoader(current, name, setter, nested, reuse, child);
            }
        }

        return root;
    }

    private static Class<?> nestedPropertiesClass(final Method setter) {
        if (setter != null) {
            final Class<?> parameterType = setter.getParameterTypes()[0];
            if (Properties.class.isAssignableFrom(parameterType)) {
                return parameterType;
            }
        }

        return Properties.class;
    }

    @SuppressWarnings("unchecked")
    private static <T extends Properties<String, Object>> T newXmlProperties(final Class<?> type) {
        return (T) (type == null || type == Properties.class ? new Properties<String, Object>() : N.newInstance(type));
    }

    private static Object readXmlText(final Node element, final Method setter) {
        final String attribute = XmlUtil.getAttribute(element, TYPE);
        if (attribute == null) {
            return Strings.strip(XmlUtil.getTextContent(element));
        }

        if (PROPERTIES_TYPE_ATTR.equals(Strings.strip(attribute))) {
            // Empty nested properties have no element children. The marker distinguishes
            // them from empty strings, including for generated subclass setters.
            return newXmlProperties(nestedPropertiesClass(setter));
        }

        final Type<?> type = XmlUtil.getAttributeType(element);
        if (type == null) {
            throw new ParsingException("XML type attribute is not allowed: " + attribute.strip());
        }

        return type.valueOf(Strings.strip(XmlUtil.getTextContent(element)));
    }

    /** One unfinished nested element. Assign it to its parent only after all children have been populated. */
    private static final class XmlLoader {
        // Resolve each class once. Case-insensitive lookup can remove a different,
        // newly loaded key (e.g. removeApiKey for a stale "apikey").
        private static final ClassValue<Map<String, Method>> REMOVERS = new ClassValue<>() {
            @Override
            protected Map<String, Method> computeValue(final Class<?> type) {
                if (type == Properties.class) {
                    return Map.of();
                }
                final Map<String, Method> result = N.newHashMap();
                for (final Method method : type.getMethods()) {
                    if (method.getParameterCount() == 0 && method.getName().startsWith("remove") && !Modifier.isStatic(method.getModifiers())) {
                        result.put(method.getName(), method);
                    }
                }
                return result;
            }
        };

        final XmlLoader parent;
        final String name;
        final Method setter;
        final Properties<String, Object> properties;
        final Set<String> observed;
        Node next;

        XmlLoader(final XmlLoader parent, final String name, final Method setter, final Properties<String, Object> properties, final boolean reuse,
                final Node next) {
            this.parent = parent;
            this.name = name;
            this.setter = setter;
            this.properties = properties;
            observed = reuse ? N.newHashSet() : null;
            this.next = next;
        }

        void assign(final String key, final Method method, final Object value) {
            if (observed != null) {
                observed.add(key);
            }

            if ((value instanceof Collection || value instanceof Map && !(value instanceof Properties))
                    && replaceContainerContents(properties.get(key), value)) {
                return;
            }

            if (method == null) {
                properties.set(key, value);
            } else {
                // Calling toString() on an already loaded child can traverse the entire
                // subtree again at every level or invoke an unrelated user override.
                final Class<?> parameterType = method.getParameterTypes()[0];
                if (Properties.class.isAssignableFrom(parameterType) && !(value instanceof Properties)
                        && (value == null || Strings.isEmpty(value.toString()))) {
                    Beans.setPropValue(properties, method, newXmlProperties(parameterType));
                } else {
                    Beans.setPropValue(properties, method, value);
                }
            }
        }

        private Map<String, Method> unusedRemovers() {
            final Map<String, Method> declared = REMOVERS.get(properties.getClass());
            if (declared.isEmpty()) {
                return declared;
            }

            // Even an exact method name may belong to a different, newly loaded key:
            // "apiKey" and "ApiKey" both use removeApiKey. Only the stale map entry should go.
            final Map<String, Method> result = N.newHashMap(declared);
            for (final String key : observed) {
                result.remove("remove" + Strings.capitalize(key));
                if (result.isEmpty()) {
                    break;
                }
            }
            return result;
        }

        private void removeStaleEntries() {
            if (properties.getClass() == Properties.class && properties.values.getClass() == LinkedHashMap.class) {
                properties.keySet().retainAll(observed);
                return;
            }

            Map<String, Method> available = null;
            for (final String key : new ArrayList<>(properties.keySet())) {
                if (observed.contains(key)) {
                    continue;
                }

                if (available == null) {
                    available = unusedRemovers();
                }
                final Method remove = available.isEmpty() || Strings.isEmpty(key) ? null : available.remove("remove" + Strings.capitalize(key));
                if (remove != null && remove.canAccess(properties)) {
                    ClassUtil.invokeMethod(properties, remove);
                    if (!properties.containsKey(key)) {
                        continue;
                    }
                }
                properties.remove(key);
            }
        }

        void finish() {
            // A subclass constructor may have pre-populated an existing child. Drop its
            // stale keys without deleting constructor defaults on freshly created targets.
            if (observed != null) {
                removeStaleEntries();
            }

            if (parent != null) {
                parent.assign(name, setter, properties);
            }
        }
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    private static boolean replaceContainerContents(final Object old, final Object value) {
        if (old == null || old == value || old.getClass() != value.getClass() || old instanceof Immutable) {
            return false;
        }

        try {
            if (old instanceof Collection collection) {
                collection.clear();
                collection.addAll((Collection) value);
                return true;
            } else if (old instanceof Map map) {
                map.clear();
                map.putAll((Map) value);
                return true;
            }
        } catch (final UnsupportedOperationException e) {
            // Unmodifiable JDK containers are replaced through the normal setter path.
        }

        return false;
    }

    private static Method getPropSetterForXml(final Class<?> targetClass, final String propName) {
        if (targetClass == Properties.class) {
            return null;
        }

        return Beans.isBeanClass(targetClass) ? Beans.getPropSetter(targetClass, propName) : Beans.getPropSetters(targetClass).get(propName);
    }

    /**
     * Stores the specified properties to the given file with optional comments.
     * The properties are written in the standard Java properties format. Non-string keys and values
     * are converted with {@link String#valueOf(Object)}; null keys or values are rejected because the
     * standard {@link java.util.Properties} representation does not support them.
     *
     * <p><b>Character encoding:</b> this byte-oriented overload writes the {@code .properties} wire
     * format - ISO-8859-1 with {@code \u005CuXXXX} escapes for every other character - so any character
     * survives a round trip through {@link #load(File)} / {@link #load(InputStream)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, String> props = new Properties<>();
     * props.put("name", "John");
     * props.put("age", "30");
     * PropertiesUtil.store(props, "User configuration", new File("user.properties"));
     * }</pre>
     *
     * @param properties the properties to store.
     * @param comments the comments to include as a leading comment line in the stored file; may be {@code null} for no comment.
     * @param output the file to which the properties will be stored. The file is created if it does not already exist.
     * @throws IllegalArgumentException if {@code properties} or {@code output} is {@code null},
     *         two keys have the same string representation, or {@code output} is a directory.
     *         The file is unchanged on these validation failures.
     * @throws NullPointerException if any key or value is {@code null}; the output file is neither created nor modified
     * @throws UncheckedIOException if opening, writing, flushing, or closing the properties output file fails
     * @see #store(Properties, String, OutputStream)
     * @see #store(Properties, String, Writer)
     */
    public static void store(final Properties<?, ?> properties, final String comments, final File output)
            throws IllegalArgumentException, NullPointerException, UncheckedIOException {
        N.checkArgNotNull(properties, cs.properties);
        N.checkArgNotNull(output, cs.output);

        // Convert and check keys before opening the file, which would truncate its previous contents.
        final java.util.Properties tmp = toJavaProperties(properties);

        try {
            IOUtil.createNewFileIfNotExists(output);

            try (OutputStream os = IOUtil.newFileOutputStream(output)) {
                tmp.store(os, comments);
            }
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Stores the specified properties to the given OutputStream with optional comments.
     * Non-string keys and values are converted with {@link String#valueOf(Object)}.
     *
     * <p><b>Character encoding:</b> this byte-oriented overload writes the {@code .properties} wire
     * format - ISO-8859-1 with {@code \u005CuXXXX} escapes for every other character - so any character
     * survives a round trip through {@link #load(File)} / {@link #load(InputStream)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, String> properties = new Properties<>();
     * properties.put("mode", "production");
     * try (OutputStream os = new FileOutputStream("config.properties")) {
     *     PropertiesUtil.store(properties, "Configuration", os);
     * }
     * }</pre>
     *
     * @param properties the properties to store.
     * @param comments the comments to include as a leading comment line in the stored output; may be {@code null} for no comment.
     * @param output the OutputStream to which the properties will be stored. The stream is flushed but not closed.
     * @throws IllegalArgumentException if {@code properties} or {@code output} is {@code null},
     *         or two keys have the same string representation
     * @throws NullPointerException if any key or value is {@code null}
     * @throws UncheckedIOException if writing or flushing properties to {@code output} fails
     */
    public static void store(final Properties<?, ?> properties, final String comments, final OutputStream output)
            throws IllegalArgumentException, NullPointerException, UncheckedIOException {
        N.checkArgNotNull(properties, cs.properties);
        N.checkArgNotNull(output, cs.output);
        final java.util.Properties tmp = toJavaProperties(properties);

        try {
            tmp.store(InternalUtil.checkedOutput(output), comments);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Stores the specified properties to the given Writer with optional comments.
     * Non-string keys and values are converted with {@link String#valueOf(Object)}.
     *
     * <p><b>Character encoding:</b> this character-oriented overload writes non-ASCII characters in keys
     * and values without {@code \u005CuXXXX} escaping, in whatever charset the supplied {@code Writer} encodes to -
     * the same rule as {@link java.util.Properties#store(java.io.Writer, String)}. Read it back with
     * {@link #load(Reader)} using that same charset: {@link #load(File)} and {@link #load(InputStream)}
     * decode ISO-8859-1 and would mis-decode it. Normal properties-format escaping still applies to
     * separators and control characters. The writer's encoder determines whether an unrepresentable
     * character is replaced or rejected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, String> properties = new Properties<>();
     * properties.put("mode", "production");
     * try (Writer writer = new FileWriter("config.properties")) {
     *     PropertiesUtil.store(properties, "Configuration", writer);
     * }
     * }</pre>
     *
     * @param properties the properties to store.
     * @param comments the comments to include as a leading comment line in the stored output; may be {@code null} for no comment.
     * @param output the Writer to which the properties will be stored. The writer is flushed but not closed.
     * @throws IllegalArgumentException if {@code properties} or {@code output} is {@code null},
     *         or two keys have the same string representation
     * @throws NullPointerException if any key or value is {@code null}
     * @throws UncheckedIOException if writing or flushing properties to {@code output} fails
     */
    public static void store(final Properties<?, ?> properties, final String comments, final Writer output)
            throws IllegalArgumentException, NullPointerException, UncheckedIOException {
        N.checkArgNotNull(properties, cs.properties);
        N.checkArgNotNull(output, cs.output);
        final java.util.Properties tmp = toJavaProperties(properties);

        try {
            tmp.store(InternalUtil.checkedOutput(output), comments);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static java.util.Properties toJavaProperties(final Properties<?, ?> properties) {
        final java.util.Properties result = new java.util.Properties();

        for (final Map.Entry<?, ?> entry : properties.entrySet()) {
            final String name = Objects.requireNonNull(entry.getKey(), "property key").toString();
            final Object value = Objects.requireNonNull(entry.getValue(), () -> "property value for key: " + name);
            if (result.setProperty(name, String.valueOf(value)) != null) {
                throw new IllegalArgumentException("Multiple property keys have the same string representation: " + name);
            }
        }

        return result;
    }

    /**
     * Stores the specified properties to the given XML file.
     * The properties are written in XML format with the specified root element name.
     * Each non-null mapping is written under its own key; in particular, keys such as
     * {@code item} and {@code itemList} remain distinct. Null-valued mappings are omitted.
     * Type information is required to reconstruct non-string scalar and collection values
     * when the XML is loaded again.
     *
     * <p><b>Round-trip caveats.</b> {@link #loadFromXml(File)} and its siblings strip leading and trailing
     * whitespace from every text value, so a value of {@code "  v  "} is read back as {@code "v"}. An empty
     * nested {@code Properties} element, including one produced for a subclass with only null-valued mappings,
     * keeps its structural type only with {@code writeTypeInfo} {@code true}, which marks it {@code type="Properties"}.
     * Loading without a typed target reconstructs a base {@code Properties}. Written without type information,
     * the empty element is {@code <name></name>}, which no longer
     * differs from an empty text value and loads as an empty {@code String}.
     * Keys are written verbatim but read back normalized by {@link Beans#normalizePropName(String)}, so a key
     * such as {@code "user_name"} or {@code "MAX_SIZE"} comes back as {@code "userName"} or {@code "maxSize"}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Object> props = new Properties<>();
     * props.put("url", "jdbc:mysql://localhost/mydb");
     * props.put("user", "admin");
     * PropertiesUtil.storeToXml(props, "configuration", true, new File("config.xml"));
     * }</pre>
     *
     * @param properties the properties to store. Each entry key becomes an XML element name nested under the root element.
     * @param rootElementName the name of the root element in the XML.
     * @param writeTypeInfo if {@code true}, type information will be written as attributes in the XML.
     *                      For example: {@code <port type="int">8080</port>} or {@code <enabled type="boolean">true</enabled>}.
     *                      When {@code false}, type attributes are omitted; nested properties still use nested elements.
     * @param output the file to which the properties will be stored, encoded as UTF-8. The file is created if it does not already exist.
     * @throws IllegalArgumentException if {@code properties} or {@code output} is {@code null}, the root name
     *         or an emitted key is not a usable namespace-free XML element name, sibling names collide
     *         after {@link Beans#normalizePropName(String)} normalization, nested properties form a cycle,
     *         a built-in string or character value contains text forbidden by XML 1.0,
     *         or {@code writeTypeInfo} is {@code true} and a value has a
     *         type the loader would not accept. These conditions are checked before anything is written. Also thrown
     *         if {@code output} is a directory.
     * @throws IllegalStateException if no DOM implementation is available for validating XML element names
     * @throws NullPointerException if a key for a non-null value is {@code null}
     * @throws UncheckedIOException if opening, writing, flushing, or closing the properties output file fails
     * @see #storeToXml(Properties, String, boolean, OutputStream)
     * @see #storeToXml(Properties, String, boolean, Writer)
     * @see #loadFromXml(File)
     */
    public static void storeToXml(final Properties<?, ?> properties, final String rootElementName, final boolean writeTypeInfo, final File output)
            throws IllegalArgumentException, IllegalStateException, NullPointerException, UncheckedIOException {
        N.checkArgNotNull(properties, cs.properties);
        N.checkArgNotNull(output, cs.output);
        final XmlGroup root = prepareXml(properties, rootElementName, writeTypeInfo, null);

        try {
            IOUtil.createNewFileIfNotExists(output);

            try (OutputStream os = IOUtil.newFileOutputStream(output);
                 Writer writer = IOUtil.newOutputStreamWriter(os, Charsets.UTF_8)) {
                storeToXmlInternal(root, rootElementName, Charsets.UTF_8.name(), writer);
            }
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Stores the specified properties to the given XML OutputStream.
     * Each non-null mapping is written under its own key nested inside the root element;
     * null-valued mappings are omitted.
     *
     * <p><b>Round-trip caveats.</b> {@link #loadFromXml(File)} and its siblings strip leading and trailing
     * whitespace from every text value, so a value of {@code "  v  "} is read back as {@code "v"}. An empty
     * nested {@code Properties} element, including one produced for a subclass with only null-valued mappings,
     * keeps its structural type only with {@code writeTypeInfo} {@code true}, which marks it {@code type="Properties"}.
     * Loading without a typed target reconstructs a base {@code Properties}. Written without type information,
     * the empty element is {@code <name></name>}, which no longer
     * differs from an empty text value and loads as an empty {@code String}.
     * Keys are written verbatim but read back normalized by {@link Beans#normalizePropName(String)}, so a key
     * such as {@code "user_name"} or {@code "MAX_SIZE"} comes back as {@code "userName"} or {@code "maxSize"}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Object> properties = new Properties<>();
     * properties.put("theme", "dark");
     * try (OutputStream os = new FileOutputStream("config.xml")) {
     *     PropertiesUtil.storeToXml(properties, "settings", false, os);
     * }
     * }</pre>
     *
     * @param properties the properties to store.
     * @param rootElementName the name of the root element in the XML.
     * @param writeTypeInfo if {@code true}, type information will be written as attributes in the XML.
     *                      For example: {@code <port type="int">8080</port>} or {@code <enabled type="boolean">true</enabled>}.
     *                      When {@code false}, type attributes are omitted; nested properties still use nested elements.
     * @param output the OutputStream to which the properties will be stored, encoded as UTF-8. The stream is flushed but not closed.
     * @throws IllegalArgumentException if {@code properties} or {@code output} is {@code null}, the root name
     *         or an emitted key is not a usable namespace-free XML element name, sibling names collide
     *         after {@link Beans#normalizePropName(String)} normalization, nested properties form a cycle,
     *         a built-in string or character value contains text forbidden by XML 1.0,
     *         or {@code writeTypeInfo} is {@code true} and a value has a
     *         type the loader would not accept. These conditions are checked before anything is written.
     * @throws IllegalStateException if no DOM implementation is available for validating XML element names
     * @throws NullPointerException if a key for a non-null value is {@code null}
     * @throws UncheckedIOException if writing or flushing properties to {@code output} fails
     * @see #storeToXml(Properties, String, boolean, File)
     * @see #loadFromXml(InputStream)
     */
    public static void storeToXml(final Properties<?, ?> properties, final String rootElementName, final boolean writeTypeInfo, final OutputStream output)
            throws IllegalArgumentException, IllegalStateException, NullPointerException, UncheckedIOException {
        N.checkArgNotNull(properties, cs.properties);
        N.checkArgNotNull(output, cs.output);
        final XmlGroup root = prepareXml(properties, rootElementName, writeTypeInfo, null);
        storeToXmlInternal(root, rootElementName, Charsets.UTF_8.name(), IOUtil.newOutputStreamWriter(InternalUtil.checkedOutput(output), Charsets.UTF_8));
    }

    /**
     * Stores the specified properties to the given XML Writer.
     * Each non-null mapping is written under its own key nested inside the root element;
     * null-valued mappings are omitted.
     *
     * <p><b>Round-trip caveats.</b> {@link #loadFromXml(File)} and its siblings strip leading and trailing
     * whitespace from every text value, so a value of {@code "  v  "} is read back as {@code "v"}. An empty
     * nested {@code Properties} element, including one produced for a subclass with only null-valued mappings,
     * keeps its structural type only with {@code writeTypeInfo} {@code true}, which marks it {@code type="Properties"}.
     * Loading without a typed target reconstructs a base {@code Properties}. Written without type information,
     * the empty element is {@code <name></name>}, which no longer
     * differs from an empty text value and loads as an empty {@code String}.
     * Keys are written verbatim but read back normalized by {@link Beans#normalizePropName(String)}, so a key
     * such as {@code "user_name"} or {@code "MAX_SIZE"} comes back as {@code "userName"} or {@code "maxSize"}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Object> properties = new Properties<>();
     * properties.put("port", 8080);
     * try (Writer writer = new FileWriter("config.xml")) {
     *     PropertiesUtil.storeToXml(properties, "config", true, writer);
     * }
     * }</pre>
     *
     * <p>The declaration uses the charset of an {@link OutputStreamWriter} supplied directly
     * (including a {@link java.io.FileWriter}). In text and attribute values, characters the
     * charset cannot preserve are written as numeric character references, including ASCII
     * characters absent from some legacy encodings. XML syntax and element names must be
     * representable in the charset. Other writers do not expose a charset, so their
     * declaration defaults to UTF-8. If such a writer encodes bytes, configure it for UTF-8.</p>
     *
     * @param properties the properties to store.
     * @param rootElementName the name of the root element in the XML.
     * @param writeTypeInfo if {@code true}, type information will be written as attributes in the XML.
     *                      For example: {@code <port type="int">8080</port>} or {@code <enabled type="boolean">true</enabled>}.
     *                      When {@code false}, type attributes are omitted; nested properties still use nested elements.
     * @param output the Writer to which the properties will be stored. The writer is flushed but not closed.
     * @throws IllegalArgumentException if {@code properties} or {@code output} is {@code null}, the destination charset
     *         cannot represent XML syntax, the root name or an emitted key is not a usable namespace-free XML element
     *         name in the destination charset, sibling names collide
     *         after {@link Beans#normalizePropName(String)} normalization, nested properties form a cycle,
     *         a built-in string or character value contains text forbidden by XML 1.0,
     *         or {@code writeTypeInfo} is {@code true} and a value has a
     *         type the loader would not accept. These conditions are checked before anything is written.
     * @throws IllegalStateException if no DOM implementation is available for validating XML element names
     * @throws NullPointerException if a key for a non-null value is {@code null}
     * @throws UncheckedIOException if writing or flushing properties to {@code output} fails
     * @see #storeToXml(Properties, String, boolean, File)
     * @see #loadFromXml(Reader)
     */
    public static void storeToXml(final Properties<?, ?> properties, final String rootElementName, final boolean writeTypeInfo, final Writer output)
            throws IllegalArgumentException, IllegalStateException, NullPointerException, UncheckedIOException {
        N.checkArgNotNull(properties, cs.properties);
        N.checkArgNotNull(output, cs.output);
        final String encoding = output instanceof OutputStreamWriter writer ? writer.getEncoding() : null;
        // OutputStreamWriter may expose a historical alias such as "UnicodeLittleUnmarked".
        final Charset charset = encoding == null ? Charsets.UTF_8 : Charset.forName(encoding);
        final XmlEncodingWriter encoder = charset == Charsets.UTF_8 || charset.contains(Charsets.UTF_8) ? null : new XmlEncodingWriter(output, charset);
        final XmlGroup root = prepareXml(properties, rootElementName, writeTypeInfo, encoder);
        storeToXmlInternal(root, rootElementName, charset.name(), encoder == null ? output : encoder);
    }

    /**
     * Lazily created scratch {@link Document} used only to validate element names.
     *
     * <p>A fresh {@code DocumentBuilderFactory.newInstance()} plus builder plus document used to be
     * constructed on <i>every</i> {@code storeToXml} call, and {@code newInstance()} alone performs
     * service-loader discovery. One document is enough: nothing is ever appended to it. DOM nodes are
     * not thread-safe, so all use of it goes through {@link #validateXmlElementName} under
     * {@link #nameValidationLock}.</p>
     */
    private static Document nameValidationDocument;

    /** Guards {@link #nameValidationDocument}, which is a shared, non-thread-safe DOM object. */
    private static final Object nameValidationLock = new Object();

    // OutputStreamWriter normally replaces unrepresentable text with '?'. Insert references
    // after XML escaping so each ampersand stays literal. Names, which cannot contain
    // references, are validated against the same charset before the first write.
    private static final class XmlEncodingWriter extends Writer {
        private final Writer destination;
        private final Charset charset;
        private final char literalLimit;
        private Mappings mappings;
        private char[] buffer;
        private char high;

        XmlEncodingWriter(final Writer destination, final Charset charset) {
            this.destination = destination;
            this.charset = charset;
            // Some legacy charsets lose even printable ASCII, e.g. IBM864 maps '%' to U+066A on decode.
            literalLimit = charset == Charsets.ISO_8859_1 ? '\u00ff' : charset.contains(Charsets.US_ASCII) ? '\u007f' : 0;
        }

        private boolean preserves(final int codePoint) {
            if (codePoint <= literalLimit) {
                return true;
            }

            if (charset == Charsets.ISO_8859_1 || charset == Charsets.US_ASCII) {
                return false;
            }

            if (mappings == null) {
                mappings = new Mappings(charset);
            }

            return mappings.preserves(codePoint);
        }

        // canEncode alone misses ambiguous mappings, e.g. Shift_JIS maps yen to
        // backslash. Check the round trip using fixed buffers only for legacy encodings.
        private static final class Mappings {
            private final CharsetEncoder encoder;
            private final CharsetDecoder decoder;
            private final CharBuffer chars = CharBuffer.allocate(2);
            private final CharBuffer decoded = CharBuffer.allocate(2);
            private final ByteBuffer bytes;
            private final int[] recent = new int[64];

            Mappings(final Charset charset) {
                encoder = charset.newEncoder();
                decoder = charset.newDecoder();
                bytes = ByteBuffer.allocate((int) Math.ceil(2 * encoder.maxBytesPerChar()));
            }

            boolean preserves(final int codePoint) {
                // For repeated symbols store the code point itself on success and its negative on failure.
                final int slot = codePoint & (recent.length - 1);
                if (Math.abs(recent[slot]) != codePoint) {
                    chars.clear().limit(Character.toChars(codePoint, chars.array(), 0));
                    final boolean exact = encoder.reset().encode(chars, bytes.clear(), true).isUnderflow() && encoder.flush(bytes).isUnderflow()
                            && decoder.reset().decode(bytes.flip(), decoded.clear(), true).isUnderflow() && decoder.flush(decoded).isUnderflow()
                            && chars.rewind().equals(decoded.flip());
                    recent[slot] = exact ? codePoint : -codePoint;
                }

                return recent[slot] > 0;
            }
        }

        @Override
        public void write(final char[] chars, final int offset, final int length) throws IOException {
            final int end = offset + length;
            if (high == 0) {
                // Ordinary short documents reach this method as one array. Preserve the
                // direct write when all characters have an unambiguous representation.
                int i = offset;
                while (i < end && chars[i] <= literalLimit) {
                    i++;
                }
                if (i == end) {
                    destination.write(chars, offset, length);
                    return;
                }
            }

            encode(CharBuffer.wrap(chars), offset, end);
        }

        @Override
        public void write(final String str, final int offset, final int length) throws IOException {
            encode(str, offset, offset + length);
        }

        private void encode(final CharSequence text, final int start, final int end) throws IOException {
            if (buffer == null) {
                buffer = new char[2048];
            }

            int used = 0;
            for (int i = start; i < end; i++) {
                // Even the largest character reference (&#x10ffff;) fits in ten characters.
                if (used > buffer.length - 10) {
                    destination.write(buffer, 0, used);
                    used = 0;
                }

                final char ch = text.charAt(i);
                if (ch <= literalLimit && high == 0) {
                    buffer[used++] = ch;
                    continue;
                }

                final int codePoint;
                if (high != 0) {
                    if (!Character.isLowSurrogate(ch)) {
                        throw new MalformedInputException(1);
                    }
                    codePoint = Character.toCodePoint(high, ch);
                    high = 0;
                } else if (Character.isHighSurrogate(ch)) {
                    // The serializer can split a supplementary character across writes.
                    high = ch;
                    continue;
                } else if (Character.isLowSurrogate(ch)) {
                    throw new MalformedInputException(1);
                } else {
                    codePoint = ch;
                }

                if (preserves(codePoint)) {
                    used += Character.toChars(codePoint, buffer, used);
                } else {
                    buffer[used++] = '&';
                    buffer[used++] = '#';
                    buffer[used++] = 'x';
                    for (int shift = codePoint > 0xffff ? 20 : 12; shift >= 0; shift -= 4) {
                        buffer[used++] = Character.forDigit(codePoint >>> shift & 15, 16);
                    }
                    buffer[used++] = ';';
                }
            }

            if (used > 0) {
                destination.write(buffer, 0, used);
            }
        }

        @Override
        public void flush() throws IOException {
            destination.flush();
        }

        @Override
        public void close() throws IOException {
            flush();
        }
    }

    // Snapshot just the checked name, value and serializer. A single-child chain should not
    // require a resizable list or an iterator at every level when it is emitted.
    private static final class XmlEntry {
        final String name;
        final Object value;
        // A nested group or prevalidated literal string needs no further serializer.
        final Type<Object> type;
        final String attribute;
        XmlEntry next;

        XmlEntry(final String name, final Object value, final Type<Object> type, final String attribute) {
            this.name = name;
            this.value = value;
            this.type = type;
            this.attribute = attribute;
        }
    }

    private static final class XmlGroup {
        XmlEntry first;
        XmlEntry last;
        boolean marker;
        boolean complete;

        void append(final XmlEntry entry) {
            if (last == null) {
                first = entry;
            } else {
                last.next = entry;
            }
            last = entry;
        }

        void addScalar(final String name, final Object value, final boolean writeTypeInfo) {
            if (last != null && last.value == value && value instanceof String) {
                append(new XmlEntry(name, value, last.type, last.attribute));
                return;
            }

            final boolean literal = value instanceof String text && BufferedXmlWriter.isSimpleXml10Text(text);
            if (!literal) {
                validateXmlScalar(name, value);
            }

            if (last != null && last.value.getClass() == value.getClass() && (last.type != null || literal)) {
                append(new XmlEntry(name, value, literal ? null : last.type, last.attribute));
            } else {
                final Type<Object> type = Type.of(value.getClass());
                append(new XmlEntry(name, value, literal ? null : type, writeTypeInfo ? escapeTypeAttr(loadableTypeAttr(type, name)) : null));
            }
        }
    }

    private static void validateXmlScalar(final String name, final Object value) {
        final int invalid;
        if (value instanceof String || value instanceof StringBuilder || value instanceof StringBuffer) {
            // Avoid taking the StringBuffer monitor for every character. toString() caches its snapshot until the next mutation.
            final CharSequence text = value instanceof StringBuffer buffer ? buffer.toString() : (CharSequence) value;
            invalid = BufferedXmlWriter.firstInvalidXml10Character(text);
        } else if (value instanceof Character || value instanceof MutableChar) {
            final char ch = value instanceof Character c ? c : ((MutableChar) value).value();
            invalid = BufferedXmlWriter.isXml10Character(ch) ? -1 : ch;
        } else {
            return;
        }

        if (invalid >= 0) {
            throw new IllegalArgumentException("Property '" + name + "' contains U+" + String.format("%04X", invalid) + " which is not allowed in XML 1.0");
        }
    }

    private static final class XmlInput {
        final XmlInput parent;
        final XmlGroup group;
        final Iterator<? extends Map.Entry<?, ?>> entries;
        final boolean uniqueStrings;
        Set<String> names;

        XmlInput(final XmlInput parent, final Properties<?, ?> properties, final XmlGroup group) {
            this.parent = parent;
            this.group = group;
            // Capture one backing map across a refresh. Subclasses can override entrySet().
            final Map<?, ?> source = properties.getClass() == Properties.class ? properties.values : properties;
            entries = source.entrySet().iterator();
            uniqueStrings = source.getClass() == LinkedHashMap.class;
        }

        String readName(final Object key, final XmlEncodingWriter encoder) {
            final String name = Objects.requireNonNull(key, "property key").toString();
            validateXmlElementName(name, "property key", encoder);
            final String normalized = Beans.normalizePropNameUncached(name);

            // A plain LinkedHashMap already enforces uniqueness until the first key whose
            // spelling changes. Other maps may, for example, compare keys by identity.
            if (names == null) {
                if (uniqueStrings && key instanceof String && name.equals(normalized)) {
                    return name;
                }

                names = N.newHashSet();
                for (XmlEntry prior = group.first; prior != null; prior = prior.next) {
                    names.add(prior.name);
                }
            }

            if (!names.add(normalized)) {
                throw new IllegalArgumentException("Sibling XML property names collide after normalization: " + name);
            }
            return name;
        }
    }

    private static final String XML_SYNTAX_CHARS = "<?xml version=\"1.0\" encoding=\"\"?></> type=&amp;lt;gt;quot;apos;#x0123456789abcdef";

    private static XmlGroup prepareXml(final Properties<?, ?> properties, final String rootElementName, final boolean writeTypeInfo,
            final XmlEncodingWriter encoder) {
        validateXmlElementName(rootElementName, "rootElementName", encoder);
        if (encoder != null && encoder.literalLimit < '\u007f') {
            validateXmlCharset(encoder);
        }

        // Reading the source twice could emit an unvalidated key after a refresh or a second
        // call to a user-defined toString(). Retain value references, never the serialized text.
        final XmlGroup root = new XmlGroup();
        Map<Properties<?, ?>, XmlGroup> groups = null;
        XmlInput current = new XmlInput(null, properties, root);

        while (current != null) {
            if (!current.entries.hasNext()) {
                // Empty subclasses need a marker too. Leave nonempty subclasses unmarked
                // so xmlToJava can derive their nested types.
                current.group.marker |= writeTypeInfo && current.group.first == null;
                current.group.complete = true;
                current = current.parent;
                continue;
            }

            final Map.Entry<?, ?> entry = current.entries.next();
            final Object value = entry.getValue();
            if (value == null) {
                continue;
            }

            final String name = current.readName(entry.getKey(), encoder);

            if (value instanceof Properties<?, ?> nested) {
                // Flat configurations need neither a traversal stack nor an identity map.
                // Include the root as soon as we visit the first child to catch self-references.
                if (groups == null) {
                    groups = new IdentityHashMap<>(4);
                    groups.put(properties, root);
                }

                final XmlGroup parent = current.group;
                XmlGroup child = groups.get(nested);
                if (child == null) {
                    child = new XmlGroup();
                    child.marker = writeTypeInfo && nested.getClass() == Properties.class;
                    groups.put(nested, child);
                    current = new XmlInput(current, nested, child);
                } else if (!child.complete) {
                    // Only an active ancestor is a cycle. A completed subtree may have several names.
                    throw new IllegalArgumentException("Nested properties contain a reference cycle");
                }

                parent.append(new XmlEntry(name, child, null, null));
            } else {
                current.group.addScalar(name, value, writeTypeInfo);
            }
        }

        return root;
    }

    private static void validateXmlCharset(final XmlEncodingWriter encoder) {
        // Legacy charsets with literalLimit == 0 (e.g. x-MacSymbol, x-IBM834) may not preserve XML prolog,
        // tag, attribute, or character-reference syntax. Reject them before writing to avoid emitting corrupt XML.
        if (!XML_SYNTAX_CHARS.codePoints().allMatch(encoder::preserves) || !encoder.charset.name().codePoints().allMatch(encoder::preserves)) {
            throw new IllegalArgumentException("Destination charset cannot represent XML syntax: " + encoder.charset.name());
        }
    }

    /**
     * Rejects {@code name} unless the DOM implementation accepts it as an element name.
     *
     * <p>Validation is delegated to {@link Document#createElement(String)} rather than to a hand-rolled
     * XML {@code Name} production so that exactly the names the platform's DOM would accept are accepted
     * here. The scratch document is shared and DOM is not thread-safe, hence the lock.</p>
     *
     * @param name the candidate element name
     * @param argumentName what {@code name} came from, for the error message
     * @param encoder the destination encoder, or {@code null} for a Unicode writer
     * @throws IllegalArgumentException if {@code name} is {@code null} or empty, contains {@code ':'},
     *         cannot be represented in the destination charset, or is not a valid XML element name
     * @throws IllegalStateException if no DOM implementation is available
     */
    private static void validateXmlElementName(final String name, final String argumentName, final XmlEncodingWriter encoder)
            throws IllegalArgumentException, IllegalStateException {
        if (Strings.isEmpty(name) || name.indexOf(':') >= 0) {
            throw new IllegalArgumentException(argumentName + " must be a non-empty, namespace-free XML element name: " + name);
        }

        final boolean simpleAscii = isSimpleAsciiXmlElementName(name);

        // Verify destination charset representability even on the ASCII fast path when the charset
        // does not preserve all ASCII (literalLimit < 0x7f, e.g. x-MacSymbol, x-IBM834).
        if (encoder != null && (!simpleAscii || encoder.literalLimit < '\u007f') && !name.codePoints().allMatch(encoder::preserves)) {
            throw new IllegalArgumentException(argumentName + " cannot be written in " + encoder.charset.name() + ": " + name);
        }

        // Fast path for standard ASCII XML names ([A-Za-z_][A-Za-z0-9_.-]*), avoiding lock contention and DOM allocation.
        if (simpleAscii) {
            return;
        }

        synchronized (nameValidationLock) {
            if (nameValidationDocument == null) {
                try {
                    // The JDK DOM factory directly: XML storing has no reason to acquire the optional
                    // parser/JAXB dependencies used by XmlUtil's deserialization paths.
                    nameValidationDocument = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
                } catch (final ParserConfigurationException e) {
                    throw new IllegalStateException("No DOM implementation is available for validating XML element names", e);
                }
            }

            try {
                nameValidationDocument.createElement(name);
            } catch (final RuntimeException e) {
                throw new IllegalArgumentException(argumentName + " must be a valid XML element name: " + name, e);
            }
        }
    }

    private static boolean isSimpleAsciiXmlElementName(final String name) {
        final char first = name.charAt(0);

        if (!((first >= 'A' && first <= 'Z') || (first >= 'a' && first <= 'z') || first == '_')) {
            return false;
        }

        for (int i = 1, len = name.length(); i < len; i++) {
            final char c = name.charAt(i);

            if (!((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-' || c == '.')) {
                return false;
            }
        }

        return true;
    }

    private static void storeToXmlInternal(final XmlGroup root, final String name, final String encoding, final Writer output) throws UncheckedIOException {
        final BufferedXmlWriter bw = Objectory.createBufferedXmlWriter(InternalUtil.checkedOutput(output));
        Throwable primaryFailure = null;

        try {
            bw.write("<?xml version=\"1.0\" encoding=\"");
            bw.write(encoding);
            bw.write("\"?>");
            writeXmlElements(root, name, bw);
            bw.flush();
        } catch (final IOException e) {
            final UncheckedIOException wrapped = new UncheckedIOException(e);
            primaryFailure = wrapped;
            throw wrapped;
        } catch (final Throwable t) {
            primaryFailure = t;
            throw t;
        } finally {
            try {
                Objectory.recycleWithoutFlush(bw);
            } catch (final Throwable cleanupFailure) {
                if (primaryFailure != null) {
                    if (primaryFailure != cleanupFailure) {
                        primaryFailure.addSuppressed(cleanupFailure);
                    }
                } else {
                    throw cleanupFailure;
                }
            }
        }
    }

    private static void writeXmlElements(final XmlGroup root, final String name, final BufferedXmlWriter writer) throws IOException {
        writer.write('<');
        writer.write(name);
        writer.write('>');

        ArrayDeque<XmlEntry> parents = null;
        XmlEntry entry = root.first;
        while (true) {
            if (entry == null) {
                if (parents == null || parents.isEmpty()) {
                    break;
                }

                final XmlEntry parent = parents.pop();
                writeEndTag(writer, parent.name);
                entry = parent.next;
                continue;
            }

            writer.write('<');
            writer.write(entry.name);
            final String attribute = entry.value instanceof XmlGroup child && child.marker ? PROPERTIES_TYPE_ATTR : entry.attribute;
            if (attribute != null) {
                writer.write(" type=\"");
                writer.write(attribute);
                writer.write('"');
            }
            writer.write('>');

            if (entry.value instanceof XmlGroup group) {
                if (parents == null) {
                    parents = new ArrayDeque<>();
                }
                parents.push(entry);
                entry = group.first;
            } else {
                XmlValues.write(writer, entry);
                writeEndTag(writer, entry.name);
                entry = entry.next;
            }
        }

        writeEndTag(writer, name);
    }

    // Keep the XML serializer out of plain property loads.
    private static final class XmlValues {
        private static final XmlSerConfig CONFIG = XmlSerConfig.create()
                .setTagByPropertyName(true)
                .setWriteTypeInfo(false)
                .setDateTimeFormat(DateTimeFormat.ISO_8601_DATE_TIME)
                .setExclusion(Exclusion.NONE)
                .setIgnoredPropNames((Map<Class<?>, Set<String>>) null);

        static void write(final BufferedXmlWriter writer, final XmlEntry entry) throws IOException {
            final Object value = entry.value;
            if (entry.type == null) {
                writer.write((String) value);
                return;
            }
            if (value instanceof StringBuilder || value instanceof StringBuffer || value instanceof MutableChar) {
                // Preflight cannot freeze mutable text. Check and write one snapshot here
                // without retaining snapshots of every property until the document is complete.
                final String text = value.toString();
                if (BufferedXmlWriter.isSimpleXml10Text(text)) {
                    writer.write(text);
                } else {
                    validateXmlScalar(entry.name, text);
                    writer.writeCharacter(text);
                }
                return;
            }

            if (entry.attribute != null && value instanceof Character ch && Character.isWhitespace(ch)) {
                // The reader strips text before conversion. A single digit is
                // the digit itself, so tab needs a second digit in its code.
                writer.write(ch == '\t' ? "09" : Integer.toString(ch));
                return;
            }

            if (value instanceof Instant instant) {
                // Instant has an extra year at each end of the UTC calendar range. Its own
                // ISO spelling covers those years without converting through OffsetDateTime.
                writer.write((entry.attribute == null ? instant.truncatedTo(ChronoUnit.SECONDS) : instant).toString());
                return;
            }

            final String exact = entry.attribute == null ? null : preciseTimeText(value);
            if (exact == null) {
                entry.type.serializeTo(writer, value, CONFIG);
            } else {
                writer.writeCharacter(exact);
            }
        }

        // Keep whole-second spellings wherever they reconstruct the value. Use only
        // built-in classes here so a custom date subclass still controls its format.
        private static String preciseTimeText(final Object value) {
            if (value instanceof java.util.Date date) {
                final Class<?> cls = date.getClass();
                if (cls == Timestamp.class && ((Timestamp) date).getNanos() != 0
                        || (cls == java.util.Date.class || cls == java.sql.Date.class || cls == java.sql.Time.class) && date.getTime() % 1000 != 0) {
                    return Dates.formatExactUtcDate(date);
                }
            } else if (value.getClass() == java.util.GregorianCalendar.class) {
                final java.util.GregorianCalendar calendar = (java.util.GregorianCalendar) value;
                if (calendar.getTimeInMillis() % 1000 != 0) {
                    return Dates.format(calendar, Dates.ISO_8601_TIMESTAMP_FORMAT);
                }
            } else if (value instanceof OffsetDateTime offset && offset.getNano() != 0
                    || value instanceof ZonedDateTime zoned && (zoned.getNano() != 0 || !(zoned.getZone() instanceof ZoneOffset))) {
                return value.toString();
            }

            return null;
        }
    }

    private static void writeEndTag(final BufferedXmlWriter writer, final String name) throws IOException {
        writer.write("</");
        writer.write(name);
        writer.write('>');
    }

    /**
     * Returns the {@code type} attribute value to write for {@code type}, guaranteed to be one that
     * {@link #loadFromXml(File)} will accept.
     *
     * <p>The writer used to emit {@link Type#declaringName()} unconditionally. That name is the
     * library's internal spelling and is not always the one the reader's type allowlist recognises:
     * a {@link java.time.Duration} was written as {@code type="JdkDuration"}, which
     * {@code loadFromXml} then rejected with "XML type attribute is not allowed" — so
     * {@code storeToXml} silently produced a document this library could not read back. The
     * canonical class name is tried as a fallback ({@code java.time.Duration} is allowlisted), and a
     * type with no accepted spelling is reported here, at write time, instead of turning into an
     * unloadable file.</p>
     *
     * @param type the resolved type of the value being written
     * @param propName the property being written, for the error message
     * @return a type name the reader will resolve
     * @throws IllegalArgumentException if no spelling of {@code type} is accepted by the reader
     */
    private static String loadableTypeAttr(final Type<?> type, final String propName) throws IllegalArgumentException {
        if (ClassUtil.isPrimitiveWrapper(type.javaType())) {
            // "int", "boolean", ... are always accepted.
            return ClassUtil.getSimpleClassName(ClassUtil.unwrap(type.javaType()));
        }

        // Preferred: the declaring name keeps generic parameters (e.g. "List<Object>").
        final String declaringName = type.declaringName();

        if (XmlUtil.isResolvableXmlTypeAttributeName(declaringName)) {
            return declaringName;
        }

        final String canonicalName = type.javaType().getCanonicalName();

        if (XmlUtil.isResolvableXmlTypeAttributeName(canonicalName)) {
            return canonicalName;
        }

        throw new IllegalArgumentException("Cannot write type information for property '" + propName + "' of type " + declaringName
                + ": no name for it is accepted by the XML type allowlist, so the result could not be loaded back. "
                + "Store it as text with writeTypeInfo=false, convert it to a supported type, or enable "
                + "-Dabacus.xml.allowTypeAttrClassForName=true for trusted XML.");
    }

    /**
     * Escapes characters that are illegal inside an XML attribute value. Parameterized type
     * declaring names (e.g. {@code List<Object>}) contain markup characters; written raw
     * they can make the stored XML unparseable. The XML parser unescapes them on reload, so
     * {@code Type.of(...)} still receives the original name.
     *
     * @param typeName the type name to escape
     * @return the escaped attribute value
     */
    private static String escapeTypeAttr(final String typeName) {
        if (typeName.indexOf('<') < 0 && typeName.indexOf('>') < 0 && typeName.indexOf('&') < 0 && typeName.indexOf('"') < 0) {
            return typeName;
        }

        return typeName.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    /**
     * Generates Java code from the specified XML string.
     * This method analyzes the XML structure and generates a corresponding Java class hierarchy that mirrors it,
     * with typed getters and setters backed by runtime casts. The generated class extends Properties&lt;String, Object&gt;.
     *
     * <p>The generated code includes:</p>
     * <ul>
     *   <li>Nested static classes for complex properties</li>
     *   <li>Getter and setter signatures derived from XML type attributes</li>
     *   <li>Automatic handling of property types based on XML type attributes</li>
     *   <li>Support for nested properties and container types recognized by {@link Type}</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String xml = "<config><database><url>jdbc:mysql://localhost</url></database></config>";
     * PropertiesUtil.xmlToJava(xml, "src/main/java", "com.example", "Config", false);
     * // Generates Config.java with typed getters/setters
     * }</pre>
     *
     * @param xml the XML content as a string. Being a character source, any {@code encoding=} declaration
     *        inside it is ignored; the string is parsed as-is.
     * @param sourcePath the source path where the generated Java code will be saved (e.g., "src/main/java").
     * @param packageName the package name for the generated Java class, or {@code null}/empty for the default package.
     * @param className the class name, defaulting to the normalized and capitalized XML root name.
     *        The names {@code java} and {@code com} would hide packages referenced by the generated class.
     * @param isPublicField retained for compatibility. The generated class stores properties in its inherited map for both settings.
     * @throws IllegalArgumentException if {@code xml} is {@code null}, a source path or generated Java identifier is invalid, an unsupported or
     *         disallowed type is declared, or a nested class would have the same name as an enclosing class.
     *         Generated identifiers cannot contain characters ignored by the Java compiler.
     * @throws RuntimeException if XML parsing fails, the document has no root element, sibling element names
     *         collide after property-name normalization, or reading XML or writing the generated source fails
     */
    public static void xmlToJava(final String xml, final String sourcePath, final String packageName, final String className, final boolean isPublicField)
            throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(xml, cs.xml);

        // A String is already decoded, so it is a character source: hand it to the parser as a Reader
        // and let any encoding= declaration inside it be ignored, exactly as the Reader overload does.
        // Encoding it to bytes first would let a stale declaration re-decode the text and corrupt it.
        xmlToJava(new StringReader(xml), sourcePath, packageName, className, isPublicField);
    }

    /**
     * Generates Java code from the specified XML file.
     * This method analyzes the XML structure and generates a corresponding Java class hierarchy that mirrors it,
     * with typed getters and setters backed by runtime casts. The generated class extends Properties&lt;String, Object&gt;.
     *
     * <p>The generated code includes:</p>
     * <ul>
     *   <li>Nested static classes for complex properties</li>
     *   <li>Getter and setter signatures derived from XML type attributes</li>
     *   <li>Automatic handling of property types based on XML type attributes</li>
     *   <li>Support for nested properties and container types recognized by {@link Type}</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * File xmlFile = new File("config.xml");
     * PropertiesUtil.xmlToJava(xmlFile, "src/main/java", "com.example", "AppConfig", false);
     * }</pre>
     *
     * @param xml the XML file from which to generate Java code. It is read as a <i>byte</i> source, so the
     *        document's own {@code encoding=} declaration (or BOM) selects the charset, consistently with
     *        {@link #loadFromXml(File)}.
     * @param sourcePath the source path where the generated Java code will be saved (e.g., "src/main/java").
     * @param packageName the package name for the generated Java class, or {@code null}/empty for the default package.
     * @param className the class name, defaulting to the normalized and capitalized XML root name.
     *        The names {@code java} and {@code com} would hide packages referenced by the generated class.
     * @param isPublicField retained for compatibility. The generated class stores properties in its inherited map for both settings.
     * @throws IllegalArgumentException if {@code xml} is {@code null} or is a directory, a source path or generated Java identifier is
     *         invalid, an unsupported or disallowed type is declared, or a nested class would have the same name as an enclosing class.
     *         Generated identifiers cannot contain characters ignored by the Java compiler.
     * @throws RuntimeException if XML parsing fails, the document has no root element, sibling element names
     *         collide after property-name normalization, or reading XML or writing the generated source fails
     */
    public static void xmlToJava(final File xml, final String sourcePath, final String packageName, final String className, final boolean isPublicField)
            throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(xml, cs.xml);

        // Read the file as BYTES, not through a fixed-charset Reader. A file is a byte source, so
        // its own encoding= declaration decides the charset; wrapping it in a UTF-8 Reader first
        // discarded that declaration and made an ISO-8859-1 document fail to parse even though
        // loadFromXml(File) read the very same file correctly.
        try (InputStream is = IOUtil.newFileInputStream(xml)) {
            xmlToJava(is, sourcePath, packageName, className, isPublicField);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Generates Java code from the specified XML InputStream.
     * This method analyzes the XML structure and generates a corresponding Java class hierarchy that mirrors it,
     * with typed getters and setters backed by runtime casts. The generated class extends Properties&lt;String, Object&gt;.
     *
     * <p>The generated code includes:</p>
     * <ul>
     *   <li>Nested static classes for complex properties</li>
     *   <li>Getter and setter signatures derived from XML type attributes</li>
     *   <li>Automatic handling of property types based on XML type attributes</li>
     *   <li>Support for nested properties and container types recognized by {@link Type}</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("schema.xml")) {
     *     PropertiesUtil.xmlToJava(is, "src/main/java", "com.example", "Schema", false);
     * }
     * }</pre>
     *
     * @param xml the InputStream from which to generate Java code; it is not closed by this method. It is
     *        read as a <i>byte</i> source, so the document's own {@code encoding=} declaration (or BOM)
     *        selects the charset.
     * @param sourcePath the source path where the generated Java code will be saved (e.g., "src/main/java").
     * @param packageName the package name for the generated Java class, or {@code null}/empty for the default package.
     * @param className the class name, defaulting to the normalized and capitalized XML root name.
     *        The names {@code java} and {@code com} would hide packages referenced by the generated class.
     * @param isPublicField retained for compatibility. The generated class stores properties in its inherited map for both settings.
     * @throws IllegalArgumentException if {@code xml} is {@code null}, a source path or generated Java identifier is invalid, an unsupported or
     *         disallowed type is declared, or a nested class would have the same name as an enclosing class.
     *         Generated identifiers cannot contain characters ignored by the Java compiler.
     * @throws RuntimeException if XML parsing fails, the document has no root element, sibling element names
     *         collide after property-name normalization, or reading XML or writing the generated source fails
     */
    public static void xmlToJava(final InputStream xml, final String sourcePath, final String packageName, final String className,
            @SuppressWarnings("unused") final boolean isPublicField) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(xml, cs.xml);

        // Byte source: pass the raw stream so the parser applies the document's own encoding
        // declaration (and BOM sniffing) rather than a charset chosen here. See xmlToJava(File).
        xmlToJava(new InputSource(InternalUtil.checkedInput(xml, false)), sourcePath, packageName, className);
    }

    /**
     * Generates Java code from the specified XML Reader.
     * This method parses the XML and generates a Java class hierarchy that mirrors the XML structure,
     * with typed getters and setters backed by runtime casts. The generated class extends Properties&lt;String, Object&gt;.
     *
     * <p>The generated code includes:</p>
     * <ul>
     *   <li>Nested static classes for complex properties</li>
     *   <li>Getter and setter signatures derived from XML type attributes</li>
     *   <li>Automatic handling of property types based on XML type attributes</li>
     *   <li>Support for nested properties and container types recognized by {@link Type}</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Reader reader = new FileReader("schema.xml")) {
     *     PropertiesUtil.xmlToJava(reader, "src/main/java", "com.example.config", null, false);
     *     // Generates a Java class using the XML root element name
     * }
     * }</pre>
     *
     * @param xml the Reader from which to generate Java code; it is not closed by this method. Being a
     *        character source, any {@code encoding=} declaration in the document is ignored.
     * @param sourcePath the source path where the generated Java code will be saved (e.g., "src/main/java").
     * @param packageName the package name for the generated Java class, or {@code null}/empty for the default package.
     * @param className the class name, defaulting to the normalized and capitalized XML root name.
     *        The names {@code java} and {@code com} would hide packages referenced by the generated class.
     * @param isPublicField retained for compatibility. The generated class stores properties in its inherited map for both settings.
     * @throws IllegalArgumentException if {@code xml} is {@code null}, a source path or generated Java identifier is invalid, an unsupported or
     *         disallowed type is declared, or a nested class would have the same name as an enclosing class.
     *         Generated identifiers cannot contain characters ignored by the Java compiler.
     * @throws RuntimeException if XML parsing fails, the document has no root element, sibling element names
     *         collide after property-name normalization, or reading XML or writing the generated source fails
     */
    public static void xmlToJava(final Reader xml, final String sourcePath, final String packageName, final String className,
            @SuppressWarnings("unused") final boolean isPublicField) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(xml, cs.xml);

        xmlToJava(new InputSource(InternalUtil.checkedInput(xml, false)), sourcePath, packageName, className);
    }

    /**
     * Shared implementation of the {@code xmlToJava} overloads. The caller decides whether the
     * {@link InputSource} carries a byte stream (encoding taken from the document's own declaration)
     * or a character stream (encoding already resolved, declaration ignored).
     *
     * @param xml the parser input; not closed by this method
     * @param sourcePath the source path where the generated Java code will be saved
     * @param packageName the package name for the generated Java class, or {@code null}/empty for the default package
     * @param className the name of the generated Java class; if {@code null}, the normalized and capitalized XML root name is used
     * @throws IllegalArgumentException if {@code sourcePath} is null or empty, or a supplied package or class name is not a valid Java identifier
     * @throws RuntimeException if parsing the XML, validating the generated structure, or writing the Java source fails
     */
    @SuppressFBWarnings("REC_CATCH_EXCEPTION")
    private static void xmlToJava(final InputSource xml, final String sourcePath, final String packageName, final String className)
            throws IllegalArgumentException, RuntimeException {
        N.checkArgNotEmpty(sourcePath, cs.sourcePath);
        validatePackageName(packageName);

        final DocumentBuilder docBuilder = XmlUtil.createContentParser();

        try { //NOSONAR
            final Document doc = docBuilder.parse(xml);
            final Node root = doc.getDocumentElement();

            if (root == null) {
                throw new RuntimeException("No document element found in XML source");
            }

            validateXmlPropertyNames(root);

            final String name = className == null ? Strings.capitalize(Beans.normalizePropNameUncached(root.getNodeName())) : className;
            // These legal identifiers hide the first component of fully qualified names
            // used even in the extends clause. Reject before replacing any existing file.
            if ("java".equals(name) || "com".equals(name)) {
                throw new IllegalArgumentException("Generated class name hides a required package: " + name);
            }

            final List<GeneratedClass> classes = generatedClasses(root, name);
            final String classFilePath = ClassUtil.makeFolderForPackage(sourcePath, Strings.isEmpty(packageName) ? null : packageName);
            final File classFile = new File(classFilePath + name + ".java");

            try (Writer writer = IOUtil.newBufferedWriter(classFile, Charsets.UTF_8)) {
                if (Strings.isNotEmpty(packageName)) {
                    writer.write("package " + packageName + ";\n\n");
                }
                writeGeneratedClasses(classes, writer);
            }
        } catch (final Exception e) {
            throw ExceptionUtil.toRuntimeException(e, true);
        } finally {
            XmlUtil.recycleContentParser(docBuilder);
        }
    }

    private static void validatePackageName(final String packageName) {
        if (Strings.isEmpty(packageName)) {
            return;
        }

        for (final String identifier : packageName.split("\\.", -1)) {
            checkJavaIdentifier(identifier, cs.packageName);
        }
    }

    /**
     * Validates a generated Java identifier.
     *
     * @throws IllegalArgumentException if {@code identifier} is null, empty, or not a valid Java identifier
     */
    private static void checkJavaIdentifier(final String identifier, final String argumentName) throws IllegalArgumentException {
        if (!Strings.isValidJavaIdentifier(identifier) || !identifier.equals(Strings.javaIdentifierSpelling(identifier))) {
            throw new IllegalArgumentException(argumentName + " must be a valid Java identifier: " + identifier);
        }
    }

    /**
     * Validates a name that will declare a generated class. Such a name must be a JLS {@code TypeIdentifier},
     * so the restricted identifiers {@code permits}, {@code record}, {@code sealed}, {@code var} and
     * {@code yield} are rejected even though they are legal identifiers elsewhere (a generated field may
     * still be named {@code record}).
     *
     * @throws IllegalArgumentException if {@code identifier} is null, empty, or not a valid Java type identifier,
     *         including a restricted type identifier such as {@code record} or {@code var}
     */
    private static void checkJavaTypeIdentifier(final String identifier, final String argumentName) throws IllegalArgumentException {
        // javac ignores some code points when matching identifiers. Reject them here
        // so the public type, filename and accessor names have the same spelling.
        if (!Strings.isValidJavaTypeIdentifier(identifier) || !identifier.equals(Strings.javaIdentifierSpelling(identifier))) {
            throw new IllegalArgumentException(argumentName + " must be a valid Java type name: " + identifier);
        }
    }

    private record GeneratedProperty(String name, String accessor, String type) {
    }

    private record GeneratedClass(String name, int depth, boolean hasChildNodes, List<GeneratedProperty> properties) {
    }

    /** Validate and resolve every declaration before opening the output file. */
    private static List<GeneratedClass> generatedClasses(final Node root, final String className) {
        final List<GeneratedClass> classes = new ArrayList<>();
        final Set<String> enclosing = N.newHashSet();

        // Each open class needs only its next child and the accessor names seen so far.
        // Record declarations in source order so the writer can stream even large classes.
        class Level {
            final GeneratedClass declaration;
            final Set<String> accessors = N.newHashSet();
            Node next;

            Level(final Node node, final String name) {
                checkJavaTypeIdentifier(name, "generated class name");
                if (!enclosing.add(name)) {
                    throw new IllegalArgumentException("A generated nested class has the same name as an enclosing class: " + name);
                }

                final Node first = node.getFirstChild();
                declaration = new GeneratedClass(name, enclosing.size() - 1, first != null, new ArrayList<>());
                classes.add(declaration);
                next = firstElement(first);
            }
        }

        final ArrayDeque<Level> stack = new ArrayDeque<>();
        stack.push(new Level(root, className));
        while (!stack.isEmpty()) {
            final Level current = stack.peek();
            final Node child = current.next;
            if (child == null) {
                enclosing.remove(current.declaration.name());
                stack.pop();
                continue;
            }

            current.next = firstElement(child.getNextSibling());
            final String name = Beans.normalizePropNameUncached(child.getNodeName());
            checkJavaIdentifier(name, "normalized XML property name");
            final String accessor = Strings.capitalize(name);
            if (!current.accessors.add(accessor)) {
                throw new ParsingException(
                        "The source XML document contains sibling element names that collide after accessor/class capitalization: " + accessor);
            }

            final String attribute = XmlUtil.getAttribute(child, TYPE);
            final boolean text = XmlUtil.isTextElement(child);
            // Only an absent type attribute implies a generated nested class; an explicit empty type=""
            // must be validated and rejected consistently with type="   " and text elements with type="".
            final boolean nested = !text && attribute == null;
            final String type = nested ? accessor : generatedTypeName(child, attribute);
            current.declaration.properties().add(new GeneratedProperty(name, accessor, type));
            if (nested) {
                stack.push(new Level(child, accessor));
            }
        }

        return classes;
    }

    private static String generatedTypeName(final Node node, final String attribute) {
        if (attribute == null) {
            return "java.lang.String";
        }

        if (PROPERTIES_TYPE_ATTR.equals(Strings.strip(attribute))) {
            return GENERATED_PROPERTIES_TYPE;
        }

        // Owner decision 2026-11-28 (do not change): legacy element nodes may carry other
        // type attributes. Apply only the allowlist here, without a structural restriction.
        final Type<?> type = XmlUtil.getAttributeType(node);
        if (type == null || type.javaType() == void.class) {
            throw new IllegalArgumentException("Unsupported XML property type: " + attribute);
        }

        final String name = type.javaType() == Properties.class ? GENERATED_PROPERTIES_TYPE : type.javaType().getCanonicalName();
        if (name == null) {
            throw new IllegalArgumentException("The XML property type has no canonical Java source name: " + attribute);
        }

        return name;
    }

    private static void writeGeneratedClasses(final List<GeneratedClass> classes, final Writer output) throws IOException {
        int open = 0;
        for (final GeneratedClass declaration : classes) {
            while (open > declaration.depth()) {
                line(output, "    ".repeat(--open), "}");
            }

            final String indent = "    ".repeat(open);
            if (open == 0) {
                output.write("/**\n * Auto-generated by Abacus.\n */\n");
                line(output, indent, "public class " + declaration.name() + " extends " + GENERATED_PROPERTIES_TYPE + " {");
            } else {
                output.write('\n');
                line(output, indent, "public static class " + declaration.name() + " extends " + GENERATED_PROPERTIES_TYPE + " {");
            }

            open++;
            if (declaration.hasChildNodes()) {
                final String methodIndent = indent + "    ";
                for (final GeneratedProperty property : declaration.properties()) {
                    writeAccessors(output, methodIndent, property);
                }

                // Preserve the old distinction between <root/> and a root containing text.
                writeMutationMethods(output, methodIndent, declaration.name());
            }
        }

        while (open > 0) {
            line(output, "    ".repeat(--open), "}");
        }
    }

    private static void writeAccessors(final Writer output, final String indent, final GeneratedProperty property) throws IOException {
        final String name = property.name();
        final String type = property.type();

        output.write('\n');
        line(output, indent, "public " + type + " get" + property.accessor() + "() {");
        line(output, indent, "    return (" + type + ") super.get(\"" + name + "\");");
        line(output, indent, "}");

        output.write('\n');
        line(output, indent, "public void set" + property.accessor() + "(" + type + " " + name + ") {");
        line(output, indent, "    super.put(\"" + name + "\", " + name + ");");
        line(output, indent, "}");

        output.write('\n');
        line(output, indent, "public void remove" + property.accessor() + "() {");
        line(output, indent, "    super.remove(\"" + name + "\");");
        line(output, indent, "}");
    }

    // Retain generic mutation methods for compatibility but deprecate them in favor of typed accessors.
    private static void writeMutationMethods(final Writer output, final String indent, final String name) throws IOException {
        writeOverride(output, indent, name + " set(java.lang.String propName, java.lang.Object propValue)",
                "return (" + name + ") super.set(propName, propValue)");
        writeOverride(output, indent, "java.lang.Object put(java.lang.String propName, java.lang.Object propValue)", "return super.put(propName, propValue)");
        writeOverride(output, indent, "void putAll(java.util.Map<? extends java.lang.String, ? extends java.lang.Object> m)", "super.putAll(m)");
        writeOverride(output, indent, "java.lang.Object remove(java.lang.Object propName)", "return super.remove(propName)");
    }

    private static void writeOverride(final Writer output, final String indent, final String declaration, final String body) throws IOException {
        output.write('\n');
        line(output, indent, "@java.lang.Deprecated");
        line(output, indent, "@java.lang.Override");
        line(output, indent, "public " + declaration + " {");
        line(output, indent, "    " + body + ";");
        line(output, indent, "}");
    }

    private static void line(final Writer output, final String indent, final String text) throws IOException {
        output.write(indent);
        output.write(text);
        output.write('\n');
    }

    private static void validateXmlPropertyNames(final Node root) {
        ArrayDeque<Node> pending = null;
        Node first = firstElement(root.getFirstChild());

        while (first != null) {
            Set<String> names = null;
            for (Node child = first; child != null;) {
                final Node next = firstElement(child.getNextSibling());
                // Ignore trailing whitespace and comments when deciding whether
                // a sibling group needs duplicate detection.
                if (child == first && next != null) {
                    names = N.newHashSet();
                }

                if (names != null && !names.add(Beans.normalizePropNameUncached(child.getNodeName()))) {
                    throw new ParsingException("The source XML document contains sibling element names that collide after property-name normalization.");
                }

                final Node nested = firstElement(child.getFirstChild());
                if (nested != null) {
                    if (pending == null) {
                        pending = new ArrayDeque<>();
                    }
                    pending.push(nested);
                }

                child = next;
            }

            first = pending == null ? null : pending.pollFirst();
        }
    }

    // Walk sibling links. Interleaved NodeList.item() traversals can invalidate the
    // JDK DOM's shared list cache and make repeated child access quadratic.
    private static Node firstElement(Node node) {
        while (node != null && node.getNodeType() != Node.ELEMENT_NODE) {
            node = node.getNextSibling();
        }

        return node;
    }

    /**
     * Internal value object used to represent a configuration bean with common metadata fields
     * such as id, name, content, server inclusion/exclusion lists, status, and timestamps.
     * This class is used internally for configuration management and is not part of the public API.
     */
    static final class ConfigBean { // NOSONAR

        /** The id. */
        private long id;

        /** The name. */
        private String name;

        /** The content. */
        private String content;

        /** The included servers. */
        private List<String> includedServers;

        /** The excluded servers. */
        private List<String> excludedServers;

        /** The status. */
        private UnifiedStatus unifiedStatus;

        /** The description. */
        private String description;

        /** The last update time. */
        private Timestamp lastUpdateTime;

        /** The created time. */
        private Timestamp createdTime;

        /**
         * Returns the id.
         *
         * @return the id value
         */
        public long getId() {
            return id;
        }

        /**
         * Sets the id.
         *
         * @param id the id value to set
         */
        public void setId(final long id) {
            this.id = id;
        }

        /**
         * Returns the name.
         *
         * @return the name, or {@code null} if not set
         */
        public String getName() {
            return name;
        }

        /**
         * Sets the name.
         *
         * @param name the name to set
         */
        public void setName(final String name) {
            this.name = name;
        }

        /**
         * Returns the content.
         *
         * @return the content, or {@code null} if not set
         */
        public String getContent() {
            return content;
        }

        /**
         * Sets the content.
         *
         * @param content the content to set
         */
        public void setContent(final String content) {
            this.content = content;
        }

        /**
         * Returns the included servers.
         *
         * @return the list of included servers, or {@code null} if not set
         */
        public List<String> getIncludedServers() {
            return includedServers;
        }

        /**
         * Sets the included servers.
         *
         * @param includedServers the list of included servers to set
         */
        public void setIncludedServers(final List<String> includedServers) {
            this.includedServers = includedServers;
        }

        /**
         * Returns the excluded servers.
         *
         * @return the list of excluded servers, or {@code null} if not set
         */
        public List<String> getExcludedServers() {
            return excludedServers;
        }

        /**
         * Sets the excluded servers.
         *
         * @param excludedServers the list of excluded servers to set
         */
        public void setExcludedServers(final List<String> excludedServers) {
            this.excludedServers = excludedServers;
        }

        /**
         * Returns the status.
         *
         * @return the status, or {@code null} if not set
         */
        public UnifiedStatus getStatus() {
            return unifiedStatus;
        }

        /**
         * Sets the status.
         *
         * @param unifiedStatus the status to set
         */
        public void setStatus(final UnifiedStatus unifiedStatus) {
            this.unifiedStatus = unifiedStatus;
        }

        /**
         * Returns the description.
         *
         * @return the description, or {@code null} if not set
         */
        public String getDescription() {
            return description;
        }

        /**
         * Sets the description.
         *
         * @param description the description to set
         */
        public void setDescription(final String description) {
            this.description = description;
        }

        /**
         * Returns the last update time.
         *
         * @return the last update time, or {@code null} if not set
         */
        public Timestamp getLastUpdateTime() {
            return lastUpdateTime;
        }

        /**
         * Sets the last update time.
         *
         * @param lastUpdateTime the last update time to set
         */
        public void setLastUpdateTime(final Timestamp lastUpdateTime) {
            this.lastUpdateTime = lastUpdateTime;
        }

        /**
         * Returns the created time.
         *
         * @return the created time, or {@code null} if not set
         */
        public Timestamp getCreatedTime() {
            return createdTime;
        }

        /**
         * Sets the created time.
         *
         * @param createdTime the created time to set
         */
        public void setCreatedTime(final Timestamp createdTime) {
            this.createdTime = createdTime;
        }

        /**
         * Returns the hash code for this ConfigBean, computed from all fields.
         *
         * @return the hash code value for this object
         */
        @Override
        public int hashCode() {
            return Objects.hash(id, name, content, includedServers, excludedServers, unifiedStatus, description, lastUpdateTime, createdTime);
        }

        /**
         * Compares this ConfigBean to the specified object for equality.
         * Two ConfigBean instances are equal if all their fields are equal.
         *
         * @param obj the object to compare with
         * @return {@code true} if the specified object is a ConfigBean with equal field values
         */
        @SuppressFBWarnings
        @Override
        public boolean equals(final Object obj) {
            if (this == obj) {
                return true;
            }

            if (obj instanceof ConfigBean other) {
                return N.equals(other.id, id) && N.equals(other.name, name) && N.equals(other.content, content)
                        && N.equals(other.includedServers, includedServers) && N.equals(other.excludedServers, excludedServers)
                        && N.equals(other.unifiedStatus, unifiedStatus) && N.equals(other.description, description)
                        && N.equals(other.lastUpdateTime, lastUpdateTime) && N.equals(other.createdTime, createdTime);

            }

            return false;
        }

        /**
         * Returns a string representation of this ConfigBean containing all field values.
         *
         * @return a string representation of this object
         */
        @Override
        public String toString() {
            return "{id=" + id + ", name=" + name + ", content=" + content + ", includedServers=" + includedServers + ", excludedServers=" + excludedServers
                    + ", status=" + unifiedStatus + ", description=" + description + ", lastUpdateTime=" + lastUpdateTime + ", createdTime=" + createdTime
                    + "}";
        }

    }

    /**
     * Enumerates the supported source formats for properties that can be loaded and auto-refreshed.
     */
    enum ResourceType {
        /** Standard Java {@code .properties} format (key=value lines). */
        PROPERTIES,
        /** XML format, loaded via {@link PropertiesUtil#loadFromXml}. */
        XML
    }

    /**
     * Internal descriptor for a registered auto-refresh resource, tracking the source file,
     * the target Properties class, and the timestamp of the last successful load.
     * Two Resource instances are considered equal when their target class, normalized file path,
     * and resource type all match.
     */
    static class Resource {

        /** The target class. */
        private final Class<?> targetClass;

        /** The file. */
        private final File file;

        /** The file path. */
        private final String filePath;

        /** The last load time. */
        private long lastLoadTime;

        /** Modification time of the content whose reload last failed, or 0 if the last attempt succeeded. */
        private long lastFailedModifiedTime;

        /** Wall-clock time before which a repeatedly failing reload must not be retried. */
        private long nextRetryTime;

        /** Current back-off delay, doubled on each consecutive failure of the same content. */
        private long refreshBackoffMillis;

        /** The resource type. */
        private final ResourceType resourceType;

        /**
         * Constructs a new {@code Resource}.
         *
         * @param targetClass the target class for the resource
         * @param file the file representing the resource
         * @param resourceType the type of the resource
         */
        public Resource(final Class<?> targetClass, final File file, final ResourceType resourceType) {
            this.targetClass = targetClass;
            this.file = normalizeFilePath(file);
            filePath = this.file.getPath();
            this.resourceType = resourceType;
        }

        /**
         * Returns the last load time.
         *
         * @return the last load time in milliseconds since epoch
         */
        public long getLastLoadTime() {
            return lastLoadTime;
        }

        /**
         * Sets the last load time.
         *
         * @param lastLoadTime the last load time to set
         */
        public void setLastLoadTime(final long lastLoadTime) {
            this.lastLoadTime = lastLoadTime;
        }

        /**
         * Returns the file.
         *
         * @return the File object associated with this resource
         */
        public File getFile() {
            return file;
        }

        /**
         * Returns the modification time of the content whose reload last failed.
         *
         * @return that modification time, or {@code 0} if the most recent attempt succeeded
         */
        long getLastFailedModifiedTime() {
            return lastFailedModifiedTime;
        }

        /**
         * Returns the earliest wall-clock time at which a repeatedly failing reload may be retried.
         *
         * @return that time in milliseconds since the epoch, or {@code 0} when no back-off is active
         */
        long getNextRetryTime() {
            return nextRetryTime;
        }

        /** Clears any active failure back-off after a successful reload. */
        void recordRefreshSuccess() {
            lastFailedModifiedTime = 0;
            nextRetryTime = 0;
            refreshBackoffMillis = 0;
        }

        /**
         * Records a failed reload and returns how long the next retry of this same content is deferred.
         * The delay starts at one poll period and doubles for each consecutive failure of the same
         * content, capped at {@code maxBackoffMillis}. A different modification time resets it, so a
         * fixed file is picked up on the very next poll.
         *
         * @param failedModifiedTime modification time of the content that failed to load
         * @param maxBackoffMillis upper bound for the back-off
         * @return the back-off applied, in milliseconds
         */
        long recordRefreshFailure(final long failedModifiedTime, final long maxBackoffMillis) {
            if (failedModifiedTime != lastFailedModifiedTime || refreshBackoffMillis == 0) {
                lastFailedModifiedTime = failedModifiedTime;
                refreshBackoffMillis = Math.min(maxBackoffMillis, REFRESH_PERIOD_MILLIS);
            } else {
                refreshBackoffMillis = Math.min(maxBackoffMillis, Math.max(REFRESH_PERIOD_MILLIS, refreshBackoffMillis * 2));
            }

            nextRetryTime = System.currentTimeMillis() + refreshBackoffMillis;

            return refreshBackoffMillis;
        }

        /**
         * Returns the normalized path of the backing file.
         *
         * @return the absolute, canonicalized path used for resource identity
         */
        String getFilePath() {
            return filePath;
        }

        /**
         * Returns the type.
         *
         * @return the ResourceType (PROPERTIES or XML)
         */
        public ResourceType getType() {
            return resourceType;
        }

        /**
         * Returns the hash code for this Resource, based on target class, file path, and resource type.
         *
         * @return the hash code value for this object
         */
        @Override
        public int hashCode() {
            final int prime = 31;
            int result = 1;
            result = prime * result + N.hashCode(targetClass);
            result = prime * result + N.hashCode(filePath);
            return prime * result + N.hashCode(resourceType);
        }

        /**
         * Compares this Resource to the specified object for equality.
         * Two Resource instances are equal when their target class, file path, and resource type all match.
         *
         * @param obj the object to compare with
         * @return {@code true} if the specified object is a Resource with equal target class, file path, and type
         */
        @SuppressFBWarnings
        @Override
        public boolean equals(final Object obj) {
            if (this == obj) {
                return true;
            }

            if (obj instanceof Resource other) {
                return N.equals(other.targetClass, targetClass) && N.equals(other.filePath, filePath) && N.equals(other.resourceType, resourceType);

            }

            return false;
        }

        /**
         * Returns a string representation of this Resource showing the associated file.
         *
         * @return a string representation of this object
         */
        @Override
        public String toString() {
            return "{file=" + file + "}";
        }
    }
}
