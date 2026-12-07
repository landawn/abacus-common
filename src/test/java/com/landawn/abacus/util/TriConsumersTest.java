package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class TriConsumersTest extends TestBase {

    @Test
    public void testUtilityClassStructure() throws Exception {
        assertTrue(Modifier.isFinal(TriConsumers.class.getModifiers()));

        final Constructor<?>[] constructors = TriConsumers.class.getDeclaredConstructors();
        assertEquals(1, constructors.length);
        assertTrue(Modifier.isPrivate(constructors[0].getModifiers()));

        constructors[0].setAccessible(true);
        assertNotNull(constructors[0].newInstance());
    }
}
