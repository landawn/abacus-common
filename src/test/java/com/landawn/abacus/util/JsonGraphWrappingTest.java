package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONPropertyIgnore;
import org.json.JSONPropertyName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
public class JsonGraphWrappingTest {
    public interface Conditional {
        @JSONPropertyIgnore
        String getIgnored();
    }

    public static final class Child implements Conditional {
        int calls;
        Object next;

        @JSONPropertyName("item")
        public Object getNext() {
            calls++;
            return next;
        }

        @Override
        public String getIgnored() {
            calls += 99;
            return "ignored";
        }
    }

    public record Entry(String title, Object payload) {
    }

    public record Fields(String island, String issue, String getter, String URL, String getURL, boolean isReady, int get, int is, String _id,
            @JSONPropertyIgnore List<String> actions, @JSONPropertyName("label") String getTitle) {
        public String runAction() {
            actions.add("ran");
            return "unrelated method";
        }

        public String getDescription() {
            return "extra getter";
        }

        public String getIsland() {
            actions.add("duplicate");
            return "shadow";
        }
    }

    @Test
    public void nestedRecordComponentsKeepTheirNamesAndUnrelatedMethodsStayIdle() {
        final List<String> actions = new ArrayList<>();
        final Fields source = new Fields("one", "two", "three", "four", "five", false, 7, 8, "id", actions, "title");
        final JSONObject result = JsonUtil.wrap(List.of(source)).getJSONObject(0);

        assertEquals(List.of(), actions);
        assertEquals(Map.ofEntries(Map.entry("island", "one"), Map.entry("issue", "two"), Map.entry("getter", "three"), Map.entry("URL", "four"),
                Map.entry("getURL", "five"), Map.entry("isReady", false), Map.entry("get", 7), Map.entry("is", 8), Map.entry("_id", "id"),
                Map.entry("label", "title"), Map.entry("description", "extra getter")), result.toMap());
    }

    @Test
    public void gettersRetainOwnershipOfReturnedResources() throws IOException {
        try (StringReader reader = new StringReader("owned by caller")) {
            final Child child = new Child();
            child.next = reader;
            JsonUtil.wrap(List.of(child));
            assertEquals(1, child.calls);
            assertEquals('o', reader.read());
        }
    }

    @Test
    public void mapValuesFollowJsonObjectConventionsAndAliasesAreIndependent() {
        final Map<Object, Object> map = new LinkedHashMap<>();
        map.put("omitted", null);
        map.put(5, JSONObject.NULL);
        map.put("numbers", new Object[] { (short) 1, 2L, null });
        final JSONArray array = JsonUtil.wrap(List.of(map, map));
        final JSONObject first = array.getJSONObject(0);
        assertEquals(2, first.length());
        assertSame(JSONObject.NULL, first.get("5"));
        assertEquals(Short.class, first.getJSONArray("numbers").get(0).getClass());
        assertEquals(Long.class, first.getJSONArray("numbers").get(1).getClass());
        assertSame(JSONObject.NULL, first.getJSONArray("numbers").get(2));

        first.getJSONArray("numbers").put(4);
        assertEquals(3, array.getJSONObject(1).getJSONArray("numbers").length());

        map.put("bad", Double.NaN);
        assertEquals("JSON does not allow non-finite numbers.", assertThrows(JSONException.class, () -> JsonUtil.wrap(List.of(map))).getMessage());
        map.put("bad", null);
        map.put(null, null);
        assertEquals("Null key.", assertThrows(NullPointerException.class, () -> JsonUtil.wrap(List.of(map))).getMessage());
    }

