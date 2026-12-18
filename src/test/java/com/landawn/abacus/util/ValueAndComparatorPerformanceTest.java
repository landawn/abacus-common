package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.ParameterizedType;
import java.util.AbstractMap.SimpleImmutableEntry;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

class ValueAndComparatorPerformanceTest extends TestBase {
    @Test
    void openTypeAliasesKeepSupplementaryIdentifierCharactersAndDollarSigns() throws Exception {
        class Open<\uD801\uDC00$Date> {
            Map<\uD801\uDC00$Date, List<? super java.util.Date>[]> field;
        }

        assertEquals("Map<\uD801\uDC00$Date, List<? super JUDate>[]>", ClassUtil.getParameterizedTypeNameByField(Open.class.getDeclaredField("field")));
    }

    private abstract static class ArrayMapRef<T> extends TypeReference<Map<String, List<? extends T[]>>> {
    }

    private static final class NumbersRef extends ArrayMapRef<Number> {
    }

    private static final class StringsRef extends ArrayMapRef<String> {
    }

    @Test
    void repeatedTypeCaptureKeepsConcreteBindingsAndDefensiveCopies() {
        final TypeReference<Map<String, List<? extends Number[]>>> numbers = new TypeReference<>() {
        };
        final TypeReference<Map<String, List<? extends String[]>>> strings = new TypeReference<>() {
        };
        final ParameterizedType type = (ParameterizedType) new NumbersRef().javaType();
        type.getActualTypeArguments()[1] = Object.class;

        for (int i = 0; i < 3; i++) {
            assertEquals(numbers, new NumbersRef());
            assertEquals(strings, new StringsRef());
            assertEquals(numbers.type(), new NumbersRef().type());
            assertEquals(strings.type(), new StringsRef().type());
        }
    }

    @Test
    void fractionPowersReduceBeforeSquaringAndCheckBothTermLimits() {
        assertEquals(Fraction.of(Integer.MIN_VALUE, 1), Fraction.of(-3, 6).pow(-31));
        assertThrows(ArithmeticException.class, () -> Fraction.of(3, 6).pow(-31));
        assertThrows(ArithmeticException.class, () -> Fraction.of(-3, 6).pow(31));
        assertEquals(Fraction.of(-1, 1 << 29), Fraction.of(-6, 12).pow(29));
        assertSame(Fraction.ZERO, Fraction.of(0, 1).pow(17));
        assertEquals("-2147483648/3", Fraction.of(Integer.MIN_VALUE, 3).toString());
        assertEquals("-715827882 2/3", Fraction.of(Integer.MIN_VALUE, 3).toProperString());
    }

    @Test
    void reversedEntryComparisonsReadLeftThenRightOnceAndSwapOnlyArguments() {
        final StringBuilder calls = new StringBuilder();
        final Map.Entry<Integer, Integer> left = entry(calls, 1, 3);
        final Map.Entry<Integer, Integer> right = entry(calls, 2, 4);
        final Comparator<Integer> comparator = (a, b) -> {
            calls.append('(').append(a).append(',').append(b).append(')');
            return Integer.compare(a, b);
        };

        assertEquals(1, Comparators.<Integer, Integer> reversedComparingByKey(comparator).compare(left, right));
        assertEquals("12(2,1)", calls.toString());
        calls.setLength(0);
        assertEquals(1, Comparators.<Integer, Integer> reversedComparingByValue(comparator).compare(left, right));
        assertEquals("34(4,3)", calls.toString());
    }

    private static Map.Entry<Integer, Integer> entry(final StringBuilder calls, final int key, final int value) {
        return new SimpleImmutableEntry<>(key, value) {
            @Override
            public Integer getKey() {
                calls.append(key);
                return super.getKey();
            }

            @Override
            public Integer getValue() {
                calls.append(value);
                return super.getValue();
            }
        };
    }
}
