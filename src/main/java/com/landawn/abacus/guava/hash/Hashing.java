/*
 * Copyright (C) 2011 The Guava Authors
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

package com.landawn.abacus.guava.hash;

import java.security.Key;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.zip.Adler32;
import java.util.zip.CRC32;
import java.util.zip.Checksum;

import com.google.common.hash.HashCode;
import com.landawn.abacus.util.N;

/**
 * Utility class providing static factory methods to obtain various {@link HashFunction} instances
 * and other hashing-related utilities. This class serves as the main entry point for accessing
 * different hashing algorithms including cryptographic (SHA, MD5) and non-cryptographic
 * (Murmur3, CRC32) hash functions.
 *
 * <p>Note: It's copied from Google Guava under Apache License 2.0 and may be modified.</p>
 *
 * <p>This class is a wrapper around Google Guava's hashing utilities, providing a convenient
 * API for common hashing operations. It includes support for:
 * <ul>
 *   <li>General-purpose hash functions (goodFastHash)</li>
 *   <li>Murmur3 hash functions (32-bit and 128-bit variants)</li>
 *   <li>SipHash-2-4 algorithm</li>
 *   <li>Cryptographic hash functions (MD5, SHA-1, SHA-256, SHA-384, SHA-512)</li>
 *   <li>HMAC variants</li>
 *   <li>Checksum algorithms (CRC32, CRC32C, Adler32)</li>
 *   <li>FarmHash Fingerprint64</li>
 *   <li>Hash function composition (concatenating)</li>
 *   <li>Hash code combination methods</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Simple hashing
 * HashCode hash = Hashing.sha256().hash("Hello World".getBytes(StandardCharsets.UTF_8));
 *
 * // Using a Hasher for multiple inputs
 * long userId = 12345L;
 * String userName = "john";
 * HashCode combined = Hashing.murmur3_128()
 *     .newHasher()
 *     .put(userId)
 *     .put(userName, StandardCharsets.UTF_8)
 *     .hash();
 * }</pre>
 *
 * @author Kevin Bourrillion
 * @author Dimitris Andreou
 * @author Kurt Alfred Kluever
 * @see HashFunction
 * @see HashCode
 * @see Hasher
 * @see com.google.common.hash.Hashing
 */
public final class Hashing {

    private Hashing() {
        // Utility class - prevent instantiation
    }

    /**
     * Returns a general-purpose, temporary-use, non-cryptographic hash function that produces
     * hash codes of at least the specified number of bits. The returned function is suitable
     * for in-memory data structures but should not be used for persistent storage or
     * cross-process communication.
     *
     * <p>The algorithm implemented by the returned function is unspecified and may change
     * between different executions of the program. A new random seed is chosen each time
     * the Hashing class is loaded.
     *
     * <p><b>Warning:</b> Do not use this method if hash codes may escape the current process
     * in any way (e.g., being sent over RPC or saved to disk). The hash codes will not be
     * consistent across different JVM instances.
     *
     * <p>Multiple calls to this method with the same {@code minimumBits} value within the
     * same JVM instance will return identically-behaving HashFunction instances.
     *
     * <p><b>When to Use goodFastHash() vs. Specific Algorithms:</b></p>
     * <table border="1">
     * <caption>Hash Function Selection Guide</caption>
     * <tr>
     *   <th>Use Case</th>
     *   <th>Recommended Function</th>
     *   <th>Reason</th>
     * </tr>
     * <tr>
     *   <td>In-memory hash tables, caches</td>
     *   <td>{@code goodFastHash(32)} or {@code goodFastHash(64)}</td>
     *   <td>Optimized for speed, good distribution</td>
     * </tr>
     * <tr>
     *   <td>Persistent storage, cross-process</td>
     *   <td>{@link #murmur3_128()} or {@link #murmur3_32()}</td>
     *   <td>Consistent across JVM restarts</td>
     * </tr>
     * <tr>
     *   <td>Security, data integrity</td>
     *   <td>{@link #sha256()} or {@link #sha512()}</td>
     *   <td>Cryptographically secure</td>
     * </tr>
     * <tr>
     *   <td>Checksums, error detection</td>
     *   <td>{@link #crc32c()} or {@link #crc32()}</td>
     *   <td>Designed for error detection</td>
     * </tr>
     * <tr>
     *   <td>Hash table DoS protection</td>
     *   <td>{@link #sipHash24(long, long)}</td>
     *   <td>Keyed hashing resists attacks</td>
     * </tr>
     * </table>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // For temporary in-memory use
     * HashFunction hashFunc = Hashing.goodFastHash(128);
     * HashCode hash = hashFunc.hash("data".getBytes(StandardCharsets.UTF_8));
     *
     * // For persistent use, choose a specific algorithm instead:
     * HashFunction persistentHash = Hashing.murmur3_128();
     * HashCode stableHash = persistentHash.hash("data".getBytes(StandardCharsets.UTF_8));
     * }</pre>
     *
     * @param minimumBits a positive integer specifying the minimum number of bits the
     *                    hash code should have (the actual number of bits may be higher;
     *                    currently 32 bits, or the next multiple of 128 bits). Must not exceed
     *                    {@code Integer.MAX_VALUE - 127}, the largest value whose rounding to a
     *                    multiple of 128 still fits in an {@code int}.
     * @return a hash function that produces hash codes of length {@code minimumBits} or greater
     * @throws IllegalArgumentException if {@code minimumBits} is not positive or is greater than
     *         {@code Integer.MAX_VALUE - 127}.
     * @see #murmur3_128()
     * @see #murmur3_32()
     * @see #sha256()
     * @see #sipHash24(long, long)
     */
    public static HashFunction goodFastHash(final int minimumBits) throws IllegalArgumentException {
        // Guava's rounding-up-to-a-multiple-of-128 overflows above this bound (MAX_VALUE -> a 128-bit function,
        // MAX_VALUE - 40 -> NegativeArraySizeException), silently breaking the "minimumBits or greater" contract.
        if (minimumBits <= 0 || minimumBits > Integer.MAX_VALUE - 127) {
            throw new IllegalArgumentException("minimumBits must be in [1, " + (Integer.MAX_VALUE - 127) + "]: " + minimumBits);
        }

        // Mirror Guava's two shared functions. Larger requests build a variable number
        // of component functions, so retaining those by size could grow without bound.
        if (minimumBits <= 128) {
            return minimumBits <= 32 ? GoodFastHashHolder.HASH_32 : GoodFastHashHolder.HASH_128;
        }

        return GuavaHashFunction.wrap(com.google.common.hash.Hashing.goodFastHash(minimumBits));
    }

