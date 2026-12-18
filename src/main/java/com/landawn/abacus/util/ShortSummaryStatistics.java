/*
 * Copyright (C) 2018, 2019 HaiYang Li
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

import java.util.Locale;

import com.landawn.abacus.util.function.ShortConsumer;

/**
 * A state object for collecting statistics such as count, min, max, sum, and average for {@code short} values.
 * This class is designed to work with streams of short values, providing a way to compute
 * multiple statistics in a single pass.
 *
 * <p>This class is mutable and not thread-safe. A parallel computation can accumulate into
 * thread-confined instances and merge them with {@link #combine(ShortSummaryStatistics)}.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * ShortSummaryStatistics stats = new ShortSummaryStatistics();
 * short[] values = {10, 20, 30, 40, 50};
 * for (short value : values) {
 *     stats.accept(value);
 * }
 *
 * System.out.println("Count: " + stats.getCount());      // prints 5
 * System.out.println("Sum: " + stats.getSum());          // prints 150
 * System.out.println("Min: " + stats.getMin());          // prints 10
 * System.out.println("Max: " + stats.getMax());          // prints 50
 * System.out.println("Average: " + stats.getAverage());  // prints 30.0
 * }</pre>
 *
 * @see java.util.IntSummaryStatistics
 * @see java.util.LongSummaryStatistics
 * @see java.util.DoubleSummaryStatistics
 */
public class ShortSummaryStatistics implements ShortConsumer {

    private long count;

    private long sum;

    private short min = Short.MAX_VALUE;

    private short max = Short.MIN_VALUE;

    /**
     * Constructs an empty instance with zero count, zero sum,
     * {@code Short.MAX_VALUE} min, and {@code Short.MIN_VALUE} max.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortSummaryStatistics stats = new ShortSummaryStatistics();
     * }</pre>
     *
     */
    public ShortSummaryStatistics() {
    }

    /**
     * Constructs an instance with the specified count, min, max, and sum.
     * This constructor is useful for creating a statistics object from pre-computed values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create statistics from known values
     * ShortSummaryStatistics stats = new ShortSummaryStatistics(5, (short)10, (short)50, 150);
     * }</pre>
     *
     * @param count the count of values; must be non-negative
     * @param min the minimum {@code short} value
     * @param max the maximum {@code short} value
     * @param sum the sum of all values as a {@code long}
     * @throws IllegalArgumentException if {@code count} is negative; if a zero-count state does not use
     *         {@link Short#MAX_VALUE}, {@link Short#MIN_VALUE}, and zero for its min, max, and sum; or if a
     *         non-empty state has {@code min} greater than {@code max}.
     */
    public ShortSummaryStatistics(final long count, final short min, final short max, final long sum) throws IllegalArgumentException {
        if (count < 0) {
            throw new IllegalArgumentException("count must be non-negative");
        }

        if (count == 0) {
            if (min != Short.MAX_VALUE || max != Short.MIN_VALUE || sum != 0L) {
                throw new IllegalArgumentException("Invalid empty state: min, max, and sum must be canonical");
            }
        } else if (N.compare(min, max) > 0) {
            throw new IllegalArgumentException("minimum is greater than maximum");
        }

        this.count = count;
        this.sum = sum;
        this.min = min;
        this.max = max;
    }

    /**
     * Records a new short value into the summary information.
     * Updates the count, sum, min, and max values accordingly.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortSummaryStatistics stats = new ShortSummaryStatistics();
     * stats.accept((short)10);
     * stats.accept((short)20);
     * stats.accept((short)30);
     * }</pre>
     *
     * @param value the input value to be recorded
     * @throws ArithmeticException if the count or sum would overflow; this instance is unchanged
     * @see #combine(ShortSummaryStatistics)
     */
    @Override
    public void accept(final short value) throws ArithmeticException {
        // Calculate both totals first: a rejected update must not alter any statistic.
        final long newCount = Math.addExact(count, 1L);
        final long newSum = Math.addExact(sum, value);
        count = newCount;
        sum = newSum;
        min = N.min(min, value);
        max = N.max(max, value);
    }

