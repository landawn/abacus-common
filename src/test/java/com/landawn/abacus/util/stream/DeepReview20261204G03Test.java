package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Deep review 2026-12-04, group G03 (Stream.java lines 12683-19023: transformViaJdkStream(.., deferred), iterator(),
 * sps/spsXxx/sjps, filterE/mapE/flatMapE/flatmapE, the join declarations, maxWait and the timed window operations).
 * The slice had Javadoc corrections only; this pins the statement the review made explicit.
 */
public class DeepReview20261204G03Test extends TestBase {

    @Test
    public void testDeferredTransformViaJdkStreamNullResultFailsAtFirstTraversalNotAtTheCall() {
        final AtomicInteger closed = new AtomicInteger();

        // deferred == true: the call itself neither throws nor closes this stream ...
        final Stream<Integer> result = Stream.of(1, 2, 3).onClose(closed::incrementAndGet).transformViaJdkStream(jdk -> null, true);
        assertEquals(0, closed.get());

        // ... the NullPointerException comes from the first traversal, after this stream has been closed.
        assertEquals("transfer returned null", assertThrows(NullPointerException.class, result::toList).getMessage());
        assertEquals(1, closed.get());

        // deferred == false: thrown by the call itself, this stream closed first.
        assertThrows(NullPointerException.class, () -> Stream.of(1, 2, 3).onClose(closed::incrementAndGet).<Integer> transformViaJdkStream(jdk -> null, false));
        assertEquals(2, closed.get());
    }
}
