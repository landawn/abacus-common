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

package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntPredicate;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Deep review 2026-12-04, group G24: ParallelArrayIntStream. Under the ITERATOR split strategy the filter now claims runs
 * of consecutive indices instead of one index at a time; the tests check it over short and long ranges (more than 256
 * elements per worker, where a run spans many indices) and measure it.
 */
public class DeepReview20261204G24Test extends TestBase {

    private static int[] range(final int n) {
        final int[] a = new int[n];

        for (int i = 0; i < n; i++) {
            a[i] = i;
        }

        return a;
    }

    private static ParallelArrayIntStream parallel(final int[] a, final int fromIndex, final int toIndex, final int threads, final SplitStrategy strategy) {
        return new ParallelArrayIntStream(a, fromIndex, toIndex, false, threads, strategy, null, false, null);
    }

    private static int[] sorted(final int[] a) {
        Arrays.sort(a);
        return a;
    }

    private static int[] sequentialFilter(final int[] a, final int fromIndex, final int toIndex, final IntPredicate predicate) {
        return Arrays.stream(a, fromIndex, toIndex).filter(predicate::test).toArray();
    }

    /**
     * Every element of the range, and only those, is tested exactly once and the matches are the sequential ones - for
     * ranges that do not start at 0, whose length is not a multiple of the thread count, that are long (thousands of
     * elements per worker) or short, and with more workers than elements left at the end of the range.
     */
    @Test
    public void testFilterTestsEveryElementOfTheRangeOnce() {
        final int[] a = range(100_003);
        final int[][] ranges = { { 0, a.length }, { 7, a.length - 5 }, { 1_000, 1_000 + 257 * 4 + 3 }, { 3, 300 }, { 0, 2 } };
        final IntPredicate[] predicates = { v -> v % 7 == 0, v -> true, v -> false, v -> v == 299 };

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            for (final int threads : new int[] { 2, 3, 4, 8 }) {
                for (final int[] range : ranges) {
                    for (int p = 0; p < predicates.length; p++) {
                        final IntPredicate predicate = predicates[p];
                        final String ctx = strategy + ", threads=" + threads + ", range=" + Arrays.toString(range) + ", predicate#" + p;
                        final AtomicInteger tests = new AtomicInteger();

                        final int[] actual = parallel(a, range[0], range[1], threads, strategy).filter(v -> {
                            tests.incrementAndGet();
                            return predicate.test(v);
                        }).toArray();

                        assertArrayEquals(sequentialFilter(a, range[0], range[1], predicate), sorted(actual), ctx);
                        assertEquals(range[1] - range[0], tests.get(), ctx);
                    }
                }
            }
        }
    }

    /**
     * Measures the filter with a predicate that rejects every element (nothing reaches the buffer) per split strategy.
     * Not a unit test: it prints the timings only.
     */
    @Tag("slow-test")
    @Test
    public void testFilterCostPerElement() {
        final int n = 4_000_000;
        final int[] a = range(n);
        long sink = 0;

        for (int round = 0; round < 8; round++) {
            final StringBuilder sb = new StringBuilder("round " + round + ":");

            for (final SplitStrategy strategy : SplitStrategy.values()) {
                final long t0 = System.nanoTime();
                sink += parallel(a, 0, n, 4, strategy).filter(v -> v == -1).count();
                final long t1 = System.nanoTime();
                sb.append(' ').append(strategy).append('=').append((t1 - t0) * 10 / n / 10.0).append(" ns/element");
            }

            System.out.println(sb);
        }

        assertEquals(0, sink);
    }
}
