/*
 * Copyright (C) 2007 The Guava Authors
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
package com.landawn.abacus.guava;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileChannel.MapMode;
import java.nio.charset.Charset;
import java.nio.charset.MalformedInputException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileAttribute;
import java.util.List;
import java.util.Objects;

import com.google.common.base.Predicate;
import com.google.common.io.ByteSink;
import com.google.common.io.ByteSource;
import com.google.common.io.CharSink;
import com.google.common.io.CharSource;
import com.google.common.io.FileWriteMode;
import com.google.common.io.InsecureRecursiveDeleteException;
import com.google.common.io.RecursiveDeleteOption;
import com.landawn.abacus.util.Charsets;
import com.landawn.abacus.util.IOUtil;
import com.landawn.abacus.util.ImmutableList;

/**
 * A comprehensive file manipulation utility class that provides unified file operations by wrapping and extending
 * Google Guava's file utilities. This class serves as a facade combining functionality from both
 * {@code com.google.common.io.Files} and {@code com.google.common.io.MoreFiles}, offering a consistent
 * API for file manipulation, I/O operations, and path management. Argument validation and file-system
 * behavior come from the delegated Guava or JDK method.
 *
 * <p>Note: This class delegates to Google Guava (Apache License 2.0); every method is a thin wrapper over
 * {@code com.google.common.io.Files} / {@code MoreFiles} or {@code java.nio.file.Files}, so the behaviour
 * documented here is the delegate's behaviour.</p>
 *
 * <p><b>Key Features:</b>
 * <ul>
 *   <li><b>Unified API:</b> Single interface combining multiple Google Guava file utility classes</li>
 *   <li><b>Enhanced I/O Operations:</b> Improved file reading, writing, and streaming capabilities</li>
 *   <li><b>Charset Management:</b> Comprehensive character encoding support with sensible defaults</li>
 *   <li><b>Path Manipulation:</b> Advanced path simplification and file extension handling</li>
 *   <li><b>Directory Operations:</b> Recursive directory traversal, creation, and deletion utilities</li>
 *   <li><b>Memory Mapping:</b> High-performance memory-mapped file operations for large files</li>
 *   <li><b>Source/Sink Abstraction:</b> Guava's ByteSource/ByteSink and CharSource/CharSink integration</li>
 *   <li><b>NIO.2 Integration:</b> Modern Java NIO.2 Path support alongside legacy File operations</li>
 * </ul>
 *
 * <p><b>Design Philosophy:</b>
 * <ul>
 *   <li><b>Guava Integration:</b> Seamless wrapper around Google Guava's proven file utilities</li>
 *   <li><b>Performance Focus:</b> Optimized operations with minimal overhead and efficient algorithms</li>
 *   <li><b>Null handling:</b> required reference arguments reject {@code null} with a
 *       {@link NullPointerException} (the delegated Guava/JDK checks); optional varargs arrays
 *       (such as {@code attrs} in {@link #createParentDirectories(Path, FileAttribute[])} or
 *       {@code options} in {@link #deleteRecursively(Path, RecursiveDeleteOption[])}) and elements of
 *       {@code Path} option varargs are only checked by Guava/JDK when actually inspected (see individual methods). The related
 *       {@link Traverser#forTree(java.util.function.Function)} / {@link Traverser#forGraph(java.util.function.Function)}
 *       factories throw {@link IllegalArgumentException} for a {@code null} function instead.</li>
 *   <li><b>Modern Standards:</b> Support for both legacy File and modern Path APIs</li>
 *   <li><b>Consistency:</b> Uniform API design across all file operations</li>
 * </ul>
 *
 * <p><b>Core Operation Categories:</b>
 * <ul>
 *   <li><b>Reader/Writer Creation:</b> Buffered readers and writers with charset support</li>
 *   <li><b>Source/Sink Operations:</b> ByteSource, ByteSink, CharSource, and CharSink factory methods</li>
 *   <li><b>File Content Operations:</b> Reading, writing, and comparing file contents</li>
 *   <li><b>File Manipulation:</b> Copy, move, touch, and parent directory creation</li>
 *   <li><b>Memory Mapping:</b> High-performance memory-mapped file access</li>
 *   <li><b>Path Utilities:</b> Path simplification and filename/extension extraction</li>
 *   <li><b>Directory Traversal:</b> File and path tree traversal with predicates</li>
 *   <li><b>Recursive Operations:</b> Recursive deletion and directory content management</li>
 * </ul>
 *
 * <p><b>Charset Handling:</b>
 * <ul>
 *   <li><b>Default Charset:</b> UTF-8 as the default for text operations</li>
 *   <li><b>StandardCharsets:</b> Full support for all standard Java charset constants</li>
 *   <li><b>Custom Charsets:</b> Ability to specify any valid Charset for encoding/decoding</li>
 *   <li><b>Malformed input:</b> the JDK-backed {@link #readString(File)} / {@link #readAllLines(File)} reject
 *       undecodable bytes with a {@link java.nio.charset.CharacterCodingException} (a
 *       {@link java.nio.charset.MalformedInputException}, or for charsets with unmapped byte values such as
 *       {@code windows-1252} an {@link java.nio.charset.UnmappableCharacterException}), whereas the Guava-backed
 *       {@link #readLines(File, Charset)} and {@code asCharSource(...).read()} / {@code readLines()} replace them with
 *       U+FFFD - so a Latin-1 text file read with the UTF-8 default succeeds through {@code readLines} but throws
 *       from {@code readString}. Exception: {@code lines()} and {@code forEachLine(...)} of a {@link Path} source
 *       created with <i>no</i> open options ({@link #asCharSource(Path, Charset, OpenOption...)},
 *       {@code asByteSource(path).asCharSource(cs)}) are strict too, because Guava streams them through
 *       {@link java.nio.file.Files#lines(Path, Charset)}; pass {@link StandardOpenOption#READ} explicitly to get
 *       replacement instead</li>
 * </ul>
 *
 * <p><b>Common Usage Patterns:</b>
 * <pre>{@code
 * // Reading file content
 * String content = Files.readString(new File("config.json"));
 * List<String> lines = Files.readAllLines(new File("data.txt"));
 * byte[] bytes = Files.readAllBytes(new File("image.png"));
 *
 * // Writing file content
 * Files.write("Hello World".getBytes(), new File("output.txt"));
 * Files.asCharSink(file, StandardCharsets.UTF_8).write("Hello World");
 *
 * // File operations
 * Files.copy(sourceFile, targetFile);
 * Files.move(sourceFile, destinationFile);
 * Files.touch(new File("timestamp.txt"));
 *
 * // Directory operations
 * Files.createParentDirs(new File("path/to/nested/file.txt"));
 * // ALLOW_INSECURE is required on Windows (no SecureDirectoryStream); see deleteRecursively
 * Files.deleteRecursively(tempDir.toPath(), RecursiveDeleteOption.ALLOW_INSECURE);
 *
 * // Advanced I/O with Sources and Sinks
 * ByteSource source = Files.asByteSource(inputFile);
 * ByteSink sink = Files.asByteSink(outputFile);
 * source.copyTo(sink);
 *
 * // Memory-mapped files for large data
 * MappedByteBuffer buffer = Files.map(largeFile, MapMode.READ_ONLY);
 * }</pre>
 *
 * <p><b>Advanced File Operations:</b>
 * <pre>{@code
 * // File comparison
 * boolean identical = Files.equal(file1, file2);
 * boolean pathsEqual = Files.equal(path1, path2);
 *
 * // Path manipulation
 * String simplified = Files.simplifyPath("/usr/local/../bin/./tool");
 * String name = Files.getNameWithoutExtension("document.pdf");
 * String extension = Files.getFileExtension("archive.tar.gz");
 *
 * // Directory traversal
 * Traverser<File> fileTraverser = Files.fileTraverser();
 * fileTraverser.depthFirstPreOrder(rootDir)
 *     .filter(File::isFile)
 *     .forEach(file -> processFile(file));
 *
 * // Path-based operations
 * ImmutableList<Path> entries = Files.listFiles(Paths.get("/home/user"));
 * Predicate<Path> isRegularFile = Files.isRegularFile();
 * entries.stream().filter(isRegularFile).forEach(this::processPath);
 * }</pre>
 *
 * <p><b>Integration with Guava Sources and Sinks:</b>
 * <ul>
 *   <li><b>ByteSource:</b> Readable byte stream abstraction with fluent operations</li>
 *   <li><b>ByteSink:</b> Writable byte stream abstraction with various write modes</li>
 *   <li><b>CharSource:</b> Readable character stream with charset-aware operations</li>
 *   <li><b>CharSink:</b> Writable character stream with charset and mode configuration</li>
 * </ul>
 *
 * <p><b>Performance Characteristics:</b>
 * <ul>
 *   <li><b>File Reading:</b> O(n) where n is file size, optimized buffering for large files</li>
 *   <li><b>File Writing:</b> O(n) with efficient buffering and flush strategies</li>
 *   <li><b>File Comparison:</b> O(n) with early termination for different sizes</li>
 *   <li><b>Directory Traversal:</b> O(n) where n is number of files, lazy evaluation</li>
 *   <li><b>Memory Mapping:</b> O(1) access time after initial mapping overhead</li>
 * </ul>
 *
 * <p><b>Thread Safety:</b>
 * <ul>
 *   <li><b>Stateless Design:</b> All utility methods are stateless and thread-safe</li>
 *   <li><b>Concurrent Access:</b> Safe for concurrent access from multiple threads</li>
 *   <li><b>File System Operations:</b> Concurrent operations on the same paths still require caller
 *       coordination; copying, moving, and multi-step directory operations are not generally atomic</li>
 *   <li><b>Object Creation:</b> Factory methods create new instances without shared state</li>
 * </ul>
 *
 * <p><b>Error Handling:</b>
 * <ul>
 *   <li><b>IOException Propagation:</b> Proper exception handling and propagation</li>
 *   <li><b>Security Exceptions:</b> a {@link SecurityException} raised by a security manager propagates to the
 *       caller unchanged (nothing is caught here)</li>
 *   <li><b>File Not Found:</b> Clear error messages for missing files and directories</li>
 *   <li><b>Argument Validation:</b> limited to the delegates' own {@code null} and range checks; no path
 *       validation is performed before an operation</li>
 * </ul>
 *
 * <p><b>Memory Management:</b>
 * <ul>
 *   <li><b>Buffered Operations:</b> Intelligent buffering for optimal memory usage</li>
 *   <li><b>Large File Handling:</b> Memory-mapped files for efficient large file processing</li>
 *   <li><b>Stream Resources:</b> Automatic resource management with try-with-resources</li>
 *   <li><b>Memory Mapping:</b> Platform-optimized memory mapping for direct file access</li>
 * </ul>
 *
 * <p><b>Platform Compatibility:</b>
 * <ul>
 *   <li><b>Paths:</b> File and Path operations use the platform's path rules; {@code simplifyPath}
 *       specifically uses Unix-style forward slashes</li>
 *   <li><b>File System Features:</b> Adapts to different file system capabilities; on file systems without
 *       {@link SecureDirectoryStream} (Windows) the recursive-delete methods require
 *       {@link RecursiveDeleteOption#ALLOW_INSECURE}</li>
 *   <li><b>Symbolic Links:</b> {@link #fileTraverser()} follows symbolic links (and may loop);
 *       {@link #pathTraverser()} and the recursive-delete methods avoid following them where the file system
 *       allows - see each method</li>
 *   <li><b>Security Contexts:</b> Works within various security manager configurations</li>
 * </ul>
 *
 * <p><b>Integration with Java NIO.2:</b>
 * <ul>
 *   <li><b>Path Support:</b> Full integration with {@code java.nio.file.Path} operations</li>
 *   <li><b>OpenOption Support:</b> Configurable file opening options for advanced control</li>
 *   <li><b>FileAttribute Support:</b> File attribute handling for permissions and metadata</li>
 *   <li><b>Link Options:</b> Control over symbolic link following behavior</li>
 * </ul>
 *
 * <p><b>File Extension and Path Utilities:</b>
 * <ul>
 *   <li><b>Extension Extraction:</b> Reliable file extension parsing with edge case handling</li>
 *   <li><b>Name Without Extension:</b> Clean filename extraction without extension</li>
 *   <li><b>Path Simplification:</b> Resolves relative path components (./ and ../)</li>
 *   <li><b>Path Syntax:</b> Filename extraction follows the File or Path API used by the overload;
 *       lexical simplification uses Unix-style path syntax</li>
 * </ul>
 *
 * <p><b>Best Practices:</b>
 * <ul>
 *   <li>Use try-with-resources for automatic resource cleanup with readers/writers</li>
 *   <li>Specify explicit charsets to avoid platform-dependent behavior</li>
 *   <li>Use memory-mapped files for large file operations to improve performance</li>
 *   <li>Leverage ByteSource/ByteSink abstractions for composable I/O operations</li>
 *   <li>Use Path-based methods for new code, File-based methods for legacy compatibility</li>
 *   <li>Consider file locking for concurrent write operations</li>
 * </ul>
 *
 * <p><b>Common Anti-Patterns to Avoid:</b>
 * <ul>
 *   <li>Reading entire large files into memory when streaming would suffice</li>
 *   <li>Not closing resources properly (use try-with-resources)</li>
 *   <li>Using platform-default charset without explicit specification</li>
 *   <li>Assuming an earlier existence or permission check guarantees that a later operation succeeds</li>
 *   <li>Ignoring IOException in file operations</li>
 * </ul>
 *
 * <p><b>Comparison with Standard Libraries:</b>
 * <ul>
 *   <li><b>vs. java.nio.file.Files:</b> Enhanced API with Guava integration and additional utilities</li>
 *   <li><b>vs. Apache Commons IO:</b> More focused API with better type safety and fluent operations</li>
 *   <li><b>vs. Raw File I/O:</b> Higher-level abstractions with built-in best practices</li>
 *   <li><b>vs. IOUtil:</b> Specialized for Guava integration while IOUtil provides broader I/O utilities</li>
 * </ul>
 *
 * <p><b>MoreFiles Nested Class:</b>
 * <ul>
 *   <li><b>Alias Class:</b> A nested subclass that inherits all static methods from {@link Files}</li>
 *   <li><b>Interchangeable Use:</b> {@code Files.MoreFiles.getFileExtension(path)} is equivalent to
 *       {@code Files.getFileExtension(path)}</li>
 *   <li><b>Import-Clash Workaround:</b> Its primary purpose is to sidestep the very common import clash on the simple
 *       name {@code Files} (shared by {@link java.nio.file.Files}, {@link com.google.common.io.Files} and this facade);
 *       when another {@code Files} already occupies the simple name, callers can reach this facade through the
 *       conflict-free name {@code MoreFiles} by importing the nested class. See {@link Files.MoreFiles} for details.</li>
 *   <li><b>Naming Convenience:</b> Provided so callers familiar with Guava's {@code MoreFiles} can use a similarly named type</li>
 * </ul>
 *
 * <p><b>Related Utility Classes:</b>
 * <ul>
 *   <li><b>{@link com.landawn.abacus.util.IOUtil}:</b> Comprehensive I/O utilities with broader scope</li>
 *   <li><b>{@link com.google.common.io.Files}:</b> Original Google Guava Files class</li>
 *   <li><b>{@link com.google.common.io.MoreFiles}:</b> Extended Guava file operations</li>
 *   <li><b>{@link java.nio.file.Files}:</b> Standard Java NIO.2 file operations</li>
 *   <li><b>{@link com.landawn.abacus.util.Strings}:</b> String manipulation utilities</li>
 * </ul>
 *
 * <p><b>Usage Examples: Complete File Processing Workflow</b>
 * <pre>{@code
 * // Process configuration files with error handling
 * File configDir = new File("config");
 * File outputDir = new File("processed");
 * Files.createParentDirs(new File(outputDir, "dummy"));
 *
 * // Traverse all configuration files
 * Traverser<File> traverser = Files.fileTraverser();
 * traverser.depthFirstPreOrder(configDir)
 *     .filter(file -> file.isFile() && Files.getFileExtension(file.getName()).equals("json"))
 *     .forEach(file -> {
 *         try {
 *             // Read and process configuration
 *             String content = Files.readString(file);
 *             String processed = processConfiguration(content);
 *
 *             // Write to output directory
 *             String outputName = Files.getNameWithoutExtension(file.getName()) + ".processed";
 *             File outputFile = new File(outputDir, outputName);
 *             Files.asCharSink(outputFile, StandardCharsets.UTF_8).write(processed);
 *
 *             // Create backup
 *             File backupFile = new File(file.getParent(), file.getName() + ".bak");
 *             Files.copy(file, backupFile);
 *
 *         } catch (IOException e) {
 *             logger.error("Failed to process file: " + file, e);
 *         }
 *     });
 * }</pre>
 *
 * @see com.landawn.abacus.util.IOUtil
 * @see com.google.common.io.Files
 * @see com.google.common.io.MoreFiles
 * @see java.nio.file.Files
 * @see com.landawn.abacus.util.Strings
 * @see com.google.common.io.ByteSource
 * @see com.google.common.io.ByteSink
 * @see com.google.common.io.CharSource
 * @see com.google.common.io.CharSink
 * @see java.nio.file.Path
 * @see java.io.File
 * @see java.nio.charset.Charset
 * @see java.nio.charset.StandardCharsets
 */
