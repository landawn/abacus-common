/*
 * Copyright (C) 2019 HaiYang Li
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

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Locale;

import com.landawn.abacus.util.u.OptionalDouble;

/**
 * Implementation of compensated (Kahan) summation for improved numerical precision.
 *
 * <p>Compensated summation significantly reduces the numerical error in the total obtained by adding
 * a sequence of finite-precision floating-point numbers, compared to the obvious approach. This
 * class uses Neumaier's variant (the Kahan-Babuska algorithm), which captures the rounding error
 * of every addition exactly, including an addition whose operand is larger in magnitude than the
 * running sum, where classic Kahan summation loses the smaller term.</p>
 *
 * <p>Results are overflow-aware. Once any finite value, or the running total, reaches {@code 2^960} in
 * magnitude, well before the {@code double} range can be exceeded, the values are also accumulated
 * exactly from then on, and the total is rounded once, so
 * {@code KahanSummation.of(1e308, 1e308, -1e308, -1e308, 5).sum()} is {@code 5.0}. If any value is
 * infinite or {@code NaN}, the non-finite values alone decide the result, because finite values
 * cannot change an infinite or {@code NaN} total: {@code (MAX_VALUE, MAX_VALUE, -Infinity)} gives
 * {@code -Infinity} in any order, while {@code (Infinity, -Infinity)} gives {@code NaN}.</p>
 *
 * <p>The exact path stores the total in units of {@link Double#MIN_VALUE}. It starts with the
 * compensated prefix, including its low-order correction. Smaller sums stay on the compensated
 * {@code double} path and require no extra storage.</p>
 *
 * <p>This is particularly useful when summing many numbers where intermediate results may
 * lose precision due to floating-point arithmetic limitations.
 * Instances are mutable and are not safe for concurrent updates without external synchronization.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * KahanSummation sum = new KahanSummation();
 * sum.add(0.1);
 * sum.add(0.2);
 * sum.add(0.3);
 * double result = sum.sum();   // more accurate than simple addition
 *
 * // Or use the static factory method:
 * KahanSummation sum2 = KahanSummation.of(0.1, 0.2, 0.3);
 * }</pre>
 *
 * @see <a href="https://en.wikipedia.org/wiki/Kahan_summation_algorithm">Kahan summation algorithm</a>
 */
public final class KahanSummation { // NOSONAR

    // Before this threshold each addition loses at most half an ulp at 2^960, or 2^907.
    // Even 2^63 such errors leave ample headroom for the compensation. N and Iterables
    // use the same cutoff in their inline loops.
    static final double EXACT_TOTAL_THRESHOLD = 0x1p960;

    /**
     * Constructs a new KahanSummation with initial values of zero.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * KahanSummation sum = new KahanSummation();
     * sum.add(0.1);
     * sum.add(0.2);
     * double result = sum.sum();   // 0.30000000000000004; compensation does not make every sum exact
     * }</pre>
     *
     */
    public KahanSummation() {
    }

    // Continue an inline Neumaier loop without calling a user-supplied mapper a second time.
    KahanSummation(final long count, final double sum, final double correction) {
        this.count = count;
        this.sum = sum;
        this.correction = correction;
    }

    private long count;
    private double sum;
    private double correction;
    private ExactSum overflowSafeSum;

    /**
     * Creates a new KahanSummation instance initialized with the provided values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * KahanSummation sum = KahanSummation.of(1.0, 2.0, 3.0);
     * System.out.println(sum.sum());   // prints 6.0
     * }</pre>
     *
     * @param a the array of double values to sum; may be empty but not {@code null}
     * @return a new KahanSummation instance containing the sum of the provided values
     * @throws IllegalArgumentException if {@code a} is {@code null}
     * @see #addAll(double[])
     */
    public static KahanSummation of(final double... a) throws IllegalArgumentException {
        final KahanSummation summation = new KahanSummation();
        summation.addAll(a);

        return summation;
    }

