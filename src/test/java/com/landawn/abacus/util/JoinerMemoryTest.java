package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Heap-exhaustion contracts for {@link Joiner}. Every test here provokes real {@link OutOfMemoryError}s, which is
 * slow and clears every soft reference in the JVM, so the class is tagged {@code slow-test} and stays out of the unit
 * suite; run it explicitly (with the suite heap, {@code -Xmx1024m}).
 */
@Tag("slow-test")
public class JoinerMemoryTest extends TestBase {

    // A repeat whose length is legal but cannot be allocated (heap exhausted) leaves the joiner unchanged: no
    // dangling separator after the existing content, and a joiner without elements still reports its emptyValue
    // rather than prefix + suffix.
    @Test
    public void testRepeatAllocationFailureLeavesJoinerUnchanged() {
        // 2 * 1_000_000_000 - 1 chars: below the length limit, but more than a heap under ~2 GB can hold
        // (the suite runs with -Xmx1024m). With a larger heap the allocation could succeed, so skip.
        org.junit.jupiter.api.Assumptions.assumeTrue(Runtime.getRuntime().maxMemory() < 1_900_000_000L);

        final int n = 1_000_000_000;

        final Joiner withExisting = Joiner.with(",").append("ok");
        assertThrows(OutOfMemoryError.class, () -> withExisting.repeat("a", n));
        assertEquals("ok", withExisting.toString());
        assertEquals(2, withExisting.length());
        assertEquals("ok,x", withExisting.append("x").toString());

        final Joiner fresh = Joiner.with(",", "[", "]").setEmptyValue("EMPTY");
        assertThrows(OutOfMemoryError.class, () -> fresh.repeat("a", n));
        assertEquals("EMPTY", fresh.toString());
        assertEquals("[x]", fresh.append("x").toString());

        final Joiner freshObject = Joiner.with(",", "[", "]").setEmptyValue("EMPTY");
        assertThrows(OutOfMemoryError.class, () -> freshObject.repeat((Object) 'a', n));
        assertEquals("EMPTY", freshObject.toString());

        // Resuming from the snapshot kept by a reuse-mode toString().
        final Joiner resumed = Joiner.with(",").reuseBuffer().append("hello");
        assertEquals("hello", resumed.toString());
        assertThrows(OutOfMemoryError.class, () -> resumed.repeat("a", n));
        assertEquals("hello", resumed.toString());
        assertEquals("hello,x", resumed.append("x").toString());

        // Pooled builder, both created by the failing call and already in use.
        try (Joiner pooledFresh = Joiner.with(",", "[", "]").setEmptyValue("EMPTY").reuseBuffer()) {
            assertThrows(OutOfMemoryError.class, () -> pooledFresh.repeat("a", n));
            assertEquals("EMPTY", pooledFresh.toString());
        }

        try (Joiner pooled = Joiner.with(",").reuseBuffer().append("ok")) {
            assertThrows(OutOfMemoryError.class, () -> pooled.repeat("a", n));
            assertEquals("ok", pooled.toString());
        }
    }

    // Same contract when the failure comes after the reservation: the buffer is Latin-1, so reserving the capacity
    // (one byte per char) succeeds, and the allocation that fails is the UTF-16 re-encoding (two bytes per char)
    // triggered by the first non-Latin-1 char - at that point the separator is already in the buffer. The joiner
    // must be rolled back and must also give the reserved capacity back, or the next non-Latin-1 append would
    // fail for the same reason.
    @Test
    public void testRepeatInflationFailureAfterReservationLeavesJoinerUnchanged() {
        // 2 * 300_000_000 - 1 chars: ~0.6 GB as Latin-1 (fits), ~1.2 GB as UTF-16 on top of it (does not fit
        // under the suite's -Xmx1024m). With a larger heap the repeat could succeed, and with a much smaller
        // one the reservation itself would fail (the case above), so skip outside that window.
        final long maxMemory = Runtime.getRuntime().maxMemory();
        org.junit.jupiter.api.Assumptions.assumeTrue(maxMemory > 800_000_000L && maxMemory < 1_500_000_000L);

        final int n = 300_000_000;
        final String cjk = "\u4e2d";

        final Joiner withExisting = Joiner.with(",").append("ok");
        assertThrows(OutOfMemoryError.class, () -> withExisting.repeat(cjk, n));
        assertEquals("ok", withExisting.toString());
        assertEquals(2, withExisting.length());
        assertEquals("ok,x", withExisting.append("x").toString());
        assertEquals("ok,x," + cjk, withExisting.append(cjk).toString());

        final Joiner fresh = Joiner.with(",", "[", "]").setEmptyValue("EMPTY");
        assertThrows(OutOfMemoryError.class, () -> fresh.repeat(cjk, n));
        assertEquals("EMPTY", fresh.toString());
        assertEquals("[" + cjk + "]", fresh.append(cjk).toString());

        try (Joiner pooled = Joiner.with(",").reuseBuffer().append("ok")) {
            assertThrows(OutOfMemoryError.class, () -> pooled.repeat(cjk, n));
            assertEquals("ok", pooled.toString());
        }

        try (Joiner pooledAgain = Joiner.with(",").reuseBuffer().append("ok")) {
            assertEquals("ok," + cjk, pooledAgain.append(cjk).toString());
        }
    }
}
