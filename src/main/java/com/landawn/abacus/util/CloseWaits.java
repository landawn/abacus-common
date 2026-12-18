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
 * Tracks dependencies between threads that close a {@link Seq} or a stream. A sequence and a stream can
 * close one another from their handlers. Recording both waits here lets the second closer detect the cycle.
 * Streams reach this class through the {@code @Internal} methods of {@link InternalUtil}.
 *
 * <p>The monitor of {@link #WAITING_FOR} guards the graph and is used to wait for pipeline closes.
 * Other dependencies share this graph but wait on their own mechanisms. An {@code onEachSave} row,
 * line write or final flush uses the monitor of {@code StreamBase.JdbcRowClose}. A subscriber uses
 * its task's future, including the attached stream's close handlers.</p>
 */
final class CloseWaits {

    /**
     * Maps each waiting closer to the operation it depends on. {@link #registerWait(Thread, Wait)}
     * looks for cycles in this graph. Its monitor guards this map, every
     * {@link Wait#finished} and the contended-close state of {@code Seq}.
     */
    static final Map<Thread, Wait> WAITING_FOR = new IdentityHashMap<>();

    private CloseWaits() {
        // utility class
    }

    /**
     * An operation run by {@code owner} while other threads wait for it.
     */
    static final class Wait {
        final Thread owner;
        final boolean beforeCleanup;
        boolean finished; // guarded by WAITING_FOR

        Wait(final Thread owner, final boolean beforeCleanup) {
            this.owner = owner;
            this.beforeCleanup = beforeCleanup;
        }
    }

    /**
     * Registers that {@code me} waits for {@code target}, unless the owner of {@code target} waits - directly or through
     * the owners of the closes in between - for something that {@code me} owns: nobody may wait for a thread that waits
     * for it. Called under {@link #WAITING_FOR}.
     *
     * <p>When a cycle includes a write, flush or subscriber task and a pipeline close, release the worker
     * waiting for a close. That worker can then finish before the pipeline releases its resources.
     * If another thread is the worker, remove its wait from {@link #WAITING_FOR} and let {@code me} wait.</p>
     *
     * @param me the current thread
     * @param target what {@code me} is about to wait for
     * @return {@code false} if waiting would complete a cycle (the caller must not wait)
     */
    static boolean registerWait(final Thread me, final Wait target) {
        // Every registered wait passed this check, so the graph has no cycle and the walk ends: at an owner that does
        // not wait, at a wait whose target has finished (its waiters are about to leave), or at `me`.
        Thread workerWaitingForClose = null;
        Thread waiter = me;
        boolean waitingForWorker = false;

        for (Wait edge = target; edge != null && !edge.finished; edge = WAITING_FOR.get(waiter)) {
            if (waitingForWorker && !edge.beforeCleanup) {
                workerWaitingForClose = waiter;
            }

            waitingForWorker = edge.beforeCleanup;
            waiter = edge.owner;

            if (waiter == me) {
                // The last edge points back to me. If all edges have the same kind, the newest wait gives way.
                if ((waitingForWorker && !target.beforeCleanup) || workerWaitingForClose == null) {
                    return false;
                }

                WAITING_FOR.remove(workerWaitingForClose);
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
     * the wait to let a worker finish (see {@link #registerWait(Thread, Wait)}). Interrupts are deferred and restored
     * for the caller. Called under {@link #WAITING_FOR}.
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
     * @param target the operation that has finished
     */
    static void finish(final Wait target) {
        target.finished = true;
        WAITING_FOR.notifyAll();
    }
}
