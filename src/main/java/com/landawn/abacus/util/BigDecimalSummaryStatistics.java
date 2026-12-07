/*
 * Copyright (C) 2021 HaiYang Li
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

import java.math.BigDecimal;
import java.math.MathContext;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.util.function.Consumer;

/**
 * A state object for collecting statistics such as count, min, max, sum, and average
 * for a collection of BigDecimal values.
 *
 * <p>This class is designed to work with Java 8 streams and can be used as a
 * reduction target for a stream of BigDecimal values. It maintains precision
 * by using BigDecimal for all calculations.</p>
 *
 * <p>This implementation is not thread-safe. External synchronization is required
 * if instances are accessed from multiple threads.</p>
 *
 * <p><b>Usage Examples with streams:</b></p>
 * <pre>{@code
 * List<BigDecimal> amounts = Arrays.asList(
 *     new BigDecimal("10.50"),
 *     new BigDecimal("20.75"),
 *     new BigDecimal("15.25")
 * );
 *
 * BigDecimalSummaryStatistics stats = amounts.stream()
 *     .collect(BigDecimalSummaryStatistics::new,
 *              BigDecimalSummaryStatistics::accept,
 *              BigDecimalSummaryStatistics::combine);
 *
 * System.out.println("Count: " + stats.getCount());
 * System.out.println("Sum: " + stats.getSum());
 * System.out.println("Average: " + stats.getAverage());
 * }</pre>
 *
 * @see java.util.DoubleSummaryStatistics
 * @see java.util.IntSummaryStatistics
 */
public class BigDecimalSummaryStatistics implements Consumer<BigDecimal> {

    private long count;

    private BigDecimal sum = BigDecimal.ZERO;

    private BigDecimal min = null;

    private BigDecimal max = null;

    /**
     * Constructs an empty instance with zero count, zero sum,
     * and undefined min/max values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
     * stats.accept(new BigDecimal("100.00"));
     * }</pre>
     *
     */
    public BigDecimalSummaryStatistics() {
    }

    /**
     * Constructs an instance with the specified count, min, max, and sum.
     *
     * <p>This constructor is useful for creating a summary statistics object
     * from pre-calculated values, such as when deserializing or combining
     * results from multiple sources.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics(
     *     3L,
     *     new BigDecimal("10.00"),
     *     new BigDecimal("30.00"),
     *     new BigDecimal("60.00")
     * );
     * }</pre>
     *
     * <p><b>Scale:</b> for a non-zero {@code count} the given {@code sum} is kept as is, including its scale.
     * For a zero {@code count} the sum is normalised to {@link BigDecimal#ZERO} (scale {@code 0}) whatever the
     * scale of the zero passed in, so the instance behaves exactly like one created by the no-arg constructor:
     * {@code new BigDecimalSummaryStatistics(0, null, null, new BigDecimal("0.00"))} followed by
     * {@code accept(new BigDecimal("5"))} has the sum {@code 5}, not {@code 5.00}.</p>
     *
     * @param count the count of values; must be non-negative
     * @param min the minimum value, may be {@code null} if no values were recorded
     * @param max the maximum value, may be {@code null} if no values were recorded
     * @param sum the sum of values; if {@code null}, it is treated as {@link BigDecimal#ZERO}; a zero sum of any
     *        scale given with a zero {@code count} is normalised to {@link BigDecimal#ZERO}
     * @throws IllegalArgumentException if {@code count} is negative; if a zero-count state has non-null min/max
     *         values or a nonzero sum; or if a non-empty state has a null min/max value or {@code min} compares
     *         greater than {@code max}.
     */
    public BigDecimalSummaryStatistics(final long count, final BigDecimal min, final BigDecimal max, final BigDecimal sum) throws IllegalArgumentException {
        if (count < 0) {
            throw new IllegalArgumentException("count must be non-negative");
        }

        final BigDecimal normalizedSum = sum == null ? BigDecimal.ZERO : sum;

        if (count == 0) {
            if (min != null || max != null || normalizedSum.signum() != 0) {
                throw new IllegalArgumentException("Invalid empty state: min and max must be null and sum must be zero");
            }
        } else if (min == null || max == null || min.compareTo(max) > 0) {
            throw new IllegalArgumentException("Invalid non-empty state: min and max must be non-null and ordered");
        }

        this.count = count;
        // An empty state always holds the canonical BigDecimal.ZERO. A scaled zero ("0.00") used to be kept and
        // its scale leaked into every later sum; it is dropped so the first accepted/combined value alone
        // decides the scale, as documented on accept(..) and combine(..).
        this.sum = count == 0 ? BigDecimal.ZERO : normalizedSum;
        this.min = min;
        this.max = max;
    }

