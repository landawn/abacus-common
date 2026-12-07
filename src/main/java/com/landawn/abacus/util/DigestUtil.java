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
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.ProviderException;

import com.landawn.abacus.annotation.MayReturnNull;

/**
 * Utility class for generating cryptographic message digests (hashes) using various algorithms.
 * This class provides convenient static methods for computing digests of byte arrays, {@link ByteBuffer}s,
 * {@link File}s, {@link Path}s, {@link RandomAccessFile}s, {@link InputStream}s, and strings using standard
 * algorithms like MD5, SHA-1, SHA-256, etc.
 *
 * <p>Algorithm-specific methods create a fresh {@link MessageDigest} for each call. Methods that
 * accept a caller-supplied digest do not synchronize access to it; callers must coordinate access
 * to shared digests and mutable input objects, including streams and buffers.</p>
 *
 * <p>Methods accepting a {@link MessageDigest} append the supplied data to any previously updated
 * data. The {@code digest} methods then finalize and reset that digest on success; the
 * {@code updateDigest} methods leave it ready for further updates. If reading or hashing fails,
 * the digest may contain a partial update and is not automatically reset.</p>
 *
 * <p><b>Conventions shared by every method here:</b></p>
 * <ul>
 *   <li>A {@code String} input is encoded as UTF-8 without Unicode normalization; an unpaired
 *       UTF-16 surrogate is rejected with {@link IllegalArgumentException}</li>
 *   <li>A {@code *Hex} method returns the digest as a <b>lowercase</b> hexadecimal string of exactly
 *       twice the digest's byte length</li>
 *   <li>An {@code InputStream} argument is read to EOF but is <b>never closed</b>; a {@code File} or
 *       {@code Path} argument is opened and closed by the method</li>
 *   <li>Arguments must not be {@code null} unless a method explicitly documents otherwise;
 *       the exception for a required {@code null} argument is documented by each method</li>
 *   <li>Every algorithm-specific method ({@code md2(..)}, {@code sha3_256(..)}, {@code sha512_256Hex(..)}, ...)
 *       obtains its digest through {@link #getDigest(String)} and therefore throws
 *       {@link IllegalArgumentException} if the underlying JVM does not provide that algorithm. The
 *       {@code getXxxDigest()} factories document which algorithms need which Java version; use
 *       {@link #isAvailable(String)} to test without catching</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Generate MD5 hash of a string
 * String hash = DigestUtil.md5Hex("Hello World");
 *
 * // Generate SHA-256 hash of a file
 * byte[] digest = DigestUtil.digest(DigestUtil.getSha256Digest(), new File("document.pdf"));
 * }</pre>
 *
 * <p><b>Attribution:</b>
 * This class includes code adapted from Apache Commons Codec under the Apache License 2.0.
 * Methods from that library may have been modified for consistency, performance optimization, and null-safety enhancement.</p>
 *
 * @see MessageDigestAlgorithms
 */
public final class DigestUtil {

    /**
     * Read-chunk size for the stream/channel digest helpers. 8 KB matches Apache Commons Codec's
     * {@code STREAM_BUFFER_LENGTH}; the previous 1 KB made hashing a large file issue eight times as
     * many reads for no benefit.
     */
    static final int BUFFER_SIZE = 8192;

    private DigestUtil() {
        // Utility class - prevent instantiation
    }

    /**
     * Computes the digest of the given byte array using the specified MessageDigest.
     * This is a convenience method that directly computes and returns the final digest hash.
     * The MessageDigest is automatically reset to its initial state as a side effect of calling
     * {@link MessageDigest#digest(byte[])}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MessageDigest md = DigestUtil.getMd5Digest();
     * byte[] hash = DigestUtil.digest(md, "test".getBytes());
     * // hash contains the 16-byte MD5 digest
     * }</pre>
     *
     * @param messageDigest the MessageDigest algorithm to use (must not be {@code null})
     * @param data the byte array to digest (must not be {@code null})
     * @return The computed digest as a byte array; length depends on the algorithm used
     * @throws IllegalArgumentException if {@code messageDigest} or {@code data} is {@code null}
     * @see MessageDigest#digest(byte[])
     */
    public static byte[] digest(final MessageDigest messageDigest, final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(messageDigest, cs.messageDigest);
        N.checkArgNotNull(data, cs.data);

        return messageDigest.digest(data);
    }

    /**
     * Reads through a ByteBuffer and computes the digest for the data.
     * The ByteBuffer's position will be advanced to its limit after this operation.
     * All bytes from the current position to the limit are included in the digest calculation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteBuffer buffer = ByteBuffer.wrap("Hello".getBytes());
     * byte[] hash = DigestUtil.digest(DigestUtil.getSha1Digest(), buffer);
     * // buffer.position() is now equal to buffer.limit()
     * }</pre>
     *
     * @param messageDigest the MessageDigest algorithm to use (must not be {@code null})
     * @param data the ByteBuffer containing data to digest; position is advanced to the limit
     * @return The computed digest as a byte array; length depends on the algorithm used
     * @throws IllegalArgumentException if {@code messageDigest} or {@code data} is {@code null}
     */
    public static byte[] digest(final MessageDigest messageDigest, final ByteBuffer data) throws IllegalArgumentException {
        N.checkArgNotNull(messageDigest, cs.messageDigest);
        N.checkArgNotNull(data, cs.data);

        messageDigest.update(data);
        return messageDigest.digest();
    }

    /**
     * Reads through a File and computes the digest for its contents.
     * The file is opened by this method, read to the end, and closed before returning,
     * regardless of size.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * File file = new File("document.txt");
     * byte[] hash = DigestUtil.digest(DigestUtil.getSha256Digest(), file);
     * // Produces a 32-byte SHA-256 hash of the file contents
     * }</pre>
     *
     * @param messageDigest the MessageDigest algorithm to use (must not be {@code null})
     * @param data the File to read and digest (must exist and be readable)
     * @return The computed digest as a byte array; length depends on the algorithm used
     * @throws IllegalArgumentException if {@code messageDigest} or {@code data} is {@code null}
     * @throws IOException if the file cannot be opened (including when it does not exist) or an I/O failure occurs while reading or closing it
     */
    public static byte[] digest(final MessageDigest messageDigest, final File data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(messageDigest, cs.messageDigest);
        N.checkArgNotNull(data, cs.data);

        return updateDigest(messageDigest, data).digest();
    }

    /**
     * Reads through an InputStream and computes the digest for the data.
     * The stream is read completely until EOF but is NOT closed by this method.
     * It is the caller's responsibility to close the stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("data.bin")) {
     *     byte[] hash = DigestUtil.digest(DigestUtil.getMd5Digest(), is);
     *     // Stream is still open here, closed by try-with-resources
     * }
     * }</pre>
     *
     * @param messageDigest the MessageDigest algorithm to use (must not be {@code null})
     * @param data the InputStream to read and digest (not closed by this method)
     * @return The computed digest as a byte array; length depends on the algorithm used
     * @throws IllegalArgumentException if {@code messageDigest} or {@code data} is {@code null}
     * @throws IOException if reading bytes from {@code data} fails
     */
    public static byte[] digest(final MessageDigest messageDigest, final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(messageDigest, cs.messageDigest);
        N.checkArgNotNull(data, cs.data);

        return updateDigest(messageDigest, data).digest();
    }

    /**
     * Reads through a file at the specified Path and computes the digest for the data.
     * The file is opened according to the specified OpenOptions (if no options are provided,
     * the file is opened with default read options). The file stream is automatically closed
     * after reading.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Path path = Paths.get("data.txt");
     * byte[] hash = DigestUtil.digest(DigestUtil.getSha512Digest(), path, StandardOpenOption.READ);
     * // Or simply: DigestUtil.digest(DigestUtil.getSha512Digest(), path)
     * }</pre>
     *
     * @param messageDigest the MessageDigest algorithm to use (must not be {@code null})
     * @param data the Path to the file to digest (must not be {@code null})
     * @param options optional open options for the file (e.g., {@code StandardOpenOption.READ});
     *                if not specified, default options are used
     * @return The computed digest as a byte array; length depends on the algorithm used
     * @throws IllegalArgumentException if {@code messageDigest}, {@code data} or {@code options} is {@code null},
     *         or if {@code options} contains an invalid combination of open options
     * @throws NullPointerException if an element of {@code options} is {@code null}
     * @throws UnsupportedOperationException if an open option is not supported for an input stream
     * @throws IOException if opening, reading, or closing the file {@code data} fails
     */
    @SafeVarargs
    public static byte[] digest(final MessageDigest messageDigest, final Path data, final OpenOption... options)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException, IOException {
        N.checkArgNotNull(messageDigest, cs.messageDigest);
        N.checkArgNotNull(data, cs.data);
        N.checkArgNotNull(options, cs.options);

        return updateDigest(messageDigest, data, options).digest();
    }

    /**
     * Reads through a RandomAccessFile using NIO (FileChannel) and computes the digest.
     * The RandomAccessFile is read from its current position to the end,
     * and the file position is advanced as a side effect. The file is NOT closed by this method.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (RandomAccessFile raf = new RandomAccessFile("large.dat", "r")) {
     *     byte[] hash = DigestUtil.digest(DigestUtil.getSha256Digest(), raf);
     * }
     * }</pre>
     *
     * @param messageDigest the MessageDigest algorithm to use (must not be {@code null})
     * @param data the RandomAccessFile to read and digest (must not be {@code null})
     * @return The computed digest as a byte array; length depends on the algorithm used
     * @throws IllegalArgumentException if {@code messageDigest} or {@code data} is {@code null}
     * @throws IOException if reading the channel of {@code data} from its current position fails
     */
    public static byte[] digest(final MessageDigest messageDigest, final RandomAccessFile data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(messageDigest, cs.messageDigest);
        N.checkArgNotNull(data, cs.data);

        return updateDigest(messageDigest, data).digest();
    }

    /**
     * Returns a MessageDigest instance for the specified algorithm.
     * This method wraps the checked {@link java.security.NoSuchAlgorithmException} in an unchecked
     * {@link IllegalArgumentException}, making it more convenient to use when the algorithm is known
     * to be available.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MessageDigest md = DigestUtil.getDigest("SHA-512");
     * byte[] hash = md.digest("data".getBytes());
     * }</pre>
     *
     * @param algorithm the name of the algorithm (e.g., {@code "MD5"}, {@code "SHA-256"}, {@code "SHA-512"});
     *                  see the Java Cryptography Architecture documentation for standard names
     * @return A new MessageDigest instance for the specified algorithm
     * @throws IllegalArgumentException if {@code algorithm} is {@code null}, or if the algorithm is not available in the current JVM.
     * @see MessageDigest#getInstance(String)
     * @see MessageDigestAlgorithms
     */
    public static MessageDigest getDigest(final String algorithm) throws IllegalArgumentException {
        N.checkArgNotNull(algorithm, cs.algorithm);

        try {
            return getMessageDigest(algorithm);
        } catch (final NoSuchAlgorithmException e) {
            throw new IllegalArgumentException(e);
        }
    }

