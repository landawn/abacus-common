/*
 * Copyright (C) 2016 HaiYang Li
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

import java.util.AbstractSet;
import java.util.EnumSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Enumeration representing common percentage values with their string representations and decimal equivalents.
 * This enum provides a convenient way to work with percentages in calculations and formatting.
 *
 * <p>The enum includes values from very small percentages (0.0001%) to very high percentages (99.9999%),
 * covering most common use cases in statistics, probability, and general calculations.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * Percentage p = Percentage._95;
 * double value = p.doubleValue();  // returns 0.95
 * String str = p.toString();       // returns "95%"
 *
 * // Get a range of percentages (end exclusive): contains _90 through _98
 * ImmutableSet<Percentage> highPercentages = Percentage.range(Percentage._90, Percentage._99);
 * }</pre>
 *
 * <p>Ranges iterate in ascending order. The cache shares one immutable result for every
 * distinct set of percentages, even when the requested steps or bounds differ.</p>
 *
 * @see #range(Percentage, Percentage)
 * @see #rangeClosed(Percentage, Percentage)
 */
public enum Percentage {

    /** Represents 0.0001% (0.000001 as a decimal). */
    _0_0001("0.0001%", 0.000001),
    /** Represents 0.001% (0.00001 as a decimal). */
    _0_001("0.001%", 0.00001),
    /** Represents 0.01% (0.0001 as a decimal). */
    _0_01("0.01%", 0.0001),
    /** Represents 0.1% (0.001 as a decimal). */
    _0_1("0.1%", 0.001),
    /** Represents 1% (0.01 as a decimal). */
    _1("1%", 0.01),
    /** Represents 2% (0.02 as a decimal). */
    _2("2%", 0.02),
    /** Represents 3% (0.03 as a decimal). */
    _3("3%", 0.03),
    /** Represents 4% (0.04 as a decimal). */
    _4("4%", 0.04),
    /** Represents 5% (0.05 as a decimal). */
    _5("5%", 0.05),
    /** Represents 6% (0.06 as a decimal). */
    _6("6%", 0.06),
    /** Represents 7% (0.07 as a decimal). */
    _7("7%", 0.07),
    /** Represents 8% (0.08 as a decimal). */
    _8("8%", 0.08),
    /** Represents 9% (0.09 as a decimal). */
    _9("9%", 0.09),
    /** Represents 10% (0.10 as a decimal). */
    _10("10%", 0.10),
    /** Represents 15% (0.15 as a decimal). */
    _15("15%", 0.15),
    /** Represents 20% (0.20 as a decimal). */
    _20("20%", 0.20),
    /** Represents 25% (0.25 as a decimal). */
    _25("25%", 0.25),
    /** Represents 30% (0.30 as a decimal). */
    _30("30%", 0.30),
    /** Represents 35% (0.35 as a decimal). */
    _35("35%", 0.35),
    /** Represents 40% (0.40 as a decimal). */
    _40("40%", 0.40),
    /** Represents 45% (0.45 as a decimal). */
    _45("45%", 0.45),
    /** Represents 50% (0.50 as a decimal). */
    _50("50%", 0.50),
    /** Represents 55% (0.55 as a decimal). */
    _55("55%", 0.55),
    /** Represents 60% (0.60 as a decimal). */
    _60("60%", 0.60),
    /** Represents 65% (0.65 as a decimal). */
    _65("65%", 0.65),
    /** Represents 70% (0.70 as a decimal). */
    _70("70%", 0.70),
    /** Represents 75% (0.75 as a decimal). */
    _75("75%", 0.75),
    /** Represents 80% (0.80 as a decimal). */
    _80("80%", 0.80),
    /** Represents 85% (0.85 as a decimal). */
    _85("85%", 0.85),
    /** Represents 90% (0.90 as a decimal). */
    _90("90%", 0.90),
    /** Represents 91% (0.91 as a decimal). */
    _91("91%", 0.91),
    /** Represents 92% (0.92 as a decimal). */
    _92("92%", 0.92),
    /** Represents 93% (0.93 as a decimal). */
    _93("93%", 0.93),
    /** Represents 94% (0.94 as a decimal). */
    _94("94%", 0.94),
    /** Represents 95% (0.95 as a decimal). */
    _95("95%", 0.95),
    /** Represents 96% (0.96 as a decimal). */
    _96("96%", 0.96),
    /** Represents 97% (0.97 as a decimal). */
    _97("97%", 0.97),
    /** Represents 98% (0.98 as a decimal). */
    _98("98%", 0.98),
    /** Represents 99% (0.99 as a decimal). */
    _99("99%", 0.99),
    /** Represents 99.9% (0.999 as a decimal). */
    _99_9("99.9%", 0.999),
    /** Represents 99.99% (0.9999 as a decimal). */
    _99_99("99.99%", 0.9999),
    /** Represents 99.999% (0.99999 as a decimal). */
    _99_999("99.999%", 0.99999),
    /** Represents 99.9999% (0.999999 as a decimal). */
    _99_9999("99.9999%", 0.999999);

