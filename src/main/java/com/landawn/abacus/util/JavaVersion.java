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

/**
 * An enumeration representing all versions of the Java specification.
 * <p>
 * This enum recognizes specification-version identifiers from Java 0.9 (Android) through Java 39,
 * including placeholders for versions that may not yet have been released, plus a special JAVA_RECENT
 * constant that represents a newer version detected at runtime.
 * The enum mirrors values available from the {@code java.specification.version} system property.
 * </p>
 *
 * <p>
 * Each enum constant contains both a float value for numerical comparisons and a string name
 * that matches the official version designation. The class provides utility methods for version
 * comparison and parsing version strings.
 * </p>
 *
 * <p>
 * <b>Note:</b> {@link #JAVA_ANDROID_0_9} compares as {@code 1.5} - the same value as {@link #JAVA_1_5} - although
 * it is declared first, so the natural enum order ({@code compareTo}, {@code EnumSet}, {@code EnumMap},
 * {@code values()}) is <em>not</em> the order implied by {@link #atLeast(JavaVersion)} /
 * {@link #atMost(JavaVersion)}: {@code JAVA_ANDROID_0_9.compareTo(JAVA_1_1)} is negative while
 * {@code JAVA_ANDROID_0_9.atLeast(JAVA_1_1)} is {@code true}, and {@code atLeast} and {@code atMost} are both
 * {@code true} in both directions between {@code JAVA_ANDROID_0_9} and {@code JAVA_1_5}. Always compare versions
 * with those two methods rather than with the enum's own ordering.
 * </p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Check if current Java version is at least Java 8
 * JavaVersion current = JavaVersion.of(System.getProperty("java.specification.version"));
 * if (current.atLeast(JavaVersion.JAVA_1_8)) {
 *     // Use Java 8 features
 * }
 *
 * // Parse a version string
 * JavaVersion version = JavaVersion.of("11");
 * System.out.println(version);   // prints 11
 * }</pre>
 *
 * <p>
 * Note: This class includes codes copied from Apache Commons Lang, under the Apache License 2.0.
 * </p>
 */
public enum JavaVersion {

    /**
     * The Java version reported by Android (0.9).
     * <p>
     * This is not an official Java version number but is included for Android compatibility.
     * Maps to float value 1.5 for comparison purposes.
     * </p>
     */
    JAVA_ANDROID_0_9(1.5f, "0.9"),

    /**
     * Java 1.1.
     * <p>
     * Released in February 1997, introduced inner classes, JavaBeans, JDBC, and RMI.
     * </p>
     */
    JAVA_1_1(1.1f, "1.1"),

    /**
     * Java 1.2.
     * <p>
     * Released in December 1998, introduced the Collections framework, Swing GUI, and strictfp.
     * </p>
     */
    JAVA_1_2(1.2f, "1.2"),

    /**
     * Java 1.3.
     * <p>
     * Released in May 2000, introduced HotSpot JVM, JNDI, and Java Sound.
     * </p>
     */
    JAVA_1_3(1.3f, "1.3"),

    /**
     * Java 1.4.
     * <p>
     * Released in February 2002, introduced assert keyword, regular expressions, and NIO.
     * </p>
     */
    JAVA_1_4(1.4f, "1.4"),

    /**
     * Java 1.5 (also known as Java 5).
     * <p>
     * Released in September 2004, introduced generics, annotations, autoboxing, and enums.
     * </p>
     */
    JAVA_1_5(1.5f, "1.5"),

    /**
     * Java 1.6 (also known as Java 6).
     * <p>
     * Released in December 2006, introduced scripting support, web services, and JDBC 4.0.
     * </p>
     */
    JAVA_1_6(1.6f, "1.6"),

    /**
     * Java 1.7 (also known as Java 7).
     * <p>
     * Released in July 2011, introduced try-with-resources, diamond operator, and switch on strings.
     * </p>
     */
    JAVA_1_7(1.7f, "1.7"),

    /**
     * Java 1.8 (also known as Java 8).
     * <p>
     * Released in March 2014, introduced lambda expressions, streams API, and default methods.
     * </p>
     */
    JAVA_1_8(1.8f, "1.8"),