    /**
     * Returns a MessageDigest instance for the specified algorithm, or a default digest if
     * the algorithm is not available. Only unavailability falls back to {@code defaultMessageDigest};
     * a provider or policy failure is propagated to the caller.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MessageDigest fallback = DigestUtil.getSha256Digest();
     * MessageDigest md = DigestUtil.getDigest("SHA3-256", fallback);
     * // Returns SHA3-256 if available (Java 9+), otherwise SHA-256
     * }</pre>
     *
     * @param algorithm the name of the algorithm to attempt (e.g., {@code "SHA3-512"});
     *                  if {@code null} or unavailable, {@code defaultMessageDigest} is returned
     * @param defaultMessageDigest the MessageDigest to return if the algorithm is not available;
     *                             may be {@code null}
     * @return A MessageDigest instance for the algorithm if available, otherwise
     *         {@code defaultMessageDigest} (which may be {@code null})
     * @throws SecurityException if a security manager denies access to the provider
     * @throws ProviderException if a configured provider fails while creating the digest
     * @see #getDigest(String)
     * @see #isAvailable(String)
     */
    @MayReturnNull
    public static MessageDigest getDigest(final String algorithm, final MessageDigest defaultMessageDigest) throws SecurityException, ProviderException {
        // A null name is mapped to the default rather than passed to MessageDigest.getInstance, whose
        // behaviour for a null name is not specified.
        if (algorithm == null) {
            return defaultMessageDigest;
        }

        try {
            return getMessageDigest(algorithm);
        } catch (final NoSuchAlgorithmException e) {
            // Only "the algorithm is not available" falls back. The previous broad catch also swallowed
            // SecurityException/ProviderException, which are provider or policy failures rather than
            // availability - and so made isAvailable(..) answer "false" for a reason that has nothing to do
            // with the algorithm.
            return defaultMessageDigest;
        }
    }

    /**
     * Internal method to get a MessageDigest instance.
     *
     * @param algorithm the name of the algorithm
     * @return A MessageDigest instance
     * @throws NoSuchAlgorithmException if the algorithm is not available
     */
    private static MessageDigest getMessageDigest(final String algorithm) throws NoSuchAlgorithmException {
        return MessageDigest.getInstance(algorithm);
    }

    /**
     * Returns an MD2 MessageDigest instance.
     *
     * <p><strong>WARNING:</strong> MD2 is an obsolete and cryptographically broken algorithm.
     * It should NOT be used for any security purposes or new applications.
     * This method is provided only for compatibility with legacy systems.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MessageDigest md2 = DigestUtil.getMd2Digest();
     * byte[] hash = md2.digest("legacy data".getBytes());
     * }</pre>
     *
     * @return A new MD2 MessageDigest instance
     * @throws IllegalArgumentException If MD2 is not available (may occur in modern JVMs where MD2 support has been
     *         removed).
     *
     * @see MessageDigestAlgorithms#MD2
     */
    public static MessageDigest getMd2Digest() throws IllegalArgumentException {
        return getDigest(MessageDigestAlgorithms.MD2);
    }

    /**
     * Returns an MD5 MessageDigest instance.
     *
     * <p><strong>WARNING:</strong> MD5 is cryptographically broken and should NOT be used
     * for security purposes such as password hashing, digital signatures, or certificates.
     * It may still be used for compatibility or non-adversarial corruption checks where collision
     * resistance is explicitly not a requirement.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MessageDigest md5 = DigestUtil.getMd5Digest();
     * byte[] checksum = md5.digest(fileData);
     * }</pre>
     *
     * @return A new MD5 MessageDigest instance
     * @throws IllegalArgumentException If MD5 is not available (should not happen with standard JRE).
     *
     * @see MessageDigestAlgorithms#MD5
     */
    public static MessageDigest getMd5Digest() throws IllegalArgumentException {
        return getDigest(MessageDigestAlgorithms.MD5);
    }

    /**
     * Returns an SHA-1 MessageDigest instance.
     *
     * <p><strong>WARNING:</strong> SHA-1 is deprecated for cryptographic use due to known
     * collision vulnerabilities. It should NOT be used for digital signatures, certificates,
     * or other security-critical applications. Use an algorithm selected for the surrounding
     * protocol and threat model instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MessageDigest sha1 = DigestUtil.getSha1Digest();
     * byte[] hash = sha1.digest(data);
     * }</pre>
     *
     * @return A new SHA-1 MessageDigest instance (produces 20-byte/160-bit hashes)
     * @throws IllegalArgumentException If SHA-1 is not available (should not happen with standard JRE).
     *
     * @see MessageDigestAlgorithms#SHA_1
     */
    public static MessageDigest getSha1Digest() throws IllegalArgumentException {
        return getDigest(MessageDigestAlgorithms.SHA_1);
    }

    /**
     * Returns an SHA-256 MessageDigest instance.
     *
     * <p>SHA-256 is part of the SHA-2 family and is currently considered secure and widely
     * recommended for most cryptographic purposes including digital signatures, certificates,
     * and data integrity verification. It provides a good balance between security and performance.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MessageDigest sha256 = DigestUtil.getSha256Digest();
     * byte[] secureHash = sha256.digest(sensitiveData);
     * }</pre>
     *
     * @return A new SHA-256 MessageDigest instance (produces 32-byte/256-bit hashes)
     * @throws IllegalArgumentException If SHA-256 is not available (should not happen with standard JRE).
     *
     * @see MessageDigestAlgorithms#SHA_256
     */
    public static MessageDigest getSha256Digest() throws IllegalArgumentException {
        return getDigest(MessageDigestAlgorithms.SHA_256);
    }

    /**
     * Returns an SHA-224 MessageDigest instance.
     *
     * <p>SHA-224 is part of the SHA-2 family and is a truncated variant of SHA-256, producing
     * a 224-bit output. It is defined in FIPS PUB 180-3 and is available in standard Java 8+
     * environments.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MessageDigest sha224 = DigestUtil.getSha224Digest();
     * byte[] hash = sha224.digest(data);
     * }</pre>
     *
     * @return A new SHA-224 MessageDigest instance (produces 28-byte/224-bit hashes)
     * @throws IllegalArgumentException If SHA-224 is not available (should not happen with standard JRE).
     *
     * @see MessageDigestAlgorithms#SHA_224
     */
    public static MessageDigest getSha224Digest() throws IllegalArgumentException {
        return getDigest(MessageDigestAlgorithms.SHA_224);
    }

    /**
     * Returns an SHA3-224 MessageDigest instance.
     *
     * <p>SHA-3 is the latest member of the Secure Hash Algorithm family, standardized in 2015.
     * It uses a different internal structure (sponge construction) compared to SHA-2, providing
     * an alternative security approach. SHA3-224 produces a 224-bit hash output.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MessageDigest sha3 = DigestUtil.getSha3_224Digest();
     * byte[] hash = sha3.digest(data);
     * }</pre>
     *
     * @return A new SHA3-224 MessageDigest instance (produces 28-byte/224-bit hashes)
     * @throws IllegalArgumentException If SHA3-224 is not available (requires Java 9 or later).
     *
     * @see MessageDigestAlgorithms#SHA3_224
     */
    public static MessageDigest getSha3_224Digest() throws IllegalArgumentException {
        return getDigest(MessageDigestAlgorithms.SHA3_224);
    }

    /**
     * Returns an SHA3-256 MessageDigest instance.
     *
     * <p>SHA3-256 is part of the SHA-3 family and provides an alternative to SHA-256 with
     * a different internal structure based on the Keccak algorithm. It offers similar security
     * level to SHA-256 but with different mathematical foundations, providing diversity in
     * cryptographic primitives.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MessageDigest sha3 = DigestUtil.getSha3_256Digest();
     * byte[] hash = sha3.digest(message.getBytes());
     * }</pre>
     *
     * @return A new SHA3-256 MessageDigest instance (produces 32-byte/256-bit hashes)
     * @throws IllegalArgumentException If SHA3-256 is not available (requires Java 9 or later).
     *
     * @see MessageDigestAlgorithms#SHA3_256
     */
    public static MessageDigest getSha3_256Digest() throws IllegalArgumentException {
        return getDigest(MessageDigestAlgorithms.SHA3_256);
    }

    /**
     * Returns an SHA3-384 MessageDigest instance.
     *
     * <p>SHA3-384 is part of the SHA-3 family and provides higher security strength than
     * SHA3-256. It is suitable for applications requiring enhanced security margins.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MessageDigest sha3 = DigestUtil.getSha3_384Digest();
     * byte[] hash = sha3.digest(data);
     * }</pre>
     *
     * @return A new SHA3-384 MessageDigest instance (produces 48-byte/384-bit hashes)
     * @throws IllegalArgumentException If SHA3-384 is not available (requires Java 9 or later).
     *
     * @see MessageDigestAlgorithms#SHA3_384
     */
    public static MessageDigest getSha3_384Digest() throws IllegalArgumentException {
        return getDigest(MessageDigestAlgorithms.SHA3_384);
    }

    /**
     * Returns an SHA3-512 MessageDigest instance.
     *
     * <p>SHA3-512 provides the highest security level in the SHA-3 family with 512-bit output.
     * It offers maximum collision resistance and is suitable for applications requiring the
     * highest level of security assurance.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MessageDigest sha3 = DigestUtil.getSha3_512Digest();
     * byte[] hash = sha3.digest(criticalData);
     * }</pre>
     *
     * @return A new SHA3-512 MessageDigest instance (produces 64-byte/512-bit hashes)
     * @throws IllegalArgumentException If SHA3-512 is not available (requires Java 9 or later).
     *
     * @see MessageDigestAlgorithms#SHA3_512
     */
    public static MessageDigest getSha3_512Digest() throws IllegalArgumentException {
        return getDigest(MessageDigestAlgorithms.SHA3_512);
    }

    /**
     * Returns an SHA-384 MessageDigest instance.
     *
     * <p>SHA-384 is part of the SHA-2 family and provides higher security than SHA-256 with
     * a 384-bit output. It is actually a truncated version of SHA-512, offering strong security
     * while producing smaller output than SHA-512. Suitable for applications requiring enhanced
     * security margins.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MessageDigest sha384 = DigestUtil.getSha384Digest();
     * byte[] hash = sha384.digest(data);
     * }</pre>
     *
     * @return A new SHA-384 MessageDigest instance (produces 48-byte/384-bit hashes)
     * @throws IllegalArgumentException If SHA-384 is not available (should not happen with standard JRE).
     *
     * @see MessageDigestAlgorithms#SHA_384
     */
    public static MessageDigest getSha384Digest() throws IllegalArgumentException {
        return getDigest(MessageDigestAlgorithms.SHA_384);
    }