public abstract class Files { //NOSONAR

    private Files() {
        // Utility class - prevent instantiation
    }

    /**
     * Converts {@code file} to a {@link Path}, reporting a name the platform path parser rejects as a checked
     * {@link FileNotFoundException} (with the {@link InvalidPathException} as its cause) instead of the unchecked
     * {@code InvalidPathException}, which is how the Guava-backed methods of this class report a name the file system
     * itself rejects (one containing a NUL character, or on Windows one of {@code ? * < > | "}). A name only the
     * {@code Path} parser rejects, such as an NTFS alternate data stream {@code "a.txt:s"} on Windows, is still
     * readable through those methods.
     *
     * @param file the file to convert.
     * @return {@code file.toPath()}.
     * @throws FileNotFoundException if {@code file.toPath()} throws {@link InvalidPathException}.
     */
    private static Path toPath(final File file) throws FileNotFoundException {
        try {
            return file.toPath();
        } catch (final InvalidPathException e) {
            final FileNotFoundException fnfe = new FileNotFoundException("Invalid file path: " + e.getMessage());
            fnfe.initCause(e);
            throw fnfe;
        }
    }

    /**
     * Returns a buffered reader that reads from a file using the given character set.
     * This method is a convenience wrapper around {@link com.google.common.io.Files#newReader(File, Charset)}.
     *
     * <p>The returned reader will use a default buffer size. The reader should be closed
     * after use to release system resources.
     *
     * <p><b>{@link java.nio.file.Path} equivalent:</b> {@link
     * java.nio.file.Files#newBufferedReader(java.nio.file.Path, Charset)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (BufferedReader reader = Files.newReader(new File("data.txt"), StandardCharsets.UTF_8)) {
     *     String line;
     *     while ((line = reader.readLine()) != null) {
     *         System.out.println(line);
     *     }
     * }
     * }</pre>
     *
     * @param file the file to read from.
     * @param charset the charset used to decode the input stream (see {@link StandardCharsets} for helpful predefined constants).
     * @return a BufferedReader instance for reading from the file.
     * @throws NullPointerException if a reference argument is {@code null}.
     * @throws FileNotFoundException if the file does not exist, is a directory rather than a regular file, or for some other reason cannot be opened for
     *         reading.
     */
    public static BufferedReader newReader(final File file, final Charset charset) throws NullPointerException, FileNotFoundException {
        return com.google.common.io.Files.newReader(file, charset);
    }

    /**
     * Returns a buffered writer that writes to a file using the given character set.
     * If the file already exists, it will be overwritten. If the file does not exist, it will be created.
     * This method is a convenience wrapper around {@link com.google.common.io.Files#newWriter(File, Charset)}.
     *
     * <p>The returned writer will use a default buffer size. The writer should be closed
     * after use to ensure all data is written and to release system resources.
     *
     * <p><b>{@link java.nio.file.Path} equivalent:</b> {@link
     * java.nio.file.Files#newBufferedWriter(java.nio.file.Path, Charset,
     * java.nio.file.OpenOption...)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (BufferedWriter writer = Files.newWriter(new File("output.txt"), StandardCharsets.UTF_8)) {
     *     writer.write("Hello, World!");
     *     writer.newLine();
     * }
     * }</pre>
     *
     * @param file the file to write to
     * @param charset the charset used to encode the output stream (see {@link StandardCharsets} for helpful predefined constants)
     * @return a BufferedWriter instance for writing to the file
     * @throws NullPointerException if a reference argument is {@code null}.
     * @throws FileNotFoundException if the file exists but is a directory rather than a regular file, does not exist but cannot be created, or cannot be
     *         opened for any other reason
     */
    public static BufferedWriter newWriter(final File file, final Charset charset) throws NullPointerException, FileNotFoundException {
        return com.google.common.io.Files.newWriter(file, charset);
    }

    /**
     * Returns a new {@link ByteSource} for reading bytes from the given file.
     * The returned ByteSource is a view of the file that allows for efficient byte-level operations.
     *
     * <p>This method does not open the file immediately. The file is opened when methods
     * on the returned ByteSource are called.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteSource source = Files.asByteSource(new File("data.bin"));
     * byte[] bytes = source.read();
     * }</pre>
     *
     * @param file the file to create a ByteSource for
     * @return a ByteSource that reads from the given file
     * @throws NullPointerException if a reference argument is {@code null}.
     */
    public static ByteSource asByteSource(final File file) throws NullPointerException {
        return com.google.common.io.Files.asByteSource(file);
    }

    /**
     * Returns a view of the given {@code path} as a {@link ByteSource}.
     * This method provides more control over how the file is accessed through open options.
     *
     * <p>Any {@linkplain OpenOption open options} provided are used when opening streams to the file
     * and may affect the behavior of the returned source and the streams it provides. See {@link
     * StandardOpenOption} for the standard options that may be provided. Providing no options opens
     * the file as if the {@link StandardOpenOption#READ READ} option were given, with one difference in
     * decoding: when <i>no</i> options are given, {@code asCharSource(charset).lines()} and
     * {@code forEachLine(...)} on this source are backed by {@link java.nio.file.Files#lines(Path, Charset)}
     * and throw on malformed input ({@code lines()} an {@link java.io.UncheckedIOException} wrapping a
     * {@link java.nio.charset.MalformedInputException}, {@code forEachLine} the {@code MalformedInputException}
     * itself), whereas with {@code READ} given explicitly they replace it with U+FFFD like {@code read()} and
     * {@code readLines()} always do.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Path path = Paths.get("data.bin");
     * ByteSource source = Files.asByteSource(path, StandardOpenOption.READ);
     * long size = source.size();
     * }</pre>
     *
     * @param path the path to create a ByteSource for
     * @param options zero or more open options that control how the file is opened
     * @return a ByteSource that reads from the given path
     * @throws NullPointerException if a reference argument is {@code null}.
     */
    public static ByteSource asByteSource(final Path path, final OpenOption... options) throws NullPointerException {
        return com.google.common.io.MoreFiles.asByteSource(path, options);
    }

    /**
     * Returns a new {@link ByteSink} for writing bytes to the given file. The given {@code modes}
     * control how the file is opened for writing. When no mode is provided, the file will be
     * truncated before writing. When the {@link FileWriteMode#APPEND APPEND} mode is provided, writes
     * will append to the end of the file without truncating it.
     *
     * <p>This method does not open the file immediately. The file is opened when methods
     * on the returned ByteSink are called.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Overwrite file
     * ByteSink sink = Files.asByteSink(new File("output.bin"));
     * sink.write(byteArray);
     *
     * // Append to file
     * ByteSink appendSink = Files.asByteSink(new File("log.bin"), FileWriteMode.APPEND);
     * appendSink.write(moreBytes);
     * }</pre>
     *
     * @param file the file to create a ByteSink for
     * @param modes optional file write modes; if empty, the file will be truncated
     * @return a ByteSink that writes to the given file
     * @throws NullPointerException if a reference argument or an element of {@code modes} is {@code null}.
     */
    public static ByteSink asByteSink(final File file, final FileWriteMode... modes) throws NullPointerException {
        return com.google.common.io.Files.asByteSink(file, modes);
    }

