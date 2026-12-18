/*
 * Copyright (c) 2026, Haiyang Li.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.landawn.abacus.util;

import java.util.Objects;
import java.util.Spliterator;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Defers creating an iterator and measuring its exact long size until the first size query, split, or traversal. */
final class LateBindingSizedSpliterator<T> implements Spliterator<T> {
    private final int characteristics;
    private Supplier<Spliterator<T>> supplier;
    private Spliterator<T> delegate;

    LateBindingSizedSpliterator(final Supplier<Spliterator<T>> supplier) {
        this(0, supplier);
    }

    LateBindingSizedSpliterator(final int additionalCharacteristics, final Supplier<Spliterator<T>> supplier) {
        characteristics = Spliterator.SIZED | Spliterator.SUBSIZED | additionalCharacteristics;
        this.supplier = supplier;
    }

    private Spliterator<T> bind() {
        if (delegate == null) {
            delegate = supplier.get();
            supplier = null;
        }

        return delegate;
    }

    @Override
    public int characteristics() {
        // Streams inspect characteristics when constructed. Measuring the source here would bind it too early.
        return characteristics;
    }

    @Override
    public long estimateSize() {
        return bind().estimateSize();
    }

    @Override
    public Spliterator<T> trySplit() {
        return bind().trySplit();
    }

    @Override
    public boolean tryAdvance(final Consumer<? super T> action) {
        Objects.requireNonNull(action);
        return bind().tryAdvance(action);
    }

    @Override
    public void forEachRemaining(final Consumer<? super T> action) {
        Objects.requireNonNull(action);
        bind().forEachRemaining(action);
    }
}