    /**
     * Returns an SHA-512/224 MessageDigest instance.
     *
     * <p>SHA-512/224 is a truncated variant of SHA-512 that produces 224-bit output.
     * It provides the security benefits of SHA-512's internal structure while producing
     * a smaller hash output. This can be more efficient on 64-bit platforms compared to
     * SHA-224.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MessageDigest digest = DigestUtil.getSha512_224Digest();
     * byte[] hash = digest.digest(data);
     * }</pre>
     *
     * @return A new SHA-512/224 MessageDigest instance (produces 28-byte/224-bit hashes)
     * @throws IllegalArgumentException If SHA-512/224 is not available (requires Java 9 or later).
     *
     * @see MessageDigestAlgorithms#SHA_512_224
     */
    public static MessageDigest getSha512_224Digest() throws IllegalArgumentException {
        return getDigest(MessageDigestAlgorithms.SHA_512_224);
    }

    /**
     * Returns an SHA-512/256 MessageDigest instance.
     *
     * <p>SHA-512/256 is a truncated variant of SHA-512 that produces 256-bit output.
     * It combines the security benefits of SHA-512's internal structure with the same
     * output size as SHA-256. It can offer better performance on 64-bit systems compared
     * to SHA-256 due to its use of 64-bit operations.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MessageDigest digest = DigestUtil.getSha512_256Digest();
     * byte[] hash = digest.digest(data);
     * }</pre>
     *
     * @return A new SHA-512/256 MessageDigest instance (produces 32-byte/256-bit hashes)
     * @throws IllegalArgumentException If SHA-512/256 is not available (requires Java 9 or later).
     *
     * @see MessageDigestAlgorithms#SHA_512_256
     */
    public static MessageDigest getSha512_256Digest() throws IllegalArgumentException {
        return getDigest(MessageDigestAlgorithms.SHA_512_256);
    }

    /**
     * Returns an SHA-512 MessageDigest instance.
     *
     * <p>SHA-512 is part of the SHA-2 family and provides the highest security level
     * with 512-bit output. It is suitable for applications requiring maximum security
     * assurance and is more efficient on 64-bit platforms due to its use of 64-bit
     * operations. Widely used in security-critical applications.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MessageDigest sha512 = DigestUtil.getSha512Digest();
     * byte[] hash = sha512.digest(criticalData);
     * }</pre>
     *
     * @return A new SHA-512 MessageDigest instance (produces 64-byte/512-bit hashes)
     * @throws IllegalArgumentException If SHA-512 is not available (should not happen with standard JRE).
     *
     * @see MessageDigestAlgorithms#SHA_512
     */
    public static MessageDigest getSha512Digest() throws IllegalArgumentException {
        return getDigest(MessageDigestAlgorithms.SHA_512);
    }

    /**
     * Returns an SHA-1 MessageDigest instance.
     *
     * <p><strong>WARNING:</strong> SHA-1 is deprecated for cryptographic use. Consider using SHA-256 or SHA-512.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MessageDigest sha = DigestUtil.getShaDigest();    // deprecated
     * MessageDigest sha1 = DigestUtil.getSha1Digest();  // preferred
     * }</pre>
     *
     * @return An SHA-1 MessageDigest instance (produces 20-byte/160-bit hashes)
     * @throws IllegalArgumentException If SHA-1 is not available (should not happen with standard JRE).
     * @deprecated Use {@link #getSha1Digest()} instead
     */
    @Deprecated
    public static MessageDigest getShaDigest() throws IllegalArgumentException {
        return getSha1Digest();
    }

    /**
     * Tests whether the specified message digest algorithm is available in the current JVM environment.
     * This method is useful for checking algorithm availability before attempting to use it,
     * allowing for graceful fallback to alternative algorithms.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * if (DigestUtil.isAvailable("SHA3-256")) {
     *     // Use SHA3-256 (available in Java 9+)
     *     return DigestUtil.getSha3_256Digest();
     * } else {
     *     // Fall back to SHA-256
     *     return DigestUtil.getSha256Digest();
     * }
     * }</pre>
     *
     * <p>Only "the algorithm is not available" answers {@code false}. A provider or policy failure is
     * propagated rather than reported as unavailability.</p>
     *
     * @param messageDigestAlgorithm the algorithm name to test (e.g., {@code "SHA-256"}, {@code "SHA3-512"});
     *                               if {@code null}, {@code false} is returned
     * @return {@code true} if the algorithm is available and can be used; {@code false} otherwise
     * @throws SecurityException if a security manager denies access to the provider
     * @throws ProviderException if a configured provider fails while creating the digest
     */
    public static boolean isAvailable(final String messageDigestAlgorithm) throws SecurityException, ProviderException {
        return getDigest(messageDigestAlgorithm, null) != null;
    }

    /**
     * Calculates the MD2 digest of the input data and returns it as a 16-byte array.
     *
     * <p><strong>WARNING:</strong> MD2 is cryptographically broken. Use only for legacy compatibility.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] hash = DigestUtil.md2("Hello".getBytes());
     * }</pre>
     *
     * @param data the data to digest (must not be {@code null})
     * @return MD2 digest as a 16-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}, or if MD2 is not available
     */
    public static byte[] md2(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return getMd2Digest().digest(data);
    }

    /**
     * Calculates the MD2 digest of data from an InputStream.
     * The stream is read completely but NOT closed.
     *
     * <p><strong>WARNING:</strong> MD2 is cryptographically broken. Use only for legacy compatibility.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("legacy.dat")) {
     *     byte[] hash = DigestUtil.md2(is);
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return MD2 digest as a 16-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}, or if MD2 is not available
     * @throws IOException if reading bytes from {@code data} fails
     */
    public static byte[] md2(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return digest(getMd2Digest(), data);
    }

    /**
     * Calculates the MD2 digest of a string (converted to UTF-8 bytes).
     *
     * <p><strong>WARNING:</strong> MD2 is cryptographically broken. Use only for legacy compatibility.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] hash = DigestUtil.md2("legacy text");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return MD2 digest as a 16-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}, the text contains an unpaired UTF-16 surrogate,
     *         or MD2 is not available
     */
    public static byte[] md2(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return digestUtf8(getMd2Digest(), data);
    }

    /**
     * Calculates the MD2 digest and returns it as a 32-character hexadecimal string.
     *
     * <p><strong>WARNING:</strong> MD2 is cryptographically broken. Use only for legacy compatibility.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String hash = DigestUtil.md2Hex(Strings.getBytesUtf8("legacy data"));
     * // returns "7db01e9c9419c10d047e45986382487a"
     * }</pre>
     *
     * @param data The data to digest (must not be {@code null})
     * @return MD2 digest as a 32-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}, or if MD2 is not available
     */
    public static String md2Hex(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(md2(data));
    }

    /**
     * Calculates the MD2 digest of stream data and returns it as a hex string.
     * The stream is read completely but NOT closed.
     *
     * <p><strong>WARNING:</strong> MD2 is cryptographically broken. Use only for legacy compatibility.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("legacy.dat")) {
     *     String hash = DigestUtil.md2Hex(is);
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return MD2 digest as a 32-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}, or if MD2 is not available
     * @throws IOException if reading bytes from {@code data} fails
     */
    public static String md2Hex(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(md2(data));
    }

    /**
     * Calculates the MD2 digest of a string and returns it as a hex string.
     *
     * <p><strong>WARNING:</strong> MD2 is cryptographically broken. Use only for legacy compatibility.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String hash = DigestUtil.md2Hex("legacy text");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return MD2 digest as a 32-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}, the text contains an unpaired UTF-16 surrogate,
     *         or MD2 is not available
     */
    public static String md2Hex(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(md2(data));
    }

    /**
     * Calculates the MD5 digest of the input data and returns it as a 16-byte array.
     *
     * <p><strong>WARNING:</strong> MD5 is cryptographically broken. Do NOT use for security purposes.
     * Acceptable only for checksums and non-cryptographic uses.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] checksum = DigestUtil.md5(fileBytes);
     * }</pre>
     *
     * @param data The data to digest (must not be {@code null})
     * @return MD5 digest as a 16-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     */
    public static byte[] md5(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return getMd5Digest().digest(data);
    }

    /**
     * Calculates the MD5 digest of data from an InputStream.
     * The stream is read completely but NOT closed.
     *
     * <p><strong>WARNING:</strong> MD5 is cryptographically broken. Do NOT use for security purposes.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("document.txt")) {
     *     byte[] checksum = DigestUtil.md5(is);
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return MD5 digest as a 16-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if reading bytes from {@code data} fails
     */
    public static byte[] md5(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return digest(getMd5Digest(), data);
    }

    /**
     * Calculates the MD5 digest of a string (converted to UTF-8 bytes).
     *
     * <p><strong>WARNING:</strong> MD5 is cryptographically broken. Do NOT use for security purposes.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] checksum = DigestUtil.md5("file contents");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return MD5 digest as a 16-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null} or the text contains an unpaired UTF-16 surrogate
     */
    public static byte[] md5(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return digestUtf8(getMd5Digest(), data);
    }

    /**
     * Calculates the MD5 digest of a file's contents and returns it as a 16-byte array.
     * The file is opened, read to the end in chunks, and closed before returning.
     *
     * <p><strong>WARNING:</strong> MD5 is cryptographically broken. Do NOT use for security purposes.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] checksum = DigestUtil.md5(new File("document.txt"));
     * }</pre>
     *
     * @param data The file to read and digest (must exist and be readable)
     * @return MD5 digest as a 16-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if opening, reading, or closing the file {@code data} fails
     */
    public static byte[] md5(final File data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return digest(getMd5Digest(), data);
    }

    /**
     * Calculates the MD5 digest of the contents of the file at the specified path and returns it as a 16-byte array.
     *
     * <p><strong>WARNING:</strong> MD5 is cryptographically broken. Do NOT use for security purposes.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] checksum = DigestUtil.md5(Paths.get("document.txt"));
     * }</pre>
     *
     * @param data The path to the file to digest (must not be {@code null})
     * @param options optional open options for the file; if not specified, default read options are used
     * @return MD5 digest as a 16-byte array
     * @throws IllegalArgumentException if {@code data} or {@code options} is {@code null}, or if {@code options}
     *         contains an invalid combination of open options
     * @throws NullPointerException if an element of {@code options} is {@code null}
     * @throws UnsupportedOperationException if an open option is not supported for an input stream
     * @throws IOException if opening, reading, or closing the file {@code data} fails
     */
    @SafeVarargs
    public static byte[] md5(final Path data, final OpenOption... options)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException, IOException {
        N.checkArgNotNull(data, cs.data);
        N.checkArgNotNull(options, cs.options);

        return digest(getMd5Digest(), data, options);
    }

