package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class UUIDTypeTest extends TestBase {

    private UUIDType uuidType;
    private UUID testUUID;

    @BeforeEach
    public void setUp() {
        uuidType = (UUIDType) createType(UUID.class);
        testUUID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
    }

    @Test
    public void testClazz() {
        Class<?> clazz = uuidType.javaType();
        assertNotNull(clazz);
        assertEquals(UUID.class, clazz);
    }

    @Test
    public void testStringOf() {
        String result = uuidType.stringOf(testUUID);
        assertNotNull(result);
        assertEquals("550e8400-e29b-41d4-a716-446655440000", result);
    }

    @Test
    public void testStringOfNull() {
        String result = uuidType.stringOf(null);
        assertNull(result);
    }

    @Test
    public void testValueOf() {
        UUID result = uuidType.valueOf("550e8400-e29b-41d4-a716-446655440000");
        assertNotNull(result);
        assertEquals(testUUID, result);
    }

    @Test
    public void testValueOfEmptyString() {
        UUID result = uuidType.valueOf("");
        assertNull(result);
    }

    @Test
    public void testValueOfNull() {
        UUID result = uuidType.valueOf((String) null);
        assertNull(result);
    }

    @Test
    public void testValueOfRandomUUID() {
        String randomUUIDString = UUID.randomUUID().toString();
        UUID result = uuidType.valueOf(randomUUIDString);
        assertNotNull(result);
        assertEquals(randomUUIDString, result.toString());
    }

    @Test
    public void testValueOfInvalidUUID() {
        assertThrows(IllegalArgumentException.class, () -> {
            uuidType.valueOf("not-a-valid-uuid");
        });

        // UUID.fromString itself accepts this shortened form on some JDKs, but it is
        // not the canonical 8-4-4-4-12 wire format documented by UUIDType.
        assertThrows(IllegalArgumentException.class, () -> uuidType.valueOf("1-1-1-1-1"));
    }

    @Test
    public void testValueOfAcceptsCanonicalUpperCaseUUID() {
        assertEquals(testUUID, uuidType.valueOf("550E8400-E29B-41D4-A716-446655440000"));
    }

    // ---- review fixes 2026-09-06, T2-10 (WONTFIX, documented): isImmutable is the inherited package default ----

    @Test
    public void reviewFixes20260906_isImmutableIsTheInheritedDefault() {
        // Documented in the class javadoc: like the java.time/URI/URL handlers, UUIDType does not override the flag.
        assertEquals(false, uuidType.isImmutable());
        assertEquals(false, createType(java.net.URI.class).isImmutable());
        assertEquals(true, uuidType.equals(testUUID, uuidType.valueOf(uuidType.stringOf(testUUID))));
    }

    @Test
    public void testUuidTypeIsComparable() {
        assertTrue(new UUIDType().isComparable());
    }

    @Test
    public void testValueOfUnicodeWhitespaceAndControlChars() {
        assertNull(uuidType.valueOf("\u3000  \t "));
        // trim() as in r148: Unicode spaces are not removed, leading/trailing control characters are.
        assertThrows(IllegalArgumentException.class, () -> uuidType.valueOf("\u3000550e8400-e29b-41d4-a716-446655440000\u3000"));
        assertEquals(testUUID, uuidType.valueOf("\u0000550e8400-e29b-41d4-a716-446655440000"));
    }
}