    private static final Percentage[] VALUES = values();

    private static final AtomicReferenceArray<RangeCache> RANGES = new AtomicReferenceArray<>(VALUES.length);

    private final String str;

    private final double val;

    private final int intVal;

    Percentage(final String str, final double value) {
        this.str = str;
        this.val = value;
        this.intVal = (int) Math.round(value * 1_000_000);
    }

    /**
     * Returns an immutable set of Percentage values within the specified range.
     * The range is inclusive of the start value and exclusive of the end value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableSet<Percentage> mediumRange = Percentage.range(Percentage._40, Percentage._60);
     * // Returns set containing: _40, _45, _50, _55
     * }</pre>
     *
     * @param startInclusive the starting percentage (inclusive), must not be {@code null}.
     * @param endExclusive the ending percentage (exclusive), must not be {@code null}.
     * @return an immutable set containing all {@code Percentage} values in the specified range.
     * @throws IllegalArgumentException if {@code startInclusive} or {@code endExclusive} is {@code null}
     */
    public static ImmutableSet<Percentage> range(final Percentage startInclusive, final Percentage endExclusive) throws IllegalArgumentException {
        N.checkArgNotNull(startInclusive, cs.startInclusive);
        N.checkArgNotNull(endExclusive, cs.endExclusive);

        return startInclusive.cachedRange(endExclusive.ordinal(), _0_0001);
    }

    /**
     * Returns an immutable set of Percentage values within the specified range with a step increment.
     * The range is inclusive of the start value and exclusive of the end value.
     *
     * <p>The step is applied to this enum's discrete table, not to a continuous percent line.
     * A constant {@code p} is kept when {@code (scaled(p) - scaled(start)) % scaled(by) == 0},
     * where {@code scaled} is the decimal value times {@code 1_000_000}. Some steps
     * skip every later constant in the interval. For example, {@code range(_1, _50, _10)}
     * returns only {@code _1} because the table omits 11%, 21%, 31% and 41%.
     * Empty or inverted ranges ({@code start >= end}) return an empty set.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableSet<Percentage> everyTenth = Percentage.range(Percentage._10, Percentage._50, Percentage._10);
     * // Returns set containing: _10, _20, _30, _40
     * }</pre>
     *
     * @param startInclusive the starting percentage (inclusive), must not be {@code null}.
     * @param endExclusive the ending percentage (exclusive), must not be {@code null}.
     * @param by the step increment between percentages, must not be {@code null}.
     * @return an immutable set containing {@code Percentage} values at the specified intervals.
     * @throws IllegalArgumentException if any argument is {@code null}
     */
    public static ImmutableSet<Percentage> range(final Percentage startInclusive, final Percentage endExclusive, final Percentage by)
            throws IllegalArgumentException {
        N.checkArgNotNull(startInclusive, cs.startInclusive);
        N.checkArgNotNull(endExclusive, cs.endExclusive);
        N.checkArgNotNull(by, cs.by);

        return startInclusive.cachedRange(endExclusive.ordinal(), by);
    }

    /**
     * Returns an immutable set of Percentage values within the specified closed range.
     * Both the start and end values are inclusive.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableSet<Percentage> highRange = Percentage.rangeClosed(Percentage._90, Percentage._99);
     * // Returns set containing: _90, _91, _92, _93, _94, _95, _96, _97, _98, _99
     * }</pre>
     *
     * @param startInclusive the starting percentage (inclusive), must not be {@code null}.
     * @param endInclusive the ending percentage (inclusive), must not be {@code null}.
     * @return an immutable set containing all {@code Percentage} values in the specified closed range.
     * @throws IllegalArgumentException if {@code startInclusive} or {@code endInclusive} is {@code null}
     */
    public static ImmutableSet<Percentage> rangeClosed(final Percentage startInclusive, final Percentage endInclusive) throws IllegalArgumentException {
        N.checkArgNotNull(startInclusive, cs.startInclusive);
        N.checkArgNotNull(endInclusive, cs.endInclusive);

        return startInclusive.cachedRange(endInclusive.ordinal() + 1, _0_0001);
    }