    /**
     * Java 9.
     * <p>
     * Released in September 2017, introduced the module system (Project Jigsaw) and JShell.
     * </p>
     */
    JAVA_9(9.0f, "9"),

    /**
     * Java 10.
     * <p>
     * Released in March 2018, introduced local variable type inference (var keyword).
     * </p>
     */
    JAVA_10(10.0f, "10"),

    /**
     * Java 11 (LTS - Long Term Support).
     * <p>
     * Released in September 2018, introduced HTTP client API and single-file source execution.
     * </p>
     */
    JAVA_11(11.0f, "11"),

    /**
     * Java 12.
     * <p>
     * Released in March 2019, introduced switch expressions (preview) and compact number formatting.
     * </p>
     */
    JAVA_12(12.0f, "12"),

    /**
     * Java 13.
     * <p>
     * Released in September 2019, introduced text blocks (preview) and dynamic CDS archives.
     * </p>
     */
    JAVA_13(13.0f, "13"),

    /**
     * Java 14.
     * <p>
     * Released in March 2020, introduced records (preview) and pattern matching for instanceof (preview).
     * </p>
     */
    JAVA_14(14.0f, "14"),

    /**
     * Java 15.
     * <p>
     * Released in September 2020, introduced sealed classes (preview) and hidden classes.
     * </p>
     */
    JAVA_15(15.0f, "15"),

    /**
     * Java 16.
     * <p>
     * Released in March 2021, made records a standard feature and introduced Unix domain socket channels.
     * </p>
     */
    JAVA_16(16.0f, "16"),

    /**
     * Java 17 (LTS - Long Term Support).
     * <p>
     * Released in September 2021, made sealed classes standard and introduced pattern matching for switch (preview).
     * </p>
     */
    JAVA_17(17.0f, "17"),

    /**
     * Java 18.
     * <p>
     * Released in March 2022, introduced UTF-8 by default and simple web server.
     * </p>
     */
    JAVA_18(18.0f, "18"),

    /**
     * Java 19.
     * <p>
     * Released in September 2022, introduced virtual threads (preview) and structured concurrency (incubator).
     * </p>
     */
    JAVA_19(19.0f, "19"),

    /**
     * Java 20.
     * <p>
     * Released in March 2023, continued evolution of virtual threads and pattern matching.
     * </p>
     */
    JAVA_20(20.0f, "20"),

    /**
     * Java 21 (LTS - Long Term Support).
     * <p>
     * Released in September 2023, made virtual threads a standard feature and introduced sequenced collections.
     * </p>
     */
    JAVA_21(21.0f, "21"),

    /**
     * Java 22.
     * <p>
     * Released in March 2024, finalized unnamed variables and patterns, previewed statements before super(),
     * and included the second preview of string templates.
     * </p>
     */
    JAVA_22(22.0f, "22"),

    /**
     * Java 23.
     * <p>
     * Released in September 2024, introduced primitive types in patterns, instanceof, and switch (preview),
     * and module import declarations (preview).
     * </p>
     */
    JAVA_23(23.0f, "23"),

    /**
     * Java 24.
     * <p>
     * Released in March 2025; finalized stream gatherers and the class-file API.
     * </p>
     */
    JAVA_24(24.0f, "24"),

    /**
     * Java 25 (LTS - Long Term Support).
     * <p>
     * Released in September 2025.
     * </p>
     */
    JAVA_25(25.0f, "25"),

    /**
     * Java 26.
     * <p>
     * Released in March 2026.
     * </p>
     */
    JAVA_26(26.0f, "26"),

    /**
     * Java 27.
     * <p>
     * Released in September 2026.
     * </p>
     */
    JAVA_27(27.0f, "27"),

    /**
     * Java 28.
     * <p>
     * Expected release in March 2027. Features are subject to change until official release.
     * </p>
     */
    JAVA_28(28.0f, "28"),