    /**
     * Adds a single value to the summation using compensated (Kahan-Babuska) summation.
     *
     * <p>The algorithm maintains a running compensation (correction) for the low-order bits that each addition loses.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * KahanSummation sum = new KahanSummation();
     * for (int i = 0; i < 10; i++) {
     *     sum.add(0.1);
     * }
     * // sum.sum() returns 1.0 (correct), whereas naive summation yields 0.9999999999999999
     * }</pre>
     *
     * @param value the value to add to the summation
     * @throws ArithmeticException if the observation count would overflow; this summation is unchanged
     */
    public void add(final double value) throws ArithmeticException {
        count = Math.addExact(count, 1L);
        accumulate(value);
    }

    /**
     * Adds all values from the provided array to the summation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * KahanSummation sum = new KahanSummation();
     * double[] values = {0.1, 0.2, 0.3, 0.4, 0.5};
     * sum.addAll(values);
     * }</pre>
     *
     * @param values the array of values to add to the summation; must not be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}
     * @throws ArithmeticException if the observation count would overflow; no values are added
     */
    public void addAll(final double[] values) throws IllegalArgumentException, ArithmeticException {
        N.checkArgNotNull(values, cs.values);

        // Preflight the whole batch so count overflow cannot leave a partially added prefix.
        count = Math.addExact(count, values.length);

        for (final double value : values) {
            accumulate(value);
        }
    }

    /**
     * Combines this summation with a pre-computed count and sum.
     * This is useful for merging externally computed partial sums. A zero {@code countA}
     * applies {@code sumA} as an adjustment without changing the observation count.
     * A non-finite {@code sumA} is treated as an infinite or NaN input. Use
     * {@link #combine(KahanSummation)} to preserve a finite total that exceeds the double range.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * KahanSummation sum1 = new KahanSummation();
     * sum1.add(1.0);
     *
     * // Combine with pre-computed values
     * sum1.combine(5, 10.0);   // Merges 5 values whose total is 10.0
     * }</pre>
     *
     * @param countA the number of values represented by {@code sumA}
     * @param sumA the pre-computed sum of those values
     * @throws IllegalArgumentException if {@code countA} is negative.
     * @throws ArithmeticException if the combined observation count would overflow; this summation is unchanged
     */
    public void combine(final long countA, final double sumA) throws IllegalArgumentException, ArithmeticException {
        N.checkArgNotNegative(countA, cs.countA);

        count = Math.addExact(count, countA);
        accumulate(sumA);
    }

    /**
     * Combines this summation with another KahanSummation instance.
     *
     * <p>This method properly combines both the sum and the correction term from the other instance.
     * The operation is alias-safe: passing {@code this} doubles the represented observations in
     * the same way as combining two independently accumulated instances with identical state.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * KahanSummation sum1 = KahanSummation.of(0.1, 0.2);
     * KahanSummation sum2 = KahanSummation.of(0.3, 0.4);
     * sum1.combine(sum2);
     * // sum1 now contains the combined sum with proper error compensation
     * }</pre>
     *
     * @param other the other KahanSummation to combine with this one; may be this instance
     * @throws IllegalArgumentException if {@code other} is {@code null}
     * @throws ArithmeticException if the combined observation count would overflow; this summation is unchanged
     */
    public void combine(final KahanSummation other) throws IllegalArgumentException, ArithmeticException {
        N.checkArgNotNull(other, cs.other);

        count = Math.addExact(count, other.count);

        if (other.overflowSafeSum != null) {
            if (Double.isFinite(sum)) {
                exactTotal().add(other.overflowSafeSum);
            }
        } else {
            // Snapshot before either addition for self-combination. The represented total is
            // sum minus correction. Add the terms separately to preserve the low-order bits.
            final double otherCorrection = other.correction;
            accumulate(other.sum);
            accumulate(-otherCorrection);
        }
    }

    /**
     * Returns the count of values added to this summation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * KahanSummation sum = new KahanSummation();
     * sum.add(1.0);
     * sum.add(2.0);
     * System.out.println(sum.count());   // prints 2
     * }</pre>
     *
     * @return the number of values that have been added
     */
    public long count() {
        return count;
    }

