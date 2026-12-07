/*
 * Copyright (C) 2015 HaiYang Li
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

/**
 * An enumeration representing the twelve months of the Gregorian calendar.
 * Each month is associated with its corresponding numeric value (1-12).
 *
 * <p>This enum provides a convenient way to work with months in a type-safe manner,
 * avoiding the use of raw integer values which can be error-prone.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * Month month = Month.JANUARY;
 * int monthNumber = month.intValue();   // returns 1
 *
 * Month decoded = Month.of(3);   // returns MARCH
 * }</pre>
 *
 */
public enum Month {

    /**
     * January, the first month of the year (numeric value: 1).
     */
    JANUARY(1),

    /**
     * February, the second month of the year (numeric value: 2).
     */
    FEBRUARY(2),

    /**
     * March, the third month of the year (numeric value: 3).
     */
    MARCH(3),

    /**
     * April, the fourth month of the year (numeric value: 4).
     */
    APRIL(4),

    /**
     * May, the fifth month of the year (numeric value: 5).
     */
    MAY(5),

    /**
     * June, the sixth month of the year (numeric value: 6).
     */
    JUNE(6),

    /**
     * July, the seventh month of the year (numeric value: 7).
     */
    JULY(7),

    /**
     * August, the eighth month of the year (numeric value: 8).
     */
    AUGUST(8),

    /**
     * September, the ninth month of the year (numeric value: 9).
     */
    SEPTEMBER(9),

    /**
     * October, the tenth month of the year (numeric value: 10).
     */
    OCTOBER(10),

    /**
     * November, the eleventh month of the year (numeric value: 11).
     */
    NOVEMBER(11),

    /**
     * December, the twelfth month of the year (numeric value: 12).
     */
    DECEMBER(12);

    private final int intValue;

    /**
     * Constructs a {@code Month} constant with the specified numeric value.
     *
     * @param intValue the numeric value of this month (1–12)
     */
    Month(final int intValue) {
        this.intValue = intValue;
    }

    /**
     * Returns the numeric value of this month.
     * January is 1, February is 2, and so on through December which is 12.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Month.MARCH.intValue();     // returns 3
     * Month.DECEMBER.intValue();  // returns 12
     * }</pre>
     *
     * @return the numeric value of this month (1-12)
     * @see #of(int)
     */
    public int intValue() {
        return intValue;
    }

    /**
     * Returns the {@code Month} enum constant corresponding to the specified numeric value.
     *
     * <p>This method converts numeric month values (1–12) to the corresponding
     * {@code Month} enum constant. This is useful when working with legacy code or
     * external systems that represent months as integers.</p>
     *
     * <p>Note: {@code Month.of(3)} looks a constant up by its numeric value, whereas the
     * compiler-generated {@code Month.valueOf("MARCH")} looks one up by its name.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Month jan = Month.of(1);   // returns JANUARY
     * Month dec = Month.of(12);  // returns DECEMBER
     * }</pre>
     *
     * @param intValue the numeric value of the month (must be between 1 and 12 inclusive)
     * @return the corresponding {@code Month} enum constant; never {@code null}
     * @throws IllegalArgumentException if {@code intValue} is not between 1 and 12 inclusive.
     * @see #intValue()
     */
    public static Month of(final int intValue) throws IllegalArgumentException {
        switch (intValue) {
            case 1:
                return JANUARY;

            case 2:
                return FEBRUARY;

            case 3:
                return MARCH;

            case 4:
                return APRIL;

            case 5:
                return MAY;

            case 6:
                return JUNE;

            case 7:
                return JULY;

            case 8:
                return AUGUST;

            case 9:
                return SEPTEMBER;

            case 10:
                return OCTOBER;

            case 11:
                return NOVEMBER;

            case 12:
                return DECEMBER;

            default:
                throw new IllegalArgumentException("No mapping instance found by int value: " + intValue);
        }
    }
}
