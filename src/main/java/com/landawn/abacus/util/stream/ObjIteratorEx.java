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

import static com.landawn.abacus.util.stream.StreamBase.ERROR_MSG_FOR_NO_SUCH_EX;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.function.Supplier;

import com.landawn.abacus.annotation.Internal;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.Iterators;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.ObjIterator;
import com.landawn.abacus.util.ObjListIterator;
import com.landawn.abacus.util.cs;

/**
 * An internal stream iterator over objects. Like {@link ObjIterator},
 * it has a mutable cursor. {@link #advance(long)} moves that cursor immediately,
 * and {@link #count()} consumes all remaining elements.
 *
 * <p>Traversal is not thread-safe unless an implementation says otherwise.
 * If you own the iterator, call {@link #closeResource()} when finished.
 * If you obtained it from a stream, close the owning stream instead.</p>
 *
 * <p>This {@link Internal} API is subject to change.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * ObjIteratorEx<String> iter = ObjIteratorEx.of("a", "b", "c");
 * try {
 *     iter.advance(1);
 *     iter.next();   // "b"
 * } finally {
 *     iter.closeResource();
 * }
 * }</pre>
 *
 * @param <T> the type of elements returned by this iterator
 * @see ObjIterator
 * @see IteratorEx
 */
@SuppressWarnings("java:S6548")
@Internal
public abstract class ObjIteratorEx<T> extends ObjIterator<T> implements IteratorEx<T> {

    /**
     * Constructs an {@code ObjIteratorEx} for use by subclasses.
     */
    protected ObjIteratorEx() {
    }

    /**
     * Counts a terminal stream whose iterator will be closed even if its source throws.
     * A retryable iterator may discard buffered data on this path.
     *
     * @return the number of remaining elements
     */
    protected long countForTerminal() {
        return count();
    }

    /** Counts the remaining elements after a skipped prefix. */
    final long countForTerminal(final long skipped) {
        return countForTerminal(skipped, Long.MAX_VALUE);
    }

    /**
     * Consumes the source after deducting a prefix and caps the result for a downstream {@code takeLast}.
     * A cap of {@link Long#MAX_VALUE} requests an exact count and preserves the normal overflow checks.
     * A smaller cap limits only the reported value. The source is still consumed to completion.
     *
     * @param skipped nonnegative number of initial elements excluded from the count
     * @param cap nonnegative upper bound on the result
     * @return the remaining count, capped after subtracting the prefix
     */
    protected long countForTerminal(final long skipped, final long cap) {
        // A downstream stage has already computed its answer and only needs
        // this cursor exhausted. Do not walk a known, callback-free run again.
        if (cap == 0 && supportsFailureAtomicAdvance()) {
            final long available = remainingForCount();
            if (available >= 0 && available < Long.MAX_VALUE) {
                if (available > 0) {
                    advance(available);
                }
                return 0;
            }
        }

        // A boxed long range or primitive cycle may have more than Long.MAX_VALUE elements.
        // Apply the prefix before asking for the exact count when only the remainder can fit.
        if ((skipped > 0 || cap < Long.MAX_VALUE) && coversPrefixForCount(Long.MAX_VALUE)) {
            advance(skipped);
            if (cap < Long.MAX_VALUE && coversPrefixForCount(Long.MAX_VALUE)) {
                do {
                    advance(Long.MAX_VALUE);
                } while (coversPrefixForCount(Long.MAX_VALUE));
                countForTerminal();
                return cap;
            }
            return Math.min(cap, countForTerminal());
        }

        final long total = countForTerminal();
        return total <= skipped ? 0 : Math.min(cap, total - skipped);
    }

    // Forward only to an already selected or deferred input. The terminal count
    // still has to notify any mapFirst or skipLast between this cursor and a cycle.
    ObjIteratorEx<?> cycleCountInput() {
        return this;
    }

    // Return -1 when the caller still needs a cancellable walk of the first round.
    @SuppressWarnings("unused")
    long tryCountWithoutCaching(final long skipped, final long cap, final BigInteger wideSkip) {
        return -1;
    }

    // Only a finite cycle with a compact or already buffered period can combine
    // oversized skips without losing ordinary callbacks and cancellation checks.
    boolean canCountWideCycle() {
        return false;
    }

    // A cycle can subtract the full prefix before checking whether the remaining count fits.
    // A non-null wideSkip replaces skipped when several skips together exceed Long.MAX_VALUE.
    // Return -1 when the caller must apply the skips separately.
    final long tryCountCycleRemainder(final long skipped, final long cap, final BigInteger wideSkip) {
        return tryCountCycleRemainder(skipped, cap, wideSkip, null);
    }

    @SuppressWarnings("unused")
    long tryCountCycleRemainder(final long skipped, final long cap, final BigInteger wideSkip, final StreamBase.CycleWindow window) {
        return -1;
    }

    // The partial count may still be negative while a skipped prefix spans consecutive inputs.
    static long addCount(final long partial, final long extra, final long cap) {
        if (cap == Long.MAX_VALUE) {
            return Math.addExact(partial, extra);
        }
        return partial < 0 ? Math.min(cap, partial + extra) : partial + Math.min(cap - partial, extra);
    }

    /**
     * Whether a terminal count can assume the next {@code length} elements exist.
     * A false result also permits an unknown size. Only exact lower bounds are safe here.
     */
    boolean coversPrefixForCount(final long length) {
        return remainingForCount() >= length;
    }

    /**
     * Whether a stage that must preserve upstream callbacks can delegate its terminal count.
     * A custom iterator's count() may skip callbacks even if its next() would invoke them.
     *
     * @return {@code true} when terminal counting preserves required callbacks
     */
    protected boolean preservesCallbacksOnCount() {
        return this instanceof BufferedIterator || coversPrefixForCount(0);
    }

    /**
     * Whether a terminal count is guaranteed to fit in a long, even if its exact size is unknown.
     * A false result leaves the bound unknown. This never authorizes skipping callbacks.
     *
     * @return {@code true} when the total cannot exceed {@link Long#MAX_VALUE}
     */
    protected boolean countFitsInLong() {
        return false;
    }

    /**
     * Returns the remaining size capped at Long.MAX_VALUE, {@link StreamBase#UNBOUNDED_SIZE} for
     * an infinite source, or -1 if counting requires a walk. Only a known size allows advance(n)
     * to replace n reads without bypassing callbacks. Resolving it can consume a pending skip.
     * Once {@code hasNext()} returns true, a successful size query must preserve that next
     * element unless the traversal is cancelled. A flatMap count may read it without another probe.
     */
    long remainingForCount() {
        return -1;
    }

    // Adapters may expose the position of an input that is ready for a wide seek.
    AbstractStream.WidePosition wideSeekPosition() {
        return this instanceof AbstractStream.WidePosition position ? position : null;
    }

    // Exact size of an already selected run that can be advanced without reading
    // its values. A saturated long is only a lower bound until resolved here.
    final BigInteger seekableSize() {
        if (!supportsFailureAtomicAdvance()) {
            final AbstractStream.WidePosition position = wideSeekPosition();
            return position == null ? null : position.wideSize();
        }
        final long available = remainingForCount();
        if (available < Long.MAX_VALUE || countFitsInLong()) {
            return available < 0 ? null : BigInteger.valueOf(available);
        }
        if (this instanceof StreamBase.DirectSelection) {
            return StreamBase.directSize(this);
        }
        final AbstractStream.WidePosition position = IteratorStream.widePosition(this);
        return position == null ? null : position.wideSize();
    }

    // A group or a tail can know its count without supporting random access.
    // Only countForTerminal may consume the input using this information.
    BigInteger knownSizeForCount() {
        return seekableSize();
    }

    // Only a count operation may ask for this exact size. A finite cycle can cache
    // its first round here, preserving a retryable cursor if the final count overflows.
    // Null means the ordinary long count is sufficient or the size is unknown.
    BigInteger wideRemainingForCount() {
        return null;
    }

    // Expose the input of a plain walk so a terminal tail count can observe a close between reads.
    // Dedicated counts, including custom overrides and compact finite cycles, retain their own semantics.
    Iterator<?> inputForTailCount() {
        return null;
    }

    // Expose only a direct hasNext() delegate for concat's alias check.
    Iterator<?> inputForProbe() {
        return null;
    }

    /**
     * Consumes a callback-free input after a successful probe. The caller has already
     * used any available positioning operation to leave the final value pending.
     *
     * @return the last remaining element, which may be null
     */
    T readLastAfterProbe() {
        T value;
        do {
            value = next();
        } while (hasNext());
        return value;
    }

    // Only these cursors can share an end probe across adjacent intersperse stages.
    boolean canReadWithoutCallback() {
        return this instanceof StreamBase.DirectSelection || isPlainListCursor();
    }

    boolean isPlainListCursor() {
        return false;
    }

    // Consume only a plain JDK list cursor. A user iterator can change state, fail
    // partway through a step, or override count() without performing its reads.
    long drainPlainList() {
        return -1;
    }

    // A concatenation has confirmed its next value. Only callback-free inputs may append more than one.
    void appendNextBatch(final ArrayList<? super T> result) {
        result.add(next());
    }

    // Check only after hasNext() selects an element. A reorder can open a source,
    // run close handlers and change the visible suffix on that first probe.
    int listCapacityAfterProbe() {
        return this instanceof StreamBase.SeriesOrder<?> ? StreamBase.checkedSeriesSize(this, "list") : -1;
    }

    private static int boxedListCapacity(final Iterator<?> input) {
        if (input instanceof ObjIteratorEx<?> boxed) {
            return boxed.listCapacityAfterProbe();
        }
        return input instanceof IteratorEx<?> typed ? StreamBase.primitiveCopyCapacity(typed, "list") : -1;
    }

    private static <E> List<E> copyRemaining(final Iterator<? extends E> input) {
        // Retain the early rejection of a known oversized source. A deferred or
        // stepped primitive input may only reveal its size at the ordinary first probe.
        Stream.checkedListSize(wrappedSize(input));
        if (!input.hasNext()) {
            return new ArrayList<>();
        }

        final int size = boxedListCapacity(input);
        final List<E> result = size > 0 ? new ArrayList<>(size) : new ArrayList<>();
        do {
            result.add(input.next());
        } while (input.hasNext());
        return result;
    }

    // Discard at most limit buffered or known results. A seek may reproduce a lookahead
    // inside that run, but must not open another input or run user callbacks.
    long skipBufferedResults(@SuppressWarnings("unused") final long limit) {
        return 0;
    }

    // Called after a successful probe. Only discard values known to precede the last
    // one, which still has to pass through every pending mapLast or onLast callback.
    long skipBeforeLast(final long limit) {
        final long available = remainingForCount();
        if ((available <= 1 && available != StreamBase.UNBOUNDED_SIZE) || !supportsFailureAtomicAdvance()) {
            return 0;
        }
        final long distance = available == StreamBase.UNBOUNDED_SIZE ? limit : Math.min(limit, available - 1);
        advance(distance);
        return distance;
    }

    // Look through stages that no longer have pending work. Only an interior seek
    // or a count that drains through the original stage can bypass a last-value hook.
    ObjIteratorEx<?> seekSource(@SuppressWarnings("unused") final boolean reserveLast) {
        return cycleCountInput();
    }

    // The first read can resolve a mapFirst callback or a pending lookahead.
    // Recheck immediately, then in batches so ordinary iterators keep a simple read loop.
    final long advanceBuffered(long remaining, final long[] left, final boolean stopAfterSeek) {
        int batch = 1;
        try {
            while (remaining > 0 && hasNext()) {
                final long skipped = skipBufferedResults(remaining);
                if (skipped > 0) {
                    remaining -= skipped;
                    if (stopAfterSeek) {
                        break; // Check for a wide cycle before touching its next element.
                    }
                    continue;
                }

                next();
                remaining--;
                for (int reads = 1; reads < batch && remaining > 0; reads++) {
                    // A false probe inside the batch is final for this advance.
                    if (!hasNext()) {
                        return remaining;
                    }
                    next();
                    remaining--;
                }
                batch = Math.min(StreamBase.SCAN_CLOSED_CHECK_INTERVAL, batch * 2);
            }
            return remaining;
        } catch (final Throwable failure) {
            if (left != null) {
                left[0] = remaining;
            }
            throw failure;
        }
    }

    static long skipBufferedInput(final Iterator<?> input, final long limit) {
        if (input instanceof IteratorEx<?> ex) {
            // A concatenation cannot advance atomically across its inputs. Once its
            // current cycle can replay, stay within that run and leave the next
            // input unopened even if the requested skip ends exactly at the boundary.
            if ((ex instanceof StreamBase.UnboundedCycle || ex instanceof AbstractStream.FiniteCycleIterator<?> || ex instanceof StreamBase.PartialCycle)
                    && supportsFailureAtomicAdvance(ex)) {
                final long available = wrappedSize(ex);
                final long distance = available == StreamBase.UNBOUNDED_SIZE ? limit : Math.min(limit, available);
                if (distance > 0) {
                    ex.advance(distance);
                    return distance;
                }
                return 0;
            }
            final long skipped = tryAdvanceSeries(ex, limit);
            if (skipped >= 0) {
                return skipped;
            }
        }
        return input instanceof ObjIteratorEx<?> obj ? obj.skipBufferedResults(limit) : InternalUtil.skipBuffered(input, limit);
    }

    // A known run can be dropped without consuming the next entry. Keep ordinary reads
    // between checks so custom callbacks and failures still occur at their original positions.
    private static long advancePlain(final Iterator<?> input, final long n, final long[] left) {
        if (InternalUtil.fixedIteratorSize(input) >= 0) {
            return n - Iterators.advance(input, n);
        }

        long rest = n;
        try {
            while (rest > 0 && input.hasNext()) {
                input.next();
                rest--;
                if ((rest & 1023) == 0 && rest > 0) {
                    rest -= InternalUtil.skipBuffered(input, rest);
                }
            }
        } catch (final Throwable failure) {
            if (left != null) {
                left[0] = rest;
            }
            throw failure;
        }
        return rest;
    }

