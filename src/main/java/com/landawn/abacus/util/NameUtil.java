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
 * Shares short names and splits qualified names at the last dot.
 *
 * <p>The number and length of cached names are bounded. A name longer than
 * {@value #MAX_CACHED_NAME_LENGTH} UTF-16 code units is parsed normally but is
 * never interned or kept as a cache key. A shorter component can still be shared.</p>
 *
 * <p>For example, the parts of a property name are</p>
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

    // Each pool lives as long as this class. Bounding only its entry count would still
    // allow a few very long property paths to retain most of the heap.
    private static final int MAX_CACHED_NAME_LENGTH = 512;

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
        return str != null && str.length() <= MAX_CACHED_NAME_LENGTH && cachedNamePool.containsKey(str);
    }

    /**
     * Retrieves a cached version of the specified string, caching it if necessary.
     *
     * <p>Repeated lookups of a cached name yield the same reference. If the name is
     * too long to cache or no space remains, a miss returns the original argument.</p>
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
        return cacheName(str, false);
    }

    /**
     * Caches the specified name string in the internal pool.
     *
     * <p>The pool stores the result of {@link String#intern()} for names up to
     * {@value #MAX_CACHED_NAME_LENGTH} UTF-16 code units long. Longer names pass through
     * unchanged, even with {@code force}. A full pool still returns existing entries.</p>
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
        if (name == null || name.length() > MAX_CACHED_NAME_LENGTH) {
            return name;
        }

        // Read the publication flag before probing. Seeing a full pool means the
        // following lookup includes the last insert and can safely skip the lock.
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

            // A competing cache miss may have installed the name by now.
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

        return !parentName.isEmpty() && hasParent(parentName, name);
    }

    // Entity APIs historically treat ".id" as "id" for an unnamed entity. The public
    // isCanonicalName method requires a nonempty parent and therefore cannot handle this case.
    static String simplePropertyName(final String entityName, final String propName) {
        return hasParent(entityName, propName) ? getSimpleName(propName) : propName;
    }

    private static boolean hasParent(final String entityName, final String propName) {
        final int prefixLength = entityName.length();

        return propName.length() > prefixLength && propName.charAt(prefixLength) == SK._PERIOD && propName.startsWith(entityName)
                && propName.indexOf(SK._PERIOD, prefixLength + 1) < 0;
    }

    /**
     * Extracts the simple name from a canonical name.
     *
     * <p>The simple name is the last component of a dot-separated canonical name.
     * For example, from "com.example.Person.firstName", this method returns "firstName".
     * If the name contains no dots, it returns the name as-is.</p>
     *
     * <p>Short names may be cached for repeated use.</p>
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
        return namePart(name, false);
    }

    /**
     * Extracts the parent name from a canonical name.
     *
     * <p>The parent name is everything before the last dot in a canonical name.
     * For example, from "com.example.Person.firstName", this method returns
     * "com.example.Person". If the name contains no dots or only a leading dot,
     * it returns an empty string.</p>
     *
     * <p>Short names may be cached for repeated use.</p>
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
        return namePart(name, true);
    }

    private static String namePart(final String name, final boolean parent) {
        N.checkArgNotNull(name, cs.name);

        final Map<String, String> pool = parent ? parentNamePool : simpleNamePool;
        final boolean cacheable = name.length() <= MAX_CACHED_NAME_LENGTH;

        if (cacheable) {
            final String cached = pool.get(name);
            if (cached != null) {
                return cached;
            }
        }

        final int index = name.lastIndexOf(SK._PERIOD);
        if (index < 0 || (parent && index == 0)) {
            // Simple names need only the canonical pool.
            return parent ? Strings.EMPTY : getCachedName(name);
        }

        final String part = getCachedName(parent ? name.substring(0, index) : name.substring(index + 1));
        if (cacheable && pool.size() < POOL_SIZE) {
            synchronized (pool) {
                if (pool.size() < POOL_SIZE) {
                    final String existing = pool.putIfAbsent(name, part);
                    return existing == null ? part : existing;
                }
            }
        }

        return part;
    }
}
