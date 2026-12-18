package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.StringWriter;
import java.util.AbstractCollection;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.annotation.JsonXmlCreator;
import com.landawn.abacus.annotation.JsonXmlValue;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.ImmutableMap;
import com.landawn.abacus.util.ListMultimap;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Objectory;

@Tag("unit")
class ContainerAppendReviewTest {
    public static final class Node {
        @JsonXmlValue
        Object next;

        @JsonXmlCreator
        public static Node of(final Object next) {
            final Node node = new Node();
            node.next = next;
            return node;
        }
    }

    @Test
    void objectValuedAccessorMayHideAnIndirectCycle() throws IOException {
        final Node node = Node.of(null);
        node.next = Node.of(node);
        final Type<Node> type = Type.of(Node.class);
        assertThrows(ParsingException.class, () -> type.stringOf(node));
        final BufferedJsonWriter out = Objectory.createBufferedJsonWriter();
        try {
            assertThrows(ParsingException.class, () -> type.serializeTo(out, node, JsonSerConfig.create().setCircularReferenceSupported(false)));
            type.serializeTo(out, node, JsonSerConfig.create().setCircularReferenceSupported(true));
            assertEquals("null", out.toString());
            node.next = "ok";
            assertEquals("ok", type.stringOf(node));
        } finally {
            Objectory.recycle(out);
        }
    }

    @Test
    void arrayCreationUsesTheDeclaredComponentClass() {
        final Type<?> type = new ObjectArrayType<>(AbstractMap.SimpleEntry[].class);
        assertEquals(AbstractMap.SimpleEntry[].class, type.valueOf("[]").getClass());
        assertEquals(AbstractMap.SimpleEntry[].class, type.collectionToArray(List.of()).getClass());
    }

    @Test
    void arrayLengthsFollowTheIteratorWhenCollectionSizeChanges() {
        for (final int estimate : new int[] { 0, 1, 5 }) {
            assertArrayEquals(new String[] { "x", "x", "x" }, Type.of(String[].class).collectionToArray(changingSize(estimate, "x")));
            assertArrayEquals(new boolean[] { true, true, true }, Type.of(boolean[].class).collectionToArray(changingSize(estimate, true)));
            assertArrayEquals(new byte[] { 1, 1, 1 }, Type.of(byte[].class).collectionToArray(changingSize(estimate, (byte) 1)));
            assertArrayEquals(new char[] { 'a', 'a', 'a' }, Type.of(char[].class).collectionToArray(changingSize(estimate, 'a')));
            assertArrayEquals(new short[] { 2, 2, 2 }, Type.of(short[].class).collectionToArray(changingSize(estimate, (short) 2)));
            assertArrayEquals(new int[] { 3, 3, 3 }, Type.of(int[].class).collectionToArray(changingSize(estimate, 3)));
            assertArrayEquals(new long[] { 4, 4, 4 }, Type.of(long[].class).collectionToArray(changingSize(estimate, 4L)));
            assertArrayEquals(new float[] { 5, 5, 5 }, Type.of(float[].class).collectionToArray(changingSize(estimate, 5f)));
            assertArrayEquals(new double[] { 6, 6, 6 }, Type.of(double[].class).collectionToArray(changingSize(estimate, 6d)));
        }
    }

    private static <T> AbstractCollection<T> changingSize(final int estimate, final T value) {
        // Model a concurrent collection changing between size() and iterator() without using a timing race.
        return new AbstractCollection<>() {
            @Override
            public int size() {
                return estimate;
            }

            @Override
            public Iterator<T> iterator() {
                return List.of(value, value, value).iterator();
            }
        };
    }

    @Test
    void cyclicAppendStopsAndReleasesTheActivePath() throws IOException {
        final List<Object> list = new ArrayList<>();
        final Map<String, Object> map = new LinkedHashMap<>();
        final Object[] array = { list, list };
        list.add(map);
        map.put("k", array);

        final Type<Object[]> type = Type.of(Object[].class);
        assertThrows(IllegalArgumentException.class, () -> type.appendTo(new StringBuilder(), array));
        assertThrows(IllegalArgumentException.class, () -> type.appendTo(new StringWriter(), array));

        map.put("k", 1);
        final StringWriter out = new StringWriter();
        type.appendTo(out, array);
        assertEquals("[[{k:1}], [{k:1}]]", out.toString());
    }

    @Test
    void selfReferencesInEachContainerAreDetected() {
        final Object[] array = new Object[1];
        array[0] = array;
        final List<Object> list = new ArrayList<>();
        list.add(list);
        final Map<String, Object> map = new LinkedHashMap<>();
        map.put("k", map);

        assertThrows(IllegalArgumentException.class, () -> Type.of(Object[].class).appendTo(new StringBuilder(), array));
        assertThrows(IllegalArgumentException.class, () -> Type.of("List<Object>").appendTo(new StringBuilder(), list));
        assertThrows(IllegalArgumentException.class, () -> Type.of("Map<String, Object>").appendTo(new StringBuilder(), map));
    }

    @Test
    void multimapCycleIsDetectedAcrossJsonWriterBoundaries() {
        final ListMultimap<String, Object> map = N.newLinkedListMultimap();
        final Type<ListMultimap<String, Object>> type = Type.of("ListMultimap<String, Object>");
        map.put("k", map);
        assertThrows(ParsingException.class, () -> type.stringOf(map));
        map.clear();
        map.put("k", 1);
        assertEquals("{\"k\": [1]}", type.stringOf(map));

        final com.google.common.collect.ArrayListMultimap<String, Object> guava = com.google.common.collect.ArrayListMultimap.create();
        final Type<com.google.common.collect.ArrayListMultimap<String, Object>> guavaType = Type
                .of("com.google.common.collect.ArrayListMultimap<String, Object>");
        guava.put("k", guava);
        assertThrows(ParsingException.class, () -> guavaType.stringOf(guava));
        guava.clear();
        guava.put("k", 1);
        assertEquals("{\"k\": [1]}", guavaType.stringOf(guava));
    }

    @Test
    void immutableMapViewCanReferToItselfThroughItsBackingMap() throws IOException {
        final Map<String, Object> backing = new LinkedHashMap<>();
        backing.put("k", 1);
        final ImmutableMap<String, Object> view = ImmutableMap.wrap(backing);
        final Type<ImmutableMap<String, Object>> type = Type.of("ImmutableMap<String, Object>");
        backing.put("k", view);
        assertThrows(IllegalArgumentException.class, () -> type.appendTo(new StringBuilder(), view));
        assertThrows(IllegalArgumentException.class, () -> type.appendTo(new StringWriter(), view));
        backing.put("k", null);
        final StringBuilder out = new StringBuilder();
        type.appendTo(out, view);
        assertEquals("{k:null}", out.toString());
    }

    @Test
    void cyclicEntryHonorsTheJsonPolicy() throws IOException {
        final Map.Entry<String, Object> entry = new AbstractMap.SimpleEntry<>("k", null);
        entry.setValue(entry);
        final Type<Map.Entry<String, Object>> type = Type.of("Map.Entry<String, Object>");
        assertThrows(IllegalArgumentException.class, () -> type.appendTo(new StringBuilder(), entry));

        final BufferedJsonWriter out = Objectory.createBufferedJsonWriter();
        try {
            type.serializeTo(out, entry, JsonSerConfig.create().setCircularReferenceSupported(true));
            assertEquals("{\"k\":null}", out.toString());
            assertThrows(ParsingException.class, () -> type.serializeTo(out, entry, JsonSerConfig.create().setCircularReferenceSupported(false)));
        } finally {
            Objectory.recycle(out);
        }
    }
}