    /**
     * Returns a view of the given {@code path} as a {@link ByteSink}.
     * This method provides fine-grained control over how the file is opened for writing.
     *
     * <p>Any {@linkplain OpenOption open options} provided are used when opening streams to the file
     * and may affect the behavior of the returned sink and the streams it provides. See {@link
     * StandardOpenOption} for the standard options that may be provided. Providing no options is
     * equivalent to providing the {@link StandardOpenOption#CREATE CREATE}, {@link
     * StandardOpenOption#TRUNCATE_EXISTING TRUNCATE_EXISTING} and {@link StandardOpenOption#WRITE
     * WRITE} options.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Path path = Paths.get("output.bin");
     * byte[] byteArray = "Hello, World!".getBytes(StandardCharsets.UTF_8);
     * ByteSink sink = Files.asByteSink(path, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
     * sink.write(byteArray);
     * }</pre>
     *
     * @param path the path to create a ByteSink for.
     * @param options zero or more open options that control how the file is opened.
     * @return a ByteSink that writes to the given path.
     * @throws NullPointerException if a reference argument is {@code null}.
     */
    public static ByteSink asByteSink(final Path path, final OpenOption... options) throws NullPointerException {
        return com.google.common.io.MoreFiles.asByteSink(path, options);
    }

    /**
     * Returns a new {@link CharSource} for reading character data from the given file using the given
     * character set. The returned CharSource is a view of the file that allows for efficient
     * character-level operations.
     *
     * <p>This method does not open the file immediately. The file is opened when methods
     * on the returned CharSource are called.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharSource source = Files.asCharSource(new File("text.txt"), StandardCharsets.UTF_8);
     * String content = source.read();
     * List<String> lines = source.readLines();
     * }</pre>
     *
     * @param file the file to create a CharSource for.
     * @param charset the character set to use when reading the file.
     * @return a CharSource that reads from the given file using the specified charset.
     * @throws NullPointerException if a reference argument is {@code null}.
     */
    public static CharSource asCharSource(final File file, final Charset charset) throws NullPointerException {
        return com.google.common.io.Files.asCharSource(file, charset);
    }

    /**
     * Returns a view of the given {@code path} as a {@link CharSource} using the given {@code
     * charset}. This method provides more control over how the file is accessed through open options.
     *
     * <p>Any {@linkplain OpenOption open options} provided are used when opening streams to the file
     * and may affect the behavior of the returned source and the streams it provides. See {@link
     * StandardOpenOption} for the standard options that may be provided. Providing no options opens
     * the file as if the {@link StandardOpenOption#READ READ} option were given, with one difference in
     * decoding: when <i>no</i> options are given, {@link CharSource#lines()} and
     * {@link CharSource#forEachLine(java.util.function.Consumer)} are backed by
     * {@link java.nio.file.Files#lines(Path, Charset)} and throw on malformed input
     * ({@code lines()} an {@link java.io.UncheckedIOException} wrapping a
     * {@link java.nio.charset.MalformedInputException}, {@code forEachLine} the {@code MalformedInputException}
     * itself), whereas with {@code READ} given explicitly they replace it with U+FFFD, like {@code read()} and
     * {@code readLines()} always do.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Path path = Paths.get("text.txt");
     * CharSource source = Files.asCharSource(path, StandardCharsets.UTF_8, StandardOpenOption.READ);
     * try (BufferedReader reader = source.openBufferedStream()) {
     *     // Process lines
     * }
     * }</pre>
     *
     * @param path the path to create a CharSource for.
     * @param charset the character set to use when reading the file.
     * @param options zero or more open options that control how the file is opened.
     * @return a CharSource that reads from the given path using the specified charset.
     * @throws NullPointerException if a reference argument is {@code null}.
     */
    public static CharSource asCharSource(final Path path, final Charset charset, final OpenOption... options) throws NullPointerException {
        return com.google.common.io.MoreFiles.asCharSource(path, charset, options);
    }

    /**
     * Returns a new {@link CharSink} for writing character data to the given file using the given
     * character set. The given {@code modes} control how the file is opened for writing. When no mode
     * is provided, the file will be truncated before writing. When the {@link FileWriteMode#APPEND
     * APPEND} mode is provided, writes will append to the end of the file without truncating it.
     *
     * <p>This method does not open the file immediately. The file is opened when methods
     * on the returned CharSink are called.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Overwrite file
     * CharSink sink = Files.asCharSink(new File("output.txt"), StandardCharsets.UTF_8);
     * sink.write("Hello, World!");
     *
     * // Append to file
     * CharSink appendSink = Files.asCharSink(new File("log.txt"), StandardCharsets.UTF_8, FileWriteMode.APPEND);
     * appendSink.writeLines(Arrays.asList("Line 1", "Line 2"));
     * }</pre>
     *
     * @param file the file to create a CharSink for.
     * @param charset the character set to use when writing to the file.
     * @param modes optional file write modes; if empty, the file will be truncated.
     * @return a CharSink that writes to the given file using the specified charset.
     * @throws NullPointerException if a reference argument or an element of {@code modes} is {@code null}.
     */
    public static CharSink asCharSink(final File file, final Charset charset, final FileWriteMode... modes) throws NullPointerException {
        return com.google.common.io.Files.asCharSink(file, charset, modes);
    }

    /**
     * Returns a view of the given {@code path} as a {@link CharSink} using the given {@code charset}.
     * This method provides fine-grained control over how the file is opened for writing.
     *
     * <p>Any {@linkplain OpenOption open options} provided are used when opening streams to the file
     * and may affect the behavior of the returned sink and the streams it provides. See {@link
     * StandardOpenOption} for the standard options that may be provided. Providing no options is
     * equivalent to providing the {@link StandardOpenOption#CREATE CREATE}, {@link
     * StandardOpenOption#TRUNCATE_EXISTING TRUNCATE_EXISTING} and {@link StandardOpenOption#WRITE
     * WRITE} options.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Path path = Paths.get("output.txt");
     * CharSink sink = Files.asCharSink(path, StandardCharsets.UTF_8,
     *     StandardOpenOption.CREATE, StandardOpenOption.APPEND);
     * sink.write("Appended text");
     * }</pre>
     *
     * @param path the path to create a CharSink for.
     * @param charset the character set to use when writing to the file.
     * @param options zero or more open options that control how the file is opened.
     * @return a CharSink that writes to the given path using the specified charset.
     * @throws NullPointerException if a reference argument is {@code null}.
     */
    public static CharSink asCharSink(final Path path, final Charset charset, final OpenOption... options) throws NullPointerException {
        return com.google.common.io.MoreFiles.asCharSink(path, charset, options);
    }

    /**
     * Reads all bytes from a file into a byte array.
     * This method ensures that the file is closed when all bytes have been read
     * or an I/O error, or other runtime exception, is thrown.
     *
     * <p>This method is intended for simple cases where it is convenient to read all bytes
     * into a byte array. It is not intended for reading large files.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] fileData = Files.toByteArray(new File("image.png"));
     * }</pre>
     *
     * @param file the file to read.
     * @return a byte array containing all bytes from the file.
     * @throws NullPointerException if a reference argument is {@code null}.
     * @throws IOException if opening, reading or closing the input file fails
     * @throws OutOfMemoryError if the file is larger than the available heap space.
     */
    public static byte[] toByteArray(final File file) throws NullPointerException, IOException, OutOfMemoryError {
        return com.google.common.io.Files.toByteArray(file);
    }

    /**
     * Overwrites a file with the contents of a byte array.
     * If the file already exists, it will be overwritten. If the file does not exist,
     * it will be created, but the parent directory must already exist.
     *
     * <p>This method is equivalent to {@code asByteSink(to).write(from)}.
     *
     * <p><b>{@link java.nio.file.Path} equivalent:</b> {@link
     * java.nio.file.Files#write(java.nio.file.Path, byte[], java.nio.file.OpenOption...)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] data = "Hello, World!".getBytes(StandardCharsets.UTF_8);
     * Files.write(data, new File("output.txt"));
     * }</pre>
     *
     * @param from the byte array containing data to write to the file.
     * @param to the destination file to write to.
     * @throws NullPointerException if a reference argument is {@code null}.
     * @throws FileNotFoundException if the parent directory of {@code to} doesn't exist.
     * @throws IOException if writing the bytes to the destination file or closing its output stream fails
     */
    public static void write(final byte[] from, final File to) throws NullPointerException, FileNotFoundException, IOException {
        com.google.common.io.Files.write(from, to);
    }

    /**
     * Returns {@code true} if the two {@link File} objects are equal or, otherwise, if their contents
     * contain the same bytes. Equal {@code File} objects return {@code true} without accessing the file
     * system; for distinct objects, both files must be readable regular files.
     *
     * <p>This method may be faster than reading both files into memory for comparison,
     * as it can stop reading as soon as a difference is found.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean identical = Files.equal(new File("file1.txt"), new File("file2.txt"));
     * if (identical) {
     *     System.out.println("Files are identical");
     * }
     * }</pre>
     *
     * @param file1 the first file to compare.
     * @param file2 the second file to compare.
     * @return {@code true} if the {@code File} objects are equal or their contents contain the same bytes,
     *         {@code false} otherwise.
     * @throws NullPointerException if a reference argument is {@code null}.
     * @throws IOException if a comparison that requires file contents cannot open, read or close either input file
     */
    public static boolean equal(final File file1, final File file2) throws NullPointerException, IOException { //NOSONAR
        return com.google.common.io.Files.equal(file1, file2);
    }

    /**
     * Returns {@code true} if the paths identify the same file-system entry or, otherwise, if their contents
     * contain the same bytes. Identical paths may return {@code true} without requiring the entry to exist;
     * for paths that do not identify the same entry, both paths must identify readable regular files.
     *
     * <p>This method may be faster than reading both files into memory for comparison,
     * as it can stop reading as soon as a difference is found.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Path path1 = Paths.get("file1.txt");
     * Path path2 = Paths.get("file2.txt");
     * boolean identical = Files.equal(path1, path2);
     * }</pre>
     *
     * @param path1 the first path to compare.
     * @param path2 the second path to compare.
     * @return {@code true} if the paths identify the same entry or their contents contain the same bytes,
     *         {@code false} otherwise.
     * @throws NullPointerException if a reference argument is {@code null}.
     * @throws IOException if the same-file check or content comparison fails.
     */
    public static boolean equal(final Path path1, final Path path2) throws NullPointerException, IOException { //NOSONAR
        return com.google.common.io.MoreFiles.equal(path1, path2);
    }

    /**
     * Creates an empty file or updates the last modified timestamp on the file, similar to the Unix command of
     * the same name. If the file already exists, its last modified time will be updated to the
     * current time. If the file does not exist, an empty file will be created.
     *
     * <p>Note: This method does <b>not</b> create parent directories. Use {@link #createParentDirs(File)} if needed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * File file = new File("timestamp.txt");
     * Files.touch(file);
     * // File now exists (if it didn't) and has current timestamp
     * }</pre>
     *
     * @param file the file to create or update.
     * @throws NullPointerException if a reference argument is {@code null}.
     * @throws IOException if the file cannot be created or its last-modified time cannot be updated
     */
    public static void touch(final File file) throws NullPointerException, IOException {
        com.google.common.io.Files.touch(file);
    }

    /**
     * Like the unix command of the same name, creates an empty file or updates the last modified
     * timestamp of the existing file at the given path to the current system time.
     * If the file already exists, its last modified time will be updated. If the file does not
     * exist, an empty file will be created.
     *
     * <p>Note: This method does <b>not</b> create parent directories.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Path path = Paths.get("timestamp.txt");
     * Files.touch(path);
     * // File now exists (if it didn't) and has current timestamp
     * }</pre>
     *
     * @param path the path of the file to create or update.
     * @throws NullPointerException if a reference argument is {@code null}.
     * @throws IOException if the file cannot be created or its last-modified time cannot be updated
     */
    public static void touch(final Path path) throws NullPointerException, IOException {
        com.google.common.io.MoreFiles.touch(path);
    }

