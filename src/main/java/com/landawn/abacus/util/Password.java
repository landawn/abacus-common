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

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.Provider;
import java.util.Base64;
import java.util.Objects;

import com.landawn.abacus.annotation.MayReturnNull;

/**
 * A utility class for digesting and comparing password strings using {@link MessageDigest}.
 * This class digests input with the configured algorithm and returns the
 * digest encoded as Base64 text. It supports any algorithm available through the
 * active Java security providers.
 *
 * <p><b>&#9888;&#65039; Password storage:</b> This class performs a single deterministic, unsalted,
 * fast digest. It is not a password-storage key derivation function. Use a dedicated
 * password hashing algorithm with salt and work factor outside this helper for stored
 * credentials.</p>
 *
 * <p>The configured algorithm is fixed for the lifetime of an instance. Hashing is
 * synchronized on the instance because the shared {@link MessageDigest} is reused and is
 * not thread-safe; a single {@code Password} instance may therefore be shared across
 * threads.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * Password password = new Password("SHA-256");
 * String digest = password.digest("myPassword123");
 * boolean matches = password.isEqual("myPassword123", digest);
 * }</pre>
 *
 * @see MessageDigest
 * @see java.security.Security
 */
public final class Password {

    private final String algorithm;

    private final MessageDigest msgDigest;

    /**
     * Creates a new {@code Password} instance with the specified digest algorithm.
     * The algorithm must be one supported by the Java security provider
     * (for example, "SHA-256" or "SHA-512"). Legacy algorithms such as "MD5" or
     * "SHA-1" may be available from a provider, but are not appropriate for stored
     * credentials.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Password sha256Password = new Password("SHA-256");
     * Password sha512Password = new Password("SHA-512");
     * }</pre>
     *
     * @param algorithm the non-null name of the digest algorithm to use (for example, {@code "SHA-256"} or {@code "SHA-512"})
     * @throws IllegalArgumentException if {@code algorithm} is {@code null}
     * @throws RuntimeException wrapping {@link java.security.NoSuchAlgorithmException} if the specified algorithm
     *         is not available from any registered security provider
     * @see MessageDigest#getInstance(String)
     */
    public Password(final String algorithm) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(algorithm, cs.algorithm);

