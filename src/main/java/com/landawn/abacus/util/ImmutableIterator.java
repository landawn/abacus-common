/*
 * Copyright (c) 2017, Haiyang Li.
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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.ListIterator;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.function.Supplier;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.util.stream.IteratorEx;

/**
 * Base class for iterators that disable {@link #remove()} by default.
 * Subclasses implement {@link #hasNext()} and {@link #next()}.
 *
 * <p>Reading an element advances the cursor. Collection methods and {@link #count()}
 * consume the remaining elements in the forward direction. A bidirectional iterator
 * can still move backward after reaching the end.</p>
 *
 * <p>Read-only access does not freeze the source or its elements. Subclasses can override
 * {@code remove()}. Use {@link ObjIterator#of(Iterator)} to expose a read-only view of an
 * arbitrary iterator. Unless documented otherwise, traversal is not thread-safe.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * ObjIterator<String> iter = ObjIterator.of("a", "b", "c");
 * iter.next();   // "a"
 * ImmutableList<String> rest = iter.toImmutableList();   // [b, c]
 * iter.hasNext();   // false
 * }</pre>
 *
 * @param <T> the type of elements returned by this iterator
 * @see Iterator
 * @see ObjIterator
 * @see ObjListIterator
 */
abstract class ImmutableIterator<T> implements java.util.Iterator<T> {

    /**
     * The exact remaining size when a single {@link #advanceBatch(long)} can consume any prefix
     * without callbacks or failure, or {@code -1} if the source makes no such guarantee.
     */
    long fixedBatchSize() {
        return -1;
    }

    /**
     * Returns a prefix that {@link #skipBuffered(long)} can discard without probing the source,
     * invoking a callback or failing. Any shorter prefix can be discarded in full too. A partially
     * buffered run can supply this guarantee even when the total remaining size is unknown.
     *
     * @return the guaranteed prefix size, or {@code -1} if unknown
     */
    long bufferedSize() {
        return fixedBatchSize();
    }

    long skipBuffered(final long limit) {
        final long available = bufferedSize();
        return available > 0 && limit > 0 ? advanceBatch(Math.min(available, limit)) : 0;
    }

    // A null-skipping view may consume only an already buffered, non-null run.
    // A shared cursor can move from one run to the next between probes.
    long skipBufferedNonNulls(final long limit) {
        return this instanceof Forwarding ? Iterators.NonNullIterator.discardBuffered(this, limit) : 0;
    }

    // Exact remaining size capped at Long.MAX_VALUE, or -1 if unknown. Unlike
    // fixedBatchSize(), a copy may span many batches. Query only for allocation
    // because summing the lengths of all rows can take linear time.
    long sizeForCopy() {
        return fixedBatchSize();
    }

    // An expansion can know its size from the remaining input without reading that
    // input. Keep this separate from fixedBatchSize(): later reads may still fail.
    interface Expansion {
        Iterator<?> sizeInput();

        long expandedSize(long inputs);
    }

    final long remainingForCopy() {
        return Skip.capacity(this, Capacity.COPY);
    }

    // Only fixed sources that yield one identical reference throughout may bypass
    // per-element reads for immutable copies and ordinary set destinations.
    boolean hasRepeatedValue() {
        return false;
    }

    private enum Capacity {
        FIXED, COPY, REPEATED, REPEATED_PREFIX
    }

    final long repeatedBatchSize() {
        return Skip.capacity(this, Capacity.REPEATED);
    }

    // A bulk update is already consuming the source. Resolve factories and pending
    // offsets here, without an extra hasNext() call on a custom iterator.
    final long preparedRepeatedBatchSize() {
        Iterator<?> leaf = this;
        while (leaf instanceof Forwarding view) {
            leaf = view.prepareInput();
            if (leaf == null) {
                return 0;
            }
        }

        return leaf instanceof ImmutableIterator<?> cursor && cursor.hasRepeatedValue() ? repeatedBatchSize() : -1;
    }

    /**
     * Number of identical references that can be advanced as a single batch after a successful
     * {@link #hasNext()} check, or {@code -1} when unknown. More values may follow this prefix.
     */
    long repeatedPrefixSize() {
        if (hasRepeatedValue()) {
            return fixedBatchSize();
        }

        // Ordinary array cursors have a fixed size but no guarantee about equal
        // neighbors. Avoid walking wrapper metadata at every array position.
        return fixedBatchSize() < 0 && this instanceof Forwarding ? Skip.capacity(this, Capacity.REPEATED_PREFIX) : -1;
    }

    /**
     * Advances up to the positive limit in one step, returning zero at exhaustion.
     * A step may cover an entire array slice or a repeated value. Each successfully read
     * batch is committed before the next read, so a transient failure can be retried.
     */
    long advanceBatch(final long limit) {
        if (limit <= 0 || !hasNext()) {
            return 0;
        }

        next();
        return 1;
    }

    // Transparent wrappers and resolved bounds share the underlying cursor. Follow both
    // when computing how many values can be copied without invoking user code.
    interface Forwarding {
        Iterator<?> input();

