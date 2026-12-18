package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class TupleCollectionSourceTest {
    @Test
    void standardListsMatchTheArrayFactoryAtEveryArity() {
        final List<Integer> values = List.of(0, 1, 2, 3, 4, 5, 6, 7, 8);
        for (int count = 0; count <= 9; count++) {
            final List<Integer> list = List.copyOf(values.subList(0, count));
            final Tuple<?> expected = Tuple.fromArray(list.toArray());
            assertEquals(expected, Tuple.fromCollection(list));
            assertEquals(expected, Tuple.fromCollection(new ArrayList<>(list)));
            assertEquals(expected, Tuple.fromCollection(new LinkedList<>(list)));
            assertEquals(expected, Tuple.fromCollection(Arrays.asList(list.toArray())));
            assertEquals(Tuple.fromArray(new Object[count]), Tuple.fromCollection(Collections.nCopies(count, null)));
        }
        assertThrows(IllegalArgumentException.class, () -> Tuple.fromCollection(Collections.nCopies(10, 1)));
    }

    @Test
    void customRandomAccessListsKeepTheirIteratorOrderAndActualSize() {
        final List<Integer> custom = new ArrayList<>(List.of(0, 1, 2)) {
            @Override
            public Integer get(final int index) {
                throw new AssertionError("Should use the custom iterator");
            }

            @Override
            public Iterator<Integer> iterator() {
                return List.of(8, 6).iterator();
            }
        };
        assertEquals(Tuple.of(8, 6), Tuple.fromCollection(custom));
    }
}
