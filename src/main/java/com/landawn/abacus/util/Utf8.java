/*
 * Copyright (C) 2013 The Guava Authors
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

import static java.lang.Character.MAX_HIGH_SURROGATE;
import static java.lang.Character.MAX_SURROGATE;
import static java.lang.Character.MIN_SURROGATE;

/**
 * Low-level, high-performance utility methods for working with UTF-8 character encoding.
 * This class provides UTF-8 validation and length calculation without allocating an encoded
 * byte array.
 *
 * <p>The implementation follows the restricted definition of UTF-8 introduced in Unicode 3.1,
 * which means it rejects "non-shortest form" byte sequences. In contrast, convenience
 * decoding APIs such as {@code new String(bytes, UTF_8)} replace malformed input by default
 * instead of reporting whether the original bytes were valid.</p>
 *
 * <p>Key features:</p>
 * <ul>
 *   <li>Highly optimized for performance with special handling for ASCII characters</li>
 *   <li>Validates proper UTF-8 encoding including surrogate pair validation</li>
 *   <li>Rejects overlong encodings and invalid byte sequences</li>
 *   <li>Validation and length calculation without creating an intermediate encoded byte array</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * String text = "Hello 世界";
 * int utf8Length = Utf8.encodedLength(text);   // does not allocate an encoded byte array
 *
 * byte[] bytes = getDataFromNetwork();
 * if (Utf8.isWellFormed(bytes)) {
 *     String decoded = new String(bytes, StandardCharsets.UTF_8);
 * }
 * }</pre>
 *
 * <p>Note: This class is adapted from Google Guava under Apache License 2.0.</p>
 *
 * @author Martin Buchholz
 * @author Clément Roux
 */
public final class Utf8 {

    /**
     * Returns the number of bytes in the UTF-8-encoded form of the given character sequence.
     * For well-formed UTF-16 whose encoded length fits in an {@code int}, this returns the same
     * length as UTF-8 encoding without allocating the encoded byte array. Unlike
     * {@code String.getBytes(UTF_8)}, it rejects unpaired surrogates instead of replacing them.
     *
     * <p>The implementation is optimized with fast paths for:</p>
     * <ul>
     *   <li>Pure ASCII strings (single pass, no expansion)</li>
     *   <li>Characters less than 0x800 (2-byte UTF-8)</li>
     *   <li>General Unicode including surrogate pairs</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String ascii = "Hello World";
     * int length1 = Utf8.encodedLength(ascii);   // returns 11 (1 byte per char)
     *
     * String unicode = "Hello 世界";
     * int length2 = Utf8.encodedLength(unicode);   // returns 12 (6 + 3 + 3)
     *
     * String emoji = "Hello 👋";
     * int length3 = Utf8.encodedLength(emoji);   // accounts for surrogate pairs
     * }</pre>
     *
     * <p><b>Implementation note:</b> Unlike the lone-surrogate-tolerant {@code char}-search methods in {@link Strings}, this method
     *           must reject unpaired surrogates because a lone surrogate has no valid UTF-8 encoding (it is not a
     *           Unicode scalar value); do not "relax" this to match {@code Strings} — there is no byte length to return.</p>
     *
     * @param sequence the character sequence to measure
     * @return the number of bytes needed to encode the sequence in UTF-8
     * @throws IllegalArgumentException if {@code sequence} is {@code null}, or if the sequence contains ill-formed UTF-16 (unpaired surrogates), or if the
     *         UTF-8 encoded length overflows {@code int}.
     */
    public static int encodedLength(final CharSequence sequence) throws IllegalArgumentException {
        N.checkArgNotNull(sequence, cs.sequence);

        // Warning to maintainers: this implementation is highly optimized.
        final int utf16Length = sequence.length();
        int utf8Length = utf16Length;
        int i = 0;

        // This loop optimizes for pure ASCII.
        while (i < utf16Length && sequence.charAt(i) < 0x80) {
            i++;
        }

        // This loop optimizes for chars less than 0x800.
        for (; i < utf16Length; i++) {
            final char c = sequence.charAt(i);
            if (c < 0x800) {
                utf8Length += ((0x7f - c) >>> 31); // branch free!
            } else {
                utf8Length += encodedLengthGeneral(sequence, i);
                break;
            }
        }

        if (utf8Length < utf16Length) {
            // Necessary and sufficient condition for overflow because of maximum 3x expansion
            throw new IllegalArgumentException("UTF-8 length does not fit in int: " + (utf8Length + (1L << 32)));
        }
        return utf8Length;
    }