        try {
            msgDigest = MessageDigest.getInstance(algorithm);

            // Resolve the canonical algorithm name. msgDigest.getAlgorithm() may return the name
            // exactly as requested (e.g. "sha-256" or an alias like "SHA256"), while
            // Provider.getService("MessageDigest", ...) accepts aliases/case variants and yields
            // the provider's own spelling. Ask the provider that actually supplied this digest:
            // getInstance may have skipped earlier providers whose SPI failed to instantiate, so
            // scanning Security.getProviders() can name an implementation that is not in use (and
            // forces lazy service parsing in every provider ahead of the match).
            // Fall back to getAlgorithm() if no service is found.
            final Provider.Service service = msgDigest.getProvider().getService("MessageDigest", algorithm);

            this.algorithm = service == null ? msgDigest.getAlgorithm() : service.getAlgorithm();
        } catch (final NoSuchAlgorithmException e) {
            throw ExceptionUtil.toRuntimeException(e, true);
        }
    }

    /**
     * Returns the name of the hashing algorithm used by this Password instance.
     *
     * <p>This is not necessarily the string passed to the constructor: the name is resolved through
     * the {@code MessageDigest} service of the provider that supplied the implementation, so an
     * alias or a differently-cased request is reported using that provider's own spelling. Two
     * {@code Password} instances created from different spellings of the same algorithm therefore
     * report the same name and compare {@linkplain #equals(Object) equal}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Password password = new Password("SHA-256");
     * String algo = password.getAlgorithm();   // returns "SHA-256"
     *
     * Password lowerCase = new Password("sha-256");
     * String same = lowerCase.getAlgorithm();   // returns the provider's spelling, e.g. "SHA-256"
     * }</pre>
     *
     * @return the algorithm name as spelled by the provider that supplied the implementation
     *         (e.g., "SHA-256", "MD5")
     */
    public String getAlgorithm() {
        return algorithm;
    }

    /**
     * Digests the given password string with the configured algorithm and returns
     * the resulting digest encoded in Base64 format. The input is encoded as UTF-8 without
     * Unicode normalization, so canonically equivalent strings may have different digests.
     * Access to the underlying {@link MessageDigest} instance is synchronized on this
     * {@code Password} instance so that it may be safely shared across threads.
     *
     * <p><b>&#9888;&#65039; Password storage:</b> The returned value is a fast unsalted digest,
     * not a password-storage hash.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Password password = new Password("SHA-256");
     * String digest = password.digest("mySecretPassword");
     * // digest contains the Base64-encoded hash
     * }</pre>
     *
     * @param x the plain-text password to hash; may be {@code null}
     * @return the Base64-encoded digest of {@code x}, or {@code null} if {@code x} is {@code null}
     * @throws IllegalArgumentException if {@code x} contains an unpaired UTF-16 surrogate
     */
    @MayReturnNull
    public String digest(final String x) throws IllegalArgumentException {
        if (x == null) {
            return null;
        }

        return Strings.base64Encode(digestBytes(x));
    }

    private byte[] digestBytes(final String x) {
        // Replacing malformed UTF-16 with '?' would make distinct passwords share a digest.
        Utf8.encodedLength(x);
        final byte[] inputBytes = x.getBytes(Charsets.UTF_8);

        synchronized (this) {
            try {
                return msgDigest.digest(inputBytes);
            } finally {
                msgDigest.reset();
            }
        }
    }

    /**
     * Verifies whether a plain-text password matches a previously hashed password.
     * This method hashes {@code plainPassword} with the configured algorithm and compares
     * the resulting Base64 text against {@code encodedDigest}. When both arguments are
     * non-{@code null}, the comparison is performed with
     * {@link MessageDigest#isEqual(byte[], byte[])}, which runs in constant time with respect
     * to the number of matching bytes.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Password password = new Password("SHA-256");
     * String digest = password.digest("myPassword");
     *
     * boolean matches = password.isEqual("myPassword", digest);        // returns true
     * boolean notMatches = password.isEqual("wrongPassword", digest);  // returns false
     * }</pre>
     *
     * @param plainPassword the plain-text password to verify; may be {@code null}
     * @param encodedDigest the Base64-encoded hashed password to compare against; may be {@code null}
     * @return {@code true} if {@code digest(plainPassword)} equals {@code encodedDigest},
     *         or if both arguments are {@code null}; {@code false} if only one is {@code null}
     *         or if the hashes do not match
     * @throws IllegalArgumentException if both arguments are non-null and {@code plainPassword}
     *         contains an unpaired UTF-16 surrogate
     */
    public boolean isEqual(final String plainPassword, final String encodedDigest) throws IllegalArgumentException {
        if (plainPassword == null) {
            return encodedDigest == null;
        }

        if (encodedDigest == null) {
            return false;
        }

        final byte[] rawDigest = digestBytes(plainPassword);

        return MessageDigest.isEqual(Base64.getEncoder().encode(rawDigest), encodedDigest.getBytes(Charsets.UTF_8));
    }

    /**
     * Returns a hash code value for this Password instance based on the algorithm name.
     * Two Password instances with the same algorithm will have the same hash code.
     *
     * @return a hash code value for this object
     */
    @Override
    public int hashCode() {
        return 31 + Objects.hashCode(algorithm);
    }

    /**
     * Compares this Password instance with the specified object for equality.
     * Two Password instances are considered equal if their security providers resolve the
     * requested names or aliases to the same canonical algorithm name.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Password p1 = new Password("SHA-256");
     * Password p2 = new Password("SHA-256");
     * Password p3 = new Password("MD5");
     *
     * p1.equals(p2);  // returns true
     * p1.equals(p3);  // returns false
     * }</pre>
     *
     * @param obj the object to compare with
     * @return {@code true} if the objects are equal, {@code false} otherwise
     */
    @Override
    public boolean equals(final Object obj) {
        return obj == this || (obj instanceof Password && ((Password) obj).algorithm.equals(algorithm));
    }

    /**
     * Returns a string representation of this Password instance.
     * The string contains the algorithm name in the format: {@code {algorithm=SHA-256}}
     *
     * @return a string representation of this object
     */
    @Override
    public String toString() {
        return "{algorithm=" + algorithm + "}";
    }
}