    /**
     * Java 29.
     * <p>
     * Expected release in September 2027. Features are subject to change until official release.
     * </p>
     */
    JAVA_29(29.0f, "29"),

    /**
     * Java 30.
     * <p>
     * Expected release in March 2028. Features are subject to change until official release.
     * </p>
     */
    JAVA_30(30.0f, "30"),

    /**
     * Java 31.
     * <p>
     * Expected release in September 2028. Features are subject to change until official release.
     * </p>
     */
    JAVA_31(31.0f, "31"),

    /**
     * Java 32.
     * <p>
     * Expected release in March 2029. Features are subject to change until official release.
     * </p>
     */
    JAVA_32(32.0f, "32"),

    /**
     * Java 33.
     * <p>
     * Expected release in September 2029. Features are subject to change until official release.
     * </p>
     */
    JAVA_33(33.0f, "33"),

    /**
     * Java 34.
     * <p>
     * Expected release in March 2030. Features are subject to change until official release.
     * </p>
     */
    JAVA_34(34.0f, "34"),

    /**
     * Java 35.
     * <p>
     * Expected release in September 2030. Features are subject to change until official release.
     * </p>
     */
    JAVA_35(35.0f, "35"),

    /**
     * Java 36.
     * <p>
     * Expected release in March 2031. Features are subject to change until official release.
     * </p>
     */
    JAVA_36(36.0f, "36"),

    /**
     * Java 37.
     * <p>
     * Expected release in September 2031. Features are subject to change until official release.
     * </p>
     */
    JAVA_37(37.0f, "37"),

    /**
     * Java 38.
     * <p>
     * Expected release in March 2032. Features are subject to change until official release.
     * </p>
     */
    JAVA_38(38.0f, "38"),

    /**
     * Java 39.
     * <p>
     * Expected release in September 2032. Features are subject to change until official release.
     * </p>
     */
    JAVA_39(39.0f, "39"),

    /**
     * Sentinel for the current JVM and for version strings newer than the last named constant
     * ({@link #JAVA_39}).
     * <p>
     * {@link #of(String)} returns this constant for numeric versions
     * greater than 39. Its comparison value is at least {@code 40} so that
     * {@code JavaVersion.of("50").atLeast(JavaVersion.JAVA_39)} is {@code true} even when this
     * library is running on an older JVM. The display name ({@link #toString()}) is the current JVM's
     * {@code java.specification.version} rendered as a {@code float} - {@code "25.0"} on a Java 25 JVM, not
     * {@code "25"} - or {@code "99.0"} if that property cannot be read. That name therefore does not round-trip:
     * {@code JavaVersion.of(JAVA_RECENT.toString())} on a Java 25 JVM yields {@link #JAVA_25}, not this constant.
     * </p>
     * <p>
     * To test the <em>running</em> JVM against a named constant, prefer
     * {@code JavaVersion.of(System.getProperty("java.specification.version")).atLeast(...)}
     * (or {@code IOUtil.JAVA_VERSION}) rather than comparing {@code JAVA_RECENT} itself.
     * </p>
     */
    JAVA_RECENT(maxVersion());

    // The Android entry occupies slot 0, followed by feature releases 1 through 39 and the sentinel.
    // Keep one lookup table instead of cloning values() for each parse.
    private static final JavaVersion[] BY_FEATURE = values();

    /**
     * The float value used for numerical version comparisons.
     */
    private final float value;

    /**
     * The standard version name as a string (e.g., "1.8", "11", "17").
     */
    private final String name;

    /**
     * Constructs a JavaVersion enum constant with the specified float value and name.
     *
     * @param value the float value for numerical comparisons
     * @param name the standard version name, not null
     */
    JavaVersion(final float value, final String name) {
        this.value = value;
        this.name = name;
    }

    // Read the system property only once for both the display name and comparison value.
    JavaVersion(final float currentVersion) {
        this(Math.max(currentVersion, 40.0f), Float.toString(currentVersion));
    }

