/*
 * Copyright (c) 2015, Haiyang Li.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.landawn.abacus.util;

import java.util.Map;

import com.landawn.abacus.annotation.Internal;
import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.annotation.SuppressFBWarnings;

/**
 * A utility class for efficient string name management and conversion between
 * simple names and canonical names.
 *
 * <p>This class provides caching mechanisms to optimize memory usage when working
 * with frequently used string names, particularly useful for property names,
 * field names, and other identifiers in object mapping and serialization contexts.</p>
 *
 * <p>The utility maintains several internal caches:</p>
 * <ul>
 *   <li>Cached name pool - for frequently used string names</li>
 *   <li>Simple name pool - for extracted simple names from canonical names</li>
 *   <li>Parent name pool - for parent portions of canonical names</li>
 * </ul>
 *
 * <p><strong>Note:</strong> This class is marked as {@code @Internal} and is not
 * intended for direct use by client code. It's designed for internal framework use.</p>
 *
 * <p>Example of name structures:</p>
 * <pre>{@code
 * String canonicalName = "com.example.Person.firstName";
 * String parentName = "com.example.Person";
 * String simpleName = "firstName";
 * }</pre>
 *
 * @see ConcurrentCacheMap
 */
@Internal
@SuppressFBWarnings("JLM_JSR166_UTILCONCURRENT_MONITORENTER")
public final class NameUtil {

    @SuppressWarnings("deprecation")
    static final int POOL_SIZE = InternalUtil.POOL_SIZE;

    private static final Map<String, String> cachedNamePool = new ConcurrentCacheMap<>(POOL_SIZE);

    private static volatile boolean isCachedNamePoolFull = false;

    private static final Map<String, String> simpleNamePool = new ConcurrentCacheMap<>(POOL_SIZE);

    private static final Map<String, String> parentNamePool = new ConcurrentCacheMap<>(POOL_SIZE);

    /**
     * Private constructor to prevent instantiation of this utility class.
     */
    private NameUtil() {
        // Utility class - prevent instantiation
    }

    /**
     * Checks if the specified string is present in the cached name pool.
     *
     * <p>This method is useful for determining whether a string has already been
     * cached and thus can be retrieved efficiently without additional processing.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * if (NameUtil.isCachedName("firstName")) {
     *     // Name is already cached
     * }
     * }</pre>
     *
     * @param str the string to check for presence in the cache; may be {@code null}
     * @return {@code true} if the string is in the cached name pool, {@code false} otherwise
     *         (including when {@code str} is {@code null})
     */
    public static boolean isCachedName(final String str) {
        return cachedNamePool.containsKey(str);
    }

    /**
     * Retrieves a cached version of the specified string, caching it if necessary.
     *
     * <p>If the string is not already in the cache, it will be added (if space permits)
     * and then returned. This ensures that frequently used strings share the same
     * reference, reducing memory usage. If {@code str} is {@code null}, {@code null}
     * is returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String cached = NameUtil.getCachedName("firstName");
     * // If the name is cached, subsequent calls return that cached reference.
     * }</pre>
     *
     * @param str the string to retrieve from cache or add to cache; may be {@code null}
     * @return the cached version of the string, or {@code null} if {@code str} is {@code null}
     */
    @MayReturnNull
    public static String getCachedName(final String str) {
        if (str == null) {
            return null;
        }

        // Capture full-state before probing cachedNamePool so a miss observed after the pool became full
        // cannot miss a concurrently added entry and avoids acquiring the pool monitor.
        final boolean wasFull = isCachedNamePoolFull;
        String cachedString = cachedNamePool.get(str);

        if (cachedString == null) {
            cachedString = wasFull ? str : cacheName(str, false);
        }

        return cachedString;
    }

    /**
     * Caches the specified name string in the internal pool.
     *
     * <p>When there is available space in the pool (and, depending on {@code force},
     * the name is not already present), the string is interned via
     * {@link String#intern()} and added to the cache pool. If an equal name is already
     * cached and {@code force} is {@code false}, the existing canonical instance is
     * returned. If the pool is already full, an existing canonical instance is still
     * returned when present; otherwise the name is returned unchanged. The {@code force}
     * parameter requests replacement of an existing entry with the interned instance when
     * the pool has capacity.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String cached = NameUtil.cacheName("com.example.Person", false);
     * // Interns and caches the name if the pool has room; otherwise returns it unchanged.
     * }</pre>
     *
     * @param name the name string to cache; may be {@code null}
     * @param force if {@code true}, an existing entry is replaced with the interned instance when
     *              the pool has capacity; if {@code false}, the existing canonical entry is returned
     * @return the cached canonical instance when one is present, otherwise the (possibly interned)
     *         name string; {@code null} if {@code name} is {@code null}
     */
    @MayReturnNull
    public static String cacheName(String name, final boolean force) {
        if (name == null) {
            return null;
        }

        final boolean wasFull = isCachedNamePoolFull;
        final String existing = cachedNamePool.get(name);

        if (existing != null && !force) {
            return existing;
        }

        if (wasFull) {
            return existing == null ? name : existing;
        }

        synchronized (cachedNamePool) {
            final String cachedName = cachedNamePool.get(name);

            // Always return the canonical cached instance when one already exists. Besides making
            // cacheName itself consistent, this closes the race in getCachedName where another
            // thread can populate the pool between its initial get and this synchronized block.
            if (cachedName != null && !force) {
                return cachedName;
            }

            if (cachedNamePool.size() < POOL_SIZE) {
                name = name.intern();

                cachedNamePool.put(name, name);

                if (cachedNamePool.size() >= POOL_SIZE) {
                    isCachedNamePoolFull = true;
                }

                return name;
            }

            isCachedNamePoolFull = true;

            return cachedName == null ? name : cachedName;
        }
    }