    /**
     * Records a new BigDecimal value into the summary information.
     *
     * <p>This method updates the count, sum, min, and max values based on
     * the provided value.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
     * stats.accept(new BigDecimal("25.50"));
     * stats.accept(new BigDecimal("30.75"));
     * }</pre>
     *
     * <p><b>Scale of the sum:</b> the first value recorded into an empty instance becomes the sum as is, so the
     * sum takes that value's own scale, including a negative one: after {@code accept(new BigDecimal("1E+3"))}
     * {@link #getSum()} is {@code 1E+3} (scale {@code -3}), which is numerically equal to but not
     * {@link BigDecimal#equals(Object) equal} to {@code 1000}. Every later value is added with
     * {@link BigDecimal#add(BigDecimal)}, so the scale of the sum becomes the larger of the two scales
     * ({@code 1E+3} then {@code 1E+3} gives {@code 2E+3}; {@code 1E+3} then {@code 0.5} gives {@code 1000.5}).</p>
     *
     * @param value the input value to be recorded, must not be {@code null}
     * @throws IllegalArgumentException if {@code value} is {@code null}.
     * @throws ArithmeticException if the count would overflow or the sum cannot be represented by
     *         {@code BigDecimal}; this instance is unchanged
     */
    @Override
    public void accept(final BigDecimal value) throws IllegalArgumentException, ArithmeticException {
        N.checkArgNotNull(value, cs.value);

        if (count == 0L) {
            // Fast path for the first value: the sum is the value itself (the empty sum is always BigDecimal.ZERO).
            // The former BigDecimal.ZERO.add(value) gave the same number but forced a negative scale up to 0
            // ("1E+3" became "1000"); the value's own scale is kept now - see the scale rule in the Javadoc.
            count = 1L;
            sum = value;
            min = value;
            max = value;
            return;
        }

        // Check the count and calculate the sum before publishing either total.
        final long newCount = Math.addExact(count, 1L);
        final BigDecimal newSum = sum.add(value);
        count = newCount;
        sum = newSum;
        if (value.compareTo(min) < 0) {
            min = value;
        } else if (value.compareTo(max) > 0) {
            max = value;
        }
    }

    /**
     * Combines the state of another {@code BigDecimalSummaryStatistics} into this one.
     *
     * <p>This method is useful for parallel processing where multiple
     * summary statistics objects are created for different partitions
     * and need to be combined into a single result.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BigDecimalSummaryStatistics stats1 = new BigDecimalSummaryStatistics();
     * stats1.accept(new BigDecimal("10"));
     * stats1.accept(new BigDecimal("20"));
     *
     * BigDecimalSummaryStatistics stats2 = new BigDecimalSummaryStatistics();
     * stats2.accept(new BigDecimal("30"));
     * stats2.accept(new BigDecimal("40"));
     *
     * stats1.combine(stats2);
     * // stats1 now contains combined statistics of all four values
     * }</pre>
     *
     * <p><b>Scale of the sum:</b> combining an empty {@code other} changes nothing. When this instance is empty
     * it takes {@code other}'s sum as is, including its scale (an {@code other} whose sum is {@code 1E+2} leaves
     * this sum as {@code 1E+2}, not {@code 100}). Otherwise the two sums are added with
     * {@link BigDecimal#add(BigDecimal)} and the result has the larger of the two scales.</p>
     *
     * @param other another {@code BigDecimalSummaryStatistics} to be combined with this one; must not be {@code null}
     * @throws IllegalArgumentException if {@code other} is {@code null}
     * @throws ArithmeticException if the combined count would overflow or the sum cannot be represented
     *         by {@code BigDecimal}; this instance is unchanged
     */
    public void combine(final BigDecimalSummaryStatistics other) throws IllegalArgumentException, ArithmeticException {
        N.checkArgNotNull(other, cs.other);

        if (other.count == 0L) {
            return;
        }

        if (count == 0L) {
            // Fast path for an empty receiver: adopt other's totals as they are. The former
            // BigDecimal.ZERO.add(other.sum) forced a negative scale up to 0; other's scale is kept now.
            count = other.count;
            sum = other.sum;
            min = other.min;
            max = other.max;
            return;
        }

        // Read both source totals before assignment so self-combination is also safe.
        final long newCount = Math.addExact(count, other.count);
        final BigDecimal newSum = sum.add(other.sum);
        count = newCount;
        sum = newSum;
        if (other.min.compareTo(min) < 0) {
            min = other.min;
        }
        if (other.max.compareTo(max) > 0) {
            max = other.max;
        }
    }

    /**
     * Returns the minimum value recorded, or {@code null} if no values have been recorded.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
     * stats.accept(new BigDecimal("10.50"));
     * stats.accept(new BigDecimal("5.25"));
     * BigDecimal min = stats.getMin();   // returns 5.25
     * }</pre>
     *
     * @return the minimum value, or {@code null} if none
     */
    @MayReturnNull
    public final BigDecimal getMin() {
        return min;
    }

