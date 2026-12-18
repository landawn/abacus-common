package com.landawn.abacus.pool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class PoolAdmissionReviewTest {
    private static final class Candidate extends AbstractPoolable {
        private final AbstractPool owner;
        private int destroyed;

        Candidate(final AbstractPool owner) {
            super(Long.MAX_VALUE, Long.MAX_VALUE);
            this.owner = owner;
        }

        @Override
        public ActivityPrint activityPrint() {
            // Reentering while admission is in progress used to leave an entry in a closed pool.
            if (owner.lock.isHeldByCurrentThread()) {
                owner.close();
            }
            return super.activityPrint();
        }

        @Override
        public void destroy(final Caller caller) {
            destroyed++;
        }
    }

    @Test
    void immediateAdmissionResolvesActivityBeforeLocking() throws Exception {
        for (final boolean timed : new boolean[] { false, true }) {
            final Candidate candidate;
            final Candidate keyedCandidate;
            try (var pool = new GenericObjectPool<Candidate>(1, 0, EvictionPolicy.FIFO, false, 0.5f, 10, value -> 10);
                 var keyed = new GenericKeyedObjectPool<String, Candidate>(1, 0, EvictionPolicy.FIFO, false, 0.5f, 10, (key, value) -> 10)) {
                candidate = new Candidate(pool);
                keyedCandidate = new Candidate(keyed);
                assertTrue(timed ? pool.add(candidate, 0, TimeUnit.NANOSECONDS) : pool.add(candidate));
                assertTrue(timed ? keyed.put("key", keyedCandidate, 0, TimeUnit.NANOSECONDS) : keyed.put("key", keyedCandidate));
                assertFalse(pool.isClosed());
                assertFalse(keyed.isClosed());
                assertEquals(10, pool.stats().dataSize());
                assertEquals(10, keyed.stats().dataSize());
            }
            assertEquals(1, candidate.destroyed);
            assertEquals(1, keyedCandidate.destroyed);
        }
    }

    @Test
    void timeoutAtCapacityDoesNotInvokeActivityUnderLock() throws InterruptedException {
        try (var pool = new GenericObjectPool<Candidate>(1, 0, EvictionPolicy.FIFO, false, 0.5f, 10, value -> 10);
             var keyed = new GenericKeyedObjectPool<String, Candidate>(1, 0, EvictionPolicy.FIFO, false, 0.5f, 10, (key, value) -> 10);
             var zeroCapPool = new GenericObjectPool<Candidate>(0, 0, EvictionPolicy.FIFO, true, 0.5f, 10, value -> 10);
             var zeroCapKeyed = new GenericKeyedObjectPool<String, Candidate>(0, 0, EvictionPolicy.FIFO, true, 0.5f, 10, (key, value) -> 10)) {
            assertTrue(pool.add(new Candidate(pool)));
            assertTrue(keyed.put("first", new Candidate(keyed)));
            assertFalse(pool.add(new Candidate(pool), 5, TimeUnit.MILLISECONDS));
            assertFalse(keyed.put("other", new Candidate(keyed), 5, TimeUnit.MILLISECONDS));
            assertFalse(zeroCapPool.add(new Candidate(zeroCapPool), 5, TimeUnit.MILLISECONDS));
            assertFalse(zeroCapKeyed.put("other", new Candidate(zeroCapKeyed), 5, TimeUnit.MILLISECONDS));
            assertFalse(pool.isClosed());
            assertFalse(keyed.isClosed());
            assertFalse(zeroCapPool.isClosed());
            assertFalse(zeroCapKeyed.isClosed());
        }
    }

    @Test
    void expirationDuringMeasurementStillRejectsCandidate() {
        try (var pool = new GenericObjectPool<Candidate>(1, 0, EvictionPolicy.FIFO, false, 0.5f, 10, value -> {
            value.activityPrint().setCreatedTime(Long.MIN_VALUE);
            return 1;
        })) {
            final Candidate candidate = new Candidate(pool);
            assertFalse(pool.add(candidate, true));
            assertEquals(1, candidate.destroyed);
            assertEquals(0, pool.stats().dataSize());
        }
    }
}