    /**
     * Consumes at most the requested prefix of a fresh cycle for a terminal count.
     * An unsupported operation must leave the iterator untouched.
     *
     * @param skipped nonnegative number of initial elements excluded from the count
     * @param limit maximum number of elements to consume after the skip
     * @return the counted prefix length, or {@code -1} if unsupported
     */
    @SuppressWarnings("unused")
    protected long tryCountCyclePrefix(final long skipped, final long limit) {
        return -1;
    }

    /**
     * Reports whether this iterator bridges or owns a cursor whose cycle-prefix optimization must
     * observe external retention via {@link #markRetained()}.
     *
     * @return {@code true} if {@link #markRetained()} propagates retention to an underlying cursor
     */
    protected boolean supportsRetainedCursor() {
        return false;
    }

    /**
     * Marks this iterator and any reachable underlying cycle cursor as retained by a caller or
     * alias, so bounded prefix counting preserves its cursor position rather than retiring it.
     */
    protected void markRetained() {
        // Default no-op; cycle cursors and cross-package bridges such as Seq.StreamSource override.
    }

    // Forward through the original cursor so pending skips and limits still adjust the count.
    // An unrestricted count on a partially read cycle may start an uncancellable replay fill.
    private static long tryCountPrimitiveCycle(final Iterator<?> input, final long skipped, final long cap, final BigInteger wideSkip) {
        if (wideSkip != null || skipped == 0 && cap == Long.MAX_VALUE) {
            return -1;
        }

        Iterator<?> selected = StreamBase.primitiveSource(input, true);
        if (selected instanceof StreamBase.LazyCursor) {
            // Resolve suppliers through the outer adapter's guarded probe, without asking for a first element.
            wrappedCoversPrefix(input, 0);
            selected = StreamBase.primitiveSource(input, true);
        }

        return selected instanceof StreamBase.PartialCycle cycle && cycle.canCountFreshPeriod() ? tryCountCycle(input, skipped, cap) : -1;
    }

    // Boxing a primitive stream must preserve its one-shot terminal cycle count. A negative
    // result leaves the original traversal untouched, including custom iterator implementations.
    static long tryCountCycle(final Iterator<?> input, final long skipped, final long cap) {
        return tryCountCycle(input, skipped, cap, false);
    }

    static long tryCountCycle(final Iterator<?> input, final long skipped, final long cap, final boolean prefix) {
        return switch (input) {
            case ObjIteratorEx<?> it -> prefix ? it.tryCountCyclePrefix(skipped, cap) : -1;
            case ByteIteratorEx it -> it.tryCountCycle(skipped, cap, prefix);
            case CharIteratorEx it -> it.tryCountCycle(skipped, cap, prefix);
            case ShortIteratorEx it -> it.tryCountCycle(skipped, cap, prefix);
            case IntIteratorEx it -> it.tryCountCycle(skipped, cap, prefix);
            case LongIteratorEx it -> it.tryCountCycle(skipped, cap, prefix);
            case FloatIteratorEx it -> it.tryCountCycle(skipped, cap, prefix);
            case DoubleIteratorEx it -> it.tryCountCycle(skipped, cap, prefix);
            // A cap for takeLast still consumes every input. A limit prefix must leave the tail untouched.
            default -> prefix || (skipped == 0 && cap == Long.MAX_VALUE) ? -1 : InternalUtil.tryCountAfterSkipping(input, skipped, cap);
        };
    }

    /**
     * Advances a range or repetition exposed as an ordinary iterator. Only callback-free
     * built-in series qualify. A saturated size still determines the exact bounded prefix.
     *
     * @param iterator the underlying stream cursor
     * @param limit maximum number of values to consume
     * @return the number consumed, or {@code -1} if unsupported
     */
    @Internal
    public static long tryAdvanceSeries(final IteratorEx<?> iterator, final long limit) {
        if (!(iterator instanceof StreamBase.DirectSelection)) {
            return -1;
        }

        final long step = Math.min(Math.max(0, limit), wrappedSize(iterator));
        if (step > 0) {
            iterator.advance(step);
        }
        return step;
    }

    static long wrappedSize(final Iterator<?> input) {
        return switch (input) {
            case ObjIteratorEx<?> it -> it.remainingForCount();
            case ByteIteratorEx it -> it.remainingForCount();
            case CharIteratorEx it -> it.remainingForCount();
            case ShortIteratorEx it -> it.remainingForCount();
            case IntIteratorEx it -> it.remainingForCount();
            case LongIteratorEx it -> it.remainingForCount();
            case FloatIteratorEx it -> it.remainingForCount();
            case DoubleIteratorEx it -> it.remainingForCount();
            default -> InternalUtil.fixedIteratorSize(input);
        };
    }

    static boolean wrappedCoversPrefix(final Iterator<?> input, final long length) {
        return switch (input) {
            case ObjIteratorEx<?> it -> it.coversPrefixForCount(length);
            case ByteIteratorEx it -> it.coversPrefixForCount(length);
            case CharIteratorEx it -> it.coversPrefixForCount(length);
            case ShortIteratorEx it -> it.coversPrefixForCount(length);
            case IntIteratorEx it -> it.coversPrefixForCount(length);
            case LongIteratorEx it -> it.coversPrefixForCount(length);
            case FloatIteratorEx it -> it.coversPrefixForCount(length);
            case DoubleIteratorEx it -> it.coversPrefixForCount(length);
            default -> InternalUtil.fixedIteratorSize(input) >= length;
        };
    }

    /**
     * Internal opt-in for bulk advancement that consumes no logical elements if it throws.
     * This describes failure recovery only; it does not imply thread safety.
     * Checking this capability may initialize a deferred iterator, without consuming logical elements.
     * Unmarked iterators are advanced element by element when exact skip progress is required.
     */
    boolean supportsFailureAtomicAdvance() {
        return canSeekWithoutTraversal();
    }

    /**
     * Opts a directly seekable source into bulk {@link #advance(long)} for stream skips.
     * A seek must have the same effect as reading and discarding up to the requested number of elements.
     * It must not omit observable callbacks, and if it fails it must leave the logical position unchanged.
     * This is a capability check only and must not move the cursor.
     *
     * @return {@code true} if a nonnegative distance can be skipped without walking the elements,
     *         or {@code false} to track progress one element at a time
     */
    protected boolean canSeekWithoutTraversal() {
        return false;
    }

    /**
     * Whether a bulk advance walks the input one element at a time. A long walk can be split into
     * batches to observe closure. An adapter can have its own advance method even for a plain input.
     */
    final boolean advancesByWalking() {
        return traversalForSplit(false) == SplitTraversal.WALK;
    }

    enum SplitTraversal {
        WALK, BULK, CYCLE
    }

    // A compact source behind skipLast can be drained before the first hasNext()
    // would allocate and fill a potentially very large lookahead queue.
    boolean tryDrainSplitTail() {
        return false;
    }

    // A split can discard the rest of a walk in batches, checking for cancellation in between.
    // Return this for a walk, null to keep a specialized bulk operation, or the wrapped cursor
    // when that cursor decides. Resolve iteratively so chains of adapters do not grow the stack.
    ObjIteratorEx<?> splitWalkSource(final boolean counting) {
        return (!counting || inputForTailCount() != null) && skipKind(this) == SKIP_BY_NEXT ? this : null;
    }

    final SplitTraversal traversalForSplit(final boolean counting) {
        ObjIteratorEx<?> current = this;
        ObjIteratorEx<?> checkpoint = this;
        long steps = 0;
        while (current != null) {
            final ObjIteratorEx<?> next = current.splitWalkSource(counting);
            if (next == current) {
                return SplitTraversal.WALK;
            }
            // A boxed primitive period can sit behind widening, a resolved skip or
            // a selected lazy cursor. Draining by Long.MAX_VALUE chunks can still
            // require billions of calls when a whole long range is repeated.
            if (next == null
                    && (current instanceof AbstractStream.WidePosition || current.canCountWideCycle() || isWidePrimitive(current.wideSeekPosition()))) {
                return SplitTraversal.CYCLE;
            }
            if (next == checkpoint) {
                return SplitTraversal.BULK; // Leave a recursive deferred source to its usual recursion guard.
            }
            steps++;
            if ((steps & (steps - 1)) == 0) {
                checkpoint = next;
            }
            current = next;
        }
        return SplitTraversal.BULK;
    }

    private static boolean isWidePrimitive(final AbstractStream.WidePosition position) {
        return position instanceof StreamBase.PartialCycle || position instanceof StreamBase.PrimitiveStep;
    }

    final ObjIteratorEx<?> wrappedWalkSource(Iterator<?> input, final boolean counting) {
        final Iterator<?> view = input;
        input = StreamBase.primitiveSource(input, true);
        if (input instanceof ObjIteratorEx<?> obj) {
            return obj;
        }
        if (input instanceof StreamBase.LazyCursor) {
            // An unresolved supplier may still choose an endless walk.
            return this;
        }
        if (input == null || InternalUtil.fixedIteratorSize(input) >= 0) {
            return null;
        }
        if (input instanceof StreamBase.PrimitiveStep step) {
            // The original input can still be a walk, including an exposed, partly read period
            // whose owner is independent of this split or tail. Keep local cancellation checks.
            final long known = step.selectedSize();
            if (known == StreamBase.UNBOUNDED_SIZE) {
                return StreamBase.primitiveSource(view, false) instanceof StreamBase.LimitCursor ? null : this;
            }
            return known >= 0 || counting && step.freshOutputSize() != null ? null : this;
        }
        // An unknown first period can itself be an endless walk. Keep cancellation
        // checks in an enclosing split until the cycle has a seekable cache.
        if (input instanceof StreamBase.RetainedCycleCursor) {
            return supportsFailureAtomicAdvance(input) || counting && input instanceof StreamBase.PartialCycle && wrappedSize(input) >= 0 ? null : this;
        }
        if (input instanceof IteratorEx<?>) {
            return skipKind(input) == SKIP_BY_NEXT && (!counting || DEFAULT_COUNTS.get(input.getClass())) ? this : null;
        }
        return counting && (input instanceof ObjIterator<?> || input instanceof ObjListIterator<?> || InternalUtil.isPlainListIterator(input)) ? null : this;
    }

    static boolean supportsFailureAtomicAdvance(final Iterator<?> iterator) {
        if (iterator instanceof final ObjIteratorEx<?> iter) {
            return iter.supportsFailureAtomicAdvance();
        } else if (iterator instanceof final CharIteratorEx iter) {
            return iter.supportsFailureAtomicAdvance();
        } else if (iterator instanceof final ByteIteratorEx iter) {
            return iter.supportsFailureAtomicAdvance();
        } else if (iterator instanceof final ShortIteratorEx iter) {
            return iter.supportsFailureAtomicAdvance();
        } else if (iterator instanceof final IntIteratorEx iter) {
            return iter.supportsFailureAtomicAdvance();
        } else if (iterator instanceof final LongIteratorEx iter) {
            return iter.supportsFailureAtomicAdvance();
        } else if (iterator instanceof final FloatIteratorEx iter) {
            return iter.supportsFailureAtomicAdvance();
        } else if (iterator instanceof final DoubleIteratorEx iter) {
            return iter.supportsFailureAtomicAdvance();
        }
        return false;
    }

    // Negative so it cannot be confused with the number of elements left after a failed skip.
    static final long END_OF_SOURCE = -1;

