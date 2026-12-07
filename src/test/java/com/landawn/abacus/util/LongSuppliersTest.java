package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.function.LongSupplier;

public class LongSuppliersTest extends TestBase {

    @Test
    public void testOfCurrentTimeMillis() {
        final LongSupplier supplier = LongSuppliers.ofCurrentTimeMillis();
        assertNotNull(supplier);
        assertSame(supplier, LongSuppliers.ofCurrentTimeMillis());

        final long before = System.currentTimeMillis();
        final long value = supplier.getAsLong();
        final long after = System.currentTimeMillis();

        assertTrue(value >= before && value <= after);
    }
}
