package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractSequentialList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.parser.XmlDeserConfig;
import com.landawn.abacus.type.Type;

// Review fixes 2026-11-26 (second review, util group C): initHashCapacity back to r148's capacities, fromXml(..., Type)
// leaving nested open containers alone, and ListMultimap.wrap with a read-only AbstractSequentialList value class.
public class ReviewFixes20261126cUtilTest extends TestBase {

    // r148's formula, copied verbatim as the reference.
    private static int r148InitHashCapacity(final int expectedSize) {
        if (expectedSize == 0) {
            return 0;
        }

        return expectedSize < CommonUtil.MAX_HASH_LENGTH ? (int) (expectedSize / 0.75) + 1 : CommonUtil.MAX_ARRAY_SIZE;
    }

    @Test
    public void testInitHashCapacityMatchesR148() {
        for (int n = 0; n <= 100_000; n++) {
            if (CommonUtil.initHashCapacity(n) != r148InitHashCapacity(n)) {
                assertEquals(r148InitHashCapacity(n), CommonUtil.initHashCapacity(n), "expectedSize = " + n);
            }
        }

        final int[] large = { 3 << 20, 3 << 28, 1 << 30, 1_500_000_000, CommonUtil.MAX_HASH_LENGTH - 1, CommonUtil.MAX_HASH_LENGTH,
                CommonUtil.MAX_HASH_LENGTH + 1, CommonUtil.MAX_ARRAY_SIZE, Integer.MAX_VALUE };

        for (final int n : large) {
            assertEquals(r148InitHashCapacity(n), CommonUtil.initHashCapacity(n), "expectedSize = " + n);
            assertTrue(CommonUtil.initHashCapacity(n) > 0, "expectedSize = " + n);
        }
    }

    @Test
    public void testUnflattenOrderMatchesR148() {
        final Map<String, Object> flat = new LinkedHashMap<>();
        flat.put("a.b", 1);
        flat.put("a.c", 2);
        flat.put("d", 3);

        final Map<String, Object> result = Maps.unflatten(flat);

        assertEquals(Arrays.asList("a", "d"), new ArrayList<>(result.keySet()));
        assertEquals("{a={b=1, c=2}, d=3}", result.toString());
    }

    @Test
    public void testFromXmlNestedArrayIsNotForcedToOuterElementType() {
        final Object[][] array = N.fromXml("<array>[[1, 2]]</array>", Type.of("Object[][]"));
        assertEquals("[[1, 2]]", Arrays.deepToString(array));

        final Object[][] arrayWithConfig = N.fromXml("<array>[[1, 2]]</array>", (XmlDeserConfig) null, Type.of("Object[][]"));
        assertEquals("[[1, 2]]", Arrays.deepToString(arrayWithConfig));
    }

    @Test
    public void testFromXmlListOfArraysIsNotForcedToOuterElementType() {
        final List<Object[]> list = N.fromXml("<list>[[1, 2]]</list>", Type.of("List<Object[]>"));
        assertEquals("[[1, 2]]", Arrays.deepToString(list.toArray()));

        final List<Object[]> listWithConfig = N.fromXml("<list>[[1, 2]]</list>", XmlDeserConfig.create(), Type.of("List<Object[]>"));
        assertEquals("[[1, 2]]", Arrays.deepToString(listWithConfig.toArray()));
    }

    /** A read-only sequential list: add(int, E) is AbstractSequentialList's, and its list iterator cannot add. */
    public static final class ReadOnlySequentialList<E> extends AbstractSequentialList<E> {
        private final List<E> elements;

        public ReadOnlySequentialList() {
            this(Collections.emptyList());
        }

        ReadOnlySequentialList(final List<E> elements) {
            this.elements = elements;
        }

        @Override
        public ListIterator<E> listIterator(final int index) {
            return Collections.unmodifiableList(elements).listIterator(index);
        }

        @Override
        public int size() {
            return elements.size();
        }
    }

    @Test
    public void testWrapReadOnlySequentialListFallsBackToArrayListForNewKeys() {
        final Map<String, List<Integer>> map = new HashMap<>();
        final List<Integer> existing = new ReadOnlySequentialList<>(Arrays.asList(1, 2));
        map.put("a", existing);

        final ListMultimap<String, Integer> multimap = ListMultimap.wrap(map);

        assertTrue(multimap.put("b", 3));
        assertEquals(ArrayList.class, map.get("b").getClass());
        assertEquals(Arrays.asList(3), map.get("b"));
        assertSame(existing, map.get("a"));
    }

    @Test
    public void testWrapLinkedListKeepsLinkedListForNewKeys() {
        final Map<String, List<Integer>> map = new HashMap<>();
        map.put("a", new LinkedList<>(Arrays.asList(1, 2)));

        final ListMultimap<String, Integer> multimap = ListMultimap.wrap(map);

        assertTrue(multimap.put("b", 3));
        assertEquals(LinkedList.class, map.get("b").getClass());
        assertEquals(Arrays.asList(3), map.get("b"));
    }

    /** A writable sequential list that does not override add(int, E): its list iterator adds. */
    public static final class WritableSequentialList<E> extends AbstractSequentialList<E> {
        private final LinkedList<E> elements = new LinkedList<>();

        public WritableSequentialList() {
        }

        @Override
        public ListIterator<E> listIterator(final int index) {
            return elements.listIterator(index);
        }

        @Override
        public int size() {
            return elements.size();
        }
    }

    @Test
    public void testWrapWritableSequentialListIsKeptForNewKeys() {
        final Map<String, List<Integer>> map = new HashMap<>();
        final WritableSequentialList<Integer> existing = new WritableSequentialList<>();
        existing.add(1);
        map.put("a", existing);

        final ListMultimap<String, Integer> multimap = ListMultimap.wrap(map);

        assertTrue(multimap.put("b", 3));
        assertEquals(WritableSequentialList.class, map.get("b").getClass());
        assertEquals(Arrays.asList(3), map.get("b"));
    }
}