    /**
     * Checks whether this Java version is at least as recent as the specified version.
     * <p>
     * This method performs a numerical comparison of version values to determine if this
     * version is equal to or greater than the required version.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JavaVersion current = JavaVersion.JAVA_11;
     * if (current.atLeast(JavaVersion.JAVA_1_8)) {
     *     System.out.println("Java 8+ features available");
     * }
     * }</pre>
     *
     * @param requiredVersion the minimum version to check against, not null
     * @return {@code true} if this version is equal to or greater than the specified version,
     *         {@code false} otherwise
     * @throws IllegalArgumentException if {@code requiredVersion} is {@code null}
     * @see #atMost(JavaVersion)
     */
    public boolean atLeast(final JavaVersion requiredVersion) throws IllegalArgumentException {
        N.checkArgNotNull(requiredVersion, cs.requiredVersion);

        return value >= requiredVersion.value;
    }

    //-----------------------------------------------------------------------

    /**
     * Checks whether this Java version is at most as recent as the specified version.
     * <p>
     * This method performs a numerical comparison of version values to determine if this
     * version is equal to or less than the specified version.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JavaVersion current = JavaVersion.JAVA_1_7;
     * if (current.atMost(JavaVersion.JAVA_1_8)) {
     *     System.out.println("Not using Java 9+ features");
     * }
     * }</pre>
     *
     * @param requiredVersion the maximum version to check against, not null
     * @return {@code true} if this version is equal to or less than the specified version,
     *         {@code false} otherwise
     * @throws IllegalArgumentException if {@code requiredVersion} is {@code null}
     * @see #atLeast(JavaVersion)
     */
    public boolean atMost(final JavaVersion requiredVersion) throws IllegalArgumentException {
        N.checkArgNotNull(requiredVersion, cs.requiredVersion);

        return value <= requiredVersion.value;
    }

    /**
     * Returns the {@code JavaVersion} constant corresponding to the given version string.
     * This method is a package-private helper intended for static import use.
     *
     * @param nom the Java version string (e.g., "1.8", "11")
     * @return the corresponding {@code JavaVersion} enum constant, or {@link #JAVA_RECENT} for versions &gt; 39
     * @throws IllegalArgumentException if {@code nom} is {@code null}, empty, has malformed dot separators (a leading
     *         or trailing dot, or a dot that is not followed by an ASCII digit), or its
     *         recognized version prefix is neither a known Java version nor ASCII decimal digits (without leading zeros)
     *         denoting a version number greater than 39.
     * @see #get(String)
     */
    // helper for static importing
    static JavaVersion getJavaVersion(final String nom) throws IllegalArgumentException {
        return get(nom);
    }

    /**
     * Gets a JavaVersion enum constant by parsing the provided version string.
     * <p>
     * This method handles various Java version string formats including:
     * </p>
     * <ul>
     *   <li>Legacy format: "1.1" through "1.8"</li>
     *   <li>Modern format: "9" through "39"</li>
     *   <li>Alternative format for Java 5-8: "5", "6", "7", "8"</li>
     *   <li>Version strings with dots: extracts major version number</li>
     * </ul>
     *
     * <p>Versions above 39 resolve to {@code JAVA_RECENT}. For inputs with dots, only
     * the feature number selects the version. Use {@link #of(String)} to strip a build
     * or pre-release suffix before checking the dot separators.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JavaVersion.get("1.8");     // returns JAVA_1_8
     * JavaVersion.get("8");       // returns JAVA_1_8
     * JavaVersion.get("11");      // returns JAVA_11
     * JavaVersion.get("17.0.1");  // returns JAVA_17
     * JavaVersion.get("50");      // returns JAVA_RECENT (for versions > 39)
     * }</pre>
     *
     * @param versionStr the version string to parse (e.g., "1.8", "11", "17.0.1")
     * @return the corresponding JavaVersion enum constant, or {@link #JAVA_RECENT} for versions &gt; 39
     * @throws IllegalArgumentException if the version string is {@code null}, empty, has malformed dot separators
     *         (a leading or trailing dot, or a dot that is not followed by an ASCII digit),
     *         or its recognized version prefix is neither a known Java version nor ASCII decimal digits (without leading zeros)
     *         denoting a version number greater than 39.
     */
    static JavaVersion get(final String versionStr) throws IllegalArgumentException {
        return parse(versionStr, false);
    }

