package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.IntConsumer;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Deep review 2026-11-30, round 12 (group t12, D8): {@code Seq.distinctBy(keyMapper)} stops after {@code close()}, as
 * {@code distinct()} does (round 11, E9): an iterator obtained before the close reports no further element, and while
 * it skips elements whose key was seen before - reading the source without emitting - it reads a volatile flag once per
 * 1024 skipped elements, so a close() from another thread (the consumer of a {@code buffered()} pipeline) ends that scan
 * too. It used to be a {@code filter(..)} that read on after the close (forever, on an endless source of equal keys).
 * Results, the elements read and the keyMapper calls are unchanged; the key set is released at the end of the source
 * and on close.
 */
public class DeepReview20261130DistinctByCloseSeqTest extends TestBase {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final int CHECK = 1024;

    /** A source of i = 0 .. size - 1 that counts its calls and can run a hook before a read (with its 1-based number). */
    private static final class Src implements Iterator<Integer> {
        private final int size;
        int cursor = 0;
        int hasNextCalls = 0;
        int nextCalls = 0;
        IntConsumer beforeRead = null;

        Src(final int size) {
            this.size = size;
        }

        @Override
        public boolean hasNext() {
            hasNextCalls++;
            return cursor < size;
        }

        @Override
        public Integer next() {
            if (cursor >= size) {
                throw new NoSuchElementException();
            }

            nextCalls++;

            if (beforeRead != null) {
                beforeRead.accept(nextCalls);
            }

            return cursor++;
        }
    }

    private static List<Object> traverse(final Seq<?, RuntimeException> s) {
        final List<Object> ret = new ArrayList<>();
        final Throwables.Iterator<?, RuntimeException> it = s.iteratorEx();

        while (it.hasNext()) {
            ret.add(it.next());
        }

        return ret;
    }

    @Test
    public void testResultsSourceCallsAndKeyMapperCallsUnchanged() {
        final List<Function<Integer, Integer>> patterns = new ArrayList<>();
        patterns.add(i -> i);
        patterns.add(i -> i % 7);
        patterns.add(i -> i / 1500); // runs of equal keys longer than 1024
        patterns.add(i -> 42);
        patterns.add(i -> i % 3 == 0 ? null : i % 2000);

        for (final int len : new int[] { 0, 1, 2, 1023, 1024, 1025, 3000 }) {
            int p = 0;

            for (final Function<Integer, Integer> pattern : patterns) {
                final String name = "pattern " + p++ + " over " + len;
                final Map<Object, Integer> expected = new LinkedHashMap<>();

                for (int i = 0; i < len; i++) {
                    expected.putIfAbsent(pattern.apply(i), i);
                }

                final Src src = new Src(len);
                final AtomicInteger keyCalls = new AtomicInteger();

                assertEquals(new ArrayList<>(expected.values()), traverse(Seq.<Integer, RuntimeException> of(src).distinctBy(i -> {
                    keyCalls.incrementAndGet();
                    return pattern.apply(i);
                })), name);
                assertEquals(len, src.nextCalls, name);
                assertEquals(len + 1, src.hasNextCalls, name);
                assertEquals(len, keyCalls.get(), name);
            }
        }

        // array keys compare by content, as before
        assertEquals(Arrays.asList("a", "c"),
                Seq.<String, RuntimeException> of("a", "b", "c").distinctBy(s -> s.equals("c") ? new int[] { 2 } : new int[] { 1 }).toList());
    }

    @Test
    public void testAnIteratorObtainedBeforeCloseReportsNoFurtherElement() {
        final Src src = new Src(10);
        final Seq<Integer, RuntimeException> s = Seq.<Integer, RuntimeException> of(src).distinctBy(i -> i % 5);
        final Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();

        assertEquals(0, it.next());
        assertEquals(1, it.next());
        s.close();

        assertFalse(it.hasNext()); // it used to go on with 2, 3, 4
        assertThrows(NoSuchElementException.class, it::next);
        assertEquals(2, src.nextCalls, "the closed source was read");

        // also when hasNext() had already reported an element: it is released by close(), as in distinct()
        final Seq<Integer, RuntimeException> s2 = Seq.<Integer, RuntimeException> of(1, 2, 3).distinctBy(i -> i);
        final Throwables.Iterator<Integer, RuntimeException> it2 = s2.iteratorEx();
        assertTrue(it2.hasNext());
        s2.close();
        assertFalse(it2.hasNext());
    }