    /**
     * Atomically creates a new directory somewhere beneath the system's temporary directory (as
     * defined by the {@code java.io.tmpdir} system property), and returns its name.
     *
     * <p>The temporary directory is created with permissions restricted to the current user or, in
     * the case of Android, the current app. If that is not possible (as is the case under the very
     * old Android Ice Cream Sandwich release), then this method throws an exception instead of
     * creating a directory that would be more accessible. (This behavior is new in Guava 32.0.0.
     * Previous versions would create a directory that is more accessible, as discussed in
     * <a href="https://github.com/google/guava/issues/4011">CVE-2020-8908</a>.)
     *
     * <p>Use this method instead of {@link File#createTempFile(String, String)} when you wish to
     * create a directory, not a regular file. A common pitfall is to call {@code createTempFile},
     * delete the file and create a directory in its place, but this leads a race condition which can
     * be exploited to create security vulnerabilities, especially when executable files are to be
     * written into the directory.
     *
     * <p>This method assumes that the temporary volume is writable, has free inodes and free blocks,
     * and that it will not be called thousands of times per second.
     *
     * <p><b>{@link java.nio.file.Path} equivalent:</b> {@link
     * java.nio.file.Files#createTempDirectory}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * File tempDir = Files.createTempDir();
     * // Use tempDir for temporary operations
     * // Remember to delete when done
     * }</pre>
     *
     * @return the newly created directory.
     * @throws IllegalStateException if the directory could not be created, such as if the system does
     *     not support creating temporary directories securely.
     * @deprecated For Android users, see the
     *     <a href="https://developer.android.com/training/data-storage" target="_blank">Data and File
     *     Storage overview</a> to select an appropriate temporary directory (perhaps {@code
     *     context.getCacheDir()}), and create your own directory under that. (For example, you might
     *     use {@code new File(context.getCacheDir(), "directoryName").mkdir()}, or, if you need an
     *     arbitrary number of temporary directories, you might have to generate multiple directory
     *     names in a loop until {@code mkdir()} returns {@code true}.) For JRE users, prefer {@link
     *     java.nio.file.Files#createTempDirectory}, transforming it to a {@link File} using {@link
     *     java.nio.file.Path#toFile() toFile()} if needed. To restrict permissions as this method
     *     does, pass {@code
     *     PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))} to your
     *     call to {@code createTempDirectory}.
     */
    @Deprecated
    public static File createTempDir() throws IllegalStateException {
        return com.google.common.io.Files.createTempDir(); //NOSONAR
    }

    /**
     * Creates any necessary but nonexistent parent directories of the specified file. Note that if
     * this operation fails, it may have succeeded in creating some (but not all) of the necessary
     * parent directories.
     *
     * <p>This method does nothing if the parent directory already exists. Unlike the similar
     * {@link File#mkdirs()}, this method throws an exception if the parent directory cannot
     * be created.
     *
     * <p><b>Note:</b> this is the {@link File}-based method. Its {@link Path}-based counterpart is
     * named {@link #createParentDirectories(Path, FileAttribute...)} — the naming difference (Dirs
     * vs Directories) mirrors Guava's own {@code com.google.common.io.Files} (File API) vs
     * {@code com.google.common.io.MoreFiles} (Path API) split, which this facade preserves.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * File file = new File("/path/to/deep/directory/file.txt");
     * Files.createParentDirs(file);
     * // Now /path/to/deep/directory/ exists
     * }</pre>
     *
     * @param file the file whose parent directories should be created.
     * @throws NullPointerException if a reference argument is {@code null}.
     * @throws IOException if resolving the canonical parent path fails or a missing parent directory cannot be created
     * @see #createParentDirectories(Path, FileAttribute...)
     */
    public static void createParentDirs(final File file) throws NullPointerException, IOException {
        com.google.common.io.Files.createParentDirs(file);
    }

    /**
     * Creates any necessary but nonexistent parent directories of the specified path. Note that if
     * this operation fails, it may have succeeded in creating some (but not all) of the necessary
     * parent directories. The parent directory is created with the given {@code attrs}.
     *
     * <p>This method does nothing if the parent directory already exists. File attributes
     * can be used to set permissions or other properties on the created directories.
     *
     * <p><b>Note:</b> this is the {@link Path}-based method. Its {@link File}-based counterpart is
     * named {@link #createParentDirs(File)} — the naming difference (Directories vs Dirs) mirrors
     * Guava's own {@code com.google.common.io.MoreFiles} (Path API) vs
     * {@code com.google.common.io.Files} (File API) split, which this facade preserves.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Path path = Paths.get("/path/to/deep/directory/file.txt");
     * Files.createParentDirectories(path);
     * // Now /path/to/deep/directory/ exists
     * }</pre>
     *
     * @param path the path whose parent directories should be created.
     * @param attrs an optional list of file attributes to set atomically when creating the directories.
     * @throws NullPointerException if {@code path} is null, or directory creation uses a null attribute array or attribute element.
     * @throws IOException if a missing parent directory cannot be created with the supplied attributes
     * @see #createParentDirs(File)
     */
    public static void createParentDirectories(final Path path, final FileAttribute<?>... attrs) throws NullPointerException, IOException {
        com.google.common.io.MoreFiles.createParentDirectories(path, attrs);
    }

    /**
     * Copies all bytes from a file to an output stream.
     * This method opens the file, copies all bytes to the output stream, and then closes
     * the file (but not the output stream).
     *
     * <p><b>{@link java.nio.file.Path} equivalent:</b> {@link
     * java.nio.file.Files#copy(java.nio.file.Path, OutputStream)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (FileOutputStream out = new FileOutputStream("backup.bin")) {
     *     Files.copy(new File("original.bin"), out);
     * }
     * }</pre>
     *
     * @param from the source file.
     * @param to the output stream to write to.
     * @throws NullPointerException if a reference argument is {@code null}.
     * @throws IOException if opening or reading {@code from}, writing bytes to {@code to}, or closing the input file fails
     */
    public static void copy(final File from, final OutputStream to) throws NullPointerException, IOException {
        com.google.common.io.Files.copy(from, to);
    }

    /**
     * Copies all the bytes from one file to another.
     * This method will overwrite an existing destination file.
     *
     * <p>Copying is not an atomic operation - in the case of an I/O error, power loss, process
     * termination, or other problems, {@code to} may not be a complete copy of {@code from}. If you
     * need to guard against those conditions, you should employ other file-level synchronization.
     *
     * <p><b>Warning:</b> If {@code to} represents an existing file, that file will be overwritten
     * with the contents of {@code from}.
     *
     * <p>Copying a file onto itself would truncate it, so it is rejected with an {@link IllegalArgumentException}:
     * both when {@code from.equals(to)} and when {@code from} is an existing regular file and {@code to} is another
     * spelling of it (for example {@code new File(dir, "./a.txt")}, a relative versus an absolute path, or a hard
     * link), as determined by {@link java.nio.file.Files#isSameFile(Path, Path)}. Nothing is written in that case.
     * A name that {@link File} accepts but the platform {@link Path} parser rejects (on Windows an NTFS alternate data
     * stream such as {@code "a.txt:s"}) has no {@code Path} identity to compare: a source or destination with such a
     * name skips that check and is copied through plain streams, exactly as Guava does.
     *
     * <p><b>{@link java.nio.file.Path} equivalent:</b> {@link
     * java.nio.file.Files#copy(java.nio.file.Path, java.nio.file.Path, java.nio.file.CopyOption...)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * File source = new File("document.pdf");
     * File backup = new File("document_backup.pdf");
     * Files.copy(source, backup);
     *
     * Files.copy(source, new File("./document.pdf"));   // throws IllegalArgumentException (same file)
     * }</pre>
     *
     * @param from the source file.
     * @param to the destination file.
     * @throws NullPointerException if a reference argument is {@code null}.
     * @throws IllegalArgumentException if {@code from.equals(to)}, or if {@code from} is an existing regular file and
     *         {@code to} exists and denotes the same file.
     * @throws IOException if checking whether both files are the same, opening either file, copying bytes to the
     *         destination or closing either file stream fails
     */
    public static void copy(final File from, final File to) throws NullPointerException, IllegalArgumentException, IOException {
        Objects.requireNonNull(from);
        Objects.requireNonNull(to);

        // Guava only rejects from.equals(to), a textual comparison: another spelling of the same existing file
        // ("./a.txt", relative vs absolute, a hard link) passes that check and the file is truncated to 0 bytes.
        if (!from.equals(to) && from.isFile() && to.exists() && isSameFile(from, to)) {
            throw new IllegalArgumentException("Source " + from + " and destination " + to + " refer to the same file");
        }

        com.google.common.io.Files.copy(from, to);
    }

    /**
     * Moves a file from one path to another. This method can rename a file and/or move it to a
     * different directory. In either case {@code to} must be the target path for the file itself; not
     * just the new name for the file or the path to the new parent directory.
     *
     * <p>The implementation first attempts to rename the file using {@link File#renameTo(File)}.
     * If that fails, it falls back to copying the contents of {@code from} to {@code to} and then
     * deleting {@code from}. This operation is not atomic.
     *
     * <p><b>Warning - an existing destination is replaced, and can be lost on failure:</b>
     * <ul>
     *   <li>An existing {@code to} file is silently replaced by {@code from}.</li>
     *   <li>The copy+delete fallback runs whenever the rename fails: across volumes, when {@code from} is
     *       locked, and on Windows for every move onto an existing file ({@code File.renameTo} never replaces
     *       one there), even on the same volume. If {@code from} cannot be deleted after the copy, {@code to}
     *       is deleted and an {@link IOException} is thrown: {@code from} survives, but the previously existing
     *       destination is gone.</li>
     *   <li>{@link java.nio.file.Files#move(Path, Path, java.nio.file.CopyOption...)} with
     *       {@link java.nio.file.StandardCopyOption#REPLACE_EXISTING REPLACE_EXISTING} has the same risk (on
     *       Windows it deletes an existing target before moving). Only
     *       {@link java.nio.file.StandardCopyOption#ATOMIC_MOVE ATOMIC_MOVE}, which works only within one
     *       volume, keeps the destination intact when the move fails.</li>
     * </ul>
     *
     * <p>If {@code to} is another name of the existing regular file {@code from} (as determined by
     * {@link java.nio.file.Files#isSameFile(Path, Path)}), only the rename is attempted, because the copy+delete
     * fallback would truncate the file and then delete it. A rename that succeeds (for example onto a {@code "./"}
     * spelling of the same name) completes as usual; when it fails (for example onto a UNC or mapped-drive alias on
     * Windows) an {@link IllegalArgumentException} is thrown and the file is left untouched.
     *
     * <p><b>{@link java.nio.file.Path} equivalent:</b> {@link java.nio.file.Files#move}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Rename a file
     * Files.move(new File("old_name.txt"), new File("new_name.txt"));
     *
     * // Move to different directory
     * Files.move(new File("file.txt"), new File("archive/file.txt"));
     * }</pre>
     *
     * @param from the source file.
     * @param to the destination file (must be the complete target path, not just a directory).
     * @throws NullPointerException if a reference argument is {@code null}.
     * @throws IllegalArgumentException if {@code from.equals(to)}, or if {@code to} is another name of the existing regular
     *         file {@code from} that {@link File#renameTo(File)} cannot move onto.
     * @throws IOException if checking whether both files are the same fails, or if renaming fails and the fallback cannot
     *         copy the contents or delete the original file;
     *         in that case {@code to} may have been overwritten or deleted, while {@code from} is left in place.
     */
    public static void move(final File from, final File to) throws NullPointerException, IllegalArgumentException, IOException {
        Objects.requireNonNull(from);
        Objects.requireNonNull(to);

        // Guava falls back to copy + delete when renameTo fails. When to is another name of the same existing file that
        // renameTo cannot move onto (a UNC or mapped-drive alias on Windows, a bind mount on Linux), that copy truncates
        // the file to 0 bytes and the delete then removes it, without any exception. Only the rename is tried for it.
        if (!from.equals(to) && from.isFile() && to.exists() && isSameFile(from, to)) {
            if (!from.renameTo(to)) {
                throw new IllegalArgumentException("Source " + from + " and destination " + to + " refer to the same file");
            }

            return;
        }

        com.google.common.io.Files.move(from, to);
    }