    @Test
    public void nestedMapKeysRejectTextCollisionsAndCyclesBeforeStringification() {
        final Map<Object, String> keys = new LinkedHashMap<>();
        keys.put(1, "first");
        keys.put("1", "second");
        assertThrows(JSONException.class, () -> JsonUtil.wrap(List.of(keys)));

        keys.put(1, null);
        keys.put(List.of(1, 2), "pair");
        assertEquals(Map.of("1", "second", "[1, 2]", "pair"), JsonUtil.wrap(List.of(keys)).getJSONObject(0).toMap());

        final Map<String, String> distinct = new IdentityHashMap<>();
        distinct.put(new String("key"), "first");
        distinct.put(new String("key"), "second");
        assertThrows(JSONException.class, () -> JsonUtil.wrap(distinct));

        final List<Object> cycle = new ArrayList<>();
        cycle.add(List.of(cycle));
        final Map<Object, String> cyclicKey = new IdentityHashMap<>();
        cyclicKey.put(cycle, "never formatted");
        assertTrue(assertThrows(JSONException.class, () -> JsonUtil.wrap(List.of(cyclicKey))).getMessage().contains("Cyclic"));
    }

    public record Renamed(@JSONPropertyName("title") String name, @JSONPropertyIgnore List<String> calls) {
        public String getName() {
            calls.add("name");
            return "duplicate";
        }

        public String getTitle() {
            calls.add("title");
            return "duplicate";
        }
    }

    public record Duplicate(@JSONPropertyName("title") String name, String title) {
    }

    public static final class DuplicateGetter {
        @JSONPropertyName("title")
        public String getName() {
            return "name";
        }

        public String getTitle() {
            return "title";
        }
    }

    public static final class BooleanGetter {
        @JSONPropertyName("flag")
        public boolean getFlag() {
            return true;
        }

        public boolean isFlag() {
            return true;
        }
    }

    @Test
    public void componentAliasesTakePrecedenceWhileUnrelatedKeysMustBeDistinct() {
        final List<String> calls = new ArrayList<>();
        final JSONArray result = JsonUtil.wrap(List.of(new Renamed("original", calls), new BooleanGetter()));
        assertEquals(Map.of("title", "original"), result.getJSONObject(0).toMap());
        assertTrue(calls.isEmpty());
        assertEquals(Map.of("flag", true), result.getJSONObject(1).toMap());

        assertThrows(JSONException.class, () -> JsonUtil.wrap(List.of(new Duplicate("a", "b"))));
        assertThrows(JSONException.class, () -> JsonUtil.wrap(List.of(new DuplicateGetter())));
    }

    @Test
    public void sharedObjectsRemainIndependentAndEachOccurrenceInvokesTheGetterOnce() {
        final Child child = new Child();
        final JSONObject nativeValue = new JSONObject().put("id", 17);
        child.next = nativeValue;
        final List<Object> shared = List.of(new Entry("test", child));
        final JSONArray result = JsonUtil.wrap(new Object[] { shared, shared });

        assertNotSame(result.get(0), result.get(1));
        for (int i = 0; i < 2; i++) {
            final JSONObject entry = result.getJSONArray(i).getJSONObject(0);
            assertEquals("test", entry.getString("title"));
            final JSONObject nested = entry.getJSONObject("payload");
            assertEquals(1, nested.length());
            assertSame(nativeValue, nested.get("item"));
        }

        assertEquals(2, child.calls);
    }

    @Test
    public void mixedCyclesExitBeforeVisitingTheSameGetterTwice() {
        final Child child = new Child();
        final Object[] array = { child };
        child.next = Map.of("array", array);

        final JSONException failure = assertThrows(JSONException.class, () -> JsonUtil.wrap(List.of(child)));
        assertEquals("Cyclic JSON wrapping reference", failure.getMessage());
        assertEquals(1, child.calls);

        child.next = List.of(1, 2);
        assertEquals(2, JsonUtil.wrap(array).getJSONObject(0).getJSONArray("item").length());
    }

    @Test
    public void deepContainersFollowTheNestingLimitInBothDirections() {
        Object[] nested = { "leaf" };
        for (int level = 0; level < 512; level++) {
            nested = new Object[] { nested };
        }

        final JSONArray atLimit = JsonUtil.wrap(nested);
        assertEquals(1, JsonUtil.unwrap(atLimit).size());
        final Object[] beyondLimit = { nested };
        assertTrue(assertThrows(JSONException.class, () -> JsonUtil.wrap(beyondLimit)).getMessage().contains("depth limit"));
        final JSONArray tooDeep = new JSONArray().put(atLimit);
        assertTrue(assertThrows(IllegalArgumentException.class, () -> JsonUtil.unwrap(tooDeep)).getMessage().contains("nesting limit"));
    }