    /**
     * Returns a hash function implementing the 32-bit Murmur3 algorithm (x86 variant) with
     * the specified seed value. This is a non-cryptographic hash function known for its
     * speed and good distribution properties.
     *
     * <p>The implementation corresponds to the MurmurHash3_x86_32 function (Murmur3A) from
     * the original C++ implementation. This is the little-endian variant.
     *
     * <p>This method returns the fixed version that corrects a bug in Guava's earlier
     * {@code murmur3_32} implementation (which produced incorrect results for strings
     * containing supplementary Unicode characters when hashing text as UTF-8), hence the internal name {@code murmur3_32_fixed}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HashFunction murmur = Hashing.murmur3_32(42);   // seed is 42
     * HashCode hash = murmur.hash("example".getBytes(StandardCharsets.UTF_8));
     * }</pre>
     *
     * @param seed the seed value to initialize the hash function (different seeds produce different hash values for the same input)
     * @return a Murmur3 32-bit hash function initialized with the given seed
     */
    public static HashFunction murmur3_32(final int seed) { //NOSONAR
        return seed == 0 ? murmur3_32() : GuavaHashFunction.wrapPerCharHashFunction(com.google.common.hash.Hashing.murmur3_32_fixed(seed));
    }

    /**
     * Returns a hash function implementing the 32-bit Murmur3 algorithm (x86 variant) with
     * a seed value of zero. This is equivalent to calling {@code murmur3_32(0)}.
     *
     * <p>This is a convenient method for when you don't need a specific seed value.
     * The zero seed is commonly used as a default.
     *
     * <p>Like {@link #murmur3_32(int)}, this method returns the fixed version that corrects a bug in
     * Guava's earlier {@code murmur3_32} implementation (incorrect results for strings containing
     * supplementary Unicode characters when hashing text as UTF-8); if you relied on the affected old hash values, migration is required.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HashCode hash = Hashing.murmur3_32().hash("data".getBytes(StandardCharsets.UTF_8));
     * }</pre>
     *
     * @return a Murmur3 32-bit hash function with seed value 0
     * @see #murmur3_32(int)
     */
    public static HashFunction murmur3_32() { //NOSONAR
        return Murmur3_32_Fixed_Holder.INSTANCE;
    }

    /**
     * Returns a hash function implementing the 128-bit Murmur3 algorithm (x64 variant) with
     * the specified seed value. This produces a 128-bit hash value and is suitable for
     * applications requiring larger hash codes.
     *
     * <p>The implementation corresponds to the MurmurHash3_x64_128 function (Murmur3F) from
     * the original C++ implementation. This is the little-endian variant.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HashFunction murmur128 = Hashing.murmur3_128(12345);
     * HashCode hash = murmur128.hash("large data set".getBytes(StandardCharsets.UTF_8));
     * }</pre>
     *
     * @param seed the seed value to initialize the hash function (different seeds produce different hash values for the same input)
     * @return a Murmur3 128-bit hash function initialized with the given seed
     */
    public static HashFunction murmur3_128(final int seed) { //NOSONAR
        return seed == 0 ? murmur3_128() : GuavaHashFunction.wrap(com.google.common.hash.Hashing.murmur3_128(seed));
    }

    /**
     * Returns a hash function implementing the 128-bit Murmur3 algorithm (x64 variant) with
     * a seed value of zero. This is equivalent to calling {@code murmur3_128(0)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HashCode hash128 = Hashing.murmur3_128().hash("data".getBytes(StandardCharsets.UTF_8));
     * }</pre>
     *
     * @return a Murmur3 128-bit hash function with seed value 0
     * @see #murmur3_128(int)
     */
    public static HashFunction murmur3_128() { //NOSONAR
        return Murmur3_128_Holder.INSTANCE;
    }

    /**
     * Returns a hash function implementing the 64-bit SipHash-2-4 algorithm using a default
     * seed value of {@code k = 00 01 02 ...}. SipHash is a cryptographically strong
     * pseudo-random function optimized for short inputs.
     *
     * <p>SipHash-2-4 refers to 2 compression rounds and 4 finalization rounds. It provides
     * a good balance between security and performance.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HashCode sipHash = Hashing.sipHash24().hash("secure data".getBytes(StandardCharsets.UTF_8));
     * }</pre>
     *
     * @return a SipHash-2-4 hash function with default seed
     * @see #sipHash24(long, long)
     */
    public static HashFunction sipHash24() {
        return SipHash24_Holder.INSTANCE;
    }

    /**
     * Returns a hash function implementing the 64-bit SipHash-2-4 algorithm using the
     * specified 128-bit key (provided as two 64-bit values). This allows for keyed hashing
     * which can be useful for hash tables with untrusted input.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long k0 = 0x0706050403020100L;
     * long k1 = 0x0f0e0d0c0b0a0908L;
     * HashFunction sipHash = Hashing.sipHash24(k0, k1);
     * HashCode hash = sipHash.hash("keyed data".getBytes(StandardCharsets.UTF_8));
     * }</pre>
     *
     * @param k0 the first half of the 128-bit key
     * @param k1 the second half of the 128-bit key
     * @return a SipHash-2-4 hash function initialized with the given key
     */
    public static HashFunction sipHash24(final long k0, final long k1) {
        return GuavaHashFunction.wrap(com.google.common.hash.Hashing.sipHash24(k0, k1));
    }