    /**
     * Parses a version string and returns the corresponding JavaVersion enum constant.
     * <p>
     * This method accepts several version formats.
     * </p>
     * <ul>
     *   <li>Old format with "1." prefix: "1.5", "1.8" → JAVA_1_5, JAVA_1_8</li>
     *   <li>Android format: "0.9" → JAVA_ANDROID_0_9</li>
     *   <li>Modern format: "9", "11", "17" → JAVA_9, JAVA_11, JAVA_17</li>
     *   <li>With minor versions: "11.0.2" → JAVA_11 (ignores minor/patch versions)</li>
     *   <li>With a pre-release or build suffix: "25-ea", "17-internal", "21+35" → JAVA_25, JAVA_17, JAVA_21</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JavaVersion v1 = JavaVersion.of("1.8");     // returns JAVA_1_8
     * JavaVersion v2 = JavaVersion.of("11");      // returns JAVA_11
     * JavaVersion v3 = JavaVersion.of("17.0.1");  // returns JAVA_17
     * JavaVersion v4 = JavaVersion.of("25-ea");   // returns JAVA_25
     *
     * // Get current Java version
     * JavaVersion current = JavaVersion.of(System.getProperty("java.specification.version"));
     * }</pre>
     *
     * <p><b>Pre-release and build suffixes:</b> a JEP 223 version string is
     * {@code $VNUM(-$PRE)?(+$BUILD)?(-$OPT)?}, so the version <i>number</i> ends at the first {@code '-'}
     * or {@code '+'}. Everything from there on is discarded before parsing, which is what makes an
     * <i>undotted</i> build such as {@code "25-ea"} or {@code "17-internal"} resolve rather than be
     * rejected. This matters for {@code java.version}, which is the implementation string and routinely
     * carries such a suffix; {@code java.specification.version} never does.</p>
     *
     * <p>Version strings resolving to a number above Java 39 return {@link #JAVA_RECENT}.
     * That constant compares as at least version 40, so {@code of("50").atLeast(JAVA_39)} is
     * {@code true} regardless of the JVM this library is running on. The version number itself must be a run of
     * ASCII decimal digits without leading zeros: {@code "Infinity"}, {@code "1e9"}, {@code "40f"}, {@code " 40 "},
     * {@code "040"} and digits from another script are rejected. In the ignored minor and patch
     * components, each dot must be followed by an ASCII digit. Other characters in those components
     * are accepted to allow vendor formats such as {@code "1.8.0_292"}.</p>
     *
     * @param versionStr the version string to parse (e.g., "1.8", "11", "17.0.1", "25-ea"); must not be {@code null} or empty
     * @return the corresponding JavaVersion enum constant, never {@code null}; versions above 39 yield {@link #JAVA_RECENT}
     * @throws IllegalArgumentException if the version string is {@code null}, empty, or cannot be parsed as a known
     *         Java version or a numeric version greater than 39.
     */
    public static JavaVersion of(final String versionStr) throws IllegalArgumentException {
        return parse(versionStr, true);
    }

    private static JavaVersion parse(final String version, final boolean stripSuffix) {
        if (version == null || version.isEmpty()) {
            throw invalidVersion(version);
        }

        final int length = version.length();
        final char first = version.charAt(0);
        int feature;
        int end;

        if (length >= 3 && version.charAt(1) == '.' && (first == '0' || first == '1')) {
            // Legacy versions have a two-part prefix. Reject 1.10 instead of reading it as 1.1.
            final char minor = version.charAt(2);
            if (first == '0' && minor == '9') {
                feature = 0;
            } else if (first == '1' && minor >= '1' && minor <= '8') {
                feature = minor - '0';
            } else {
                throw invalidVersion(version);
            }
            end = 3;
        } else {
            if (first < '1' || first > '9') {
                throw invalidVersion(version);
            }

            feature = first - '0';
            end = 1;
            while (end < length && isDigit(version.charAt(end))) {
                // Once the sentinel is reached, keep validating digits without growing the number.
                if (feature < JAVA_RECENT.ordinal()) {
                    feature = feature * 10 + version.charAt(end) - '0';
                }
                end++;
            }

            if (feature < 5) {
                throw invalidVersion(version);
            }
        }

        for (int i = end; i < length; i++) {
            final char ch = version.charAt(i);
            if (stripSuffix && (ch == '-' || ch == '+')) {
                break;
            }
            if (ch == '.') {
                if (i + 1 == length || !isDigit(version.charAt(i + 1))) {
                    throw invalidVersion(version);
                }
            } else if (i == end) {
                throw invalidVersion(version);
            }
        }

        return BY_FEATURE[Math.min(feature, JAVA_RECENT.ordinal())];
    }