    /**
     * Calculates the MD5 digest and returns it as a 32-character hexadecimal string.
     * Commonly used for file checksums and non-security fingerprinting.
     *
     * <p><strong>WARNING:</strong> MD5 is cryptographically broken. Do NOT use for security purposes.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String checksum = DigestUtil.md5Hex("Hello World".getBytes());
     * // Returns "b10a8db164e0754105b7a99be72e3fe5"
     * }</pre>
     *
     * @param data The data to digest (must not be {@code null})
     * @return MD5 digest as a 32-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     */
    public static String md5Hex(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(md5(data));
    }

    /**
     * Calculates the MD5 digest of stream data and returns it as a hex string.
     * The stream is read completely but NOT closed.
     *
     * <p><strong>WARNING:</strong> MD5 is cryptographically broken. Do NOT use for security purposes.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("document.txt")) {
     *     String checksum = DigestUtil.md5Hex(is);
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return MD5 digest as a 32-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if reading bytes from {@code data} fails
     */
    public static String md5Hex(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(md5(data));
    }

    /**
     * Calculates the MD5 digest of a string and returns it as a hex string.
     *
     * <p><strong>WARNING:</strong> MD5 is cryptographically broken. Do NOT use for security purposes.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String hash = DigestUtil.md5Hex("test@example.com");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return MD5 digest as a 32-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null} or the text contains an unpaired UTF-16 surrogate
     */
    public static String md5Hex(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(md5(data));
    }

    /**
     * Calculates the MD5 digest of a file's contents and returns it as a 32-character hexadecimal string.
     *
     * <p><strong>WARNING:</strong> MD5 is cryptographically broken. Do NOT use for security purposes.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String checksum = DigestUtil.md5Hex(new File("document.txt"));
     * }</pre>
     *
     * @param data The file to read and digest (must exist and be readable)
     * @return MD5 digest as a 32-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if opening, reading, or closing the file {@code data} fails
     */
    public static String md5Hex(final File data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(md5(data));
    }

    /**
     * Calculates the MD5 digest of the contents of the file at the specified path and returns it as a hex string.
     *
     * <p><strong>WARNING:</strong> MD5 is cryptographically broken. Do NOT use for security purposes.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String checksum = DigestUtil.md5Hex(Paths.get("document.txt"));
     * }</pre>
     *
     * @param data The path to the file to digest (must not be {@code null})
     * @param options optional open options for the file; if not specified, default read options are used
     * @return MD5 digest as a 32-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} or {@code options} is {@code null}, or if {@code options}
     *         contains an invalid combination of open options
     * @throws NullPointerException if an element of {@code options} is {@code null}
     * @throws UnsupportedOperationException if an open option is not supported for an input stream
     * @throws IOException if opening, reading, or closing the file {@code data} fails
     */
    @SafeVarargs
    public static String md5Hex(final Path data, final OpenOption... options)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException, IOException {
        N.checkArgNotNull(data, cs.data);
        N.checkArgNotNull(options, cs.options);

        return Hex.encodeToString(md5(data, options));
    }

    /**
     * Calculates the SHA-1 digest of the input data.
     *
     * <p><strong>WARNING:</strong> SHA-1 is deprecated for cryptographic use.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] legacyHash = DigestUtil.sha(Strings.getBytesUtf8("data"));    // deprecated
     * byte[] preferredHash = DigestUtil.sha1(Strings.getBytesUtf8("data"));
     * }</pre>
     *
     * @param data The data to digest (must not be {@code null})
     * @return SHA-1 digest as a 20-byte array
     * @deprecated Use {@link #sha1(byte[])} instead
     * @throws IllegalArgumentException if {@code data} is {@code null}
     */
    @Deprecated
    public static byte[] sha(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return sha1(data);
    }

    /**
     * Calculates the SHA-1 digest of data from an InputStream.
     * The stream is read completely but NOT closed.
     *
     * <p><strong>WARNING:</strong> SHA-1 is deprecated for cryptographic use.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("file.dat")) {
     *     byte[] hash = DigestUtil.sha(is);  // deprecated
     *     // Prefer: DigestUtil.sha1(is)
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return SHA-1 digest as a 20-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @deprecated Use {@link #sha1(InputStream)} instead
     * @throws IOException if reading bytes from {@code data} fails
     */
    @Deprecated
    public static byte[] sha(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return sha1(data);
    }

    /**
     * Calculates the SHA-1 digest of a string.
     *
     * <p><strong>WARNING:</strong> SHA-1 is deprecated for cryptographic use.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] legacyHash = DigestUtil.sha("message");    // deprecated
     * byte[] preferredHash = DigestUtil.sha1("message");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return SHA-1 digest as a 20-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null} or the text contains an unpaired UTF-16 surrogate
     * @deprecated Use {@link #sha1(String)} instead
     */
    @Deprecated
    public static byte[] sha(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return sha1(data);
    }

    /**
     * Calculates the SHA-1 digest of the input data and returns it as a 20-byte array.
     *
     * <p><strong>WARNING:</strong> SHA-1 is deprecated for cryptographic use due to known
     * collision vulnerabilities. Consider using SHA-256 or SHA-512 instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] hash = DigestUtil.sha1("data".getBytes());
     * }</pre>
     *
     * @param data The data to digest (must not be {@code null})
     * @return SHA-1 digest as a 20-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     */
    public static byte[] sha1(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return getSha1Digest().digest(data);
    }

    /**
     * Calculates the SHA-1 digest of data from an InputStream.
     * The stream is read completely but NOT closed.
     *
     * <p><strong>WARNING:</strong> SHA-1 is deprecated for cryptographic use due to known
     * collision vulnerabilities. Consider using SHA-256 or SHA-512 instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("file.dat")) {
     *     byte[] hash = DigestUtil.sha1(is);
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return SHA-1 digest as a 20-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if reading bytes from {@code data} fails
     */
    public static byte[] sha1(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return digest(getSha1Digest(), data);
    }

    /**
     * Calculates the SHA-1 digest of a string (converted to UTF-8 bytes).
     *
     * <p><strong>WARNING:</strong> SHA-1 is deprecated for cryptographic use due to known
     * collision vulnerabilities. Consider using SHA-256 or SHA-512 instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] hash = DigestUtil.sha1("message");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return SHA-1 digest as a 20-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null} or the text contains an unpaired UTF-16 surrogate
     */
    public static byte[] sha1(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return digestUtf8(getSha1Digest(), data);
    }