    private static boolean isSameFile(final File file1, final File file2) throws IOException {
        final Path path1;
        final Path path2;

        try {
            path1 = file1.toPath();
            path2 = file2.toPath();
        } catch (final InvalidPathException e) {
            // java.io accepts names the Path parser rejects (on Windows an NTFS alternate data stream such as "a.txt:s"), so
            // there is no Path identity to compare. The callers then fall through to Guava, which opens plain streams and
            // copied such a name at r9620, instead of letting the unchecked exception escape.
            return false;
        }

        return java.nio.file.Files.isSameFile(path1, path2);
    }

    /**
     * Reads all the lines from a file. The lines do not include line-termination characters, but
     * do include other leading and trailing whitespace.
     *
     * <p>This method returns a mutable {@code List}. For a Guava {@link com.google.common.collect.ImmutableList}
     * (not the {@link ImmutableList} of this library), use {@code Files.asCharSource(file, charset).readLines()}.
     *
     * <p>This method is intended for simple cases where it is convenient to read all lines
     * in a single operation. It is not intended for reading large files.
     *
     * <p><b>{@link java.nio.file.Path} equivalent:</b> {@link
     * java.nio.file.Files#readAllLines(java.nio.file.Path, Charset)}.
     *
     * <p><b>Note:</b> {@link #readAllLines(File, Charset)} is the {@code java.nio.file.Files}-backed
     * sibling of this Guava-backed method. Both return a mutable {@link List} of lines with terminators
     * stripped, but they differ on undecodable input: this method replaces malformed or unmappable bytes with
     * U+FFFD and never fails on them, whereas {@code readAllLines} rejects them with a
     * {@link java.nio.charset.CharacterCodingException} ({@link java.nio.charset.MalformedInputException} or
     * {@link java.nio.charset.UnmappableCharacterException}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> lines = Files.readLines(new File("data.txt"), StandardCharsets.UTF_8);
     * for (String line : lines) {
     *     System.out.println(line);
     * }
     * }</pre>
     *
     * @param file the file to read from.
     * @param charset the charset used to decode the input stream; see {@link StandardCharsets} for
     *     helpful predefined constants.
     * @return a mutable {@link List} containing all the lines.
     * @throws NullPointerException if a reference argument is {@code null}.
     * @throws IOException if opening the file, reading its characters or closing its reader fails
     * @see #readAllLines(File, Charset)
     * @see #readAllLines(File)
     */
    public static List<String> readLines(final File file, final Charset charset) throws NullPointerException, IOException {
        return com.google.common.io.Files.readLines(file, charset);
    }

    /**
     * Fully maps a file read-only in to memory as per {@link
     * FileChannel#map(java.nio.channels.FileChannel.MapMode, long, long)}.
     * This creates a memory-mapped byte buffer that reflects the contents of the file.
     *
     * <p>Files are mapped from offset 0 to its length.
     *
     * <p>This only works for files ≤ {@link Integer#MAX_VALUE} bytes.
     *
     * <p>Memory-mapped files can offer significant performance benefits for certain operations,
     * but they also consume virtual memory space and may not be suitable for all use cases.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MappedByteBuffer buffer = Files.map(new File("data.bin"));
     * int firstInt = buffer.getInt();
     * }</pre>
     *
     * @param file the file to map.
     * @return a read-only buffer reflecting {@code file}.
     * @throws NullPointerException if a reference argument is {@code null}.
     * @throws FileNotFoundException if the {@code file} does not exist.
     * @throws IOException if opening, sizing, mapping, or closing the file fails.
     * @throws IllegalArgumentException if the file is larger than {@link Integer#MAX_VALUE} bytes.
     * @see FileChannel#map(MapMode, long, long)
     */
    public static MappedByteBuffer map(final File file) throws NullPointerException, FileNotFoundException, IOException, IllegalArgumentException {
        return com.google.common.io.Files.map(file);
    }

    /**
     * Fully maps a file in to memory as per {@link
     * FileChannel#map(java.nio.channels.FileChannel.MapMode, long, long)} using the requested {@link
     * MapMode}. This allows for read-only, read-write, or private (copy-on-write) mappings.
     *
     * <p>Files are mapped from offset 0 to its length.
     *
     * <p>This only works for files ≤ {@link Integer#MAX_VALUE} bytes.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a read-write mapping
     * MappedByteBuffer buffer = Files.map(new File("data.bin"), MapMode.READ_WRITE);
     * buffer.putInt(0, 42);   // writes an int at the beginning of the file
     * }</pre>
     *
     * <p>A missing file is handled per mode: in {@link MapMode#READ_ONLY} it is an error; in
     * {@link MapMode#READ_WRITE} or {@link MapMode#PRIVATE} the file is opened read-write, which
     * <i>creates</i> it empty, and a zero-capacity buffer is returned.
     *
     * @param file the file to map.
     * @param mode the mode to use when mapping {@code file} (READ_ONLY, READ_WRITE, or PRIVATE).
     * @return a buffer reflecting {@code file}.
     * @throws NullPointerException if {@code file} or {@code mode} is {@code null}.
     * @throws FileNotFoundException if the {@code file} does not exist and {@code mode} is {@link MapMode#READ_ONLY}; in {@code READ_WRITE} or
     *         {@code PRIVATE} mode a missing file is created empty and a zero-capacity buffer is returned instead.
     * @throws IOException if opening, sizing, mapping, or closing the file fails.
     * @throws IllegalArgumentException if the file is larger than {@link Integer#MAX_VALUE} bytes.
     * @see FileChannel#map(MapMode, long, long)
     */
    public static MappedByteBuffer map(final File file, final MapMode mode)
            throws NullPointerException, FileNotFoundException, IOException, IllegalArgumentException {
        return com.google.common.io.Files.map(file, mode);
    }

    /**
     * Maps a file in to memory as per {@link FileChannel#map(java.nio.channels.FileChannel.MapMode,
     * long, long)} using the requested {@link MapMode}. This method allows you to specify the
     * size of the mapping, which can be different from the file's current size. A {@code size}
     * larger than the file only works in {@link MapMode#READ_WRITE} or {@link MapMode#PRIVATE} mode
     * (the file is extended to {@code size}); in {@link MapMode#READ_ONLY} mode it fails with an
     * {@link IOException} ("Channel not open for writing").
     *
     * <p>Files are mapped from offset 0 to {@code size}.
     *
     * <p>If the mode is {@link MapMode#READ_WRITE} or {@link MapMode#PRIVATE} and the file does not
     * exist, it will be created with the requested {@code size}. Thus, this method is useful for
     * creating memory mapped files which do not yet exist.
     *
     * <p>The requested mapping size must not exceed {@link Integer#MAX_VALUE} bytes;
     * the file itself may be larger.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a new 1MB memory-mapped file
     * MappedByteBuffer buffer = Files.map(new File("new.bin"), MapMode.READ_WRITE, 1024 * 1024);
     * }</pre>
     *
     * @param file the file to map.
     * @param mode the mode to use when mapping {@code file}.
     * @param size the number of bytes to map starting from offset 0.
     * @return a buffer reflecting {@code file}.
     * @throws IllegalArgumentException if {@code size} is negative or exceeds {@link Integer#MAX_VALUE}; both are checked
     *         before {@code file} is opened, so nothing is created and they take precedence over a missing file. The
     *         checks keep Guava's order: a negative {@code size} is reported before a {@code null} argument, an oversize
     *         after it.
     * @throws NullPointerException if {@code file} or {@code mode} is {@code null}; reported before an oversize {@code size}.
     * @throws FileNotFoundException if the {@code file} does not exist and {@code mode} is {@link MapMode#READ_ONLY}.
     * @throws IOException if opening or mapping the file fails, including a requested size beyond the file length in {@link
     *         MapMode#READ_ONLY} mode
     * @see FileChannel#map(MapMode, long, long)
     */
    public static MappedByteBuffer map(final File file, final MapMode mode, final long size)
            throws IllegalArgumentException, NullPointerException, FileNotFoundException, IOException {
        // Guava pre-checks only size >= 0; the size > Integer.MAX_VALUE check happens inside FileChannel.map, after
        // RandomAccessFile has already created a missing file in READ_WRITE / PRIVATE mode.
        if (size < 0) {
            throw new IllegalArgumentException("size (" + size + ") may not be negative");
        }

        // Guava runs checkNotNull(file) / checkNotNull(mode) after its own size >= 0 check but
        // before FileChannel.map detects an oversize, so a null argument combined with an oversize must still report
        // the NullPointerException first (base order), not the IllegalArgumentException hoisted below.
        Objects.requireNonNull(file);
        Objects.requireNonNull(mode);

        if (size > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("size (" + size + ") exceeds Integer.MAX_VALUE");
        }

        return com.google.common.io.Files.map(file, mode, size);
    }

    /**
     * Returns the lexically cleaned form of the path name, <i>usually</i> (but not always) equivalent
     * to the original. The following heuristics are used:
     *
     * <ul>
     *   <li>empty string becomes .
     *   <li>. stays as .
     *   <li>fold out ./
     *   <li>fold out ../ when possible
     *   <li>collapse multiple slashes
     *   <li>delete trailing slashes (unless the path is just "/")
     * </ul>
     *
     * <p>These heuristics do not always match the behavior of the filesystem. In particular, consider
     * the path {@code a/../b}, which {@code simplifyPath} will change to {@code b}. If {@code a} is a
     * symlink to {@code x}, {@code a/../b} may refer to a sibling of {@code x}, rather than the
     * sibling of {@code a} referred to by {@code b}.
     *
     * <p><b>Differs from {@link IOUtil#simplifyPath(String)}:</b> this Guava-backed method knows only Unix
     * paths. Backslashes are not separators ({@code "a\\..\\b"} is returned unchanged), a Windows drive is an
     * ordinary first segment that {@code ..} can remove ({@code "C:/a/../../b"} and {@code "C:/../b"} become the
     * <i>relative</i> path {@code "b"}), a UNC prefix loses its second slash and its share
     * ({@code "//host/share/../x"} becomes the local path {@code "/host/x"}), and {@code null} throws. IOUtil's
     * twin normalizes backslashes, keeps the drive and UNC roots ({@code "C:/b"}, {@code "//host/share/x"}) and
     * maps {@code null} to {@code "."}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String cleaned = Files.simplifyPath("/foo//bar/../baz/./");
     * // Returns: "/foo/baz"
     *
     * String relative = Files.simplifyPath("C:/a/../../b");
     * // Returns: "b" (the drive is dropped; IOUtil.simplifyPath returns "C:/b")
     * }</pre>
     *
     * @param pathname the Unix-style path to simplify; backslashes are ordinary filename characters.
     * @return the simplified path.
     * @throws NullPointerException if a reference argument is {@code null}.
     */
    public static String simplifyPath(final String pathname) throws NullPointerException {
        return com.google.common.io.Files.simplifyPath(pathname);
    }

    /**
     * Returns the file name without its
     * <a href="http://en.wikipedia.org/wiki/Filename_extension">file extension</a> or path. This is
     * similar to the {@code basename} unix command. The result does not include the '{@code .}'.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String name = Files.getNameWithoutExtension("/home/user/document.pdf");
     * // Returns: "document"
     *
     * String name2 = Files.getNameWithoutExtension("archive.tar.gz");
     * // Returns: "archive.tar"
     * }</pre>
     *
     * <p><b>Differs from {@link IOUtil#getNameWithoutExtension(String)}:</b> this method drops the directory part
     * (the name is taken from {@link File#getName()}, so the platform's separator rules apply and a trailing
     * separator is ignored: {@code "a/b.c/"} gives {@code "b"}), whereas IOUtil's twin only strips the extension
     * and keeps the path ({@code "/home/user/document.pdf"} gives {@code "/home/user/document"}) and returns
     * {@code null} for {@code null} instead of throwing.
     *
     * @param file the name of the file to trim the extension from. This can be either a fully
     *     qualified file name (including a path) or just a file name.
     * @return the file name without its path or extension.
     * @throws NullPointerException if a reference argument is {@code null}.
     */
    public static String getNameWithoutExtension(final String file) throws NullPointerException {
        return com.google.common.io.Files.getNameWithoutExtension(file);
    }

