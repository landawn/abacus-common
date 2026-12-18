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

import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.stream.Stream;

/**
 * A sequence of zero-based pages. Each element returned by {@link #iterator()} represents
 * an entire page. All pages contain {@link #pageSize()} items except possibly the last.
 * An empty source has no pages, so {@link #firstPage()} and {@link #lastPage()} both
 * return an empty {@link Optional}.
 *
 * <p>For example, {@link Dataset#paginate(int)} produces frozen pages backed by the source
 * dataset. Consult the implementation for page ownership and the lifetime of its views.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * Paginated<Dataset> pages = Dataset.rows(List.of("id"), new Object[][] { { 10 }, { 20 }, { 30 } }).paginate(2);
 * for (Dataset page : pages) {
 *     System.out.println(page.getColumn("id"));   // [10, 20], then [30]
 * }
 * }</pre>
 *
 * @param <T> the type of one page, such as {@link Dataset} or {@code List<String>}
 * @see Dataset#paginate(int)
 * @see Stream
 * @see Iterable
 */
public interface Paginated<T> extends Iterable<T> {

    /**
     * Returns page zero if the source contains any items.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Paginated<Dataset> pages = Dataset.rows(List.of("name"), new Object[][] { { "Ana" }, { "Bo" }, { "Cy" } }).paginate(2);
     * pages.firstPage().ifPresent(page -> System.out.println(page.size()));   // 2
     * }</pre>
     *
     * @return the first page, or an empty {@link Optional} if there are no pages
     */
    Optional<T> firstPage();

    /**
     * Returns the final page, which may have fewer than {@link #pageSize()} items.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Paginated<Dataset> pages = Dataset.rows(List.of("id"), new Object[][] { { 1 }, { 2 }, { 3 } }).paginate(2);
     * pages.lastPage().ifPresent(page -> System.out.println(page.getColumn("id")));   // [3]
     * }</pre>
     *
     * @return the last page, or an empty {@link Optional} if there are no pages
     */
    Optional<T> lastPage();

    /**
     * Retrieves the page at the specified page number (0-based index).
     *
     * <p>This method throws an exception if the requested page number is out of bounds.
     * Use {@link #totalPages()} to check the valid range before calling this method, or
     * use {@link #firstPage()} and {@link #lastPage()} for safe boundary access.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Paginated<Dataset> pages = Dataset.rows(List.of("id"), new Object[][] { { 1 }, { 2 }, { 3 } }).paginate(2);
     * int index = 1;
     * if (index >= 0 && index < pages.totalPages()) {
     *     Dataset page = pages.getPage(index);
     *     System.out.println(page.size());   // 1
     * }
     * }</pre>
     *
     * @param pageNum the 0-based page number to retrieve
     * @return the data contained in the specified page
     * @throws IllegalArgumentException if {@code pageNum} is negative or greater than or equal to
     *         {@link #totalPages()}.
     */
    T getPage(int pageNum) throws IllegalArgumentException;

    /**
     * Returns the maximum number of items that fit on a page.
     * Use the last page's actual size when computing a total item count.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Paginated<Dataset> pages = Dataset.rows(List.of("id"), new Object[][] { { 1 }, { 2 }, { 3 } }).paginate(2);
     * pages.lastPage().ifPresent(last -> {
     *     long total = (long) (pages.totalPages() - 1) * pages.pageSize() + last.size();
     *     System.out.println(total);   // 3
     * });
     * }</pre>
     *
     * @return the maximum number of items per page
     */
    int pageSize();

    /**
     * Returns the same count as {@link #totalPages()}.
     *
     * @return the total number of pages
     * @see #totalPages()
     * @deprecated Use {@link #totalPages()} instead.
     */
    @Deprecated
    default int pageCount() {
        return totalPages();
    }

    /**
     * Returns the number of pages, including a partially filled last page.
     * A nonempty source has page indexes from zero through {@code totalPages() - 1}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Paginated<Dataset> pages = Dataset.rows(List.of("id"), new Object[][] { { 1 }, { 2 }, { 3 } }).paginate(2);
     * int count = pages.totalPages();   // 2
     * int emptyCount = Dataset.rows(List.of("id"), new Object[0][]).paginate(2).totalPages();   // 0
     * }</pre>
     *
     * @return the total number of pages, or 0 if the paginated data is empty
     */
    int totalPages();

    /**
     * Creates a stream whose elements are individual pages.
     *
     * <p>Whether page retrieval is lazy and whether the returned stream is initially sequential
     * are implementation-specific. Callers requiring sequential traversal can invoke
     * {@link Stream#sequential()} on the result.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Paginated<Dataset> pages = Dataset.rows(List.of("amount"), new Object[][] { { 20 }, { 70 }, { 110 } }).paginate(2);
     * long totalItems = pages.stream().mapToLong(Dataset::size).sum();   // 3
     *
     * // Flatten the column from each page in encounter order.
     * List<Integer> amounts = pages.stream().flatmap(page -> page.<Integer> getColumn("amount")).toList();   // [20, 70, 110]
     * }</pre>
     *
     * @return a Stream of pages that can be processed using Stream operations
     * @see Stream
     */
    Stream<T> stream();
}