    /**
     * Checks if the specified name is a canonical name relative to the given parent name.
     *
     * <p>A name is considered canonical relative to a parent if {@code parentName} is non-empty
     * and is exactly its immediate (direct) parent; that is, the name equals
     * {@code parentName + "." + simpleName} where {@code simpleName} contains no further
     * dots. It is not enough for the name to merely start with {@code parentName + "."};
     * the parent of the name (as computed by {@link #getParentName(String)}) must equal
     * {@code parentName}. This is useful for validating hierarchical naming structures.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean isCanonical = NameUtil.isCanonicalName("com.example.Person",
     *                                                "com.example.Person.firstName");
     * // Returns true
     *
     * isCanonical = NameUtil.isCanonicalName("com.example", "com.other.Class");
     * // Returns false
     *
     * isCanonical = NameUtil.isCanonicalName("com.example", "com.example.Person.firstName");
     * // Returns false (parentName is not the immediate parent)
     * }</pre>
     *
     * @param parentName the parent name to check against
     * @param name the name to verify as canonical
     * @return {@code true} if {@code parentName} is non-empty and is the immediate parent of
     *         {@code name} (i.e. {@code name} starts with {@code parentName + "."} and the
     *         remainder contains no further dots); {@code false} otherwise
     * @throws IllegalArgumentException if {@code parentName} or {@code name} is {@code null}
     */
    public static boolean isCanonicalName(final String parentName, final String name) throws IllegalArgumentException {
        N.checkArgNotNull(parentName, cs.parentName);
        N.checkArgNotNull(name, cs.name);

        final int parentLen = parentName.length();

        // Guard parentLen > 0 because getParentName returns "" as the "no parent" sentinel (e.g. for ".hidden").
        return parentLen > 0 && name.length() > parentLen && name.charAt(parentLen) == SK._PERIOD && name.startsWith(parentName)
                && name.indexOf(SK._PERIOD, parentLen + 1) < 0;
    }

    /**
     * Extracts the simple name from a canonical name.
     *
     * <p>The simple name is the last component of a dot-separated canonical name.
     * For example, from "com.example.Person.firstName", this method returns "firstName".
     * If the name contains no dots, it returns the name as-is.</p>
     *
     * <p>The result is cached for efficient repeated access.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String simple = NameUtil.getSimpleName("com.example.Person.firstName");
     * // Returns "firstName"
     *
     * String simple2 = NameUtil.getSimpleName("name");
     * // Returns "name"
     * }</pre>
     *
     * @param name the canonical name from which to extract the simple name
     * @return the simple name (last component after the final dot)
     * @throws IllegalArgumentException if {@code name} is {@code null}
     */
    public static String getSimpleName(final String name) throws IllegalArgumentException {
        N.checkArgNotNull(name, cs.name);

        String simplePropName = simpleNamePool.get(name);

        if (simplePropName == null) {
            final int idx = name.lastIndexOf(SK._PERIOD);

            if (idx < 0) {
                simplePropName = getCachedName(name);
            } else {
                simplePropName = getCachedName(name.substring(idx + 1));
            }

            if (simpleNamePool.size() < POOL_SIZE) {
                simpleNamePool.put(idx < 0 ? simplePropName : name, simplePropName);
            }
        }

        return simplePropName;
    }

    /**
     * Extracts the parent name from a canonical name.
     *
     * <p>The parent name is everything before the last dot in a canonical name.
     * For example, from "com.example.Person.firstName", this method returns
     * "com.example.Person". If the name contains no dots or only a leading dot,
     * it returns an empty string.</p>
     *
     * <p>The result is cached for efficient repeated access.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String parent = NameUtil.getParentName("com.example.Person.firstName");
     * // Returns "com.example.Person"
     *
     * String parent2 = NameUtil.getParentName("simpleName");
     * // Returns ""
     *
     * String parent3 = NameUtil.getParentName(".hidden");
     * // Returns ""
     * }</pre>
     *
     * @param name the canonical name from which to extract the parent name
     * @return the parent name (everything before the last dot), or an empty string
     *         if the name is not a canonical property name
     * @throws IllegalArgumentException if {@code name} is {@code null}
     */
    public static String getParentName(final String name) throws IllegalArgumentException {
        N.checkArgNotNull(name, cs.name);

        String parentName = parentNamePool.get(name);

        if (parentName == null) {
            final int index = name.lastIndexOf(SK._PERIOD);

            if (index < 1) {
                parentName = Strings.EMPTY;
            } else {
                parentName = NameUtil.getCachedName(name.substring(0, index));
            }

            if (parentNamePool.size() < POOL_SIZE) {
                parentNamePool.put(name, parentName);
            }
        }

        return parentName;
    }
}
