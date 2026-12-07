package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Tests for round 16 of the deep review 2026-11-30, util side:
 * <ul>
 * <li>{@code Seq.skip(n)}: when its own skip of the first {@code n} elements runs into the end of the source, the
 * sequence has ended and the source is not asked again.</li>
 * <li>{@code Seq.splitAt(Predicate)}: when the scan of the first part runs into the end of the source, the second part
 * is empty and does not ask the source again, as in {@code Stream.splitAt(Predicate)}.</li>
 * <li>The close-wait bridge methods of {@link InternalUtil} (public for {@code StreamBase}) accept only the current
 * thread as the waiter, only a record of {@code newCloseWait(..)}, and only its owner as the thread that finishes it, so
 * that no caller can remove or finish another thread's wait.</li>
 * </ul>
 */
public class DeepReview20261130SkipEndSeqTest extends TestBase {

    /**
     * {@code 0 .. n - 1}; the first {@code hasNext()} asked at cursor {@code endAt} returns {@code false} once. Counts the
     * calls made after it first answered {@code false}.
     */
    static final class Src implements Iterator<Integer> {
        final int n;
        final int endAt;
        int cursor = 0;
        boolean endReported = false;
        boolean saidFalse = false;
        int callsAfterEnd = 0;

        Src(final int n, final int endAt) {
            this.n = n;
            this.endAt = endAt;
        }

        @Override
        public boolean hasNext() {
            if (saidFalse) {
                callsAfterEnd++;
            }

            if (!endReported && cursor == endAt) {
                endReported = true;
                saidFalse = true;
                return false;
            }

            final boolean result = cursor < n;
            saidFalse |= !result;
            return result;
        }

        @Override
        public Integer next() {
            if (saidFalse) {
                callsAfterEnd++;
            }

            if (cursor >= n) {
                throw new NoSuchElementException();
            }

            return cursor++;
        }
    }

    private static Seq<Integer, RuntimeException> of(final Iterator<Integer> it) {
        return Seq.of(it);
    }

    @Test
    public void testSkipEndsWhereItsOwnSkipRanIntoTheEnd() {
        final Src src = new Src(8, 2);
        assertEquals(List.of(), of(src).skip(3).toList());
        assertEquals(0, src.callsAfterEnd);

        final Src counted = new Src(8, 2);
        assertEquals(0, of(counted).skip(3).map(x -> x).count());
        assertEquals(0, counted.callsAfterEnd);

        final Src array = new Src(8, 2);
        assertEquals(0, of(array).skip(3).toArray().length);
        assertEquals(0, array.callsAfterEnd);

        final Src paired = new Src(8, 0);
        final List<String> out = new ArrayList<>();
        of(paired).skip(1).forEachPair(4, (a, b) -> out.add(a + "," + b));
        assertEquals(List.of(), out);
        assertEquals(0, paired.callsAfterEnd);
    }

    @Test
    public void testSkipIteratorStaysEnded() {
        final Seq<Integer, RuntimeException> skipped = of(new Src(8, 1)).skip(3);
        final Throwables.Iterator<Integer, RuntimeException> it = skipped.iteratorEx();
        assertFalse(it.hasNext());
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);
    }

    @Test
    public void testSkipOverOrdinarySourcesIsUnchanged() {
        assertEquals(List.of(3, 4, 5), of(new Src(6, -1)).skip(3).toList());
        assertEquals(List.of(), of(new Src(2, -1)).skip(3).toList());
        assertEquals(3, of(new Src(6, -1)).skip(3).count());
        assertEquals(List.of(3, 4), Seq.<Integer, RuntimeException> of(1, 2, 3, 4).skip(2).toList());
    }

    @Test
    public void testSecondPartOfSplitAtIsEmptyWhenTheScanRanIntoTheEnd() {
        // the end reported at the very first hasNext(): first part empty, second part empty, source not asked again
        final Src src = new Src(4, 0);
        final List<List<Integer>> parts = of(src).splitAt(x -> x >= 2).map(Seq::toList).toList();
        assertEquals(List.of(List.of(), List.of()), parts);
        assertEquals(0, src.callsAfterEnd);

        // the end reported while the first part is scanned
        final Src mid = new Src(6, 2);
        assertEquals(List.of(List.of(0, 1), List.of()), of(mid).splitAt(x -> x >= 4).map(Seq::toList).toList());
        assertEquals(0, mid.callsAfterEnd);

        // ordinary sources: as before
        assertEquals(List.of(List.of(0, 1), List.of(2, 3)), of(new Src(4, -1)).splitAt(x -> x >= 2).map(Seq::toList).toList());
        assertEquals(List.of(List.of(0, 1, 2, 3), List.of()), of(new Src(4, -1)).splitAt(x -> x >= 9).map(Seq::toList).toList());
    }

    @Test
    public void testCloseWaitBridgeAcceptsOnlyTheCurrentThreadAndItsOwnRecords() throws Exception {
        final Thread me = Thread.currentThread();
        final Thread other = new Thread(() -> {
        });
        final Object mine = InternalUtil.newCloseWait(me, false);
        final Object othersRecord = InternalUtil.newCloseWait(other, false);

        // another thread's wait cannot be removed or recorded
        assertThrows(IllegalArgumentException.class, () -> InternalUtil.unregisterCloseWait(other));
        assertThrows(IllegalArgumentException.class, () -> InternalUtil.registerCloseWait(other, othersRecord));
        assertThrows(IllegalArgumentException.class, () -> InternalUtil.awaitCloseWait(other, othersRecord));
        // only records of newCloseWait(..)
        assertThrows(IllegalArgumentException.class, () -> InternalUtil.finishCloseWait("not a record"));
        assertThrows(IllegalArgumentException.class, () -> InternalUtil.awaitCloseWait(me, "not a record"));
        assertThrows(IllegalArgumentException.class, () -> InternalUtil.registerCloseWait(me, null));
        // only the owner finishes a record
        assertThrows(IllegalArgumentException.class, () -> InternalUtil.finishCloseWait(othersRecord));

        // the owner's own use is unchanged: a wait for a finished record returns at once
        InternalUtil.finishCloseWait(mine);
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        final Thread waiter = new Thread(() -> {
            try {
                InternalUtil.awaitCloseWait(Thread.currentThread(), mine);
            } catch (final Throwable e) {
                failure.set(e);
            }
        });
        waiter.start();
        waiter.join(10_000);
        assertFalse(waiter.isAlive());
        assertEquals(null, failure.get());

        // a wait for one's own close is a cycle: registerCloseWait refuses it, nothing is recorded
        final Object ownClose = InternalUtil.newCloseWait(me, false);
        assertFalse(InternalUtil.registerCloseWait(me, ownClose));
        InternalUtil.unregisterCloseWait(me);
    }
}
