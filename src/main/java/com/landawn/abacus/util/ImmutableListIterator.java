/*
 * Copyright (c) 2022, Haiyang Li.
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

import java.util.ListIterator;
import java.util.NoSuchElementException;

/**
 * A bidirectional {@link ListIterator} with the forward operations of {@link ObjIterator}.
 * Those operations consume elements in the forward direction. Inherited methods such as
 * {@link #skip(long)} and {@link #limit(long)} return {@code ObjIterator} views of the shared cursor.
 * For bidirectional views of skipped or limited elements, use {@link ObjListIterator}.
 *
 * <p>Moving backward with {@link #previous()} can revisit elements even after a forward
 * operation such as {@link #toList()} has reached the end.</p>
 *
 * <p>The cursor is mutable. Traversal is not thread-safe unless an implementation says otherwise.
 * Use {@link #of(ListIterator)} for a read-only view. The factory methods disable {@link #remove()},
 * {@link #set(Object)}, and {@link #add(Object)}. Subclasses can override these methods.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * List<String> list = Arrays.asList("one", "two", "three");
 * ImmutableListIterator<String> iter = ImmutableListIterator.of(list.listIterator());
 *
 * while (iter.hasNext()) {
 *     System.out.println(iter.next());
 * }
 *
 * // Bidirectional iteration
 * while (iter.hasPrevious()) {
 *     System.out.println(iter.previous());
 * }
 * }</pre>
 *
 * @param <T> the type of elements returned by this iterator
 * @see ListIterator
 * @see ObjIterator
 * @see ObjListIterator
 * @see Iterators
 * @see Enumerations
 */
@SuppressWarnings("java:S6548")
public abstract class ImmutableListIterator<T> extends ObjIterator<T> implements ListIterator<T> {

    /**
     * Constructs an {@code ImmutableListIterator} for use by subclasses.
     */
    protected ImmutableListIterator() {
    }

    @SuppressWarnings("rawtypes")
    private static final ImmutableListIterator EMPTY = new ImmutableListIterator() {
        @Override
        public boolean hasNext() {
            return false;
        }

        /**
         * {@inheritDoc}
         * @throws NoSuchElementException if no next element remains in this iterator
         */
        @Override
        public Object next() throws NoSuchElementException {
            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
        }

        @Override
        public boolean hasPrevious() {
            return false;
        }

        /**
         * {@inheritDoc}
         * @throws NoSuchElementException if no previous element remains in this iterator
         */
        @Override
        public Object previous() throws NoSuchElementException {
            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
        }

        @Override
        public int nextIndex() {
            return 0;
        }

        @Override
        public int previousIndex() {
            return -1;
        }
    };

    /**
     * Returns the shared empty iterator.
     * {@link #hasNext()} and {@link #hasPrevious()} always return {@code false}.
     * Both {@link #next()} and {@link #previous()} throw {@link NoSuchElementException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableListIterator<String> iter = ImmutableListIterator.empty();
     * iter.hasNext();   // false
     * iter.hasPrevious();   // false
     * }</pre>
     *
     * @param <T> the element type
     * @return the empty {@code ImmutableListIterator}
     */
    public static <T> ImmutableListIterator<T> empty() {
        return EMPTY;
    }

    /**
     * Returns a read-only view of the supplied {@link ListIterator} at its current position.
     * The view shares the source cursor. Moving either iterator forward or backward moves both.
     * The view disables {@link #set(Object)}, {@link #add(Object)}, and {@link #remove()}
     * even if the source is a mutable subclass. Repeated wrapping shares the same cursor.
     *
     * <p>The view delegates {@link #next()} and {@link #previous()} to the source and propagates its
     * exceptions unchanged. Structural changes to the backing collection may cause
     * {@link java.util.ConcurrentModificationException}. Check {@link #hasNext()} or {@link #hasPrevious()}
     * before reading.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListIterator<String> source = List.of("a", "b", "c").listIterator(1);
     * ImmutableListIterator<String> view = ImmutableListIterator.of(source);
     * view.next();         // "b"
     * source.previous();   // "b"
     * }</pre>
     *
     * @param <T> the element type
     * @param iterator the iterator to wrap, which may be {@code null}
     * @return a read-only view, or an empty iterator if {@code iterator} is {@code null}
     * @see #empty()
     */
    public static <T> ImmutableListIterator<T> of(final ListIterator<? extends T> iterator) {
        if (iterator == null || iterator == EMPTY) {
            return empty();
        }

        // Both adapters are read-only handles to the same cursor. Peel only our own wrappers,
        // even when the caller alternates the two factories, to keep traversal stack-safe.
        final ListIterator<? extends T> source = iterator instanceof ObjListIterator.IteratorView<? extends T> view ? view.input() : iterator;
        return new IteratorView<>(source instanceof IteratorView<? extends T> view ? view.iterator : source);
    }

    static final class IteratorView<T> extends ImmutableListIterator<T> implements Forwarding {
        private final ListIterator<? extends T> iterator;

        IteratorView(final ListIterator<? extends T> iterator) {
            this.iterator = iterator;
        }

        @Override
        public ListIterator<? extends T> input() {
            return iterator;
        }

        @Override
        public boolean hasNext() {
            return iterator.hasNext();
        }

        @Override
        public T next() throws NoSuchElementException {
            // Preserve the backing iterator's exhaustion message and cause.
            return iterator.next();
        }

        @Override
        public boolean hasPrevious() {
            return iterator.hasPrevious();
        }

        @Override
        public T previous() throws NoSuchElementException {
            return iterator.previous();
        }

        @Override
        public int nextIndex() {
            return iterator.nextIndex();
        }

        @Override
        public int previousIndex() {
            return iterator.previousIndex();
        }

        @Override
        long fixedBatchSize() {
            return iterator instanceof ImmutableIterator<?> cursor ? cursor.fixedBatchSize() : -1;
        }

        @Override
        long repeatedPrefixSize() {
            return Iterators.repeatedPrefixSize(iterator);
        }

        @Override
        long advanceBatch(final long limit) {
            return iterator instanceof ImmutableIterator<?> cursor ? cursor.advanceBatch(limit) : super.advanceBatch(limit);
        }

        @Override
        public long count() {
            return iterator instanceof Skip || fixedBatchSize() >= 0 ? Iterators.advance(iterator, Long.MAX_VALUE) : super.count();
        }
    }

    /**
     * Always throws {@link UnsupportedOperationException}.
     *
     * @param e the element that would replace the last element returned
     * @throws UnsupportedOperationException always
     * @deprecated This iterator does not support element replacement.
     */
    @Deprecated
    @Override
    public void set(final T e) throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    /**
     * Always throws {@link UnsupportedOperationException}.
     *
     * @param e the element that would be inserted
     * @throws UnsupportedOperationException always
     * @deprecated This iterator does not support element insertion.
     */
    @Deprecated
    @Override
    public void add(final T e) throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }
}