    /**
     * Returns a hash function implementing the MD5 hash algorithm (128 hash bits).
     * MD5 is a widely used cryptographic hash function that produces a 128-bit hash value.
     *
     * <p><b>Warning:</b> MD5 is deprecated for security purposes as it is vulnerable to
     * collision attacks. Use this method only for compatibility with legacy systems.
     * For new applications, prefer {@link #sha256()} for security or {@link #goodFastHash(int)}
     * for performance.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HashCode md5Hash = Hashing.md5().hash("legacy data".getBytes(StandardCharsets.UTF_8));
     * }</pre>
     *
     * @return a hash function implementing MD5
     * @deprecated MD5 is neither fast nor secure. For security use {@link #sha256()} or higher.
     *             For speed use {@link #goodFastHash(int)}.
     */
    @Deprecated
    public static HashFunction md5() {
        return Md5Holder.INSTANCE;
    }

    /**
     * Returns a hash function implementing the SHA-1 algorithm (160 hash bits).
     * SHA-1 is a cryptographic hash function that produces a 160-bit hash value.
     *
     * <p><b>Warning:</b> SHA-1 is deprecated for security purposes as practical collision
     * attacks have been demonstrated. Use this method only for compatibility with legacy systems.
     * For new applications, prefer {@link #sha256()} or higher.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HashCode sha1Hash = Hashing.sha1().hash("legacy data".getBytes(StandardCharsets.UTF_8));
     * }</pre>
     *
     * @return a hash function implementing SHA-1
     * @deprecated SHA-1 is neither fast nor secure. For security use {@link #sha256()} or higher.
     *             For speed use {@link #goodFastHash(int)}.
     */
    @Deprecated
    public static HashFunction sha1() {
        return Sha1Holder.INSTANCE;
    }

    /**
     * Returns a hash function implementing the SHA-256 algorithm (256 hash bits).
     * SHA-256 is part of the SHA-2 family and is widely used for cryptographic applications.
     * It provides a good balance between security and performance.
     *
     * <p>This implementation delegates to the SHA-256 {@link MessageDigest} provided by
     * the Java security framework.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HashCode sha256Hash = Hashing.sha256().hash("secure data".getBytes(StandardCharsets.UTF_8));
     * byte[] hashBytes = sha256Hash.asBytes();   // 32 bytes
     * }</pre>
     *
     * @return a hash function implementing SHA-256
     */
    public static HashFunction sha256() {
        return Sha256Holder.INSTANCE;
    }

    /**
     * Returns a hash function implementing the SHA-384 algorithm (384 hash bits).
     * SHA-384 is part of the SHA-2 family and provides higher security than SHA-256
     * at the cost of increased computation time and hash size.
     *
     * <p>This implementation delegates to the SHA-384 {@link MessageDigest} provided by
     * the Java security framework.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HashCode sha384Hash = Hashing.sha384().hash("high security data".getBytes(StandardCharsets.UTF_8));
     * }</pre>
     *
     * @return a hash function implementing SHA-384
     */
    public static HashFunction sha384() {
        return Sha384Holder.INSTANCE;
    }

    /**
     * Returns a hash function implementing the SHA-512 algorithm (512 hash bits).
     * SHA-512 is part of the SHA-2 family and provides the highest level of security
     * among the standard SHA-2 variants, producing a 512-bit hash value.
     *
     * <p>This implementation delegates to the SHA-512 {@link MessageDigest} provided by
     * the Java security framework.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HashCode sha512Hash = Hashing.sha512().hash("maximum security data".getBytes(StandardCharsets.UTF_8));
     * }</pre>
     *
     * @return a hash function implementing SHA-512
     */
    public static HashFunction sha512() {
        return Sha512Holder.INSTANCE;
    }

    /**
     * Returns a hash function implementing the HMAC (Hash-based Message Authentication Code)
     * algorithm using MD5 as the underlying hash function (128 hash bits). HMAC provides
     * message authentication using a secret key.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Key secretKey = new SecretKeySpec("secret".getBytes(StandardCharsets.UTF_8), "HmacMD5");
     * HashFunction hmac = Hashing.hmacMd5(secretKey);
     * HashCode mac = hmac.hash("message".getBytes(StandardCharsets.UTF_8));
     * }</pre>
     *
     * @param key the secret key for HMAC computation
     * @return a hash function implementing HMAC-MD5 with the given key
     * @throws NullPointerException if {@code key} is {@code null}
     * @throws IllegalArgumentException if the given key is inappropriate for initializing this MAC (e.g., a key
     *         that is not a raw secret key, such as an RSA public key). Note that the key's algorithm name is
     *         not checked against the MAC algorithm, so a {@code SecretKeySpec} labelled {@code "HmacSHA256"} is
     *         accepted by this method and yields the same MAC as {@link #hmacMd5(byte[])} over its raw bytes.
     */
    public static HashFunction hmacMd5(final Key key) throws NullPointerException, IllegalArgumentException {
        return GuavaHashFunction.wrapByteHashFunction(com.google.common.hash.Hashing.hmacMd5(key));
    }

    /**
     * Returns a hash function implementing HMAC-MD5 using a {@link javax.crypto.spec.SecretKeySpec}
     * created from the given byte array. This is a convenience method that creates the
     * key specification internally.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] keyBytes = "secret key".getBytes(StandardCharsets.UTF_8);
     * HashFunction hmac = Hashing.hmacMd5(keyBytes);
     * HashCode mac = hmac.hash("message".getBytes(StandardCharsets.UTF_8));
     * }</pre>
     *
     * @param key the key material for the secret key as a byte array
     * @return a hash function implementing HMAC-MD5 with a key created from the given bytes
     * @throws NullPointerException if {@code key} is {@code null}
     * @throws IllegalArgumentException if {@code key} is empty.
     */
    public static HashFunction hmacMd5(final byte[] key) throws NullPointerException, IllegalArgumentException {
        return GuavaHashFunction.wrapByteHashFunction(com.google.common.hash.Hashing.hmacMd5(key));
    }