        // Only use this variant for operations that will consume the source.
        default Iterator<?> prepareInput() {
            return input();
        }
    }

    // Private read-only views (ObjIterator.IteratorView and ObjListIterator.IteratorView)
    // hide remove() and custom bulk/terminal overrides while sharing the underlying cursor.
    interface ReadOnlyView extends Forwarding {
    }

    // After next(), bufferedSize() counts further copies of the reference just returned.
    // Skipping that tail cannot move another cursor. A limit or forwarding view can
    // share its input with the other side of a comparison and must not opt in.
    interface IndependentRuns {
    }

    static boolean independentRuns(final Iterator<?> a, final Iterator<?> b) {
        return a != b && a instanceof IndependentRuns && b instanceof IndependentRuns;
    }

    // Both cursors must be independent and the first comparison must have succeeded
    // without user callbacks. Do not probe the next run or consume an unmatched value.
    static long skipEqualTails(final Iterator<?> a, final Iterator<?> b, final long limit) {
        final long count = Math.min(limit, Math.min(InternalUtil.bufferedSize(a), InternalUtil.bufferedSize(b)));
        if (count > 0) {
            InternalUtil.skipBuffered(a, count);
            InternalUtil.skipBuffered(b, count);
        }

        return count;
    }

    // Only the built-in deferred adapters expose their one-shot state. User-defined
    // iterators stay opaque even if they delegate to another iterator.
    DeferredSource<?> deferredSource() {
        return null;
    }

    private static Iterator<?> unwrap(final Iterator<?> input) {
        return input instanceof ReadOnlyView view ? view.input() : input;
    }

    private static DeferredSource<?> deferredOf(final Iterator<?> input) {
        return unwrap(input) instanceof ImmutableIterator<?> source ? source.deferredSource() : null;
    }

    private static final class BatchKinds {
        static final ClassValue<Boolean> CUSTOM_BATCH = new ClassValue<>() {
            @Override
            protected Boolean computeValue(final Class<?> type) {
                for (Class<?> c = type; c != null && c != ImmutableIterator.class; c = c.getSuperclass()) {
                    try {
                        c.getDeclaredMethod("advanceBatch", long.class);
                        return c != BooleanIterator.class && c != ByteIterator.class && c != CharIterator.class && c != ShortIterator.class
                                && c != IntIterator.class && c != LongIterator.class && c != FloatIterator.class && c != DoubleIterator.class
                                && c != BiIterator.class && c != TriIterator.class;
                    } catch (final NoSuchMethodException ignored) {
                        // Continue walking up to the declaring superclass.
                    } catch (final LinkageError | SecurityException e) {
                        // Conservatively reserve the full batch if reflection is restricted.
                        return true;
                    }
                }
                return false;
            }
        };

        private BatchKinds() {
        }
    }

    // Whether Iterators.advanceBatch(source, limit) may advance more than one element in a single
    // step (directly or by delegating through a wrapper, deferred source, bound, concat, stream
    // IteratorEx, or custom advanceBatch override). Limit reserves the full requested batch for
    // these sources and caps scalar sources to 1 so a reentrant callback can never overdraw quota.
    static boolean reservesFullBatch(final Iterator<?> source) {
        if (!(source instanceof ImmutableIterator<?> cursor)) {
            return false;
        }

        if (cursor instanceof Iterators.ConditionalBatchInput batch) {
            return batch.canAdvanceDirectly();
        }

        return cursor instanceof ObjIterator.Batched<?> || cursor instanceof Iterators.Concatenated<?> || cursor instanceof Iterators.BatchInput
                || cursor instanceof Forwarding || cursor.deferredSource() != null || cursor instanceof IteratorEx<?> || cursor.fixedBatchSize() >= 0
                || cursor.repeatedPrefixSize() > 0 || BatchKinds.CUSTOM_BATCH.get(cursor.getClass());
    }

    /**
     * Resolve offsets from the source outward without recursing. Each view owns its own
     * progress because an intermediate view may still be used independently. A zero offset
     * can still have a pending parent. After initialization the offset is available to track
     * outstanding reads on limit views.
     */
    interface Skip extends Forwarding {
        long READY = -1;
        long SKIPPING = Long.MIN_VALUE;

        long offset();

        void updateOffset(long offset);

        @Override
        default Iterator<?> prepareInput() {
            return skipRemaining() && (!(this instanceof Limit<?> bound) || bound.remaining() > 0) ? input() : null;
        }

        static long initialOffset(final Iterator<?> input) {
            final Iterator<?> source = unwrap(input);
            return source instanceof Skip && (!(source instanceof Limit<?> parent) || parent.offset() != READY) ? 0 : READY;
        }

        private boolean needsSkip() {
            final long value = offset();
            if (value == SKIPPING) {
                // The source has not yet told us how many elements it advanced. Running the
                // same skip from its own callback would consume the prefix twice.
                throw new IllegalStateException("Recursive traversal while skipping elements");
            }
            return value >= 0;
        }

