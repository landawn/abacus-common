/*
 * Copyright (C) 2026 HaiYang Li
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

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * The closers that wait for a close owned by another thread, recorded in one place for {@link Seq#close()} and for the
 * close of every stream of {@code com.landawn.abacus.util.stream} ({@code StreamBase.close()}, which reaches this class
 * through the {@code @Internal} bridge methods of {@link InternalUtil}). Each of the two classes claims and runs its own
 * closes; a closer comes here only when it finds a close that another thread owns (the contended path), so an
 * uncontended close never touches this class.
 *
 * <p>deep review 2026-11-30 (round 13, F1): {@code Seq} and {@code StreamBase} used to keep a wait-for graph each.
 * Neither saw the waits recorded in the other, so a cycle through both kinds of pipeline (a close handler of a sequence
 * closes a stream whose close handler, run by another thread, closes the sequence) blocked both threads for ever: each
 * thread owned the close of its own pipeline and waited for the other's. With one graph, the closer whose wait would
 * complete such a cycle sees it and returns instead, as it already did when the cycle ran through one kind only.</p>
 *
 * <p>Everything here is guarded by the monitor of {@link #WAITING_FOR}, which is also the monitor on which the waiting
 * closers wait. A JDBC row's waiters ({@code StreamBase.JdbcRowClose}) record their waits here too but wait on the
 * row's own monitor.</p>
 */
final class CloseWaits {

    /**
     * The closers that wait for another thread's close or in-flight JDBC row, each with what it waits for: the wait-for
     * graph in which {@link #registerWait(Thread, Wait)} looks for a cycle. Its monitor guards this map, every
     * {@link Wait#finished} and the contended-close state of {@code Seq}.
     */
    static final Map<Thread, Wait> WAITING_FOR = new IdentityHashMap<>();

    private CloseWaits() {
        // utility class
    }

    /**
     * A close (of a sequence or a stream) whose handlers are being run by {@code owner}, or an in-flight JDBC row that
     * {@code owner} is processing, while other threads wait for it.
     */
    static final class Wait {
        final Thread owner;
        final boolean jdbcRow;
        boolean finished; // guarded by WAITING_FOR

        Wait(final Thread owner, final boolean jdbcRow) {
            this.owner = owner;
            this.jdbcRow = jdbcRow;
        }
    }

    /**
     * Registers that {@code me} waits for {@code target}, unless the owner of {@code target} waits - directly or through
     * the owners of the closes in between - for something that {@code me} owns: nobody may wait for a thread that waits
     * for it. Called under {@link #WAITING_FOR}.
     *
     * <p>In a cycle that contains an in-flight JDBC row, the wait that is given up is the one of a row owner that waits
     * for a close (of a stream or a sequence), regardless of which wait was registered first, so that the row finishes
     * before the downstream cleanup runs: if {@code me} is not that row owner, the row owner is released from its wait
     * (removed from {@link #WAITING_FOR}) and {@code me} waits.</p>
     *
     * @param me the current thread
     * @param target what {@code me} is about to wait for
     * @return {@code false} if waiting would complete a cycle (the caller must not wait)
     */
    static boolean registerWait(final Thread me, final Wait target) {
        // Every registered wait passed this check, so the graph has no cycle and the walk ends: at an owner that does
        // not wait, at a wait whose target has finished (its waiters are about to leave), or at `me`.
        // Prefer a row owner waiting for a close. Releasing an intermediate wrapper instead would let its downstream
        // handlers run before the setter returns and its batch is flushed.
        Thread rowOwnerWaitingForClose = null;
        Thread waiter = me;
        boolean previousWasRow = false;

        for (Wait edge = target; edge != null && !edge.finished; edge = WAITING_FOR.get(waiter)) {
            if (previousWasRow && !edge.jdbcRow) {
                rowOwnerWaitingForClose = waiter;
            }

            previousWasRow = edge.jdbcRow;
            waiter = edge.owner;

            if (waiter == me) {
                // The incoming edge to me is the last one examined. A homogeneous cycle can always give way here (a
                // row-only cycle defers cleanup to row completion).
                if ((previousWasRow && !target.jdbcRow) || rowOwnerWaitingForClose == null) {
                    return false;
                }

                WAITING_FOR.remove(rowOwnerWaitingForClose);
                WAITING_FOR.notifyAll();
                break;
            }
        }

        WAITING_FOR.put(me, target);

        return true;
    }

    /**
     * Waits until {@code target} has finished, unless waiting would complete a cycle of closers that wait for each other
     * (then it returns at once and the owners finish their handlers), or until another closer releases {@code me} from
     * the wait to let an in-flight JDBC row finish (see {@link #registerWait(Thread, Wait)}). The wait is not
     * interruptible; an interrupt is kept for the caller. Called under {@link #WAITING_FOR}.
     *
     * @param me the current thread
     * @param target the close to wait for
     */
    static void await(final Thread me, final Wait target) {
        if (!registerWait(me, target)) {
            return;
        }

        boolean interrupted = false;

        try {
            while (!target.finished && WAITING_FOR.containsKey(me)) {
                try {
                    WAITING_FOR.wait();
                } catch (final InterruptedException e) {
                    interrupted = true;
                }
            }
        } finally {
            WAITING_FOR.remove(me);

            if (interrupted) {
                me.interrupt();
            }
        }
    }

    /**
     * Marks {@code target} finished and wakes up the closers that wait for it. Called under {@link #WAITING_FOR}.
     *
     * @param target the close or JDBC row that has finished
     */
    static void finish(final Wait target) {
        target.finished = true;
        WAITING_FOR.notifyAll();
    }
}
