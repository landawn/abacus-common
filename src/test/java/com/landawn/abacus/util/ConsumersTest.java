package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.function.Consumer;
import com.landawn.abacus.util.function.IntObjConsumer;

public class ConsumersTest extends TestBase {

    @Test
    public void testIndexed_nullAction() {
        assertThrows(IllegalArgumentException.class, () -> Consumers.indexed(null));
    }

    @Test
    public void testIndexed_sequentialAndExceptionConsumesIndex() throws Exception {
        final AtomicBoolean invokedAfterMax = new AtomicBoolean(false);
        final List<String> recorded = new ArrayList<>();
        final Consumer<String> consumer = Consumers.indexed((idx, s) -> {
            if ("overflow".equals(s)) {
                invokedAfterMax.set(true);
            }
            if (idx == 1) {
                throw new IllegalStateException("boom");
            }
            recorded.add(idx + ":" + s);
        });

        consumer.accept("a");
        assertThrows(IllegalStateException.class, () -> consumer.accept("b"));
        consumer.accept("c");
        assertEquals(List.of("0:a", "2:c"), recorded);

        final Field idxField = consumer.getClass().getDeclaredField("idx");
        idxField.setAccessible(true);
        idxField.setLong(consumer, Integer.MAX_VALUE);

        consumer.accept("max");
        assertEquals("2147483647:max", recorded.get(2));
        assertThrows(ArithmeticException.class, () -> consumer.accept("overflow"));
        assertEquals(false, invokedAfterMax.get());
    }

    @Test
    public void testIndexed_independentInstances() {
        final List<String> out1 = new ArrayList<>();
        final List<String> out2 = new ArrayList<>();
        final Consumer<String> c1 = Consumers.indexed((i, s) -> out1.add(i + ":" + s));
        final Consumer<String> c2 = Consumers.indexed((i, s) -> out2.add(i + ":" + s));

        c1.accept("x");
        c1.accept("y");
        c2.accept("z");

        assertEquals(List.of("0:x", "1:y"), out1);
        assertEquals(List.of("0:z"), out2);
    }

    @Test
    public void testIndexed_contravariantAction() {
        final List<String> recorded = new ArrayList<>();
        final IntObjConsumer<CharSequence> charSeqAction = (idx, cs) -> recorded.add(idx + ":" + cs.length());
        final Consumer<String> stringConsumer = Consumers.indexed(charSeqAction);

        stringConsumer.accept("hi");
        stringConsumer.accept("hello");

        assertEquals(List.of("0:2", "1:5"), recorded);
    }
}
