package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.annotation.JsonXmlField;

/**
 * Review 2026-11-26 (round e): RowDataset bean conversion fixes.
 */
public class ReviewFixes20261126eRowDatasetTest extends TestBase {

    public static class Item {
        private String name;

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }

        @Override
        public String toString() {
            return "Item(" + name + ")";
        }
    }

    public static class BB {
        private List<Item> items;

        public List<Item> getItems() {
            return items;
        }

        public void setItems(final List<Item> items) {
            this.items = items;
        }

        @Override
        public String toString() {
            return "BB(" + items + ")";
        }
    }

    public static class AA {
        private int id;
        private List<Item> items;
        private BB b;

        public int getId() {
            return id;
        }

        public void setId(final int id) {
            this.id = id;
        }

        public List<Item> getItems() {
            return items;
        }

        public void setItems(final List<Item> items) {
            this.items = items;
        }

        public BB getB() {
            return b;
        }

        public void setB(final BB b) {
            this.b = b;
        }

        @Override
        public String toString() {
            return "AA(" + id + "," + items + "," + b + ")";
        }
    }

    public static class Gc {
        private String name;

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }

        @Override
        public String toString() {
            return "Gc(" + name + ")";
        }
    }

    public static class Child {
        private Gc gc1;
        private Gc gc2;

        public Gc getGc1() {
            return gc1;
        }

        public void setGc1(final Gc gc1) {
            this.gc1 = gc1;
        }

        public Gc getGc2() {
            return gc2;
        }

        public void setGc2(final Gc gc2) {
            this.gc2 = gc2;
        }

        @Override
        public String toString() {
            return "Child(" + gc1 + "," + gc2 + ")";
        }
    }

    public static class Parent {
        private int id;
        private Child child;

        public int getId() {
            return id;
        }

        public void setId(final int id) {
            this.id = id;
        }

        public Child getChild() {
            return child;
        }

        public void setChild(final Child child) {
            this.child = child;
        }

        @Override
        public String toString() {
            return "Parent(" + id + "," + child + ")";
        }
    }

    public static class Parent2 {
        private int id;
        private Gc gc1;
        private Gc gc2;

        public int getId() {
            return id;
        }

        public void setId(final int id) {
            this.id = id;
        }

        public Gc getGc1() {
            return gc1;
        }

        public void setGc1(final Gc gc1) {
            this.gc1 = gc1;
        }

        public Gc getGc2() {
            return gc2;
        }

        public void setGc2(final Gc gc2) {
            this.gc2 = gc2;
        }

        @Override
        public String toString() {
            return "Parent2(" + id + "," + gc1 + "," + gc2 + ")";
        }
    }

    public static class BadBean {
        @JsonXmlField(name = " x ")
        private String x;

        public String getX() {
            return x;
        }

        public void setX(final String x) {
            this.x = x;
        }
    }

    // B8a: the plural prefix fallback ("item" -> BB.items) must be resolved against the nested level's columns.
    @Test
    public void testToMapAndToMultimapResolveNestedPluralPrefixPerLevel() {
        final List<String> cols = Arrays.asList("id", "items.name", "b.item.name");
        final Dataset ds = Dataset.rows(cols, new Object[][] { { 1, "x", "y" } });

        final AA expected = ds.getRow(0, AA.class);
        assertNotNull(expected.getB());
        assertEquals("[Item(y)]", String.valueOf(expected.getB().getItems()));
        assertEquals(expected.toString(), ds.toList(AA.class).get(0).toString());
        assertEquals(expected.toString(), ds.stream(AA.class).toList().get(0).toString());

        final Map<Object, AA> map = ds.toMap("id", cols, AA.class);
        assertEquals(expected.toString(), map.get(1).toString());
        assertEquals("AA(1,[Item(x)],BB([Item(y)]))", map.get(1).toString());

        final ListMultimap<Object, AA> multimap = ds.toMultimap("id", cols, AA.class);
        assertEquals(1, multimap.get(1).size());
        assertEquals(expected.toString(), multimap.get(1).get(0).toString());
    }

    // B8b: an invalid bean class is rejected on an empty range, as toList(0, 0, rowType) does.
    @Test
    public void testToMapAndToMultimapRejectInvalidBeanOnEmptyRange() {
        final Dataset ds = Dataset.rows(Arrays.asList("k", "x"), new Object[][] { { 1, "a" } });

        assertThrows(IllegalArgumentException.class, () -> ds.toList(0, 0, BadBean.class));
        assertThrows(IllegalArgumentException.class, () -> ds.toMap(0, 0, "k", Arrays.asList("x"), BadBean.class));
        assertThrows(IllegalArgumentException.class, () -> ds.toMultimap(0, 0, "k", Arrays.asList("x"), BadBean.class));
        // Non-empty range unchanged.
        assertThrows(IllegalArgumentException.class, () -> ds.toMap(0, 1, "k", Arrays.asList("x"), BadBean.class));
        assertThrows(IllegalArgumentException.class, () -> ds.toMultimap(0, 1, "k", Arrays.asList("x"), BadBean.class));
    }

    // B8c: an all-null grandchild contributes no bean in a merging conversion, like an all-null depth-1 child.
    @Test
    public void testToMergedEntitiesSkipsAllNullGrandchild() {
        final Dataset ds1 = Dataset.rows(Arrays.asList("id", "gc1.name", "gc2.name"), new Object[][] { { 1, "a", null } });
        final List<Parent2> depth1 = ds1.toMergedEntities(Arrays.asList("id"), ds1.columnNames(), Parent2.class);
        assertEquals("[Parent2(1,Gc(a),null)]", depth1.toString());

        final Dataset ds2 = Dataset.rows(Arrays.asList("id", "child.gc1.name", "child.gc2.name"), new Object[][] { { 1, "a", null } });
        final List<Parent> depth2 = ds2.toMergedEntities(Arrays.asList("id"), ds2.columnNames(), Parent.class);
        assertEquals(1, depth2.size());
        assertEquals("Gc(a)", String.valueOf(depth2.get(0).getChild().getGc1()));
        assertNull(depth2.get(0).getChild().getGc2());

        // Non-merging conversion keeps building the nested bean, as before.
        assertEquals("[Parent(1,Child(Gc(a),Gc(null)))]", ds2.toList(Parent.class).toString());
        assertEquals("[Parent2(1,Gc(a),Gc(null))]", ds1.toList(Parent2.class).toString());
    }

    // B8c: the grandchild masking also holds for an all-null grandchild in a later merged row only.
    @Test
    public void testToMergedEntitiesSkipsAllNullGrandchildPerRow() {
        final Dataset ds = Dataset.rows(Arrays.asList("id", "child.gc1.name", "child.gc2.name"), new Object[][] { { 1, "a", "b" }, { 2, "c", null } });
        final List<Parent> result = ds.toMergedEntities(Arrays.asList("id"), ds.columnNames(), Parent.class);
        assertEquals("[Parent(1,Child(Gc(a),Gc(b))), Parent(2,Child(Gc(c),null))]", result.toString());
    }
}