        // Completed skips share one position with their input. Limits retain their own
        // remaining allowance, so a link to a limit must stay intact. If a read-only view
        // stood in front of a collapsed skip, retain one read-only view around the collapsed
        // target so custom terminal/bulk overrides remain hidden.
        @SuppressWarnings("unchecked")
        static <I extends Iterator<?>> I afterOffset(final I input, final long offset) {
            if (offset >= 0) {
                return input;
            }

            final boolean wrapped = input instanceof ReadOnlyView;
            final Iterator<?> resolved = offset == READY ? boundInput(input) : input;
            final Iterator<?> source = unwrap(resolved);
            final boolean keepView = wrapped || source != resolved;

            if (source instanceof Skip previous && !(previous instanceof Limit<?>) && previous.offset() == READY) {
                final Iterator<?> target = previous.input();
                // Keep one read-only view around the collapsed target unless the target
                // itself is a Limit (Limits never delegate to custom terminal overrides and
                // must remain visible to parentLimit() / quota chains).
                if (keepView && !(unwrap(target) instanceof Limit<?>)) {
                    return (I) wrapReadOnly(wrapped ? input : resolved, target);
                }
                return (I) target;
            }

            return (I) resolved;
        }

        private static Iterator<?> wrapReadOnly(final Iterator<?> view, final Iterator<?> target) {
            if (view instanceof ObjListIterator.IteratorView<?>) {
                return target instanceof ObjListIterator.IteratorView<?> ? target : ObjListIterator.of((ListIterator<?>) target);
            }
            return target instanceof ObjIterator.IteratorView<?> ? target : ObjIterator.of(target);
        }

        // Do not replace a link until the pending path has been checked for cycles.
        // Expose resolved fixed sources as well, so mixed skip/limit chains can still
        // consume a single batch, even when a factory supplied the first array.
        @SuppressWarnings("unchecked")
        private static <I extends Iterator<?>> I boundInput(final I input) {
            final DeferredSource<?> deferred = deferredOf(input);
            if (deferred == null || !deferred.resolved) {
                return input;
            }

            final Iterator<?> source = unwrap(deferred.iter);
            if (source instanceof Skip skip) {
                // A read-only view hides a custom source's terminal overrides. Retain
                // one such view after removing completed skips, but keep limits visible.
                if (!(skip instanceof Limit<?>) && skip.offset() == READY && !(skip.input() instanceof Skip)
                        && (source != deferred.iter || input != unwrap(input))) {
                    final Iterator<?> leaf = skip.input();
                    return (I) (leaf instanceof ObjIterator.IteratorView<?> ? leaf : ObjIterator.of(leaf));
                }
                return (I) source;
            }

            return source instanceof ImmutableIterator<?> cursor && cursor.fixedBatchSize() >= 0 ? (I) source : input;
        }

        private Skip previousSkip(final long requested) {
            Iterator<?> source = unwrap(input());
            if (source instanceof Skip previous) {
                return previous.needsSkip() ? previous : null;
            }

            final DeferredSource<?> deferred = deferredOf(source);
            if (deferred == null) {
                return null;
            }

            final long pending = offset();
            if (pending == 0 && this instanceof Limit<?> bound) {
                // A factory may inspect the view that is opening it. Reserve the
                // requested positions until the actual source is known (for both
                // object and primitive deferred iterators).
                final long reserved = Math.min(bound.remaining(), reservesFullBatch(source) ? requested : Math.min(requested, 1));
                bound.adjust(reserved, 0);
                try {
                    source = unwrap(deferred.resolve(source));
                } finally {
                    bound.adjust(-reserved, 0);
                }
            } else {
                updateOffset(SKIPPING);
                try {
                    source = unwrap(deferred.resolve(source));
                } finally {
                    updateOffset(pending);
                }
            }

            return source instanceof Skip previous && previous.needsSkip() ? previous : null;
        }

        private boolean skipAfter(boolean available) {
            long pending = offset();

            if (available && pending > 0) {
                updateOffset(SKIPPING);
                try {
                    while (pending > 0) {
                        final long step = Iterators.advanceBatch(input(), pending);
                        if (step == 0) {
                            // A later traversal can resume, but the offset is already satisfied.
                            available = false;
                            break;
                        }
                        pending -= step;
                    }
                } catch (final Throwable failure) {
                    updateOffset(pending);
                    throw failure;
                }
            }

            updateOffset(READY);
            return available;
        }

        default boolean skipRemaining() {
            return skipRemaining(0);
        }

        default boolean skipRemaining(final long requested) {
            if (!needsSkip()) {
                return input() != null;
            }

            final Skip previous = previousSkip(requested);
            if (previous == null) {
                return skipAfter(true);
            }

            if (previous.offset() > 0 && previous.previousSkip(0) == null) {
                return skipAfter(previous.skipAfter(true));
            }

            return skipChain(previous, requested > 0 && opensFactory() ? requested : 0);
        }