    /**
     * Returns an immutable set of Percentage values within the specified closed range with a step increment.
     * Both the start and end values are inclusive.
     *
     * <p>The step uses the same discrete-table modulo rule as
     * {@link #range(Percentage, Percentage, Percentage)}: only constants whose scaled
     * difference from {@code startInclusive} is a multiple of {@code by} are included.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableSet<Percentage> everyFifth = Percentage.rangeClosed(Percentage._5, Percentage._20, Percentage._5);
     * // Returns set containing: _5, _10, _15, _20
     * }</pre>
     *
     * @param startInclusive the starting percentage (inclusive), must not be {@code null}.
     * @param endInclusive the ending percentage (inclusive), must not be {@code null}.
     * @param by the step increment between percentages, must not be {@code null}.
     * @return an immutable set containing {@code Percentage} values at the specified intervals.
     * @throws IllegalArgumentException if any argument is {@code null}
     */
    public static ImmutableSet<Percentage> rangeClosed(final Percentage startInclusive, final Percentage endInclusive, final Percentage by)
            throws IllegalArgumentException {
        N.checkArgNotNull(startInclusive, cs.startInclusive);
        N.checkArgNotNull(endInclusive, cs.endInclusive);
        N.checkArgNotNull(by, cs.by);

        return startInclusive.cachedRange(endInclusive.ordinal() + 1, by);
    }

    // Convert both upper-bound conventions to an exclusive ordinal, which can equal VALUES.length.
    private ImmutableSet<Percentage> cachedRange(final int end, final Percentage step) {
        final int start = ordinal();
        if (start >= end) {
            return ImmutableSet.empty();
        }

        RangeCache cache = RANGES.get(start);
        if (cache == null) {
            final RangeCache candidate = new RangeCache(this);
            final RangeCache existing = RANGES.compareAndExchange(start, null, candidate);
            cache = existing == null ? candidate : existing;
        }

        return cache.get(end, step);
    }

    // Each nonempty range contains its start, so equal results always belong to the same cache.
    static final class RangeCache {
        private final Percentage first;
        private final AtomicReferenceArray<AtomicReferenceArray<ImmutableSet<Percentage>>> rows = new AtomicReferenceArray<>(VALUES.length);
        private final Map<EnumSet<Percentage>, ImmutableSet<Percentage>> results = new ConcurrentHashMap<>();

        RangeCache(final Percentage first) {
            this.first = first;
        }

        ImmutableSet<Percentage> get(final int end, final Percentage step) {
            final int start = first.ordinal();
            final int index = step.ordinal();
            AtomicReferenceArray<ImmutableSet<Percentage>> row = rows.get(index);

            if (row == null) {
                final AtomicReferenceArray<ImmutableSet<Percentage>> candidate = new AtomicReferenceArray<>(VALUES.length - start);
                final AtomicReferenceArray<ImmutableSet<Percentage>> existing = rows.compareAndExchange(index, null, candidate);
                row = existing == null ? candidate : existing;
            }

            final int slot = end - start - 1;
            ImmutableSet<Percentage> result = row.get(slot);

            if (result == null) {
                final EnumSet<Percentage> matched = EnumSet.of(first);

                for (int i = start + 1; i < end; i++) {
                    if ((VALUES[i].intVal - first.intVal) % step.intVal == 0) {
                        matched.add(VALUES[i]);
                    }
                }

                // Many bounds and steps select the same discrete values. The private EnumSet is never
                // mutated after publication. Concurrent misses always publish the same immutable result.
                result = results.computeIfAbsent(matched, members -> new ImmutableSet<>(new OrderedRange(members), false, true));
                row.set(slot, result);
            }

            return result;
        }
    }

    // EnumSet stores this table in a single word and iterates in declaration order, but its
    // spliterator does not advertise ORDERED. Preserve that guarantee for parallel callers.
    private static final class OrderedRange extends AbstractSet<Percentage> {
        private final EnumSet<Percentage> members;

        OrderedRange(final EnumSet<Percentage> members) {
            this.members = members;
        }

        @Override
        public int size() {
            return members.size();
        }

        @Override
        public boolean contains(final Object value) {
            return members.contains(value);
        }

        @Override
        public Iterator<Percentage> iterator() {
            return members.iterator();
        }

        @Override
        public Spliterator<Percentage> spliterator() {
            return Spliterators.spliterator(members, Spliterator.DISTINCT | Spliterator.ORDERED | Spliterator.NONNULL | Spliterator.IMMUTABLE);
        }
    }

    /**
     * Returns the decimal representation of this percentage.
     * For example, 95% returns 0.95, 0.1% returns 0.001.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double value = Percentage._75.doubleValue();               // returns 0.75
     * double calculation = 1000 * Percentage._10.doubleValue();  // returns 100.0
     * }</pre>
     *
     * @return the decimal value of this percentage.
     */
    public double doubleValue() {
        return val;
    }

    /**
     * Returns the string representation of this percentage.
     * The format includes the percentage sign, e.g., "95%" or "0.01%".
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Percentage p = Percentage._95;
     * String str = p.toString();   // returns "95%"
     * }</pre>
     *
     * @return the string representation of this percentage.
     */
    @Override
    public String toString() {
        return str;
    }

}