    /**
     * Returns a hash function implementing the HMAC algorithm using SHA-1 as the underlying
     * hash function (160 hash bits). Provides better security than HMAC-MD5.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Key secretKey = new SecretKeySpec("secret".getBytes(StandardCharsets.UTF_8), "HmacSHA1");
     * HashFunction hmac = Hashing.hmacSha1(secretKey);
     * HashCode mac = hmac.hash("message".getBytes(StandardCharsets.UTF_8));
     * }</pre>
     *
     * @param key the secret key for HMAC computation
     * @return a hash function implementing HMAC-SHA1 with the given key
     * @throws NullPointerException if {@code key} is {@code null}
     * @throws IllegalArgumentException if the given key is inappropriate for initializing this MAC (e.g., a key
     *         that is not a raw secret key); the key's algorithm name is not checked against the MAC algorithm.
     */
    public static HashFunction hmacSha1(final Key key) throws NullPointerException, IllegalArgumentException {
        return GuavaHashFunction.wrapByteHashFunction(com.google.common.hash.Hashing.hmacSha1(key));
    }

    /**
     * Returns a hash function implementing HMAC-SHA1 using a {@link javax.crypto.spec.SecretKeySpec}
     * created from the given byte array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HashFunction hmac = Hashing.hmacSha1("mySecretKey".getBytes(StandardCharsets.UTF_8));
     * HashCode mac = hmac.hash("authenticated message".getBytes(StandardCharsets.UTF_8));
     * }</pre>
     *
     * @param key the key material for the secret key as a byte array
     * @return a hash function implementing HMAC-SHA1 with a key created from the given bytes
     * @throws NullPointerException if {@code key} is {@code null}
     * @throws IllegalArgumentException if {@code key} is empty.
     */
    public static HashFunction hmacSha1(final byte[] key) throws NullPointerException, IllegalArgumentException {
        return GuavaHashFunction.wrapByteHashFunction(com.google.common.hash.Hashing.hmacSha1(key));
    }

    /**
     * Returns a hash function implementing the HMAC algorithm using SHA-256 as the underlying
     * hash function (256 hash bits). This provides strong message authentication and is
     * recommended for new applications.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Key secretKey = new SecretKeySpec("secret".getBytes(StandardCharsets.UTF_8), "HmacSHA256");
     * HashFunction hmac = Hashing.hmacSha256(secretKey);
     * HashCode mac = hmac.hash("secure message".getBytes(StandardCharsets.UTF_8));
     * }</pre>
     *
     * @param key the secret key for HMAC computation
     * @return a hash function implementing HMAC-SHA256 with the given key
     * @throws NullPointerException if {@code key} is {@code null}
     * @throws IllegalArgumentException if the given key is inappropriate for initializing this MAC (e.g., a key
     *         that is not a raw secret key); the key's algorithm name is not checked against the MAC algorithm.
     */
    public static HashFunction hmacSha256(final Key key) throws NullPointerException, IllegalArgumentException {
        return GuavaHashFunction.wrapByteHashFunction(com.google.common.hash.Hashing.hmacSha256(key));
    }

    /**
     * Returns a hash function implementing HMAC-SHA256 using a {@link javax.crypto.spec.SecretKeySpec}
     * created from the given byte array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] key = "strongSecretKey".getBytes(StandardCharsets.UTF_8);
     * HashFunction hmac = Hashing.hmacSha256(key);
     * HashCode mac = hmac.hash("important data".getBytes(StandardCharsets.UTF_8));
     * }</pre>
     *
     * @param key the key material for the secret key as a byte array
     * @return a hash function implementing HMAC-SHA256 with a key created from the given bytes
     * @throws NullPointerException if {@code key} is {@code null}
     * @throws IllegalArgumentException if {@code key} is empty.
     */
    public static HashFunction hmacSha256(final byte[] key) throws NullPointerException, IllegalArgumentException {
        return GuavaHashFunction.wrapByteHashFunction(com.google.common.hash.Hashing.hmacSha256(key));
    }

    /**
     * Returns a hash function implementing the HMAC algorithm using SHA-512 as the underlying
     * hash function (512 hash bits). This provides the highest level of security among the
     * HMAC variants offered.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Key secretKey = new SecretKeySpec("topsecret".getBytes(StandardCharsets.UTF_8), "HmacSHA512");
     * HashFunction hmac = Hashing.hmacSha512(secretKey);
     * HashCode mac = hmac.hash("critical data".getBytes(StandardCharsets.UTF_8));
     * }</pre>
     *
     * @param key the secret key for HMAC computation
     * @return a hash function implementing HMAC-SHA512 with the given key
     * @throws NullPointerException if {@code key} is {@code null}
     * @throws IllegalArgumentException if the given key is inappropriate for initializing this MAC (e.g., a key
     *         that is not a raw secret key); the key's algorithm name is not checked against the MAC algorithm.
     */
    public static HashFunction hmacSha512(final Key key) throws NullPointerException, IllegalArgumentException {
        return GuavaHashFunction.wrapByteHashFunction(com.google.common.hash.Hashing.hmacSha512(key));
    }

    /**
     * Returns a hash function implementing HMAC-SHA512 using a {@link javax.crypto.spec.SecretKeySpec}
     * created from the given byte array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] key = new byte[64];  // 512-bit key
     * new SecureRandom().nextBytes(key);
     * HashFunction hmac = Hashing.hmacSha512(key);
     * HashCode mac = hmac.hash("top secret data".getBytes(StandardCharsets.UTF_8));
     * }</pre>
     *
     * @param key the key material for the secret key as a byte array
     * @return a hash function implementing HMAC-SHA512 with a key created from the given bytes
     * @throws NullPointerException if {@code key} is {@code null}
     * @throws IllegalArgumentException if {@code key} is empty.
     */
    public static HashFunction hmacSha512(final byte[] key) throws NullPointerException, IllegalArgumentException {
        return GuavaHashFunction.wrapByteHashFunction(com.google.common.hash.Hashing.hmacSha512(key));
    }