    /**
     * Computes the additional UTF-8 encoded bytes required for the portion of {@code sequence}
     * starting at {@code start}, beyond the one byte per UTF-16 code unit counted by the caller.
     * The caller has already accounted for all extra bytes before {@code start}; this method
     * handles all remaining characters, including two-byte characters and surrogate pairs.
     *
     * @param sequence the character sequence being measured
     * @param start the index in {@code sequence} from which to begin counting
     * @return the extra byte count (on top of the char count) needed for the characters
     *         from {@code start} onwards
     * @throws IllegalArgumentException if an unpaired surrogate is encountered.
     */
    private static int encodedLengthGeneral(final CharSequence sequence, final int start) throws IllegalArgumentException {
        final int utf16Length = sequence.length();
        int utf8Length = 0;
        for (int i = start; i < utf16Length; i++) {
            final char c = sequence.charAt(i);
            if (c < 0x800) {
                utf8Length += (0x7f - c) >>> 31; // branch free!
            } else {
                utf8Length += 2;
                if (MIN_SURROGATE <= c && c <= MAX_SURROGATE) {
                    // Check that we have a well-formed surrogate pair without re-reading charAt(i) or length().
                    if (c > MAX_HIGH_SURROGATE || i + 1 == utf16Length || !Character.isLowSurrogate(sequence.charAt(i + 1))) {
                        throw new IllegalArgumentException(unpairedSurrogateMsg(i));
                    }
                    i++;
                }
            }
        }
        return utf8Length;
    }

    /**
     * Returns {@code true} if the given byte array is a well-formed UTF-8 byte sequence.
     * This method performs stricter validation than simple decoding — it rejects
     * "non-shortest form" byte sequences as defined by Unicode 3.1 and later standards.
     *
     * <p>The validation checks for:</p>
     * <ul>
     *   <li>Proper continuation byte sequences</li>
     *   <li>No overlong encodings (non-shortest form)</li>
     *   <li>No invalid surrogate code points</li>
     *   <li>Valid Unicode code point ranges</li>
     * </ul>
     *
     * <p>This method returns {@code true} if and only if
     * {@code Arrays.equals(bytes, new String(bytes, UTF_8).getBytes(UTF_8))} would return {@code true},
     * without allocating the intermediate decoded string and re-encoded byte array.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] validUtf8 = "Hello 世界".getBytes(StandardCharsets.UTF_8);
     * boolean valid1 = Utf8.isWellFormed(validUtf8);   // returns true
     *
     * byte[] invalid = {(byte)0xC0, (byte)0x80};
     * boolean valid2 = Utf8.isWellFormed(invalid);  // returns false
     * }</pre>
     *
     * @param bytes the byte array to validate
     * @return {@code true} if the bytes form a valid UTF-8 sequence, {@code false} otherwise
     * @throws IllegalArgumentException if {@code bytes} is {@code null}
     * @see #isWellFormed(byte[], int, int)
     */
    public static boolean isWellFormed(final byte[] bytes) throws IllegalArgumentException {
        N.checkArgNotNull(bytes, cs.bytes);

        return isWellFormed(bytes, 0, bytes.length);
    }

    /**
     * Returns whether the given byte array slice is a well-formed UTF-8 byte sequence,
     * as defined by {@link #isWellFormed(byte[])}.
     *
     * <p>This method allows validation of a portion of a byte array without copying.
     * Note that this can return {@code false} even when {@code isWellFormed(bytes)}
     * would return {@code true} if the slice boundaries split a multi-byte character.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] buffer = new byte[1024];
     * int bytesRead = inputStream.read(buffer);
     * if (bytesRead >= 0 && Utf8.isWellFormed(buffer, 0, bytesRead)) {
     *     String text = new String(buffer, 0, bytesRead, StandardCharsets.UTF_8);
     * }
     * }</pre>
     *
     * @param bytes the input buffer containing the bytes to validate
     * @param off the offset in the buffer of the first byte to validate
     * @param length the number of bytes to validate from the buffer
     * @return {@code true} if the specified byte range forms a valid UTF-8 sequence
     * @throws IllegalArgumentException if {@code bytes} is {@code null} or {@code length} is negative
     * @throws IndexOutOfBoundsException if {@code off} is negative, or
     *         {@code off + length} is greater than {@code bytes.length}
     */
    public static boolean isWellFormed(final byte[] bytes, final int off, final int length) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(bytes, cs.bytes);

