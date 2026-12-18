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

import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.function.IntFunction;

import com.landawn.abacus.util.stream.ObjIteratorEx;

/**
 * An iterator over a fixed range of table positions. The values at those positions can change.
 * Counting advances to the end without materializing the values. A table can have more
 * positions than fit in an array even when each axis fits in an {@code int}.
 *
 * @param <T> the type of elements returned by this iterator
 * @see ObjIteratorEx
 */
abstract class TableIterator<T> extends ObjIteratorEx<T> {

    abstract long remaining();

    int resultSize() {
        return N.checkedResultSize(remaining());
    }

    @Override
    protected boolean canSeekWithoutTraversal() {
        return true;
    }

    @Override
    protected final boolean countFitsInLong() {
        return true;
    }

    @Override
    protected final boolean preservesCallbacksOnCount() {
        return canSeekWithoutTraversal();
    }

    @Override
    public final long count() {
        final long count = remaining();
        advance(count);
        return count;
    }

    @Override
    public List<T> toList() {
        final int size = resultSize();
        final List<T> result = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            result.add(next());
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    @Override
    public <A> A[] toArray(final A[] output) {
        N.requireNonNull(output, cs.output);
        final int size = resultSize();

        // Fill a fresh Object[] directly. Finish reading before writing to typed or
        // caller-owned arrays, so a failing mapper cannot leave a partial result.
        if (output.length < size && output.getClass() == Object[].class) {
            final Object[] result = new Object[size];
            for (int i = 0; i < size; i++) {
                result[i] = next();
            }
            return (A[]) result;
        }

        return toList().toArray(output);
    }

    /** A single axis, optionally projected by a row supplier or a mapper. */
    static class Indexed<T> extends TableIterator<T> {
        final int end;
        int cursor;
        private final boolean seekable;
        private IntFunction<? extends T> reader;
        private boolean reading;

        Indexed(final int start, final int end, final IntFunction<? extends T> reader, final boolean seekable) {
            this.end = end;
            cursor = start;
            this.reader = start == end ? null : reader;
            this.seekable = seekable;
        }

        void checkValid() {
            // Dataset slices must keep checking their parent layout even after exhaustion.
        }

        void finish() {
            cursor = end;
            reader = null;
        }

        @Override
        public final boolean hasNext() {
            checkValid();
            return cursor < end;
        }

        @Override
        public final T next() {
            if (remaining() == 0) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            // A callback failure consumes just its own position. Drop the reference
            // even if the final callback fails and the caller retains the iterator.
            final IntFunction<? extends T> read = reader;
            final int index = cursor++;
            if (cursor == end) {
                finish();
                return read.apply(index);
            }

            reading = true;
            try {
                return read.apply(index);
            } finally {
                reading = false;
            }
        }

        @Override
        final long remaining() {
            checkValid();
            // A recursive read would overwrite the active mapper's reusable buffer
            // and invalidate the size reserved for a bulk read.
            if (reading) {
                throw new IllegalStateException("Recursive traversal of the same table iterator");
            }
            return end - cursor;
        }

        @Override
        protected final boolean canSeekWithoutTraversal() {
            // Stream.skip must visit positions with observable supplier or mapper calls.
            return seekable;
        }

        @Override
        public final void advance(final long n) {
            if (n <= 0) {
                return;
            }
            if (n >= remaining()) {
                finish();
            } else {
                cursor += (int) n;
            }
        }
    }
}
