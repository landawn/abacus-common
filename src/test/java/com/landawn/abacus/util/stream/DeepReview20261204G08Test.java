package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.DoubleSummaryStatistics;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collector;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ListMultimap;

/**
 * Tests for the deep review 2026-12-04 of {@code Collectors} (group G08: base lines 4588-9174: the max/maxBy,
 * minAll/maxAll, minMax, summing/averaging/summarizing, reducing, commonPrefix/commonSuffix and groupingBy families).
 *
 * <p>The review of this range changed Javadoc only; the tests pin the contracts that the corrected Javadoc states.
 */
public class DeepReview20261204G08Test extends TestBase {

    // ---------------------------------------------------------------------------------------------------------
    // G08-1: the natural-order maxOrElse/maxOrElseGet/maxOrElseThrow place null first: a stream holding only null
    // elements gives null, and the default, the supplier or the exception is used only for an empty stream
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void testMaxOrElseFamily_onlyNullElements_giveNull() {
        final AtomicInteger supplierCalls = new AtomicInteger();

        assertNull(Stream.<Integer> of(null, null).collect(Collectors.maxOrElse(7)));
        assertNull(Stream.<Integer> of(null, null).collect(Collectors.maxOrElseGet(() -> {
            supplierCalls.incrementAndGet();
            return 7;
        })));
        assertNull(Stream.<Integer> of(null, null).collect(Collectors.maxOrElseThrow()));
        assertEquals(0, supplierCalls.get());

        // a null element is never the maximum when there is a non-null one
        assertEquals(5, Stream.<Integer> of(null, 3, null, 5, null).collect(Collectors.maxOrElse(7)));
        assertEquals(5, Stream.<Integer> of(null, 3, null, 5, null).collect(Collectors.maxOrElseThrow()));

        // the default, the supplier and the exception are for an empty stream only
        assertEquals(7, Stream.<Integer> empty().collect(Collectors.maxOrElse(7)));
        assertEquals(7, Stream.<Integer> empty().collect(Collectors.maxOrElseGet(() -> {
            supplierCalls.incrementAndGet();
            return 7;
        })));
        assertEquals(1, supplierCalls.get());
        assertThrows(NoSuchElementException.class, () -> Stream.<Integer> empty().collect(Collectors.maxOrElseThrow()));
    }

    // ---------------------------------------------------------------------------------------------------------
    // G08-2: the grouping collectors reject a null key; toMap, toMultimap and Stream.groupTo accept one
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void testGroupingCollectors_rejectNullKey_whileToMapToMultimapAndGroupToAcceptIt() {
        final List<String> input = Arrays.asList("a", null, "bb");

        assertThrows(NullPointerException.class, () -> Stream.of(input).collect(Collectors.groupingBy(s -> s)));
        assertThrows(NullPointerException.class, () -> Stream.of(input).collect(Collectors.groupingBy(s -> s, Collectors.counting())));
        assertThrows(NullPointerException.class, () -> Stream.of(input).collect(Collectors.groupingByConcurrent(s -> s)));
        assertThrows(NullPointerException.class, () -> Stream.of(input).collect(Collectors.countingBy(s -> s)));
        assertThrows(NullPointerException.class, () -> Stream.of(input).collect(Collectors.countingToIntBy(s -> s)));

        final Map<String, Integer> map = Stream.of(input).collect(Collectors.toMap(s -> s, s -> s == null ? 0 : s.length()));
        assertTrue(map.containsKey(null));
        assertEquals(0, map.get(null));

        final ListMultimap<String, String> multimap = Stream.of(input).collect(Collectors.toMultimap(s -> s));
        assertTrue(multimap.containsKey(null));

        final Map<String, List<String>> groups = Stream.of(input).groupTo(s -> s);
        assertTrue(groups.containsKey(null));
        assertEquals(Arrays.asList((String) null), groups.get(null));
    }

    // ---------------------------------------------------------------------------------------------------------
    // G08-3: minAllWith/maxAllWith(comparator, downstream, finisher) take a fresh downstream container for every new
    // strict extreme instead of reusing the one of the former extreme
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void testMinAllWithMaxAllWith_freshDownstreamContainerForEachNewExtreme() {
        final AtomicInteger containers = new AtomicInteger();
        final Collector<Integer, StringBuilder, String> downstream = Collector.of(() -> {
            containers.incrementAndGet();
            return new StringBuilder();
        }, StringBuilder::append, StringBuilder::append, StringBuilder::toString);

        // 5, then the new minimum 3, then the new minimum 1: three containers, the last one holds the two 1s
        final String min = Stream.of(5, 3, 3, 1, 4, 1)
                .collect(Collectors.minAllWith(Integer::compare, downstream, opt -> opt.get().left() + ":" + opt.get().right()));
        assertEquals("1:11", min);
        assertEquals(3, containers.get());

        containers.set(0);

        final String max = Stream.of(1, 3, 3, 5, 2, 5)
                .collect(Collectors.maxAllWith(Integer::compare, downstream, opt -> opt.get().left() + ":" + opt.get().right()));
        assertEquals("5:55", max);
        assertEquals(3, containers.get());
    }

    // ---------------------------------------------------------------------------------------------------------
    // G08-4: summarizingDouble returns the JDK DoubleSummaryStatistics, which is not overflow-safe, unlike
    // summingDouble/averagingDouble
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void testSummarizingDouble_isJdkStatistics_notOverflowSafe() {
        final DoubleSummaryStatistics stats = Stream.of(Double.MAX_VALUE, Double.MAX_VALUE).collect(Collectors.summarizingDouble(d -> d));

        assertEquals(2, stats.getCount());
        assertEquals(Double.POSITIVE_INFINITY, stats.getAverage());
        assertEquals(Double.MAX_VALUE, Stream.of(Double.MAX_VALUE, Double.MAX_VALUE).collect(Collectors.averagingDouble(d -> d)));
        assertEquals(Double.MAX_VALUE, DoubleStream.of(Double.MAX_VALUE, Double.MAX_VALUE).average().orElseThrow());
        assertEquals(Double.POSITIVE_INFINITY, DoubleStream.of(Double.MAX_VALUE, Double.MAX_VALUE).summaryStatistics().getAverage());
    }

    // ---------------------------------------------------------------------------------------------------------
    // G08-5: reducing(identity, operator) is the loop of its Javadoc, also for a parallel stream when the identity is a
    // true identity of the operator
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void testReducing_identityAndOperator_matchesDocumentedLoop() {
        assertEquals(24, Stream.of(1, 2, 3, 4).collect(Collectors.reducing(1, (a, b) -> a * b)));
        assertEquals(1, Stream.<Integer> empty().collect(Collectors.reducing(1, (a, b) -> a * b)));
        assertEquals("start:abc", Stream.of("a", "b", "c").collect(Collectors.collectingAndThen(Collectors.reducing("", String::concat), s -> "start:" + s)));
        assertEquals(5050, IntStream.range(1, 101).boxed().parallel(4).collect(Collectors.reducing(0, Integer::sum)));
    }
}
