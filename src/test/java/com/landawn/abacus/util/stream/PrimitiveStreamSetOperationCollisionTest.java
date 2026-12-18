package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.Suppliers;

class PrimitiveStreamSetOperationCollisionTest extends TestBase {

    @Test
    void floatOperationsPreserveMultiplicityWhenCountTableFallsBack() {
        final List<Float> collisions = new ArrayList<>();
        for (int bits = 0x3f80_0000; collisions.size() < 80; bits++) {
            if ((floatBucket(bits) & 511) == 0) {
                collisions.add(Float.intBitsToFloat(bits));
            }
        }

        final List<Float> left = new ArrayList<>(List.of(+0.0f, +0.0f, -0.0f, Float.intBitsToFloat(0x7fc0_0001), 2.0f));
        final List<Float> right = new ArrayList<>(List.of(+0.0f, -0.0f, -0.0f, Float.NaN, 3.0f));
        appendCollisionCases(collisions, left, right);

        final float[] source = new float[left.size()];
        for (int i = 0; i < source.length; i++) {
            source[i] = left.get(i);
        }

        assertSetOperations(left, right, values -> FloatStream.of(FloatIterator.of(source)).intersection(values).boxed().toList(),
                values -> FloatStream.of(FloatIterator.of(source)).difference(values).boxed().toList(),
                values -> FloatStream.of(FloatIterator.of(source)).symmetricDifference(values).boxed().toList());
    }

    @Test
    void doubleOperationsPreserveMultiplicityWhenCountTableFallsBack() {
        final List<Double> collisions = new ArrayList<>();
        for (long bits = 0x3ff0_0000_0000_0000L; collisions.size() < 80; bits++) {
            if ((doubleBucket(bits) & 511) == 0) {
                collisions.add(Double.longBitsToDouble(bits));
            }
        }

        final List<Double> left = new ArrayList<>(List.of(+0.0, +0.0, -0.0, Double.longBitsToDouble(0x7ff8_0000_0000_0001L), 2.0));
        final List<Double> right = new ArrayList<>(List.of(+0.0, -0.0, -0.0, Double.NaN, 3.0));
        appendCollisionCases(collisions, left, right);

        final double[] source = new double[left.size()];
        for (int i = 0; i < source.length; i++) {
            source[i] = left.get(i);
        }

        assertSetOperations(left, right, values -> DoubleStream.of(DoubleIterator.of(source)).intersection(values).boxed().toList(),
                values -> DoubleStream.of(DoubleIterator.of(source)).difference(values).boxed().toList(),
                values -> DoubleStream.of(DoubleIterator.of(source)).symmetricDifference(values).boxed().toList());
    }

    private static <T> void appendCollisionCases(final List<T> collisions, final List<T> left, final List<T> right) {
        left.addAll(collisions.subList(0, 50));
        left.add(collisions.get(49));
        left.addAll(collisions.subList(50, 70));
        right.addAll(collisions.subList(0, 50));
        right.add(collisions.get(49));
        right.add(collisions.get(49));
        right.addAll(collisions.subList(50, collisions.size()));
    }

    private static <T> void assertSetOperations(final List<T> left, final List<T> right, final Function<Collection<T>, List<T>> intersection,
            final Function<Collection<T>, List<T>> difference, final Function<Collection<T>, List<T>> symmetricDifference) {
        final List<T> common = new ArrayList<>();
        final List<T> leftOnly = new ArrayList<>();
        final List<T> rightOnly = new ArrayList<>(right);

        for (final T value : left) {
            (rightOnly.remove(value) ? common : leftOnly).add(value);
        }

        final List<T> eitherOnly = new ArrayList<>(leftOnly);
        eitherOnly.addAll(rightOnly);

        final Multiset<T> counted = new Multiset<>(Suppliers.ofLinkedHashMap());
        counted.addAll(right);
        for (final Collection<T> values : List.of(right, counted)) {
            assertEquals(common, intersection.apply(values));
            assertEquals(leftOnly, difference.apply(values));
            assertEquals(eitherOnly, symmetricDifference.apply(values));
        }
    }

    // Select bit patterns that collide through 512 slots. The assertions use boxed equality and list removal as the oracle.
    private static int floatBucket(int bits) {
        bits = (bits ^ (bits >>> 16)) * 0x7feb352d;
        bits = (bits ^ (bits >>> 15)) * 0x846ca68b;
        return bits ^ (bits >>> 16);
    }

    private static int doubleBucket(long bits) {
        bits = (bits ^ (bits >>> 33)) * 0xff51afd7ed558ccdL;
        bits = (bits ^ (bits >>> 33)) * 0xc4ceb9fe1a85ec53L;
        return (int) (bits ^ (bits >>> 33));
    }
}
