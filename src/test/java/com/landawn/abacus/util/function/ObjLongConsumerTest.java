package com.landawn.abacus.util.function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class ObjLongConsumerTest extends TestBase {

    @Test
    public void testAccept() {
        final List<String> result = new ArrayList<>();
        ObjLongConsumer<String> consumer = (t, value) -> result.add(t + ":" + value);
        consumer.accept("test", 5L);
        assertEquals(1, result.size());
        assertEquals("test:5", result.get(0));
    }

    @Test
    public void testAndThen() {
        final List<String> result = new ArrayList<>();
        ObjLongConsumer<String> first = (t, value) -> result.add(t + ":" + value);
        ObjLongConsumer<String> second = (t, value) -> result.add(value + ":" + t);
        first.andThen(second).accept("test", 5L);
        assertEquals(2, result.size());
        assertEquals("test:5", result.get(0));
        assertEquals("5:test", result.get(1));
    }

    @Test
    public void testFunctionalInterface() {
        assertNotNull(ObjLongConsumer.class.getAnnotation(FunctionalInterface.class));
    }

    @Test
    public void testAndThenRejectsNullImmediately() {
        ObjLongConsumer<String> instance = (a, b) -> {
        };
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> instance.andThen((ObjLongConsumer) null));
    }

    @Test
    public void testAndThenWithJdkObjLongConsumer() {
        final List<String> log = new ArrayList<>();
        final ObjLongConsumer<StringBuilder> first = StringBuilder::append;
        final java.util.function.ObjLongConsumer<CharSequence> after = (cs, v) -> log.add(cs.toString() + ":" + v);

        final StringBuilder sb = new StringBuilder("v=");
        first.andThen(after).accept(sb, 42L);

        assertEquals("v=42", sb.toString());
        assertEquals(1, log.size());
        assertEquals("v=42:42", log.get(0));
    }
}