    /**
     * Returns a hash function implementing the CRC32C checksum algorithm (32 hash bits).
     * CRC32C uses the Castagnoli polynomial and is used in various storage systems and
     * network protocols for error detection.
     *
     * <p>CRC32C generally has better error detection properties than the standard CRC32
     * and is optimized for modern CPU architectures with hardware support.
     *
     * <p>As described by RFC 3720, Section 12.1.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HashCode checksum = Hashing.crc32c().hash("data to check".getBytes(StandardCharsets.UTF_8));
     * int crc32cValue = checksum.asInt();
     * }</pre>
     *
     * @return a hash function implementing CRC32C
     */
    public static HashFunction crc32c() {
        return Crc32cHolder.INSTANCE;
    }

    /**
     * Returns a hash function implementing the standard CRC-32 checksum algorithm (32 hash bits).
     * This implementation delegates to the {@link CRC32} {@link Checksum} class.
     *
     * <p>CRC32 is commonly used for error detection in network communications and file storage.
     * Note that CRC32 is not cryptographically secure and should not be used for security purposes.
     *
     * <p>To get the {@code long} value equivalent to {@link Checksum#getValue()} for a
     * {@code HashCode} produced by this function, use {@link HashCode#padToLong()}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HashCode crc = Hashing.crc32().hash("file contents".getBytes(StandardCharsets.UTF_8));
     * long crcValue = crc.padToLong();
     * }</pre>
     *
     * @return a hash function implementing CRC-32
     */
    public static HashFunction crc32() {
        return Crc32Holder.INSTANCE;
    }

    /**
     * Returns a hash function implementing the Adler-32 checksum algorithm (32 hash bits).
     * This implementation delegates to the {@link Adler32} {@link Checksum} class.
     *
     * <p>Adler-32 is a checksum algorithm that is faster than CRC32 but provides weaker
     * error detection. It is used in the zlib compression library.
     *
     * <p>To get the {@code long} value equivalent to {@link Checksum#getValue()} for a
     * {@code HashCode} produced by this function, use {@link HashCode#padToLong()}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HashCode adler = Hashing.adler32().hash("compressed data".getBytes(StandardCharsets.UTF_8));
     * long adlerValue = adler.padToLong();
     * }</pre>
     *
     * @return a hash function implementing Adler-32
     */
    public static HashFunction adler32() {
        return Adler32Holder.INSTANCE;
    }

    /**
     * Returns a hash function implementing FarmHash's Fingerprint64, an open-source
     * algorithm designed for generating persistent fingerprints of strings.
     *
     * <p>FarmHash Fingerprint64 produces high-quality 64-bit hash values with fewer
     * collisions than many alternatives. While not cryptographically secure, it is
     * suitable for hash tables, checksums, and fingerprinting.
     *
     * <p>The hash values generated are identical to those created using the C++ version of
     * FarmHash: the {@code HashCode} holds the 64-bit fingerprint in little-endian byte order, so
     * {@link HashCode#asLong()} returns the same 64 bits as {@code farmhash::Fingerprint64()}. The C++
     * result is an <i>unsigned</i> 64-bit value, so compare or print the Java {@code long} as unsigned
     * (see {@link com.google.common.primitives.UnsignedLongs}); fingerprints with the top bit set are
     * negative as a signed {@code long}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HashCode fingerprint = Hashing.farmHashFingerprint64()
     *     .hash("unique identifier".getBytes(StandardCharsets.UTF_8));
     * }</pre>
     *
     * @return a hash function implementing FarmHash Fingerprint64
     */
    public static HashFunction farmHashFingerprint64() {
        return FarmHashFingerprint64Holder.INSTANCE;
    }

    /**
     * Returns a hash function that computes its hash code by concatenating the hash codes
     * of two underlying hash functions. This is useful when you need a hash code of a
     * specific length that is not directly available.
     *
     * <p>The resulting hash function will have a bit length equal to the sum of the bit
     * lengths of the input functions.
     *
     * <p><b>&#9888;&#65039; Both functions see the same input</b>, so concatenating a function with
     * itself merely repeats its output: {@code concatenating(sha256(), sha256())} does produce 512
     * output bits, but they are {@code SHA256(x)} written twice - no extra independent bits and no
     * extra collision resistance. Concatenate <i>different</i> functions (or the same algorithm with
     * different seeds) if the added width is meant to carry added information.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // 768 bits from two different algorithms
     * HashFunction hash768 = Hashing.concatenating(
     *     Hashing.sha256(),
     *     Hashing.sha512()
     * );
     * }</pre>
     *
     * @param first the first hash function
     * @param second the second hash function
     * @return a hash function that concatenates the results of the two input functions
     * @throws IllegalArgumentException if either function is {@code null}, is not a {@code HashFunction} obtained
     *         from the factory methods of this class, or if the combined bit length exceeds {@link Integer#MAX_VALUE}.
     * @see #concatenating(Iterable)
     */
    public static HashFunction concatenating(final HashFunction first, final HashFunction second) throws IllegalArgumentException {
        return concatenating(N.asList(first, second));
    }

    /**
     * Returns a hash function that computes its hash code by concatenating the hash codes
     * of three underlying hash functions.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a 384-bit hash by combining three 128-bit functions
     * HashFunction hash384 = Hashing.concatenating(
     *     Hashing.murmur3_128(),
     *     Hashing.murmur3_128(42),
     *     Hashing.murmur3_128(123)
     * );
     * }</pre>
     *
     * @param first the first hash function
     * @param second the second hash function
     * @param third the third hash function
     * @return a hash function that concatenates the results of the three input functions
     * @throws IllegalArgumentException if any function is {@code null}, is not a {@code HashFunction} obtained
     *         from the factory methods of this class, or if the combined bit length exceeds {@link Integer#MAX_VALUE}.
     * @see #concatenating(Iterable)
     */
    public static HashFunction concatenating(final HashFunction first, final HashFunction second, final HashFunction third) throws IllegalArgumentException {
        return concatenating(N.asList(first, second, third));
    }