    /**
     * Internal: skips up to {@code n} elements, as {@link #advance(long)} does, for a caller that resumes the skip after a
     * failure ({@code Stream.step}, for the gap between two selected elements). The caller starts with a non-negative
     * {@code left[0]}. A walk that observes {@code hasNext() == false} sets {@code left[0]} to {@link #END_OF_SOURCE}
     * so the caller can stop without probing a possibly closed source. A completed skip may leave the slot untouched.
     * If this method throws, {@code left[0]} holds how many of the {@code n} elements are still to be skipped, the number of
     * elements not consumed (an element whose read failed counts as not consumed, as in {@code Seq.step}).
     *
     * <p>Callers use this method only on an iterator whose {@link #skipKind(Iterator)} is {@link #SKIP_BY_NEXT} or
     * {@link #SKIP_RESUMABLY}; an iterator with an {@code advance(n)} of its own and no override of this method
     * ({@link #SKIP_BY_OWN_ADVANCE}) is skipped by that {@code advance(n)}, as before (see
     * {@link #advanceAsBefore(IteratorEx, long, long[])}). An override reads exactly the elements that the
     * {@code advance(n)} of its class reads, only counted: it never runs a callback on an element that
     * {@code advance(n)} passes over without one.
     *
     * <p>This default serves the iterators whose {@code advance(n)} is the inherited {@code next()} loop: a
     * failure-atomic one (see {@link #supportsFailureAtomicAdvance()}) is advanced in one call, which consumed nothing
     * if it throws, so all {@code n} elements are then left; any other is read element by element through
     * {@link #hasNext()}/{@link #next()}, as that loop reads it, the elements counted down; every time the rest is a
     * positive multiple of 1024 the capability is checked again and, once the iterator has become failure-atomic, the
     * rest is skipped by one {@code advance}, as {@code skip(n)} does.
     *
     * @param n the number of elements to skip; nothing is skipped if it is zero or negative
     * @param left a one-element array reporting exhaustion or the number of elements left after a failure
     */
    // deep review 2026-11-30 (round 7, step): the walk lives here, so that its call sites are shared only by the iterator
    // classes that keep this default (map, filter, peek ...), as those of the inherited IteratorEx.advance() loop are.
    // Counted in a local, in runs up to the next re-check point, and written to left[0] only on failure or exhaustion: a field
    // written per element measured ~4x slower for step(64) over a plain iterator (round 5), and even one write of
    // left[0] per gap (read back by step) ~25% slower for step(2) over an in-memory source in a JVM running only that.
    // The kind of the iterator is not tested here: a per-gap class test measured 5-7x slower for map(..).step(2) in a
    // JVM that runs only that pipeline; the callers test their upstream once instead.
    // deep review 2026-11-30 (round 10, P18): the shape of round 8's primitive port (IntIteratorEx.advanceResumably ...):
    // each try block encloses one element, and a skip of exactly one element (step(2)) takes a path without a loop. With
    // one try block around the whole counted loop, object map(..).step(2) measured about 1.5x slower than before round 7
    // in a JVM running only that pipeline. The same elements are read, in the same order, with the same re-checks. In
    // this shape (2,000,000 elements, a JVM running only that pipeline): filter(..).step(3) 30.7 -> 4.8 ms, map(..).step(64)
    // 2.6 -> 1.8 ms, map(..).step(2) 9.6 -> 9.3 ms. (IteratorStream.limit keeps its own loop: see there.)
    void advanceResumably(final long n, final long[] left) {
        if (n <= 0) {
            return;
        }

        try {
            if (supportsFailureAtomicAdvance()) {
                advance(n);
                return;
            }
        } catch (final Throwable e) {
            left[0] = n; // Neither a failed capability check nor a failed atomic advance consumes elements.
            throw e;
        }

        if (n == 1) {
            try {
                if (hasNext()) {
                    next();
                } else {
                    left[0] = END_OF_SOURCE;
                }
            } catch (final Throwable e) {
                left[0] = 1;
                throw e;
            }

            return;
        }

        long rest = n;

        while (rest > 0) {
            final long recheckAt = (rest - 1) & ~1023L; // the largest multiple of 1024 below rest

            while (rest > recheckAt) {
                try {
                    if (!hasNext()) {
                        left[0] = END_OF_SOURCE;
                        return;
                    }

                    next();
                } catch (final Throwable e) {
                    left[0] = rest;
                    throw e;
                }

                rest--;
            }

            if (rest > 0) {
                try {
                    if (supportsFailureAtomicAdvance()) {
                        advance(rest); // consumes nothing if it throws: rest is still to be skipped
                        return;
                    }
                } catch (final Throwable e) {
                    left[0] = rest;
                    throw e;
                }
            }
        }
    }

    /**
     * Skips up to {@code n} elements as {@link #advance(long)} does and reports any observed end of input.
     * Windowed operations use this information to avoid probing an exhausted source again after a gap.
     *
     * <p>The default delegates to {@code advance(n)} and returns {@code false} because the delegate cannot
     * report whether it reached the end. Wrappers that walk a plain iterator or forward a skip to another
     * reporting iterator can return {@code true} when they observe exhaustion.
     *
     * @param n the number of elements to skip. A nonpositive value leaves the iterator unchanged.
     * @return {@code true} if the iterator reported exhaustion during the skip, or {@code false} if the skip
     *         completed or exhaustion is unknown
     */
    // deep review 2026-11-30 (round 14, H5); round 16: protected, so that an iterator of abacus-core outside this package
    // (the bridge of Seq.stream()) can tell it too. Not for use outside abacus-core.
    @Internal
    protected boolean advanceReportingEnd(final long n) {
        advance(n);
        return false;
    }

    /**
     * Internal: skips up to {@code n} elements by the {@code hasNext()}/{@code next()} loop of the inherited
     * {@link #advance(long)}, i.e. exactly as {@code advance(n)} of an iterator of kind {@link #SKIP_BY_NEXT} does, and
     * tells whether this iterator reported its end inside the skip. Only for such iterators: see
     * {@link #advanceReportingEnd(long)}.
     *
     * @param n the number of elements to skip; nothing is skipped if it is zero or negative
     * @return {@code true} if this iterator reported its end inside the skip
     */
    // deep review 2026-11-30 (round 14, H5): a method of the iterator, as the inherited loop is, rather than a loop in each
    // caller (the chunked gap skip of the parallel forEachPair/forEachTriple), so that the skip keeps call sites of its
    // own, apart from those that read the windows. The sequential forms walk in a loop of their own (measured faster
    // there).
    final boolean walkReportingEnd(final long n) {
        long rest = n;

        while (rest > 0 && hasNext()) {
            next();
            rest--;
        }

        return rest > 0;
    }

    /**
     * Internal: skips up to {@code n} elements of {@code upstream} exactly as {@code upstream.advance(n)} does, and tells
     * whether the upstream reported its end inside the skip: an upstream of kind {@link #SKIP_BY_NEXT} (whose
     * {@code advance(n)} is the inherited {@code next()} loop) by {@link #walkReportingEnd(long)}, the same calls counted,
     * any other by its {@link #advanceReportingEnd(long)}. For the stages that pass a skip on to their upstream.
     *
     * @param upstream the iterator to skip
     * @param n the number of elements to skip; nothing is skipped if it is zero or negative
     * @param upstreamKind {@code skipKind(upstream)}, looked up once by the caller
     * @return {@code true} if the upstream reported its end inside the skip; {@code false} if the skip is complete or if
     *         that is not known
     */
    // deep review 2026-11-30 (round 15)
    static boolean skipReportingEnd(final ObjIteratorEx<?> upstream, final long n, final int upstreamKind) {
        return upstreamKind == SKIP_BY_NEXT ? upstream.walkReportingEnd(n) : upstream.advanceReportingEnd(n);
    }

    // Positional splits can retry a failed prefix. A cycle and a windowed source can
    // expose more progress here than in their ordinary, non-resumable step gaps.
    boolean advanceForSplit(final long n, final long[] left, final int kind) {
        left[0] = n;

        if (this instanceof AbstractStream.CycleIterator<?> cycle) {
            cycle.advanceWithProgress(n, left);
        } else if (kind == SKIP_BY_OWN_ADVANCE) {
            return advanceReportingEnd(n);
        } else {
            advanceResumably(n, left);
        }

        return left[0] == END_OF_SOURCE;
    }

    /**
     * {@link #skipKind(Iterator)}: no class of the iterator below its {@code IteratorEx} base class ({@code ObjIteratorEx}
     * or one of the primitive {@code IntIteratorEx} ... {@code ByteIteratorEx}, if it has one) and no more
     * specific interface overrides {@code advance(long)}. Its {@code advance(n)} is the inherited {@code next()} loop. The default
     * {@code advanceResumably(long, long[])} of its base class reads the same elements.
     */
    static final int SKIP_BY_NEXT = 1;

    /**
     * {@link #skipKind(Iterator)}: the nearest class of the iterator that declares {@code advance(long)} or
     * {@code advanceResumably(long, long[])} declares {@code advanceResumably} (in this package, below
     * {@code ObjIteratorEx} or a primitive {@code IteratorEx} base class).
     */
    static final int SKIP_RESUMABLY = 2;

    /**
     * {@link #skipKind(Iterator)}: the iterator has an {@code advance(n)} of its own and no resumable one - in this package
     * (split, sliding, splitAt, cycled, combinations, the array-backed mapFirst/mapLast, a range, etc.)
     * or outside it (Dataset, Sheet, {@code Seq.stream()}, a user's class). It is skipped by its own {@code advance(n)}.
     */
    static final int SKIP_BY_OWN_ADVANCE = 3;

    // deep review 2026-11-30 (round 8, T-2): the IteratorEx base classes of this package, the object one and the seven
    // primitive ones. Each has the next() loop as its advance(n) (ObjIteratorEx inherits it from IteratorEx, the primitive
    // ones declare it) and the counted default of advanceResumably: the walk of SKIP_KINDS stops at them, and only their
    // subclasses (in this package) can skip resumably.
    private static final Class<?>[] ITERATOR_EX_BASES = { ObjIteratorEx.class, IntIteratorEx.class, LongIteratorEx.class, DoubleIteratorEx.class,
            FloatIteratorEx.class, ShortIteratorEx.class, CharIteratorEx.class, ByteIteratorEx.class };

    // A boxed primitive iterator can inherit the ordinary walk for advance but supply a custom count.
    private static final ClassValue<Boolean> DEFAULT_COUNTS = new ClassValue<>() {
        @Override
        protected Boolean computeValue(final Class<?> type) {
            try {
                final Class<?> owner = type.getMethod("count").getDeclaringClass();
                return owner == IteratorEx.class || isIteratorExBase(owner);
            } catch (final LinkageError | SecurityException | NoSuchMethodException e) {
                return false;
            }
        }
    };

    private static boolean isIteratorExBase(final Class<?> cls) {
        for (final Class<?> base : ITERATOR_EX_BASES) {
            if (cls == base) {
                return true;
            }
        }
        return false;
    }

    // deep review 2026-11-30 (round 7, step): see skipKind(Iterator). Computed once per class, by reflection.
    // deep review 2026-11-30 (round 8, T-2): one rule for the object and the primitive iterators (see ITERATOR_EX_BASES).
    private static final ClassValue<Integer> SKIP_KINDS = new ClassValue<>() {
        @Override
        protected Integer computeValue(final Class<?> type) {
            try {
                return classify(type);
            } catch (final LinkageError | SecurityException | NoSuchMethodException e) {
                // getDeclaredMethods() resolves the types in the signatures of every method of the class: a class that
                // cannot be inspected keeps its own advance(n), i.e. the behaviour before round 7.
                return SKIP_BY_OWN_ADVANCE;
            }
        }

        private Integer classify(final Class<?> type) throws NoSuchMethodException {
            final String packageName = ObjIteratorEx.class.getPackageName();

            for (Class<?> cls = type; cls != null && !isIteratorExBase(cls) && cls != Object.class; cls = cls.getSuperclass()) {
                boolean declaresAdvance = false;
                boolean declaresResumable = false;

                for (final Method method : cls.getDeclaredMethods()) {
                    if (method.isSynthetic() || Modifier.isStatic(method.getModifiers())) {
                        continue;
                    }

                    final Class<?>[] params = method.getParameterTypes();

                    if ("advance".equals(method.getName()) && params.length == 1 && params[0] == long.class) {
                        declaresAdvance = true;
                    } else if ("advanceResumably".equals(method.getName()) && params.length == 2 && params[0] == long.class && params[1] == long[].class
                            && extendsIteratorExBase(cls) && packageName.equals(cls.getPackageName())) {
                        declaresResumable = true;
                    }
                }

                if (declaresResumable) {
                    return SKIP_RESUMABLY;
                } else if (declaresAdvance) {
                    return SKIP_BY_OWN_ADVANCE;
                }
            }

            // A subinterface of IteratorEx can override the default advance without leaving a declaration
            // in the class hierarchy. Calling next() instead would run callbacks its bulk skip bypasses.
            if (IteratorEx.class.isAssignableFrom(type)) {
                final Class<?> provider = type.getMethod("advance", long.class).getDeclaringClass();

                if (provider.isInterface() && provider != IteratorEx.class) {
                    return SKIP_BY_OWN_ADVANCE;
                }
            }

            return SKIP_BY_NEXT;
        }

        private boolean extendsIteratorExBase(final Class<?> cls) {
            for (final Class<?> base : ITERATOR_EX_BASES) {
                if (base.isAssignableFrom(cls)) {
                    return true;
                }
            }

            return false;
        }
    };

    /**
     * Returns how an iterator is skipped by a caller that resumes an interrupted skip ({@code step} of the object and the
     * primitive streams, and the stages that pass a skip on to their upstream): {@link #SKIP_BY_NEXT},
     * {@link #SKIP_RESUMABLY} or {@link #SKIP_BY_OWN_ADVANCE}. The classification is cached by iterator class.
     * A widening conversion also consults the source to preserve a custom bulk advance. The caller can reuse
     * this result for every gap. Failure atomicity is a separate runtime capability, reported by
     * {@link #supportsFailureAtomicAdvance()}.
     *
     * @param iterator the iterator to classify
     * @return the kind of skip
     */
    // deep review 2026-11-30 (round 7, step)
    static int skipKind(final Iterator<?> iterator) {
        // A widening stage only changes the value returned by next(). A custom non-resumable
        // advance must still receive the whole gap in one call, even across multiple conversions.
        if (iterator instanceof Widening widened) {
            return skipKind(widened.input()) == SKIP_BY_OWN_ADVANCE ? SKIP_BY_OWN_ADVANCE : SKIP_RESUMABLY;
        }

        return SKIP_KINDS.get(iterator.getClass());
    }

    interface Widening extends StreamBase.SelectedInput {
        IteratorEx<?> input();

        @Override
        default Iterator<?> selectedInput() {
            return input();
        }
    }

    /**
     * Skips {@code n} elements with one call to the iterator's own {@code advance(n)}. If that call fails,
     * a failure-atomic iterator has all {@code n} elements left and an opaque advance counts as complete.
     * A wrapped object cycle can report its precise first-round progress to a resumable adapter.
     *
     * @param iterator the iterator to skip
     * @param n the number of elements to skip
     * @param left a one-element array that receives, if this method throws, the number of elements still to be skipped
     */
    // deep review 2026-11-30 (round 7, step)
    static void advanceAsBefore(final IteratorEx<?> iterator, final long n, final long[] left) {
        if (iterator instanceof AbstractStream.CycleIterator<?> cycle) {
            cycle.advanceWithProgress(n, left);
            return;
        }

        boolean failureAtomic = true; // A failed capability check occurs before any advance.

        try {
            failureAtomic = supportsFailureAtomicAdvance(iterator);
            iterator.advance(n);
        } catch (final Throwable e) {
            left[0] = failureAtomic ? n : 0;
            throw e;
        }
    }