        // Direct limits above a pending skip have no position to reserve yet.
        // A callback during that skip must still see its recursive-access guard.
        private boolean opensFactory() {
            if (offset() != 0) {
                return false;
            }

            Skip view = this;
            while (unwrap(view.input()) instanceof Limit<?> parent && parent.offset() == 0) {
                view = parent;
            }
            return deferredOf(view.input()) != null;
        }

        // Only the active part of a limit chain is reserved while a factory runs. A
        // callback through an earlier alias must see the same quota as a direct read.
        private boolean skipChain(final Skip previous, long requested) {
            record Reservation(Skip view, long count, Reservation next) {
                void restore() {
                    if (view.offset() == SKIPPING) {
                        view.updateOffset(count);
                    } else {
                        ((Limit<?>) view).adjust(-count, 0);
                    }
                }
            }

            final ArrayDeque<Skip> chain = new ArrayDeque<>();
            Skip first = this;
            Skip checkpoint = this;
            int steps = 0;
            Reservation active = null;

            try {
                for (Skip parent = previous; parent != null; parent = first.previousSkip(requested)) {
                    checkSelection(parent == checkpoint);
                    if (parent instanceof Limit<?> bound && bound.remaining() == 0) {
                        // A nested probe can reach an already reserved position. A cycle
                        // in this traversal must still be reported to the caller.
                        checkSelection(chain.contains(parent));
                        return false;
                    }
                    chain.push(first);
                    if (first.offset() > 0) {
                        requested = parent.opensFactory() ? first.offset() : 0;
                        if (requested > 0) {
                            // The earlier limit may open a factory that calls back into
                            // this pending skip. It must not advance the same prefix.
                            active = new Reservation(first, requested, active);
                            first.updateOffset(SKIPPING);
                        }
                    } else if (requested > 0 && first instanceof Limit<?> bound) {
                        requested = Math.min(requested, bound.remaining());
                        final long reservation = reservesFullBatch(first.input()) ? requested : 1;
                        // Only a full reservation can prevent a recursive probe from
                        // reaching the still-unresolved factory.
                        if (reservation == bound.remaining()) {
                            active = new Reservation(bound, reservation, active);
                            bound.adjust(reservation, 0);
                        }
                    }
                    first = parent;

                    steps++;
                    if ((steps & (steps - 1)) == 0) {
                        checkpoint = parent;
                    }
                }
            } finally {
                while (active != null) {
                    active.restore();
                    active = active.next;
                }
            }

            final long capacity = capacity(boundInput(first.input()), Capacity.FIXED);
            if (capacity >= 0) {
                chain.push(first);
                return skipFixed(chain, capacity);
            }

            boolean available = first.skipAfter(true);

            while (!chain.isEmpty()) {
                available = chain.pop().skipAfter(available);
            }

            return available;
        }

        private static long capacity(Iterator<?> source, final Capacity query) {
            // A partially consumed repeat can hide any number of other repeats and
            // cycles. Walk through them without Java recursion, then apply each
            // expansion and its enclosing limits in the reverse order.
            record Layer(Expansion owner, long bound, Layer outer) {
            }

            Layer layer = null;
            Expansion checkpoint = null;
            int depth = 0;
            long size;
            scan: while (true) {
                size = Long.MAX_VALUE;
                while (source instanceof Forwarding view) {
                    if (view instanceof Skip skip && skip.offset() != READY) {
                        return -1;
                    }
                    if (view instanceof Limit<?> bound) {
                        size = Math.min(size, bound.remaining());
                        if (size == 0 && query == Capacity.COPY) {
                            break scan; // An exhausted limit may already have released its input.
                        }
                    }
                    source = view.input();
                }
                if (!(source instanceof ImmutableIterator<?> iterator)) {
                    return -1;
                }

                // A concatenation or multiset can provide a known prefix even when its total
                // size is unknown. Never use that prefix as the size of the entire source.
                if (query == Capacity.REPEATED_PREFIX) {
                    return Math.min(size, iterator.repeatedPrefixSize());
                }
                if (query != Capacity.COPY) {
                    return query == Capacity.FIXED || iterator.hasRepeatedValue() ? Math.min(size, iterator.fixedBatchSize()) : -1;
                }

                if (iterator instanceof Expansion expansion) {
                    source = expansion.sizeInput();
                    if (source != null) {
                        // A lazy source can point back to an earlier expansion after
                        // a failed read. Stop sizing it and let the read guard report
                        // the recursion. Checkpoints at powers of two need no visited set.
                        if (checkpoint == expansion) {
                            return -1;
                        }
                        depth++;
                        if ((depth & (depth - 1)) == 0) {
                            checkpoint = expansion;
                        }

                        layer = new Layer(expansion, size, layer);
                        continue;
                    }
                }

                size = Math.min(size, iterator.sizeForCopy());
                break;
            }

            while (layer != null && size >= 0) {
                size = Math.min(layer.bound(), layer.owner().expandedSize(size));
                layer = layer.outer();
            }
            return size;
        }

