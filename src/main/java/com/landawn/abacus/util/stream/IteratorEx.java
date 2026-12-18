/*
 * Copyright (C) 2016, 2017, 2018, 2019 HaiYang Li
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

package com.landawn.abacus.util.stream;

import java.util.Iterator;

/**
 * An iterator with optional resource cleanup and bulk operations. Both {@link #advance(long)}
 * and {@link #count()} consume elements. An implementation may skip them without invoking
 * {@link #next()} for each element.
 *
 * <p>When you own the iterator, call {@link #closeResource()} in a {@code finally} block.
 * When you obtained it from a stream, close the owning stream instead so all registered handlers
 * run. See {@link BaseStream#iterator()} for an example.</p>
 *
 * @param <T> the type of elements returned by this iterator
 * @see Iterator
 */
public interface IteratorEx<T> extends Iterator<T> {

    /**
     * Advances the iterator by skipping the specified number of elements without returning them.
     * If the iterator has fewer elements than the specified number, all remaining elements will be skipped.
     * If {@code n} is 0 or negative, no action is performed.
     *
     * <p>The default implementation repeatedly calls {@link #next()}; implementations backed by an
     * indexable source may override this to skip in constant time.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example: Skip first 3 elements
     * IteratorEx<String> iter = ObjIteratorEx.of("a", "b", "c", "d", "e");
     * iter.advance(3);
     * String fourthElement = iter.hasNext() ? iter.next() : null;   // "d"
     * }</pre>
     *
     * @param n the number of elements to skip (negative or zero values are ignored)
     * @see #count()
     */
    default void advance(long n) {
        if (n <= 0) {
            return;
        }

        while (n > 0 && hasNext()) {
            next();
            n--;
        }
    }

    /**
     * Counts the remaining elements in this iterator by consuming all of them.
     * After this method returns, the iterator will be exhausted ({@link #hasNext()} returns {@code false}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example: Count remaining elements
     * IteratorEx<String> iter = ObjIteratorEx.of("a", "b", "c", "d", "e");
     * long total = iter.count();                           // 5
     * System.out.println("Found " + total + " elements");  // prints: Found 5 elements
     * }</pre>
     *
     * @return the number of elements that remained in this iterator before this call
     * @see #advance(long)
     */
    default long count() {
        long result = 0;

        while (hasNext()) {
            next();

            result++;
        }

        return result;
    }

    /**
     * Releases any resources attached to this iterator.
     * The default implementation does nothing. Implementations that own resources such as files or
     * database connections should override it. Discard the iterator after cleanup even if the
     * implementation still permits reads.
     *
     * <p>This interface does not extend {@link AutoCloseable}. A try-with-resources statement
     * therefore cannot invoke this method automatically.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IteratorEx<String> iter = ObjIteratorEx.of("a", "b", "c");
     * try {
     *     while (iter.hasNext()) {
     *         System.out.println(iter.next());
     *     }
     * } finally {
     *     iter.closeResource();   // releases any owned resources
     * }
     * }</pre>
     *
     */
    default void closeResource() {
        // do nothing.
    }
}