    /**
     * Combines the state of another {@code ShortSummaryStatistics} into this one.
     * This method is useful for combining statistics computed separately,
     * for example in parallel stream operations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortSummaryStatistics stats1 = new ShortSummaryStatistics();
     * stats1.accept((short)10);
     * stats1.accept((short)20);
     *
     * ShortSummaryStatistics stats2 = new ShortSummaryStatistics();
     * stats2.accept((short)30);
     * stats2.accept((short)40);
     *
     * stats1.combine(stats2);
     * // stats1 now contains statistics for all four values
     * }</pre>
     *
     * @param other another {@code ShortSummaryStatistics} to be combined with this one; must not be {@code null}
     * @throws IllegalArgumentException if {@code other} is {@code null}
     * @throws ArithmeticException if the combined count or sum would overflow; this instance is unchanged
     * @see #accept(short)
     */
    public void combine(final ShortSummaryStatistics other) throws IllegalArgumentException, ArithmeticException {
        N.checkArgNotNull(other, cs.other);

        // Snapshot the totals before assignment, including when other == this.
        final long newCount = Math.addExact(count, other.count);
        final long newSum = Math.addExact(sum, other.sum);
        count = newCount;
        sum = newSum;
        min = N.min(min, other.min);
        max = N.max(max, other.max);
    }

    /**
     * Returns the minimum value recorded, or {@code Short.MAX_VALUE} if no values have been recorded.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortSummaryStatistics stats = new ShortSummaryStatistics();
     * stats.accept((short)10);
     * stats.accept((short)5);
     * short min = stats.getMin();   // returns 5
     * }</pre>
     *
     * @return the minimum value, or {@code Short.MAX_VALUE} if none
     */
    public final short getMin() {
        return min;
    }

    /**
     * Returns the maximum value recorded, or {@code Short.MIN_VALUE} if no values have been recorded.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortSummaryStatistics stats = new ShortSummaryStatistics();
     * stats.accept((short)10);
     * stats.accept((short)20);
     * short max = stats.getMax();   // returns 20
     * }</pre>
     *
     * @return the maximum value, or {@code Short.MIN_VALUE} if none
     */
    public final short getMax() {
        return max;
    }

    /**
     * Returns the count of values recorded.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortSummaryStatistics stats = new ShortSummaryStatistics();
     * stats.accept((short)10);
     * stats.accept((short)20);
     * long count = stats.getCount();   // returns 2
     * }</pre>
     *
     * @return the count of values
     */
    public final long getCount() {
        return count;
    }

    /**
     * Returns the sum of values recorded.
     * Updates that would overflow the {@code long} sum throw {@link ArithmeticException}
     * without changing this instance.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortSummaryStatistics stats = new ShortSummaryStatistics();
     * stats.accept((short)10);
     * stats.accept((short)20);
     * stats.accept((short)30);
     * long sum = stats.getSum();   // returns 60
     * }</pre>
     *
     * @return the sum of values as a {@code long}
     */
    public final long getSum() {
        return sum;
    }

    /**
     * Returns the arithmetic mean of values recorded, or {@code 0.0} if no values have been recorded.
     *
     * <p>The sum and count are converted to {@code double} before division.
     * Values above 2<sup>53</sup> in magnitude can lose precision during this conversion.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortSummaryStatistics stats = new ShortSummaryStatistics();
     * stats.accept((short)10);
     * stats.accept((short)20);
     * stats.accept((short)30);
     * double avg = stats.getAverage();   // returns 20.0
     * }</pre>
     *
     * @return the arithmetic mean of values as a {@code double}, or {@code 0.0} if none
     */
    public final double getAverage() {
        return getCount() > 0 ? (double) getSum() / getCount() : 0.0d;
    }

    /**
     * Returns a string representation of this statistics object.
     * The format includes all computed statistics: min, max, count, sum, and average.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortSummaryStatistics stats = new ShortSummaryStatistics(5, (short) 10, (short) 50, 150);
     * String text = stats.toString();
     * // text is "{min=10, max=50, count=5, sum=150, average=30.000000}"
     * }</pre>
     *
     * <p>The text is rendered with {@link java.util.Locale#ROOT}, so the decimal separator and the digits are the
     * same on every machine regardless of the default locale.</p>
     *
     * @return a string representation of this object
     */
    @Override
    public String toString() {
        return String.format(Locale.ROOT, "{min=%d, max=%d, count=%d, sum=%d, average=%f}", getMin(), getMax(), getCount(), getSum(), getAverage());
    }
}