    /**
     * Returns the compensated sum of all added values.
     *
     * <p>If the running total of finite values overflows, the higher-precision overflow-safe total is
     * rounded once instead, so the result is infinite only when the total is outside the {@code double}
     * range, and later cancellation is not lost:
     * {@code KahanSummation.of(Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE).sum()} returns
     * {@code Double.MAX_VALUE}, the same as the order {@code (MAX, -MAX, MAX)}, and
     * {@code KahanSummation.of(Double.MAX_VALUE, 0x1p969, 0x1p969).sum()} returns {@code Infinity}, the
     * correctly rounded value of {@code MAX_VALUE + 2^970}. ({@link java.util.DoubleSummaryStatistics#getSum()}
     * returns {@code Infinity} and {@code NaN} for these two inputs.) The overflow-safe total keeps deciding the
     * result after later values bring the running total back into range, so
     * {@code KahanSummation.of(Double.MAX_VALUE, 0x1p969, 0x1p969, 1, -Double.MAX_VALUE, -0x1p969, -0x1p969).sum()}
     * returns {@code 1.0}. If any added value is infinite or
     * {@code NaN}, the non-finite values alone decide the result:
     * {@code KahanSummation.of(Double.MAX_VALUE, Double.MAX_VALUE, Double.NEGATIVE_INFINITY).sum()} returns
     * {@code -Infinity} rather than the {@code NaN} that sequential addition produces.</p>
     *
     * <p>Once a value or the running total reaches {@code 2^960} in magnitude, each subsequent
     * finite term contributes exactly, even if huge values later cancel. For example,
     * {@code (1e-300, MAX_VALUE, -3.9e-7, -2^969, 3.0, 2^1023, 2^969, -MAX_VALUE, -2^1023)} returns
     * {@code 3.0 - 3.9e-7}. Earlier terms contribute to the extent that the compensated prefix
     * retained them. A non-finite sum supplied to {@link #combine(long, double)} counts as a
     * non-finite input because the values behind it are unknown.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * KahanSummation sum = new KahanSummation();
     * for (int i = 0; i < 1000000; i++) {
     *     sum.add(0.01);
     * }
     * double result = sum.sum();   // more accurate than simple addition
     * }</pre>
     *
     * @return the sum with Kahan error compensation applied
     */
    public double sum() {
        return overflowSafeSum == null ? sum - correction : overflowSafeSum.result(1);
    }

    /**
     * Calculates and returns the average of all added values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * KahanSummation sum = KahanSummation.of(1.0, 2.0, 3.0, 4.0);
     * OptionalDouble avg = sum.average();
     * System.out.println(avg.orElse(0));   // prints 2.5
     * }</pre>
     *
     * <p>The exact path divides before rounding. This keeps the average of finite observations
     * representable even if their sum overflows. See {@link #sum()} for when exact accumulation
     * begins. Infinite values and {@code NaN} alone decide a non-finite result. For example,
     * {@code KahanSummation.of(Double.MAX_VALUE, Double.MAX_VALUE, Double.NEGATIVE_INFINITY).average()}
     * contains {@code -Infinity}, while {@code (Infinity, -Infinity)} gives {@code NaN}.</p>
     *
     * @return an {@link OptionalDouble} containing the average, or an empty {@link OptionalDouble} if no values have been added
     * @see #sum()
     * @see #count()
     */
    public OptionalDouble average() {
        if (count == 0) {
            return OptionalDouble.empty();
        }

        return OptionalDouble.of(overflowSafeSum == null ? (sum - correction) / count : overflowSafeSum.result(count));
    }

    /**
     * Returns a string representation of this KahanSummation.
     *
     * <p>The format is: {@code {count=<count>, sum=<sum>, average=<average>}}</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * KahanSummation sum = KahanSummation.of(1.0, 2.0, 3.0);
     * System.out.println(sum);   // prints {count=3, sum=6.000000, average=2.000000}
     * }</pre>
     *
     * @return a string representation containing count, sum, and average
     */
    @Override
    public String toString() {
        return String.format(Locale.ROOT, "{count=%d, sum=%f, average=%f}", count(), sum(), average().orElseZero());
    }