        N.checkFromIndexSize(off, length, bytes.length);

        final int end = off + length;
        // Look for the first non-ASCII character.
        for (int i = off; i < end; i++) {
            if (bytes[i] < 0) {
                return isWellFormedSlowPath(bytes, i, end);
            }
        }
        return true;
    }

    /**
     * Validates the UTF-8 byte sequence in {@code bytes} starting at {@code off} (inclusive)
     * and ending at {@code end} (exclusive), beginning at the first non-ASCII byte already
     * identified by the caller. Iterates through multi-byte sequences and validates each
     * leading byte and its required continuation bytes according to the UTF-8 specification.
     *
     * @param bytes the byte array containing the data to validate
     * @param off   the index of the first non-ASCII byte (i.e., the first byte with the high bit set)
     * @param end   the exclusive upper bound of the range to validate ({@code off + len})
     * @return {@code true} if all multi-byte sequences in the range are well-formed UTF-8,
     *         {@code false} if any invalid byte sequence is found
     */
    private static boolean isWellFormedSlowPath(final byte[] bytes, final int off, final int end) {
        int index = off;
        while (true) {
            int byte1;

            // Optimize for interior runs of ASCII bytes.
            do {
                if (index >= end) {
                    return true;
                }
            } while ((byte1 = bytes[index++]) >= 0);

            if (byte1 < (byte) 0xE0) {
                // Two-byte form.
                // Simultaneously check for illegal trailing-byte in leading position
                // and overlong 2-byte form.
                if ((index == end) || byte1 < (byte) 0xC2 || bytes[index++] > (byte) 0xBF) {
                    return false;
                }
            } else if (byte1 < (byte) 0xF0) {
                // Three-byte form. Subtract from end to avoid signed overflow when end is near Integer.MAX_VALUE.
                if (end - index < 2) {
                    return false;
                }
                final int byte2 = bytes[index++];
                if (byte2 > (byte) 0xBF
                        // Overlong? 5 most significant bits must not all be zero.
                        || (byte1 == (byte) 0xE0 && byte2 < (byte) 0xA0)
                        // Check for illegal surrogate codepoints.
                        || (byte1 == (byte) 0xED && (byte) 0xA0 <= byte2)
                        // Third byte trailing-byte test.
                        || bytes[index++] > (byte) 0xBF) {
                    return false;
                }
            } else {
                // Four-byte form. Subtract from end to avoid signed overflow when end is near Integer.MAX_VALUE.
                if (end - index < 3) {
                    return false;
                }
                final int byte2 = bytes[index++];
                if (byte2 > (byte) 0xBF
                        // Check that 1 <= plane <= 16. Tricky optimized form of:
                        // if (byte1 > (byte) 0xF4
                        //     || byte1 == (byte) 0xF0 && byte2 < (byte) 0x90
                        //     || byte1 == (byte) 0xF4 && byte2 > (byte) 0x8F)
                        || (((byte1 << 28) + (byte2 - (byte) 0x90)) >> 30) != 0
                        // Third byte trailing-byte test
                        || bytes[index++] > (byte) 0xBF
                        // Fourth byte trailing-byte test
                        || bytes[index++] > (byte) 0xBF) { //NOSONAR
                    return false;
                }
            }
        }
    }

    /**
     * Constructs the error message used when an unpaired surrogate character is detected
     * at the given index in the character sequence.
     *
     * @param i the index in the character sequence where the unpaired surrogate was found
     * @return a human-readable error message identifying the location of the unpaired surrogate
     */
    private static String unpairedSurrogateMsg(final int i) {
        return "Unpaired surrogate at index " + i;
    }

    private Utf8() {
    }
}
