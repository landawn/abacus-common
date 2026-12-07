package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class MutabilityTest extends TestBase {

    @Test
    public void testEnumValuesAndValueOf() {
        assertArrayEquals(new Mutability[] { Mutability.KNOWN_UNMODIFIABLE, Mutability.KNOWN_MUTABLE, Mutability.UNKNOWN }, Mutability.values());
        assertEquals(Mutability.KNOWN_UNMODIFIABLE, Mutability.valueOf("KNOWN_UNMODIFIABLE"));
        assertEquals(Mutability.KNOWN_MUTABLE, Mutability.valueOf("KNOWN_MUTABLE"));
        assertEquals(Mutability.UNKNOWN, Mutability.valueOf("UNKNOWN"));
    }

    @Test
    public void testCollectionMutabilityClassification() {
        assertEquals(Mutability.KNOWN_UNMODIFIABLE, N.mutabilityOf(List.of("a", "b")));
        assertEquals(Mutability.KNOWN_UNMODIFIABLE, N.mutabilityOf(ImmutableList.of("a", "b")));
        assertEquals(Mutability.KNOWN_MUTABLE, N.mutabilityOf(new ArrayList<>()));
        assertEquals(Mutability.KNOWN_MUTABLE, N.mutabilityOf(new HashSet<>()));
        assertEquals(Mutability.UNKNOWN, N.mutabilityOf(Arrays.asList("a", "b")));
        assertEquals(Mutability.UNKNOWN, N.mutabilityOf((Collection<?>) null));
    }

    @Test
    public void testMapMutabilityClassification() {
        assertEquals(Mutability.KNOWN_UNMODIFIABLE, N.mutabilityOf(Map.of("k", "v")));
        assertEquals(Mutability.KNOWN_UNMODIFIABLE, N.mutabilityOf(ImmutableMap.of("k", "v")));
        assertEquals(Mutability.KNOWN_MUTABLE, N.mutabilityOf(new HashMap<>()));
        assertEquals(Mutability.KNOWN_MUTABLE, N.mutabilityOf(new LinkedHashMap<>()));
        assertEquals(Mutability.UNKNOWN, N.mutabilityOf(Collections.synchronizedMap(new HashMap<>())));
        assertEquals(Mutability.UNKNOWN, N.mutabilityOf((Map<?, ?>) null));
    }
}
