package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.function.Function;
import com.landawn.abacus.util.function.IntObjFunction;

public class FunctionsTest extends TestBase {

    @Test
    public void testIndexed_nullFunction() {
        assertThrows(IllegalArgumentException.class, () -> Functions.indexed(null));
    }

    @Test
    public void testIndexed_sequentialAndExceptionConsumesIndex() throws Exception {
        final AtomicBoolean invokedAfterMax = new AtomicBoolean(false);
        final Function<String, String> function = Functions.indexed((idx, s) -> {
            if ("overflow".equals(s)) {
                invokedAfterMax.set(true);
            }
            if (idx == 1) {
                throw new IllegalStateException("boom");
            }
            return idx + ":" + s;
        });

        assertEquals("0:a", function.apply("a"));
        assertThrows(IllegalStateException.class, () -> function.apply("b"));
        assertEquals("2:c", function.apply("c"));

        final Field idxField = function.getClass().getDeclaredField("idx");
        idxField.setAccessible(true);
        idxField.setLong(function, Integer.MAX_VALUE);

        assertEquals("2147483647:max", function.apply("max"));
        final ArithmeticException ex1 = assertThrows(ArithmeticException.class, () -> function.apply("overflow"));
        assertEquals("Index exceeds Integer.MAX_VALUE", ex1.getMessage());
        // Sticky exhaustion: subsequent invocations keep failing without wrapping or invoking user code.
        final ArithmeticException ex2 = assertThrows(ArithmeticException.class, () -> function.apply("overflow"));
        assertEquals("Index exceeds Integer.MAX_VALUE", ex2.getMessage());
        assertFalse(invokedAfterMax.get());
    }

    @Test
    public void testIndexed_independentInstances() {
        final Function<String, String> f1 = Functions.indexed((i, s) -> i + ":" + s);
        final Function<String, String> f2 = Functions.indexed((i, s) -> i + ":" + s);

        assertEquals("0:x", f1.apply("x"));
        assertEquals("1:y", f1.apply("y"));
        assertEquals("0:z", f2.apply("z"));
    }

    @Test
    public void testIndexed_nullElementAndNullResult() {
        final Function<String, String> fn = Functions.indexed((i, s) -> s == null ? null : i + ":" + s);

        assertNull(fn.apply(null));
        assertEquals("1:ok", fn.apply("ok"));
    }

    @Test
    public void testIndexed_contravariantInputAndCovariantOutput() {
        final IntObjFunction<CharSequence, Integer> charSeqFn = (idx, cs) -> idx * 10 + cs.length();
        final Function<String, Number> stringToNumberFn = Functions.indexed(charSeqFn);

        assertEquals(2, stringToNumberFn.apply("hi"));
        assertEquals(15, stringToNumberFn.apply("hello"));
    }
}
