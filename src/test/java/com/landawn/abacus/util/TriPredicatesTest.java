package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.function.TriPredicate;

public class TriPredicatesTest extends TestBase {

    @Test
    public void testAlwaysTrue() {
        final TriPredicate<String, Integer, Boolean> p1 = TriPredicates.alwaysTrue();
        final TriPredicate<Object, Object, Object> p2 = TriPredicates.alwaysTrue();
        assertSame(p1, p2);

        assertTrue(p1.test("a", 1, true));
        assertTrue(p1.test("", 0, false));
        assertTrue(p1.test(null, null, null));
        assertFalse(p1.negate().test("a", 1, true));
    }

    @Test
    public void testAlwaysFalse() {
        final TriPredicate<String, Integer, Boolean> p1 = TriPredicates.alwaysFalse();
        final TriPredicate<Object, Object, Object> p2 = TriPredicates.alwaysFalse();
        assertSame(p1, p2);

        assertFalse(p1.test("a", 1, true));
        assertFalse(p1.test("", 0, false));
        assertFalse(p1.test(null, null, null));
        assertTrue(p1.negate().test("a", 1, true));
    }

    @Test
    public void testCombinators() {
        final TriPredicate<String, Integer, Boolean> t = TriPredicates.alwaysTrue();
        final TriPredicate<String, Integer, Boolean> f = TriPredicates.alwaysFalse();

        assertFalse(t.and(f).test("x", 1, true));
        assertTrue(t.or(f).test("x", 1, false));
    }

    @Test
    public void testUtilityClassStructure() throws Exception {
        assertTrue(Modifier.isFinal(TriPredicates.class.getModifiers()));

        final Constructor<?>[] constructors = TriPredicates.class.getDeclaredConstructors();
        assertEquals(1, constructors.length);
        assertTrue(Modifier.isPrivate(constructors[0].getModifiers()));

        constructors[0].setAccessible(true);
        assertNotNull(constructors[0].newInstance());
    }
}