    /**
     * Returns a hash function that computes its hash code by concatenating the hash codes
     * of the underlying hash functions in the provided iterable. This can be useful for
     * generating hash codes of specific lengths or combining multiple hash algorithms.
     *
     * <p>The resulting hash function will have a bit length equal to the sum of the bit
     * lengths of all input functions. The hash codes are concatenated in the order the
     * functions appear in the iterable.
     *
     * <p><b>&#9888;&#65039;</b> Every function receives the same input, so listing one function twice
     * only repeats its output; see {@link #concatenating(HashFunction, HashFunction)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // 384 bits from three independently seeded Murmur3 functions
     * List<HashFunction> functions = Arrays.asList(
     *     Hashing.murmur3_128(),    // 128 bits
     *     Hashing.murmur3_128(42),  // 128 bits
     *     Hashing.murmur3_128(123)  // 128 bits
     * );
     * HashFunction hash384 = Hashing.concatenating(functions);
     * }</pre>
     *
     * @param hashFunctions an iterable of hash functions to concatenate (must not be empty)
     * @return a hash function that concatenates the results of all input functions
     * @throws NullPointerException if {@code hashFunctions} itself is {@code null} (a {@code null} element is an
     *         {@code IllegalArgumentException}, see below)
     * @throws IllegalArgumentException if {@code hashFunctions} is empty, if any element is {@code null} or is not
     *         a {@code HashFunction} obtained from the factory methods of this class, or if the sum of bit lengths
     *         exceeds {@link Integer#MAX_VALUE}.
     */
    public static HashFunction concatenating(final Iterable<HashFunction> hashFunctions) throws NullPointerException, IllegalArgumentException {
        final List<com.google.common.hash.HashFunction> guavaHashFunctions = new ArrayList<>();
        long totalBits = 0L;
        boolean hasByteHashFunction = false;
        boolean allPerChar = true;

        for (final HashFunction hashFunction : hashFunctions) {
            if (hashFunction instanceof GuavaHashFunction guavaHashFunction) {
                totalBits += guavaHashFunction.gHashFunction.bits();

                if (totalBits > Integer.MAX_VALUE) {
                    throw new IllegalArgumentException("Combined bit length exceeds Integer.MAX_VALUE: " + totalBits);
                }

                hasByteHashFunction |= guavaHashFunction.bulkUnencodedChars;
                allPerChar &= guavaHashFunction.perCharArrays;
                guavaHashFunctions.add(guavaHashFunction.gHashFunction);
            } else {
                throw new IllegalArgumentException("Unsupported HashFunction implementation: "
                        + (hashFunction == null ? "null" : hashFunction.getClass().getName()) + ". Use factory methods from Hashing.");
            }
        }

        final com.google.common.hash.HashFunction concatenated = com.google.common.hash.Hashing.concatenating(guavaHashFunctions);

        if (hasByteHashFunction) {
            return GuavaHashFunction.wrapByteHashFunction(concatenated);
        } else if (allPerChar) {
            return GuavaHashFunction.wrapPerCharHashFunction(concatenated);
        }

        return GuavaHashFunction.wrap(concatenated);
    }

    /**
     * Combines two hash codes in an ordered fashion to produce a new hash code with the
     * same bit length as the input hash codes. The combination is order-dependent, meaning
     * that changing the order can change the result. Equal inputs or hash collisions can still
     * produce the same result after reordering.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HashCode hash1 = Hashing.sha256().hash("first".getBytes(StandardCharsets.UTF_8));
     * HashCode hash2 = Hashing.sha256().hash("second".getBytes(StandardCharsets.UTF_8));
     * HashCode combined = Hashing.combineOrdered(hash1, hash2);
     * }</pre>
     *
     * @param first the first hash code to combine
     * @param second the second hash code to combine
     * @return a hash code combining the input hash codes in order
     * @throws NullPointerException if either hash code is {@code null}
     * @throws IllegalArgumentException if the hash codes have different bit lengths.
     * @see #combineOrdered(Iterable)
     */
    public static HashCode combineOrdered(final HashCode first, final HashCode second) throws NullPointerException, IllegalArgumentException {
        return combineOrdered(List.of(first, second));
    }

    /**
     * Combines three hash codes in an ordered fashion to produce a new hash code with the
     * same bit length as the input hash codes.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HashCode hash1 = Hashing.md5().hash("part1".getBytes(StandardCharsets.UTF_8));
     * HashCode hash2 = Hashing.md5().hash("part2".getBytes(StandardCharsets.UTF_8));
     * HashCode hash3 = Hashing.md5().hash("part3".getBytes(StandardCharsets.UTF_8));
     * HashCode combined = Hashing.combineOrdered(hash1, hash2, hash3);
     * }</pre>
     *
     * @param first the first hash code to combine
     * @param second the second hash code to combine
     * @param third the third hash code to combine
     * @return a hash code combining the input hash codes in order
     * @throws NullPointerException if any hash code is {@code null}
     * @throws IllegalArgumentException if the hash codes have different bit lengths.
     * @see #combineOrdered(Iterable)
     */
    public static HashCode combineOrdered(final HashCode first, final HashCode second, final HashCode third)
            throws NullPointerException, IllegalArgumentException {
        return combineOrdered(List.of(first, second, third));
    }

    /**
     * Returns a hash code that combines the information from multiple hash codes in an
     * ordered fashion. The resulting hash code has the same bit length as each of the
     * input hash codes.
     *
     * <p>This method is designed such that if two equal hash codes are produced by two
     * calls to this method, it is as likely as possible that each was computed from the
     * same input hash codes in the same order. This makes it suitable for scenarios where
     * the order of inputs matters.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<HashCode> hashes = new ArrayList<>();
     * for (String part : dataParts) {
     *     hashes.add(Hashing.sha256().hash(part.getBytes(StandardCharsets.UTF_8)));
     * }
     * HashCode combined = Hashing.combineOrdered(hashes);
     * }</pre>
     *
     * @param hashCodes an iterable of hash codes to combine, traversed once
     * @return a hash code combining all input hash codes in order
     * @throws NullPointerException if {@code hashCodes} or any of its elements is {@code null}
     * @throws IllegalArgumentException if {@code hashCodes} is empty or if the hash codes do not all have the same
     *         bit length.
     */
    public static HashCode combineOrdered(final Iterable<HashCode> hashCodes) throws NullPointerException, IllegalArgumentException {
        return combine(hashCodes, true);
    }