    /**
     * Returns the file name without its
     * <a href="http://en.wikipedia.org/wiki/Filename_extension">file extension</a> or path. This is
     * similar to the {@code basename} unix command. The result does not include the '{@code .}'.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Path path = Paths.get("/home/user/document.pdf");
     * String name = Files.getNameWithoutExtension(path);
     * // Returns: "document"
     * }</pre>
     *
     * @param path the path whose file name should be extracted without extension.
     * @return the file name without its extension, or {@code ""} if {@code path} has no file name (a root such
     *     as {@code "/"} or {@code "C:\\"}, or the empty path).
     * @throws NullPointerException if a reference argument is {@code null}.
     */
    public static String getNameWithoutExtension(final Path path) throws NullPointerException {
        return com.google.common.io.MoreFiles.getNameWithoutExtension(path);
    }

    /**
     * Returns the <a href="http://en.wikipedia.org/wiki/Filename_extension">file extension</a> for
     * the given file name, or the empty string if the file has no extension. The result does not
     * include the '{@code .}'.
     *
     * <p><b>Note:</b> This method simply returns everything after the last '{@code .}' in the file's
     * name as determined by {@link File#getName}. It does not account for any filesystem-specific
     * behavior that the {@link File} API does not already account for. For example, on NTFS it will
     * report {@code "txt"} as the extension for the filename {@code "foo.exe:.txt"} even though NTFS
     * will drop the {@code ":.txt"} part of the name when the file is actually created on the
     * filesystem due to NTFS's
     * <a href="https://learn.microsoft.com/en-us/archive/blogs/askcore/alternate-data-streams-in-ntfs">Alternate
     * Data Streams</a>.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String ext1 = Files.getFileExtension("document.pdf");
     * // Returns: "pdf"
     *
     * String ext2 = Files.getFileExtension("archive.tar.gz");
     * // Returns: "gz"
     *
     * String ext3 = Files.getFileExtension("README");
     * // Returns: ""
     * }</pre>
     *
     * <p><b>Differs from {@link IOUtil#getFileExtension(String)}:</b> both methods ignore trailing separators,
     * but this method uses {@link File#getName()} with platform-specific separator rules (so on Unix/Linux
     * {@code "a.b\\c"} yields {@code "b\\c"} here whereas IOUtil's twin always treats both {@code '/'} and
     * {@code '\\'} as separators and returns {@code ""}). This method also throws {@link NullPointerException}
     * on {@code null} (IOUtil returns {@code null}) and does not reject NUL bytes (IOUtil throws
     * {@link IllegalArgumentException}).
     *
     * @param fullName the file name to extract the extension from.
     * @return the file extension (without the dot), or empty string if none.
     * @throws NullPointerException if a reference argument is {@code null}.
     */
    public static String getFileExtension(final String fullName) throws NullPointerException {
        return com.google.common.io.Files.getFileExtension(fullName);
    }

    /**
     * Returns the <a href="http://en.wikipedia.org/wiki/Filename_extension">file extension</a> for
     * the file at the given path, or the empty string if the file has no extension. The result does
     * not include the '{@code .}'.
     *
     * <p><b>Note:</b> This method simply returns everything after the last '{@code .}' in the file's
     * name as determined by {@link Path#getFileName}. It does not account for any filesystem-specific
     * behavior that the {@link Path} API does not already account for. For example, on NTFS it will
     * report {@code "txt"} as the extension for the filename {@code "foo.exe:.txt"} even though NTFS
     * will drop the {@code ":.txt"} part of the name when the file is actually created on the
     * filesystem due to NTFS's
     * <a href="https://learn.microsoft.com/en-us/archive/blogs/askcore/alternate-data-streams-in-ntfs">Alternate
     * Data Streams</a>.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Path path = Paths.get("/home/user/document.pdf");
     * String ext = Files.getFileExtension(path);
     * // Returns: "pdf"
     * }</pre>
     *
     * @param path the path whose file extension should be extracted.
     * @return the file extension (without the dot), or empty string if none or if {@code path} has no file name
     *     (a root such as {@code "/"} or {@code "C:\\"}, or the empty path).
     * @throws NullPointerException if a reference argument is {@code null}.
     */
    public static String getFileExtension(final Path path) throws NullPointerException {
        return com.google.common.io.MoreFiles.getFileExtension(path);
    }

    /**
     * Returns the library {@link Traverser} instance for the file and directory tree. The returned
     * traverser starts from a {@link File} and will return all files and directories it encounters.
     *
     * <p><b>Note:</b> the returned type is the package's own
     * {@link com.landawn.abacus.guava.Traverser}, whose traversal methods return a
     * {@link com.landawn.abacus.util.stream.Stream} (not a Guava {@code Iterable}). This is a thin
     * accessor for the shared constant {@link Traverser#FILES}.
     *
     * <p><b>Warning:</b> {@code File} provides no support for symbolic links, and as such there is no
     * way to ensure that a symbolic link to a directory is not followed when traversing the tree. In
     * this case, streams created by this traverser could contain files that are outside the
     * given directory or even be infinite if there is a symbolic link loop.
     *
     * <p>If available, consider using {@link #pathTraverser()} instead. It behaves the same
     * except that it doesn't follow symbolic links and returns {@code Path} instances.
     *
     * <p>If the {@link File} passed to one of the {@link Traverser} methods does not exist or is not
     * a directory, no exception will be thrown and the returned stream will contain a
     * single element: that file.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Depth-first traversal
     * Files.fileTraverser().depthFirstPreOrder(new File("/")).forEach(System.out::println);
     * // may stream files with the paths: ["/", "/etc", "/etc/config.txt", "/etc/fonts", "/home", "/home/alice", ...]
     *
     * // Breadth-first traversal
     * Traverser<File> traverser = Files.fileTraverser();
     * traverser.breadthFirst(new File("/home/user"))
     *     .forEach(file -> System.out.println(file.getPath()));
     * }</pre>
     *
     * @return a traverser for traversing file trees starting from File objects.
     * @see Traverser#FILES
     * @see #pathTraverser()
     */
    public static Traverser<File> fileTraverser() {
        return Traverser.FILES;
    }

    /**
     * Returns the library {@link Traverser} instance for the file and directory tree. The returned
     * traverser starts from a {@link Path} and will return all files and directories it encounters.
     *
     * <p><b>Note:</b> the returned type is the package's own
     * {@link com.landawn.abacus.guava.Traverser}, whose traversal methods return a
     * {@link com.landawn.abacus.util.stream.Stream} (not a Guava {@code Iterable}). This is a thin
     * accessor for the shared constant {@link Traverser#PATHS}.
     *
     * <p>The returned traverser attempts to avoid following symbolic links to directories. However,
     * the traverser cannot guarantee that it will not follow symbolic links to directories as it is
     * possible for a directory to be replaced with a symbolic link between checking if the file is a
     * directory and actually reading the contents of that directory.
     *
     * <p>If the {@link Path} passed to one of the traversal methods does not exist or is not a
     * directory, no exception will be thrown and the returned stream will contain a single
     * element: that path.
     *
     * <p>A {@link DirectoryIteratorException} (wrapping the {@link IOException}) is thrown if a
     * directory's contents cannot be read. For the start path itself it is thrown by the traversal
     * method (Guava lists every start node up front to validate it, and lists it again during
     * traversal); for a descendant directory it is thrown while consuming the stream. See
     * {@link Traverser} for the eager start-node validation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Traverser<Path> traverser = Files.pathTraverser();
     * traverser.depthFirstPreOrder(Paths.get("/")).forEach(System.out::println);
     * // may stream the paths: ["/", "/etc", "/etc/config.txt", "/etc/fonts", "/home", "/home/alice", ...]
     *
     * traverser.breadthFirst(Paths.get("/home/user")).forEach(System.out::println);
     * }</pre>
     *
     * @return a traverser for traversing file trees starting from Path objects.
     * @see Traverser#PATHS
     * @see #fileTraverser()
     */
    public static Traverser<Path> pathTraverser() {
        return Traverser.PATHS;
    }

    /**
     * Returns an immutable list of paths to the entries (files and immediate subdirectories) contained in the given directory.
     * The returned list does not include the directory itself, and does not recurse into subdirectories.
     * Hidden files are included in the results.
     *
     * <p>The order of the returned files is not specified and may vary between invocations
     * or platforms.
     *
     * <p><b>Note on immutability:</b> unlike the line readers {@link #readLines(File, Charset)} /
     * {@link #readAllLines(File, Charset)} (which return a mutable {@link List}), this method returns
     * an {@link ImmutableList} — mirroring Guava's {@code MoreFiles.listFiles}. To obtain a mutable
     * copy, wrap the result, e.g. {@code new ArrayList<>(Files.listFiles(dir))}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableList<Path> files = Files.listFiles(Paths.get("/home/user"));
     * for (Path file : files) {
     *     System.out.println(file.getFileName());
     * }
     * }</pre>
     *
     * @param directory the directory whose entries should be listed
     * @return an immutable list of paths to the entries (files and immediate subdirectories) in the directory
     * @throws NullPointerException if a reference argument is {@code null}.
     * @throws NoSuchFileException if the file does not exist <i>(optional specific exception)</i>
     * @throws NotDirectoryException if the file could not be opened because it is not a directory <i>(optional specific exception)</i>
     * @throws IOException if opening, reading, or closing the directory stream fails.
     * @see IOUtil#listFiles(File)
     */
    public static ImmutableList<Path> listFiles(final Path directory) throws NullPointerException, NoSuchFileException, NotDirectoryException, IOException {
        return ImmutableList.wrap(com.google.common.io.MoreFiles.listFiles(directory));
    }

    /**
     * Deletes the file or directory at the given {@code path} recursively. Deletes symbolic links,
     * not their targets (subject to the caveat below).
     *
     * <p>If an I/O exception occurs attempting to read, open or delete any file under the given
     * directory, this method skips that file and continues. All such exceptions are collected and,
     * after attempting to delete all files, an {@code IOException} is thrown containing those
     * exceptions as {@linkplain Throwable#getSuppressed() suppressed exceptions}.
     *
     * <p><b>Warning: Security of recursive deletes</b>
     *
     * <p>On a file system that supports symbolic links and does <i>not</i> support {@link
     * SecureDirectoryStream}, it is possible for a recursive delete to delete files and directories
     * that are <i>outside</i> the directory being deleted. This can happen if, after checking that a
     * file is a directory (and not a symbolic link), that directory is replaced by a symbolic link to
     * an outside directory before the call that opens the directory to read its entries.
     *
     * <p>By default, this method throws {@link InsecureRecursiveDeleteException} if it can't
     * guarantee the security of recursive deletes. If you wish to allow the recursive deletes anyway,
     * pass {@link RecursiveDeleteOption#ALLOW_INSECURE} to this method to override that behavior.
     *
     * <p><b>Windows and other file systems without {@link SecureDirectoryStream}:</b> the option is
     * effectively mandatory there - without it the no-option form throws
     * {@link InsecureRecursiveDeleteException} for a regular file, a directory, and even a path
     * that does not exist, because the insecure check runs before {@code path} itself is touched.
     * Only with {@link RecursiveDeleteOption#ALLOW_INSECURE} does a missing path yield the
     * {@link NoSuchFileException} below. The one exception is a missing <i>parent</i> directory:
     * the parent of {@code path} is opened first (to detect {@code SecureDirectoryStream} support),
     * so if it does not exist a {@link NoSuchFileException} is thrown with or without the option.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Secure recursive delete - only on file systems with SecureDirectoryStream (Linux/macOS);
     * // on Windows this throws InsecureRecursiveDeleteException whenever the parent directory exists
     * Files.deleteRecursively(Paths.get("/tmp/old_data"));
     *
     * // Recursive delete on insecure file systems (required on Windows)
     * Files.deleteRecursively(Paths.get("/tmp/old_data"), RecursiveDeleteOption.ALLOW_INSECURE);
     * }</pre>
     *
     * @param path the path to delete (file or directory).
     * @param options optional delete options, such as {@link RecursiveDeleteOption#ALLOW_INSECURE}.
     * @throws NullPointerException if {@code path} is null, or {@code options} is null when the file system requires checking permission for insecure
     *         deletion.
     * @throws InsecureRecursiveDeleteException if the security of recursive deletes can't be guaranteed for the file system and {@link
     *         RecursiveDeleteOption#ALLOW_INSECURE} was not specified - thrown before the existence of {@code path} is checked
     *         (but after its parent directory has been opened).
     * @throws NoSuchFileException if {@code path} or its parent directory does not exist <i>(optional specific exception)</i>; on a file
     *         system without {@link SecureDirectoryStream} a missing {@code path} whose parent exists is only reported when
     *         {@link RecursiveDeleteOption#ALLOW_INSECURE} is given.
     * @throws IOException if {@code path} or any file in the subtree rooted at it can't be deleted for any reason.
     */
    public static void deleteRecursively(final Path path, final RecursiveDeleteOption... options)
            throws NullPointerException, InsecureRecursiveDeleteException, NoSuchFileException, IOException {
        com.google.common.io.MoreFiles.deleteRecursively(path, options);
    }