    /**
     * Returns the maximum value recorded, or {@code null} if no values have been recorded.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
     * stats.accept(new BigDecimal("10.50"));
     * stats.accept(new BigDecimal("25.75"));
     * BigDecimal max = stats.getMax();   // returns 25.75
     * }</pre>
     *
     * @return the maximum value, or {@code null} if none
     */
    @MayReturnNull
    public final BigDecimal getMax() {
        return max;
    }

    /**
     * Returns the count of values recorded.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
     * stats.accept(new BigDecimal("10"));
     * stats.accept(new BigDecimal("20"));
     * long count = stats.getCount();   // returns 2
     * }</pre>
     *
     * @return the count of values
     */
    public final long getCount() {
        return count;
    }

    /**
     * Returns the sum of values recorded, or {@link BigDecimal#ZERO} if no values have been recorded.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
     * stats.accept(new BigDecimal("10.50"));
     * stats.accept(new BigDecimal("20.50"));
     * BigDecimal sum = stats.getSum();   // returns 31.00
     * }</pre>
     *
     * <p><b>Scale:</b> the result is {@link BigDecimal#ZERO} (scale {@code 0}) while no value is recorded. The
     * first value recorded by {@link #accept(BigDecimal)}, or the sum taken over by
     * {@link #combine(BigDecimalSummaryStatistics)} into an empty instance, is kept with its own scale; every
     * further addition yields the larger of the two scales. A sum built only from negative-scale values
     * therefore keeps a negative scale: a single {@code 1E+3} gives {@code 1E+3}, not {@code 1000}. Use
     * {@code compareTo} rather than {@code equals} for scale-independent comparison.</p>
     *
     * @return the sum of values, or {@link BigDecimal#ZERO} if none
     */
    public final BigDecimal getSum() {
        return sum;
    }

    /**
     * Returns the arithmetic mean of values recorded, or {@link BigDecimal#ZERO}
     * if no values have been recorded.
     *
     * <p>The average is computed by dividing the sum by the count using
     * {@link java.math.MathContext#DECIMAL128} for 34-digit decimal precision.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
     * stats.accept(new BigDecimal("10.00"));
     * stats.accept(new BigDecimal("20.00"));
     * stats.accept(new BigDecimal("30.00"));
     * BigDecimal avg = stats.getAverage();   // returns 20.00
     * }</pre>
     *
     * <p><b>Scale:</b> the quotient's preferred scale is the scale of {@link #getSum()}, so the average follows
     * the scale rule described there whenever the exact quotient fits that scale (a single {@code 1E+3} averages
     * to {@code 1E+3}, not {@code 1000}); otherwise it carries as many digits as the exact or 34-digit rounded
     * quotient needs.</p>
     *
     * @return the arithmetic mean of values as a {@link BigDecimal}, or {@link BigDecimal#ZERO} if none
     */
    public final BigDecimal getAverage() {
        return count == 0L ? BigDecimal.ZERO : getSum().divide(BigDecimal.valueOf(count), MathContext.DECIMAL128);
    }

    private static final String DECIMAL_FORMAT_PATTERN = "#,##0.000000";

    // Locale.ROOT symbols, not the default locale's: toString() must render the same grouping separator,
    // decimal separator and digits on every machine, like the rest of the *SummaryStatistics family.
    private static final ThreadLocal<DecimalFormat> TO_STRING_FORMAT = ThreadLocal
            .withInitial(() -> new DecimalFormat(DECIMAL_FORMAT_PATTERN, DecimalFormatSymbols.getInstance(Locale.ROOT)));

    /**
     * Returns a string representation of this summary statistics object.
     *
     * <p>The representation includes min, max, count, sum, and average formatted
     * using the {@code DecimalFormat} pattern {@code "#,##0.000000"} with six decimal places. If min or max is
     * {@code null} (no values recorded), it is shown as {@code null}.</p>
     *
     * <p>The text is rendered with {@link java.util.Locale#ROOT}, so the grouping separator ({@code ','}), the
     * decimal separator ({@code '.'}) and the digits are the same on every machine regardless of the default
     * locale.</p>
     *
     * <p>Example output:</p>
     * <pre>{@code
     * {min=5.250000, max=25.750000, count=3, sum=46.500000, average=15.500000}
     * }</pre>
     *
     * @return a string representation of this summary statistics
     */
    @Override
    public String toString() {
        final DecimalFormat df = TO_STRING_FORMAT.get();

        return "{min=" + (min == null ? "null" : df.format(min)) + ", max=" + (max == null ? "null" : df.format(max)) + ", count=" + count + ", sum="
                + df.format(getSum()) + ", average=" + df.format(getAverage()) + "}";
    }
}