    /**
     * Combines two hash codes in an unordered fashion to produce a new hash code with the
     * same bit length as the input hash codes. The combination is order-independent, meaning
     * that {@code combineUnordered(a, b)} equals {@code combineUnordered(b, a)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HashCode hash1 = Hashing.sha256().hash("item1".getBytes(StandardCharsets.UTF_8));
     * HashCode hash2 = Hashing.sha256().hash("item2".getBytes(StandardCharsets.UTF_8));
     * HashCode combined = Hashing.combineUnordered(hash1, hash2);
     * }</pre>
     *
     * @param first the first hash code to combine
     * @param second the second hash code to combine
     * @return a hash code combining the input hash codes without regard to order
     * @throws NullPointerException if either hash code is {@code null}
     * @throws IllegalArgumentException if the hash codes have different bit lengths.
     * @see #combineUnordered(Iterable)
     */
    public static HashCode combineUnordered(final HashCode first, final HashCode second) throws NullPointerException, IllegalArgumentException {
        return combineUnordered(List.of(first, second));
    }

    /**
     * Combines three hash codes in an unordered fashion to produce a new hash code with the
     * same bit length as the input hash codes.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HashCode hash1 = Hashing.murmur3_128().hash("a".getBytes(StandardCharsets.UTF_8));
     * HashCode hash2 = Hashing.murmur3_128().hash("b".getBytes(StandardCharsets.UTF_8));
     * HashCode hash3 = Hashing.murmur3_128().hash("c".getBytes(StandardCharsets.UTF_8));
     * HashCode combined = Hashing.combineUnordered(hash1, hash2, hash3);
     * }</pre>
     *
     * @param first the first hash code to combine
     * @param second the second hash code to combine
     * @param third the third hash code to combine
     * @return a hash code combining the input hash codes without regard to order
     * @throws NullPointerException if any hash code is {@code null}
     * @throws IllegalArgumentException if the hash codes have different bit lengths.
     * @see #combineUnordered(Iterable)
     */
    public static HashCode combineUnordered(final HashCode first, final HashCode second, final HashCode third)
            throws NullPointerException, IllegalArgumentException {
        return combineUnordered(List.of(first, second, third));
    }

    /**
     * Returns a hash code that combines the information from multiple hash codes in an
     * unordered fashion. The resulting hash code has the same bit length as each of the
     * input hash codes.
     *
     * <p>This method is designed such that if two equal hash codes are produced by two
     * calls to this method, it is as likely as possible that each was computed from the
     * same set of input hash codes, regardless of order. This makes it suitable for
     * combining hash codes of set elements or other unordered collections.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Set<String> items = new HashSet<>(Arrays.asList("x", "y", "z"));
     * List<HashCode> hashes = new ArrayList<>();
     * for (String item : items) {
     *     hashes.add(Hashing.sha256().hash(item.getBytes(StandardCharsets.UTF_8)));
     * }
     * HashCode setHash = Hashing.combineUnordered(hashes);
     * }</pre>
     *
     * @param hashCodes an iterable of hash codes to combine, traversed once
     * @return a hash code combining all input hash codes without regard to order
     * @throws NullPointerException if {@code hashCodes} or any of its elements is {@code null}
     * @throws IllegalArgumentException if {@code hashCodes} is empty or if the hash codes do not all have the same
     *         bit length.
     */
    public static HashCode combineUnordered(final Iterable<HashCode> hashCodes) throws NullPointerException, IllegalArgumentException {
        return combine(hashCodes, false);
    }

    private static HashCode combine(final Iterable<HashCode> hashCodes, final boolean ordered) {
        final Iterator<HashCode> iter = hashCodes.iterator();
        N.checkArgument(iter.hasNext(), "Must be at least 1 hash code to combine.");

        // The first hash contributes its bytes unchanged to both Guava combinations. Seed the result
        // directly so even an iterable backed by a single cursor includes its first element.
        final HashCode first = Objects.requireNonNull(iter.next());
        if (!iter.hasNext()) {
            return first;
        }

        final int bits = first.bits();
        if (bits == Integer.SIZE || bits == Long.SIZE) {
            // Keep alternating bytes apart so a carry or the high bits of a product never reach
            // the next byte. Guava packs both fixed-width representations in little-endian order.
            final long mask = 0x00FF00FF00FF00FFL;
            long result = first.padToLong();
            do {
                final HashCode next = iter.next();
                N.checkArgument(next.bits() == bits, "All hashcodes must have the same bit length.");
                final long value = next.padToLong();
                final long even;
                final long odd;
                if (ordered) {
                    even = ((result & mask) * 37) ^ value;
                    odd = ((result & ~mask) * 37) ^ value;
                } else {
                    even = (result & mask) + (value & mask);
                    odd = (result & ~mask) + (value & ~mask);
                }
                result = (even & mask) | (odd & ~mask);
            } while (iter.hasNext());

            // Keep Guava's byte-backed result, including its serialized form and width diagnostics.
            final byte[] bytes = new byte[bits / Byte.SIZE];
            for (int i = 0; i < bytes.length; i++) {
                bytes[i] = (byte) result;
                result >>>= Byte.SIZE;
            }

            return HashCode.fromBytes(bytes);
        }

        final byte[] result = first.asBytes();
        final byte[] nextBytes = new byte[result.length];
        do {
            final HashCode next = iter.next();
            N.checkArgument(next.bits() == bits, "All hashcodes must have the same bit length.");
            next.writeBytesTo(nextBytes, 0, nextBytes.length);
            if (ordered) {
                for (int i = 0; i < result.length; i++) {
                    result[i] = (byte) ((result[i] * 37) ^ nextBytes[i]);
                }
            } else {
                for (int i = 0; i < result.length; i++) {
                    result[i] += nextBytes[i];
                }
            }
        } while (iter.hasNext());

        return HashCode.fromBytes(result);
    }