    // An object stream can wrap any of the primitive iterators. Keep the skip progress and end signal
    // across that boundary. Use only for these base classes and their subclasses that have a resumable
    // implementation or inherit the default walk. A custom advance alone needs the separate bulk path.
    static void forwardResumableAdvance(final IteratorEx<?> iterator, final long n, final long[] left) {
        switch (iterator) {
            case ObjIteratorEx<?> it -> it.advanceResumably(n, left);
            case ByteIteratorEx it -> it.advanceResumably(n, left);
            case CharIteratorEx it -> it.advanceResumably(n, left);
            case ShortIteratorEx it -> it.advanceResumably(n, left);
            case IntIteratorEx it -> it.advanceResumably(n, left);
            case LongIteratorEx it -> it.advanceResumably(n, left);
            case FloatIteratorEx it -> it.advanceResumably(n, left);
            case DoubleIteratorEx it -> it.advanceResumably(n, left);
            default -> throw new AssertionError(iterator.getClass());
        }
    }

    // A primitive adapter can discover exhaustion while skipping a gap. Preserve that observation
    // when control returns to an object stage. The caller reuses one slot across successive gaps.
    private static boolean skipWrapped(final IteratorEx<?> input, final long n, final int kind, final long[] left) {
        if (input instanceof ObjIteratorEx<?> obj) {
            return skipReportingEnd(obj, n, kind);
        }
        if (kind == SKIP_BY_OWN_ADVANCE) {
            input.advance(n);
            return false;
        }
        if (kind == SKIP_BY_NEXT) {
            long remaining = n;
            while (remaining > 0 && input.hasNext()) {
                input.next();
                remaining--;
            }
            return remaining > 0;
        }

        left[0] = 0;
        forwardResumableAdvance(input, n, left);
        return left[0] == END_OF_SOURCE;
    }

    // Primitive adapters must skip in boxed form. Unboxing a skipped null would throw
    // after the source had already advanced, leaving the retry one element out of step.
    static void advanceBoxedResumably(final Iterator<?> iterator, final long n, final long[] left) {
        if (n <= 0) {
            return;
        }

        if (iterator instanceof IteratorEx<?> extended) {
            if (skipKind(extended) == SKIP_BY_OWN_ADVANCE) {
                advanceAsBefore(extended, n, left);
                return;
            } else if (extended instanceof ObjIteratorEx<?> obj) {
                obj.advanceResumably(n, left);
                return;
            }
        }

        long remaining = n;

        try {
            while (remaining > 0 && iterator.hasNext()) {
                iterator.next();
                remaining--;
            }

            if (remaining > 0) {
                left[0] = END_OF_SOURCE;
            }
        } catch (final Throwable e) {
            left[0] = remaining;
            throw e;
        }
    }

    /**
     * Returns the shared empty iterator.
     * {@link #hasNext()} always returns {@code false}, and {@link #next()} always
     * throws {@link NoSuchElementException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIteratorEx<String> iter = ObjIteratorEx.empty();
     * iter.hasNext();   // false
     * }</pre>
     *
     * @param <T> the element type
     * @return the empty {@code ObjIteratorEx}
     */
    @SuppressWarnings({ "java:S1845", "SameReturnValue" })
    public static <T> ObjIteratorEx<T> empty() {
        return BufferedIterator.EMPTY;
    }

    /**
     * Returns an iterator over the array in index order.
     * The iterator reads directly from the array, so changes to unread elements are visible.
     *
     * <p>Passing {@code (String) null} supplies one {@code null} element.
     * Passing {@code (String[]) null} gives an empty iterator.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] values = {"a", "b", "c"};
     * ObjIteratorEx<String> iter = ObjIteratorEx.of(values);
     * iter.count();   // 3
     * }</pre>
     *
     * @param <T> the element type
     * @param a the source array, which may be {@code null}
     * @return an iterator over the array, or an empty iterator if {@code a} is {@code null} or empty
     */
    @SafeVarargs
    public static <T> ObjIteratorEx<T> of(final T... a) {
        return a == null ? empty() : of(a, 0, a.length);
    }

