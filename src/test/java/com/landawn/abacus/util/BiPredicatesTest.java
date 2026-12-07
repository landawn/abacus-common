package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.function.BiPredicate;
import com.landawn.abacus.util.function.IntBiObjPredicate;

public class BiPredicatesTest extends TestBase {

    @Test
    public void testBiPredicatesAlwaysFalse() {
        final java.util.function.BiPredicate<String, String> p = BiPredicates.alwaysFalse();
        assertSame(p, BiPredicates.alwaysFalse());
        assertFalse(p.test("a", "a"));
        assertFalse(p.test(null, null));
    }

    @Test
    public void testAlwaysTrue() {
        final BiPredicate<String, Integer> p = BiPredicates.alwaysTrue();
        assertSame(p, BiPredicates.alwaysTrue());
        assertTrue(p.test("a", 1));
        assertTrue(p.test(null, null));
    }

    @Test
    public void testIndexed() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> BiPredicates.indexed(null));

        final BiPredicate<String, String> p = BiPredicates.indexed((idx, a, b) -> {
            if (idx == 1) {
                throw new IllegalStateException("boom");
            }
            return idx % 2 == 0 && a.equals(b);
        });

        assertTrue(p.test("x", "x"));
        assertThrows(IllegalStateException.class, () -> p.test("x", "x"));
        assertTrue(p.test("y", "y"));
        assertFalse(p.test("y", "y"));

        final Field idxField = p.getClass().getDeclaredField("idx");
        idxField.setAccessible(true);
        idxField.setLong(p, Integer.MAX_VALUE);
        assertFalse(p.test("z", "z"));
        assertThrows(ArithmeticException.class, () -> p.test("z", "z"));
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    @Test
    public void testPackagePrivatePredicates() {
        assertTrue(BiPredicates.EQUAL.test("a", "a"));
        assertFalse(BiPredicates.EQUAL.test("a", "b"));
        assertTrue(BiPredicates.NOT_EQUAL.test("a", "b"));
        assertFalse(BiPredicates.NOT_EQUAL.test(null, null));

        assertTrue(((BiPredicate) BiPredicates.GREATER_THAN).test(5, 3));
        assertTrue(((BiPredicate) BiPredicates.GREATER_THAN_OR_EQUAL).test(5, 5));
        assertTrue(((BiPredicate) BiPredicates.LESS_THAN).test(3, 5));
        assertTrue(((BiPredicate) BiPredicates.LESS_THAN_OR_EQUAL).test(5, 5));
    }

    @Test
    public void testIndexed_contravariantPredicate() {
        // indexed(..) takes IntBiObjPredicate<? super T, ? super U>: a predicate declared on supertypes must be accepted as is.
        final List<String> recorded = new ArrayList<>();
        final IntBiObjPredicate<CharSequence, Object> superPredicate = (idx, cs, obj) -> {
            recorded.add(idx + ":" + cs.length() + ":" + obj);
            return idx < 2;
        };
        final BiPredicate<String, Integer> p = BiPredicates.indexed(superPredicate);

        assertTrue(p.test("hi", 7));
        assertTrue(p.test("hello", 8));
        assertFalse(p.test("abc", 9));

        assertEquals(List.of("0:2:7", "1:5:8", "2:3:9"), recorded);
    }
}