    /**
     * Deletes all files within the directory at the given {@code path} {@linkplain #deleteRecursively
     * recursively}. Does not delete the directory itself. Deletes symbolic links, not their targets
     * (subject to the caveat below). If {@code path} itself is a symbolic link to a directory, that
     * link is followed and the contents of the directory it targets are deleted.
     *
     * <p>If an I/O exception occurs attempting to read, open or delete any file under the given
     * directory, this method skips that file and continues. All such exceptions are collected and,
     * after attempting to delete all files, an {@code IOException} is thrown containing those
     * exceptions as {@linkplain Throwable#getSuppressed() suppressed exceptions}.
     *
     * <p><b>Warning: Security of recursive deletes</b>
     *
     * <p>On a file system that supports symbolic links and does <i>not</i> support {@link
     * SecureDirectoryStream}, it is possible for a recursive delete to delete files and directories
     * that are <i>outside</i> the directory being deleted. This can happen if, after checking that a
     * file is a directory (and not a symbolic link), that directory is replaced by a symbolic link to
     * an outside directory before the call that opens the directory to read its entries.
     *
     * <p>By default, this method throws {@link InsecureRecursiveDeleteException} if it can't
     * guarantee the security of recursive deletes. If you wish to allow the recursive deletes anyway,
     * pass {@link RecursiveDeleteOption#ALLOW_INSECURE} to this method to override that behavior.
     *
     * <p><b>Windows and other file systems without {@link SecureDirectoryStream}:</b> the no-option
     * form always throws {@link InsecureRecursiveDeleteException} for an existing directory; pass
     * {@link RecursiveDeleteOption#ALLOW_INSECURE}. (Unlike {@link #deleteRecursively}, this method
     * opens {@code path} first, so a missing path yields {@link NoSuchFileException} and a regular
     * file {@link NotDirectoryException} even without the option.)
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Empty a directory but keep the directory itself
     * // (add RecursiveDeleteOption.ALLOW_INSECURE on Windows - see above)
     * Path tempDir = Paths.get("/tmp/working");
     * Files.deleteDirectoryContents(tempDir);
     * // tempDir still exists but is now empty
     * }</pre>
     *
     * @param path the directory whose contents should be deleted.
     * @param options optional delete options, such as {@link RecursiveDeleteOption#ALLOW_INSECURE}.
     * @throws NullPointerException if {@code path} is null, or {@code options} is null when the file system requires checking permission for insecure
     *         deletion.
     * @throws NoSuchFileException if {@code path} does not exist <i>(optional specific exception)</i>.
     * @throws NotDirectoryException if the file at {@code path} is not a directory <i>(optional specific exception)</i>.
     * @throws InsecureRecursiveDeleteException if the security of recursive deletes can't be guaranteed for the file system and {@link
     *         RecursiveDeleteOption#ALLOW_INSECURE} was not specified.
     * @throws IOException if one or more files can't be deleted for any reason.
     */
    public static void deleteDirectoryContents(final Path path, final RecursiveDeleteOption... options)
            throws NullPointerException, NoSuchFileException, NotDirectoryException, InsecureRecursiveDeleteException, IOException {
        com.google.common.io.MoreFiles.deleteDirectoryContents(path, options);
    }

    /**
     * Returns a predicate that returns the result of {@link java.nio.file.Files#isDirectory(Path,
     * LinkOption...)} on input paths with the given link options. This is useful for filtering
     * collections of paths.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Path> directories = paths.stream()
     *     .filter(Files.isDirectory())
     *     .collect(Collectors.toList());
     *
     * // Don't follow symbolic links
     * Predicate<Path> isRealDir = Files.isDirectory(LinkOption.NOFOLLOW_LINKS);
     * }</pre>
     *
     * @param options link options to use when checking if a path is a directory.
     * @return a predicate that tests if a path is a directory.
     * @throws NullPointerException if a reference argument is {@code null}.
     */
    public static Predicate<Path> isDirectory(final LinkOption... options) throws NullPointerException {
        return com.google.common.io.MoreFiles.isDirectory(options);
    }

    /**
     * Returns a predicate that returns the result of {@link java.nio.file.Files#isRegularFile(Path,
     * LinkOption...)} on input paths with the given link options. This is useful for filtering
     * collections of paths.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Path> regularFiles = paths.stream()
     *     .filter(Files.isRegularFile())
     *     .collect(Collectors.toList());
     *
     * // Don't follow symbolic links
     * Predicate<Path> isRealFile = Files.isRegularFile(LinkOption.NOFOLLOW_LINKS);
     * }</pre>
     *
     * @param options link options to use when checking if a path is a regular file.
     * @return a predicate that tests if a path is a regular file.
     * @throws NullPointerException if a reference argument is {@code null}.
     */
    public static Predicate<Path> isRegularFile(final LinkOption... options) throws NullPointerException {
        return com.google.common.io.MoreFiles.isRegularFile(options);
    }

    /**
     * Reads all bytes from a file into a byte array. The method ensures that the file is closed when
     * all bytes have been read or an I/O error, or other runtime exception, is thrown.
     *
     * <p>This method is intended for simple cases where it is convenient to read all bytes
     * into a byte array. It is not intended for reading large files.
     *
     * <p>This method is equivalent to: {@link java.nio.file.Files#readAllBytes(Path)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] data = Files.readAllBytes(new File("image.jpg"));
     * }</pre>
     *
     * @param   file the file to read from.
     * @return  a byte array containing the content read from the file.
     * @throws NullPointerException if a reference argument is {@code null}.
     * @throws FileNotFoundException if {@code file}'s name cannot be converted to a {@link Path} (for example it
     *         contains a NUL character, or on Windows one of {@code ? * < > | "}); the
     *         {@link InvalidPathException} is the cause. The Guava-backed siblings also report those names with a
     *         {@code FileNotFoundException}; a name only the {@code Path} parser rejects (on Windows an NTFS alternate
     *         data stream such as {@code "a.txt:s"}) is readable through them.
     * @throws IOException if opening the file, reading its bytes or closing the input channel fails
     * @throws SecurityException if a security manager is installed and denies read access to the file
     * @throws OutOfMemoryError if the file is too large to fit into memory, for example larger than {@code 2GB}
     * @see #readString(File)
     * @see java.nio.file.Files#readAllBytes(Path)
     * @see IOUtil#readAllBytes(File)
     */
    public static byte[] readAllBytes(final File file) throws NullPointerException, FileNotFoundException, IOException, SecurityException, OutOfMemoryError {
        return java.nio.file.Files.readAllBytes(toPath(file));
    }

    /**
     * Reads all content from a file into a string using UTF-8 charset. The method ensures
     * that the file is closed when all bytes have been read or an I/O error, or other runtime
     * exception, is thrown.
     *
     * <p>This method is intended for simple cases where it is convenient to read all content
     * into a string. It is not intended for reading large files.
     *
     * <p>This method is equivalent to: {@code readString(file, StandardCharsets.UTF_8)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String content = Files.readString(new File("config.json"));
     * }</pre>
     *
     * <p>Unlike the Guava-backed {@code asCharSource(file, charset).read()} (and
     * {@link IOUtil#readAllToString(File)}), which replace malformed input with U+FFFD, this
     * JDK-backed method rejects undecodable bytes with a {@link java.nio.charset.MalformedInputException}
     * (an {@code IOException}) - for example, a Latin-1 file containing a lone {@code 0xE9} byte.
     *
     * @param file the file to read from.
     * @return a string containing the content read from the file.
     * @throws NullPointerException if {@code file} is {@code null}.
     * @throws MalformedInputException if the file's bytes are not decodable as UTF-8.
     * @throws FileNotFoundException if {@code file}'s name cannot be converted to a {@link Path} (for example it
     *         contains a NUL character, or on Windows one of {@code ? * < > | "}); the
     *         {@link InvalidPathException} is the cause. The Guava-backed siblings also report those names with a
     *         {@code FileNotFoundException}; a name only the {@code Path} parser rejects (on Windows an NTFS alternate
     *         data stream such as {@code "a.txt:s"}) is readable through them.
     * @throws IOException if opening the file, reading its bytes or closing the input channel fails
     * @throws SecurityException in the case of the default provider, and a security manager is installed, the
     *         {@link SecurityManager#checkRead(String) checkRead} method is invoked.
     * @throws OutOfMemoryError if the file is extremely large, for example larger than {@code 2GB}.
     * @see #readString(File, Charset)
     * @see java.nio.file.Files#readString(Path)
     * @see IOUtil#readAllToString(File)
     */
    public static String readString(final File file)
            throws NullPointerException, MalformedInputException, FileNotFoundException, IOException, SecurityException, OutOfMemoryError {
        return readString(file, Charsets.UTF_8);
    }

    /**
     * Reads all content from a file into a string using the given character set. The method ensures
     * that the file is closed when all bytes have been read or an I/O error, or other runtime
     * exception, is thrown.
     *
     * <p>This method is intended for simple cases where it is convenient to read all content
     * into a string. It is not intended for reading large files.
     *
     * <p>This method is equivalent to: {@link java.nio.file.Files#readString(Path, Charset)}.
     *
     * <p>Unlike the Guava-backed {@code asCharSource(file, charset).read()} (and
     * {@link IOUtil#readAllToString(File, Charset)}), which replace malformed input with U+FFFD, this
     * JDK-backed method rejects undecodable bytes with a {@link java.nio.charset.CharacterCodingException}
     * (an {@code IOException}): a {@link java.nio.charset.MalformedInputException} for an invalid byte sequence,
     * or an {@link java.nio.charset.UnmappableCharacterException} for a byte value the charset leaves unmapped
     * (for example {@code 0x81} in {@code windows-1252}). Note the asymmetry with
     * {@link #writeString(File, CharSequence, Charset)}, which silently replaces unencodable characters.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String content = Files.readString(new File("document.txt"), StandardCharsets.ISO_8859_1);
     * }</pre>
     *
     * @param file the file to read from.
     * @param charset the character set used to decode the input stream; see {@link StandardCharsets} for
     *     helpful predefined constants.
     * @return a string containing the content read from the file.
     * @throws NullPointerException if {@code file} or {@code charset} is {@code null}.
     * @throws MalformedInputException if the file contains a byte sequence that is malformed in {@code charset}.
     * @throws java.nio.charset.UnmappableCharacterException if the file contains a byte value that {@code charset}
     *         does not map to a character (for example {@code 0x81} in {@code windows-1252}).
     * @throws FileNotFoundException if {@code file}'s name cannot be converted to a {@link Path} (for example it
     *         contains a NUL character, or on Windows one of {@code ? * < > | "}); the
     *         {@link InvalidPathException} is the cause. The Guava-backed siblings also report those names with a
     *         {@code FileNotFoundException}; a name only the {@code Path} parser rejects (on Windows an NTFS alternate
     *         data stream such as {@code "a.txt:s"}) is readable through them.
     * @throws IOException if opening the file, reading its bytes or closing the input channel fails
     * @throws SecurityException in the case of the default provider, and a security manager is installed, the
     *         {@link SecurityManager#checkRead(String) checkRead} method is invoked.
     * @throws OutOfMemoryError if the file is extremely large, for example, larger than {@code 2GB}.
     * @see java.nio.file.Files#readString(Path, Charset)
     * @see IOUtil#readAllToString(File, Charset)
     */
    public static String readString(final File file, final Charset charset)
            throws NullPointerException, MalformedInputException, FileNotFoundException, IOException, SecurityException, OutOfMemoryError {
        Objects.requireNonNull(file);
        Objects.requireNonNull(charset);

        return java.nio.file.Files.readString(toPath(file), charset);
    }