    /**
     * Returns an iterator over the array from {@code fromIndex} inclusive to {@code toIndex} exclusive.
     * The iterator reads directly from the array, so changes to unread elements are visible.
     * A {@code null} array has length zero for range checks.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] values = {"a", "b", "c"};
     * ObjIteratorEx<String> iter = ObjIteratorEx.of(values, 1, 3);
     * iter.next();   // "b"
     * }</pre>
     *
     * @param <T> the element type
     * @param a the source array, which may be {@code null}
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return an iterator over the range, or an empty iterator if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex},
     *         or {@code toIndex} exceeds the array length
     */
    public static <T> ObjIteratorEx<T> of(final T[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        N.checkFromToIndex(fromIndex, toIndex, N.len(a));

        if (fromIndex == toIndex) {
            return empty();
        }

        final class ArrayBufferedIterator extends BufferedIterator<T> {
            private T[] arr;
            private int cursor;
            private final int endIndex;

            ArrayBufferedIterator(final T[] array, final int startIndex, final int endIndex) {
                super(endIndex - startIndex);
                arr = array;
                cursor = startIndex;
                this.endIndex = endIndex;
            }

            @Override
            public boolean hasNext() {
                if (cursor < endIndex) {
                    return true;
                }

                // Release the array once exhaustion is observed here rather than with a check on every element in
                // next(): this iterator backs every array-backed stream, so the per-element check was a hot-path cost.
                // (The bulk operations below release it themselves.)
                arr = null;
                return false;
            }

            @Override
            public T next() throws NoSuchElementException {
                if (cursor >= endIndex) {
                    arr = null;
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return arr[cursor++];
            }

            @Override
            long remainingForCount() {
                return hasNext() ? endIndex - cursor : 0;
            }

            @Override
            boolean canReadWithoutCallback() {
                return true;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                cursor = n < endIndex - cursor ? cursor + (int) n : endIndex;

                if (cursor == endIndex) {
                    arr = null;
                }
            }

            // deep review 2026-11-30 (round 7, step): advance(n) is a cursor move that cannot fail; called directly, without
            // the capability check of the default (one virtual call per gap less for step(n) over an array).
            @Override
            void advanceResumably(final long n, final long[] left) {
                advance(n);
            }

            @Override
            public long count() {
                final long ret = endIndex - cursor;
                cursor = endIndex;
                arr = null;
                return ret;
            }

            @Override
            public Object[] toArray() {
                if (cursor >= endIndex) {
                    arr = null; // exhausted by next() alone: release the array here too, as count() does
                    return N.EMPTY_OBJECT_ARRAY;
                }

                final Object[] ret = Arrays.copyOfRange(arr, cursor, endIndex, Object[].class);
                cursor = endIndex;
                arr = null;
                return ret;
            }

            /**
             * {@inheritDoc}
             *
             * @throws NullPointerException if {@code a} is {@code null}
             * @throws ArrayStoreException if an element cannot be stored in the component type of {@code a}
             */
            @Override
            public <A> A[] toArray(final A[] a) throws NullPointerException, ArrayStoreException {
                N.requireNonNull(a, cs.a);

                final int len = endIndex - cursor;

                if (len <= 0) {
                    arr = null;

                    if (a.length > 0) {
                        a[0] = null;
                    }

                    return a;
                }

                final A[] ret;

                if (a.length < len) {
                    ret = Arrays.copyOfRange(arr, cursor, endIndex, (Class<? extends A[]>) a.getClass());
                } else {
                    N.copy(arr, cursor, a, 0, len);

                    if (a.length > len) {
                        a[len] = null;
                    }

                    ret = a;
                }

                cursor = endIndex;
                arr = null;

                return ret;
            }

            @Override
            void appendNextBatch(final ArrayList<? super T> result) {
                ArrayStream.appendRange(result, arr, cursor, endIndex);
                cursor = endIndex;
                arr = null;
            }

            @Override
            public List<T> toList() {
                if (cursor >= endIndex) {
                    arr = null;
                    return new ArrayList<>(0);
                }

                final List<T> ret = N.toList(arr, cursor, endIndex);
                cursor = endIndex;
                arr = null;
                return ret;
            }
        }

        return new ArrayBufferedIterator(a, fromIndex, toIndex);
    }

    /**
     * Returns an iterator over the supplied {@link Collection}. The collection must
     * remain unchanged until traversal begins. For a nonempty collection, the source
     * iterator is obtained immediately except for the repeated lists described below.
     *
     * <p>For a list from {@link java.util.Collections#nCopies(int, Object)} or an immutable
     * view sharing its storage, the iterator records the repeated reference and count.
     * Direct array and list conversions throw {@link IllegalStateException} if more than
     * {@code Integer.MAX_VALUE - 8} elements remain.</p>
     *
     * <p>For an exact {@link ArrayList} or a list returned by {@link Arrays#asList(Object[])},
     * {@link #count()} can consume the remainder in constant time. Apart from the
     * {@link Collection#isEmpty()} check, the factory defers querying the collection size
     * until an operation such as {@link #toArray()} or {@link #toList()} needs it.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("a", "b", "c");
     * ObjIteratorEx<String> iter = ObjIteratorEx.of(list);
     * long count = iter.count();   // count is 3
     * }</pre>
     *
     * @param <T> the element type
     * @param c the source collection, which may be {@code null}
     * @return an iterator over the elements, or an empty iterator if {@code c} is {@code null} or empty
     * @see #of(Iterable)
     */
    public static <T> ObjIteratorEx<T> of(final Collection<? extends T> c) {
        // An empty collection allocates neither its iterator nor the wrapper below (review 2026-11-27); the collection must
        // not change before the returned iterator is used.
        if (N.isEmpty(c)) {
            return empty();
        }

        return ofNonEmpty(c);
    }

    // Stream factories already checked the size or emptiness. Some collection views scan their source to do so.
    static <T> ObjIteratorEx<T> ofNonEmpty(final Collection<? extends T> c) {
        final List<? extends T> copies = InternalUtil.copiesList(c);
        if (copies != null) {
            return new Stream.RepeatIterator<>(copies.get(0), copies.size(), true);
        }

        return ofCollectionIterator(c);
    }

    // Primitive factories handle nCopies before opening the general, possibly callback-driven iterator.
    static <T> ObjIteratorEx<T> ofCollectionIterator(final Collection<? extends T> c) {
        final Iterator<? extends T> iter = c.iterator();

        if (iter == ObjIterator.empty() || iter == ObjListIterator.empty() || iter == BufferedIterator.EMPTY) {
            return empty();
        }

        return new CollectionBufferedIterator<>(c, iter);
    }

    // Joins can keep the bulk copy of exact JDK array-backed lists. Custom iterators
    // need a cancellation check during materialization, even if the list reports a size.
    static boolean canCopyListForJoin(final ObjIteratorEx<?> source) {
        return source instanceof CollectionBufferedIterator<?> input && input.arrayCopyable;
    }

    private static final class CollectionBufferedIterator<T> extends BufferedIterator<T> {
        private static final int UNRESOLVED = -1;
        private static final Class<?> ARRAYS_AS_LIST_CLASS = Arrays.asList().getClass();

        private Iterator<? extends T> iter;
        private long[] endProbe;
        // The collection's iterator when it holds a resource (IteratorEx or AutoCloseable). `iter` is released as soon as it
        // is exhausted, so closeResource() closes this reference instead: an exhausted resource iterator is still closed,
        // as in r156 (review 2026-11-27).
        private Iterator<? extends T> closeable;
        // deep review 2026-11-30 G19: the collection's size is only a hint (for max() and for the capacity of the list that
        // toArray()/toList() drain into), so size() is called when the hint is first needed instead of when this iterator
        // is created. size() is O(n) for ConcurrentLinkedQueue/Deque, ConcurrentSkipListSet, the sub-views of a
        // TreeSet/TreeMap and filtered views: taking it up front made Stream.of(c).first() or Stream.of(c).limit(k) linear in
        // the size of c (and ran a filtered view's predicate over every element before the first one was delivered).
        // The collection is released together with `iter`; `consumed` then stands in for a hint that was never asked for.
        private Collection<? extends T> source;
        private int sizeHint = UNRESOLVED;
        private int consumed; // the number of elements taken from `iter` so far (saturating)
        // deep review 2026-12-04 G19: while no element has been taken from the source, toArray()/toArray(A[]) of a
        // java.util.ArrayList or an Arrays.asList(..) list, and toList() of an ArrayList, copy it with its own toArray()
        // (one array copy; new ArrayList<>(arrayList) keeps that array) instead of draining its iterator element by element
        // into a list that toArray() then copies again: Stream.of(list).toList()/toArray()/sorted() 3-11x faster, toArray()
        // allocating half. Exactly those classes, so that no subclass's iterator() or toArray() is bypassed. Not toList()
        // of an Arrays.asList(..) list: new ArrayList<>(it) copies twice, which allocates more than the drain for up to
        // 1024 elements.
        private final boolean arrayCopyable;
        private final boolean listCopyable;

        CollectionBufferedIterator(final Collection<? extends T> source, final Iterator<? extends T> iter) {
            super(0); // max() is overridden: it reports the lazily taken size hint
            this.source = source;
            this.iter = iter;
            this.closeable = iter instanceof IteratorEx<?> || iter instanceof AutoCloseable ? iter : null;
            this.listCopyable = source.getClass() == ArrayList.class;
            this.arrayCopyable = listCopyable || source.getClass() == ARRAYS_AS_LIST_CLASS;
        }

        // Also takes the first step of the element-by-element drain through `iter` (the element is dropped: the copy holds
        // it), so that an ArrayList modified since its iterator was created fails with ConcurrentModificationException,
        // or reads as empty once its iterator reports no element, exactly as the drain does (then the drain is used).
        private boolean copyWhole(final boolean copyable, final Iterator<? extends T> it) {
            if (copyable && consumed == 0 && it.hasNext()) {
                it.next();
                return true;
            }

            return false;
        }

        /**
         * Returns the size of the source collection, taken when this method (or a bulk operation that sizes its result
         * from it) is first called. If the iterator was exhausted or closed before that, it is the number of elements
         * this iterator delivered.
         *
         * @return the source-size hint; not decremented as the iterator is consumed
         */
        @Override
        public int max() {
            return sizeHint();
        }

        private int sizeHint() {
            int hint = sizeHint;

            if (hint == UNRESOLVED) {
                final Collection<? extends T> c = source;
                hint = c == null ? consumed : Math.max(0, c.size());
                sizeHint = hint;
            }

            return hint;
        }

        private int remainingHint() {
            return Math.max(0, sizeHint() - consumed);
        }

        private void addConsumed(final long n) {
            // A compact iterator can still have Long.MAX_VALUE values after a partial read.
            consumed += (int) Math.min(Integer.MAX_VALUE - consumed, n);
        }

        private void release() {
            iter = null;
            source = null;
        }

        @Override
        public boolean hasNext() {
            final Iterator<? extends T> it = iter;
            if (it == null) {
                return false;
            }

            if (it.hasNext()) {
                return true;
            }

            release();
            return false;
        }

        @Override
        public T next() throws NoSuchElementException {
            final Iterator<? extends T> it = iter;
            if (it == null) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            try {
                final T next = it.next();
                if (consumed != Integer.MAX_VALUE) {
                    consumed++;
                }
                return next;
            } catch (final NoSuchElementException e) {
                release();
                throw e;
            }
        }

        @Override
        ObjIteratorEx<?> splitWalkSource(final boolean counting) {
            return counting && arrayCopyable ? null : wrappedWalkSource(iter, counting);
        }

        @Override
        boolean isPlainListCursor() {
            return iter == null || InternalUtil.isPlainListIterator(iter);
        }

        @Override
        T readLastAfterProbe() {
            if (!arrayCopyable) {
                return super.readLastAfterProbe();
            }

            // Only exact ArrayList and Arrays.asList instances have a private iterator
            // and trusted indexed reads. Take the normal first step to detect a structural
            // change, even when a retained cursor has already consumed part of the list.
            iter.next();
            final List<? extends T> list = (List<? extends T>) source;
            final T last = list.getLast();
            consumed = list.size();
            release();
            return last;
        }

        @Override
        long drainPlainList() {
            return canReadWithoutCallback() ? count() : -1;
        }

        @Override
        long remainingForCount() {
            return iter == null ? 0 : InternalUtil.fixedIteratorSize(iter);
        }

        @Override
        long skipBufferedResults(final long limit) {
            final long skipped = skipBufferedInput(iter, limit);
            addConsumed(skipped);
            return skipped;
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            final Iterator<? extends T> it = iter;
            return it == null || InternalUtil.fixedIteratorSize(it) >= 0 || ObjIteratorEx.supportsFailureAtomicAdvance(it);
        }

        @Override
        public void advance(final long n) {
            if (n <= 0) {
                return;
            }

            final Iterator<? extends T> it = iter;
            if (it == null) {
                return;
            }

            if (it instanceof final IteratorEx<?> iterEx) {
                final long skipped = Math.min(n, remainingHint());
                iterEx.advance(n);
                addConsumed(skipped);
            } else {
                advanceCollection(it, n, null);
            }
        }

        private void advanceCollection(final Iterator<?> it, final long n, final long[] left) {
            long rest = n - skipBufferedResults(n);
            try {
                while (rest > 0 && it.hasNext()) {
                    it.next();
                    if (consumed != Integer.MAX_VALUE) {
                        consumed++;
                    }
                    rest--;
                    if ((rest & 1023) == 0 && rest > 0) {
                        rest -= skipBufferedResults(rest);
                    }
                }
            } catch (final Throwable failure) {
                if (left != null) {
                    left[0] = rest;
                }
                throw failure;
            }

            if (rest > 0) {
                if (left != null) {
                    left[0] = END_OF_SOURCE;
                }
                release();
            }
        }

        @Override
        protected boolean advanceReportingEnd(final long n) {
            if (n <= 0) {
                return false;
            }
            if (!(iter instanceof IteratorEx<?> input)) {
                advance(n);
                return iter == null;
            }

            final long skipped = Math.min(n, remainingHint());
            if (endProbe == null) {
                endProbe = new long[1];
            }
            if (skipWrapped(input, n, skipKind(input), endProbe)) {
                release();
                return true;
            }
            addConsumed(skipped);
            return false;
        }

        @Override
        void advanceResumably(final long n, final long[] left) {
            final Iterator<? extends T> it = iter;

            if (it == null || n <= 0) {
                return;
            } else if (it instanceof final IteratorEx<?> iterEx) {
                final int kind = skipKind(iterEx);
                if (kind == SKIP_BY_NEXT) {
                    super.advanceResumably(n, left);
                } else if (kind == SKIP_RESUMABLY) {
                    left[0] = n; // A failed size lookup has not consumed any elements.
                    final long skipped = Math.min(n, remainingHint());
                    try {
                        forwardResumableAdvance(iterEx, n, left);
                    } catch (final Throwable e) {
                        addConsumed(Math.min(skipped, n - left[0]));
                        throw e;
                    }

                    addConsumed(skipped);
                    if (left[0] == END_OF_SOURCE) {
                        release();
                    }
                } else {
                    advanceAsBefore(this, n, left);
                }

                return;
            }

            advanceCollection(it, n, left);
        }

        @Override
        public long count() {
            final Iterator<? extends T> it = iter;
            if (it == null) {
                return 0;
            }

            final long result;
            if (arrayCopyable) {
                // Only the two exact JDK list classes have a trusted size and a private, callback-free cursor.
                // Take the same first step as a drain to preserve ArrayList's fail-fast behavior.
                if (it.hasNext()) {
                    it.next();
                    result = source.size() - consumed;
                } else {
                    result = 0;
                }
            } else if (it instanceof final IteratorEx<?> iterEx) {
                result = iterEx.count();
            } else if (it instanceof final ObjIterator<?> objIter) {
                result = objIter.count();
            } else if (it instanceof final ObjListIterator<?> objListIter) {
                result = objListIter.count();
            } else {
                long cnt = 0;
                while (it.hasNext()) {
                    it.next();
                    cnt++;
                }
                result = cnt;
            }

            addConsumed(result);
            release();
            return result;
        }

        @Override
        public Object[] toArray() {
            final Iterator<? extends T> it = iter;
            if (it == null) {
                return N.EMPTY_OBJECT_ARRAY;
            }

            final Object[] result;
            if (copyWhole(arrayCopyable, it)) {
                result = source.toArray();
            } else if (it instanceof final ObjIterator<?> objIter) {
                result = objIter.toArray();
            } else if (it instanceof final ObjListIterator<?> objListIter) {
                result = objListIter.toArray();
            } else {
                result = drainToList(it).toArray();
            }

            addConsumed(result.length);
            release();
            return result;
        }

        @Override
        public <A> A[] toArray(final A[] a) {
            N.requireNonNull(a, cs.a);

            final Iterator<? extends T> it = iter;
            if (it == null) {
                if (a.length > 0) {
                    a[0] = null;
                }

                return a;
            }

            final A[] result;
            if (copyWhole(arrayCopyable, it)) {
                final Collection<? extends T> c = source;
                sizeHint(); // the number of elements copied into `a` is not known afterwards
                release(); // first, as on the drain path below: a copy that fails (ArrayStoreException) has used up the source
                return c.toArray(a);
            } else if (it instanceof final ObjIterator<?> objIter) {
                sizeHint(); // the number of elements copied into `a` is not known afterwards
                result = objIter.toArray(a);
            } else if (it instanceof final ObjListIterator<?> objListIter) {
                sizeHint();
                result = objListIter.toArray(a);
            } else {
                final List<T> list = drainToList(it);
                addConsumed(list.size());
                release();
                return list.toArray(a);
            }

            release();
            return result;
        }

        @Override
        public List<T> toList() {
            final Iterator<? extends T> it = iter;
            if (it == null) {
                return new ArrayList<>(0);
            }

            final List<T> result;
            if (copyWhole(listCopyable, it)) {
                result = new ArrayList<>(source);
            } else if (it instanceof final ObjIterator<? extends T> objIter) {
                result = (List<T>) objIter.toList();
            } else if (it instanceof final ObjListIterator<? extends T> objListIter) {
                result = (List<T>) objListIter.toList();
            } else {
                result = drainToList(it);
            }

            addConsumed(result.size());
            release();
            return result;
        }

        private List<T> drainToList(final Iterator<? extends T> it) {
            final int remainingHint = remainingHint();
            // Only trust the exact array-backed list classes. Subclasses and immutable
            // views can delegate size() to a source that overestimates the remainder.
            final int initialCapacity = arrayCopyable ? remainingHint : Math.min(remainingHint, 1024);
            final List<T> list = new ArrayList<>(initialCapacity);

            while (it.hasNext()) {
                list.add(it.next());
            }

            return list;
        }

        @Override
        public void closeResource() {
            final Iterator<? extends T> it = closeable;

            if (it != null) {
                closeable = null;
                release();
                ObjIteratorEx.closeResource(it);
            }
        }
    }

    /**
     * Returns a stream iterator that shares the supplied iterator's cursor.
     * An existing {@code ObjIteratorEx} is returned unchanged. Otherwise the adapter
     * forwards resource cleanup to the source if it implements {@link IteratorEx}
     * or {@link AutoCloseable}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("a", "b", "c").iterator();
     * ObjIteratorEx<String> iterEx = ObjIteratorEx.of(iter);
     * }</pre>
     *
     * @param <T> the element type
     * @param iterator the iterator to adapt, which may be {@code null}
     * @return an {@code ObjIteratorEx} over the same source, or an empty iterator if {@code iterator} is {@code null}
     */
    public static <T> ObjIteratorEx<T> of(final Iterator<? extends T> iterator) {
        if (iterator == null || iterator == ObjIterator.empty() || iterator == ObjListIterator.empty()) {
            return empty();
        } else if (iterator instanceof ObjIteratorEx) {
            return ((ObjIteratorEx<T>) iterator);
        } else if (iterator instanceof StreamBase.PrimitiveSeries<?> series) {
            return new Stream.BoxedSeries<>((StreamBase.PrimitiveSeries<? extends T>) series);
        } else if (iterator instanceof StreamBase.PrimitiveOrder ordered) {
            // Both views share a position and a no-op closeResource(). Reusing the
            // original cursor also keeps its wide counts and checked array copies.
            return (ObjIteratorEx<T>) ordered.order();
        }

        final IteratorEx<? extends T> iterEx = iterator instanceof IteratorEx ? (IteratorEx<? extends T>) iterator : null;
        // deep review 2026-11-30 (round 7, step): see advanceResumably below (looked up here, once, and only for an IteratorEx)
        final int iterExKind = iterEx == null ? 0 : skipKind(iterEx);
        final ObjIterator<? extends T> objIter = iterator instanceof ObjIterator ? (ObjIterator<? extends T>) iterator : null;
        final ObjListIterator<? extends T> objListIter = iterator instanceof ObjListIterator ? (ObjListIterator<? extends T>) iterator : null;

        return new ObjIteratorEx<>() {
            private long[] endProbe;

            @Override
            public boolean hasNext() {
                return iterator.hasNext();
            }

            @Override
            public T next() throws NoSuchElementException {
                return iterator.next();
            }

            @Override
            Iterator<?> inputForTailCount() {
                // These exact JDK cursors cannot call the owner. Keep their ordinary count loop simple.
                return iterEx == null && objIter == null && objListIter == null && !InternalUtil.isPlainListIterator(iterator) ? iterator : null;
            }

            @Override
            boolean isPlainListCursor() {
                return InternalUtil.isPlainListIterator(iterator);
            }

            @Override
            Iterator<?> inputForProbe() {
                return iterator;
            }

            @Override
            long drainPlainList() {
                return canReadWithoutCallback() ? Iterators.count(iterator) : -1;
            }

            @Override
            ObjIteratorEx<?> splitWalkSource(final boolean counting) {
                return wrappedWalkSource(iterator, counting);
            }

            @Override
            int listCapacityAfterProbe() {
                return boxedListCapacity(iterator);
            }

            @Override
            long remainingForCount() {
                return wrappedSize(iterator);
            }

            @Override
            long skipBufferedResults(final long limit) {
                return skipBufferedInput(iterator, limit);
            }

            @Override
            AbstractStream.WidePosition wideSeekPosition() {
                return StreamBase.primitiveWidePosition(iterator);
            }

            @Override
            BigInteger wideRemainingForCount() {
                return StreamBase.primitiveWideCount(iterator);
            }

            // Boxing alone keeps the primitive cursor private. An iterator handed out
            // from the boxed view must preserve the same replay position as the original.
            @Override
            protected boolean supportsRetainedCursor() {
                return iterator instanceof StreamBase.RetainedCycleCursor || iterator instanceof StreamBase.BoundCursor || iterator instanceof Widening;
            }

            @Override
            protected void markRetained() {
                // A boxed skip or limit can hide the cycle several links upstream.
                IteratorStream.markCycleRetained(iterator);
            }

            @Override
            long tryCountWithoutCaching(final long skipped, final long cap, final BigInteger wideSkip) {
                return tryCountPrimitiveCycle(iterator, skipped, cap, wideSkip);
            }

            @Override
            boolean canCountWideCycle() {
                return iterator instanceof StreamBase.PartialCycle && wrappedSize(iterator) >= 0;
            }

            @Override
            long tryCountCycleRemainder(final long skipped, final long cap, final BigInteger wideSkip, final StreamBase.CycleWindow window) {
                return iterator instanceof StreamBase.PartialCycle cycle ? cycle.tryCountCycleRemainder(skipped, cap, wideSkip, window) : -1;
            }

            @Override
            protected long tryCountCyclePrefix(final long skipped, final long limit) {
                return tryCountCycle(iterator, skipped, limit, true);
            }

            @Override
            protected long countForTerminal() {
                final long result = tryCountCycle(iterator, 0, Long.MAX_VALUE);
                return result < 0 ? count() : result;
            }

            @Override
            protected long countForTerminal(final long skipped, final long cap) {
                final long result = tryCountCycle(iterator, skipped, cap);
                return result < 0 ? super.countForTerminal(skipped, cap) : result;
            }

            @Override
            boolean coversPrefixForCount(final long length) {
                return wrappedCoversPrefix(iterator, length);
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return iterEx == null ? InternalUtil.fixedIteratorSize(iterator) >= 0 : ObjIteratorEx.supportsFailureAtomicAdvance(iterator);
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                if (iterEx != null) {
                    iterEx.advance(n);
                } else {
                    // deep review 2026-11-30 (round 7, step): the loop of the inherited IteratorEx.advance(n), in this class
                    // (hasNext()/next() bound statically): with the shared default reached through super.advance(n),
                    // split(100).step(10) over a plain iterator (which skips through this method) measured 2-2.8x slower
                    // in a JVM running many stream shapes once step(..) stopped calling it for map/filter/plain upstreams.
                    skipPlain(n);
                }
            }

            // deep review 2026-11-30 (round 14, H5): the loop of advance(n) over a plain iterator, shared with
            // advanceReportingEnd(n): it returns how many of the n elements it could not skip. With a second copy of the
            // loop in advanceReportingEnd(n), forEachPair(3000, ..) over Stream.of(iterator) measured 1.65x slower than
            // r169; with this one about as fast (0.97x), and skip(n)/step(n)/split(..).step(n) are unchanged.
            private long skipPlain(final long n) {
                if (objIter != null && n >= 1024) {
                    return advancePlain(iterator, n, null);
                }
                if (InternalUtil.fixedIteratorSize(iterator) >= 0) {
                    return n - Iterators.advance(iterator, n);
                }

                long rest = n;

                while (rest > 0 && hasNext()) {
                    next();
                    rest--;
                }

                return rest;
            }

            // deep review 2026-11-30 (round 7, step): outside a known batch, the skipped elements are
            // counted in this wrapper's own loop, with no re-check: its hasNext()/next() calls are bound statically (this
            // anonymous class has no subclass), so the loop sees only the wrapped iterator classes, as advance(n) does
            // (the shared default walk costs two megamorphic calls per element; a loop over iterator.hasNext()/next()
            // directly measured 2-3x slower than this one for step(64) in a JVM running many stream shapes). A wrapped
            // IteratorEx whose advance(n) is the next() loop takes the default. Preserve a specialized skip when available.
            @Override
            void advanceResumably(final long n, final long[] left) {
                if (n <= 0) {
                    return;
                }

                if (iterEx != null) {
                    if (iterExKind == SKIP_BY_NEXT) {
                        super.advanceResumably(n, left);
                    } else if (iterExKind == SKIP_RESUMABLY) {
                        forwardResumableAdvance(iterEx, n, left);
                    } else {
                        advanceAsBefore(this, n, left);
                    }

                    return;
                }

                if (objIter != null && n >= 1024) {
                    if (advancePlain(iterator, n, left) > 0) {
                        left[0] = END_OF_SOURCE;
                    }
                    return;
                }
                if (InternalUtil.fixedIteratorSize(iterator) >= 0) {
                    if (Iterators.advance(iterator, n) < n) {
                        left[0] = END_OF_SOURCE;
                    }
                    return;
                }

                long rest = n;

                try {
                    while (rest > 0 && hasNext()) {
                        next();
                        rest--;
                    }

                    if (rest > 0) {
                        left[0] = END_OF_SOURCE;
                    }
                } catch (final Throwable e) {
                    left[0] = rest;
                    throw e;
                }
            }

            @Override
            protected boolean advanceReportingEnd(final long n) {
                if (n <= 0) {
                    return false;
                }
                if (iterEx == null || iterExKind == SKIP_BY_NEXT) {
                    return skipPlain(n) > 0;
                }

                if (endProbe == null) {
                    endProbe = new long[1];
                }
                return skipWrapped(iterEx, n, iterExKind, endProbe);
            }

            @Override
            public long count() {
                if (iterEx != null) {
                    return iterEx.count();
                } else if (objIter != null) {
                    return objIter.count();
                } else if (objListIter != null) {
                    return objListIter.count();
                } else {
                    return super.count();
                }
            }

            @Override
            public Object[] toArray() {
                if (objIter != null) {
                    return objIter.toArray();
                } else if (objListIter != null) {
                    return objListIter.toArray();
                }

                return super.toArray();
            }

            @Override
            public <A> A[] toArray(final A[] a) {
                if (objIter != null) {
                    return objIter.toArray(a);
                } else if (objListIter != null) {
                    return objListIter.toArray(a);
                }

                return super.toArray(a);
            }

            @Override
            public List<T> toList() {
                if (objIter != null) {
                    return (List<T>) objIter.toList();
                } else if (objListIter != null) {
                    return (List<T>) objListIter.toList();
                }

                if (iterEx != null) {
                    return copyRemaining(iterator);
                }

                Stream.checkedListSize(wrappedSize(iterator));
                return super.toList();
            }

            @Override
            public void closeResource() {
                ObjIteratorEx.closeResource(iterator);
            }
        };
    }

    /**
     * Returns an iterator over the supplied {@link Iterable}.
     * The source iterator is obtained immediately.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterable<String> iterable = Arrays.asList("a", "b", "c");
     * ObjIteratorEx<String> iter = ObjIteratorEx.of(iterable);
     * iter.toList();
     * }</pre>
     *
     * @param <T> the element type
     * @param iterable the source iterable, which may be {@code null}
     * @return an iterator over the elements, or an empty iterator if {@code iterable} is {@code null}
     * @see #of(Collection)
     */
    public static <T> ObjIteratorEx<T> of(final Iterable<? extends T> iterable) {
        return iterable == null ? ObjIteratorEx.empty() : of(iterable.iterator());
    }

    /**
     * Defers creation of the source iterator until the first traversal or capability check.
     * The supplier is invoked at most once. Neither {@link #advance(long)} with a nonpositive
     * argument nor {@link #closeResource()} before initialization invokes it.
     * A {@code null} result fails initialization with {@link IllegalStateException}.
     * {@link ObjIterator#defer(Supplier)} treats a {@code null} result as an empty iterator.
     *
     * <p>Resource cleanup applies to supplied iterators that implement {@link IteratorEx}
     * or {@link AutoCloseable}. If a Java stream supplies an ordinary iterator, retain
     * and close the original stream.</p>
     *
     * <p>If {@link #closeResource()} runs during initialization, the initializing call
     * closes the supplied iterator as soon as the supplier returns. The deferred iterator
     * then reports no elements. A close failure propagates from the initializing call.
     * The deferred iterator closes its source at most once.</p>
     *
     * <p>Returning this iterator or accessing it during initialization throws
     * {@link IllegalStateException}. Later traversals rethrow the original initialization
     * failure, including a checked exception or error. If the supplier catches a recursive
     * access failure and then throws, the later failure is suppressed on the first one.
     * A {@link VirtualMachineError} or {@link ThreadDeath} takes precedence instead,
     * with the recursive access failure suppressed on it.</p>
     *
     * <p>If the supplier catches a recursive access failure and returns a different iterator,
     * that iterator is rejected and closed once if it implements {@link IteratorEx} or
     * {@link AutoCloseable}. The failure is visible before cleanup, which runs outside the
     * initialization lock. Cleanup failures are suppressed on the cached failure, except that
     * {@code ThreadDeath} and {@code VirtualMachineError} propagate from the initializing call
     * with the cached failure suppressed on them. Later calls still see the cached failure.</p>
     *
     * <p>Adjacent deferred iterators are resolved iteratively. A cycle through these iterators
     * or their fallback iterators throws {@link IllegalStateException}. Other adapters can
     * hide cycles, so a supplier must not return a pipeline derived from its own result.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIteratorEx<String> iter = ObjIteratorEx.defer(() -> List.of("a", "b").iterator());
     * try {
     *     iter.advance(0);   // leaves the supplier untouched
     *     iter.next();       // invokes the supplier and returns "a"
     * } finally {
     *     iter.closeResource();
     * }
     * }</pre>
     *
     * @param <T> the element type
     * @param iteratorSupplier the supplier of the source iterator
     * @return a lazily initialized {@code ObjIteratorEx}
     * @throws IllegalArgumentException if {@code iteratorSupplier} is {@code null}
     */
    public static <T> ObjIteratorEx<T> defer(final Supplier<? extends Iterator<? extends T>> iteratorSupplier) throws IllegalArgumentException {
        return deferEx(iteratorSupplier);
    }

    /**
     * Creates the deferred iterator of {@link #defer(Supplier)}, typed as {@link DeferredIterator} so that its creator
     * can {@link DeferredIterator#stop() stop} it, as {@code Stream.defer} does when the deferred stream is closed.
     *
     * @param <T> the type of elements
     * @param iteratorSupplier the supplier that provides the iterator
     * @return a deferred iterator
     * @throws IllegalArgumentException if {@code iteratorSupplier} is {@code null}.
     */
    // deep review 2026-11-30 (round 5, S-12)
    static <T> DeferredIterator<T> deferEx(final Supplier<? extends Iterator<? extends T>> iteratorSupplier) throws IllegalArgumentException {
        N.checkArgNotNull(iteratorSupplier, cs.iteratorSupplier);

        // Capture only this clearable holder, not the factory itself in a synthetic final field.
        final Holder<Supplier<? extends Iterator<? extends T>>> supplierHolder = Holder.of(iteratorSupplier);

        return new DeferredIterator<>() {
            private Iterator<? extends T> iter = null;
            private volatile boolean isInitialized = false;
            // deep review 2026-11-30 (round 5, S-12): true only while this iterator is initialized without a failure and
            // not stopped, so that hasNext() - the per-element path - needs this one volatile read for all three
            // conditions (it used to read isInitialized and the cached failure through init()). Written under
            // supplierHolder, as `stopped` is; `stopped` is read only after `ready`, so a read of `ready` that follows
            // stop()'s volatile write also sees `stopped`.
            private volatile boolean ready = false;
            private boolean stopped = false;
            private boolean isInitializing = false;
            private boolean closedWhileInitializing = false;
            private boolean resourceClosed = false;
            private Throwable initializationFailure = null;
            // deep review 2026-11-30 (round 7, step): for advanceResumably - 0 until it first runs, then the skipKind of the
            // supplied IteratorEx.
            private int suppliedKind = 0;
            private long[] endProbe;

            @Override
            public Iterator<? extends T> selectedInput() {
                return isInitialized ? iter : null;
            }

            @Override
            public Iterator<? extends T> open(final boolean next, final long n, final long[] left) {
                if (!ready) {
                    // A value reported before stop() may still be fetched by next().
                    // Other operations stop before opening or rethrowing a cached failure.
                    if (!next && stopped) {
                        return null;
                    }
                    if (left != null) {
                        left[0] = n; // A failing initialization has consumed none of the requested prefix.
                    }
                    init();
                }
                return iter;
            }

            private Iterator<? extends T> input(final boolean next, final long n, final long[] left) {
                final Iterator<? extends T> current = open(next, n, left);
                return current instanceof DeferredIterator<?> ? DeferredInput.resolve(current, next, n, left) : current;
            }

            @Override
            public boolean hasNext() {
                final Iterator<? extends T> current = input(false, 0, null);
                return current != null && current.hasNext();
            }

            @Override
            public T next() throws NoSuchElementException {
                return input(true, 0, null).next();
            }

            @Override
            ObjIteratorEx<?> splitWalkSource(final boolean counting) {
                return wrappedWalkSource(input(false, 0, null), counting);
            }

            @Override
            int listCapacityAfterProbe() {
                return boxedListCapacity(input(false, 0, null));
            }

            @Override
            long remainingForCount() {
                final Iterator<? extends T> current = input(false, 0, null);
                return current == null ? 0 : wrappedSize(current);
            }

            @Override
            long skipBufferedResults(final long limit) {
                if (!ready) {
                    return 0; // A request for buffered values must never open a deferred source.
                }
                final Iterator<? extends T> current = iter;
                return current instanceof DeferredIterator<?> ? 0 : skipBufferedInput(current, limit);
            }

            @Override
            boolean coversPrefixForCount(final long length) {
                final Iterator<? extends T> current = input(false, 0, null);
                return current == null ? length == 0 : wrappedCoversPrefix(current, length);
            }

            @Override
            protected boolean preservesCallbacksOnCount() {
                final Iterator<? extends T> current = input(false, 0, null);
                if (current == null) {
                    return true;
                }
                return current instanceof ObjIteratorEx<?> obj ? obj.preservesCallbacksOnCount() : wrappedCoversPrefix(current, 0);
            }

            @Override
            ObjIteratorEx<?> cycleCountInput() {
                final Iterator<? extends T> current = input(false, 0, null);
                return current == null ? ObjIteratorEx.empty() : current instanceof ObjIteratorEx<?> obj ? obj : this;
            }

            @Override
            AbstractStream.WidePosition wideSeekPosition() {
                final Iterator<?> current = input(false, 0, null);
                return current instanceof ObjIteratorEx<?> obj ? obj.wideSeekPosition() : StreamBase.primitiveWidePosition(current);
            }

            @Override
            BigInteger wideRemainingForCount() {
                final Iterator<?> current = input(false, 0, null);
                return current instanceof ObjIteratorEx<?> obj ? obj.wideRemainingForCount() : StreamBase.primitiveWideCount(current);
            }

            @Override
            long tryCountWithoutCaching(final long skipped, final long cap, final BigInteger wideSkip) {
                final Iterator<? extends T> current = input(false, 0, null);
                if (current instanceof ObjIteratorEx<?> obj) {
                    return obj.tryCountWithoutCaching(skipped, cap, wideSkip);
                }
                return current == null ? 0 : tryCountPrimitiveCycle(current, skipped, cap, wideSkip);
            }

            @Override
            boolean canCountWideCycle() {
                final Iterator<? extends T> current = input(false, 0, null);
                return current instanceof ObjIteratorEx<?> obj ? obj.canCountWideCycle()
                        : current instanceof StreamBase.PartialCycle && wrappedSize(current) >= 0;
            }

            @Override
            long tryCountCycleRemainder(final long skipped, final long cap, final BigInteger wideSkip, final StreamBase.CycleWindow window) {
                final Iterator<? extends T> current = input(false, 0, null);
                if (current instanceof ObjIteratorEx<?> obj) {
                    return obj.tryCountCycleRemainder(skipped, cap, wideSkip, window);
                }
                return current instanceof StreamBase.PartialCycle cycle ? cycle.tryCountCycleRemainder(skipped, cap, wideSkip, window) : -1;
            }

            @Override
            protected boolean countFitsInLong() {
                final Iterator<? extends T> current = input(false, 0, null);
                if (current == null) {
                    return true;
                }
                return current instanceof ObjIteratorEx<?> obj && obj.countFitsInLong();
            }

            @Override
            protected long tryCountCyclePrefix(final long skipped, final long limit) {
                final Iterator<? extends T> current = input(false, 0, null);
                return current == null ? 0 : tryCountCycle(current, skipped, limit, true);
            }

            @Override
            protected long countForTerminal() {
                final Iterator<? extends T> current = input(false, 0, null);
                if (current == null) {
                    return 0;
                }
                if (current instanceof ObjIteratorEx<?> obj) {
                    return obj.countForTerminal();
                }
                final long result = tryCountCycle(current, 0, Long.MAX_VALUE);
                return result < 0 ? count() : result;
            }

            @Override
            protected long countForTerminal(final long skipped, final long cap) {
                final Iterator<? extends T> current = input(false, 0, null);
                if (current == null) {
                    return 0;
                }
                if (current instanceof ObjIteratorEx<?> obj) {
                    return obj.countForTerminal(skipped, cap);
                }
                final long result = tryCountCycle(current, skipped, cap);
                return result < 0 ? super.countForTerminal(skipped, cap) : result;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                // deep review 2026-12-04 G19 (CROSS from G20): a stopped iterator skips nothing (see advance(n)), so its skip
                // cannot fail. Checked before init(), as in hasNext(): a stage that asks before it skips (skip(n), step(n)
                // ...) invoked the supplier after the stop, or rethrew its cached failure, where hasNext() reports the end.
                final Iterator<? extends T> current = input(false, 0, null);
                if (current == null) {
                    return true;
                }

                return current instanceof IteratorEx<?> ? ObjIteratorEx.supportsFailureAtomicAdvance(current) : InternalUtil.fixedIteratorSize(current) >= 0;
            }

            @Override
            public void advance(final long n) {
                final Iterator<? extends T> current = n <= 0 ? null : input(false, 0, null);
                if (current == null) {
                    return;
                }

                if (current instanceof IteratorEx<?> iterEx) {
                    iterEx.advance(n);
                } else {
                    advancePlain(current, n, null);
                }
            }

            @Override
            protected boolean advanceReportingEnd(final long n) {
                final Iterator<? extends T> current = n <= 0 ? null : input(false, 0, null);
                if (current == null) {
                    return false;
                }

                if (!(current instanceof IteratorEx<?> iterEx)) {
                    return advancePlain(current, n, null) > 0;
                }

                if (suppliedKind == 0) {
                    suppliedKind = skipKind(iterEx);
                }
                if (endProbe == null) {
                    endProbe = new long[1];
                }
                return skipWrapped(iterEx, n, suppliedKind, endProbe);
            }

            // deep review 2026-11-30 (round 7, step): as advance(n), which hands the skip to the supplied iterator: the
            // resumable skip of a supplied ObjIteratorEx (Stream.defer supplies a stream's iterator), a counting loop in
            // this class over a plain iterator, and the own advance(n) of an IteratorEx that has one and no resumable one,
            // as before (see advanceResumably).
            @Override
            void advanceResumably(final long n, final long[] left) {
                final Iterator<? extends T> current = n <= 0 ? null : input(false, n, left);
                if (current == null) {
                    return;
                }

                if (current instanceof IteratorEx<?> iterEx) {
                    if (suppliedKind == 0) {
                        suppliedKind = skipKind(iterEx); // looked up once
                    }

                    if (suppliedKind == SKIP_BY_OWN_ADVANCE) {
                        advanceAsBefore(iterEx, n, left);
                    } else if (suppliedKind == SKIP_RESUMABLY) {
                        forwardResumableAdvance(iterEx, n, left);
                    } else {
                        super.advanceResumably(n, left);
                    }
                } else if (advancePlain(current, n, left) > 0) {
                    left[0] = END_OF_SOURCE;
                }
            }

            @Override
            public long count() {
                final Iterator<? extends T> current = input(false, 0, null);
                if (current == null) {
                    return 0;
                }

                if (current instanceof IteratorEx<?> iterEx) {
                    return iterEx.count();
                } else if (current instanceof ObjIterator<?> objIter) {
                    return objIter.count();
                } else if (current instanceof final ObjListIterator<?> objListIter) {
                    return objListIter.count();
                } else {
                    long ret = 0;

                    while (current.hasNext()) {
                        current.next();
                        ret++;
                    }

                    return ret;
                }
            }

            @Override
            public Object[] toArray() {
                final Iterator<? extends T> current = input(false, 0, null);
                if (current == null) {
                    return N.EMPTY_OBJECT_ARRAY;
                }

                if (current instanceof ObjIterator<?> objIter) {
                    return objIter.toArray();
                } else if (current instanceof final ObjListIterator<?> objListIter) {
                    return objListIter.toArray();
                }

                return copyRemaining(current).toArray();
            }

            @Override
            public <A> A[] toArray(final A[] a) {
                N.requireNonNull(a, cs.a);

                final Iterator<? extends T> current = input(false, 0, null);
                if (current == null) {
                    return ObjIteratorEx.empty().toArray(a);
                }

                if (current instanceof ObjIterator<?> objIter) {
                    return objIter.toArray(a);
                } else if (current instanceof final ObjListIterator<?> objListIter) {
                    return objListIter.toArray(a);
                }

                return copyRemaining(current).toArray(a);
            }

            @Override
            public List<T> toList() {
                final Iterator<? extends T> current = input(false, 0, null);
                if (current == null) {
                    return new ArrayList<>();
                }

                if (current instanceof ObjIterator<? extends T> objIter) {
                    return (List<T>) objIter.toList();
                } else if (current instanceof final ObjListIterator<? extends T> objListIter) {
                    return (List<T>) objListIter.toList();
                }

                return copyRemaining(current);
            }

            @Override
            public void stop() {
                synchronized (supplierHolder) {
                    stopped = true;
                    ready = false;
                    StreamBase.LazyCursor.STOPS.incrementAndGet();
                }
            }

            @Override
            public void closeResource() {
                ObjIteratorEx.closeResource(DeferredInput.claim(this));
            }

            @Override
            public Iterator<? extends T> takeForClose() {
                // Initialization owns a resource that arrives after this close. Otherwise
                // claim each cursor once before invoking the underlying close outside the lock.
                synchronized (supplierHolder) {
                    if (isInitializing) {
                        closedWhileInitializing = true;
                        return null;
                    }
                    if (!isInitialized || resourceClosed || iter == null) {
                        return null;
                    }
                    resourceClosed = true;
                    return iter;
                }
            }

            /**
             * Initializes the supplied iterator once and rethrows a cached initialization failure.
             *
             * @throws IllegalStateException if the iterator supplier returned {@code null} or this iterator, or accessed this
             *         iterator during initialization
             * @throws RuntimeException if the supplier throws during initialization; the cached failure is rethrown (a
             *         checked exception the supplier threw without declaring it is cached and rethrown as it is)
             * @throws Error if initialization cached an error, or closing a rejected iterator throws {@link ThreadDeath}
             *         or {@link VirtualMachineError}
             */
            @SuppressWarnings("removal")
            private void init() throws IllegalStateException, RuntimeException, Error {
                Iterator<? extends T> rejected = null;
                Iterator<? extends T> closeAfterInit = null;
                Iterator<? extends T> opened = null;

                if (!isInitialized) {
                    synchronized (this) {
                        if (!isInitialized) {
                            // Same guards as ObjIterator.defer: a supplier that uses this iterator (re-enters init on the
                            // same thread - the lock is reentrant) or returns it recursed until StackOverflowError.
                            if (isInitializing) {
                                if (initializationFailure == null) {
                                    initializationFailure = new IllegalStateException("Recursive initialization of deferred iterator");
                                }

                                throw (IllegalStateException) initializationFailure;
                            }

                            synchronized (supplierHolder) {
                                isInitializing = true;
                            }

                            try {
                                iter = supplierHolder.value().get();

                                if (iter == null) {
                                    throw new IllegalStateException("Iterator supplier returned null");
                                }

                                if (iter == this) {
                                    throw new IllegalStateException("Iterator supplier returned the deferred iterator itself");
                                }
                                if (StreamBase.SelectedInput.circular(this, iter)) {
                                    iter = null; // The caller still owns the circular input.
                                    throw new IllegalStateException("Recursive deferred iterator chain");
                                }
                                if (retained) {
                                    IteratorStream.markCycleRetained(iter);
                                }
                            } catch (final Throwable e) { // review 2026-11-26: also cache a sneaky checked exception; catching only RuntimeException|Error left iter == null with no cached failure, so a 2nd call threw NPE
                                if (initializationFailure == null) {
                                    initializationFailure = e;
                                } else if (e != initializationFailure) {
                                    // The supplier caught the recursive-access failure and then failed otherwise (review
                                    // 2026-11-27): the first failure stays the cached one, with the later one suppressed on
                                    // it - except a fatal error, which is never buried: it is cached and thrown instead, with
                                    // the earlier failure suppressed on it.
                                    if (e instanceof VirtualMachineError || e instanceof ThreadDeath) {
                                        try {
                                            StreamBase.addSuppressedIfDistinct(e, initializationFailure);
                                        } catch (final Throwable ignored) { //NOSONAR
                                            // Recording context must not replace the fatal error, even if it runs out of memory.
                                        }

                                        initializationFailure = e;
                                    } else {
                                        StreamBase.addSuppressedIfDistinct(initializationFailure, e);
                                    }
                                }
                            } finally {
                                supplierHolder.setValue(null);

                                synchronized (supplierHolder) {
                                    if (initializationFailure != null) {
                                        // Detach ownership before publishing failure. Only this initializing call closes
                                        // the rejected resource; reentrant or concurrent calls must not close it again.
                                        rejected = iter;
                                        iter = null;
                                    } else if (closedWhileInitializing) {
                                        resourceClosed = true;
                                        closeAfterInit = iter;
                                        // BufferedIterator.EMPTY, not a field of this class: a static EMPTY here initialized from
                                        // BufferedIterator.EMPTY would read null when BufferedIterator is initialized first.
                                        iter = BufferedIterator.EMPTY;
                                    } else {
                                        opened = iter;
                                    }

                                    isInitializing = false;
                                    isInitialized = true;
                                    ready = initializationFailure == null && !stopped;
                                }
                            }
                        }
                    }
                }

                // Re-check retained after volatile isInitialized publication to pair with markCycleRetained's selectedInput() read.
                if (retained && opened != null) {
                    IteratorStream.markCycleRetained(opened);
                }

                if (closeAfterInit != null) {
                    ObjIteratorEx.closeResource(closeAfterInit);
                }

                if (rejected != null && rejected != this) {
                    // A close callback may wait for another thread to access this iterator. Publish the failed state
                    // and release the initialization lock first, so that access can finish without waiting for cleanup.
                    try {
                        ObjIteratorEx.closeResource(rejected);
                    } catch (final ThreadDeath | VirtualMachineError closeFailure) {
                        // A rejected iterator exists only after the recursive-access IllegalStateException,
                        // so this fatal error is never the cached failure itself.
                        try {
                            StreamBase.addSuppressedIfDistinct(closeFailure, initializationFailure);
                        } catch (final Throwable ignored) { //NOSONAR
                            // Recording context must not replace the fatal error, even if it runs out of memory.
                        }

                        throw closeFailure;
                    } catch (final Throwable closeFailure) {
                        StreamBase.addSuppressedIfDistinct(initializationFailure, closeFailure);
                    }
                }

                if (initializationFailure != null) {
                    // review 2026-11-26: rethrow the cached failure as it is, including a sneaky checked exception.
                    throw StreamBase.rethrowCachedFailure(initializationFailure);
                }
            }
        };
    }

    /**
     * Releases the resources held by the given object, if it is closeable.
     * If {@code iterator} implements {@link IteratorEx}, its {@link IteratorEx#closeResource()} method is
     * invoked; otherwise, if it implements {@link AutoCloseable}, its {@code close()} method is invoked.
     * Anything else (including {@code null}) is ignored.
     *
     * @param iterator the object whose resources should be released; may be {@code null}
     * @throws RuntimeException if the iterator's close operation fails; checked exceptions from
     *         {@link AutoCloseable#close()} are converted to unchecked exceptions
     */
    static void closeResource(final Object iterator) throws RuntimeException {
        if (iterator instanceof IteratorEx) {
            ((IteratorEx<?>) iterator).closeResource();
        } else if (iterator instanceof AutoCloseable) {
            try {
                ((AutoCloseable) iterator).close();
            } catch (Exception e) {
                throw StreamBase.toRuntimeException(e);
            }
        }
    }

    /**
     * Releases resources held by this iterator. The default implementation does nothing.
     * Subclasses that own resources should override this method. Discard the iterator
     * after cleanup, even if it still permits reads.
     *
     * @see IteratorEx#closeResource()
     */
    @Override
    public void closeResource() {
        // Do nothing.
    }

    // Construct wrappers only for values that are returned. Primitive implementations supply
    // unboxed reads so indexing and dropping elements never has to box the source value.
    abstract static class IndexedIterator<I extends IteratorEx<?>, R> extends ObjIteratorEx<R> implements AbstractStream.PrefixPosition {
        final I input;
        private long index;
        private boolean ended;

        IndexedIterator(final I input) {
            this.input = input;
        }

        abstract R read();

        // A nested read or skip can claim the final position while the source is producing
        // this value. Assign its index only when the read has succeeded.
        final long commitIndex() {
            if (index < 0) {
                throw new ArithmeticException("Index exceeds Long.MAX_VALUE");
            }
            return index++;
        }

        abstract void discard();

        @Override
        public final boolean hasNext() {
            if (!ended && !input.hasNext()) {
                ended = true;
            }

            return !ended;
        }

        @Override
        public final R next() {
            if (ended) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }
            if (index < 0) {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
                throw new ArithmeticException("Index exceeds Long.MAX_VALUE");
            }

            return read();
        }

        @Override
        final long remainingForCount() {
            return ended ? 0 : wrappedSize(input);
        }

        @Override
        final boolean coversPrefixForCount(final long length) {
            return !ended && wrappedCoversPrefix(input, length);
        }

        @Override
        protected final boolean preservesCallbacksOnCount() {
            return ended || (input instanceof ObjIteratorEx<?> obj ? obj.preservesCallbacksOnCount() : wrappedCoversPrefix(input, 0));
        }

        @Override
        final Iterator<?> inputForTailCount() {
            if (ended || preservesCallbacksOnCount()) {
                return null;
            }
            if (input instanceof ObjIteratorEx<?> obj) {
                final Iterator<?> raw = obj.inputForTailCount();
                return raw != null ? raw : input;
            }
            return input;
        }

        @Override
        protected final boolean countFitsInLong() {
            return ended || (input instanceof ObjIteratorEx<?> it && it.countFitsInLong());
        }

        @Override
        protected final long tryCountCyclePrefix(final long skipped, final long limit) {
            if (ended || limit == 0) {
                return 0;
            }
            // A prefix that could ask for an unrepresentable index still needs the ordinary checks.
            if (index < 0 || skipped > Long.MAX_VALUE - index || limit - 1 > Long.MAX_VALUE - index - skipped) {
                return -1;
            }

            final long result = tryCountCycle(input, skipped, limit, true);
            if (result >= 0) {
                // Advance index by all consumed elements; signed overflow (total == Long.MAX_VALUE + 1)
                // intentionally wraps to Long.MIN_VALUE as the negative overflow sentinel.
                index = (index + skipped) + result;
            }
            return result;
        }

        @Override
        final int listCapacityAfterProbe() {
            return boxedListCapacity(input);
        }

        @Override
        public final List<R> toList() {
            return copyRemaining(this);
        }

        @Override
        protected final long countForTerminal() {
            return countForTerminal(0, Long.MAX_VALUE);
        }

        @Override
        protected final long countForTerminal(final long skipped, final long cap) {
            if (ended) {
                return 0;
            }
            if (input instanceof ObjIteratorEx<?> it && it.preservesCallbacksOnCount()) {
                return it.countForTerminal(skipped, cap);
            }

            final long result = tryCountCycle(input, skipped, cap);
            if (result >= 0) {
                return result;
            }

            // The bounded default calls countForTerminal() to count the remaining source.
            return skipped == 0 && cap == Long.MAX_VALUE ? count() : super.countForTerminal(skipped, cap);
        }

        @Override
        public final long count() {
            // A manual cursor can be resumed after an error. A failed count() on an unknown
            // source cannot report partial progress, so record every successful read here.
            long total = 0;
            while (remainingForCount() < 0) {
                for (int i = 0; i < StreamBase.SCAN_CLOSED_CHECK_INTERVAL; i++) {
                    if (!hasNext()) {
                        return total;
                    }
                    discard();
                    if (index >= 0) {
                        index++;
                    }
                    total = Math.incrementExact(total);
                }
            }

            if (!ended) {
                final long remaining = input.count();
                ended = true;
                total = Math.addExact(total, remaining);
            }
            return total;
        }

        @Override
        final boolean supportsFailureAtomicAdvance() {
            return ended || ObjIteratorEx.supportsFailureAtomicAdvance(input);
        }

        // A buffered skip can replace a sequence of reads only through the last
        // representable index. Commit exactly the positions consumed by the input.
        @Override
        final long skipBufferedResults(final long limit) {
            if (ended || index < 0 || limit <= 0) {
                return 0;
            }
            final long skipped = skipBufferedInput(input, Math.min(limit, readablePrefix()));
            index += skipped;
            return skipped;
        }

        private long readablePrefix() {
            return index == 0 ? Long.MAX_VALUE : Long.MAX_VALUE - index + 1;
        }

        // A read must fail before consuming the first unrepresentable index. An inner
        // indexed cursor may reach that boundary sooner, even if this index starts at zero.
        @Override
        public final BigInteger wideSize(final boolean reserveLast) {
            if (ended) {
                return BigInteger.ZERO;
            }
            if (!reserveLast || index < 0) {
                return null;
            }

            final long capacity = readablePrefix();
            if (input instanceof ObjIteratorEx<?> source) {
                final BigInteger size = AbstractStream.positionSize(source, true);
                if (size != null) {
                    return size.min(BigInteger.valueOf(capacity));
                }
                return IteratorStream.canSeekUnbounded(source) ? BigInteger.valueOf(capacity) : null;
            }
            if (!supportsFailureAtomicAdvance()) {
                return null;
            }
            final long available = remainingForCount();
            if (available == StreamBase.UNBOUNDED_SIZE) {
                return BigInteger.valueOf(capacity);
            }
            return available < 0 ? null : BigInteger.valueOf(Math.min(capacity, available));
        }

        @Override
        public final void advanceKnown(final BigInteger count, final boolean reserveLast) {
            final long distance = count.longValueExact();
            if (reserveLast && input instanceof ObjIteratorEx<?> source) {
                AbstractStream.advancePosition(source, count, true);
                index += distance;
            } else {
                advance(distance);
            }
        }

        @Override
        public final void advance(final long n) {
            advance(n, null);
        }

        @Override
        protected final boolean advanceReportingEnd(final long n) {
            return advance(n, null);
        }

        @Override
        final void advanceResumably(final long n, final long[] left) {
            advance(n, left);
        }

        private boolean advance(long n, final long[] left) {
            try {
                while (n > 0) {
                    if (ended) {
                        break;
                    }
                    if (supportsFailureAtomicAdvance()) {
                        input.advance(n);
                        // All valid positions and distances are nonnegative. Once the sum
                        // becomes negative, preserve that overflow marker on every later skip.
                        if (index >= 0) {
                            index += n;
                        }
                        return false;
                    }

                    // A cycle can become bulk-skippable after its first round.
                    final long checkpoint = (n - 1) & ~(StreamBase.SCAN_CLOSED_CHECK_INTERVAL - 1L);
                    while (n > checkpoint && hasNext()) {
                        discard();
                        if (index >= 0) {
                            index++;
                        }
                        n--;
                    }
                }
                if (n > 0 && left != null) {
                    left[0] = END_OF_SOURCE;
                }
                return n > 0;
            } catch (final Throwable failure) {
                if (left != null) {
                    left[0] = n;
                }
                throw failure;
            }
        }
    }

    // Resolve adjacent deferred inputs iteratively. An intermediate stream can be stopped
    // independently, so the result of a read must not permanently bypass any wrapper.
    interface DeferredInput<I extends Iterator<?>> extends StreamBase.LazyCursor {
        // Only next() can use an already reported value after a stop. A resumable skip
        // passes its remaining length so a failed open can report zero progress.
        I open(boolean next, long n, long[] left);

        @Override
        default Iterator<?> openForRead(final boolean next) {
            return open(next, 0, null);
        }

        I takeForClose();

        void stop();

        @SuppressWarnings("unchecked")
        static <I extends Iterator<?>> I resolve(final I first, final boolean next, final long n, final long[] left) {
            Iterator<?> current = first;
            Iterator<?> checkpoint = first;
            int steps = 0;

            do {
                current = ((DeferredInput<?>) current).open(next, n, left);
                if (current == checkpoint) {
                    throw new IllegalStateException("Recursive deferred iterator chain");
                }
                // Checkpoint at powers of two without invoking any supplier twice.
                steps++;
                if ((steps & (steps - 1)) == 0) {
                    checkpoint = current;
                }
            } while (current != null && current.getClass() == first.getClass());

            // The same concrete adapter preserves the element type at each step.
            return (I) current;
        }

        @SuppressWarnings("unchecked")
        static <I extends Iterator<?>> I claim(final DeferredInput<I> first) {
            Iterator<?> current = first.takeForClose();
            // A repeated claim returns null, including when the chain has a cycle.
            while (current instanceof DeferredInput<?> deferred && current.getClass() == first.getClass()) {
                current = deferred.takeForClose();
            }
            return (I) current;
        }
    }

    /**
     * The iterator that {@link #defer(Supplier)} creates, as its creator inside this package gets it from
     * {@link #deferEx(Supplier)}: it can additionally be {@link #stop() stopped}.
     *
     * @param <T> the type of elements returned by this iterator
     */
    // deep review 2026-11-30 (round 5, S-12)
    abstract static class DeferredIterator<T> extends ObjIteratorEx<T> implements DeferredInput<Iterator<? extends T>>, StreamBase.RetainedCycleCursor {
        volatile boolean retained;

        @Override
        public void markRetained() {
            retained = true;
        }

        /**
         * Makes this iterator report no further elements from now on - {@link #hasNext()} returns {@code false}, and
         * the bulk reads ({@code advance}, {@code count}, {@code toArray}, {@code toList}) find nothing - whatever the
         * supplied iterator still holds, without invoking the supplier if it has not been invoked yet and without
         * rethrowing a cached failure of the supplier (neither does the internal check whether this iterator skips
         * failure-atomically: a stopped iterator skips nothing). Nothing is closed, and {@link #next()} is deliberately not
         * affected: an element that {@code hasNext()} reported before the stop is still returned. The stop may come
         * from another thread than the one that traverses this iterator.
         */
        @Override
        public abstract void stop();
    }

    /**
     * An {@link ObjIteratorEx} backed by an in-memory source (such as an array or collection) or a
     * read-ahead buffer, used for example by {@code Stream.buffered(Iterator)} to avoid wrapping an
     * already-buffered iterator in an extra background queue.
     *
     * <p>The {@link #max()} value records the configured buffer capacity or initial source-size hint;
     * it is not a strict upper bound on total elements yielded, because queue-backed or concurrently
     * modified sources may yield more or fewer elements than {@link #max()}.
     *
     * @param <T> the type of elements returned by this iterator
     */
    abstract static class BufferedIterator<T> extends ObjIteratorEx<T> {
        /**
         * A shared empty {@link BufferedIterator} instance whose {@link #max()} reports {@code 0}.
         * {@link #hasNext()} always returns {@code false} and {@link #next()} throws
         * {@link NoSuchElementException}.
         */
        @SuppressWarnings({ "java:S1845", "rawtypes" })
        public static final BufferedIterator EMPTY = new BufferedIterator<>(0) {
            @Override
            boolean canReadWithoutCallback() {
                return true;
            }

            @Override
            public boolean hasNext() {
                return false;
            }

            @Override
            public Object next() throws NoSuchElementException {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            @Override
            long remainingForCount() {
                return 0;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                // Do nothing.
            }

            @Override
            public long count() {
                return 0;
            }

            @Override
            public Object[] toArray() {
                return N.EMPTY_OBJECT_ARRAY;
            }

            @Override
            public <A> A[] toArray(final A[] a) throws NullPointerException {
                N.requireNonNull(a, cs.a);

                if (a.length > 0) {
                    a[0] = null;
                }

                return a;
            }

            @Override
            public List<Object> toList() {
                return new ArrayList<>(0);
            }
        };

        private final int bufferSize;

        /**
         * Constructs a BufferedIterator with the given buffer capacity or initial source-size hint.
         *
         * @param bufferSize the configured buffer capacity or initial source-size hint (see {@link #max()})
         */
        BufferedIterator(final int bufferSize) {
            this.bufferSize = bufferSize;
        }

        /**
         * Returns an empty BufferedIterator instance with no elements.
         * This iterator has no elements and all terminal operations return immediately.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * BufferedIterator<String> iter = BufferedIterator.empty();
         * iter.hasNext();   // false
         * }</pre>
         *
         * @param <T> the type of elements
         * @return an empty BufferedIterator
         */
        @SuppressWarnings({ "java:S1845", "SameReturnValue" })
        public static <T> BufferedIterator<T> empty() {
            return EMPTY;
        }

        /**
         * Returns the buffer capacity or initial source-size hint supplied at construction time. An iterator over a
         * collection overrides this method to take the hint from the collection's {@code size()} when it is first asked,
         * because {@code size()} is not a constant-time operation for every collection.
         * This value is not a strict upper bound on total elements yielded, because queue-backed or
         * concurrently modified iterators may yield more or fewer elements.
         *
         * @return the configured buffer capacity or initial source-size hint; this value is not decremented
         *         as the iterator is consumed
         */
        public int max() {
            return bufferSize;
        }
    }
}