    /**
     * Adds a run of equal values with the same rounding as individual {@link #add(double)} calls.
     * Multiplying by the count first would change the rounding of both the sum and its correction.
     *
     * @param value the converted value of each occurrence
     * @param repetitions the number of occurrences
     * @throws IllegalArgumentException if the count is negative
     * @throws ArithmeticException if the observation count would overflow
     */
    void addRepeated(final double value, final int repetitions) throws IllegalArgumentException, ArithmeticException {
        if (repetitions < 0) {
            throw new IllegalArgumentException("Negative repetitions");
        }
        count = Math.addExact(count, repetitions);

        // For short runs a fresh sum changes exponent too often to amortize the
        // step calculations. An existing sum usually needs many fewer transitions.
        int remaining = repetitions;
        while (remaining > 0) {
            if (remaining <= 64 || (sum == 0d && remaining <= 1024)) {
                do {
                    accumulate(value);
                } while (--remaining > 0);
                return;
            }

            if (!Double.isFinite(value) || !Double.isFinite(sum)) {
                // A finite run cannot change a non-finite sum. The first non-finite
                // input in a run determines its effect on any previous total.
                accumulate(value);
                return;
            }
            if (overflowSafeSum != null) {
                overflowSafeSum.add(value, remaining);
                return;
            }

            final double next = sum + value;
            if (Math.abs(value) >= EXACT_TOTAL_THRESHOLD || Math.abs(next) >= EXACT_TOTAL_THRESHOLD) {
                accumulate(value);
                remaining--;
                continue;
            }

            // A constant sum increment has a constant Neumaier error. Advance only
            // while adding that error to the correction also gives a constant step.
            final double error = Math.abs(sum) >= Math.abs(value) ? (sum - next) + value : (value - next) + sum;
            final double adjusted = correction - error;
            final int steps = constantSteps(correction, adjusted, -error, constantSteps(sum, next, value, remaining));
            sum = advance(sum, next, steps);
            correction = advance(correction, adjusted, steps);
            remaining -= steps;
        }
    }

    private static int constantSteps(final double current, final double next, final double increment, final int limit) {
        final long from = Double.doubleToRawLongBits(current);
        final long to = Double.doubleToRawLongBits(next);
        if (from == to) {
            return limit;
        }

        // With fixed sign and exponent the spacing is uniform. A half-ulp
        // tie can change the stride once, when it rounds an odd significand
        // to even. Check the second step and take any transition individually.
        final long fractionMask = (1L << 52) - 1;
        if (((from ^ to) & ~fractionMask) != 0 || Double.doubleToRawLongBits(next + increment) - to != to - from) {
            return 1;
        }

        // Stay strictly above the lower boundary, where spacing can halve.
        final long fraction = from & fractionMask;
        final long distance = to > from ? fractionMask - fraction : fraction - 1;
        return (int) Math.max(1, Math.min(limit, distance / Math.abs(to - from)));
    }

    private static double advance(final double current, final double next, final int steps) {
        if (steps == 1) {
            return next;
        }

        // Within one exponent, consecutive bit patterns count representable steps in magnitude.
        final long from = Double.doubleToRawLongBits(current);
        return Double.longBitsToDouble(from + (Double.doubleToRawLongBits(next) - from) * steps);
    }

    private void accumulate(final double value) {
        final double next = sum + value;
        if (overflowSafeSum == null && Math.abs(value) < EXACT_TOTAL_THRESHOLD && Math.abs(next) < EXACT_TOTAL_THRESHOLD) {
            // Neumaier's variant recovers the rounding error by subtracting the larger operand
            // first. Keep the equivalent loops in N and Iterables in the same order.
            if (Math.abs(sum) >= Math.abs(value)) {
                correction -= (sum - next) + value;
            } else {
                correction -= (value - next) + sum;
            }

            sum = next;
        } else if (!Double.isFinite(value)) {
            // The double state never overflows on finite inputs. An actual infinity or NaN
            // supersedes even an exact finite total outside double range, e.g. (MAX, MAX, -Inf).
            sum = next;
            correction = 0;
            overflowSafeSum = null;
        } else if (Double.isFinite(sum)) {
            exactTotal().add(value);
        }
    }

    private ExactSum exactTotal() {
        if (overflowSafeSum == null) {
            overflowSafeSum = new ExactSum();
            overflowSafeSum.add(sum);
            overflowSafeSum.add(-correction);
        }

        return overflowSafeSum;
    }