    /**
     * Calculates the SHA-1 digest and returns it as a 40-character hexadecimal string.
     *
     * <p><strong>WARNING:</strong> SHA-1 is deprecated for cryptographic use due to known
     * collision vulnerabilities. Consider using SHA-256 or SHA-512 instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String hash = DigestUtil.sha1Hex("data".getBytes());
     * }</pre>
     *
     * @param data The data to digest (must not be {@code null})
     * @return SHA-1 digest as a 40-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     */
    public static String sha1Hex(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha1(data));
    }

    /**
     * Calculates the SHA-1 digest of stream data and returns it as a hex string.
     * The stream is read completely but NOT closed.
     *
     * <p><strong>WARNING:</strong> SHA-1 is deprecated for cryptographic use due to known
     * collision vulnerabilities. Consider using SHA-256 or SHA-512 instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("file.dat")) {
     *     String hash = DigestUtil.sha1Hex(is);
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return SHA-1 digest as a 40-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if reading bytes from {@code data} fails
     */
    public static String sha1Hex(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha1(data));
    }

    /**
     * Calculates the SHA-1 digest of a string and returns it as a hex string.
     *
     * <p><strong>WARNING:</strong> SHA-1 is deprecated for cryptographic use due to known
     * collision vulnerabilities. Consider using SHA-256 or SHA-512 instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String hash = DigestUtil.sha1Hex("message");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return SHA-1 digest as a 40-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null} or the text contains an unpaired UTF-16 surrogate
     */
    public static String sha1Hex(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha1(data));
    }

    /**
     * Calculates the SHA-224 digest of the input data and returns it as a 28-byte array.
     * SHA-224 is a truncated variant of SHA-256 in the SHA-2 family.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] hash = DigestUtil.sha224("data".getBytes());
     * }</pre>
     *
     * @param data The data to digest (must not be {@code null})
     * @return SHA-224 digest as a 28-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     */
    public static byte[] sha224(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return getSha224Digest().digest(data);
    }

    /**
     * Calculates the SHA-224 digest of data from an InputStream.
     * The stream is read completely but NOT closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("document.pdf")) {
     *     byte[] hash = DigestUtil.sha224(is);
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return SHA-224 digest as a 28-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if reading bytes from {@code data} fails
     */
    public static byte[] sha224(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return digest(getSha224Digest(), data);
    }

    /**
     * Calculates the SHA-224 digest of a string (converted to UTF-8 bytes).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] hash = DigestUtil.sha224("message");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return SHA-224 digest as a 28-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null} or the text contains an unpaired UTF-16 surrogate
     */
    public static byte[] sha224(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return digestUtf8(getSha224Digest(), data);
    }

    /**
     * Calculates the SHA-224 digest and returns it as a 56-character hexadecimal string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String hash = DigestUtil.sha224Hex(Strings.getBytesUtf8("data"));
     * }</pre>
     *
     * @param data The data to digest (must not be {@code null})
     * @return SHA-224 digest as a 56-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     */
    public static String sha224Hex(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha224(data));
    }

    /**
     * Calculates the SHA-224 digest of stream data and returns it as a hex string.
     * The stream is read completely but NOT closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("document.pdf")) {
     *     String hash = DigestUtil.sha224Hex(is);
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return SHA-224 digest as a 56-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if reading bytes from {@code data} fails
     */
    public static String sha224Hex(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha224(data));
    }

    /**
     * Calculates the SHA-224 digest of a string and returns it as a hex string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String hash = DigestUtil.sha224Hex("message");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return SHA-224 digest as a 56-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null} or the text contains an unpaired UTF-16 surrogate
     */
    public static String sha224Hex(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha224(data));
    }

    /**
     * Calculates the SHA-256 digest of the input data and returns it as a 32-byte array.
     * SHA-256 is recommended for general cryptographic use.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] secureHash = DigestUtil.sha256(sensitiveData);
     * }</pre>
     *
     * @param data The data to digest (must not be {@code null})
     * @return SHA-256 digest as a 32-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     */
    public static byte[] sha256(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return getSha256Digest().digest(data);
    }

    /**
     * Calculates the SHA-256 digest of data from an InputStream.
     * The stream is read completely but NOT closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("document.pdf")) {
     *     byte[] hash = DigestUtil.sha256(is);
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return SHA-256 digest as a 32-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if reading bytes from {@code data} fails
     */
    public static byte[] sha256(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return digest(getSha256Digest(), data);
    }

    /**
     * Calculates the SHA-256 digest of a string (converted to UTF-8 bytes).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] hash = DigestUtil.sha256("sensitive data");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return SHA-256 digest as a 32-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null} or the text contains an unpaired UTF-16 surrogate
     */
    public static byte[] sha256(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return digestUtf8(getSha256Digest(), data);
    }

    /**
     * Calculates the SHA-256 digest of a file's contents and returns it as a 32-byte array.
     * The file is opened, read to the end in chunks, and closed before returning.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] hash = DigestUtil.sha256(new File("document.pdf"));
     * }</pre>
     *
     * @param data The file to read and digest (must exist and be readable)
     * @return SHA-256 digest as a 32-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if opening, reading, or closing the file {@code data} fails
     */
    public static byte[] sha256(final File data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return digest(getSha256Digest(), data);
    }

    /**
     * Calculates the SHA-256 digest of the contents of the file at the specified path and returns it as a 32-byte array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] hash = DigestUtil.sha256(Paths.get("document.pdf"));
     * }</pre>
     *
     * @param data The path to the file to digest (must not be {@code null})
     * @param options optional open options for the file; if not specified, default read options are used
     * @return SHA-256 digest as a 32-byte array
     * @throws IllegalArgumentException if {@code data} or {@code options} is {@code null}, or if {@code options}
     *         contains an invalid combination of open options
     * @throws NullPointerException if an element of {@code options} is {@code null}
     * @throws UnsupportedOperationException if an open option is not supported for an input stream
     * @throws IOException if opening, reading, or closing the file {@code data} fails
     */
    @SafeVarargs
    public static byte[] sha256(final Path data, final OpenOption... options)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException, IOException {
        N.checkArgNotNull(data, cs.data);
        N.checkArgNotNull(options, cs.options);

        return digest(getSha256Digest(), data, options);
    }

    /**
     * Calculates the SHA-256 digest and returns it as a 64-character hexadecimal string.
     * This is commonly used for data integrity verification.
     *
     * <p><b>&#9888;&#65039; Password storage:</b> A single fast SHA-256 digest, even with a salt, is not
     * a password-storage key derivation function. Use a dedicated password hashing algorithm
     * outside this helper for stored credentials.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] data = Strings.getBytesUtf8("sensitive data");
     * String checksum = DigestUtil.sha256Hex(data);
     * }</pre>
     *
     * @param data The data to digest (must not be {@code null})
     * @return SHA-256 digest as a 64-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     */
    public static String sha256Hex(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha256(data));
    }

    /**
     * Calculates the SHA-256 digest of stream data and returns it as a hex string.
     * The stream is read completely but NOT closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("document.pdf")) {
     *     String hash = DigestUtil.sha256Hex(is);
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return SHA-256 digest as a 64-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if reading bytes from {@code data} fails
     */
    public static String sha256Hex(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha256(data));
    }

    /**
     * Calculates the SHA-256 digest of a string and returns it as a hex string.
     *
     * <p><b>&#9888;&#65039; Password storage:</b> A single fast SHA-256 digest, even with a salt, is not
     * a password-storage key derivation function. Use a dedicated password hashing algorithm
     * outside this helper for stored credentials.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String checksum = DigestUtil.sha256Hex("sensitive data");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return SHA-256 digest as a 64-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null} or the text contains an unpaired UTF-16 surrogate
     */
    public static String sha256Hex(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha256(data));
    }

    /**
     * Calculates the SHA-256 digest of a file's contents and returns it as a 64-character hexadecimal string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String checksum = DigestUtil.sha256Hex(new File("document.pdf"));
     * }</pre>
     *
     * @param data The file to read and digest (must exist and be readable)
     * @return SHA-256 digest as a 64-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if opening, reading, or closing the file {@code data} fails
     */
    public static String sha256Hex(final File data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha256(data));
    }

    /**
     * Calculates the SHA-256 digest of the contents of the file at the specified path and returns it as a hex string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String checksum = DigestUtil.sha256Hex(Paths.get("document.pdf"));
     * }</pre>
     *
     * @param data The path to the file to digest (must not be {@code null})
     * @param options optional open options for the file; if not specified, default read options are used
     * @return SHA-256 digest as a 64-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} or {@code options} is {@code null}, or if {@code options}
     *         contains an invalid combination of open options
     * @throws NullPointerException if an element of {@code options} is {@code null}
     * @throws UnsupportedOperationException if an open option is not supported for an input stream
     * @throws IOException if opening, reading, or closing the file {@code data} fails
     */
    @SafeVarargs
    public static String sha256Hex(final Path data, final OpenOption... options)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException, IOException {
        N.checkArgNotNull(data, cs.data);
        N.checkArgNotNull(options, cs.options);

        return Hex.encodeToString(sha256(data, options));
    }

    /**
     * Calculates the SHA3-224 digest of the input data and returns it as a 28-byte array.
     * SHA-3 is an alternative to SHA-2 with different internal structure based on the Keccak algorithm.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] hash = DigestUtil.sha3_224("data".getBytes());
     * }</pre>
     *
     * @param data The data to digest (must not be {@code null})
     * @return SHA3-224 digest as a 28-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     */
    public static byte[] sha3_224(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return getSha3_224Digest().digest(data);
    }

    /**
     * Calculates the SHA3-224 digest of data from an InputStream.
     * The stream is read completely but NOT closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("file.dat")) {
     *     byte[] hash = DigestUtil.sha3_224(is);
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return SHA3-224 digest as a 28-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if reading bytes from {@code data} fails
     */
    public static byte[] sha3_224(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return digest(getSha3_224Digest(), data);
    }

    /**
     * Calculates the SHA3-224 digest of a string (converted to UTF-8 bytes).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] hash = DigestUtil.sha3_224("message");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return SHA3-224 digest as a 28-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null} or the text contains an unpaired UTF-16 surrogate
     */
    public static byte[] sha3_224(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return digestUtf8(getSha3_224Digest(), data);
    }

    /**
     * Calculates the SHA3-224 digest and returns it as a 56-character hexadecimal string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String hash = DigestUtil.sha3_224Hex("data".getBytes());
     * }</pre>
     *
     * @param data The data to digest (must not be {@code null})
     * @return SHA3-224 digest as a 56-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     */
    public static String sha3_224Hex(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha3_224(data));
    }

    /**
     * Calculates the SHA3-224 digest of stream data and returns it as a hex string.
     * The stream is read completely but NOT closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("file.dat")) {
     *     String hash = DigestUtil.sha3_224Hex(is);
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return SHA3-224 digest as a 56-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if reading bytes from {@code data} fails
     */
    public static String sha3_224Hex(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha3_224(data));
    }

    /**
     * Calculates the SHA3-224 digest of a string and returns it as a hex string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String hash = DigestUtil.sha3_224Hex("message");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return SHA3-224 digest as a 56-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null} or the text contains an unpaired UTF-16 surrogate
     */
    public static String sha3_224Hex(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha3_224(data));
    }

    /**
     * Calculates the SHA3-256 digest of the input data and returns it as a 32-byte array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] hash = DigestUtil.sha3_256("data".getBytes());
     * }</pre>
     *
     * @param data The data to digest (must not be {@code null})
     * @return SHA3-256 digest as a 32-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     */
    public static byte[] sha3_256(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return getSha3_256Digest().digest(data);
    }

    /**
     * Calculates the SHA3-256 digest of data from an InputStream.
     * The stream is read completely but NOT closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("file.dat")) {
     *     byte[] hash = DigestUtil.sha3_256(is);
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return SHA3-256 digest as a 32-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if reading bytes from {@code data} fails
     */
    public static byte[] sha3_256(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return digest(getSha3_256Digest(), data);
    }

    /**
     * Calculates the SHA3-256 digest of a string (converted to UTF-8 bytes).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] hash = DigestUtil.sha3_256("message");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return SHA3-256 digest as a 32-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null} or the text contains an unpaired UTF-16 surrogate
     */
    public static byte[] sha3_256(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return digestUtf8(getSha3_256Digest(), data);
    }

    /**
     * Calculates the SHA3-256 digest and returns it as a 64-character hexadecimal string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String hash = DigestUtil.sha3_256Hex("data".getBytes());
     * }</pre>
     *
     * @param data The data to digest (must not be {@code null})
     * @return SHA3-256 digest as a 64-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     */
    public static String sha3_256Hex(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha3_256(data));
    }

    /**
     * Calculates the SHA3-256 digest of stream data and returns it as a hex string.
     * The stream is read completely but NOT closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("file.dat")) {
     *     String hash = DigestUtil.sha3_256Hex(is);
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return SHA3-256 digest as a 64-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if reading bytes from {@code data} fails
     */
    public static String sha3_256Hex(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha3_256(data));
    }

    /**
     * Calculates the SHA3-256 digest of a string and returns it as a hex string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String hash = DigestUtil.sha3_256Hex("message");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return SHA3-256 digest as a 64-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null} or the text contains an unpaired UTF-16 surrogate
     */
    public static String sha3_256Hex(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha3_256(data));
    }

    /**
     * Calculates the SHA3-384 digest of the input data and returns it as a 48-byte array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] hash = DigestUtil.sha3_384("data".getBytes());
     * }</pre>
     *
     * @param data The data to digest (must not be {@code null})
     * @return SHA3-384 digest as a 48-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     */
    public static byte[] sha3_384(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return getSha3_384Digest().digest(data);
    }

    /**
     * Calculates the SHA3-384 digest of data from an InputStream.
     * The stream is read completely but NOT closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("file.dat")) {
     *     byte[] hash = DigestUtil.sha3_384(is);
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return SHA3-384 digest as a 48-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if reading bytes from {@code data} fails
     */
    public static byte[] sha3_384(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return digest(getSha3_384Digest(), data);
    }

    /**
     * Calculates the SHA3-384 digest of a string (converted to UTF-8 bytes).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] hash = DigestUtil.sha3_384("message");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return SHA3-384 digest as a 48-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null} or the text contains an unpaired UTF-16 surrogate
     */
    public static byte[] sha3_384(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return digestUtf8(getSha3_384Digest(), data);
    }

    /**
     * Calculates the SHA3-384 digest and returns it as a 96-character hexadecimal string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String hash = DigestUtil.sha3_384Hex("data".getBytes());
     * }</pre>
     *
     * @param data The data to digest (must not be {@code null})
     * @return SHA3-384 digest as a 96-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     */
    public static String sha3_384Hex(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha3_384(data));
    }

    /**
     * Calculates the SHA3-384 digest of stream data and returns it as a hex string.
     * The stream is read completely but NOT closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("file.dat")) {
     *     String hash = DigestUtil.sha3_384Hex(is);
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return SHA3-384 digest as a 96-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if reading bytes from {@code data} fails
     */
    public static String sha3_384Hex(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha3_384(data));
    }

    /**
     * Calculates the SHA3-384 digest of a string and returns it as a hex string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String hash = DigestUtil.sha3_384Hex("message");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return SHA3-384 digest as a 96-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null} or the text contains an unpaired UTF-16 surrogate
     */
    public static String sha3_384Hex(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha3_384(data));
    }

    /**
     * Calculates the SHA3-512 digest of the input data and returns it as a 64-byte array.
     * Provides the highest security level in the SHA-3 family.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] hash = DigestUtil.sha3_512("critical data".getBytes());
     * }</pre>
     *
     * @param data The data to digest (must not be {@code null})
     * @return SHA3-512 digest as a 64-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     */
    public static byte[] sha3_512(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return getSha3_512Digest().digest(data);
    }

    /**
     * Calculates the SHA3-512 digest of data from an InputStream.
     * The stream is read completely but NOT closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("file.dat")) {
     *     byte[] hash = DigestUtil.sha3_512(is);
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return SHA3-512 digest as a 64-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if reading bytes from {@code data} fails
     */
    public static byte[] sha3_512(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return digest(getSha3_512Digest(), data);
    }

    /**
     * Calculates the SHA3-512 digest of a string (converted to UTF-8 bytes).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] hash = DigestUtil.sha3_512("message");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return SHA3-512 digest as a 64-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null} or the text contains an unpaired UTF-16 surrogate
     */
    public static byte[] sha3_512(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return digestUtf8(getSha3_512Digest(), data);
    }

    /**
     * Calculates the SHA3-512 digest and returns it as a 128-character hexadecimal string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String hash = DigestUtil.sha3_512Hex("critical data".getBytes());
     * }</pre>
     *
     * @param data The data to digest (must not be {@code null})
     * @return SHA3-512 digest as a 128-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     */
    public static String sha3_512Hex(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha3_512(data));
    }

    /**
     * Calculates the SHA3-512 digest of stream data and returns it as a hex string.
     * The stream is read completely but NOT closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("file.dat")) {
     *     String hash = DigestUtil.sha3_512Hex(is);
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return SHA3-512 digest as a 128-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if reading bytes from {@code data} fails
     */
    public static String sha3_512Hex(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha3_512(data));
    }

    /**
     * Calculates the SHA3-512 digest of a string and returns it as a hex string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String hash = DigestUtil.sha3_512Hex("message");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return SHA3-512 digest as a 128-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null} or the text contains an unpaired UTF-16 surrogate
     */
    public static String sha3_512Hex(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha3_512(data));
    }

    /**
     * Calculates the SHA-384 digest of the input data and returns it as a 48-byte array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] hash = DigestUtil.sha384("data".getBytes());
     * }</pre>
     *
     * @param data The data to digest (must not be {@code null})
     * @return SHA-384 digest as a 48-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     */
    public static byte[] sha384(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return getSha384Digest().digest(data);
    }

    /**
     * Calculates the SHA-384 digest of data from an InputStream.
     * The stream is read completely but NOT closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("file.dat")) {
     *     byte[] hash = DigestUtil.sha384(is);
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return SHA-384 digest as a 48-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if reading bytes from {@code data} fails
     */
    public static byte[] sha384(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return digest(getSha384Digest(), data);
    }

    /**
     * Calculates the SHA-384 digest of a string (converted to UTF-8 bytes).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] hash = DigestUtil.sha384("message");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return SHA-384 digest as a 48-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null} or the text contains an unpaired UTF-16 surrogate
     */
    public static byte[] sha384(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return digestUtf8(getSha384Digest(), data);
    }

    /**
     * Calculates the SHA-384 digest and returns it as a 96-character hexadecimal string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String hash = DigestUtil.sha384Hex("data".getBytes());
     * }</pre>
     *
     * @param data The data to digest (must not be {@code null})
     * @return SHA-384 digest as a 96-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     */
    public static String sha384Hex(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha384(data));
    }

    /**
     * Calculates the SHA-384 digest of stream data and returns it as a hex string.
     * The stream is read completely but NOT closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("file.dat")) {
     *     String hash = DigestUtil.sha384Hex(is);
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return SHA-384 digest as a 96-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if reading bytes from {@code data} fails
     */
    public static String sha384Hex(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha384(data));
    }

    /**
     * Calculates the SHA-384 digest of a string and returns it as a hex string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String hash = DigestUtil.sha384Hex("message");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return SHA-384 digest as a 96-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null} or the text contains an unpaired UTF-16 surrogate
     */
    public static String sha384Hex(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha384(data));
    }

    /**
     * Calculates the SHA-512 digest of the input data and returns it as a 64-byte array.
     * Provides maximum security in the SHA-2 family.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] hash = DigestUtil.sha512("critical data".getBytes());
     * }</pre>
     *
     * @param data The data to digest (must not be {@code null})
     * @return SHA-512 digest as a 64-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     */
    public static byte[] sha512(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return getSha512Digest().digest(data);
    }

    /**
     * Calculates the SHA-512 digest of data from an InputStream.
     * The stream is read completely but NOT closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("file.dat")) {
     *     byte[] hash = DigestUtil.sha512(is);
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return SHA-512 digest as a 64-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if reading bytes from {@code data} fails
     */
    public static byte[] sha512(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return digest(getSha512Digest(), data);
    }

    /**
     * Calculates the SHA-512 digest of a string (converted to UTF-8 bytes).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] hash = DigestUtil.sha512("message");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return SHA-512 digest as a 64-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null} or the text contains an unpaired UTF-16 surrogate
     */
    public static byte[] sha512(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return digestUtf8(getSha512Digest(), data);
    }

    /**
     * Calculates the SHA-512 digest of a file's contents and returns it as a 64-byte array.
     * The file is opened, read to the end in chunks, and closed before returning.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] hash = DigestUtil.sha512(new File("document.pdf"));
     * }</pre>
     *
     * @param data The file to read and digest (must exist and be readable)
     * @return SHA-512 digest as a 64-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if opening, reading, or closing the file {@code data} fails
     */
    public static byte[] sha512(final File data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return digest(getSha512Digest(), data);
    }

    /**
     * Calculates the SHA-512 digest of the contents of the file at the specified path and returns it as a 64-byte array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] hash = DigestUtil.sha512(Paths.get("document.pdf"));
     * }</pre>
     *
     * @param data The path to the file to digest (must not be {@code null})
     * @param options optional open options for the file; if not specified, default read options are used
     * @return SHA-512 digest as a 64-byte array
     * @throws IllegalArgumentException if {@code data} or {@code options} is {@code null}, or if {@code options}
     *         contains an invalid combination of open options
     * @throws NullPointerException if an element of {@code options} is {@code null}
     * @throws UnsupportedOperationException if an open option is not supported for an input stream
     * @throws IOException if opening, reading, or closing the file {@code data} fails
     */
    @SafeVarargs
    public static byte[] sha512(final Path data, final OpenOption... options)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException, IOException {
        N.checkArgNotNull(data, cs.data);
        N.checkArgNotNull(options, cs.options);

        return digest(getSha512Digest(), data, options);
    }

    /**
     * Calculates the SHA-512/224 digest of the input data and returns it as a 28-byte array.
     * This is a truncated variant of SHA-512 that produces 224-bit output.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] hash = DigestUtil.sha512_224("data".getBytes());
     * }</pre>
     *
     * @param data The data to digest (must not be {@code null})
     * @return SHA-512/224 digest as a 28-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     */
    public static byte[] sha512_224(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return getSha512_224Digest().digest(data);
    }

    /**
     * Calculates the SHA-512/224 digest of data from an InputStream.
     * The stream is read completely but NOT closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("file.dat")) {
     *     byte[] hash = DigestUtil.sha512_224(is);
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return SHA-512/224 digest as a 28-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if reading bytes from {@code data} fails
     */
    public static byte[] sha512_224(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return digest(getSha512_224Digest(), data);
    }

    /**
     * Calculates the SHA-512/224 digest of a string (converted to UTF-8 bytes).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] hash = DigestUtil.sha512_224("message");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return SHA-512/224 digest as a 28-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null} or the text contains an unpaired UTF-16 surrogate
     */
    public static byte[] sha512_224(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return digestUtf8(getSha512_224Digest(), data);
    }

    /**
     * Calculates the SHA-512/224 digest and returns it as a 56-character hexadecimal string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String hash = DigestUtil.sha512_224Hex("data".getBytes());
     * }</pre>
     *
     * @param data The data to digest (must not be {@code null})
     * @return SHA-512/224 digest as a 56-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     */
    public static String sha512_224Hex(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha512_224(data));
    }

    /**
     * Calculates the SHA-512/224 digest of stream data and returns it as a hex string.
     * The stream is read completely but NOT closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("file.dat")) {
     *     String hash = DigestUtil.sha512_224Hex(is);
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return SHA-512/224 digest as a 56-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if reading bytes from {@code data} fails
     */
    public static String sha512_224Hex(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha512_224(data));
    }

    /**
     * Calculates the SHA-512/224 digest of a string and returns it as a hex string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String hash = DigestUtil.sha512_224Hex("message");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return SHA-512/224 digest as a 56-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null} or the text contains an unpaired UTF-16 surrogate
     */
    public static String sha512_224Hex(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha512_224(data));
    }

    /**
     * Calculates the SHA-512/256 digest of the input data and returns it as a 32-byte array.
     * The relative performance of this truncated variant and SHA-256 depends on the digest provider and hardware.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] hash = DigestUtil.sha512_256("data".getBytes());
     * }</pre>
     *
     * @param data The data to digest (must not be {@code null})
     * @return SHA-512/256 digest as a 32-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     */
    public static byte[] sha512_256(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return getSha512_256Digest().digest(data);
    }

    /**
     * Calculates the SHA-512/256 digest of data from an InputStream.
     * The stream is read completely but NOT closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("file.dat")) {
     *     byte[] hash = DigestUtil.sha512_256(is);
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return SHA-512/256 digest as a 32-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if reading bytes from {@code data} fails
     */
    public static byte[] sha512_256(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return digest(getSha512_256Digest(), data);
    }

    /**
     * Calculates the SHA-512/256 digest of a string (converted to UTF-8 bytes).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] hash = DigestUtil.sha512_256("message");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return SHA-512/256 digest as a 32-byte array
     * @throws IllegalArgumentException if {@code data} is {@code null} or the text contains an unpaired UTF-16 surrogate
     */
    public static byte[] sha512_256(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return digestUtf8(getSha512_256Digest(), data);
    }

    /**
     * Calculates the SHA-512/256 digest and returns it as a 64-character hexadecimal string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String hash = DigestUtil.sha512_256Hex("data".getBytes());
     * }</pre>
     *
     * @param data The data to digest (must not be {@code null})
     * @return SHA-512/256 digest as a 64-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     */
    public static String sha512_256Hex(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha512_256(data));
    }

    /**
     * Calculates the SHA-512/256 digest of stream data and returns it as a hex string.
     * The stream is read completely but NOT closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("file.dat")) {
     *     String hash = DigestUtil.sha512_256Hex(is);
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return SHA-512/256 digest as a 64-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if reading bytes from {@code data} fails
     */
    public static String sha512_256Hex(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha512_256(data));
    }

    /**
     * Calculates the SHA-512/256 digest of a string and returns it as a hex string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String hash = DigestUtil.sha512_256Hex("message");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return SHA-512/256 digest as a 64-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null} or the text contains an unpaired UTF-16 surrogate
     */
    public static String sha512_256Hex(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha512_256(data));
    }

    /**
     * Calculates the SHA-512 digest and returns it as a 128-character hexadecimal string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String hash = DigestUtil.sha512Hex("critical data".getBytes());
     * }</pre>
     *
     * @param data The data to digest (must not be {@code null})
     * @return SHA-512 digest as a 128-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     */
    public static String sha512Hex(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha512(data));
    }

    /**
     * Calculates the SHA-512 digest of stream data and returns it as a hex string.
     * The stream is read completely but NOT closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("file.dat")) {
     *     String hash = DigestUtil.sha512Hex(is);
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return SHA-512 digest as a 128-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if reading bytes from {@code data} fails
     */
    public static String sha512Hex(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha512(data));
    }

    /**
     * Calculates the SHA-512 digest of a string and returns it as a hex string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String hash = DigestUtil.sha512Hex("message");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return SHA-512 digest as a 128-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null} or the text contains an unpaired UTF-16 surrogate
     */
    public static String sha512Hex(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha512(data));
    }

    /**
     * Calculates the SHA-512 digest of a file's contents and returns it as a 128-character hexadecimal string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String checksum = DigestUtil.sha512Hex(new File("document.pdf"));
     * }</pre>
     *
     * @param data The file to read and digest (must exist and be readable)
     * @return SHA-512 digest as a 128-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @throws IOException if opening, reading, or closing the file {@code data} fails
     */
    public static String sha512Hex(final File data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return Hex.encodeToString(sha512(data));
    }

    /**
     * Calculates the SHA-512 digest of the contents of the file at the specified path and returns it as a hex string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String checksum = DigestUtil.sha512Hex(Paths.get("document.pdf"));
     * }</pre>
     *
     * @param data The path to the file to digest (must not be {@code null})
     * @param options optional open options for the file; if not specified, default read options are used
     * @return SHA-512 digest as a 128-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} or {@code options} is {@code null}, or if {@code options}
     *         contains an invalid combination of open options
     * @throws NullPointerException if an element of {@code options} is {@code null}
     * @throws UnsupportedOperationException if an open option is not supported for an input stream
     * @throws IOException if opening, reading, or closing the file {@code data} fails
     */
    @SafeVarargs
    public static String sha512Hex(final Path data, final OpenOption... options)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException, IOException {
        N.checkArgNotNull(data, cs.data);
        N.checkArgNotNull(options, cs.options);

        return Hex.encodeToString(sha512(data, options));
    }

    /**
     * Calculates the SHA-1 digest and returns it as a hexadecimal string.
     *
     * <p><strong>WARNING:</strong> SHA-1 is deprecated for cryptographic use.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String legacyHash = DigestUtil.shaHex(Strings.getBytesUtf8("data"));    // deprecated
     * String preferredHash = DigestUtil.sha1Hex(Strings.getBytesUtf8("data"));
     * }</pre>
     *
     * @param data The data to digest (must not be {@code null})
     * @return SHA-1 digest as a 40-character lowercase hexadecimal string
     * @deprecated Use {@link #sha1Hex(byte[])} instead
     * @throws IllegalArgumentException if {@code data} is {@code null}
     */
    @Deprecated
    public static String shaHex(final byte[] data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return sha1Hex(data);
    }

    /**
     * Calculates the SHA-1 digest of stream data and returns it as a hex string.
     * The stream is read completely but NOT closed.
     *
     * <p><strong>WARNING:</strong> SHA-1 is deprecated for cryptographic use.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream is = new FileInputStream("file.dat")) {
     *     String hash = DigestUtil.shaHex(is);  // deprecated
     *     // Prefer: DigestUtil.sha1Hex(is)
     * }
     * }</pre>
     *
     * @param data The InputStream to read and digest (must not be {@code null})
     * @return SHA-1 digest as a 40-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null}
     * @deprecated Use {@link #sha1Hex(InputStream)} instead
     * @throws IOException if reading bytes from {@code data} fails
     */
    @Deprecated
    public static String shaHex(final InputStream data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(data, cs.data);

        return sha1Hex(data);
    }

    /**
     * Calculates the SHA-1 digest of a string and returns it as a hex string.
     *
     * <p><strong>WARNING:</strong> SHA-1 is deprecated for cryptographic use.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String legacyHash = DigestUtil.shaHex("message");    // deprecated
     * String preferredHash = DigestUtil.sha1Hex("message");
     * }</pre>
     *
     * @param data The string to digest (must not be {@code null})
     * @return SHA-1 digest as a 40-character lowercase hexadecimal string
     * @throws IllegalArgumentException if {@code data} is {@code null} or the text contains an unpaired UTF-16 surrogate
     * @deprecated Use {@link #sha1Hex(String)} instead
     */
    @Deprecated
    public static String shaHex(final String data) throws IllegalArgumentException {
        N.checkArgNotNull(data, cs.data);

        return sha1Hex(data);
    }

    /**
     * Updates the given MessageDigest with the specified byte array data.
     * This method is useful when computing digests incrementally.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MessageDigest md = DigestUtil.getSha256Digest();
     * DigestUtil.updateDigest(md, part1);
     * DigestUtil.updateDigest(md, part2);
     * byte[] finalHash = md.digest();
     * }</pre>
     *
     * @param messageDigest the MessageDigest to update (must not be {@code null})
     * @param valueToDigest the byte array to add to the digest (must not be {@code null})
     * @return The updated MessageDigest (the same instance as the input)
     * @throws IllegalArgumentException if {@code messageDigest} or {@code valueToDigest} is {@code null}
     */
    public static MessageDigest updateDigest(final MessageDigest messageDigest, final byte[] valueToDigest) throws IllegalArgumentException {
        N.checkArgNotNull(messageDigest, cs.messageDigest);
        N.checkArgNotNull(valueToDigest, cs.valueToDigest);

        messageDigest.update(valueToDigest);
        return messageDigest;
    }

    /**
     * Updates the given MessageDigest with data from a ByteBuffer.
     * The ByteBuffer's position will be advanced to its limit.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MessageDigest md = DigestUtil.getSha256Digest();
     * ByteBuffer buffer = ByteBuffer.wrap("data".getBytes());
     * DigestUtil.updateDigest(md, buffer);
     * byte[] hash = md.digest();
     * }</pre>
     *
     * @param messageDigest the MessageDigest to update (must not be {@code null})
     * @param valueToDigest the ByteBuffer containing data to add; position is advanced to the limit
     * @return The updated MessageDigest (the same instance as the input)
     * @throws IllegalArgumentException if {@code messageDigest} or {@code valueToDigest} is {@code null}
     */
    public static MessageDigest updateDigest(final MessageDigest messageDigest, final ByteBuffer valueToDigest) throws IllegalArgumentException {
        N.checkArgNotNull(messageDigest, cs.messageDigest);
        N.checkArgNotNull(valueToDigest, cs.valueToDigest);

        messageDigest.update(valueToDigest);
        return messageDigest;
    }

    /**
     * Reads through a File and updates the MessageDigest with its contents.
     * The file is opened by this method, read to the end, and closed before returning.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MessageDigest md = DigestUtil.getSha256Digest();
     * DigestUtil.updateDigest(md, new File("document.pdf"));
     * byte[] hash = md.digest();
     * }</pre>
     *
     * @param digest the MessageDigest to update (must not be {@code null})
     * @param data the File to read (must exist and be readable)
     * @return The updated MessageDigest (the same instance as the input)
     * @throws IllegalArgumentException if {@code digest} or {@code data} is {@code null}
     * @throws IOException if the file cannot be opened or an I/O failure occurs while reading or closing it
     */
    public static MessageDigest updateDigest(final MessageDigest digest, final File data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(digest, cs.digest);
        N.checkArgNotNull(data, cs.data);

        // updateDigest(MessageDigest, InputStream) already reads in BUFFER_SIZE (8 KB) chunks,
        // so wrapping in BufferedInputStream would only allocate a second unused 8 KB buffer.
        try (InputStream inputStream = new FileInputStream(data)) {
            return updateDigest(digest, inputStream);
        }
    }

    /**
     * Updates a MessageDigest from data read from a FileChannel using NIO.
     * This is efficient for large files.
     *
     * @param digest The MessageDigest to update.
     * @param data The FileChannel to read from.
     * @return The updated MessageDigest.
     * @throws NullPointerException if {@code digest} or {@code data} is {@code null}
     * @throws IOException if the file channel is closed or reading from it fails
     */
    private static MessageDigest updateDigest(final MessageDigest digest, final FileChannel data) throws NullPointerException, IOException {
        N.requireNonNull(digest, cs.digest);
        final ByteBuffer buffer = ByteBuffer.allocate(BUFFER_SIZE);

        // -1, 0 and positive counts are handled explicitly. ReadableByteChannel.read is specified to
        // return "possibly zero", and only -1 means end of input, so `> 0` alone would treat a zero as
        // end-of-input and silently digest a TRUNCATED file. The buffer is cleared before every read, so
        // a zero is not expected here in practice; handling it costs nothing and keeps the loop correct
        // for any channel that does return one.
        int read = data.read(buffer);

        while (read != -1) {
            if (read > 0) {
                buffer.flip();
                digest.update(buffer);
                buffer.clear();
            }

            read = data.read(buffer);
        }

        return digest;
    }

    /**
     * Reads through an InputStream and updates the MessageDigest with the data.
     * The stream is read completely to EOF but is NOT closed by this method;
     * closing it is the caller's responsibility.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MessageDigest md = DigestUtil.getMd5Digest();
     * try (InputStream is = new FileInputStream("large.dat")) {
     *     DigestUtil.updateDigest(md, is);
     * }
     * byte[] hash = md.digest();
     * }</pre>
     *
     * @param digest the MessageDigest to update (must not be {@code null})
     * @param inputStream the InputStream to read (not closed by this method)
     * @return The updated MessageDigest (the same instance as the input)
     * @throws IllegalArgumentException if {@code digest} or {@code inputStream} is {@code null}
     * @throws IOException if reading from {@code inputStream} fails
     */
    public static MessageDigest updateDigest(final MessageDigest digest, final InputStream inputStream) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(digest, cs.digest);
        N.checkArgNotNull(inputStream, cs.inputStream);

        final byte[] buffer = new byte[BUFFER_SIZE];
        int read = inputStream.read(buffer, 0, BUFFER_SIZE);

        while (read > -1) {
            digest.update(buffer, 0, read);
            read = inputStream.read(buffer, 0, BUFFER_SIZE);
        }

        return digest;
    }

    /**
     * Reads through a file at the specified Path and updates the MessageDigest.
     * The file stream is automatically closed after reading.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MessageDigest md = DigestUtil.getSha256Digest();
     * DigestUtil.updateDigest(md, Paths.get("data.txt"));
     * byte[] hash = md.digest();
     * }</pre>
     *
     * @param digest the MessageDigest to update (must not be {@code null})
     * @param path the Path to the file to read (must not be {@code null})
     * @param options optional open options for the file (e.g., {@code StandardOpenOption.READ});
     *                if not specified, default options are used
     * @return The updated MessageDigest (the same instance as the input)
     * @throws IllegalArgumentException if {@code digest}, {@code path} or {@code options} is {@code null},
     *         or if {@code options} contains an invalid combination of open options
     * @throws NullPointerException if an element of {@code options} is {@code null}
     * @throws UnsupportedOperationException if an open option is not supported for an input stream
     * @throws IOException if the file cannot be opened or an I/O failure occurs while reading or closing it
     */
    @SafeVarargs
    public static MessageDigest updateDigest(final MessageDigest digest, final Path path, final OpenOption... options)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException, IOException {
        N.checkArgNotNull(digest, cs.digest);
        N.checkArgNotNull(path, cs.path);
        N.checkArgNotNull(options, cs.options);

        try (InputStream inputStream = Files.newInputStream(path, options)) {
            return updateDigest(digest, inputStream);
        }
    }

    /**
     * Reads through a RandomAccessFile using NIO (FileChannel) and updates the MessageDigest.
     * The RandomAccessFile is read from its current position to the end,
     * and the file position is advanced as a side effect. The file is NOT closed by this method.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MessageDigest md = DigestUtil.getSha256Digest();
     * try (RandomAccessFile raf = new RandomAccessFile("large.dat", "r")) {
     *     DigestUtil.updateDigest(md, raf);
     * }
     * byte[] hash = md.digest();
     * }</pre>
     *
     * @param digest the MessageDigest to update (must not be {@code null})
     * @param data the RandomAccessFile to read (must not be {@code null})
     * @return The updated MessageDigest (the same instance as the input)
     * @throws IllegalArgumentException if {@code digest} or {@code data} is {@code null}
     * @throws IOException if the file channel is closed or reading from it fails
     */
    public static MessageDigest updateDigest(final MessageDigest digest, final RandomAccessFile data) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(digest, cs.digest);
        N.checkArgNotNull(data, cs.data);

        return updateDigest(digest, data.getChannel());
    }

    /**
     * Updates the given MessageDigest with a string value converted to UTF-8 bytes.
     * This is a convenience method for updating a digest incrementally with text data.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MessageDigest md = DigestUtil.getSha256Digest();
     * DigestUtil.updateDigest(md, "Hello ");
     * DigestUtil.updateDigest(md, "World");
     * String hash = Hex.encodeToString(md.digest());
     * }</pre>
     *
     * @param messageDigest the MessageDigest to update (must not be {@code null})
     * @param valueToDigest the string value to add to the digest, encoded as UTF-8
     * @return The updated MessageDigest (the same instance as the input)
     * @throws IllegalArgumentException if {@code messageDigest} or {@code valueToDigest} is {@code null},
     *         or if the text contains an unpaired UTF-16 surrogate
     */
    public static MessageDigest updateDigest(final MessageDigest messageDigest, final String valueToDigest) throws IllegalArgumentException {
        N.checkArgNotNull(messageDigest, cs.messageDigest);
        N.checkArgNotNull(valueToDigest, cs.valueToDigest);

        if (valueToDigest.isEmpty()) {
            return messageDigest;
        }

        // updateDigestUtf8 rejects an unpaired surrogate before touching the caller's MessageDigest.
        updateDigestUtf8(messageDigest, valueToDigest);
        return messageDigest;
    }

    private static byte[] digestUtf8(final MessageDigest digest, final String text) {
        if (!text.isEmpty()) {
            updateDigestUtf8(digest, text);
        }

        return digest.digest();
    }

    private static void validateUtf16Surrogates(final String text) {
        final int len = text.length();

        for (int i = 0; i < len; i++) {
            final char c = text.charAt(i);

            if (c >= Character.MIN_SURROGATE && c <= Character.MAX_SURROGATE) {
                if (!Character.isHighSurrogate(c) || i + 1 >= len || !Character.isLowSurrogate(text.charAt(i + 1))) {
                    throw new IllegalArgumentException("Unpaired surrogate at index " + i);
                }

                i++;
            }
        }
    }

    /** Chars encoded per {@code String.getBytes} call for a long string: at most 192 KB of UTF-8 per chunk. */
    private static final int STRING_CHUNK_CHARS = 1 << 16;

    /**
     * Feeds the strict UTF-8 encoding of {@code text} into {@code digest}. An unpaired surrogate is rejected with
     * {@link IllegalArgumentException} before the digest is touched (as r148's {@code Utf8.encodedLength} check did), so
     * a failure never leaves the caller's digest partly updated. The validated text is then encoded with the JDK's
     * {@code String.getBytes(UTF_8)} - a plain copy for a Latin-1 string, much faster than encoding char by char - and a
     * string longer than {@link #STRING_CHUNK_CHARS} is encoded chunk by chunk (never splitting a surrogate pair), so
     * no O(n) byte[] is allocated for it.
     */
    private static void updateDigestUtf8(final MessageDigest digest, final String text) {
        validateUtf16Surrogates(text);

        final int len = text.length();

        if (len <= STRING_CHUNK_CHARS) {
            digest.update(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return;
        }

        int from = 0;

        while (from < len) {
            int to = utf8ChunkEnd(from, len);

            // Keep a surrogate pair in one chunk: a chunk ending in a high surrogate would be encoded as '?'.
            if (to < len && Character.isHighSurrogate(text.charAt(to - 1))) {
                to--;
            }

            digest.update(text.substring(from, to).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            from = to;
        }
    }

    static int utf8ChunkEnd(final int from, final int length) {
        // Limit the increment before adding it so the final chunk of a near-2 GiB string stays in range.
        return from + Math.min(STRING_CHUNK_CHARS, length - from);
    }

    /**
     * Contains standard algorithm names for {@link MessageDigest} that can be used with the
     * {@link DigestUtil#getDigest(String)} method and other methods requiring algorithm names.
     *
     * <p>These constants represent the standard names as defined in the Java Cryptography
     * Architecture Standard Algorithm Name Documentation.</p>
     *
     * @see <a href="https://docs.oracle.com/en/java/javase/11/docs/specs/security/standard-names.html">
     *      Java Security Standard Algorithm Names</a>
     */
    public static final class MessageDigestAlgorithms {

        /**
         * The MD2 message digest algorithm defined in RFC 1319.
         * This algorithm is obsolete and should not be used.
         */
        public static final String MD2 = "MD2";

        /**
         * The MD5 message digest algorithm defined in RFC 1321.
         * This algorithm is cryptographically broken and should not be used for security.
         */
        public static final String MD5 = "MD5";

        /**
         * The SHA-1 hash algorithm defined in FIPS PUB 180-2.
         * This algorithm is deprecated for cryptographic use.
         */
        public static final String SHA_1 = "SHA-1";

        /**
         * The SHA-224 hash algorithm defined in FIPS PUB 180-3.
         * Present in Oracle Java 8.
         */
        public static final String SHA_224 = "SHA-224";

        /**
         * The SHA-256 hash algorithm defined in FIPS PUB 180-2.
         * This is currently recommended for general cryptographic use.
         */
        public static final String SHA_256 = "SHA-256";

        /**
         * The SHA-384 hash algorithm defined in FIPS PUB 180-2.
         * Provides higher security than SHA-256.
         */
        public static final String SHA_384 = "SHA-384";

        /**
         * The SHA-512 hash algorithm defined in FIPS PUB 180-2.
         * Provides maximum security in the SHA-2 family.
         */
        public static final String SHA_512 = "SHA-512";

        /**
         * The SHA-512/224 hash algorithm defined in FIPS PUB 180-4.
         * A truncated variant of SHA-512. Included starting in Oracle Java 9.
         */
        public static final String SHA_512_224 = "SHA-512/224";

        /**
         * The SHA-512/256 hash algorithm defined in FIPS PUB 180-4.
         * A truncated variant of SHA-512. Included starting in Oracle Java 9.
         */
        public static final String SHA_512_256 = "SHA-512/256";

        /**
         * The SHA3-224 hash algorithm defined in FIPS PUB 202.
         * Part of the SHA-3 family. Included starting in Oracle Java 9.
         */
        public static final String SHA3_224 = "SHA3-224";

        /**
         * The SHA3-256 hash algorithm defined in FIPS PUB 202.
         * Part of the SHA-3 family. Included starting in Oracle Java 9.
         */
        public static final String SHA3_256 = "SHA3-256";

        /**
         * The SHA3-384 hash algorithm defined in FIPS PUB 202.
         * Part of the SHA-3 family. Included starting in Oracle Java 9.
         */
        public static final String SHA3_384 = "SHA3-384";

        /**
         * The SHA3-512 hash algorithm defined in FIPS PUB 202.
         * Part of the SHA-3 family. Included starting in Oracle Java 9.
         */
        public static final String SHA3_512 = "SHA3-512";

        /**
         * Returns an array containing all MessageDigest algorithm name constants defined in this class.
         * A new array is returned on each call to prevent external mutation.
         * This is useful for testing algorithm availability or iterating through algorithms.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * for (String algorithm : MessageDigestAlgorithms.values()) {
         *     if (DigestUtil.isAvailable(algorithm)) {
         *         System.out.println(algorithm + " is available");
         *     }
         * }
         * }</pre>
         *
         * @return A new array containing all algorithm name constants defined in this class
         */
        public static String[] values() {
            // Do not use a constant array here as that can be changed externally by accident or design
            return new String[] { MD2, MD5, SHA_1, SHA_224, SHA_256, SHA_384, SHA_512, SHA_512_224, SHA_512_256, SHA3_224, SHA3_256, SHA3_384, SHA3_512 };
        }

        private MessageDigestAlgorithms() {
            // cannot be instantiated.
        }
    }
}