    @Test
    public void testClosedByTheSourceOrTheKeyMapperWhileSkipping() {
        final Src src = new Src(100_000);
        final Seq<Integer, RuntimeException> s = Seq.<Integer, RuntimeException> of(src).distinctBy(i -> 7);
        src.beforeRead = r -> {
            if (r == 3000) {
                s.close();
            }
        };
        final Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();

        assertEquals(0, it.next());
        assertFalse(it.hasNext());
        assertEquals(3000, src.nextCalls);
        assertFalse(it.hasNext());
        assertEquals(3000, src.nextCalls, "the closed source was read");

        final AtomicInteger keyCalls = new AtomicInteger();
        final List<Seq<?, ?>> holder = new ArrayList<>();
        final Src src2 = new Src(100_000);
        final Seq<Integer, RuntimeException> s2 = Seq.<Integer, RuntimeException> of(src2).distinctBy(i -> {
            if (keyCalls.incrementAndGet() == 2500) {
                holder.get(0).close();
            }

            return 1;
        });
        holder.add(s2);
        final Throwables.Iterator<Integer, RuntimeException> it2 = s2.iteratorEx();

        assertEquals(0, it2.next());
        assertFalse(it2.hasNext());
        assertEquals(2500, src2.nextCalls);
        assertEquals(2500, keyCalls.get());
    }

    @Test
    public void testAFailingKeyMapperDropsThatElementAndARetryGoesOn() {
        // As with the filter(..) form: the element whose key failed is consumed, a retry continues with the next one.
        final Seq<Integer, RuntimeException> s = Seq.<Integer, RuntimeException> of(1, 2, 3, 2).distinctBy(i -> {
            if (i == 2) {
                throw new IllegalStateException("key " + i);
            }

            return i;
        });
        final Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();

        assertEquals(1, it.next());
        assertEquals("key 2", assertThrows(IllegalStateException.class, it::hasNext).getMessage());
        assertEquals(3, it.next());
        assertEquals("key 2", assertThrows(IllegalStateException.class, it::hasNext).getMessage());
        assertFalse(it.hasNext());
    }

    @Test
    public void testReleasesTheKeySetAtTheEndAndOnClose() throws Exception {
        final Throwables.Iterator<Integer, RuntimeException> it = Seq.<Integer, RuntimeException> of(1, 2, 1).distinctBy(i -> i).iteratorEx();
        assertEquals(1, it.next());
        assertTrue(readField(it, "seen") != null);
        assertEquals(2, it.next());
        assertFalse(it.hasNext());
        assertNull(readField(it, "seen"));

        final Seq<Integer, RuntimeException> s = Seq.<Integer, RuntimeException> of(1, 2, 1).distinctBy(i -> i);
        final Throwables.Iterator<Integer, RuntimeException> it2 = s.iteratorEx();
        assertEquals(1, it2.next());
        s.close();
        assertNull(readField(it2, "seen"));
    }

    /**
     * A latch-driven source of {@code limit} equal elements: the 10,000th read counts {@code reading} down, and once the
     * limit is reached hasNext() waits for {@code released} (counted down after the close) before it reports the end.
     */
    private static final class LatchedSource implements Iterator<Integer> {
        final AtomicLong reads = new AtomicLong();
        final CountDownLatch reading = new CountDownLatch(1);
        final CountDownLatch released = new CountDownLatch(1);
        private final long limit;

        LatchedSource(final long limit) {
            this.limit = limit;
        }