    /**
     * Every finite double is an integer multiple of {@link Double#MIN_VALUE} (2^-1074).
     * Accumulate those units directly, rounding only when the caller requests a sum or mean.
     * The regular compensated path needs none of this storage.
     */
    static final class ExactSum {
        private static final long HIDDEN_BIT = 1L << 52;
        private static final long WORD_MASK = 0xffff_ffffL;

        // A finite double spans at most 2098 bits in these units. Each term contributes to
        // at most three adjacent 32-bit words. Keeping each word in a signed long leaves room
        // for 2^30 terms of either sign between carries, without allocating per addition.
        private final long[] words = new long[66];
        private int pending;
        private BigInteger base = BigInteger.ZERO;

        // The caller has already excluded infinities and NaNs.
        void add(final double value) {
            add(value, 1);
        }

        private void add(final double value, final int repetitions) {
            if (value == 0d) {
                return;
            }

            final long bits = Double.doubleToRawLongBits(value);
            final int exponent = (int) (bits >>> 52) & 0x7ff;
            final long fraction = bits & (HIDDEN_BIT - 1);
            final long significand = exponent == 0 ? fraction : fraction | HIDDEN_BIT;
            // Subnormals and the smallest normal share the same scale.
            final int shift = exponent == 0 ? 0 : exponent - 1;
            if (repetitions > 1) {
                // In the exact accumulator each significand counts units of Double.MIN_VALUE.
                // Scale it as an integer so even a run of Double.MAX_VALUE stays finite here.
                final long signed = bits < 0 ? -significand : significand;
                base = base.add(BigInteger.valueOf(signed).multiply(BigInteger.valueOf(repetitions)).shiftLeft(shift));
                return;
            }

            final int index = shift >>> 5;
            final int offset = shift & 31;
            final long upper = significand >>> (32 - offset);
            final int sign = bits < 0 ? -1 : 1;
            words[index] += sign * ((significand << offset) & WORD_MASK);
            words[index + 1] += sign * (upper & WORD_MASK);
            words[index + 2] += sign * (upper >>> 32);

            if (++pending == 1 << 30) {
                base = units();
                Arrays.fill(words, 0);
                pending = 0;
            }
        }

        void add(final ExactSum other) {
            // Take an immutable snapshot. This also doubles our pending terms exactly once
            // when combining with ourselves, without sharing mutable words with a source.
            base = base.add(other.units());
        }

        private BigInteger units() {
            if (pending == 0) {
                return base;
            }

            // Propagate carries from low to high. The extra high word holds the final signed
            // carry, so the big-endian bytes form a two's-complement integer of either sign.
            final ByteBuffer bytes = ByteBuffer.allocate((words.length + 1) * Integer.BYTES);
            long carry = 0;
            for (int i = 0; i < words.length; i++) {
                carry += words[i];
                bytes.putInt((words.length - i) * Integer.BYTES, (int) carry);
                carry >>= 32;
            }
            bytes.putInt(0, (int) carry);

            return base.add(new BigInteger(bytes.array()));
        }

        double result(final long divisor) {
            final BigInteger total = units();
            // Divide in half-units. Even a subnormal result then has a rounding bit.
            final BigInteger halfUnits = total.abs().shiftLeft(1);
            final BigInteger quotient;
            final boolean hasRemainder;
            if (divisor == 1) {
                quotient = halfUnits;
                hasRemainder = false;
            } else {
                final BigInteger[] parts = halfUnits.divideAndRemainder(BigInteger.valueOf(divisor));
                quotient = parts[0];
                hasRemainder = parts[1].signum() != 0;
            }

            // Keep at most 53 bits. At an exact halfway point round to the even significand.
            // A nonzero remainder or any bit below the rounding bit puts us past halfway.
            final int shift = Math.max(1, quotient.bitLength() - 53);
            long rounded = quotient.shiftRight(shift).longValue();
            if (quotient.testBit(shift - 1) && (hasRemainder || (rounded & 1) != 0 || quotient.getLowestSetBit() < shift - 1)) {
                rounded++;
            }

            final double result = Math.scalb((double) rounded, shift - 1075);
            return total.signum() < 0 ? -result : result;
        }
    }
}
