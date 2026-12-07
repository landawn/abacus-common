package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.function.BiConsumer;
import com.landawn.abacus.util.function.IntBiObjConsumer;

public class BiConsumersTest extends TestBase {

    @Test
    public void testDoNothing() {
        final BiConsumer<String, Integer> noop = BiConsumers.doNothing();
        assertSame(noop, BiConsumers.doNothing());
        noop.accept("a", 1);
        noop.accept(null, null);
    }

    @Test
    public void testCollectionConsumers() {
        final List<String> list = new ArrayList<>(List.of("a"));
        BiConsumers.<String, List<String>> ofAdd().accept(list, "b");
        assertEquals(List.of("a", "b"), list);

        BiConsumers.<String, List<String>> ofAddAll().accept(list, List.of("c", "d"));
        assertEquals(List.of("a", "b", "c", "d"), list);

        BiConsumers.<String, List<String>> ofRemove().accept(list, "b");
        assertEquals(List.of("a", "c", "d"), list);

        BiConsumers.<String, List<String>> ofRemoveAll().accept(list, List.of("a", "d"));
        assertEquals(List.of("c"), list);
    }

    @Test
    public void testMapConsumers() {
        final Map<String, Integer> map = new HashMap<>();
        BiConsumers.<String, Integer, Map<String, Integer>, Map.Entry<String, Integer>> ofPut().accept(map, Map.entry("a", 1));
        assertEquals(Map.of("a", 1), map);

        BiConsumers.<String, Integer, Map<String, Integer>> ofPutAll().accept(map, Map.of("b", 2, "c", 3));
        assertEquals(Map.of("a", 1, "b", 2, "c", 3), map);

        BiConsumers.<String, Integer, Map<String, Integer>> ofRemoveByKey().accept(map, "b");
        assertEquals(Map.of("a", 1, "c", 3), map);
    }

    @Test
    public void testMergeAndAppend() {
        final Joiner j1 = Joiner.with(",").append("x");
        final Joiner j2 = Joiner.with(",").append("y");
        BiConsumers.ofMerge().accept(j1, j2);
        assertEquals("x,y", j1.toString());

        final StringBuilder sb = new StringBuilder("id=");
        BiConsumers.<Integer> ofAppend().accept(sb, 42);
        assertEquals("id=42", sb.toString());
    }

    @Test
    public void testIndexed() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> BiConsumers.indexed(null));

        final List<String> recorded = new ArrayList<>();
        final BiConsumer<String, Integer> consumer = BiConsumers.indexed((idx, s, n) -> {
            if (idx == 1) {
                throw new IllegalStateException("boom");
            }
            recorded.add(idx + ":" + s + ":" + n);
        });

        consumer.accept("a", 10);
        assertThrows(IllegalStateException.class, () -> consumer.accept("b", 20));
        consumer.accept("c", 30);
        assertEquals(List.of("0:a:10", "2:c:30"), recorded);

        final Field idxField = consumer.getClass().getDeclaredField("idx");
        idxField.setAccessible(true);
        idxField.setLong(consumer, Integer.MAX_VALUE);
        consumer.accept("max", 99);
        assertEquals("2147483647:max:99", recorded.get(2));
        assertThrows(ArithmeticException.class, () -> consumer.accept("overflow", 100));
    }

    @Test
    public void testIndexed_contravariantAction() {
        // indexed(..) takes IntBiObjConsumer<? super T, ? super U>: an action declared on supertypes must be accepted as is.
        final List<String> recorded = new ArrayList<>();
        final IntBiObjConsumer<CharSequence, Object> superAction = (idx, cs, obj) -> recorded.add(idx + ":" + cs.length() + ":" + obj);
        final BiConsumer<String, Integer> consumer = BiConsumers.indexed(superAction);

        consumer.accept("hi", 7);
        consumer.accept("hello", 8);
        consumer.accept("abc", 9);

        assertEquals(List.of("0:2:7", "1:5:8", "2:3:9"), recorded);
    }
}