    /**
     * Assigns a "bucket" index in the range {@code [0, buckets)} to the given hash code
     * using consistent hashing. This method minimizes the need for remapping as the number
     * of buckets grows.
     *
     * <p>Specifically, {@code consistentHash(h, n)} equals:
     * <ul>
     *   <li>{@code n - 1}, with approximate probability {@code 1/n}</li>
     *   <li>{@code consistentHash(h, n - 1)}, otherwise (probability {@code 1 - 1/n})</li>
     * </ul>
     *
     * <p>This property makes consistent hashing ideal for distributed systems where you want
     * to minimize redistribution when adding or removing nodes. When the number of buckets
     * increases from n-1 to n, only approximately 1/n of the items need to be remapped.
     *
     * <p><b>Important limitation:</b> This algorithm assumes that buckets are added/removed
     * from the end. It's not suitable for scenarios where arbitrary buckets might be removed
     * (e.g., specific servers going offline in a cluster).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HashCode itemHash = Hashing.sha256().hash("user123".getBytes(StandardCharsets.UTF_8));
     * int serverCount = 10;
     * int assignedServer = Hashing.consistentHash(itemHash, serverCount);
     * // assignedServer will be in range [0, 10)
     * }</pre>
     *
     * @param hashCode the hash code to assign to a bucket
     * @param buckets the number of buckets available (must be positive)
     * @return a bucket index in the range {@code [0, buckets)}
     * @throws NullPointerException if {@code hashCode} is {@code null}
     * @throws IllegalArgumentException if {@code buckets} is not positive.
     * @see <a href="http://en.wikipedia.org/wiki/Consistent_hashing">Consistent hashing on Wikipedia</a>
     */
    public static int consistentHash(final HashCode hashCode, final int buckets) throws NullPointerException, IllegalArgumentException {
        return com.google.common.hash.Hashing.consistentHash(hashCode, buckets);
    }

    /**
     * Assigns a "bucket" index in the range {@code [0, buckets)} to the given long value
     * using consistent hashing. This is a convenience method equivalent to
     * {@code consistentHash(HashCode.fromLong(input), buckets)}.
     *
     * <p>This method provides the same consistent hashing properties as
     * {@link #consistentHash(HashCode, int)}, minimizing redistribution when the number
     * of buckets changes.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long userId = 12345L;
     * int shardCount = 100;
     * int assignedShard = Hashing.consistentHash(userId, shardCount);
     * // assignedShard will consistently map userId to a shard in [0, 100)
     * }</pre>
     *
     * @param input the input value to assign to a bucket
     * @param buckets the number of buckets available (must be positive)
     * @return a bucket index in the range {@code [0, buckets)}
     * @throws IllegalArgumentException if {@code buckets} is not positive.
     * @see #consistentHash(HashCode, int)
     */
    public static int consistentHash(final long input, final int buckets) throws IllegalArgumentException {
        return com.google.common.hash.Hashing.consistentHash(input, buckets);
    }

    // Separate lazy holders mirror Guava's isolation so an unavailable deprecated MessageDigest
    // (e.g. MD5/SHA-1 under FIPS) never breaks unrelated hash functions or triggers eager JCA init.
    private static final class GoodFastHashHolder {
        static final HashFunction HASH_32 = GuavaHashFunction.wrapPerCharHashFunction(com.google.common.hash.Hashing.goodFastHash(32));
        static final HashFunction HASH_128 = GuavaHashFunction.wrap(com.google.common.hash.Hashing.goodFastHash(128));
    }

    private static final class Murmur3_32_Fixed_Holder { //NOSONAR
        static final HashFunction INSTANCE = GuavaHashFunction.wrapPerCharHashFunction(com.google.common.hash.Hashing.murmur3_32_fixed());
    }

    private static final class Murmur3_128_Holder { //NOSONAR
        static final HashFunction INSTANCE = GuavaHashFunction.wrap(com.google.common.hash.Hashing.murmur3_128());
    }

    private static final class SipHash24_Holder { //NOSONAR
        static final HashFunction INSTANCE = GuavaHashFunction.wrap(com.google.common.hash.Hashing.sipHash24());
    }

    private static final class Md5Holder {
        @SuppressWarnings("deprecation")
        static final HashFunction INSTANCE = GuavaHashFunction.wrapByteHashFunction(com.google.common.hash.Hashing.md5());
    }

    private static final class Sha1Holder {
        @SuppressWarnings("deprecation")
        static final HashFunction INSTANCE = GuavaHashFunction.wrapByteHashFunction(com.google.common.hash.Hashing.sha1());
    }

    private static final class Sha256Holder {
        static final HashFunction INSTANCE = GuavaHashFunction.wrapByteHashFunction(com.google.common.hash.Hashing.sha256());
    }

    private static final class Sha384Holder {
        static final HashFunction INSTANCE = GuavaHashFunction.wrapByteHashFunction(com.google.common.hash.Hashing.sha384());
    }

    private static final class Sha512Holder {
        static final HashFunction INSTANCE = GuavaHashFunction.wrapByteHashFunction(com.google.common.hash.Hashing.sha512());
    }

    private static final class Crc32cHolder {
        static final HashFunction INSTANCE = GuavaHashFunction.wrapByteHashFunction(com.google.common.hash.Hashing.crc32c());
    }

    private static final class Crc32Holder {
        static final HashFunction INSTANCE = GuavaHashFunction.wrapByteHashFunction(com.google.common.hash.Hashing.crc32());
    }

    private static final class Adler32Holder {
        static final HashFunction INSTANCE = GuavaHashFunction.wrapByteHashFunction(com.google.common.hash.Hashing.adler32());
    }

    private static final class FarmHashFingerprint64Holder {
        static final HashFunction INSTANCE = GuavaHashFunction.wrap(com.google.common.hash.Hashing.farmHashFingerprint64());
    }
}