        @Override
        public boolean hasNext() {
            if (reads.get() < limit) {
                return true;
            }

            try {
                released.await(TIMEOUT.getSeconds(), TimeUnit.SECONDS);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            }

            return false;
        }

        @Override
        public Integer next() {
            if (reads.incrementAndGet() == 10_000) {
                reading.countDown();
            }

            return 1;
        }
    }

    // New: on the base the pulling thread read the source to its end (forever, on an endless source).
    @Test
    public void testACloseFromAnotherThreadStopsTheScanOverSeenKeys() {
        assertTimeoutPreemptively(TIMEOUT.multipliedBy(2), () -> {
            final LatchedSource src = new LatchedSource(5_000_000);
            final Seq<Integer, RuntimeException> s = Seq.<Integer, RuntimeException> of(src).distinctBy(i -> i);
            final Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();
            it.next(); // the first element; the scan that follows skips seen keys only

            final AtomicReference<Object> result = new AtomicReference<>();
            final AtomicReference<Throwable> failure = new AtomicReference<>();
            final Thread puller = new Thread(() -> {
                try {
                    result.set(it.hasNext());
                } catch (final Throwable e) {
                    failure.set(e);
                }
            });
            puller.setDaemon(true);
            puller.start();

            assertTrue(src.reading.await(TIMEOUT.getSeconds(), TimeUnit.SECONDS));
            s.close();
            final long atClose = src.reads.get();
            src.released.countDown();
            puller.join(TIMEOUT.toMillis());

            assertFalse(puller.isAlive(), "the pulling thread did not stop");
            assertNull(failure.get());
            assertTrue(src.reads.get() - atClose <= CHECK, (src.reads.get() - atClose) + " reads after close()");
            assertEquals(Boolean.FALSE, result.get());
            final long reads = src.reads.get();
            assertFalse(it.hasNext());
            assertEquals(reads, src.reads.get(), "the closed source was read");
            assertTrue(reads < 5_000_000);
        });
    }

    // The consumer of a downstream buffered() stage closes the sequence while the reader thread scans an endless source.
    @Test
    public void testACloseFromTheConsumerOfABufferedStageStopsTheReader() {
        assertTimeoutPreemptively(TIMEOUT.multipliedBy(2), () -> {
            final AtomicLong reads = new AtomicLong();
            final Iterator<Integer> endless = new Iterator<>() {
                @Override
                public boolean hasNext() {
                    return true;
                }

                @Override
                public Integer next() {
                    reads.incrementAndGet();
                    return 1;
                }
            };
            final Seq<Integer, RuntimeException> s = Seq.<Integer, RuntimeException> of(endless).distinctBy(i -> i).buffered(4);
            final Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();
            assertEquals(1, it.next());

            while (reads.get() < 10_000) {
                Thread.sleep(1);
            }

            s.close();

            long last = reads.get();
            int stableFor = 0;
            final long deadline = System.nanoTime() + TIMEOUT.toNanos();

            while (stableFor < 10) {
                assertTrue(System.nanoTime() < deadline, "the source is still being read: " + last);
                Thread.sleep(20);
                final long now = reads.get();
                stableFor = now == last ? stableFor + 1 : 0;
                last = now;
            }

            assertFalse(it.hasNext());
        });
    }

    @Test
    public void testTheMergeFormIsUnchanged() {
        // distinctBy(keyMapper, merge) materializes through groupBy and already stopped after close().
        assertEquals(Arrays.asList("a1+a2", "b1"),
                Seq.<String, RuntimeException> of("a1", "b1", "a2").distinctBy(s -> s.charAt(0), (x, y) -> x + "+" + y).toList());
        final Seq<Integer, RuntimeException> s = Seq.<Integer, RuntimeException> of(1, 2, 3).distinctBy(i -> i, (x, y) -> x);
        final Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();
        it.next();
        s.close();
        assertFalse(it.hasNext());
    }

    private static Object readField(final Object target, final String name) throws Exception {
        final java.lang.reflect.Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }
}
