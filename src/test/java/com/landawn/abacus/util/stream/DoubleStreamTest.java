package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.DoubleBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.Comparators;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.Duration;
import com.landawn.abacus.util.Fn;
import com.landawn.abacus.util.IndexedDouble;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.RateLimiter;
import com.landawn.abacus.util.u.OptionalDouble;

/** DoubleStream general contracts. */
public class DoubleStreamTest extends DoubleStreamTestSupport {

    @Test
    public void testStreamCreatedAfterAppendStream() {
        assertEquals(6, DoubleStream.of(1, 2, 3).append(DoubleStream.of(4, 5, 6)).count());
        assertEquals(5, DoubleStream.of(1, 2, 3).append(DoubleStream.of(4, 5, 6)).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5, 6 }, DoubleStream.of(1, 2, 3).append(DoubleStream.of(4, 5, 6)).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3, 4, 5, 6 }, DoubleStream.of(1, 2, 3).append(DoubleStream.of(4, 5, 6)).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0, 5.0, 6.0), DoubleStream.of(1, 2, 3).append(DoubleStream.of(4, 5, 6)).toList());
        assertEquals(N.toList(2.0, 3.0, 4.0, 5.0, 6.0), DoubleStream.of(1, 2, 3).append(DoubleStream.of(4, 5, 6)).skip(1).toList());
        assertEquals(6, DoubleStream.of(1, 2, 3).map(e -> e).append(DoubleStream.of(4, 5, 6)).count());
        assertEquals(5, DoubleStream.of(1, 2, 3).map(e -> e).append(DoubleStream.of(4, 5, 6)).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5, 6 }, DoubleStream.of(1, 2, 3).map(e -> e).append(DoubleStream.of(4, 5, 6)).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3, 4, 5, 6 }, DoubleStream.of(1, 2, 3).map(e -> e).append(DoubleStream.of(4, 5, 6)).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0, 5.0, 6.0), DoubleStream.of(1, 2, 3).map(e -> e).append(DoubleStream.of(4, 5, 6)).toList());
        assertEquals(N.toList(2.0, 3.0, 4.0, 5.0, 6.0), DoubleStream.of(1, 2, 3).map(e -> e).append(DoubleStream.of(4, 5, 6)).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterBoxed() {
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).boxed().count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).boxed().skip(1).count());
        assertArrayEquals(new Double[] { 1.0, 2.0, 3.0, 4.0, 5.0 }, DoubleStream.of(1, 2, 3, 4, 5).boxed().toArray());
        assertArrayEquals(new Double[] { 2.0, 3.0, 4.0, 5.0 }, DoubleStream.of(1, 2, 3, 4, 5).boxed().skip(1).toArray());
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).boxed().toList());
        assertEquals(N.toList(2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).boxed().skip(1).toList());
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).boxed().count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).boxed().skip(1).count());
        assertArrayEquals(new Double[] { 1.0, 2.0, 3.0, 4.0, 5.0 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).boxed().toArray());
        assertArrayEquals(new Double[] { 2.0, 3.0, 4.0, 5.0 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).boxed().skip(1).toArray());
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).boxed().toList());
        assertEquals(N.toList(2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).boxed().skip(1).toList());
    }

    // collapse

    @Test
    public void testStreamCreatedAfterCollapse() {
        assertEquals(3, DoubleStream.of(1, 2, 5, 6, 10).collapse((a, b) -> b - a <= 1).count());
        assertEquals(2, DoubleStream.of(1, 2, 5, 6, 10).collapse((a, b) -> b - a <= 1).skip(1).count());
        Stream<DoubleList> result = DoubleStream.of(1, 2, 5, 6, 10).collapse((a, b) -> b - a <= 1);
        List<DoubleList> list = result.toList();
        assertEquals(3, list.size());
        assertEquals(DoubleList.of(1, 2), list.get(0));
        assertEquals(DoubleList.of(5, 6), list.get(1));
        assertEquals(DoubleList.of(10), list.get(2));

        result = DoubleStream.of(1, 2, 5, 6, 10).collapse((a, b) -> b - a <= 1).skip(1);
        list = result.toList();
        assertEquals(2, list.size());
        assertEquals(DoubleList.of(5, 6), list.get(0));
        assertEquals(DoubleList.of(10), list.get(1));

        assertEquals(3, DoubleStream.of(1, 2, 5, 6, 10).map(e -> e).collapse((a, b) -> b - a <= 1).count());
        assertEquals(2, DoubleStream.of(1, 2, 5, 6, 10).map(e -> e).collapse((a, b) -> b - a <= 1).skip(1).count());
    }

    @Test
    public void testStreamCreatedAfterCollapseWithMerge() {
        assertEquals(3, DoubleStream.of(1, 2, 5, 6, 10).collapse((a, b) -> b - a <= 1, (a, b) -> a + b).count());
        assertEquals(2, DoubleStream.of(1, 2, 5, 6, 10).collapse((a, b) -> b - a <= 1, (a, b) -> a + b).skip(1).count());
        assertArrayEquals(new double[] { 3, 11, 10 }, DoubleStream.of(1, 2, 5, 6, 10).collapse((a, b) -> b - a <= 1, (a, b) -> a + b).toArray(), 0.0);
        assertArrayEquals(new double[] { 11, 10 }, DoubleStream.of(1, 2, 5, 6, 10).collapse((a, b) -> b - a <= 1, (a, b) -> a + b).skip(1).toArray(), 0.0);
        assertEquals(N.toList(3.0, 11.0, 10.0), DoubleStream.of(1, 2, 5, 6, 10).collapse((a, b) -> b - a <= 1, (a, b) -> a + b).toList());
        assertEquals(N.toList(11.0, 10.0), DoubleStream.of(1, 2, 5, 6, 10).collapse((a, b) -> b - a <= 1, (a, b) -> a + b).skip(1).toList());
        assertEquals(3, DoubleStream.of(1, 2, 5, 6, 10).map(e -> e).collapse((a, b) -> b - a <= 1, (a, b) -> a + b).count());
        assertEquals(2, DoubleStream.of(1, 2, 5, 6, 10).map(e -> e).collapse((a, b) -> b - a <= 1, (a, b) -> a + b).skip(1).count());
        assertArrayEquals(new double[] { 3, 11, 10 }, DoubleStream.of(1, 2, 5, 6, 10).map(e -> e).collapse((a, b) -> b - a <= 1, (a, b) -> a + b).toArray(),
                0.0);
        assertArrayEquals(new double[] { 11, 10 },
                DoubleStream.of(1, 2, 5, 6, 10).map(e -> e).collapse((a, b) -> b - a <= 1, (a, b) -> a + b).skip(1).toArray(), 0.0);
        assertEquals(N.toList(3.0, 11.0, 10.0), DoubleStream.of(1, 2, 5, 6, 10).map(e -> e).collapse((a, b) -> b - a <= 1, (a, b) -> a + b).toList());
        assertEquals(N.toList(11.0, 10.0), DoubleStream.of(1, 2, 5, 6, 10).map(e -> e).collapse((a, b) -> b - a <= 1, (a, b) -> a + b).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterCollapseWithTriPredicate() {
        assertEquals(3, DoubleStream.of(1, 2, 5, 6, 10).collapse((first, last, next) -> next - first <= 2, (a, b) -> a + b).count());
        assertEquals(2, DoubleStream.of(1, 2, 5, 6, 10).collapse((first, last, next) -> next - first <= 2, (a, b) -> a + b).skip(1).count());
        assertArrayEquals(new double[] { 3, 11, 10 },
                DoubleStream.of(1, 2, 5, 6, 10).collapse((first, last, next) -> next - first <= 2, (a, b) -> a + b).toArray(), 0.0);
        assertArrayEquals(new double[] { 11, 10 },
                DoubleStream.of(1, 2, 5, 6, 10).collapse((first, last, next) -> next - first <= 2, (a, b) -> a + b).skip(1).toArray(), 0.0);
        assertEquals(N.toList(3.0, 11.0, 10.0), DoubleStream.of(1, 2, 5, 6, 10).collapse((first, last, next) -> next - first <= 2, (a, b) -> a + b).toList());
        assertEquals(N.toList(11.0, 10.0),
                DoubleStream.of(1, 2, 5, 6, 10).collapse((first, last, next) -> next - first <= 2, (a, b) -> a + b).skip(1).toList());
        assertEquals(3, DoubleStream.of(1, 2, 5, 6, 10).map(e -> e).collapse((first, last, next) -> next - first <= 2, (a, b) -> a + b).count());
        assertEquals(2, DoubleStream.of(1, 2, 5, 6, 10).map(e -> e).collapse((first, last, next) -> next - first <= 2, (a, b) -> a + b).skip(1).count());
        assertArrayEquals(new double[] { 3, 11, 10 },
                DoubleStream.of(1, 2, 5, 6, 10).map(e -> e).collapse((first, last, next) -> next - first <= 2, (a, b) -> a + b).toArray(), 0.0);
        assertArrayEquals(new double[] { 11, 10 },
                DoubleStream.of(1, 2, 5, 6, 10).map(e -> e).collapse((first, last, next) -> next - first <= 2, (a, b) -> a + b).skip(1).toArray(), 0.0);
        assertEquals(N.toList(3.0, 11.0, 10.0),
                DoubleStream.of(1, 2, 5, 6, 10).map(e -> e).collapse((first, last, next) -> next - first <= 2, (a, b) -> a + b).toList());
        assertEquals(N.toList(11.0, 10.0),
                DoubleStream.of(1, 2, 5, 6, 10).map(e -> e).collapse((first, last, next) -> next - first <= 2, (a, b) -> a + b).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterCycled() {
        assertEquals(10, DoubleStream.of(1, 2, 3).cycled().limit(10).count());
        assertEquals(8, DoubleStream.of(1, 2, 3).cycled().limit(10).skip(2).count());
        assertArrayEquals(new double[] { 1, 2, 3, 1, 2, 3, 1, 2, 3, 1 }, DoubleStream.of(1, 2, 3).cycled().limit(10).toArray(), 0.0);
        assertArrayEquals(new double[] { 3, 1, 2, 3, 1, 2, 3, 1 }, DoubleStream.of(1, 2, 3).cycled().limit(10).skip(2).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 1.0, 2.0, 3.0, 1.0, 2.0, 3.0, 1.0), DoubleStream.of(1, 2, 3).cycled().limit(10).toList());
        assertEquals(N.toList(3.0, 1.0, 2.0, 3.0, 1.0, 2.0, 3.0, 1.0), DoubleStream.of(1, 2, 3).cycled().limit(10).skip(2).toList());
        assertEquals(10, DoubleStream.of(1, 2, 3).map(e -> e).cycled().limit(10).count());
        assertEquals(8, DoubleStream.of(1, 2, 3).map(e -> e).cycled().limit(10).skip(2).count());
        assertArrayEquals(new double[] { 1, 2, 3, 1, 2, 3, 1, 2, 3, 1 }, DoubleStream.of(1, 2, 3).map(e -> e).cycled().limit(10).toArray(), 0.0);
        assertArrayEquals(new double[] { 3, 1, 2, 3, 1, 2, 3, 1 }, DoubleStream.of(1, 2, 3).map(e -> e).cycled().limit(10).skip(2).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 1.0, 2.0, 3.0, 1.0, 2.0, 3.0, 1.0), DoubleStream.of(1, 2, 3).map(e -> e).cycled().limit(10).toList());
        assertEquals(N.toList(3.0, 1.0, 2.0, 3.0, 1.0, 2.0, 3.0, 1.0), DoubleStream.of(1, 2, 3).map(e -> e).cycled().limit(10).skip(2).toList());
    }

    @Test
    public void testStreamCreatedAfterCycledWithRounds() {
        assertEquals(9, DoubleStream.of(1, 2, 3).cycled(3).count());
        assertEquals(7, DoubleStream.of(1, 2, 3).cycled(3).skip(2).count());
        assertArrayEquals(new double[] { 1, 2, 3, 1, 2, 3, 1, 2, 3 }, DoubleStream.of(1, 2, 3).cycled(3).toArray(), 0.0);
        assertArrayEquals(new double[] { 3, 1, 2, 3, 1, 2, 3 }, DoubleStream.of(1, 2, 3).cycled(3).skip(2).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 1.0, 2.0, 3.0, 1.0, 2.0, 3.0), DoubleStream.of(1, 2, 3).cycled(3).toList());
        assertEquals(N.toList(3.0, 1.0, 2.0, 3.0, 1.0, 2.0, 3.0), DoubleStream.of(1, 2, 3).cycled(3).skip(2).toList());
        assertEquals(9, DoubleStream.of(1, 2, 3).map(e -> e).cycled(3).count());
        assertEquals(7, DoubleStream.of(1, 2, 3).map(e -> e).cycled(3).skip(2).count());
        assertArrayEquals(new double[] { 1, 2, 3, 1, 2, 3, 1, 2, 3 }, DoubleStream.of(1, 2, 3).map(e -> e).cycled(3).toArray(), 0.0);
        assertArrayEquals(new double[] { 3, 1, 2, 3, 1, 2, 3 }, DoubleStream.of(1, 2, 3).map(e -> e).cycled(3).skip(2).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 1.0, 2.0, 3.0, 1.0, 2.0, 3.0), DoubleStream.of(1, 2, 3).map(e -> e).cycled(3).toList());
        assertEquals(N.toList(3.0, 1.0, 2.0, 3.0, 1.0, 2.0, 3.0), DoubleStream.of(1, 2, 3).map(e -> e).cycled(3).skip(2).toList());
    }

    @Test
    public void testStreamCreatedAfterDefer() {
        assertEquals(3, DoubleStream.defer(() -> DoubleStream.of(1, 2, 3)).count());
        assertEquals(2, DoubleStream.defer(() -> DoubleStream.of(1, 2, 3)).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3 }, DoubleStream.defer(() -> DoubleStream.of(1, 2, 3)).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3 }, DoubleStream.defer(() -> DoubleStream.of(1, 2, 3)).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0), DoubleStream.defer(() -> DoubleStream.of(1, 2, 3)).toList());
        assertEquals(N.toList(2.0, 3.0), DoubleStream.defer(() -> DoubleStream.of(1, 2, 3)).skip(1).toList());
        assertEquals(3, DoubleStream.defer(() -> DoubleStream.of(1, 2, 3)).map(e -> e).count());
        assertEquals(2, DoubleStream.defer(() -> DoubleStream.of(1, 2, 3)).map(e -> e).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3 }, DoubleStream.defer(() -> DoubleStream.of(1, 2, 3)).map(e -> e).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3 }, DoubleStream.defer(() -> DoubleStream.of(1, 2, 3)).map(e -> e).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0), DoubleStream.defer(() -> DoubleStream.of(1, 2, 3)).map(e -> e).toList());
        assertEquals(N.toList(2.0, 3.0), DoubleStream.defer(() -> DoubleStream.of(1, 2, 3)).map(e -> e).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterDelay() {
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).delay(Duration.ofMillis(1)).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).delay(Duration.ofMillis(1)).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).delay(Duration.ofMillis(1)).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).delay(Duration.ofMillis(1)).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).delay(Duration.ofMillis(1)).toList());
        assertEquals(N.toList(2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).delay(Duration.ofMillis(1)).skip(1).toList());
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).delay(Duration.ofMillis(1)).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).delay(Duration.ofMillis(1)).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).delay(Duration.ofMillis(1)).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).delay(Duration.ofMillis(1)).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).delay(Duration.ofMillis(1)).toList());
        assertEquals(N.toList(2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).delay(Duration.ofMillis(1)).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterDifference() {
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5).difference(Arrays.asList(2.0, 3.0, 4.0, 6.0)).count());
        assertEquals(1, DoubleStream.of(1, 2, 3, 4, 5).difference(Arrays.asList(2.0, 3.0, 4.0, 6.0)).skip(1).count());
        assertArrayEquals(new double[] { 1, 5 }, DoubleStream.of(1, 2, 3, 4, 5).difference(Arrays.asList(2.0, 3.0, 4.0, 6.0)).toArray(), 0.0);
        assertArrayEquals(new double[] { 5 }, DoubleStream.of(1, 2, 3, 4, 5).difference(Arrays.asList(2.0, 3.0, 4.0, 6.0)).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).difference(Arrays.asList(2.0, 3.0, 4.0, 6.0)).toList());
        assertEquals(N.toList(5.0), DoubleStream.of(1, 2, 3, 4, 5).difference(Arrays.asList(2.0, 3.0, 4.0, 6.0)).skip(1).toList());
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).difference(Arrays.asList(2.0, 3.0, 4.0, 6.0)).count());
        assertEquals(1, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).difference(Arrays.asList(2.0, 3.0, 4.0, 6.0)).skip(1).count());
        assertArrayEquals(new double[] { 1, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).difference(Arrays.asList(2.0, 3.0, 4.0, 6.0)).toArray(), 0.0);
        assertArrayEquals(new double[] { 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).difference(Arrays.asList(2.0, 3.0, 4.0, 6.0)).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).difference(Arrays.asList(2.0, 3.0, 4.0, 6.0)).toList());
        assertEquals(N.toList(5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).difference(Arrays.asList(2.0, 3.0, 4.0, 6.0)).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterDistinct() {
        assertEquals(3, DoubleStream.of(1, 2, 2, 3, 3).distinct().count());
        assertEquals(2, DoubleStream.of(1, 2, 2, 3, 3).distinct().skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3 }, DoubleStream.of(1, 2, 2, 3, 3).distinct().toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3 }, DoubleStream.of(1, 2, 2, 3, 3).distinct().skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0), DoubleStream.of(1, 2, 2, 3, 3).distinct().toList());
        assertEquals(N.toList(2.0, 3.0), DoubleStream.of(1, 2, 2, 3, 3).distinct().skip(1).toList());
        assertEquals(3, DoubleStream.of(1, 2, 2, 3, 3).map(e -> e).distinct().count());
        assertEquals(2, DoubleStream.of(1, 2, 2, 3, 3).map(e -> e).distinct().skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3 }, DoubleStream.of(1, 2, 2, 3, 3).map(e -> e).distinct().toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3 }, DoubleStream.of(1, 2, 2, 3, 3).map(e -> e).distinct().skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0), DoubleStream.of(1, 2, 2, 3, 3).map(e -> e).distinct().toList());
        assertEquals(N.toList(2.0, 3.0), DoubleStream.of(1, 2, 2, 3, 3).map(e -> e).distinct().skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterDropWhile() {
        assertEquals(3, DoubleStream.of(1, 2, 3, 4, 5).dropWhile(i -> i < 3).count());
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5).dropWhile(i -> i < 3).skip(1).count());
        assertArrayEquals(new double[] { 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).dropWhile(i -> i < 3).toArray(), 0.0);
        assertArrayEquals(new double[] { 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).dropWhile(i -> i < 3).skip(1).toArray(), 0.0);
        assertEquals(N.toList(3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).dropWhile(i -> i < 3).toList());
        assertEquals(N.toList(4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).dropWhile(i -> i < 3).skip(1).toList());
        assertEquals(3, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).dropWhile(i -> i < 3).count());
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).dropWhile(i -> i < 3).skip(1).count());
        assertArrayEquals(new double[] { 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).dropWhile(i -> i < 3).toArray(), 0.0);
        assertArrayEquals(new double[] { 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).dropWhile(i -> i < 3).skip(1).toArray(), 0.0);
        assertEquals(N.toList(3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).dropWhile(i -> i < 3).toList());
        assertEquals(N.toList(4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).dropWhile(i -> i < 3).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterDropWhileWithAction() {
        assertEquals(3, DoubleStream.of(1, 2, 3, 4, 5).dropWhile(i -> i < 3, i -> {
        }).count());
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5).dropWhile(i -> i < 3, i -> {
        }).skip(1).count());
        assertArrayEquals(new double[] { 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).dropWhile(i -> i < 3, i -> {
        }).toArray(), 0.0);
        assertArrayEquals(new double[] { 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).dropWhile(i -> i < 3, i -> {
        }).skip(1).toArray(), 0.0);
        assertEquals(N.toList(3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).dropWhile(i -> i < 3, i -> {
        }).toList());
        assertEquals(N.toList(4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).dropWhile(i -> i < 3, i -> {
        }).skip(1).toList());
        assertEquals(3, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).dropWhile(i -> i < 3, i -> {
        }).count());
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).dropWhile(i -> i < 3, i -> {
        }).skip(1).count());
        assertArrayEquals(new double[] { 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).dropWhile(i -> i < 3, i -> {
        }).toArray(), 0.0);
        assertArrayEquals(new double[] { 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).dropWhile(i -> i < 3, i -> {
        }).skip(1).toArray(), 0.0);
        assertEquals(N.toList(3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).dropWhile(i -> i < 3, i -> {
        }).toList());
        assertEquals(N.toList(4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).dropWhile(i -> i < 3, i -> {
        }).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterAppendIfEmpty() {
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).appendIfEmpty(() -> DoubleStream.empty()).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).appendIfEmpty(() -> DoubleStream.empty()).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).appendIfEmpty(() -> DoubleStream.empty()).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).appendIfEmpty(() -> DoubleStream.empty()).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).appendIfEmpty(() -> DoubleStream.empty()).toList());
        assertEquals(N.toList(2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).appendIfEmpty(() -> DoubleStream.empty()).skip(1).toList());
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).appendIfEmpty(() -> DoubleStream.empty()).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).appendIfEmpty(() -> DoubleStream.empty()).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).appendIfEmpty(() -> DoubleStream.empty()).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).appendIfEmpty(() -> DoubleStream.empty()).skip(1).toArray(),
                0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).appendIfEmpty(() -> DoubleStream.empty()).toList());
        assertEquals(N.toList(2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).appendIfEmpty(() -> DoubleStream.empty()).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterEmpty() {
        assertEquals(0, DoubleStream.empty().count());
        assertEquals(0, DoubleStream.empty().skip(1).count());
        assertArrayEquals(new double[] {}, DoubleStream.empty().toArray(), 0.0);
        assertArrayEquals(new double[] {}, DoubleStream.empty().skip(1).toArray(), 0.0);
        assertEquals(N.toList(), DoubleStream.empty().toList());
        assertEquals(N.toList(), DoubleStream.empty().skip(1).toList());
        assertEquals(0, DoubleStream.empty().map(e -> e).count());
        assertEquals(0, DoubleStream.empty().map(e -> e).skip(1).count());
        assertArrayEquals(new double[] {}, DoubleStream.empty().map(e -> e).toArray(), 0.0);
        assertArrayEquals(new double[] {}, DoubleStream.empty().map(e -> e).skip(1).toArray(), 0.0);
        assertEquals(N.toList(), DoubleStream.empty().map(e -> e).toList());
        assertEquals(N.toList(), DoubleStream.empty().map(e -> e).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterFilter() {
        assertEquals(3, DoubleStream.of(1, 2, 3, 4, 5).filter(i -> i > 2).count());
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5).filter(i -> i > 2).skip(1).count());
        assertArrayEquals(new double[] { 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).filter(i -> i > 2).toArray(), 0.0);
        assertArrayEquals(new double[] { 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).filter(i -> i > 2).skip(1).toArray(), 0.0);
        assertEquals(N.toList(3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).filter(i -> i > 2).toList());
        assertEquals(N.toList(4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).filter(i -> i > 2).skip(1).toList());
        assertEquals(3, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).filter(i -> i > 2).count());
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).filter(i -> i > 2).skip(1).count());
        assertArrayEquals(new double[] { 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).filter(i -> i > 2).toArray(), 0.0);
        assertArrayEquals(new double[] { 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).filter(i -> i > 2).skip(1).toArray(), 0.0);
        assertEquals(N.toList(3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).filter(i -> i > 2).toList());
        assertEquals(N.toList(4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).filter(i -> i > 2).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterFilterWithAction() {
        assertEquals(3, DoubleStream.of(1, 2, 3, 4, 5).filter(i -> i > 2, i -> {
        }).count());
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5).filter(i -> i > 2, i -> {
        }).skip(1).count());
        assertArrayEquals(new double[] { 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).filter(i -> i > 2, i -> {
        }).toArray(), 0.0);
        assertArrayEquals(new double[] { 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).filter(i -> i > 2, i -> {
        }).skip(1).toArray(), 0.0);
        assertEquals(N.toList(3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).filter(i -> i > 2, i -> {
        }).toList());
        assertEquals(N.toList(4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).filter(i -> i > 2, i -> {
        }).skip(1).toList());
        assertEquals(3, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).filter(i -> i > 2, i -> {
        }).count());
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).filter(i -> i > 2, i -> {
        }).skip(1).count());
        assertArrayEquals(new double[] { 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).filter(i -> i > 2, i -> {
        }).toArray(), 0.0);
        assertArrayEquals(new double[] { 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).filter(i -> i > 2, i -> {
        }).skip(1).toArray(), 0.0);
        assertEquals(N.toList(3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).filter(i -> i > 2, i -> {
        }).toList());
        assertEquals(N.toList(4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).filter(i -> i > 2, i -> {
        }).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterFlatMap() {
        assertEquals(6, DoubleStream.of(1, 2, 3).flatMap(d -> DoubleStream.of(d, d + 0.5)).count());
        assertEquals(4, DoubleStream.of(1, 2, 3).flatMap(d -> DoubleStream.of(d, d + 0.5)).skip(2).count());
        assertArrayEquals(new double[] { 1, 1.5, 2, 2.5, 3, 3.5 }, DoubleStream.of(1, 2, 3).flatMap(d -> DoubleStream.of(d, d + 0.5)).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 2.5, 3, 3.5 }, DoubleStream.of(1, 2, 3).flatMap(d -> DoubleStream.of(d, d + 0.5)).skip(2).toArray(), 0.0);
        assertEquals(N.toList(1.0, 1.5, 2.0, 2.5, 3.0, 3.5), DoubleStream.of(1, 2, 3).flatMap(d -> DoubleStream.of(d, d + 0.5)).toList());
        assertEquals(N.toList(2.0, 2.5, 3.0, 3.5), DoubleStream.of(1, 2, 3).flatMap(d -> DoubleStream.of(d, d + 0.5)).skip(2).toList());
        assertEquals(6, DoubleStream.of(1, 2, 3).map(e -> e).flatMap(d -> DoubleStream.of(d, d + 0.5)).count());
        assertEquals(4, DoubleStream.of(1, 2, 3).map(e -> e).flatMap(d -> DoubleStream.of(d, d + 0.5)).skip(2).count());
        assertArrayEquals(new double[] { 1, 1.5, 2, 2.5, 3, 3.5 }, DoubleStream.of(1, 2, 3).map(e -> e).flatMap(d -> DoubleStream.of(d, d + 0.5)).toArray(),
                0.0);
        assertArrayEquals(new double[] { 2, 2.5, 3, 3.5 }, DoubleStream.of(1, 2, 3).map(e -> e).flatMap(d -> DoubleStream.of(d, d + 0.5)).skip(2).toArray(),
                0.0);
        assertEquals(N.toList(1.0, 1.5, 2.0, 2.5, 3.0, 3.5), DoubleStream.of(1, 2, 3).map(e -> e).flatMap(d -> DoubleStream.of(d, d + 0.5)).toList());
        assertEquals(N.toList(2.0, 2.5, 3.0, 3.5), DoubleStream.of(1, 2, 3).map(e -> e).flatMap(d -> DoubleStream.of(d, d + 0.5)).skip(2).toList());
    }

    @Test
    public void testStreamCreatedAfterFlatMapToFloat() {
        assertEquals(6, DoubleStream.of(1, 2, 3).flatMapToFloat(d -> FloatStream.of((float) d, (float) d + 0.5f)).count());
        assertEquals(4, DoubleStream.of(1, 2, 3).flatMapToFloat(d -> FloatStream.of((float) d, (float) d + 0.5f)).skip(2).count());
        assertArrayEquals(new float[] { 1f, 1.5f, 2f, 2.5f, 3f, 3.5f },
                DoubleStream.of(1, 2, 3).flatMapToFloat(d -> FloatStream.of((float) d, (float) d + 0.5f)).toArray(), 0.01f);
        assertArrayEquals(new float[] { 2f, 2.5f, 3f, 3.5f },
                DoubleStream.of(1, 2, 3).flatMapToFloat(d -> FloatStream.of((float) d, (float) d + 0.5f)).skip(2).toArray(), 0.01f);
        assertEquals(N.toList(1f, 1.5f, 2f, 2.5f, 3f, 3.5f),
                DoubleStream.of(1, 2, 3).flatMapToFloat(d -> FloatStream.of((float) d, (float) d + 0.5f)).toList());
        assertEquals(N.toList(2f, 2.5f, 3f, 3.5f), DoubleStream.of(1, 2, 3).flatMapToFloat(d -> FloatStream.of((float) d, (float) d + 0.5f)).skip(2).toList());
        assertEquals(6, DoubleStream.of(1, 2, 3).map(e -> e).flatMapToFloat(d -> FloatStream.of((float) d, (float) d + 0.5f)).count());
        assertEquals(4, DoubleStream.of(1, 2, 3).map(e -> e).flatMapToFloat(d -> FloatStream.of((float) d, (float) d + 0.5f)).skip(2).count());
        assertArrayEquals(new float[] { 1f, 1.5f, 2f, 2.5f, 3f, 3.5f },
                DoubleStream.of(1, 2, 3).map(e -> e).flatMapToFloat(d -> FloatStream.of((float) d, (float) d + 0.5f)).toArray(), 0.01f);
        assertArrayEquals(new float[] { 2f, 2.5f, 3f, 3.5f },
                DoubleStream.of(1, 2, 3).map(e -> e).flatMapToFloat(d -> FloatStream.of((float) d, (float) d + 0.5f)).skip(2).toArray(), 0.01f);
        assertEquals(N.toList(1f, 1.5f, 2f, 2.5f, 3f, 3.5f),
                DoubleStream.of(1, 2, 3).map(e -> e).flatMapToFloat(d -> FloatStream.of((float) d, (float) d + 0.5f)).toList());
        assertEquals(N.toList(2f, 2.5f, 3f, 3.5f),
                DoubleStream.of(1, 2, 3).map(e -> e).flatMapToFloat(d -> FloatStream.of((float) d, (float) d + 0.5f)).skip(2).toList());
    }

    @Test
    public void testStreamCreatedAfterFlatMapToInt() {
        assertEquals(6, DoubleStream.of(1, 2, 3).flatMapToInt(d -> IntStream.of((int) d, (int) d + 1)).count());
        assertEquals(4, DoubleStream.of(1, 2, 3).flatMapToInt(d -> IntStream.of((int) d, (int) d + 1)).skip(2).count());
        assertArrayEquals(new int[] { 1, 2, 2, 3, 3, 4 }, DoubleStream.of(1, 2, 3).flatMapToInt(d -> IntStream.of((int) d, (int) d + 1)).toArray());
        assertArrayEquals(new int[] { 2, 3, 3, 4 }, DoubleStream.of(1, 2, 3).flatMapToInt(d -> IntStream.of((int) d, (int) d + 1)).skip(2).toArray());
        assertEquals(N.toList(1, 2, 2, 3, 3, 4), DoubleStream.of(1, 2, 3).flatMapToInt(d -> IntStream.of((int) d, (int) d + 1)).toList());
        assertEquals(N.toList(2, 3, 3, 4), DoubleStream.of(1, 2, 3).flatMapToInt(d -> IntStream.of((int) d, (int) d + 1)).skip(2).toList());
        assertEquals(6, DoubleStream.of(1, 2, 3).map(e -> e).flatMapToInt(d -> IntStream.of((int) d, (int) d + 1)).count());
        assertEquals(4, DoubleStream.of(1, 2, 3).map(e -> e).flatMapToInt(d -> IntStream.of((int) d, (int) d + 1)).skip(2).count());
        assertArrayEquals(new int[] { 1, 2, 2, 3, 3, 4 }, DoubleStream.of(1, 2, 3).map(e -> e).flatMapToInt(d -> IntStream.of((int) d, (int) d + 1)).toArray());
        assertArrayEquals(new int[] { 2, 3, 3, 4 },
                DoubleStream.of(1, 2, 3).map(e -> e).flatMapToInt(d -> IntStream.of((int) d, (int) d + 1)).skip(2).toArray());
        assertEquals(N.toList(1, 2, 2, 3, 3, 4), DoubleStream.of(1, 2, 3).map(e -> e).flatMapToInt(d -> IntStream.of((int) d, (int) d + 1)).toList());
        assertEquals(N.toList(2, 3, 3, 4), DoubleStream.of(1, 2, 3).map(e -> e).flatMapToInt(d -> IntStream.of((int) d, (int) d + 1)).skip(2).toList());
    }

    @Test
    public void testStreamCreatedAfterFlatMapToLong() {
        assertEquals(6, DoubleStream.of(1, 2, 3).flatMapToLong(d -> LongStream.of((long) d, (long) d + 1)).count());
        assertEquals(4, DoubleStream.of(1, 2, 3).flatMapToLong(d -> LongStream.of((long) d, (long) d + 1)).skip(2).count());
        assertArrayEquals(new long[] { 1, 2, 2, 3, 3, 4 }, DoubleStream.of(1, 2, 3).flatMapToLong(d -> LongStream.of((long) d, (long) d + 1)).toArray());
        assertArrayEquals(new long[] { 2, 3, 3, 4 }, DoubleStream.of(1, 2, 3).flatMapToLong(d -> LongStream.of((long) d, (long) d + 1)).skip(2).toArray());
        assertEquals(N.toList(1L, 2L, 2L, 3L, 3L, 4L), DoubleStream.of(1, 2, 3).flatMapToLong(d -> LongStream.of((long) d, (long) d + 1)).toList());
        assertEquals(N.toList(2L, 3L, 3L, 4L), DoubleStream.of(1, 2, 3).flatMapToLong(d -> LongStream.of((long) d, (long) d + 1)).skip(2).toList());
        assertEquals(6, DoubleStream.of(1, 2, 3).map(e -> e).flatMapToLong(d -> LongStream.of((long) d, (long) d + 1)).count());
        assertEquals(4, DoubleStream.of(1, 2, 3).map(e -> e).flatMapToLong(d -> LongStream.of((long) d, (long) d + 1)).skip(2).count());
        assertArrayEquals(new long[] { 1, 2, 2, 3, 3, 4 },
                DoubleStream.of(1, 2, 3).map(e -> e).flatMapToLong(d -> LongStream.of((long) d, (long) d + 1)).toArray());
        assertArrayEquals(new long[] { 2, 3, 3, 4 },
                DoubleStream.of(1, 2, 3).map(e -> e).flatMapToLong(d -> LongStream.of((long) d, (long) d + 1)).skip(2).toArray());
        assertEquals(N.toList(1L, 2L, 2L, 3L, 3L, 4L), DoubleStream.of(1, 2, 3).map(e -> e).flatMapToLong(d -> LongStream.of((long) d, (long) d + 1)).toList());
        assertEquals(N.toList(2L, 3L, 3L, 4L), DoubleStream.of(1, 2, 3).map(e -> e).flatMapToLong(d -> LongStream.of((long) d, (long) d + 1)).skip(2).toList());
    }

    @Test
    public void testStreamCreatedAfterFlatMapToObj() {
        assertEquals(6, DoubleStream.of(1, 2, 3).flatMapToObj(d -> Stream.of("a" + d, "b" + d)).count());
        assertEquals(4, DoubleStream.of(1, 2, 3).flatMapToObj(d -> Stream.of("a" + d, "b" + d)).skip(2).count());
        assertArrayEquals(new String[] { "a1.0", "b1.0", "a2.0", "b2.0", "a3.0", "b3.0" },
                DoubleStream.of(1, 2, 3).flatMapToObj(d -> Stream.of("a" + d, "b" + d)).toArray());
        assertArrayEquals(new String[] { "a2.0", "b2.0", "a3.0", "b3.0" },
                DoubleStream.of(1, 2, 3).flatMapToObj(d -> Stream.of("a" + d, "b" + d)).skip(2).toArray());
        assertEquals(N.toList("a1.0", "b1.0", "a2.0", "b2.0", "a3.0", "b3.0"),
                DoubleStream.of(1, 2, 3).flatMapToObj(d -> Stream.of("a" + d, "b" + d)).toList());
        assertEquals(N.toList("a2.0", "b2.0", "a3.0", "b3.0"), DoubleStream.of(1, 2, 3).flatMapToObj(d -> Stream.of("a" + d, "b" + d)).skip(2).toList());
        assertEquals(6, DoubleStream.of(1, 2, 3).map(e -> e).flatMapToObj(d -> Stream.of("a" + d, "b" + d)).count());
        assertEquals(4, DoubleStream.of(1, 2, 3).map(e -> e).flatMapToObj(d -> Stream.of("a" + d, "b" + d)).skip(2).count());
        assertArrayEquals(new String[] { "a1.0", "b1.0", "a2.0", "b2.0", "a3.0", "b3.0" },
                DoubleStream.of(1, 2, 3).map(e -> e).flatMapToObj(d -> Stream.of("a" + d, "b" + d)).toArray());
        assertArrayEquals(new String[] { "a2.0", "b2.0", "a3.0", "b3.0" },
                DoubleStream.of(1, 2, 3).map(e -> e).flatMapToObj(d -> Stream.of("a" + d, "b" + d)).skip(2).toArray());
        assertEquals(N.toList("a1.0", "b1.0", "a2.0", "b2.0", "a3.0", "b3.0"),
                DoubleStream.of(1, 2, 3).map(e -> e).flatMapToObj(d -> Stream.of("a" + d, "b" + d)).toList());
        assertEquals(N.toList("a2.0", "b2.0", "a3.0", "b3.0"),
                DoubleStream.of(1, 2, 3).map(e -> e).flatMapToObj(d -> Stream.of("a" + d, "b" + d)).skip(2).toList());
    }

    @Test
    public void testStreamCreatedAfterFlatmapToObj() {
        assertEquals(6, DoubleStream.of(1, 2, 3).flatmapToObj(d -> Arrays.asList("a" + d, "b" + d)).count());
        assertEquals(4, DoubleStream.of(1, 2, 3).flatmapToObj(d -> Arrays.asList("a" + d, "b" + d)).skip(2).count());
        assertArrayEquals(new String[] { "a1.0", "b1.0", "a2.0", "b2.0", "a3.0", "b3.0" },
                DoubleStream.of(1, 2, 3).flatmapToObj(d -> Arrays.asList("a" + d, "b" + d)).toArray());
        assertArrayEquals(new String[] { "a2.0", "b2.0", "a3.0", "b3.0" },
                DoubleStream.of(1, 2, 3).flatmapToObj(d -> Arrays.asList("a" + d, "b" + d)).skip(2).toArray());
        assertEquals(N.toList("a1.0", "b1.0", "a2.0", "b2.0", "a3.0", "b3.0"),
                DoubleStream.of(1, 2, 3).flatmapToObj(d -> Arrays.asList("a" + d, "b" + d)).toList());
        assertEquals(N.toList("a2.0", "b2.0", "a3.0", "b3.0"), DoubleStream.of(1, 2, 3).flatmapToObj(d -> Arrays.asList("a" + d, "b" + d)).skip(2).toList());
        assertEquals(6, DoubleStream.of(1, 2, 3).map(e -> e).flatmapToObj(d -> Arrays.asList("a" + d, "b" + d)).count());
        assertEquals(4, DoubleStream.of(1, 2, 3).map(e -> e).flatmapToObj(d -> Arrays.asList("a" + d, "b" + d)).skip(2).count());
        assertArrayEquals(new String[] { "a1.0", "b1.0", "a2.0", "b2.0", "a3.0", "b3.0" },
                DoubleStream.of(1, 2, 3).map(e -> e).flatmapToObj(d -> Arrays.asList("a" + d, "b" + d)).toArray());
        assertArrayEquals(new String[] { "a2.0", "b2.0", "a3.0", "b3.0" },
                DoubleStream.of(1, 2, 3).map(e -> e).flatmapToObj(d -> Arrays.asList("a" + d, "b" + d)).skip(2).toArray());
        assertEquals(N.toList("a1.0", "b1.0", "a2.0", "b2.0", "a3.0", "b3.0"),
                DoubleStream.of(1, 2, 3).map(e -> e).flatmapToObj(d -> Arrays.asList("a" + d, "b" + d)).toList());
        assertEquals(N.toList("a2.0", "b2.0", "a3.0", "b3.0"),
                DoubleStream.of(1, 2, 3).map(e -> e).flatmapToObj(d -> Arrays.asList("a" + d, "b" + d)).skip(2).toList());
    }

    @Test
    public void testStreamCreatedAfterFlattMap() {
        assertEquals(6, DoubleStream.of(1, 2, 3).flattMap(d -> java.util.stream.DoubleStream.of(d, d + 0.5)).count());
        assertEquals(4, DoubleStream.of(1, 2, 3).flattMap(d -> java.util.stream.DoubleStream.of(d, d + 0.5)).skip(2).count());
        assertArrayEquals(new double[] { 1, 1.5, 2, 2.5, 3, 3.5 },
                DoubleStream.of(1, 2, 3).flattMap(d -> java.util.stream.DoubleStream.of(d, d + 0.5)).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 2.5, 3, 3.5 },
                DoubleStream.of(1, 2, 3).flattMap(d -> java.util.stream.DoubleStream.of(d, d + 0.5)).skip(2).toArray(), 0.0);
        assertEquals(N.toList(1.0, 1.5, 2.0, 2.5, 3.0, 3.5), DoubleStream.of(1, 2, 3).flattMap(d -> java.util.stream.DoubleStream.of(d, d + 0.5)).toList());
        assertEquals(N.toList(2.0, 2.5, 3.0, 3.5), DoubleStream.of(1, 2, 3).flattMap(d -> java.util.stream.DoubleStream.of(d, d + 0.5)).skip(2).toList());
        assertEquals(6, DoubleStream.of(1, 2, 3).map(e -> e).flattMap(d -> java.util.stream.DoubleStream.of(d, d + 0.5)).count());
        assertEquals(4, DoubleStream.of(1, 2, 3).map(e -> e).flattMap(d -> java.util.stream.DoubleStream.of(d, d + 0.5)).skip(2).count());
        assertArrayEquals(new double[] { 1, 1.5, 2.0, 2.5, 3.0, 3.5 },
                DoubleStream.of(1, 2, 3).map(e -> e).flattMap(d -> java.util.stream.DoubleStream.of(d, d + 0.5)).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 2.5, 3, 3.5 },
                DoubleStream.of(1, 2, 3).map(e -> e).flattMap(d -> java.util.stream.DoubleStream.of(d, d + 0.5)).skip(2).toArray(), 0.0);
        assertEquals(N.toList(1.0, 1.5, 2.0, 2.5, 3.0, 3.5),
                DoubleStream.of(1, 2, 3).map(e -> e).flattMap(d -> java.util.stream.DoubleStream.of(d, d + 0.5)).toList());
        assertEquals(N.toList(2.0, 2.5, 3.0, 3.5),
                DoubleStream.of(1, 2, 3).map(e -> e).flattMap(d -> java.util.stream.DoubleStream.of(d, d + 0.5)).skip(2).toList());
    }

    @Test
    public void testStreamCreatedAfterFrom() {
        assertEquals(3, DoubleStream.from(java.util.stream.DoubleStream.of(1, 2, 3)).count());
        assertEquals(2, DoubleStream.from(java.util.stream.DoubleStream.of(1, 2, 3)).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3 }, DoubleStream.from(java.util.stream.DoubleStream.of(1, 2, 3)).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3 }, DoubleStream.from(java.util.stream.DoubleStream.of(1, 2, 3)).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0), DoubleStream.from(java.util.stream.DoubleStream.of(1, 2, 3)).toList());
        assertEquals(N.toList(2.0, 3.0), DoubleStream.from(java.util.stream.DoubleStream.of(1, 2, 3)).skip(1).toList());
        assertEquals(3, DoubleStream.from(java.util.stream.DoubleStream.of(1, 2, 3)).map(e -> e).count());
        assertEquals(2, DoubleStream.from(java.util.stream.DoubleStream.of(1, 2, 3)).map(e -> e).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3 }, DoubleStream.from(java.util.stream.DoubleStream.of(1, 2, 3)).map(e -> e).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3 }, DoubleStream.from(java.util.stream.DoubleStream.of(1, 2, 3)).map(e -> e).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0), DoubleStream.from(java.util.stream.DoubleStream.of(1, 2, 3)).map(e -> e).toList());
        assertEquals(N.toList(2.0, 3.0), DoubleStream.from(java.util.stream.DoubleStream.of(1, 2, 3)).map(e -> e).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterIfEmpty() {
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).ifEmpty(Fn.emptyAction()).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).ifEmpty(Fn.emptyAction()).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).ifEmpty(Fn.emptyAction()).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).ifEmpty(Fn.emptyAction()).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).ifEmpty(Fn.emptyAction()).toList());
        assertEquals(N.toList(2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).ifEmpty(Fn.emptyAction()).skip(1).toList());
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).ifEmpty(Fn.emptyAction()).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).ifEmpty(Fn.emptyAction()).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).ifEmpty(Fn.emptyAction()).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).ifEmpty(Fn.emptyAction()).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).ifEmpty(Fn.emptyAction()).toList());
        assertEquals(N.toList(2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).ifEmpty(Fn.emptyAction()).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterIndexed() {
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).indexed().count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).indexed().skip(1).count());
        Stream<IndexedDouble> indexedStream = DoubleStream.of(1, 2, 3, 4, 5).indexed();
        List<IndexedDouble> list = indexedStream.toList();
        assertEquals(5, list.size());
        assertEquals(0, list.get(0).index());
        assertEquals(1.0, list.get(0).value(), 0.0);
        assertEquals(4, list.get(4).index());
        assertEquals(5.0, list.get(4).value(), 0.0);

        indexedStream = DoubleStream.of(1, 2, 3, 4, 5).indexed().skip(1);
        list = indexedStream.toList();
        assertEquals(4, list.size());
        assertEquals(1, list.get(0).index());
        assertEquals(2.0, list.get(0).value(), 0.0);

        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).indexed().count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).indexed().skip(1).count());
    }

    @Test
    public void testStreamCreatedAfterIntersection() {
        assertEquals(3, DoubleStream.of(1, 2, 3, 4, 5).intersection(Arrays.asList(2.0, 3.0, 4.0, 6.0)).count());
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5).intersection(Arrays.asList(2.0, 3.0, 4.0, 6.0)).skip(1).count());
        assertArrayEquals(new double[] { 2, 3, 4 }, DoubleStream.of(1, 2, 3, 4, 5).intersection(Arrays.asList(2.0, 3.0, 4.0, 6.0)).toArray(), 0.0);
        assertArrayEquals(new double[] { 3, 4 }, DoubleStream.of(1, 2, 3, 4, 5).intersection(Arrays.asList(2.0, 3.0, 4.0, 6.0)).skip(1).toArray(), 0.0);
        assertEquals(N.toList(2.0, 3.0, 4.0), DoubleStream.of(1, 2, 3, 4, 5).intersection(Arrays.asList(2.0, 3.0, 4.0, 6.0)).toList());
        assertEquals(N.toList(3.0, 4.0), DoubleStream.of(1, 2, 3, 4, 5).intersection(Arrays.asList(2.0, 3.0, 4.0, 6.0)).skip(1).toList());
        assertEquals(3, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).intersection(Arrays.asList(2.0, 3.0, 4.0, 6.0)).count());
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).intersection(Arrays.asList(2.0, 3.0, 4.0, 6.0)).skip(1).count());
        assertArrayEquals(new double[] { 2, 3, 4 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).intersection(Arrays.asList(2.0, 3.0, 4.0, 6.0)).toArray(), 0.0);
        assertArrayEquals(new double[] { 3, 4 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).intersection(Arrays.asList(2.0, 3.0, 4.0, 6.0)).skip(1).toArray(),
                0.0);
        assertEquals(N.toList(2.0, 3.0, 4.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).intersection(Arrays.asList(2.0, 3.0, 4.0, 6.0)).toList());
        assertEquals(N.toList(3.0, 4.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).intersection(Arrays.asList(2.0, 3.0, 4.0, 6.0)).skip(1).toList());
    }

    @Test
    public void testIsParallel() {
        DoubleStream stream = DoubleStream.of(1.0, 2.0, 3.0);
        assertFalse(stream.isParallel());
    }

    @Test
    public void testIsParallel_HappyPath() {
        assertFalse(DoubleStream.of(1.0, 2.0, 3.0).isParallel());
        assertTrue(DoubleStream.of(1.0, 2.0, 3.0).parallel().isParallel());
    }

    @Test
    public void testBooleanSupplierIteratorsStayExhausted() {
        final AtomicInteger conditionCalls = new AtomicInteger();
        DoubleIterator iter = DoubleStream.iterate(() -> conditionCalls.getAndIncrement() > 0, () -> 1.0).iterator();

        assertFalse(iter.hasNext());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextDouble);
        assertEquals(1, conditionCalls.get());

        conditionCalls.set(0);
        iter = DoubleStream.iterate(1.0, () -> conditionCalls.getAndIncrement() > 0, value -> value + 1.0).iterator();

        assertFalse(iter.hasNext());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextDouble);
        assertEquals(1, conditionCalls.get());
    }

    @Test
    public void testIterator() {
        DoubleIterator it = DoubleStream.of(1.0, 2.0, 3.0).iterator();
        assertTrue(it.hasNext());
        assertEquals(1.0, it.nextDouble());
        assertEquals(2.0, it.nextDouble());
        assertEquals(3.0, it.nextDouble());
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextDouble);
    }

    @Test
    public void testStreamCreatedAfterLimit() {
        assertEquals(3, DoubleStream.of(1, 2, 3, 4, 5).limit(3).count());
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5).limit(3).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3 }, DoubleStream.of(1, 2, 3, 4, 5).limit(3).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3 }, DoubleStream.of(1, 2, 3, 4, 5).limit(3).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0), DoubleStream.of(1, 2, 3, 4, 5).limit(3).toList());
        assertEquals(N.toList(2.0, 3.0), DoubleStream.of(1, 2, 3, 4, 5).limit(3).skip(1).toList());
        assertEquals(3, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).limit(3).count());
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).limit(3).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).limit(3).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).limit(3).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).limit(3).toList());
        assertEquals(N.toList(2.0, 3.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).limit(3).skip(1).toList());
    }

    // map

    @Test
    public void testStreamCreatedAfterFlatmap() {
        assertEquals(6, DoubleStream.of(1, 2, 3).flatMapArray(d -> new double[] { d, d + 0.5 }).count());
        assertEquals(4, DoubleStream.of(1, 2, 3).flatMapArray(d -> new double[] { d, d + 0.5 }).skip(2).count());
        assertArrayEquals(new double[] { 1, 1.5, 2, 2.5, 3, 3.5 }, DoubleStream.of(1, 2, 3).flatMapArray(d -> new double[] { d, d + 0.5 }).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 2.5, 3, 3.5 }, DoubleStream.of(1, 2, 3).flatMapArray(d -> new double[] { d, d + 0.5 }).skip(2).toArray(), 0.0);
        assertEquals(N.toList(1.0, 1.5, 2.0, 2.5, 3.0, 3.5), DoubleStream.of(1, 2, 3).flatMapArray(d -> new double[] { d, d + 0.5 }).toList());
        assertEquals(N.toList(2.0, 2.5, 3.0, 3.5), DoubleStream.of(1, 2, 3).flatMapArray(d -> new double[] { d, d + 0.5 }).skip(2).toList());
        assertEquals(6, DoubleStream.of(1, 2, 3).map(e -> e).flatMapArray(d -> new double[] { d, d + 0.5 }).count());
        assertEquals(4, DoubleStream.of(1, 2, 3).map(e -> e).flatMapArray(d -> new double[] { d, d + 0.5 }).skip(2).count());
        assertArrayEquals(new double[] { 1, 1.5, 2, 2.5, 3, 3.5 },
                DoubleStream.of(1, 2, 3).map(e -> e).flatMapArray(d -> new double[] { d, d + 0.5 }).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 2.5, 3, 3.5 },
                DoubleStream.of(1, 2, 3).map(e -> e).flatMapArray(d -> new double[] { d, d + 0.5 }).skip(2).toArray(), 0.0);
        assertEquals(N.toList(1.0, 1.5, 2.0, 2.5, 3.0, 3.5), DoubleStream.of(1, 2, 3).map(e -> e).flatMapArray(d -> new double[] { d, d + 0.5 }).toList());
        assertEquals(N.toList(2.0, 2.5, 3.0, 3.5), DoubleStream.of(1, 2, 3).map(e -> e).flatMapArray(d -> new double[] { d, d + 0.5 }).skip(2).toList());
    }

    @Test
    public void testStreamCreatedAfterFlattmapToObj() {
        assertEquals(6, DoubleStream.of(1, 2, 3).flatMapArrayToObj(d -> new String[] { "a" + d, "b" + d }).count());
        assertEquals(4, DoubleStream.of(1, 2, 3).flatMapArrayToObj(d -> new String[] { "a" + d, "b" + d }).skip(2).count());
        assertArrayEquals(new String[] { "a1.0", "b1.0", "a2.0", "b2.0", "a3.0", "b3.0" },
                DoubleStream.of(1, 2, 3).flatMapArrayToObj(d -> new String[] { "a" + d, "b" + d }).toArray());
        assertArrayEquals(new String[] { "a2.0", "b2.0", "a3.0", "b3.0" },
                DoubleStream.of(1, 2, 3).flatMapArrayToObj(d -> new String[] { "a" + d, "b" + d }).skip(2).toArray());
        assertEquals(N.toList("a1.0", "b1.0", "a2.0", "b2.0", "a3.0", "b3.0"),
                DoubleStream.of(1, 2, 3).flatMapArrayToObj(d -> new String[] { "a" + d, "b" + d }).toList());
        assertEquals(N.toList("a2.0", "b2.0", "a3.0", "b3.0"),
                DoubleStream.of(1, 2, 3).flatMapArrayToObj(d -> new String[] { "a" + d, "b" + d }).skip(2).toList());
        assertEquals(6, DoubleStream.of(1, 2, 3).map(e -> e).flatMapArrayToObj(d -> new String[] { "a" + d, "b" + d }).count());
        assertEquals(4, DoubleStream.of(1, 2, 3).map(e -> e).flatMapArrayToObj(d -> new String[] { "a" + d, "b" + d }).skip(2).count());
        assertArrayEquals(new String[] { "a1.0", "b1.0", "a2.0", "b2.0", "a3.0", "b3.0" },
                DoubleStream.of(1, 2, 3).map(e -> e).flatMapArrayToObj(d -> new String[] { "a" + d, "b" + d }).toArray());
        assertArrayEquals(new String[] { "a2.0", "b2.0", "a3.0", "b3.0" },
                DoubleStream.of(1, 2, 3).map(e -> e).flatMapArrayToObj(d -> new String[] { "a" + d, "b" + d }).skip(2).toArray());
        assertEquals(N.toList("a1.0", "b1.0", "a2.0", "b2.0", "a3.0", "b3.0"),
                DoubleStream.of(1, 2, 3).map(e -> e).flatMapArrayToObj(d -> new String[] { "a" + d, "b" + d }).toList());
        assertEquals(N.toList("a2.0", "b2.0", "a3.0", "b3.0"),
                DoubleStream.of(1, 2, 3).map(e -> e).flatMapArrayToObj(d -> new String[] { "a" + d, "b" + d }).skip(2).toList());
    }

    @Test
    public void testStreamCreatedAfterMap() {
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).map(i -> i * 2).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).map(i -> i * 2).skip(1).count());
        assertArrayEquals(new double[] { 2, 4, 6, 8, 10 }, DoubleStream.of(1, 2, 3, 4, 5).map(i -> i * 2).toArray(), 0.0);
        assertArrayEquals(new double[] { 4, 6, 8, 10 }, DoubleStream.of(1, 2, 3, 4, 5).map(i -> i * 2).skip(1).toArray(), 0.0);
        assertEquals(N.toList(2.0, 4.0, 6.0, 8.0, 10.0), DoubleStream.of(1, 2, 3, 4, 5).map(i -> i * 2).toList());
        assertEquals(N.toList(4.0, 6.0, 8.0, 10.0), DoubleStream.of(1, 2, 3, 4, 5).map(i -> i * 2).skip(1).toList());
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).map(i -> i * 2).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).map(i -> i * 2).skip(1).count());
        assertArrayEquals(new double[] { 2, 4, 6, 8, 10 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).map(i -> i * 2).toArray(), 0.0);
        assertArrayEquals(new double[] { 4, 6, 8, 10 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).map(i -> i * 2).skip(1).toArray(), 0.0);
        assertEquals(N.toList(2.0, 4.0, 6.0, 8.0, 10.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).map(i -> i * 2).toList());
        assertEquals(N.toList(4.0, 6.0, 8.0, 10.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).map(i -> i * 2).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterMapMulti() {
        assertEquals(6, DoubleStream.of(1, 2, 3).mapMulti((d, consumer) -> {
            consumer.accept(d);
            consumer.accept(d + 0.5);
        }).count());
        assertEquals(4, DoubleStream.of(1, 2, 3).mapMulti((d, consumer) -> {
            consumer.accept(d);
            consumer.accept(d + 0.5);
        }).skip(2).count());
        assertArrayEquals(new double[] { 1, 1.5, 2, 2.5, 3, 3.5 }, DoubleStream.of(1, 2, 3).mapMulti((d, consumer) -> {
            consumer.accept(d);
            consumer.accept(d + 0.5);
        }).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 2.5, 3, 3.5 }, DoubleStream.of(1, 2, 3).mapMulti((d, consumer) -> {
            consumer.accept(d);
            consumer.accept(d + 0.5);
        }).skip(2).toArray(), 0.0);
        assertEquals(N.toList(1.0, 1.5, 2.0, 2.5, 3.0, 3.5), DoubleStream.of(1, 2, 3).mapMulti((d, consumer) -> {
            consumer.accept(d);
            consumer.accept(d + 0.5);
        }).toList());
        assertEquals(N.toList(2.0, 2.5, 3.0, 3.5), DoubleStream.of(1, 2, 3).mapMulti((d, consumer) -> {
            consumer.accept(d);
            consumer.accept(d + 0.5);
        }).skip(2).toList());
        assertEquals(6, DoubleStream.of(1, 2, 3).map(e -> e).mapMulti((d, consumer) -> {
            consumer.accept(d);
            consumer.accept(d + 0.5);
        }).count());
        assertEquals(4, DoubleStream.of(1, 2, 3).map(e -> e).mapMulti((d, consumer) -> {
            consumer.accept(d);
            consumer.accept(d + 0.5);
        }).skip(2).count());
        assertArrayEquals(new double[] { 1, 1.5, 2, 2.5, 3, 3.5 }, DoubleStream.of(1, 2, 3).map(e -> e).mapMulti((d, consumer) -> {
            consumer.accept(d);
            consumer.accept(d + 0.5);
        }).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 2.5, 3, 3.5 }, DoubleStream.of(1, 2, 3).map(e -> e).mapMulti((d, consumer) -> {
            consumer.accept(d);
            consumer.accept(d + 0.5);
        }).skip(2).toArray(), 0.0);
        assertEquals(N.toList(1.0, 1.5, 2.0, 2.5, 3.0, 3.5), DoubleStream.of(1, 2, 3).map(e -> e).mapMulti((d, consumer) -> {
            consumer.accept(d);
            consumer.accept(d + 0.5);
        }).toList());
        assertEquals(N.toList(2.0, 2.5, 3.0, 3.5), DoubleStream.of(1, 2, 3).map(e -> e).mapMulti((d, consumer) -> {
            consumer.accept(d);
            consumer.accept(d + 0.5);
        }).skip(2).toList());
    }

    @Test
    public void testStreamCreatedAfterMapPartial() {
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5).mapPartial(d -> d > 3 ? OptionalDouble.of(d * 2) : OptionalDouble.empty()).count());
        assertEquals(1, DoubleStream.of(1, 2, 3, 4, 5).mapPartial(d -> d > 3 ? OptionalDouble.of(d * 2) : OptionalDouble.empty()).skip(1).count());
        assertArrayEquals(new double[] { 8, 10 },
                DoubleStream.of(1, 2, 3, 4, 5).mapPartial(d -> d > 3 ? OptionalDouble.of(d * 2) : OptionalDouble.empty()).toArray(), 0.0);
        assertArrayEquals(new double[] { 10 },
                DoubleStream.of(1, 2, 3, 4, 5).mapPartial(d -> d > 3 ? OptionalDouble.of(d * 2) : OptionalDouble.empty()).skip(1).toArray(), 0.0);
        assertEquals(N.toList(8.0, 10.0), DoubleStream.of(1, 2, 3, 4, 5).mapPartial(d -> d > 3 ? OptionalDouble.of(d * 2) : OptionalDouble.empty()).toList());
        assertEquals(N.toList(10.0),
                DoubleStream.of(1, 2, 3, 4, 5).mapPartial(d -> d > 3 ? OptionalDouble.of(d * 2) : OptionalDouble.empty()).skip(1).toList());
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).mapPartial(d -> d > 3 ? OptionalDouble.of(d * 2) : OptionalDouble.empty()).count());
        assertEquals(1, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).mapPartial(d -> d > 3 ? OptionalDouble.of(d * 2) : OptionalDouble.empty()).skip(1).count());
        assertArrayEquals(new double[] { 8, 10 },
                DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).mapPartial(d -> d > 3 ? OptionalDouble.of(d * 2) : OptionalDouble.empty()).toArray(), 0.0);
        assertArrayEquals(new double[] { 10 },
                DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).mapPartial(d -> d > 3 ? OptionalDouble.of(d * 2) : OptionalDouble.empty()).skip(1).toArray(), 0.0);
        assertEquals(N.toList(8.0, 10.0),
                DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).mapPartial(d -> d > 3 ? OptionalDouble.of(d * 2) : OptionalDouble.empty()).toList());
        assertEquals(N.toList(10.0),
                DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).mapPartial(d -> d > 3 ? OptionalDouble.of(d * 2) : OptionalDouble.empty()).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterMapPartialJdk() {
        assertEquals(2,
                DoubleStream.of(1, 2, 3, 4, 5).mapPartialJdk(d -> d > 3 ? java.util.OptionalDouble.of(d * 2) : java.util.OptionalDouble.empty()).count());
        assertEquals(1,
                DoubleStream.of(1, 2, 3, 4, 5)
                        .mapPartialJdk(d -> d > 3 ? java.util.OptionalDouble.of(d * 2) : java.util.OptionalDouble.empty())
                        .skip(1)
                        .count());
        assertArrayEquals(new double[] { 8, 10 },
                DoubleStream.of(1, 2, 3, 4, 5).mapPartialJdk(d -> d > 3 ? java.util.OptionalDouble.of(d * 2) : java.util.OptionalDouble.empty()).toArray(),
                0.0);
        assertArrayEquals(new double[] { 10 },
                DoubleStream.of(1, 2, 3, 4, 5)
                        .mapPartialJdk(d -> d > 3 ? java.util.OptionalDouble.of(d * 2) : java.util.OptionalDouble.empty())
                        .skip(1)
                        .toArray(),
                0.0);
        assertEquals(N.toList(8.0, 10.0),
                DoubleStream.of(1, 2, 3, 4, 5).mapPartialJdk(d -> d > 3 ? java.util.OptionalDouble.of(d * 2) : java.util.OptionalDouble.empty()).toList());
        assertEquals(N.toList(10.0),
                DoubleStream.of(1, 2, 3, 4, 5)
                        .mapPartialJdk(d -> d > 3 ? java.util.OptionalDouble.of(d * 2) : java.util.OptionalDouble.empty())
                        .skip(1)
                        .toList());
        assertEquals(2,
                DoubleStream.of(1, 2, 3, 4, 5)
                        .map(e -> e)
                        .mapPartialJdk(d -> d > 3 ? java.util.OptionalDouble.of(d * 2) : java.util.OptionalDouble.empty())
                        .count());
        assertEquals(1,
                DoubleStream.of(1, 2, 3, 4, 5)
                        .map(e -> e)
                        .mapPartialJdk(d -> d > 3 ? java.util.OptionalDouble.of(d * 2) : java.util.OptionalDouble.empty())
                        .skip(1)
                        .count());
        assertArrayEquals(new double[] { 8, 10 },
                DoubleStream.of(1, 2, 3, 4, 5)
                        .map(e -> e)
                        .mapPartialJdk(d -> d > 3 ? java.util.OptionalDouble.of(d * 2) : java.util.OptionalDouble.empty())
                        .toArray(),
                0.0);
        assertArrayEquals(new double[] { 10 },
                DoubleStream.of(1, 2, 3, 4, 5)
                        .map(e -> e)
                        .mapPartialJdk(d -> d > 3 ? java.util.OptionalDouble.of(d * 2) : java.util.OptionalDouble.empty())
                        .skip(1)
                        .toArray(),
                0.0);
        assertEquals(N.toList(8.0, 10.0),
                DoubleStream.of(1, 2, 3, 4, 5)
                        .map(e -> e)
                        .mapPartialJdk(d -> d > 3 ? java.util.OptionalDouble.of(d * 2) : java.util.OptionalDouble.empty())
                        .toList());
        assertEquals(N.toList(10.0),
                DoubleStream.of(1, 2, 3, 4, 5)
                        .map(e -> e)
                        .mapPartialJdk(d -> d > 3 ? java.util.OptionalDouble.of(d * 2) : java.util.OptionalDouble.empty())
                        .skip(1)
                        .toList());
    }

    @Test
    public void testStreamCreatedAfterMapToFloat() {
        assertEquals(5, DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).mapToFloat(d -> (float) d).count());
        assertEquals(4, DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).mapToFloat(d -> (float) d).skip(1).count());
        assertArrayEquals(new float[] { 1.1f, 2.2f, 3.3f, 4.4f, 5.5f }, DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).mapToFloat(d -> (float) d).toArray(), 0.01f);
        assertArrayEquals(new float[] { 2.2f, 3.3f, 4.4f, 5.5f }, DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).mapToFloat(d -> (float) d).skip(1).toArray(), 0.01f);
        assertEquals(N.toList(1.1f, 2.2f, 3.3f, 4.4f, 5.5f), DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).mapToFloat(d -> (float) d).toList());
        assertEquals(N.toList(2.2f, 3.3f, 4.4f, 5.5f), DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).mapToFloat(d -> (float) d).skip(1).toList());
        assertEquals(5, DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).map(e -> e).mapToFloat(d -> (float) d).count());
        assertEquals(4, DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).map(e -> e).mapToFloat(d -> (float) d).skip(1).count());
        assertArrayEquals(new float[] { 1.1f, 2.2f, 3.3f, 4.4f, 5.5f },
                DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).map(e -> e).mapToFloat(d -> (float) d).toArray(), 0.01f);
        assertArrayEquals(new float[] { 2.2f, 3.3f, 4.4f, 5.5f },
                DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).map(e -> e).mapToFloat(d -> (float) d).skip(1).toArray(), 0.01f);
        assertEquals(N.toList(1.1f, 2.2f, 3.3f, 4.4f, 5.5f), DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).map(e -> e).mapToFloat(d -> (float) d).toList());
        assertEquals(N.toList(2.2f, 3.3f, 4.4f, 5.5f), DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).map(e -> e).mapToFloat(d -> (float) d).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterMapToInt() {
        assertEquals(5, DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).mapToInt(d -> (int) d).count());
        assertEquals(4, DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).mapToInt(d -> (int) d).skip(1).count());
        assertArrayEquals(new int[] { 1, 2, 3, 4, 5 }, DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).mapToInt(d -> (int) d).toArray());
        assertArrayEquals(new int[] { 2, 3, 4, 5 }, DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).mapToInt(d -> (int) d).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).mapToInt(d -> (int) d).toList());
        assertEquals(N.toList(2, 3, 4, 5), DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).mapToInt(d -> (int) d).skip(1).toList());
        assertEquals(5, DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).map(e -> e).mapToInt(d -> (int) d).count());
        assertEquals(4, DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).map(e -> e).mapToInt(d -> (int) d).skip(1).count());
        assertArrayEquals(new int[] { 1, 2, 3, 4, 5 }, DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).map(e -> e).mapToInt(d -> (int) d).toArray());
        assertArrayEquals(new int[] { 2, 3, 4, 5 }, DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).map(e -> e).mapToInt(d -> (int) d).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).map(e -> e).mapToInt(d -> (int) d).toList());
        assertEquals(N.toList(2, 3, 4, 5), DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).map(e -> e).mapToInt(d -> (int) d).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterMapToLong() {
        assertEquals(5, DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).mapToLong(d -> (long) d).count());
        assertEquals(4, DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).mapToLong(d -> (long) d).skip(1).count());
        assertArrayEquals(new long[] { 1, 2, 3, 4, 5 }, DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).mapToLong(d -> (long) d).toArray());
        assertArrayEquals(new long[] { 2, 3, 4, 5 }, DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).mapToLong(d -> (long) d).skip(1).toArray());
        assertEquals(N.toList(1L, 2L, 3L, 4L, 5L), DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).mapToLong(d -> (long) d).toList());
        assertEquals(N.toList(2L, 3L, 4L, 5L), DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).mapToLong(d -> (long) d).skip(1).toList());
        assertEquals(5, DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).map(e -> e).mapToLong(d -> (long) d).count());
        assertEquals(4, DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).map(e -> e).mapToLong(d -> (long) d).skip(1).count());
        assertArrayEquals(new long[] { 1, 2, 3, 4, 5 }, DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).map(e -> e).mapToLong(d -> (long) d).toArray());
        assertArrayEquals(new long[] { 2, 3, 4, 5 }, DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).map(e -> e).mapToLong(d -> (long) d).skip(1).toArray());
        assertEquals(N.toList(1L, 2L, 3L, 4L, 5L), DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).map(e -> e).mapToLong(d -> (long) d).toList());
        assertEquals(N.toList(2L, 3L, 4L, 5L), DoubleStream.of(1.1, 2.2, 3.3, 4.4, 5.5).map(e -> e).mapToLong(d -> (long) d).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterMapToObj() {
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).mapToObj(d -> "num" + d).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).mapToObj(d -> "num" + d).skip(1).count());
        assertArrayEquals(new String[] { "num1.0", "num2.0", "num3.0", "num4.0", "num5.0" }, DoubleStream.of(1, 2, 3, 4, 5).mapToObj(d -> "num" + d).toArray());
        assertArrayEquals(new String[] { "num2.0", "num3.0", "num4.0", "num5.0" }, DoubleStream.of(1, 2, 3, 4, 5).mapToObj(d -> "num" + d).skip(1).toArray());
        assertEquals(N.toList("num1.0", "num2.0", "num3.0", "num4.0", "num5.0"), DoubleStream.of(1, 2, 3, 4, 5).mapToObj(d -> "num" + d).toList());
        assertEquals(N.toList("num2.0", "num3.0", "num4.0", "num5.0"), DoubleStream.of(1, 2, 3, 4, 5).mapToObj(d -> "num" + d).skip(1).toList());
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).mapToObj(d -> "num" + d).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).mapToObj(d -> "num" + d).skip(1).count());
        assertArrayEquals(new String[] { "num1.0", "num2.0", "num3.0", "num4.0", "num5.0" },
                DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).mapToObj(d -> "num" + d).toArray());
        assertArrayEquals(new String[] { "num2.0", "num3.0", "num4.0", "num5.0" },
                DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).mapToObj(d -> "num" + d).skip(1).toArray());
        assertEquals(N.toList("num1.0", "num2.0", "num3.0", "num4.0", "num5.0"), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).mapToObj(d -> "num" + d).toList());
        assertEquals(N.toList("num2.0", "num3.0", "num4.0", "num5.0"), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).mapToObj(d -> "num" + d).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterMergeWith() {
        assertEquals(5, DoubleStream.of(1, 3, 5).mergeWith(DoubleStream.of(2, 4), (a, b) -> a < b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).count());
        assertEquals(4,
                DoubleStream.of(1, 3, 5).mergeWith(DoubleStream.of(2, 4), (a, b) -> a < b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5 },
                DoubleStream.of(1, 3, 5).mergeWith(DoubleStream.of(2, 4), (a, b) -> a < b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3, 4, 5 },
                DoubleStream.of(1, 3, 5).mergeWith(DoubleStream.of(2, 4), (a, b) -> a < b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).skip(1).toArray(),
                0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0, 5.0),
                DoubleStream.of(1, 3, 5).mergeWith(DoubleStream.of(2, 4), (a, b) -> a < b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).toList());
        assertEquals(N.toList(2.0, 3.0, 4.0, 5.0),
                DoubleStream.of(1, 3, 5).mergeWith(DoubleStream.of(2, 4), (a, b) -> a < b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).skip(1).toList());
        assertEquals(5,
                DoubleStream.of(1, 3, 5)
                        .map(e -> e)
                        .mergeWith(DoubleStream.of(2, 4), (a, b) -> a < b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
                        .count());
        assertEquals(4,
                DoubleStream.of(1, 3, 5)
                        .map(e -> e)
                        .mergeWith(DoubleStream.of(2, 4), (a, b) -> a < b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
                        .skip(1)
                        .count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5 },
                DoubleStream.of(1, 3, 5)
                        .map(e -> e)
                        .mergeWith(DoubleStream.of(2, 4), (a, b) -> a < b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
                        .toArray(),
                0.0);
        assertArrayEquals(new double[] { 2, 3, 4, 5 },
                DoubleStream.of(1, 3, 5)
                        .map(e -> e)
                        .mergeWith(DoubleStream.of(2, 4), (a, b) -> a < b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
                        .skip(1)
                        .toArray(),
                0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0, 5.0),
                DoubleStream.of(1, 3, 5)
                        .map(e -> e)
                        .mergeWith(DoubleStream.of(2, 4), (a, b) -> a < b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
                        .toList());
        assertEquals(N.toList(2.0, 3.0, 4.0, 5.0),
                DoubleStream.of(1, 3, 5)
                        .map(e -> e)
                        .mergeWith(DoubleStream.of(2, 4), (a, b) -> a < b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
                        .skip(1)
                        .toList());
    }

    // prepend

    @Test
    public void testStreamCreatedAfterPrependArray() {
        assertEquals(6, DoubleStream.of(4, 5, 6).prepend(1, 2, 3).count());
        assertEquals(5, DoubleStream.of(4, 5, 6).prepend(1, 2, 3).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5, 6 }, DoubleStream.of(4, 5, 6).prepend(1, 2, 3).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3, 4, 5, 6 }, DoubleStream.of(4, 5, 6).prepend(1, 2, 3).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0, 5.0, 6.0), DoubleStream.of(4, 5, 6).prepend(1, 2, 3).toList());
        assertEquals(N.toList(2.0, 3.0, 4.0, 5.0, 6.0), DoubleStream.of(4, 5, 6).prepend(1, 2, 3).skip(1).toList());
        assertEquals(6, DoubleStream.of(4, 5, 6).map(e -> e).prepend(1, 2, 3).count());
        assertEquals(5, DoubleStream.of(4, 5, 6).map(e -> e).prepend(1, 2, 3).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5, 6 }, DoubleStream.of(4, 5, 6).map(e -> e).prepend(1, 2, 3).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3, 4, 5, 6 }, DoubleStream.of(4, 5, 6).map(e -> e).prepend(1, 2, 3).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0, 5.0, 6.0), DoubleStream.of(4, 5, 6).map(e -> e).prepend(1, 2, 3).toList());
        assertEquals(N.toList(2.0, 3.0, 4.0, 5.0, 6.0), DoubleStream.of(4, 5, 6).map(e -> e).prepend(1, 2, 3).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterPrependOptional() {
        assertEquals(4, DoubleStream.of(2, 3, 4).prepend(OptionalDouble.of(1)).count());
        assertEquals(3, DoubleStream.of(2, 3, 4).prepend(OptionalDouble.of(1)).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4 }, DoubleStream.of(2, 3, 4).prepend(OptionalDouble.of(1)).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3, 4 }, DoubleStream.of(2, 3, 4).prepend(OptionalDouble.of(1)).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0), DoubleStream.of(2, 3, 4).prepend(OptionalDouble.of(1)).toList());
        assertEquals(N.toList(2.0, 3.0, 4.0), DoubleStream.of(2, 3, 4).prepend(OptionalDouble.of(1)).skip(1).toList());
        assertEquals(4, DoubleStream.of(2, 3, 4).map(e -> e).prepend(OptionalDouble.of(1)).count());
        assertEquals(3, DoubleStream.of(2, 3, 4).map(e -> e).prepend(OptionalDouble.of(1)).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4 }, DoubleStream.of(2, 3, 4).map(e -> e).prepend(OptionalDouble.of(1)).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3, 4 }, DoubleStream.of(2, 3, 4).map(e -> e).prepend(OptionalDouble.of(1)).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0), DoubleStream.of(2, 3, 4).map(e -> e).prepend(OptionalDouble.of(1)).toList());
        assertEquals(N.toList(2.0, 3.0, 4.0), DoubleStream.of(2, 3, 4).map(e -> e).prepend(OptionalDouble.of(1)).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterPrependStream() {
        assertEquals(6, DoubleStream.of(4, 5, 6).prepend(DoubleStream.of(1, 2, 3)).count());
        assertEquals(5, DoubleStream.of(4, 5, 6).prepend(DoubleStream.of(1, 2, 3)).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5, 6 }, DoubleStream.of(4, 5, 6).prepend(DoubleStream.of(1, 2, 3)).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3, 4, 5, 6 }, DoubleStream.of(4, 5, 6).prepend(DoubleStream.of(1, 2, 3)).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0, 5.0, 6.0), DoubleStream.of(4, 5, 6).prepend(DoubleStream.of(1, 2, 3)).toList());
        assertEquals(N.toList(2.0, 3.0, 4.0, 5.0, 6.0), DoubleStream.of(4, 5, 6).prepend(DoubleStream.of(1, 2, 3)).skip(1).toList());
        assertEquals(6, DoubleStream.of(4, 5, 6).map(e -> e).prepend(DoubleStream.of(1, 2, 3)).count());
        assertEquals(5, DoubleStream.of(4, 5, 6).map(e -> e).prepend(DoubleStream.of(1, 2, 3)).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5, 6 }, DoubleStream.of(4, 5, 6).map(e -> e).prepend(DoubleStream.of(1, 2, 3)).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3, 4, 5, 6 }, DoubleStream.of(4, 5, 6).map(e -> e).prepend(DoubleStream.of(1, 2, 3)).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0, 5.0, 6.0), DoubleStream.of(4, 5, 6).map(e -> e).prepend(DoubleStream.of(1, 2, 3)).toList());
        assertEquals(N.toList(2.0, 3.0, 4.0, 5.0, 6.0), DoubleStream.of(4, 5, 6).map(e -> e).prepend(DoubleStream.of(1, 2, 3)).skip(1).toList());
    }

    @Test
    public void testPsp_HappyPath() {
        double[] result = DoubleStream.of(1.0, 2.0, 3.0, 4.0, 5.0).psp(s -> s.filter(x -> x % 2 != 0)).toArray();
        Arrays.sort(result);
        assertArrayEquals(new double[] { 1.0, 3.0, 5.0 }, result, 0.001);
    }

    @Test
    public void testStreamCreatedAfterRangeMap() {
        assertEquals(3, DoubleStream.of(1, 2, 5, 6, 10).rangeMap((a, b) -> b - a <= 1, (a, b) -> a + b).count());
        assertEquals(2, DoubleStream.of(1, 2, 5, 6, 10).rangeMap((a, b) -> b - a <= 1, (a, b) -> a + b).skip(1).count());
        assertArrayEquals(new double[] { 3, 11, 20 }, DoubleStream.of(1, 2, 5, 6, 10).rangeMap((a, b) -> b - a <= 1, (a, b) -> a + b).toArray(), 0.0);
        assertArrayEquals(new double[] { 11, 20 }, DoubleStream.of(1, 2, 5, 6, 10).rangeMap((a, b) -> b - a <= 1, (a, b) -> a + b).skip(1).toArray(), 0.0);
        assertEquals(N.toList(3.0, 11.0, 20.0), DoubleStream.of(1, 2, 5, 6, 10).rangeMap((a, b) -> b - a <= 1, (a, b) -> a + b).toList());
        assertEquals(N.toList(11.0, 20.0), DoubleStream.of(1, 2, 5, 6, 10).rangeMap((a, b) -> b - a <= 1, (a, b) -> a + b).skip(1).toList());
        assertEquals(3, DoubleStream.of(1, 2, 5, 6, 10).map(e -> e).rangeMap((a, b) -> b - a <= 1, (a, b) -> a + b).count());
        assertEquals(2, DoubleStream.of(1, 2, 5, 6, 10).map(e -> e).rangeMap((a, b) -> b - a <= 1, (a, b) -> a + b).skip(1).count());
        assertArrayEquals(new double[] { 3, 11, 20 }, DoubleStream.of(1, 2, 5, 6, 10).map(e -> e).rangeMap((a, b) -> b - a <= 1, (a, b) -> a + b).toArray(),
                0.0);
        assertArrayEquals(new double[] { 11, 20 },
                DoubleStream.of(1, 2, 5, 6, 10).map(e -> e).rangeMap((a, b) -> b - a <= 1, (a, b) -> a + b).skip(1).toArray(), 0.0);
        assertEquals(N.toList(3.0, 11.0, 20.0), DoubleStream.of(1, 2, 5, 6, 10).map(e -> e).rangeMap((a, b) -> b - a <= 1, (a, b) -> a + b).toList());
        assertEquals(N.toList(11.0, 20.0), DoubleStream.of(1, 2, 5, 6, 10).map(e -> e).rangeMap((a, b) -> b - a <= 1, (a, b) -> a + b).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterRangeMapToObj() {
        assertEquals(3, DoubleStream.of(1, 2, 5, 6, 10).rangeMapToObj((a, b) -> b - a <= 1, (a, b) -> "range[" + a + "-" + b + "]").count());
        assertEquals(2, DoubleStream.of(1, 2, 5, 6, 10).rangeMapToObj((a, b) -> b - a <= 1, (a, b) -> "range[" + a + "-" + b + "]").skip(1).count());
        assertArrayEquals(new String[] { "range[1.0-2.0]", "range[5.0-6.0]", "range[10.0-10.0]" },
                DoubleStream.of(1, 2, 5, 6, 10).rangeMapToObj((a, b) -> b - a <= 1, (a, b) -> "range[" + a + "-" + b + "]").toArray());
        assertArrayEquals(new String[] { "range[5.0-6.0]", "range[10.0-10.0]" },
                DoubleStream.of(1, 2, 5, 6, 10).rangeMapToObj((a, b) -> b - a <= 1, (a, b) -> "range[" + a + "-" + b + "]").skip(1).toArray());
        assertEquals(N.toList("range[1.0-2.0]", "range[5.0-6.0]", "range[10.0-10.0]"),
                DoubleStream.of(1, 2, 5, 6, 10).rangeMapToObj((a, b) -> b - a <= 1, (a, b) -> "range[" + a + "-" + b + "]").toList());
        assertEquals(N.toList("range[5.0-6.0]", "range[10.0-10.0]"),
                DoubleStream.of(1, 2, 5, 6, 10).rangeMapToObj((a, b) -> b - a <= 1, (a, b) -> "range[" + a + "-" + b + "]").skip(1).toList());
        assertEquals(3, DoubleStream.of(1, 2, 5, 6, 10).map(e -> e).rangeMapToObj((a, b) -> b - a <= 1, (a, b) -> "range[" + a + "-" + b + "]").count());
        assertEquals(2,
                DoubleStream.of(1, 2, 5, 6, 10).map(e -> e).rangeMapToObj((a, b) -> b - a <= 1, (a, b) -> "range[" + a + "-" + b + "]").skip(1).count());
        assertArrayEquals(new String[] { "range[1.0-2.0]", "range[5.0-6.0]", "range[10.0-10.0]" },
                DoubleStream.of(1, 2, 5, 6, 10).map(e -> e).rangeMapToObj((a, b) -> b - a <= 1, (a, b) -> "range[" + a + "-" + b + "]").toArray());
        assertArrayEquals(new String[] { "range[5.0-6.0]", "range[10.0-10.0]" },
                DoubleStream.of(1, 2, 5, 6, 10).map(e -> e).rangeMapToObj((a, b) -> b - a <= 1, (a, b) -> "range[" + a + "-" + b + "]").skip(1).toArray());
        assertEquals(N.toList("range[1.0-2.0]", "range[5.0-6.0]", "range[10.0-10.0]"),
                DoubleStream.of(1, 2, 5, 6, 10).map(e -> e).rangeMapToObj((a, b) -> b - a <= 1, (a, b) -> "range[" + a + "-" + b + "]").toList());
        assertEquals(N.toList("range[5.0-6.0]", "range[10.0-10.0]"),
                DoubleStream.of(1, 2, 5, 6, 10).map(e -> e).rangeMapToObj((a, b) -> b - a <= 1, (a, b) -> "range[" + a + "-" + b + "]").skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterRateLimited() {
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).rateLimited(100).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).rateLimited(100).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).rateLimited(100).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).rateLimited(100).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).rateLimited(100).toList());
        assertEquals(N.toList(2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).rateLimited(100).skip(1).toList());
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).rateLimited(100).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).rateLimited(100).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).rateLimited(100).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).rateLimited(100).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).rateLimited(100).toList());
        assertEquals(N.toList(2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).rateLimited(100).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterRateLimitedWithLimiter() {
        RateLimiter limiter = RateLimiter.create(100);
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).rateLimited(limiter).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).rateLimited(RateLimiter.create(100)).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).rateLimited(RateLimiter.create(100)).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).rateLimited(RateLimiter.create(100)).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).rateLimited(RateLimiter.create(100)).toList());
        assertEquals(N.toList(2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).rateLimited(RateLimiter.create(100)).skip(1).toList());
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).rateLimited(RateLimiter.create(100)).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).rateLimited(RateLimiter.create(100)).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).rateLimited(RateLimiter.create(100)).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).rateLimited(RateLimiter.create(100)).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).rateLimited(RateLimiter.create(100)).toList());
        assertEquals(N.toList(2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).rateLimited(RateLimiter.create(100)).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterReversed() {
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).reversed().count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).reversed().skip(1).count());
        assertArrayEquals(new double[] { 5, 4, 3, 2, 1 }, DoubleStream.of(1, 2, 3, 4, 5).reversed().toArray(), 0.0);
        assertArrayEquals(new double[] { 4, 3, 2, 1 }, DoubleStream.of(1, 2, 3, 4, 5).reversed().skip(1).toArray(), 0.0);
        assertEquals(N.toList(5.0, 4.0, 3.0, 2.0, 1.0), DoubleStream.of(1, 2, 3, 4, 5).reversed().toList());
        assertEquals(N.toList(4.0, 3.0, 2.0, 1.0), DoubleStream.of(1, 2, 3, 4, 5).reversed().skip(1).toList());
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).reversed().count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).reversed().skip(1).count());
        assertArrayEquals(new double[] { 5, 4, 3, 2, 1 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).reversed().toArray(), 0.0);
        assertArrayEquals(new double[] { 4, 3, 2, 1 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).reversed().skip(1).toArray(), 0.0);
        assertEquals(N.toList(5.0, 4.0, 3.0, 2.0, 1.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).reversed().toList());
        assertEquals(N.toList(4.0, 3.0, 2.0, 1.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).reversed().skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterReverseSorted() {
        assertEquals(5, DoubleStream.of(3, 1, 4, 2, 5).reverseSorted().count());
        assertEquals(4, DoubleStream.of(3, 1, 4, 2, 5).reverseSorted().skip(1).count());
        assertArrayEquals(new double[] { 5, 4, 3, 2, 1 }, DoubleStream.of(3, 1, 4, 2, 5).reverseSorted().toArray(), 0.0);
        assertArrayEquals(new double[] { 4, 3, 2, 1 }, DoubleStream.of(3, 1, 4, 2, 5).reverseSorted().skip(1).toArray(), 0.0);
        assertEquals(N.toList(5.0, 4.0, 3.0, 2.0, 1.0), DoubleStream.of(3, 1, 4, 2, 5).reverseSorted().toList());
        assertEquals(N.toList(4.0, 3.0, 2.0, 1.0), DoubleStream.of(3, 1, 4, 2, 5).reverseSorted().skip(1).toList());
        assertEquals(5, DoubleStream.of(3, 1, 4, 2, 5).map(e -> e).reverseSorted().count());
        assertEquals(4, DoubleStream.of(3, 1, 4, 2, 5).map(e -> e).reverseSorted().skip(1).count());
        assertArrayEquals(new double[] { 5, 4, 3, 2, 1 }, DoubleStream.of(3, 1, 4, 2, 5).map(e -> e).reverseSorted().toArray(), 0.0);
        assertArrayEquals(new double[] { 4, 3, 2, 1 }, DoubleStream.of(3, 1, 4, 2, 5).map(e -> e).reverseSorted().skip(1).toArray(), 0.0);
        assertEquals(N.toList(5.0, 4.0, 3.0, 2.0, 1.0), DoubleStream.of(3, 1, 4, 2, 5).map(e -> e).reverseSorted().toList());
        assertEquals(N.toList(4.0, 3.0, 2.0, 1.0), DoubleStream.of(3, 1, 4, 2, 5).map(e -> e).reverseSorted().skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterRotated() {
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).rotated(2).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).rotated(2).skip(1).count());
        assertArrayEquals(new double[] { 4, 5, 1, 2, 3 }, DoubleStream.of(1, 2, 3, 4, 5).rotated(2).toArray(), 0.0);
        assertArrayEquals(new double[] { 5, 1, 2, 3 }, DoubleStream.of(1, 2, 3, 4, 5).rotated(2).skip(1).toArray(), 0.0);
        assertEquals(N.toList(4.0, 5.0, 1.0, 2.0, 3.0), DoubleStream.of(1, 2, 3, 4, 5).rotated(2).toList());
        assertEquals(N.toList(5.0, 1.0, 2.0, 3.0), DoubleStream.of(1, 2, 3, 4, 5).rotated(2).skip(1).toList());
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).rotated(2).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).rotated(2).skip(1).count());
        assertArrayEquals(new double[] { 4, 5, 1, 2, 3 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).rotated(2).toArray(), 0.0);
        assertArrayEquals(new double[] { 5, 1, 2, 3 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).rotated(2).skip(1).toArray(), 0.0);
        assertEquals(N.toList(4.0, 5.0, 1.0, 2.0, 3.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).rotated(2).toList());
        assertEquals(N.toList(5.0, 1.0, 2.0, 3.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).rotated(2).skip(1).toList());
    }

    // scan

    @Test
    public void testStreamCreatedAfterScan() {
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).scan((a, b) -> a + b).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).scan((a, b) -> a + b).skip(1).count());
        assertArrayEquals(new double[] { 1, 3, 6, 10, 15 }, DoubleStream.of(1, 2, 3, 4, 5).scan((a, b) -> a + b).toArray(), 0.0);
        assertArrayEquals(new double[] { 3, 6, 10, 15 }, DoubleStream.of(1, 2, 3, 4, 5).scan((a, b) -> a + b).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 3.0, 6.0, 10.0, 15.0), DoubleStream.of(1, 2, 3, 4, 5).scan((a, b) -> a + b).toList());
        assertEquals(N.toList(3.0, 6.0, 10.0, 15.0), DoubleStream.of(1, 2, 3, 4, 5).scan((a, b) -> a + b).skip(1).toList());
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).scan((a, b) -> a + b).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).scan((a, b) -> a + b).skip(1).count());
        assertArrayEquals(new double[] { 1, 3, 6, 10, 15 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).scan((a, b) -> a + b).toArray(), 0.0);
        assertArrayEquals(new double[] { 3, 6, 10, 15 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).scan((a, b) -> a + b).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 3.0, 6.0, 10.0, 15.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).scan((a, b) -> a + b).toList());
        assertEquals(N.toList(3.0, 6.0, 10.0, 15.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).scan((a, b) -> a + b).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterScanWithInit() {
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).scan(10, (a, b) -> a + b).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).scan(10, (a, b) -> a + b).skip(1).count());
        assertArrayEquals(new double[] { 11, 13, 16, 20, 25 }, DoubleStream.of(1, 2, 3, 4, 5).scan(10, (a, b) -> a + b).toArray(), 0.0);
        assertArrayEquals(new double[] { 13, 16, 20, 25 }, DoubleStream.of(1, 2, 3, 4, 5).scan(10, (a, b) -> a + b).skip(1).toArray(), 0.0);
        assertEquals(N.toList(11.0, 13.0, 16.0, 20.0, 25.0), DoubleStream.of(1, 2, 3, 4, 5).scan(10, (a, b) -> a + b).toList());
        assertEquals(N.toList(13.0, 16.0, 20.0, 25.0), DoubleStream.of(1, 2, 3, 4, 5).scan(10, (a, b) -> a + b).skip(1).toList());
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).scan(10, (a, b) -> a + b).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).scan(10, (a, b) -> a + b).skip(1).count());
        assertArrayEquals(new double[] { 11, 13, 16, 20, 25 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).scan(10, (a, b) -> a + b).toArray(), 0.0);
        assertArrayEquals(new double[] { 13, 16, 20, 25 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).scan(10, (a, b) -> a + b).skip(1).toArray(), 0.0);
        assertEquals(N.toList(11.0, 13.0, 16.0, 20.0, 25.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).scan(10, (a, b) -> a + b).toList());
        assertEquals(N.toList(13.0, 16.0, 20.0, 25.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).scan(10, (a, b) -> a + b).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterScanWithInitIncluded() {
        assertEquals(6, DoubleStream.of(1, 2, 3, 4, 5).scan(10, true, (a, b) -> a + b).count());
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).scan(10, true, (a, b) -> a + b).skip(1).count());
        assertArrayEquals(new double[] { 10, 11, 13, 16, 20, 25 }, DoubleStream.of(1, 2, 3, 4, 5).scan(10, true, (a, b) -> a + b).toArray(), 0.0);
        assertArrayEquals(new double[] { 11, 13, 16, 20, 25 }, DoubleStream.of(1, 2, 3, 4, 5).scan(10, true, (a, b) -> a + b).skip(1).toArray(), 0.0);
        assertEquals(N.toList(10.0, 11.0, 13.0, 16.0, 20.0, 25.0), DoubleStream.of(1, 2, 3, 4, 5).scan(10, true, (a, b) -> a + b).toList());
        assertEquals(N.toList(11.0, 13.0, 16.0, 20.0, 25.0), DoubleStream.of(1, 2, 3, 4, 5).scan(10, true, (a, b) -> a + b).skip(1).toList());
        assertEquals(6, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).scan(10, true, (a, b) -> a + b).count());
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).scan(10, true, (a, b) -> a + b).skip(1).count());
        assertArrayEquals(new double[] { 10, 11, 13, 16, 20, 25 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).scan(10, true, (a, b) -> a + b).toArray(), 0.0);
        assertArrayEquals(new double[] { 11, 13, 16, 20, 25 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).scan(10, true, (a, b) -> a + b).skip(1).toArray(),
                0.0);
        assertEquals(N.toList(10.0, 11.0, 13.0, 16.0, 20.0, 25.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).scan(10, true, (a, b) -> a + b).toList());
        assertEquals(N.toList(11.0, 13.0, 16.0, 20.0, 25.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).scan(10, true, (a, b) -> a + b).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterShuffled() {
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).shuffled().count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).shuffled().skip(1).count());
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).shuffled().toArray().length);
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).shuffled().skip(1).toArray().length);
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).shuffled().toList().size());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).shuffled().skip(1).toList().size());
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).shuffled().count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).shuffled().skip(1).count());
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).shuffled().toArray().length);
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).shuffled().skip(1).toArray().length);
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).shuffled().toList().size());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).shuffled().skip(1).toList().size());
    }

    @Test
    public void testStreamCreatedAfterShuffledWithRandom() {
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).shuffled(new Random(42)).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).shuffled(new Random(42)).skip(1).count());
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).shuffled(new Random(42)).toArray().length);
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).shuffled(new Random(42)).skip(1).toArray().length);
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).shuffled(new Random(42)).toList().size());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).shuffled(new Random(42)).skip(1).toList().size());
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).shuffled(new Random(42)).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).shuffled(new Random(42)).skip(1).count());
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).shuffled(new Random(42)).toArray().length);
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).shuffled(new Random(42)).skip(1).toArray().length);
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).shuffled(new Random(42)).toList().size());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).shuffled(new Random(42)).skip(1).toList().size());
    }

    @Test
    public void testStreamCreatedAfterSkip() {
        assertEquals(3, DoubleStream.of(1, 2, 3, 4, 5).skip(2).count());
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5).skip(2).skip(1).count());
        assertArrayEquals(new double[] { 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).skip(2).toArray(), 0.0);
        assertArrayEquals(new double[] { 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).skip(2).skip(1).toArray(), 0.0);
        assertEquals(N.toList(3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).skip(2).toList());
        assertEquals(N.toList(4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).skip(2).skip(1).toList());
        assertEquals(3, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).skip(2).count());
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).skip(2).skip(1).count());
        assertArrayEquals(new double[] { 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).skip(2).toArray(), 0.0);
        assertArrayEquals(new double[] { 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).skip(2).skip(1).toArray(), 0.0);
        assertEquals(N.toList(3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).skip(2).toList());
        assertEquals(N.toList(4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).skip(2).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterSkipWithAction() {
        assertEquals(3, DoubleStream.of(1, 2, 3, 4, 5).skip(2, d -> {
        }).count());
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5).skip(2, d -> {
        }).skip(1).count());
        assertArrayEquals(new double[] { 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).skip(2, d -> {
        }).toArray(), 0.0);
        assertArrayEquals(new double[] { 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).skip(2, d -> {
        }).skip(1).toArray(), 0.0);
        assertEquals(N.toList(3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).skip(2, d -> {
        }).toList());
        assertEquals(N.toList(4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).skip(2, d -> {
        }).skip(1).toList());
        assertEquals(3, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).skip(2, d -> {
        }).count());
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).skip(2, d -> {
        }).skip(1).count());
        assertArrayEquals(new double[] { 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).skip(2, d -> {
        }).toArray(), 0.0);
        assertArrayEquals(new double[] { 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).skip(2, d -> {
        }).skip(1).toArray(), 0.0);
        assertEquals(N.toList(3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).skip(2, d -> {
        }).toList());
        assertEquals(N.toList(4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).skip(2, d -> {
        }).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterSkipUntil() {
        assertEquals(3, DoubleStream.of(1, 2, 3, 4, 5).skipUntil(i -> i >= 3).count());
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5).skipUntil(i -> i >= 3).skip(1).count());
        assertArrayEquals(new double[] { 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).skipUntil(i -> i >= 3).toArray(), 0.0);
        assertArrayEquals(new double[] { 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).skipUntil(i -> i >= 3).skip(1).toArray(), 0.0);
        assertEquals(N.toList(3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).skipUntil(i -> i >= 3).toList());
        assertEquals(N.toList(4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).skipUntil(i -> i >= 3).skip(1).toList());
        assertEquals(3, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).skipUntil(i -> i >= 3).count());
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).skipUntil(i -> i >= 3).skip(1).count());
        assertArrayEquals(new double[] { 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).skipUntil(i -> i >= 3).toArray(), 0.0);
        assertArrayEquals(new double[] { 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).skipUntil(i -> i >= 3).skip(1).toArray(), 0.0);
        assertEquals(N.toList(3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).skipUntil(i -> i >= 3).toList());
        assertEquals(N.toList(4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).skipUntil(i -> i >= 3).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterSorted() {
        assertEquals(5, DoubleStream.of(3, 1, 4, 2, 5).sorted().count());
        assertEquals(4, DoubleStream.of(3, 1, 4, 2, 5).sorted().skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5 }, DoubleStream.of(3, 1, 4, 2, 5).sorted().toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3, 4, 5 }, DoubleStream.of(3, 1, 4, 2, 5).sorted().skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0, 5.0), DoubleStream.of(3, 1, 4, 2, 5).sorted().toList());
        assertEquals(N.toList(2.0, 3.0, 4.0, 5.0), DoubleStream.of(3, 1, 4, 2, 5).sorted().skip(1).toList());
        assertEquals(5, DoubleStream.of(3, 1, 4, 2, 5).map(e -> e).sorted().count());
        assertEquals(4, DoubleStream.of(3, 1, 4, 2, 5).map(e -> e).sorted().skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5 }, DoubleStream.of(3, 1, 4, 2, 5).map(e -> e).sorted().toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3, 4, 5 }, DoubleStream.of(3, 1, 4, 2, 5).map(e -> e).sorted().skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0, 5.0), DoubleStream.of(3, 1, 4, 2, 5).map(e -> e).sorted().toList());
        assertEquals(N.toList(2.0, 3.0, 4.0, 5.0), DoubleStream.of(3, 1, 4, 2, 5).map(e -> e).sorted().skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterStep() {
        assertEquals(3, DoubleStream.of(1, 2, 3, 4, 5, 6).step(2).count());
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5, 6).step(2).skip(1).count());
        assertArrayEquals(new double[] { 1, 3, 5 }, DoubleStream.of(1, 2, 3, 4, 5, 6).step(2).toArray(), 0.0);
        assertArrayEquals(new double[] { 3, 5 }, DoubleStream.of(1, 2, 3, 4, 5, 6).step(2).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 3.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5, 6).step(2).toList());
        assertEquals(N.toList(3.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5, 6).step(2).skip(1).toList());
        assertEquals(3, DoubleStream.of(1, 2, 3, 4, 5, 6).map(e -> e).step(2).count());
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5, 6).map(e -> e).step(2).skip(1).count());
        assertArrayEquals(new double[] { 1, 3, 5 }, DoubleStream.of(1, 2, 3, 4, 5, 6).map(e -> e).step(2).toArray(), 0.0);
        assertArrayEquals(new double[] { 3, 5 }, DoubleStream.of(1, 2, 3, 4, 5, 6).map(e -> e).step(2).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 3.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5, 6).map(e -> e).step(2).toList());
        assertEquals(N.toList(3.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5, 6).map(e -> e).step(2).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterOnEach() {
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).peek(d -> {
        }).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).peek(d -> {
        }).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).peek(d -> {
        }).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).peek(d -> {
        }).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).peek(d -> {
        }).toList());
        assertEquals(N.toList(2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).peek(d -> {
        }).skip(1).toList());
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).peek(d -> {
        }).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).peek(d -> {
        }).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).peek(d -> {
        }).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).peek(d -> {
        }).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).peek(d -> {
        }).toList());
        assertEquals(N.toList(2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).peek(d -> {
        }).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterSymmetricDifference() {
        assertEquals(3, DoubleStream.of(1, 2, 3, 4, 5).symmetricDifference(Arrays.asList(2.0, 3.0, 4.0, 6.0)).count());
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5).symmetricDifference(Arrays.asList(2.0, 3.0, 4.0, 6.0)).skip(1).count());
        assertArrayEquals(new double[] { 1, 5, 6 }, DoubleStream.of(1, 2, 3, 4, 5).symmetricDifference(Arrays.asList(2.0, 3.0, 4.0, 6.0)).toArray(), 0.0);
        assertArrayEquals(new double[] { 5, 6 }, DoubleStream.of(1, 2, 3, 4, 5).symmetricDifference(Arrays.asList(2.0, 3.0, 4.0, 6.0)).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 5.0, 6.0), DoubleStream.of(1, 2, 3, 4, 5).symmetricDifference(Arrays.asList(2.0, 3.0, 4.0, 6.0)).toList());
        assertEquals(N.toList(5.0, 6.0), DoubleStream.of(1, 2, 3, 4, 5).symmetricDifference(Arrays.asList(2.0, 3.0, 4.0, 6.0)).skip(1).toList());
        assertEquals(3, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).symmetricDifference(Arrays.asList(2.0, 3.0, 4.0, 6.0)).count());
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).symmetricDifference(Arrays.asList(2.0, 3.0, 4.0, 6.0)).skip(1).count());
        assertArrayEquals(new double[] { 1, 5, 6 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).symmetricDifference(Arrays.asList(2.0, 3.0, 4.0, 6.0)).toArray(),
                0.0);
        assertArrayEquals(new double[] { 5, 6 },
                DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).symmetricDifference(Arrays.asList(2.0, 3.0, 4.0, 6.0)).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 5.0, 6.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).symmetricDifference(Arrays.asList(2.0, 3.0, 4.0, 6.0)).toList());
        assertEquals(N.toList(5.0, 6.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).symmetricDifference(Arrays.asList(2.0, 3.0, 4.0, 6.0)).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterTakeWhile() {
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5).takeWhile(i -> i < 3).count());
        assertEquals(1, DoubleStream.of(1, 2, 3, 4, 5).takeWhile(i -> i < 3).skip(1).count());
        assertArrayEquals(new double[] { 1, 2 }, DoubleStream.of(1, 2, 3, 4, 5).takeWhile(i -> i < 3).toArray(), 0.0);
        assertArrayEquals(new double[] { 2 }, DoubleStream.of(1, 2, 3, 4, 5).takeWhile(i -> i < 3).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0), DoubleStream.of(1, 2, 3, 4, 5).takeWhile(i -> i < 3).toList());
        assertEquals(N.toList(2.0), DoubleStream.of(1, 2, 3, 4, 5).takeWhile(i -> i < 3).skip(1).toList());
        assertEquals(2, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).takeWhile(i -> i < 3).count());
        assertEquals(1, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).takeWhile(i -> i < 3).skip(1).count());
        assertArrayEquals(new double[] { 1, 2 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).takeWhile(i -> i < 3).toArray(), 0.0);
        assertArrayEquals(new double[] { 2 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).takeWhile(i -> i < 3).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).takeWhile(i -> i < 3).toList());
        assertEquals(N.toList(2.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).takeWhile(i -> i < 3).skip(1).toList());
    }

    @Test
    public void testThrowIfEmpty_EmptyThrows() {
        assertThrows(NoSuchElementException.class, () -> DoubleStream.empty().throwIfEmpty().toArray());
    }

    @Test
    public void testThrowIfEmpty_NonEmpty() {
        double[] result = DoubleStream.of(1.0, 2.0, 3.0).throwIfEmpty().toArray();
        assertArrayEquals(new double[] { 1.0, 2.0, 3.0 }, result, 0.001);
    }

    @Test
    public void testStreamCreatedAfterToJdkStream() {
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).toJdkStream().count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).toJdkStream().skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).toJdkStream().toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).toJdkStream().skip(1).toArray(), 0.0);
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).toJdkStream().count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).toJdkStream().skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).toJdkStream().toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).toJdkStream().skip(1).toArray(), 0.0);
    }

    @Test
    public void testStreamCreatedAfterTop() {
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).top(5, Comparators.naturalOrder()).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).top(5, Comparators.naturalOrder()).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).top(5, Comparators.naturalOrder()).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).top(5, Comparators.naturalOrder()).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).top(5, Comparators.naturalOrder()).toList());
        assertEquals(N.toList(2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).top(5, Comparators.naturalOrder()).skip(1).toList());
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).top(5, Comparators.naturalOrder()).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).top(5, Comparators.naturalOrder()).skip(1).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).top(5, Comparators.naturalOrder()).toArray(), 0.0);
        assertArrayEquals(new double[] { 2, 3, 4, 5 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).top(5, Comparators.naturalOrder()).skip(1).toArray(), 0.0);
        assertEquals(N.toList(1.0, 2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).top(5, Comparators.naturalOrder()).toList());
        assertEquals(N.toList(2.0, 3.0, 4.0, 5.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).top(5, Comparators.naturalOrder()).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterTransformViaJdkStream() {
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).transformViaJdkStream(s -> s.map(d -> d * 2)).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).transformViaJdkStream(s -> s.map(d -> d * 2)).skip(1).count());
        assertArrayEquals(new double[] { 2, 4, 6, 8, 10 }, DoubleStream.of(1, 2, 3, 4, 5).transformViaJdkStream(s -> s.map(d -> d * 2)).toArray(), 0.0);
        assertArrayEquals(new double[] { 4, 6, 8, 10 }, DoubleStream.of(1, 2, 3, 4, 5).transformViaJdkStream(s -> s.map(d -> d * 2)).skip(1).toArray(), 0.0);
        assertEquals(N.toList(2.0, 4.0, 6.0, 8.0, 10.0), DoubleStream.of(1, 2, 3, 4, 5).transformViaJdkStream(s -> s.map(d -> d * 2)).toList());
        assertEquals(N.toList(4.0, 6.0, 8.0, 10.0), DoubleStream.of(1, 2, 3, 4, 5).transformViaJdkStream(s -> s.map(d -> d * 2)).skip(1).toList());
        assertEquals(5, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).transformViaJdkStream(s -> s.map(d -> d * 2)).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).transformViaJdkStream(s -> s.map(d -> d * 2)).skip(1).count());
        assertArrayEquals(new double[] { 2, 4, 6, 8, 10 }, DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).transformViaJdkStream(s -> s.map(d -> d * 2)).toArray(),
                0.0);
        assertArrayEquals(new double[] { 4, 6, 8, 10 },
                DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).transformViaJdkStream(s -> s.map(d -> d * 2)).skip(1).toArray(), 0.0);
        assertEquals(N.toList(2.0, 4.0, 6.0, 8.0, 10.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).transformViaJdkStream(s -> s.map(d -> d * 2)).toList());
        assertEquals(N.toList(4.0, 6.0, 8.0, 10.0), DoubleStream.of(1, 2, 3, 4, 5).map(e -> e).transformViaJdkStream(s -> s.map(d -> d * 2)).skip(1).toList());
    }

    // zipWith

    @Test
    public void testStreamCreatedAfterZipWith() {
        assertEquals(3, DoubleStream.of(1, 2, 3).zipWith(DoubleStream.of(4, 5, 6), (a, b) -> a + b).count());
        assertEquals(2, DoubleStream.of(1, 2, 3).zipWith(DoubleStream.of(4, 5, 6), (a, b) -> a + b).skip(1).count());
        assertArrayEquals(new double[] { 5, 7, 9 }, DoubleStream.of(1, 2, 3).zipWith(DoubleStream.of(4, 5, 6), (a, b) -> a + b).toArray(), 0.0);
        assertArrayEquals(new double[] { 7, 9 }, DoubleStream.of(1, 2, 3).zipWith(DoubleStream.of(4, 5, 6), (a, b) -> a + b).skip(1).toArray(), 0.0);
        assertEquals(N.toList(5.0, 7.0, 9.0), DoubleStream.of(1, 2, 3).zipWith(DoubleStream.of(4, 5, 6), (a, b) -> a + b).toList());
        assertEquals(N.toList(7.0, 9.0), DoubleStream.of(1, 2, 3).zipWith(DoubleStream.of(4, 5, 6), (a, b) -> a + b).skip(1).toList());
        assertEquals(3, DoubleStream.of(1, 2, 3).map(e -> e).zipWith(DoubleStream.of(4, 5, 6), (a, b) -> a + b).count());
        assertEquals(2, DoubleStream.of(1, 2, 3).map(e -> e).zipWith(DoubleStream.of(4, 5, 6), (a, b) -> a + b).skip(1).count());
        assertArrayEquals(new double[] { 5, 7, 9 }, DoubleStream.of(1, 2, 3).map(e -> e).zipWith(DoubleStream.of(4, 5, 6), (a, b) -> a + b).toArray(), 0.0);
        assertArrayEquals(new double[] { 7, 9 }, DoubleStream.of(1, 2, 3).map(e -> e).zipWith(DoubleStream.of(4, 5, 6), (a, b) -> a + b).skip(1).toArray(),
                0.0);
        assertEquals(N.toList(5.0, 7.0, 9.0), DoubleStream.of(1, 2, 3).map(e -> e).zipWith(DoubleStream.of(4, 5, 6), (a, b) -> a + b).toList());
        assertEquals(N.toList(7.0, 9.0), DoubleStream.of(1, 2, 3).map(e -> e).zipWith(DoubleStream.of(4, 5, 6), (a, b) -> a + b).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterZipWithDefaults() {
        assertEquals(3, DoubleStream.of(1, 2, 3).zipWith(DoubleStream.of(4, 5), 0, 10, (a, b) -> a + b).count());
        assertEquals(2, DoubleStream.of(1, 2, 3).zipWith(DoubleStream.of(4, 5), 0, 10, (a, b) -> a + b).skip(1).count());
        assertArrayEquals(new double[] { 5, 7, 13 }, DoubleStream.of(1, 2, 3).zipWith(DoubleStream.of(4, 5), 0, 10, (a, b) -> a + b).toArray(), 0.0);
        assertArrayEquals(new double[] { 7, 13 }, DoubleStream.of(1, 2, 3).zipWith(DoubleStream.of(4, 5), 0, 10, (a, b) -> a + b).skip(1).toArray(), 0.0);
        assertEquals(N.toList(5.0, 7.0, 13.0), DoubleStream.of(1, 2, 3).zipWith(DoubleStream.of(4, 5), 0, 10, (a, b) -> a + b).toList());
        assertEquals(N.toList(7.0, 13.0), DoubleStream.of(1, 2, 3).zipWith(DoubleStream.of(4, 5), 0, 10, (a, b) -> a + b).skip(1).toList());
        assertEquals(3, DoubleStream.of(1, 2, 3).map(e -> e).zipWith(DoubleStream.of(4, 5), 0, 10, (a, b) -> a + b).count());
        assertEquals(2, DoubleStream.of(1, 2, 3).map(e -> e).zipWith(DoubleStream.of(4, 5), 0, 10, (a, b) -> a + b).skip(1).count());
        assertArrayEquals(new double[] { 5, 7, 13 }, DoubleStream.of(1, 2, 3).map(e -> e).zipWith(DoubleStream.of(4, 5), 0, 10, (a, b) -> a + b).toArray(),
                0.0);
        assertArrayEquals(new double[] { 7, 13 }, DoubleStream.of(1, 2, 3).map(e -> e).zipWith(DoubleStream.of(4, 5), 0, 10, (a, b) -> a + b).skip(1).toArray(),
                0.0);
        assertEquals(N.toList(5.0, 7.0, 13.0), DoubleStream.of(1, 2, 3).map(e -> e).zipWith(DoubleStream.of(4, 5), 0, 10, (a, b) -> a + b).toList());
        assertEquals(N.toList(7.0, 13.0), DoubleStream.of(1, 2, 3).map(e -> e).zipWith(DoubleStream.of(4, 5), 0, 10, (a, b) -> a + b).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterZipWithThree() {
        assertEquals(3, DoubleStream.of(1, 2, 3).zipWith(DoubleStream.of(4, 5, 6), DoubleStream.of(7, 8, 9), (a, b, c) -> a + b + c).count());
        assertEquals(2, DoubleStream.of(1, 2, 3).zipWith(DoubleStream.of(4, 5, 6), DoubleStream.of(7, 8, 9), (a, b, c) -> a + b + c).skip(1).count());
        assertArrayEquals(new double[] { 12, 15, 18 },
                DoubleStream.of(1, 2, 3).zipWith(DoubleStream.of(4, 5, 6), DoubleStream.of(7, 8, 9), (a, b, c) -> a + b + c).toArray(), 0.0);
        assertArrayEquals(new double[] { 15, 18 },
                DoubleStream.of(1, 2, 3).zipWith(DoubleStream.of(4, 5, 6), DoubleStream.of(7, 8, 9), (a, b, c) -> a + b + c).skip(1).toArray(), 0.0);
        assertEquals(N.toList(12.0, 15.0, 18.0),
                DoubleStream.of(1, 2, 3).zipWith(DoubleStream.of(4, 5, 6), DoubleStream.of(7, 8, 9), (a, b, c) -> a + b + c).toList());
        assertEquals(N.toList(15.0, 18.0),
                DoubleStream.of(1, 2, 3).zipWith(DoubleStream.of(4, 5, 6), DoubleStream.of(7, 8, 9), (a, b, c) -> a + b + c).skip(1).toList());
        assertEquals(3, DoubleStream.of(1, 2, 3).map(e -> e).zipWith(DoubleStream.of(4, 5, 6), DoubleStream.of(7, 8, 9), (a, b, c) -> a + b + c).count());
        assertEquals(2,
                DoubleStream.of(1, 2, 3).map(e -> e).zipWith(DoubleStream.of(4, 5, 6), DoubleStream.of(7, 8, 9), (a, b, c) -> a + b + c).skip(1).count());
        assertArrayEquals(new double[] { 12, 15, 18 },
                DoubleStream.of(1, 2, 3).map(e -> e).zipWith(DoubleStream.of(4, 5, 6), DoubleStream.of(7, 8, 9), (a, b, c) -> a + b + c).toArray(), 0.0);
        assertArrayEquals(new double[] { 15, 18 },
                DoubleStream.of(1, 2, 3).map(e -> e).zipWith(DoubleStream.of(4, 5, 6), DoubleStream.of(7, 8, 9), (a, b, c) -> a + b + c).skip(1).toArray(),
                0.0);
        assertEquals(N.toList(12.0, 15.0, 18.0),
                DoubleStream.of(1, 2, 3).map(e -> e).zipWith(DoubleStream.of(4, 5, 6), DoubleStream.of(7, 8, 9), (a, b, c) -> a + b + c).toList());
        assertEquals(N.toList(15.0, 18.0),
                DoubleStream.of(1, 2, 3).map(e -> e).zipWith(DoubleStream.of(4, 5, 6), DoubleStream.of(7, 8, 9), (a, b, c) -> a + b + c).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterZipWithThreeDefaults() {
        assertEquals(3, DoubleStream.of(1, 2, 3).zipWith(DoubleStream.of(4, 5), DoubleStream.of(7), 0, 10, 20, (a, b, c) -> a + b + c).count());
        assertEquals(2, DoubleStream.of(1, 2, 3).zipWith(DoubleStream.of(4, 5), DoubleStream.of(7), 0, 10, 20, (a, b, c) -> a + b + c).skip(1).count());
        assertArrayEquals(new double[] { 12, 27.0, 33.0 },
                DoubleStream.of(1, 2, 3).zipWith(DoubleStream.of(4, 5), DoubleStream.of(7), 0, 10, 20, (a, b, c) -> a + b + c).toArray(), 0.0);
        assertArrayEquals(new double[] { 27.0, 33.0 },
                DoubleStream.of(1, 2, 3).zipWith(DoubleStream.of(4, 5), DoubleStream.of(7), 0, 10, 20, (a, b, c) -> a + b + c).skip(1).toArray(), 0.0);
        assertEquals(N.toList(12.0, 27.0, 33.0),
                DoubleStream.of(1, 2, 3).zipWith(DoubleStream.of(4, 5), DoubleStream.of(7), 0, 10, 20, (a, b, c) -> a + b + c).toList());
        assertEquals(N.toList(27.0, 33.0),
                DoubleStream.of(1, 2, 3).zipWith(DoubleStream.of(4, 5), DoubleStream.of(7), 0, 10, 20, (a, b, c) -> a + b + c).skip(1).toList());
        assertEquals(3, DoubleStream.of(1, 2, 3).map(e -> e).zipWith(DoubleStream.of(4, 5), DoubleStream.of(7), 0, 10, 20, (a, b, c) -> a + b + c).count());
        assertEquals(2,
                DoubleStream.of(1, 2, 3).map(e -> e).zipWith(DoubleStream.of(4, 5), DoubleStream.of(7), 0, 10, 20, (a, b, c) -> a + b + c).skip(1).count());
        assertArrayEquals(new double[] { 12.0, 27.0, 33.0 },
                DoubleStream.of(1, 2, 3).map(e -> e).zipWith(DoubleStream.of(4, 5), DoubleStream.of(7), 0, 10, 20, (a, b, c) -> a + b + c).toArray(), 0.0);
        assertArrayEquals(new double[] { 27.0, 33.0 },
                DoubleStream.of(1, 2, 3).map(e -> e).zipWith(DoubleStream.of(4, 5), DoubleStream.of(7), 0, 10, 20, (a, b, c) -> a + b + c).skip(1).toArray(),
                0.0);
        assertEquals(N.toList(12.0, 27.0, 33.0),
                DoubleStream.of(1, 2, 3).map(e -> e).zipWith(DoubleStream.of(4, 5), DoubleStream.of(7), 0, 10, 20, (a, b, c) -> a + b + c).toList());
        assertEquals(N.toList(27.0, 33.0),
                DoubleStream.of(1, 2, 3).map(e -> e).zipWith(DoubleStream.of(4, 5), DoubleStream.of(7), 0, 10, 20, (a, b, c) -> a + b + c).skip(1).toList());
    }

    // ---- deep review 2026-11-02b G120 begin ----
    // G120-06 (pin): DoubleStream.of(DoubleBuffer) for a buffer without an accessible array (direct, read-only, sliced, view of a heap
    // ByteBuffer) reads the window [position, limit) through a dedicated iterator; toArray()/toList() fill an exact-size
    // array with the same get(i) reads. Results, laziness (live view), window snapshot and iterator states must match element-wise traversal.
    @Test
    public void testOfDoubleBuffer_nonArrayBufferTerminalsMatchElementwise_r116() {
        final double[] content = { 10, Double.NaN, -0.0d, 0.0d, Double.MAX_VALUE, -1.5d, 5, 5, Double.NEGATIVE_INFINITY, -7, 2, 1 };

        for (int kind = 0; kind < 5; kind++) {
            for (int from = 0; from <= content.length; from++) {
                for (int to = from; to <= content.length; to++) {
                    final double[] expected = Arrays.copyOfRange(content, from, to);
                    final java.nio.DoubleBuffer buf = g120DoubleBuffer(kind, content, from, to);

                    assertFalse(buf.hasArray());
                    assertArrayEquals(expected, DoubleStream.of(buf).toArray());
                    assertArrayEquals(expected, DoubleStream.of(buf).toDoubleList().toArray());
                    assertEquals(expected.length, DoubleStream.of(buf).count());
                    assertArrayEquals(g120DoubleSuffix(expected, 3), DoubleStream.of(buf).skip(3).toArray());
                    assertArrayEquals(g120DoubleSorted(expected), DoubleStream.of(buf).sorted().toArray());

                    final com.landawn.abacus.util.DoubleList list = DoubleStream.of(buf).toDoubleList();
                    list.add((double) 42); // a fresh, mutable list
                    assertEquals(expected.length + 1, list.size());

                    for (int consumed = 0; consumed <= expected.length; consumed++) {
                        final DoubleIterator iter = DoubleStream.of(buf).iterator();

                        for (int n = 0; n < consumed; n++) {
                            assertEquals(expected[n], iter.nextDouble());
                        }

                        final boolean viaArray = (consumed + from + kind) % 2 == 0;
                        final double[] rest = viaArray ? iter.toArray() : iter.toList().toArray();
                        assertArrayEquals(g120DoubleSuffix(expected, consumed), rest);
                        assertFalse(iter.hasNext());
                        assertEquals(0, iter.toList().size());
                        assertThrows(NoSuchElementException.class, iter::nextDouble);

                        if (expected.length > 0) {
                            // an exhausted iterator returns the shared empty array, as the element-wise toArray() did
                            org.junit.jupiter.api.Assertions.assertSame(com.landawn.abacus.util.N.EMPTY_DOUBLE_ARRAY, iter.toArray());
                        } else {
                            assertEquals(0, iter.toArray().length);
                        }
                    }

                    final DoubleIteratorEx iterEx = (DoubleIteratorEx) DoubleStream.of(buf).iterator();
                    iterEx.advance(2);
                    assertArrayEquals(g120DoubleSuffix(expected, 2), iterEx.toArray());
                }
            }
        }

        // live view of the window taken at the call: later writes are seen, later position/limit changes are not
        final java.nio.DoubleBuffer direct = java.nio.ByteBuffer.allocateDirect(6 * 8).asDoubleBuffer();
        direct.put(new double[] { 1, 2, 3, 4, 5, 6 });
        direct.position(1);
        direct.limit(5);

        final DoubleStream stream = DoubleStream.of(direct);
        direct.put(4, (double) 40);
        direct.clear();
        direct.limit(0);

        assertArrayEquals(new double[] { 2, 3, 4, 40 }, stream.toArray());
        assertEquals(0, direct.position());
        assertEquals(0, direct.limit());
    }

    private static java.nio.DoubleBuffer g120DoubleBuffer(final int kind, final double[] content, final int from, final int to) {
        final java.nio.DoubleBuffer buf;

        if (kind == 0) {
            buf = java.nio.ByteBuffer.allocateDirect(content.length * 8).asDoubleBuffer().put(content);
        } else if (kind == 1) {
            buf = java.nio.DoubleBuffer.wrap(content.clone()).asReadOnlyBuffer();
        } else if (kind == 2) {
            final java.nio.DoubleBuffer outer = java.nio.ByteBuffer.allocateDirect((content.length + 3) * 8).asDoubleBuffer();
            outer.position(2);
            outer.put(content);
            outer.position(2);
            outer.limit(2 + content.length);
            buf = outer.slice();
        } else if (kind == 3) {
            buf = java.nio.ByteBuffer.allocateDirect(content.length * 8).asDoubleBuffer().put(content).asReadOnlyBuffer();
        } else {
            buf = java.nio.ByteBuffer.allocate(content.length * 8).order(java.nio.ByteOrder.LITTLE_ENDIAN).asDoubleBuffer().put(content);
        }

        buf.limit(to);
        buf.position(from);

        return buf;
    }

    private static double[] g120DoubleSuffix(final double[] a, final int k) {
        return Arrays.copyOfRange(a, Math.min(k, a.length), a.length);
    }

    private static double[] g120DoubleSorted(final double[] a) {
        final double[] copy = a.clone();
        Arrays.sort(copy);
        return copy;
    }

    // ---- deep review 2026-11-02b G120 end ----
    // ---- deep review 2026-11-02b G124 begin ----
    // G124: a buffer without an accessible array keeps the close-handler shape of the former
    // IntStream.range(position, limit).mapToDouble(view::get) stream: exactly one (run-once, no-op) close handler.
    @Test
    public void testOfDoubleBuffer_nonArrayBufferKeepsRangeCloseHandler_r116() {
        final java.nio.DoubleBuffer direct = java.nio.ByteBuffer.allocateDirect(4 * 8).asDoubleBuffer();
        direct.put(new double[] { (double) 1, (double) 2, (double) 3, (double) 4 });
        direct.position(1);
        final java.nio.DoubleBuffer emptyWindow = direct.duplicate();
        emptyWindow.position(4);

        for (final java.nio.DoubleBuffer buf : java.util.List.of(direct, emptyWindow)) {
            // closing the JDK view closes the source stream, as for every stream that has close handlers
            final DoubleStream source = DoubleStream.of(buf);
            source.toJdkStream().close();
            org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, source::count);

            // what iterator()'s "Remember to close" warning checks
            final DoubleStream stream = DoubleStream.of(buf);
            org.junit.jupiter.api.Assertions.assertFalse(StreamBase.isEmptyCloseHandlers(stream.closeHandlers()));
            org.junit.jupiter.api.Assertions.assertEquals(1, stream.closeHandlers().size());

            // handlers registered later run once, in order; a failing one does not stop the others
            final java.util.List<String> calls = new java.util.ArrayList<>();
            final DoubleStream withHandlers = DoubleStream.of(buf).onClose(() -> calls.add("a")).onClose(() -> {
                calls.add("b");
                throw new IllegalStateException("b");
            }).onClose(() -> calls.add("c"));
            org.junit.jupiter.api.Assertions.assertEquals("b",
                    org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, withHandlers::close).getMessage());
            withHandlers.close();
            org.junit.jupiter.api.Assertions.assertEquals(java.util.List.of("a", "b", "c"), calls);
            org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, withHandlers::count);
        }

        org.junit.jupiter.api.Assertions.assertArrayEquals(new double[] { (double) 2, (double) 3, (double) 4 }, DoubleStream.of(direct).toArray());
    }
    // ---- deep review 2026-11-02b G124 end ----

    // ---- re-review 2026-11-03 R04 begin ----
    // R04 (pin): DoubleStream.of(DoubleBuffer) for a buffer without an accessible array counts and skips by moving the cursor of its
    // window iterator instead of reading every skipped element. Pinned for every window, read position and skip length:
    // count(), advance(n) (negative, zero, inside, exactly to and past the end, Long.MAX_VALUE), the elements read after
    // it, the stream-level skip/step/count, the failure-atomic advance flag, and the live view of elements not yet read.
    @Test
    public void testOfDoubleBuffer_nonArrayBufferCountAndAdvanceMoveCursor_r116() {
        final double[] content = { 1.5, -0.0, Double.NaN, 0d, -1d, 5d, 5d, 3.25, Double.MAX_VALUE, -7d, 2d, 1d };

        for (int kind = 0; kind < 2; kind++) {
            for (int from = 0; from <= content.length; from++) {
                for (int to = from; to <= content.length; to++) {
                    final double[] expected = java.util.Arrays.copyOfRange(content, from, to);
                    final java.nio.DoubleBuffer buf = r04Buffer(kind, content, from, to);
                    org.junit.jupiter.api.Assertions.assertFalse(buf.hasArray());

                    org.junit.jupiter.api.Assertions.assertEquals(expected.length, DoubleStream.of(buf).count());

                    for (int k = 0; k <= expected.length + 1; k++) {
                        final int start = Math.min(k, expected.length);
                        final double[] rest = java.util.Arrays.copyOfRange(expected, start, expected.length);
                        org.junit.jupiter.api.Assertions.assertEquals(rest.length, DoubleStream.of(buf).skip(k).count());
                        org.junit.jupiter.api.Assertions.assertArrayEquals(rest, DoubleStream.of(buf).skip(k).toArray());
                    }

                    org.junit.jupiter.api.Assertions.assertArrayEquals(r04Step(expected, 3), DoubleStream.of(buf).step(3).toArray());

                    for (int consumed = 0; consumed <= expected.length; consumed++) {
                        final int remaining = expected.length - consumed;

                        for (final long n : new long[] { -1, 0, 1, 2, remaining, remaining + 1L, Long.MAX_VALUE }) {
                            final int next = consumed + (int) Math.min(Math.max(n, 0), remaining);
                            final DoubleIteratorEx iter = (DoubleIteratorEx) DoubleStream.of(buf).iterator();

                            if (expected.length > 0) {
                                org.junit.jupiter.api.Assertions.assertTrue(iter.supportsFailureAtomicAdvance());
                            }

                            for (int i = 0; i < consumed; i++) {
                                org.junit.jupiter.api.Assertions.assertEquals(expected[i], iter.nextDouble());
                            }

                            iter.advance(n);

                            for (int i = next; i < expected.length; i++) {
                                org.junit.jupiter.api.Assertions.assertTrue(iter.hasNext());
                                org.junit.jupiter.api.Assertions.assertEquals(expected[i], iter.nextDouble());
                            }

                            org.junit.jupiter.api.Assertions.assertFalse(iter.hasNext());
                            org.junit.jupiter.api.Assertions.assertEquals(0, iter.count());
                            org.junit.jupiter.api.Assertions.assertThrows(java.util.NoSuchElementException.class, iter::nextDouble);

                            final DoubleIteratorEx counted = (DoubleIteratorEx) DoubleStream.of(buf).iterator();

                            for (int i = 0; i < consumed; i++) {
                                counted.nextDouble();
                            }

                            counted.advance(n);
                            org.junit.jupiter.api.Assertions.assertEquals(expected.length - next, counted.count());
                            org.junit.jupiter.api.Assertions.assertFalse(counted.hasNext());
                            counted.advance(1);
                            org.junit.jupiter.api.Assertions.assertEquals(0, counted.count());
                        }
                    }
                }
            }
        }

        // A skip moves the cursor only: an element written after the skip is read live, a skipped one is never read.
        final java.nio.DoubleBuffer live = r04Buffer(1, content, 0, 6);
        final DoubleIteratorEx liveIter = (DoubleIteratorEx) DoubleStream.of(live).iterator();
        liveIter.advance(2);
        live.put(1, 77.5);
        live.put(3, 88.5);
        org.junit.jupiter.api.Assertions.assertEquals(content[2], liveIter.nextDouble());
        org.junit.jupiter.api.Assertions.assertEquals(88.5, liveIter.nextDouble());
        org.junit.jupiter.api.Assertions.assertEquals(2, liveIter.count());
        org.junit.jupiter.api.Assertions.assertFalse(liveIter.hasNext());
    }

    private static java.nio.DoubleBuffer r04Buffer(final int kind, final double[] content, final int from, final int to) {
        // kind 0: read-only view of a heap array; kind 1: writable view of direct memory. Neither exposes an array.
        final java.nio.DoubleBuffer buf = kind == 0 ? java.nio.DoubleBuffer.wrap(content.clone()).asReadOnlyBuffer()
                : java.nio.ByteBuffer.allocateDirect(content.length * 8).asDoubleBuffer().put(content).clear();
        buf.limit(to);
        buf.position(from);
        return buf;
    }

    private static double[] r04Step(final double[] a, final int step) {
        final double[] result = new double[(a.length + step - 1) / step];

        for (int i = 0; i < result.length; i++) {
            result[i] = a[i * step];
        }

        return result;
    }
    // ---- re-review 2026-11-03 R04 end ----

    @Test
    public void testFromJdkStreamNextWithoutHasNext() {
        final DoubleIterator iter = DoubleStream.from(java.util.stream.DoubleStream.of(1.0, 2.0)).iterator();
        assertEquals(1.0, iter.nextDouble());
        assertEquals(2.0, iter.nextDouble());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testFromJdkStreamAdvance() {
        final DoubleIteratorEx iter = DoubleStream.from(java.util.stream.DoubleStream.of(1.0, 2.0, 3.0, 4.0)).iteratorEx();
        iter.advance(0);
        iter.advance(1);
        assertEquals(2.0, iter.nextDouble());
        iter.advance(1);
        assertEquals(4.0, iter.nextDouble());
        assertFalse(iter.hasNext());

        final DoubleIteratorEx iter2 = DoubleStream.from(java.util.stream.DoubleStream.of(1.0, 2.0)).iteratorEx();
        assertEquals(2, iter2.count());
        iter2.advance(5);
        assertFalse(iter2.hasNext());
    }

    @Test
    public void testOfNulls() {
        assertEquals(0, DoubleStream.of((DoubleBuffer) null).count());
        assertEquals(0, DoubleStream.of((DoubleIterator) null).count());
        assertEquals(0, DoubleStream.of((OptionalDouble) null).count());
        assertEquals(0, DoubleStream.of((java.util.OptionalDouble) null).count());
    }

    @Test
    public void testFlattenEdgeCases() {
        assertEquals(0, DoubleStream.flatten(new double[0][], true).count());
        assertArrayEquals(new double[] { 1, 2 }, DoubleStream.flatten(new double[][] { { 1, 2 } }, true).toArray());
        assertEquals(0, DoubleStream.flatten(new double[0][], 0.0, true).count());
        assertArrayEquals(new double[] { 1, 2 }, DoubleStream.flatten(new double[][] { { 1, 2 } }, 0.0, false).toArray());
        assertEquals(0, DoubleStream.flatten(new double[][] { {}, {} }, 0.0, false).count());
    }

    @Test
    public void testFlattenAlignedVerticalWithNullRow() {
        final double[][] a = { { 1, 2 }, null, { 3 } };
        assertArrayEquals(new double[] { 1, 0, 3, 2, 0, 0 }, DoubleStream.flatten(a, 0.0, true).toArray());
        final DoubleIteratorEx iter = DoubleStream.flatten(a, 0.0, true).iteratorEx();
        while (iter.hasNext()) {
            iter.nextDouble();
        }
        assertEquals(0, iter.toList().size());
        assertThrows(NoSuchElementException.class, iter::nextDouble);
    }

    @Test
    public void testFlattenAlignedHorizontalIteration() {
        final double[][] a = { { 1, 2 }, null, { 3 } };
        final DoubleIteratorEx iter = DoubleStream.flatten(a, 9.0, false).iteratorEx();
        final List<Double> list = new ArrayList<>();
        while (iter.hasNext()) {
            list.add(iter.nextDouble());
        }
        assertEquals(Arrays.asList(1.0, 2.0, 9.0, 9.0, 3.0, 9.0), list);
        assertThrows(NoSuchElementException.class, iter::nextDouble);
        assertEquals(0, iter.toList().size());
    }

    @Test
    public void testRepeatAdvanceNonPositive() {
        final DoubleIteratorEx iter = DoubleStream.repeat(1.5, 30).iteratorEx();
        iter.advance(0);
        iter.advance(-1);
        assertEquals(30, iter.count());
    }

    @Test
    public void testConcatEmpty() {
        assertEquals(0, DoubleStream.concat(new double[0][]).count());
        assertEquals(0, DoubleStream.concat(new DoubleIterator[0]).count());
        assertEquals(0, DoubleStream.concat(new DoubleStream[0]).count());
        assertEquals(0, DoubleStream.concat(Collections.<double[]> emptyList()).count());
        assertEquals(0, DoubleStream.concat(Collections.<DoubleStream> emptySet()).count());
    }

    @Test
    public void testConcatListWithNullAndLongArrays() {
        final List<double[]> onlyNull = new ArrayList<>();
        onlyNull.add(null);
        assertFalse(DoubleStream.concat(onlyNull).iterator().hasNext());

        final double[] big = new double[20];
        Arrays.fill(big, 2.0);
        final List<double[]> list = Arrays.asList(new double[] { 1 }, big);
        assertEquals(21, DoubleStream.concat(list).toList().size());
    }

    @Test
    public void testConcatIteratorsWithNull() {
        final List<DoubleIterator> list = new ArrayList<>();
        list.add(null);
        assertFalse(DoubleStream.concatIterators(list).iterator().hasNext());
    }

    @Test
    public void testConcatIteratorsSnapshotAndNullEntries() {
        final List<DoubleIterator> mutable = new ArrayList<>();
        mutable.add(null);
        mutable.add(DoubleIterator.of(1d, 2d));
        mutable.add(null);
        mutable.add(DoubleIterator.of(3d));
        mutable.add(null);

        final DoubleStream stream = DoubleStream.concatIterators(mutable);
        // Mutating/clearing the source collection after stream creation must not affect traversal
        mutable.clear();
        mutable.add(DoubleIterator.of(99d));

        assertArrayEquals(new double[] { 1d, 2d, 3d }, stream.toArray());

        // Collection containing only null iterators yields empty stream
        assertArrayEquals(new double[0], DoubleStream.concatIterators(Arrays.<DoubleIterator> asList(null, null)).toArray());
    }

    @Test
    public void testZipEmptyAndExhaustedToList() {
        assertEquals(0, DoubleStream.zip(new double[0], new double[] { 1 }, (x, y) -> x + y).count());
        assertEquals(0, DoubleStream.zip(new double[] { 1 }, new double[0], new double[] { 1 }, (x, y, z) -> x + y + z).count());
        assertEquals(0, DoubleStream.zip(new double[0], new double[0], 0, 0, (x, y) -> x + y).count());
        assertEquals(0, DoubleStream.zip(new double[0], new double[0], new double[0], 0, 0, 0, (x, y, z) -> x + y + z).count());

        final DoubleIteratorEx it2 = DoubleStream.zip(new double[] { 1 }, new double[] { 2 }, (x, y) -> x + y).iteratorEx();
        assertEquals(3.0, it2.nextDouble());
        assertEquals(0, it2.toList().size());

        final DoubleIteratorEx it3 = DoubleStream.zip(new double[] { 1 }, new double[] { 2 }, new double[] { 3 }, (x, y, z) -> x + y + z).iteratorEx();
        assertEquals(6.0, it3.nextDouble());
        assertEquals(0, it3.toList().size());

        final DoubleIteratorEx it4 = DoubleStream.zip(new double[] { 1 }, new double[0], 0, 5, (x, y) -> x + y).iteratorEx();
        assertEquals(6.0, it4.nextDouble());
        assertEquals(0, it4.toList().size());

        final DoubleIteratorEx it5 = DoubleStream.zip(new double[] { 1 }, new double[0], new double[0], 0, 5, 7, (x, y, z) -> x + y + z).iteratorEx();
        assertEquals(13.0, it5.nextDouble());
        assertEquals(0, it5.toList().size());
    }

    @Test
    public void testZipNullIterators() {
        assertEquals(0, DoubleStream.zip((DoubleIterator) null, (DoubleIterator) null, (x, y) -> x + y).count());
        assertEquals(0, DoubleStream.zip((DoubleIterator) null, null, (DoubleIterator) null, (x, y, z) -> x + y + z).count());
        assertEquals(0, DoubleStream.zip((DoubleIterator) null, (DoubleIterator) null, 0, 0, (x, y) -> x + y).count());
        assertEquals(0, DoubleStream.zip((DoubleIterator) null, null, null, 0, 0, 0, (x, y, z) -> x + y + z).count());
    }

    @Test
    public void testMergeEdgeCases() {
        assertArrayEquals(new double[] { 1, 2 }, DoubleStream.merge(new double[0], new double[] { 1, 2 }, (x, y) -> MergeResult.TAKE_FIRST).toArray());
        assertArrayEquals(new double[] { 1, 2 }, DoubleStream.merge(new double[] { 1, 2 }, new double[0], (x, y) -> MergeResult.TAKE_FIRST).toArray());

        final DoubleIteratorEx it = DoubleStream.merge(new double[] { 1 }, new double[] { 2 }, (x, y) -> MergeResult.TAKE_FIRST).iteratorEx();
        assertEquals(1.0, it.nextDouble());
        assertEquals(1, it.toList().size());
        assertEquals(0, it.toList().size());

        final DoubleIterator mi = DoubleStream.merge((DoubleIterator) null, (DoubleIterator) null, (x, y) -> MergeResult.TAKE_FIRST).iterator();
        assertFalse(mi.hasNext());
        assertThrows(NoSuchElementException.class, mi::nextDouble);

        final DoubleIterator mi2 = DoubleStream
                .merge(DoubleIterator.of(new double[] { 5 }), DoubleIterator.of(new double[] { 1, 2 }), (x, y) -> MergeResult.TAKE_FIRST)
                .iterator();
        assertEquals(5.0, mi2.nextDouble());
        assertEquals(1.0, mi2.nextDouble());
        assertEquals(2.0, mi2.nextDouble());
        assertTrue(!mi2.hasNext());
    }

    @Test
    public void testRepeatHugeToArrayRejected() {
        final DoubleIteratorEx iter = DoubleStream.repeat(1.0, Long.MAX_VALUE).iteratorEx();
        assertThrows(IllegalStateException.class, iter::toArray);
    }

    private static ArrayDoubleStream sorted2(final double... a) {
        return new ArrayDoubleStream(a, true, null);
    }

    @Test
    public void testConstructorWithCloseHandlers() {
        assertArrayEquals(new double[] { 1, 2 }, new ArrayDoubleStream(new double[] { 1, 2 }, null).toArray(), 0.0);
    }

    @Test
    public void testFlatMapWithNullMappedStream() {
        assertArrayEquals(new double[] { 1, 1, 3, 3 },
                new ArrayDoubleStream(new double[] { 1, 2, 3 }).flatMap(x -> x == 2 ? null : DoubleStream.of(x, x)).toArray(), 0.0);
    }

    @Test
    public void testTopZero() {
        assertEquals(0, new ArrayDoubleStream(new double[] { 1, 2 }).top(0, Comparator.naturalOrder()).count());
    }

    @Test
    public void testSortedMinMaxKthLargest() {
        assertEquals(1.0, sorted2(1, 2, 3).min().getAsDouble(), 0.0);
        assertTrue(Double.isNaN(sorted2(1, 2, Double.NaN).min().getAsDouble()));
        assertEquals(3.0, sorted2(1, 2, 3).max().getAsDouble(), 0.0);
        assertEquals(2.0, sorted2(1, 2, 3).kthLargest(2).getAsDouble(), 0.0);
        assertFalse(sorted2(1, 2, 3).kthLargest(4).isPresent());
    }

    @Test
    public void testParallelToJdkStreamWithoutCloseHandlers() {
        assertEquals(6.0, new ArrayDoubleStream(new double[] { 1, 2, 3 }).parallel().toJdkStream().sum(), 0.0);
    }

    @Test
    public void testCycledZero() {
        assertEquals(0, new ArrayDoubleStream(new double[] { 1, 2 }).cycled(0).count());
    }

    @Test
    public void testConcatListFailureRecoveryOnSkip() {
        final List<double[]> flaky = new ArrayList<double[]>() {
            private static final long serialVersionUID = 1L;

            @Override
            public Iterator<double[]> iterator() {
                return new Iterator<double[]>() {
                    private int step = 0;
                    private boolean failedOnce = false;

                    @Override
                    public boolean hasNext() {
                        if (step == 1 && !failedOnce) {
                            failedOnce = true;
                            throw new IllegalStateException("chunk 2 unavailable");
                        }
                        return step < 2;
                    }

                    @Override
                    public double[] next() {
                        if (!hasNext()) {
                            throw new NoSuchElementException();
                        }
                        return step++ == 0 ? new double[] { 1.0, 2.0 } : new double[] { 3.0, 4.0, 5.0 };
                    }
                };
            }
        };
        flaky.add(new double[] { 1.0, 2.0 });
        flaky.add(new double[] { 3.0, 4.0, 5.0 });

        final DoubleIterator iter = DoubleStream.concat(flaky).skip(3).iterator();
        assertThrows(IllegalStateException.class, iter::hasNext);
        assertTrue(iter.hasNext());
        assertEquals(4.0, iter.nextDouble(), 0.0);
        assertEquals(5.0, iter.nextDouble(), 0.0);
        assertFalse(iter.hasNext());

        final DoubleIteratorEx direct = DoubleStream.concat(Arrays.asList(new double[] { 1.0, 2.0 }, new double[] { 3.0, 4.0, 5.0 })).iteratorEx();
        assertFalse(direct.supportsFailureAtomicAdvance());
        direct.advance(3);
        assertArrayEquals(new double[] { 4.0, 5.0 }, direct.toArray(), 0.0);

        // advance() itself (used by step() and by direct callers, not by skip()) consumes whole chunks: when fetching
        // the next chunk fails, the position stays after the chunks already consumed and the next pull resumes there.
        final DoubleIteratorEx flakyAdvance = DoubleStream.concat(flaky).iteratorEx();
        assertThrows(IllegalStateException.class, () -> flakyAdvance.advance(3));
        assertEquals(3.0, flakyAdvance.nextDouble(), 0.0);
    }

    // Tagged "slow-test": this is a complexity check on a timer (an element-by-element advance would need minutes
    // and, being a CPU loop, cannot be interrupted by the timeout), so it stays out of the regular suite
    // (AbacusCoreTestSuite excludes "slow-test"). Run it directly when changing concat(List).
    @org.junit.jupiter.api.Tag("slow-test")
    @Test
    public void testConcatListBulkAdvanceSkipsWholeChunks() {
        // advance() skips the rest of a chunk in one step instead of pulling it element by element: 10^11 elements
        // (one shared row repeated 10^6 times) are skipped in milliseconds, while an element-by-element advance (the
        // r144 behaviour) needs minutes. step() reaches the same advance() for its gap.
        final double[] row = new double[100_000];
        for (int i = 0; i < row.length; i++) {
            row[i] = i;
        }
        final List<double[]> rows = java.util.Collections.nCopies(1_000_000, row);
        final long total = (long) row.length * rows.size();
        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(10), () -> {
            final DoubleIteratorEx bulk = DoubleStream.concat(rows).iteratorEx();
            bulk.advance(total - 2);
            assertArrayEquals(new double[] { row[row.length - 2], row[row.length - 1] }, bulk.toArray());
            assertArrayEquals(new double[] { row[0], row[row.length - 1] }, DoubleStream.concat(rows).step(total - 1).toArray());
        });
    }

    @Test
    public void testConcatCollectionReentrantCloseWithThreeStreams() {
        final DoubleIterator[] iterHolder = new DoubleIterator[1];
        final AtomicInteger s1CloseCount = new AtomicInteger();
        final AtomicInteger s2CloseCount = new AtomicInteger();
        final AtomicInteger s3CloseCount = new AtomicInteger();

        final DoubleStream s1 = DoubleStream.of(1.0).onClose(() -> {
            s1CloseCount.incrementAndGet();
            iterHolder[0].hasNext();
        });
        final DoubleStream s2 = DoubleStream.of(2.0, 3.0).onClose(s2CloseCount::incrementAndGet);
        final DoubleStream s3 = DoubleStream.of(4.0, 5.0).onClose(s3CloseCount::incrementAndGet);

        try (DoubleStream concat = DoubleStream.concat(Arrays.asList(s1, s2, s3))) {
            final DoubleIterator iter = concat.iterator();
            iterHolder[0] = iter;

            assertEquals(1.0, iter.nextDouble(), 0.0);
            assertTrue(iter.hasNext());
            assertEquals(1, s1CloseCount.get());
            assertEquals(0, s2CloseCount.get());
            assertEquals(2.0, iter.nextDouble(), 0.0);
            assertEquals(3.0, iter.nextDouble(), 0.0);
            assertTrue(iter.hasNext());
            assertEquals(1, s2CloseCount.get());
            assertEquals(4.0, iter.nextDouble(), 0.0);
            assertEquals(5.0, iter.nextDouble(), 0.0);
            assertFalse(iter.hasNext());
        }
        assertEquals(1, s1CloseCount.get());
        assertEquals(1, s2CloseCount.get());
        assertEquals(1, s3CloseCount.get());

        final DoubleIterator[] iterHolder2 = new DoubleIterator[1];
        final double[] reentrantVal = new double[1];
        final AtomicInteger s2CloseCount2 = new AtomicInteger();
        final DoubleStream a1 = DoubleStream.of(10.0).onClose(() -> reentrantVal[0] = iterHolder2[0].nextDouble());
        final DoubleStream a2 = DoubleStream.of(20.0).onClose(s2CloseCount2::incrementAndGet);
        final DoubleStream a3 = DoubleStream.of(30.0);

        try (DoubleStream concat2 = DoubleStream.concat(Arrays.asList(a1, a2, a3))) {
            final DoubleIterator iter2 = concat2.iterator();
            iterHolder2[0] = iter2;

            assertEquals(10.0, iter2.nextDouble(), 0.0);
            assertTrue(iter2.hasNext());
            assertEquals(20.0, reentrantVal[0], 0.0);
            assertEquals(1, s2CloseCount2.get());
            assertEquals(30.0, iter2.nextDouble(), 0.0);
            assertFalse(iter2.hasNext());
        }
    }
}