        // With alternating skips and limits, advancing each skip separately would walk every
        // earlier limit again. First compute one bounded prefix from the source outward. A limit
        // takes effect only after its own offset. The capacity bound also prevents long overflow.
        private static boolean skipFixed(final ArrayDeque<Skip> chain, long available) {
            long total = 0;
            boolean complete = true;
            for (final Skip view : chain) {
                final long offset = view.offset();
                if (offset > available) {
                    total += available;
                    complete = false;
                    break;
                }
                total += offset;
                available -= offset;
                if (view instanceof Limit<?> bound) {
                    available = Math.min(available, bound.remaining());
                }
            }

            if (total > 0) {
                Iterators.advanceBatch(chain.getFirst().input(), total);
            }

            // Charge each intermediate view for exactly the part that passed through it.
            for (final Skip view : chain) {
                total -= Math.min(total, view.offset());
                view.updateOffset(READY);
                if (total > 0 && view instanceof Limit<?> bound) {
                    bound.adjust(total, 0);
                }
            }
            return complete;
        }
    }

    /**
     * A limit shares the cursor of its input. An intermediate view may still be used by its caller,
     * so merging adjacent limits into a single minimum would lose track of that view's quota.
     * Resolve pending skips in source order, then walk the remaining limits without recursion.
     */
    interface Limit<I extends Iterator<?>> extends Skip {
        @Override
        I input();

        Limit<? extends I> parentLimit();

        long remaining();

        void adjust(long count, int reservations);

        default I currentInput() {
            return currentInput(0);
        }

        default I currentInput(final long requested) {
            if (remaining() == 0 || !skipRemaining(requested)) {
                return null;
            }

            Limit<? extends I> root = this;

            for (Limit<? extends I> parent = parentLimit(); parent != null; parent = root.parentLimit()) {
                if (parent.remaining() == 0) {
                    if (parent.input() == null) {
                        // The parent permanently detached. This child no longer needs the chain either.
                        adjust(remaining(), 0);
                    }
                    return null;
                }

                root = parent;
            }

            return root.input();
        }

        default boolean hasNextLimited() {
            final I source = currentInput();
            // A source's hasNext() can call back into this view or one of its parents
            // and consume the last available position. Never probe the source twice.
            return source != null && source.hasNext() && remaining() > 0 && (source == input() || currentInput() != null);
        }

        default void adjustChain(final long count, final int reservations) {
            Limit<?> view = this;

            do {
                // Charging the last element detaches the input, so read the link first.
                final Limit<?> parent = view.parentLimit();
                view.adjust(count, reservations);
                view = parent;
            } while (view != null);
        }

        // Reserve one position before invoking the source. It can call back into this view or
        // a parent, and the nested read may consume the rest of that view's quota. Negative
        // offsets below READY track outstanding reservations so a failed outer read can still
        // restore its position after a successful nested read.
        default I beginRead(final boolean checkAvailability) {
            final I source = currentInput(1);
            if (source == null) {
                return null;
            }

            adjustChain(1, 1);
            if (checkAvailability) {
                boolean available = false;
                try {
                    available = source.hasNext();
                } finally {
                    if (!available) {
                        finishRead(0);
                    }
                }
                if (!available) {
                    return null;
                }
            }
            return source;
        }

        default I requireRead(final boolean checkAvailability) {
            final I source = beginRead(checkAvailability);
            if (source == null) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }
            return source;
        }

        default void finishRead(final long count) {
            adjustChain(count - 1, -1);
        }

        private long readBatch(final I source, final long allowed) {
            // Reserve the maximum number of elements advanceBatch(source, reserved) can consume.
            // Batch-capable and delegating sources (including deferred, skip/limit, concat, and
            // cross-type wrappers) reserve the full 'allowed' batch; scalar sources reserve and
            // request 1 so a reentrant callback can never overdraw the quota or leave remaining < 0.
            final long reserved = reservesFullBatch(source) ? allowed : 1;
            adjustChain(reserved, 1);
            long advanced = 0;
            try {
                advanced = Iterators.advanceBatch(source, reserved);
                return advanced;
            } finally {
                adjustChain(advanced - reserved, -1);
            }
        }

        default long advanceLimited(final long limit) {
            if (remaining() == 0 || !skipRemaining(limit)) {
                return 0;
            }

            long allowed = Math.min(limit, remaining());
            Limit<? extends I> root = this;

            for (Limit<? extends I> parent = parentLimit(); parent != null; parent = root.parentLimit()) {
                root = parent;
                allowed = Math.min(allowed, root.remaining());
            }

            if (allowed == 0) {
                return 0;
            }

            return readBatch(root.input(), allowed);
        }

