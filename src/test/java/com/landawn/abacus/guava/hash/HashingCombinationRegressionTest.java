package com.landawn.abacus.guava.hash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.google.common.hash.HashCode;

@Tag("unit")
public class HashingCombinationRegressionTest {

    @Test
    void combinationsPreserveGuavaByteArithmeticAcrossWidthsAndRepresentations() {
        final Random random = new Random(4231);
        for (final int width : new int[] { 1, 3, 4, 5, 7, 8, 9, 16 }) {
            final List<HashCode> inputs = new ArrayList<>();
            final byte[] bytes = new byte[width];
            Arrays.fill(bytes, (byte) 0xff);
            inputs.add(HashCode.fromBytes(bytes));
            inputs.add(HashCode.fromBytes(bytes));

            for (int i = 0; i < 32; i++) {
                random.nextBytes(bytes);
                final HashCode hash = HashCode.fromBytes(bytes);
                if ((i & 1) == 0 && width == 4) {
                    inputs.add(HashCode.fromInt(hash.asInt()));
                } else if ((i & 1) == 0 && width == 8) {
                    inputs.add(HashCode.fromLong(hash.asLong()));
                } else {
                    inputs.add(hash);
                }

                final var ordered = inputs.iterator();
                final var unordered = inputs.iterator();
                final HashCode orderedResult = Hashing.combineOrdered(() -> ordered);
                final HashCode unorderedResult = Hashing.combineUnordered(() -> unordered);
                assertEquals(com.google.common.hash.Hashing.combineOrdered(inputs), orderedResult);
                assertEquals(com.google.common.hash.Hashing.combineUnordered(inputs), unorderedResult);
                assertSame(hash.getClass(), orderedResult.getClass());
                assertSame(hash.getClass(), unorderedResult.getClass());
            }
        }
    }

    @Test
    void singletonAndInvalidCombinationsKeepTheirContracts() {
        for (final HashCode code : List.of(HashCode.fromInt(-1), HashCode.fromLong(Long.MIN_VALUE))) {
            assertSame(code, Hashing.combineOrdered(List.of(code)));
            assertSame(code, Hashing.combineUnordered(List.of(code)));
            assertThrows(IllegalArgumentException.class, () -> Hashing.combineOrdered(code, code, HashCode.fromBytes(new byte[16])));
            assertThrows(NullPointerException.class, () -> Hashing.combineUnordered(Arrays.asList(code, code, null)));
        }
    }
}
