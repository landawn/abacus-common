package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Round 19 of the deep review 2026-11-30, Seq side: {@code filter} (and {@code skipNulls}), {@code dropWhile} (and
 * {@code skipUntil}) and the {@code mapPartial*} stop once the sequence is closed, checking once per 1,024 elements they
 * skip in a row. The reader thread of a downstream {@code buffered()} that is inside such a scan over an endless source
 * used to keep reading for ever after the sequence was closed on the consumer's thread.
 */
public class DeepReview20261130ScanCloseSeqTest extends TestBase {

    private static Seq<Integer, RuntimeException> endless(final AtomicLong reads) {
        return Seq.of(new Iterator<Integer>() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                reads.incrementAndGet();
                return 2;
            }
        });
    }

    private static Map<String, Function<AtomicLong, Seq<?, RuntimeException>>> cases() {
        final Map<String, Function<AtomicLong, Seq<?, RuntimeException>>> m = new LinkedHashMap<>();
        m.put("filter", r -> endless(r).filter(x -> x == 1));
        m.put("dropWhile", r -> endless(r).dropWhile(x -> true));
        m.put("skipUntil", r -> endless(r).skipUntil(x -> false));
        m.put("skipNulls", r -> endless(r).map(x -> (Integer) null).skipNulls());
        m.put("mapPartial", r -> endless(r).mapPartial(x -> u.Optional.<Integer> empty()));
        m.put("mapPartialToInt", r -> endless(r).mapPartialToInt(x -> u.OptionalInt.empty()));
        m.put("mapPartialToLong", r -> endless(r).mapPartialToLong(x -> u.OptionalLong.empty()));
        m.put("mapPartialToDouble", r -> endless(r).mapPartialToDouble(x -> u.OptionalDouble.empty()));
        return m;
    }

    @SuppressWarnings("unchecked")
    @Test
    public void testBufferedReaderStopsWhenTheScanningStageIsClosed() throws InterruptedException {
        final List<String> spinning = new ArrayList<>();

        for (final Map.Entry<String, Function<AtomicLong, Seq<?, RuntimeException>>> e : cases().entrySet()) {
            final AtomicLong reads = new AtomicLong();
            final Seq<Object, RuntimeException> s = Seq.<Object, RuntimeException> of(-1)
                    .append((Seq<Object, RuntimeException>) e.getValue().apply(reads))
                    .buffered(4);
            final Throwables.Iterator<Object, RuntimeException> it = s.iteratorEx();
            it.next();
            s.close();
            Thread.sleep(200);
            final long a = reads.get();
            Thread.sleep(300);
            final long after = reads.get() - a;

            if (after != 0) {
                spinning.add(e.getKey() + " (+" + after + " reads)"); // r172: the reader read on for ever
            }
        }

        assertEquals(List.of(), spinning);
    }

    // Unchanged while nothing is closed: runs of more than 1,024 skipped elements, the same results.
    @Test
    public void testLongRejectedRunsUnchanged() {
        assertEquals(List.of(0, 5000, 10000, 15000), Seq.<Integer, RuntimeException> of(range(20_000)).filter(x -> x % 5000 == 0).toList());
        assertEquals(List.of(19_998, 19_999), Seq.<Integer, RuntimeException> of(range(20_000)).dropWhile(x -> x < 19_998).toList());
        assertEquals(List.of(19_999), Seq.<Integer, RuntimeException> of(range(20_000)).skipUntil(x -> x == 19_999).toList());
        assertEquals(List.of(0, 5000, 10000, 15000),
                Seq.<Integer, RuntimeException> of(range(20_000)).mapPartial(x -> x % 5000 == 0 ? u.Optional.of(x) : u.Optional.<Integer> empty()).toList());
        assertEquals(List.of(19_999), Seq.<Integer, RuntimeException> of(range(20_000)).symmetricDifference(range(19_999)).toList());
    }

    // An iterator obtained before close(): a scan of more than 1,024 skipped elements in a row ends there.
    @Test
    public void testIteratorObtainedBeforeCloseStopsInALongRejectedRun() {
        final Seq<Integer, RuntimeException> s = Seq.<Integer, RuntimeException> of(range(10_000)).filter(x -> x == 0 || x == 9_999);
        final Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();
        assertEquals(0, it.next());
        s.close();
        assertFalse(it.hasNext());
    }

    private static List<Integer> range(final int n) {
        final List<Integer> list = new ArrayList<>(n);

        for (int i = 0; i < n; i++) {
            list.add(i);
        }

        return list;
    }
}
