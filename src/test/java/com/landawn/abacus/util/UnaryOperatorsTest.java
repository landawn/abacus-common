package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.function.Function;
import com.landawn.abacus.util.function.UnaryOperator;

public class UnaryOperatorsTest extends TestBase {

    @Test
    public void testIdentityReturnsSingletonAndPreservesInput() {
        final UnaryOperator<String> strIdentity = UnaryOperators.identity();
        final UnaryOperator<Integer> intIdentity = UnaryOperators.identity();
        final Object marker = new Object();

        assertSame(strIdentity, intIdentity);
        assertEquals("hello", strIdentity.apply("hello"));
        assertEquals(42, intIdentity.apply(42));
        assertSame(marker, UnaryOperators.identity().apply(marker));
        assertNull(strIdentity.apply(null));
    }

    @Test
    public void testIdentityCompositionAndNullChecks() {
        final UnaryOperator<String> identity = UnaryOperators.identity();
        final UnaryOperator<String> trim = String::trim;
        final UnaryOperator<String> upper = String::toUpperCase;

        assertEquals("HELLO", identity.andThen(trim).andThen(upper).apply("  hello  "));
        assertEquals("HELLO", identity.compose(upper).compose(trim).apply("  hello  "));

        final Function<String, Integer> lengthWithIdentity = identity.andThen((java.util.function.Function<String, Integer>) String::length);
        assertEquals(5, lengthWithIdentity.apply("hello"));

        assertThrows(NullPointerException.class, () -> identity.andThen((java.util.function.UnaryOperator<String>) null));
        assertThrows(NullPointerException.class, () -> identity.compose((java.util.function.UnaryOperator<String>) null));
        assertThrows(NullPointerException.class, () -> identity.andThen((java.util.function.Function<String, String>) null));
        assertThrows(NullPointerException.class, () -> identity.compose((java.util.function.Function<String, String>) null));
    }

    @Test
    public void testIdentityToThrowable() throws Exception {
        final UnaryOperator<String> identity = UnaryOperators.identity();
        final Throwables.UnaryOperator<String, Exception> throwableOp = identity.toThrowable();

        assertSame(identity, throwableOp);
        assertEquals("abc", throwableOp.apply("abc"));
        assertNull(throwableOp.apply(null));
    }
}