    @Test
    public void nestedPrimitiveArraysRetainBoxTypesAndOccupyOneNestingLevel() {
        final JSONArray arrays = JsonUtil.wrap(List.of(new boolean[] { true }, new char[] { 'a' }, new byte[] { 2 }, new short[] { 3 }, new int[] { 4 },
                new long[] { 5 }, new float[] { -0.0f }, new double[] { -0.0d }));
        assertEquals(List.of(List.of(true), List.of('a'), List.of((byte) 2), List.of((short) 3), List.of(4), List.of(5L), List.of(-0.0f), List.of(-0.0d)),
                arrays.toList());
        assertThrows(JSONException.class, () -> JsonUtil.wrap(List.of(new double[] { Double.NaN })));

        Object[] nested = { new int[] { 1 } };
        for (int level = 1; level < 512; level++) {
            nested = new Object[] { nested };
        }
        assertEquals(1, JsonUtil.unwrap(JsonUtil.wrap(nested)).size());
        final Object[] tooDeep = { nested };
        assertThrows(JSONException.class, () -> JsonUtil.wrap(tooDeep));
    }

    @Test
    public void saturatedCollectionSizesCannotTruncateOrAllocateAnImpossibleBuffer() {
        final Multiset<String> many = new Multiset<>();
        many.add("x", Integer.MAX_VALUE);
        many.add("y");

        for (final var values : List.of(many, Collections.nCopies(Integer.MAX_VALUE, "x"))) {
            // The raw Java leaf is legal in an Object slot and must stay opaque during source indexing.
            final JSONArray input = new JSONArray().put((Object) values);
            assertSame(values, JsonUtil.unwrap(input, List.class).get(0));
            assertThrows(JSONException.class, () -> JsonUtil.wrap(values));
            assertThrows(IllegalArgumentException.class, () -> JsonUtil.unwrap(input, List[].class));
            assertThrows(IllegalArgumentException.class, () -> JsonUtil.unwrap(input, String[][].class));
        }
    }

    @Test
    public void indexingAliasesDoesNotTraverseOpaqueLeavesAsConversionTargets() {
        final List<Object> opaque = new ArrayList<>();
        opaque.add(opaque);
        final JSONArray aliases = new JSONArray();

        for (int i = 0; i < 128; i++) {
            aliases.put((Object) opaque);
        }

        final List<?> result = JsonUtil.unwrap(aliases, List.class);
        assertEquals(128, result.size());
        assertSame(opaque, result.get(0));
        assertSame(opaque, result.get(127));
        assertThrows(IllegalArgumentException.class, () -> JsonUtil.toList(aliases, String.class));

        final Object copies = Collections.nCopies(250_000, opaque);
        final JSONArray grouped = new JSONArray().put(copies);
        assertSame(copies, JsonUtil.unwrap(grouped, List.class).get(0));
        assertThrows(IllegalArgumentException.class, () -> JsonUtil.toList(grouped, String.class));
    }

    @Test
    public void scalarConversionChecksTheFullPathToASharedSubtreeInEitherOrder() {
        final Object shared = nestedLists(400, "leaf");
        final Object longer = nestedLists(200, shared);

        for (final Object root : List.of(List.of(shared, longer), List.of(longer, shared), nestedLists(513, "leaf"))) {
            // Keep the raw Java graph inside the JSONArray so conversion to String
            // needs to follow these aliases before invoking its own formatter.
            final JSONArray source = new JSONArray().put(root);
            final IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> JsonUtil.toList(source, String.class));
            assertEquals("JSON conversion exceeds the nesting limit of 512", failure.getMessage());
        }

        final Object leaf = List.of(1);
        final Object aliases = List.of(leaf, List.of(leaf), leaf);
        assertEquals(List.of("[[1], [[1]], [1]]", "[1]"), JsonUtil.toList(new JSONArray().put(aliases).put(leaf), String.class));
    }

    private static Object nestedLists(final int levels, Object value) {
        for (int i = 0; i < levels; i++) {
            value = List.of(value);
        }
        return value;
    }
}