    /**
     * Writes the given character sequence to a file using UTF-8 charset, overwriting any existing content.
     *
     * <p>This is a convenience method equivalent to {@code asCharSink(file, StandardCharsets.UTF_8).write(from)}
     * and is the writing counterpart of {@link #readString(File)}. Well-formed Unicode text is
     * preserved; unpaired surrogates are written as the replacement byte {@code '?'}
     * (see {@link #writeString(File, CharSequence, Charset)}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Files.writeString(new File("document.txt"), "Hello, World!");
     * }</pre>
     *
     * @param file the file to write to.
     * @param from the character sequence to write.
     * @throws NullPointerException if {@code file} or {@code from} is {@code null}.
     * @throws IOException if opening the destination file, encoding or writing the supplied characters, or closing the writer fails
     * @see #writeString(File, CharSequence, Charset)
     * @see #readString(File)
     * @see #asCharSink(File, Charset, FileWriteMode...)
     * @see IOUtil#write(CharSequence, File)
     */
    public static void writeString(final File file, final CharSequence from) throws NullPointerException, IOException {
        writeString(file, from, Charsets.UTF_8);
    }

    /**
     * Writes the given character sequence to a file using the given character set, overwriting any existing content.
     *
     * <p>This is a convenience method equivalent to {@code asCharSink(file, charset).write(from)}
     * and is the writing counterpart of {@link #readString(File, Charset)}.
     *
     * <p><b>Lossy encoding:</b> characters that cannot be encoded in {@code charset} are replaced by
     * the charset's replacement (typically {@code '?'}) and <i>no exception is thrown</i> - e.g.
     * {@code writeString(f, "日本", ISO_8859_1)} writes the two bytes {@code "??"}. This differs from
     * {@link java.nio.file.Files#writeString(Path, CharSequence, Charset, java.nio.file.OpenOption...)},
     * which throws {@code UnmappableCharacterException}, and from {@link #readString(File, Charset)},
     * which throws on malformed input - the pair is strict on read and lossy on write.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Files.writeString(new File("document.txt"), "Hello, World!", StandardCharsets.ISO_8859_1);
     * }</pre>
     *
     * @param file the file to write to.
     * @param from the character sequence to write.
     * @param charset the character set used to encode the output; see {@link StandardCharsets} for
     *     helpful predefined constants.
     * @throws NullPointerException if {@code file}, {@code from} or {@code charset} is {@code null}.
     * @throws IOException if opening the destination file, encoding or writing the supplied characters, or closing the writer fails
     * @see #readString(File, Charset)
     * @see #asCharSink(File, Charset, FileWriteMode...)
     */
    public static void writeString(final File file, final CharSequence from, final Charset charset) throws NullPointerException, IOException {
        asCharSink(file, charset).write(from);
    }

    /**
     * Reads all lines from a file using UTF-8 charset. The lines do not include line-termination characters, but do include
     * other leading and trailing whitespace.
     *
     * <p>This method returns a mutable {@code List}. For a Guava {@link com.google.common.collect.ImmutableList}
     * (not the {@link ImmutableList} of this library), use {@code Files.asCharSource(file, StandardCharsets.UTF_8).readLines()};
     * note that it replaces malformed input with U+FFFD instead of throwing.
     *
     * <p>This method is intended for simple cases where it is convenient to read all lines
     * in a single operation. It is not intended for reading large files.
     *
     * <p>This method is equivalent to: {@code readAllLines(file, StandardCharsets.UTF_8)}.
     *
     * <p><b>{@link java.nio.file.Path} equivalent:</b> {@link
     * java.nio.file.Files#readAllLines(java.nio.file.Path, Charset)}.
     *
     * <p><b>Note:</b> this method is backed by {@code java.nio.file.Files}. Unlike the Guava-backed
     * {@link #readLines(File, Charset)} (and {@link IOUtil#readAllLines(File)}), which replace malformed
     * input with U+FFFD, this JDK-backed method rejects undecodable bytes with a
     * {@link java.nio.charset.MalformedInputException} (an {@code IOException}) - for example, a Latin-1
     * file containing a lone {@code 0xE9} byte. Both return a mutable {@link List} of lines with terminators
     * stripped; a UTF-8 byte-order mark is kept as U+FEFF at the start of the first line by both.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> lines = Files.readAllLines(new File("data.txt"));
     * for (String line : lines) {
     *     System.out.println(line);
     * }
     * }</pre>
     *
     * @param file the file to read from.
     * @return a mutable {@link List} containing all the lines.
     * @throws NullPointerException if {@code file} is {@code null}.
     * @throws MalformedInputException if the file's bytes are not decodable as UTF-8.
     * @throws FileNotFoundException if {@code file}'s name cannot be converted to a {@link Path} (for example it
     *         contains a NUL character, or on Windows one of {@code ? * < > | "}); the
     *         {@link InvalidPathException} is the cause. The Guava-backed siblings also report those names with a
     *         {@code FileNotFoundException}; a name only the {@code Path} parser rejects (on Windows an NTFS alternate
     *         data stream such as {@code "a.txt:s"}) is readable through them.
     * @throws IOException if opening or reading the file fails.
     * @throws SecurityException in the case of the default provider, and a security manager is installed, the
     *         {@link SecurityManager#checkRead(String) checkRead} method is invoked.
     * @see #readAllLines(File, Charset)
     * @see #readLines(File, Charset)
     * @see java.nio.file.Files#readAllLines(Path, Charset)
     * @see IOUtil#readAllLines(File)
     */
    public static List<String> readAllLines(final File file)
            throws NullPointerException, MalformedInputException, FileNotFoundException, IOException, SecurityException {
        return readAllLines(file, StandardCharsets.UTF_8);
    }

    /**
     * Reads all lines from a file using the given character set. The lines do not include line-termination
     * characters, but do include other leading and trailing whitespace.
     *
     * <p>This method returns a mutable {@code List}. For a Guava {@link com.google.common.collect.ImmutableList}
     * (not the {@link ImmutableList} of this library), use {@code Files.asCharSource(file, charset).readLines()};
     * note that it replaces malformed or unmappable input with U+FFFD instead of throwing.
     *
     * <p><b>{@link java.nio.file.Path} equivalent:</b> {@link
     * java.nio.file.Files#readAllLines(java.nio.file.Path, Charset)}.
     *
     * <p><b>Note:</b> this method is backed by {@code java.nio.file.Files}. Unlike the Guava-backed
     * {@link #readLines(File, Charset)} (and {@link IOUtil#readAllLines(File, Charset)}), which replace
     * malformed input with U+FFFD, this JDK-backed method rejects undecodable bytes with a
     * {@link java.nio.charset.CharacterCodingException} (an {@code IOException}): a
     * {@link java.nio.charset.MalformedInputException} for an invalid byte sequence, or an
     * {@link java.nio.charset.UnmappableCharacterException} for a byte value the charset leaves unmapped (for example
     * {@code 0x81} in {@code windows-1252}). Both return a mutable {@link List} of lines with terminators stripped.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Read all lines using a specific charset
     * List<String> lines = Files.readAllLines(new File("data.csv"), StandardCharsets.ISO_8859_1);
     *
     * // Process each line
     * for (String line : lines) {
     *     String[] fields = line.split(",");
     *     // Process fields
     * }
     * }</pre>
     *
     * @param file the file to read from.
     * @param charset the character set used to decode the input stream (see {@link StandardCharsets} for helpful predefined constants).
     * @return a mutable {@link List} containing all the lines from the file.
     * @throws NullPointerException if {@code file} or {@code charset} is {@code null}.
     * @throws MalformedInputException if the file contains a byte sequence that is malformed in {@code charset}.
     * @throws java.nio.charset.UnmappableCharacterException if the file contains a byte value that {@code charset}
     *         does not map to a character (for example {@code 0x81} in {@code windows-1252}).
     * @throws FileNotFoundException if {@code file}'s name cannot be converted to a {@link Path} (for example it
     *         contains a NUL character, or on Windows one of {@code ? * < > | "}); the
     *         {@link InvalidPathException} is the cause. The Guava-backed siblings also report those names with a
     *         {@code FileNotFoundException}; a name only the {@code Path} parser rejects (on Windows an NTFS alternate
     *         data stream such as {@code "a.txt:s"}) is readable through them.
     * @throws IOException if opening the file, reading its lines or closing its reader fails
     * @throws SecurityException in the case of the default provider, and a security manager is installed, the
     *         {@link SecurityManager#checkRead(String) checkRead} method is invoked to check read access to the file.
     * @see #readLines(File, Charset)
     * @see java.nio.file.Files#readAllLines(Path, Charset)
     * @see IOUtil#readAllLines(File, Charset)
     */
    public static List<String> readAllLines(final File file, final Charset charset)
            throws NullPointerException, MalformedInputException, FileNotFoundException, IOException, SecurityException {
        Objects.requireNonNull(file);
        Objects.requireNonNull(charset);

        return java.nio.file.Files.readAllLines(toPath(file), charset);
    }

    /**
     * A name-only alias for the enclosing {@link Files} class, provided to sidestep the very common
     * import clash on the simple name {@code Files}.
     *
     * <p>{@code Files} is an unusually overloaded type name: it is used by {@link java.nio.file.Files}
     * (JDK NIO.2), {@link com.google.common.io.Files} (Guava), and this facade
     * ({@link com.landawn.abacus.guava.Files}). A single source file can only import one of them by
     * its simple name; the others must be referenced by their fully qualified names. When another
     * {@code Files} is already imported, this nested class lets you reach every method of this facade
     * through {@code MoreFiles} after importing {@code com.landawn.abacus.guava.Files.MoreFiles},
     * as shown below, or through its fully qualified name.</p>
     *
     * <p>The name mirrors Guava's own {@code com.google.common.io.MoreFiles}, so callers already
     * familiar with that type have a similarly named entry point here.</p>
     *
     * <p>Because {@code MoreFiles} simply {@code extends Files}, it inherits all of the parent's
     * {@code public static} methods unchanged — there are no additional or overridden members. The two
     * types are therefore fully interchangeable; for example, {@code Files.MoreFiles.getFileExtension(path)}
     * behaves identically to {@code Files.getFileExtension(path)}. Like {@link Files}, this class is a stateless utility and
     * cannot be instantiated.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * import java.nio.file.Files;                   // JDK Files occupies the simple name
     * import com.landawn.abacus.guava.Files.MoreFiles;
     *
     * // Reach this facade's methods through the non-conflicting MoreFiles name
     * ByteSource source = MoreFiles.asByteSource(Paths.get("data.bin"));
     * byte[] bytes = Files.readAllBytes(Paths.get("data.bin")); // JDK Files, no clash
     * }</pre>
     *
     * @see Files
     * @see com.google.common.io.MoreFiles
     */
    public static final class MoreFiles extends Files {

        private MoreFiles() {
            // Utility class - prevent instantiation
        }
    }
}
