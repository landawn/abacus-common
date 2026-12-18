package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.Spliterator;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

class LateBindingSizedSpliteratorTest extends TestBase {
    @Test
    void rejectedTraversalDoesNotFreezeTheSourceSize() {
        for (final boolean bulk : new boolean[] { false, true }) {
            final Multiset<String> source = new Multiset<>();
            source.add("a");
            final Spliterator<String> it = source.spliterator();
            if (bulk) {
                assertThrows(NullPointerException.class, () -> it.forEachRemaining(null));
            } else {
                assertThrows(NullPointerException.class, () -> it.tryAdvance(null));
            }

            source.add("a", 2);
            assertEquals(3, it.getExactSizeIfKnown());
            final List<String> values = new ArrayList<>();
            it.forEachRemaining(values::add);
            assertEquals(List.of("a", "a", "a"), values);
        }
    }
}