        default long countLimited() {
            final I source = currentInput(remaining());

            if (source == null) {
                return 0;
            }

            // A single limit over a filter or generator may consume one item per batch.
            // Resolve its input once, but commit each batch before another read can fail.
            final boolean single = source == input();
            final long max = remaining();
            long total = 0;

            while (total < max && remaining() > 0) {
                final long allowed = Math.min(remaining(), max - total);
                final long step = single ? readBatch(source, allowed) : advanceLimited(allowed);

                if (step == 0) {
                    break;
                }

                total += step;
            }

            return total;
        }
    }

    // A single byte keeps the buffered value and in-progress selection mutually exclusive.
    static final byte UNBUFFERED = 0;
    static final byte SELECTING = 1;
    static final byte BUFFERED = 2;

    // Each filter needs its own position and exhaustion policy, even if a later
    // predicate reads an earlier iterator. Only deep chains need an explicit stack.
    interface FilterStage {
        // Keep short chains in typed loops. Saturating the depth also keeps it in one byte.
        byte MAX_DIRECT_DEPTH = 64;

        byte depth();

        static byte depthAfter(final Iterator<?> input) {
            final Iterator<?> previous = previousStage(input);
            return previous instanceof FilterStage filter ? (byte) Math.min(MAX_DIRECT_DEPTH + 1, filter.depth() + (input == previous ? 1 : 2)) : 1;
        }

        // A ready bound can share an inner filter's probe. Leave next() to the
        // original wrapper so that each successful pull still charges its limits.
        // A pending offset, reservation or exhausted bound must stay in control.
        private static Iterator<?> previousStage(final Iterator<?> input) {
            Iterator<?> cursor = input;
            while (cursor instanceof Forwarding view) {
                if (view instanceof Skip skip && (skip.offset() != Skip.READY || view instanceof Limit<?> limit && limit.remaining() == 0)) {
                    return input;
                }
                cursor = view.input();
            }
            return cursor instanceof FilterStage ? cursor : input;
        }

        // Claim this stage and return its input. A ready stage returns itself
        // without being claimed, so its prefetched value is consumed first.
        Iterator<?> beginSelection();

        // A direct loop can scan to the next match. The stack supplies one candidate
        // at a time so the stage can return control on rejection without recursing.
        boolean select(boolean single);

        // Unwind an active stage that never received a candidate.
        void cancelSelection(boolean exhausted);
    }

    // Borrow one list per scan. Keep its high-water mark until recycle() clears it so
    // subsequent scans can reuse the backing array. Oversized lists never enter the pool.
    @SuppressWarnings("deprecation")
    static boolean seekFiltered(FilterStage filter) {
        final List<FilterStage> waiting = Objectory.createList();
        int size = 0;
        boolean exhausted = false;
        try {
            while (true) {
                Iterator<?> input;
                while (true) {
                    // Reserve a slot before changing the state. A failing allocation or
                    // a recursive probe must leave the already active caller untouched.
                    if (size == waiting.size()) {
                        waiting.add(filter);
                    } else {
                        waiting.set(size, filter);
                    }

                    input = filter.beginSelection();
                    if (input == filter) {
                        break;
                    }

                    size++;
                    input = FilterStage.previousStage(input);
                    if (!(input instanceof FilterStage previous) || previous.depth() <= FilterStage.MAX_DIRECT_DEPTH) {
                        break;
                    }

                    filter = previous;
                }

                if (input == null || !input.hasNext()) {
                    exhausted = true;
                    return false;
                }

                // Release each filter before passing its result to the next predicate,
                // which may itself advance an earlier view. Rejecting a candidate restarts
                // the search from that same stage, taking any new prefetch into account.
                boolean accepted;
                do {
                    filter = waiting.get(--size);
                    accepted = filter.select(true);
                } while (accepted && size > 0);

                if (accepted) {
                    return true;
                }
            }
        } finally {
            while (size > 0) {
                waiting.get(--size).cancelSelection(exhausted);
            }

            Objectory.recycle(waiting);
        }
    }

    // Until an element or source is selected, a recursive read could replace the
    // active input, overwrite a buffered value or run a later callback out of order.
    static void checkSelection(final boolean selecting) {
        if (selecting) {
            throw new IllegalStateException("Recursive traversal while selecting the next element");
        }
    }

    /**
     * One-shot source for the deferred object and primitive iterators. Only initialization is thread-safe.
     * Keep the supplier in this clearable field so a long-lived iterator can release its factory.
     */
    static final class DeferredSource<I extends Iterator<?>> {
        private Supplier<? extends I> supplier;
        private final I nullFallback;
        private I iter;
        private Throwable failure;
        private volatile boolean resolved;

        DeferredSource(final Supplier<? extends I> supplier) {
            this(supplier, null);
        }

        DeferredSource(final Supplier<? extends I> supplier, final I nullFallback) {
            this.supplier = supplier;
            this.nullFallback = nullFallback;
        }

        I peek() {
            return resolved ? iter : null;
        }

        I get(final Iterator<?> owner) {
            return resolved ? iter : initialize(owner);
        }

        I resolve(final Iterator<?> owner) {
            return resolved ? iter : resolveInitial(owner);
        }

        // Resolve one factory at a time outside the previous factory's monitor. Checking a
        // checkpoint at doubling intervals detects cycles without retaining the traversal path.
        @SuppressWarnings("unchecked")
        private I resolveInitial(final Iterator<?> owner) {
            Iterator<?> current = initialize(owner);
            if (resolved) {
                return iter;
            }

            Iterator<?> checkpoint = current;
            boolean readOnlyView = false;
            int steps = 0;

            for (DeferredSource<?> state = deferredOf(current); state != null; state = deferredOf(current)) {
                final Iterator<?> source = unwrap(current);
                readOnlyView |= source != current;
                current = state.get(source);

                if (current == checkpoint) {
                    throw cycle();
                }

                steps++;
                if ((steps & (steps - 1)) == 0) {
                    checkpoint = current;
                }
            }

            // Preserve terminal operations on a read-only object view. Primitive suppliers
            // always return iterators of the same primitive kind and never need this view.
            synchronized (this) {
                if (!resolved) {
                    prepareBounds(current);
                    iter = (I) (readOnlyView ? ObjIterator.of(current) : current);
                    resolved = true;
                }
                return iter;
            }
        }

        // A bound can delegate back to its factory, even while it has reserved
        // the last position. Follow only known links, including the active input
        // of a concatenation. Asking for a later input would break laziness.
        private void prepareBounds(final Iterator<?> source) {
            if (closesCycle(source, this)) {
                throw cycle();
            }
        }

        // The owner is either the factory being initialized or a concat selecting a bound.
        static boolean closesCycle(final Iterator<?> source, final Object owner) {
            Iterator<?> input = unwrap(source);
            Iterator<?> checkpoint = input;
            int steps = 0;
            boolean prepare = owner instanceof DeferredSource<?>;

            while (input != null) {
                if (input instanceof Skip view) {
                    if (prepare && view.offset() == Skip.READY) {
                        if (view instanceof Limit<?> limit && limit.remaining() > 0) {
                            view.updateOffset(0);
                        } else {
                            // A completed skip stops the offset walk. Marking the
                            // limits below it would leave an unvisited zero offset
                            // that a later reservation could mistake for READY.
                            prepare = false;
                        }
                    }
                    input = unwrap(view.input());
                } else if (input instanceof Iterators.Concatenated<?>) {
                    input = unwrap(Iterators.activeConcatInput(input));
                } else {
                    return false;
                }

                final DeferredSource<?> next = deferredOf(input);
                if (next != null) {
                    if (next == owner) {
                        return true;
                    }
                    input = unwrap(next.peek());
                }
                if (input == checkpoint || input == owner) {
                    return true;
                }
                steps++;
                if ((steps & (steps - 1)) == 0) {
                    checkpoint = input;
                }
            }
            return false;
        }

        private synchronized RuntimeException cycle() {
            if (failure == null) {
                failure = new IllegalStateException("Cycle in deferred iterators");
                iter = null;
            }
            return ExceptionUtil.sneakyThrow(failure);
        }

        private synchronized I initialize(final Iterator<?> owner) {
            if (iter != null) {
                return iter;
            }

            // Another thread must wait for the monitor. A missing supplier here means recursive access.
            if (supplier == null) {
                if (failure == null) {
                    failure = new IllegalStateException("Recursive initialization of deferred iterator");
                }

                throw ExceptionUtil.sneakyThrow(failure);
            }

            final Supplier<? extends I> factory = supplier;
            supplier = null;
            try {
                final I source = factory.get();

                if (source == owner) {
                    throw new IllegalStateException("Iterator supplier returned the deferred iterator itself");
                }
                if (source == null && nullFallback == null) {
                    throw new IllegalStateException("Iterator supplier returned null");
                }

                // A supplier can catch a recursive failure and return a source. Never retain that source.
                if (failure == null) {
                    final I result = source == null ? nullFallback : source;
                    prepareBounds(result);
                    iter = result;
                    resolved = deferredOf(iter) == null;
                }
            } catch (final Throwable e) {
                recordFailure(e);
            }

            if (failure != null) {
                throw ExceptionUtil.sneakyThrow(failure);
            }
            return iter;
        }

        @SuppressWarnings("removal")
        private void recordFailure(final Throwable e) {
            if (failure == null) {
                failure = e;
            } else if (e != failure) {
                // A fatal error takes precedence over a recursive-access failure.
                if (e instanceof VirtualMachineError || e instanceof ThreadDeath) {
                    final Throwable earlier = failure;
                    failure = e;
                    try {
                        e.addSuppressed(earlier);
                    } catch (final Throwable ignored) { //NOSONAR
                        // Recording context must not replace the fatal error.
                    }
                } else {
                    // Identity matters here. Calling a supplier exception's equals could itself throw.
                    for (final Throwable suppressed : failure.getSuppressed()) {
                        if (suppressed == e) {
                            return;
                        }
                    }

                    failure.addSuppressed(e);
                }
            }
        }
    }

    /**
     * Always throws {@link UnsupportedOperationException}.
     *
     * @throws UnsupportedOperationException always
     * @deprecated This iterator does not support element removal.
     */
    @Deprecated
    @Override
    public void remove() throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    /**
     * Consumes the remaining elements and collects them into a mutable {@link Set}.
     * Duplicate elements appear only once. The iteration order of the set is unspecified.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = ObjIterator.of("a", "b", "a", "c");
     * Set<String> set = iter.toSet();
     * set.size();   // 3
     * }</pre>
     *
     * @return a mutable set of the distinct remaining elements, or an empty set if none remain
     * @see #toImmutableSet()
     * @see #toCollection(Supplier)
     */
    public Set<T> toSet() {
        return toCollection(Suppliers.ofSet());
    }

    /**
     * Consumes the remaining elements and adds them to the collection created by {@code supplier}.
     * The supplier must return a new, empty collection independent of the source. The collection
     * determines how duplicates are handled and in what order elements are stored.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = ObjIterator.of("a", "b", "c");
     * LinkedList<String> list = iter.toCollection(LinkedList::new);
     * System.out.println(list);   // [a, b, c]
     * }</pre>
     *
     * @param <C> the type of collection to create
     * @param supplier the factory for the destination collection
     * @return the supplied collection after adding the remaining elements
     * @throws IllegalArgumentException if {@code supplier} is {@code null}, returns a nonempty collection,
     *         or an element violates a destination restriction
     * @throws NullPointerException if the supplier returns {@code null} or the destination rejects a {@code null} element
     * @throws ClassCastException if an element is incompatible with the destination's type or comparison requirements
     * @throws UnsupportedOperationException if the destination does not support adding a remaining element
     * @throws ArithmeticException if a known result or repeated run exceeds the maximum supported array-backed list size
     * @throws RuntimeException if invoking {@code supplier} fails
     */
    public <C extends Collection<T>> C toCollection(final Supplier<? extends C> supplier)
            throws IllegalArgumentException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        return N.toCollection(this, supplier);
    }

    /**
     * Consumes the remaining elements and collects them into an {@link ImmutableList}
     * in iteration order, preserving duplicates.
     *
     * <p>Repeated references from {@link Iterators#repeat(Object, long)} and
     * {@link Collections#nCopies(int, Object)} can be stored without expanding the input.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<Integer> iter = ObjIterator.of(1, 2, 3);
     * ImmutableList<Integer> list = iter.toImmutableList();
     * System.out.println(list);   // [1, 2, 3]
     * }</pre>
     *
     * @return an immutable list of the remaining elements, or an empty list if none remain
     * @throws ArithmeticException if a known result or repeated run exceeds the maximum supported
     *         list size. A compact list of repeated references can hold up to {@link Integer#MAX_VALUE} elements.
     * @see #toImmutableSet()
     */
    public ImmutableList<T> toImmutableList() {
        if (!hasNext()) {
            return ImmutableList.empty();
        }

        final long remaining = remainingForCopy();

        if (remaining > 1 && repeatedBatchSize() > 0) {
            // A compact representation needs a list index but no backing array.
            final int size = Math.toIntExact(remaining);
            final T first = next();
            advanceBatch(remaining - 1);
            return ImmutableList.create(Collections.nCopies(size, first), true, true);
        }

        final int size = remaining < 0 ? -1 : N.checkedResultSize(remaining);
        if (size < 0) {
            // A lazy concatenation can advertise an oversized first run even
            // though the size of its later sources is still unknown.
            N.checkedResultSize(repeatedPrefixSize());
        }
        final T first = next();

        if (!hasNext()) {
            return ImmutableList.of(first);
        }

        // Subclasses may retain the result of toCollection(). Only transfer ownership of
        // storage allocated here, where it cannot escape through that overridable method.
        final ArrayList<T> list = size >= 0 ? new ArrayList<>(size) : new ArrayList<>();
        list.add(first);

        do {
            N.appendNextRun(this, list);
        } while (hasNext());

        return ImmutableList.create(list, false, true);
    }

    /**
     * Consumes the remaining elements and collects them into an {@link ImmutableSet}.
     * Duplicate elements appear only once. The iteration order of the set is unspecified.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = ObjIterator.of("a", "b", "a", "c");
     * ImmutableSet<String> set = iter.toImmutableSet();
     * System.out.println(set);   // [a, b, c] (order may vary)
     * }</pre>
     *
     * @return an immutable set of the distinct remaining elements, or an empty set if none remain
     * @see #toSet()
     * @see #toImmutableList()
     */
    public ImmutableSet<T> toImmutableSet() {
        if (!hasNext()) {
            return ImmutableSet.empty();
        }

        // As with toImmutableList(), never publish a collection obtained from an override.
        return new ImmutableSet<>(N.toSet(this), false, true);
    }

    /**
     * Counts and consumes the remaining elements. On normal completion, the cursor
     * is at the end of the iteration. To retain the elements as well as their count,
     * collect them into a list and use its size.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = ObjIterator.of("a", "b", "c");
     * iter.next();      // "a"
     * iter.count();     // 2
     * iter.hasNext();   // false
     * }</pre>
     *
     * @return the number of remaining elements, or {@code 0} if none remain
     */
    @Beta
    public long count() {
        long count = 0;

        while (hasNext()) {
            next();
            count++;
        }

        return count;
    }

}