    private static boolean isDigit(final char ch) {
        return ch >= '0' && ch <= '9';
    }

    private static IllegalArgumentException invalidVersion(final String version) {
        return new IllegalArgumentException("Invalid Java version: " + version);
    }

    /**
     * Returns the standard name of this Java version.
     * <p>
     * The returned string matches the official version designation:
     * </p>
     * <ul>
     *   <li>For Java 8 and earlier: "1.1", "1.2", ..., "1.8"</li>
     *   <li>For Java 9 and later: "9", "10", "11", ..., "39"</li>
     *   <li>For Android: "0.9"</li>
     *   <li>For JAVA_RECENT: the detected {@code java.specification.version} rendered as a {@code float},
     *       for example {@code "25.0"} on a Java 25 JVM</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * System.out.println(JavaVersion.JAVA_1_8);  // prints 1.8
     * System.out.println(JavaVersion.JAVA_11);   // prints 11
     * }</pre>
     *
     * @return the standard version name, never null
     */
    @Override
    public String toString() {
        return name;
    }

    /**
     * Gets the Java version from the {@code java.specification.version} system property,
     * or {@code 99.0} if the property is not set, cannot be read, or does not parse to a finite positive number.
     *
     * @return the float value of the {@code java.specification.version} system property,
     *         or {@code 99.0} if it is not set, unreadable, or not a finite positive number.
     */
    private static float maxVersion() {
        final float v;

        try {
            v = toFloatVersion(System.getProperty("java.specification.version", "99.0"));
        } catch (final SecurityException | IllegalArgumentException e) {
            return 99f;
        }

        if (v > 0 && Float.isFinite(v)) {
            return v;
        }
        return 99f;
    }

    /**
     * Converts a Java version string to its float representation.
     * <p>
     * Handles version strings in different formats:
     * </p>
     * <ul>
     *   <li>Dotted format: {@code "1.8"} → {@code 1.8}, {@code "11.0.2"} → {@code 11.0}</li>
     *   <li>Simple format: {@code "17"} → {@code 17.0}</li>
     * </ul>
     *
     * <p>For dotted version strings, only the first two dot-separated components are used.
     * Returns {@code -1} when the string contains a dot but does not have at least two
     * dot-separated components.</p>
     *
     * @param value the version string to convert
     * @return the float representation of the version, or {@code -1} if the string contains a dot
     *         but cannot be split into at least two components
     * @throws IllegalArgumentException if the numeric portion of the version string cannot be parsed, wrapping the
     *         underlying {@link NumberFormatException}.
     */
    private static float toFloatVersion(final String value) throws IllegalArgumentException {
        try {
            final int first = value.indexOf('.');
            if (first < 0) {
                return Numbers.toFloat(value, -1);
            }

            // Match split's treatment of trailing empty components without materializing the tail.
            int next = first + 1;
            while (next < value.length() && value.charAt(next) == '.') {
                next++;
            }
            if (next == value.length()) {
                return -1;
            }

            final int second = value.indexOf('.', first + 1);
            return Numbers.toFloat(second < 0 ? value : value.substring(0, second), -1);
        } catch (final NumberFormatException e) {
            throw new IllegalArgumentException("Invalid Java version: " + value, e);
        }
    }
}
