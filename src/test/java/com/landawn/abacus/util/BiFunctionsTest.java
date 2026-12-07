package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.function.IntBiObjFunction;

public class BiFunctionsTest extends TestBase {

    @Test
    public void testSelectFirstAndSecond() {
        assertEquals("first", BiFunctions.<String, Integer> selectFirst().apply("first", 2));
        assertNull(BiFunctions.<String, Integer> selectFirst().apply(null, 2));
        assertEquals(2, BiFunctions.<String, Integer> selectSecond().apply("first", 2));
        assertNull(BiFunctions.<String, Integer> selectSecond().apply("first", null));
    }

    @Test
    public void testCollectionFactories() {
        final List<String> list = new ArrayList<>(List.of("a"));
        assertSame(list, BiFunctions.<String, List<String>> ofAdd().apply(list, "b"));
        assertEquals(List.of("a", "b"), list);

        assertSame(list, BiFunctions.<String, List<String>> ofAddAll().apply(list, List.of("c", "d")));
        assertEquals(List.of("a", "b", "c", "d"), list);

        assertSame(list, BiFunctions.<String, List<String>> ofRemove().apply(list, "b"));
        assertEquals(List.of("a", "c", "d"), list);

        assertSame(list, BiFunctions.<String, List<String>> ofRemoveAll().apply(list, List.of("a", "d")));
        assertEquals(List.of("c"), list);
    }

    @Test
    public void testMapFactories() {
        final Map<String, Integer> map = new HashMap<>();
        assertSame(map, BiFunctions.<String, Integer, Map<String, Integer>, Map.Entry<String, Integer>> ofPut().apply(map, Map.entry("a", 1)));
        assertEquals(Map.of("a", 1), map);

        assertSame(map, BiFunctions.<String, Integer, Map<String, Integer>> ofPutAll().apply(map, Map.of("b", 2)));
        assertEquals(Map.of("a", 1, "b", 2), map);

        assertSame(map, BiFunctions.<String, Integer, Map<String, Integer>> ofRemoveByKey().apply(map, "a"));
        assertEquals(Map.of("b", 2), map);
    }

    @Test
    public void testIndexed() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> BiFunctions.indexed(null));

        final com.landawn.abacus.util.function.BiFunction<String, Integer, String> fn = BiFunctions.indexed((idx, s, n) -> {
            if (idx == 1) {
                throw new IllegalStateException("fail");
            }
            return idx + ":" + s + ":" + n;
        });

        assertEquals("0:a:1", fn.apply("a", 1));
        assertThrows(IllegalStateException.class, () -> fn.apply("b", 2));
        assertEquals("2:c:3", fn.apply("c", 3));

        final Field idxField = fn.getClass().getDeclaredField("idx");
        idxField.setAccessible(true);
        idxField.setLong(fn, Integer.MAX_VALUE);
        assertEquals("2147483647:z:9", fn.apply("z", 9));
        assertThrows(ArithmeticException.class, () -> fn.apply("overflow", 0));
    }

    @Test
    public void testOfMerge() {
        final BiFunction<Joiner, Joiner, Joiner> merge = BiFunctions.ofMerge();
        final Joiner a = Joiner.with(",").append("x");
        final Joiner b = Joiner.with(",").append("y");
        assertSame(a, merge.apply(a, b));
        assertEquals("x,y", a.toString());
    }

    @Test
    public void testOfAppend() {
        final BiFunction<StringBuilder, Integer, StringBuilder> append = BiFunctions.ofAppend();
        final StringBuilder sb = new StringBuilder("n=");
        assertSame(sb, append.apply(sb, 5));
        assertEquals("n=5", sb.toString());
    }

    @Test
    public void testIndexed_contravariantFunction() {
        // indexed(..) takes IntBiObjFunction<? super T, ? super U, ? extends R>: a function declared on supertypes
        // (and returning a subtype of R) must be accepted as is.
        final IntBiObjFunction<CharSequence, Object, String> superFn = (idx, cs, obj) -> idx + ":" + cs.length() + ":" + obj;
        final com.landawn.abacus.util.function.BiFunction<String, Integer, CharSequence> fn = BiFunctions.indexed(superFn);

        assertEquals("0:2:7", fn.apply("hi", 7));
        assertEquals("1:5:8", fn.apply("hello", 8));
        assertEquals("2:3:9", fn.apply("abc", 9));
    }
}
