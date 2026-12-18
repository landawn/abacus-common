package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.parser.KryoParser;
import com.landawn.abacus.parser.ParserFactory;

@Tag("unit")
class DatasetKryoTest {
    private static KryoParser parser() {
        assumeTrue(ParserFactory.isKryoParserAvailable());
        return ParserFactory.createKryoParser();
    }

    public record OnlyId(int id) {
    }

    @Test
    void aNestedSliceSerializesOnlyItsSelectionAndRetainsItsPolicy() {
        final KryoParser parser = parser();
        final byte[] excluded = new byte[8192];
        final Dataset source = Dataset.rows(List.of("id", "extra", "payload"),
                new Object[][] { { 1, excluded, null }, { 2, "left", excluded }, { 3, "right", excluded } });
        source.setProperties(Map.of("name", "test"));
        final Dataset view = source.slice(1, 3, List.of("extra", "id")).withMissingPropertyPolicy(Dataset.MissingPropertyPolicy.ERROR);
        view.moveToRow(1);
        final byte[] bytes = parser.encode(view);
        assertTrue(bytes.length < excluded.length);
        final String text = parser.serialize(view);
        source.clear();

        for (final Dataset received : List.of(parser.<Dataset> decode(bytes), parser.deserialize(text, RowDataset.class))) {
            assertEquals(List.of("extra", "id"), received.columnNames());
            assertEquals(List.of("left", "right"), received.getColumn(0));
            assertEquals(1, received.currentRowIndex());
            assertEquals(3, received.getInt("id"));
            assertEquals(Map.of("name", "test"), received.getProperties());
            assertTrue(received.isFrozen());
            assertThrows(IllegalStateException.class, received::clear);
            assertThrows(IllegalArgumentException.class, () -> received.toList(OnlyId.class));
        }
        assertThrows(ConcurrentModificationException.class, () -> parser.encode(view));
        assertThrows(ConcurrentModificationException.class, () -> parser.deepCopy(view));
    }

    @Test
    void anEmptyViewAndAPageSurviveInsideAnotherTable() {
        final KryoParser parser = parser();
        final Dataset source = Dataset.rows(List.of("v"), new Object[][] { { 1 }, { 2 }, { 3 } });
        final Dataset page = source.paginate(2).lastPage().orElseThrow();
        final Dataset empty = source.slice(0, 0, List.of());
        final Dataset table = Dataset.rows(List.of("item"), new Object[][] { { page }, { empty } });
        final Dataset copy = parser.decode(parser.encode(table));
        final Dataset pageCopy = copy.get(0, 0);
        final Dataset emptyCopy = copy.get(1, 0);
        source.addRow(new Object[] { 4 });
        assertEquals(List.of(3), pageCopy.getColumn(0));
        assertTrue(pageCopy.isFrozen());
        assertTrue(emptyCopy.isEmpty());
        assertEquals(0, emptyCopy.columnCount());
        assertTrue(emptyCopy.isFrozen());
        assertFalse(copy.isFrozen());
        copy.addRow(new Object[] { pageCopy });
        assertEquals(3, copy.size());
    }

    @Test
    void deepCopiesPreserveSelfReferencesSharedCellsAndNestedViews() {
        final KryoParser parser = parser();
        final List<Integer> payload = new ArrayList<>(List.of(1));
        final Dataset data = Dataset.rows(List.of("v", "ref"), new Object[][] { { payload, null }, { payload, null } });
        data.set(0, 1, data);
        data.set(1, 1, data.slice(0, 1));
        data.setProperties(Map.of("payload", payload));
        final Dataset copy = parser.deepCopy(data);
        final Dataset nested = copy.get(1, 1);
        assertNotSame(data, copy);
        assertNotSame(payload, copy.get(0, 0));
        assertSame(copy, copy.get(0, 1));
        assertSame(copy, nested.get(0, 1));
        assertSame(copy.get(0, 0), copy.get(1, 0));
        assertSame(copy.get(0, 0), nested.get(0, 0));
        assertSame(copy.get(0, 0), copy.getProperties().get("payload"));
        data.clear();
        payload.add(2);
        assertEquals(List.of(1), nested.get(0, 0));
        assertTrue(nested.isFrozen());
    }

    @Test
    void aShallowCopySharesCellObjectsAndPropertyValuesOnly() {
        final KryoParser parser = parser();
        final List<Integer> cell = new ArrayList<>(List.of(1));
        final Dataset data = Dataset.rows(List.of("v"), new Object[][] { { cell } });
        data.setProperties(Map.of("item", cell));
        final Dataset copy = parser.shallowCopy(data);
        assertSame(cell, copy.get(0, 0));
        assertSame(cell, copy.getProperties().get("item"));
        copy.set(0, 0, 42);
        final Dataset extra = Dataset.rows(List.of("v"), new Object[][] { { 3 } });
        extra.setProperties(Map.of("extra", "new"));
        copy.append(extra);
        assertEquals(List.of(42, 3), copy.getColumn("v"));
        assertEquals(1, data.size());
        assertSame(cell, data.get(0, 0));
        assertEquals(Map.of("item", cell), data.getProperties());
    }
}
