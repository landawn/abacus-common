package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.ConcurrentModificationException;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("unit")
class RowDatasetKeyOrderTest {
    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void integerSortIsStableAcrossNullsAndBothSignedLimits(final boolean parallel) {
        final List<Integer> pattern = Arrays.asList(Integer.MAX_VALUE, -1, null, 0, Integer.MIN_VALUE, 1, null);
        final List<Integer> ids = IntStream.range(0, 32 * 1024).boxed().toList();
        final List<Integer> keys = ids.stream().map(i -> pattern.get(i % pattern.size())).toList();
        final List<Integer> expected = new ArrayList<>(ids);
        expected.sort(Comparator.comparing(keys::get, Comparator.nullsFirst(Integer::compareTo)));
        final Dataset rows = Dataset.columns(List.of("key", "id"), List.of(keys, ids));
        final Dataset before = rows.slice(0, 2);

        if (parallel) {
            rows.parallelSortBy(List.of("key"));
        } else {
            rows.sortBy("key");
        }

        assertThrows(ConcurrentModificationException.class, before::size);
        assertEquals(expected, rows.getColumn("id"));
        assertEquals(expected.stream().map(keys::get).toList(), rows.getColumn("key"));

        final Dataset sorted = rows.slice(0, 2);
        rows.sortBy(List.of("key", "id"));
        assertEquals(expected.subList(0, 2), sorted.getColumn("id"));
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void descendingGroupsIncludeEqualKeysAtBothEndsAndNulls(final boolean parallel) {
        final List<String> group = Arrays.asList("Z", "Z", "Z", "A", "A", "A", null, null, null);
        final List<Integer> rate = Arrays.asList(2, 2, 1, 3, 3, 3, 1, null, null);
        final List<Integer> ids = IntStream.range(0, group.size()).boxed().toList();
        final Dataset rows = Dataset.columns(List.of("group", "rate", "id"), List.of(group, rate, ids));
        final List<String> keys = List.of("group", "rate");
        final Dataset before = rows.slice(0, 1);
        if (parallel) {
            rows.parallelSortBy(keys);
        } else {
            rows.sortBy(keys);
        }

        final List<Integer> expected = List.of(7, 8, 6, 3, 4, 5, 2, 0, 1);
        assertThrows(ConcurrentModificationException.class, before::size);
        assertEquals(expected, rows.getColumn("id"));
        assertEquals(expected.stream().map(group::get).toList(), rows.getColumn("group"));
        assertEquals(expected.stream().map(rate::get).toList(), rows.getColumn("rate"));

        final Dataset after = rows.slice(0, 1);
        rows.sortBy(keys);
        assertEquals(1, after.size());
        assertEquals(expected, rows.getColumn("id"));
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void naturalSortPreservesTiesAcrossOddSizedPartitions(final boolean parallel) {
        final List<Integer> ids = IntStream.range(0, 32 * 1024 + 3).boxed().toList();
        final List<String> groups = Arrays.asList("B", null, "A", "B", "A");
        final List<Double> scores = Arrays.asList(-0.0, null, 0.0, -1.0, Double.NaN, 0.0);
        final List<String> first = ids.stream().map(i -> groups.get((i / 41) % groups.size())).toList();
        final List<Double> second = ids.stream().map(i -> scores.get((i / 17) % scores.size())).toList();
        final List<Integer> expected = new ArrayList<>(ids);
        expected.sort(Comparator.<Integer, String> comparing(first::get, Comparator.nullsFirst(String::compareTo))
                .thenComparing(second::get, Comparator.nullsFirst(Double::compare)));
        final Dataset rows = Dataset.columns(List.of("first", "second", "id"), List.of(first, second, ids));
        final List<String> keys = List.of("first", "second");

        if (parallel) {
            rows.parallelSortBy(keys);
        } else {
            rows.sortBy(keys);
        }

        assertEquals(expected, rows.getColumn("id"));
        assertEquals(expected.stream().map(first::get).toList(), rows.getColumn("first"));
        assertEquals(expected.stream().map(second::get).toList(), rows.getColumn("second"));
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void incompatibleBuiltInKeysLeaveEveryColumnAndViewUntouched(final boolean parallel) {
        final List<Integer> ids = IntStream.range(0, 32 * 1024 + 1).boxed().toList();
        final List<Object> values = new ArrayList<>(ids);
        values.set(values.size() - 1, "incompatible");
        values.set(0, 3);
        final Dataset rows = Dataset.columns(List.of("key", "id"), List.of(values, ids));
        final Dataset view = rows.slice(0, ids.size());

        if (parallel) {
            assertThrows(ClassCastException.class, () -> rows.parallelSortBy("key"));
        } else {
            assertThrows(ClassCastException.class, () -> rows.sortBy("key"));
        }

        assertEquals(ids, rows.getColumn("id"));
        assertEquals(values, rows.getColumn("key"));
        assertEquals(ids.size(), view.size());
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void reversingADecreasingRunMustKeepTiesInInputOrder(final boolean parallel) {
        for (final int last : List.of(0, 1)) {
            final Dataset rows = Dataset.columns(List.of("a", "b", "id"), List.of(List.of(2, 2, 1, 1), List.of(1, 0, 1, last), List.of("A", "B", "C", "D")));
            final Dataset before = rows.slice(0, 1);
            if (parallel) {
                rows.parallelSortBy(List.of("a", "b"));
            } else {
                rows.sortBy(List.of("a", "b"));
            }

            assertThrows(ConcurrentModificationException.class, before::size);
            assertEquals(last == 0 ? List.of("D", "C", "B", "A") : List.of("C", "D", "B", "A"), rows.getColumn("id"));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void naturalSortCapturesAllColumnsBeforeCompareToCanEditACell(final boolean parallel) {
        final Dataset rows = Dataset.columns(List.of("key", "secondary", "id"), List.of(List.of(0, 0, 0), List.of(3, 1, 2), List.of("A", "B", "C")));
        class EditingKey implements Comparable<EditingKey> {
            @Override
            public int compareTo(final EditingKey other) {
                rows.set(0, 1, -1);
                return 0;
            }
        }

        for (int i = 0; i < rows.size(); i++) {
            rows.set(i, 0, new EditingKey());
        }
        if (parallel) {
            rows.parallelSortBy(List.of("key", "secondary"));
        } else {
            rows.sortBy(List.of("key", "secondary"));
        }

        assertEquals(List.of("B", "C", "A"), rows.getColumn("id"));
        assertEquals(List.of(1, 2, -1), rows.getColumn("secondary"));
    }

    // Date accepts a Timestamp with the same millis. Timestamp rejects a plain Date.
    // Use independent labels so assertions cannot accidentally compare these keys in reverse.
    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void aRowThatMatchesTwoCollectorGroupsUsesTheFirstGroup(final boolean composite) {
        final Dataset rows = Dataset.columns(List.of("key", "part", "tag"),
                List.of(List.of(new Date(1), new Timestamp(1), new Date(1)), List.of("p", "p", "p"), List.of("first", "second", "third")));
        final List<String> keys = composite ? List.of("key", "part") : List.of("key");
        final Dataset result = rows.groupBy(keys, "tag", "tags", java.util.stream.Collectors.toList());

        assertEquals(List.of(List.of("first", "third"), List.of("second")), result.getColumn("tags"));
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void joinsKeepTheFirstMatchingKey(final boolean composite) {
        final Dataset one = Dataset.columns(List.of("key", "part"), List.of(List.of(new Date(1)), List.of("p")));
        final Dataset many = Dataset.columns(List.of("key", "part", "tag"),
                List.of(List.of(new Date(1), new Timestamp(1)), List.of("p", "p"), List.of("date", "timestamp")));
        final Map<String, String> on = composite ? Map.of("key", "key", "part", "part") : Map.of("key", "key");

        assertEquals(List.of("date"), one.innerJoin(many, on).getColumn("tag"));
        assertEquals(List.of("date"), one.leftJoin(many, on).getColumn("tag"));
        assertEquals(List.of("date"), many.rightJoin(one, on).getColumn("tag"));
        assertEquals(List.of("date", "timestamp"), one.fullJoin(many, on).getColumn("tag"));

        final Object[] match = one.innerJoin(many, on, "match", Object[].class).get(0, 2);
        assertEquals("date", match[2]);
        final List<Object[]> matches = one.fullJoin(many, on, "matches", Object[].class, ArrayList::new).get(0, 2);
        assertEquals(1, matches.size());
        assertEquals("date", matches.getFirst()[2]);
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void intersectionDeduplicatesLeftKeysIndependentlyOfRightMatches(final boolean composite) {
        final Dataset left = Dataset.columns(List.of("key", "part", "tag"),
                List.of(List.of(new Date(1), new Date(1)), List.of("p", "p"), List.of("first", "second")));
        final Dataset right = Dataset.columns(List.of("key", "part"), List.of(List.of(new Date(1), new Timestamp(1)), List.of("p", "p")));
        final List<String> keys = composite ? List.of("key", "part") : List.of("key");

        assertEquals(List.of("first"), left.intersectBy(right, keys).getColumn("tag"));
        assertEquals(List.of(), left.exceptBy(right, keys).getColumn("tag"));
        assertEquals(List.of("first", "second"), left.semiJoin(right, keys).getColumn("tag"));
        assertEquals(List.of(), left.antiJoin(right, keys).getColumn("tag"));
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void countedFiltersConsumeTheFirstMatchingBucket(final boolean composite) {
        final Dataset left = Dataset.columns(List.of("key", "part", "tag"),
                List.of(List.of(new Date(1), new Date(1)), List.of("p", "p"), List.of("first", "second")));
        final Dataset right = Dataset.columns(List.of("key", "part"),
                List.of(List.of(new Date(1), new Timestamp(1), new Timestamp(1)), List.of("p", "p", "p")));
        final List<String> keys = composite ? List.of("key", "part") : List.of("key");

        assertEquals(List.of("first"), left.intersectAllBy(right, keys).getColumn("tag"));
        assertEquals(List.of("second"), left.exceptAllBy(right, keys).getColumn("tag"));
    }
}
