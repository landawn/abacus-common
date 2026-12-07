package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class WindowAssignerTest extends TestBase {

    @Test
    public void testProcessTransformsIterator() {
        final WindowAssigner nonNullAssigner = new WindowAssigner() {
            @Override
            protected <T> ObjIterator<T> process(final ObjIterator<T> iterator) {
                return iterator.filter(Objects::nonNull);
            }
        };

        final ObjIterator<String> input = ObjIterator.of(Arrays.asList("a", null, "b", null, "c").iterator());
        final ObjIterator<String> result = nonNullAssigner.process(input);

        assertEquals(List.of("a", "b", "c"), result.toList());
        assertFalse(result.hasNext());
    }

    @Test
    public void testProcessEmptyAndNullPassThrough() {
        final WindowAssigner identityAssigner = new WindowAssigner() {
            @Override
            protected <T> ObjIterator<T> process(final ObjIterator<T> iterator) {
                return iterator;
            }
        };

        final ObjIterator<Integer> emptyResult = identityAssigner.process(ObjIterator.empty());
        assertFalse(emptyResult.hasNext());

        final ObjIterator<String> nullResult = identityAssigner.process(null);
        assertNull(nullResult);

        final ObjIterator<Integer> single = identityAssigner.process(ObjIterator.just(42));
        assertTrue(single.hasNext());
        assertEquals(42, single.next());
        assertFalse(single.hasNext());
    }
}
