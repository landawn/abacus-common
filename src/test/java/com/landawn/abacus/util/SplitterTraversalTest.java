package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.Splitter.MapSplitter;
import com.landawn.abacus.util.stream.ObjIteratorEx;
import com.landawn.abacus.util.stream.Stream;

@Tag("unit")
class SplitterTraversalTest {

    private static final class Source implements CharSequence {
        final String text;
        Runnable onRead;
        Runnable onSlice;
        int slices;

        Source(final String text) {
            this.text = text;
        }

        @Override
        public int length() {
            return text.length();
        }

        @Override
        public char charAt(final int index) {
            if (onRead != null) {
                final Runnable action = onRead;
                onRead = null;
                action.run();
            }
            return text.charAt(index);
        }

        @Override
        public String subSequence(final int start, final int end) {
            slices++;
            if (onSlice != null) {
                final Runnable action = onSlice;
                onSlice = null;
                action.run();
            }
            return text.substring(start, end);
        }

        @Override
        public String toString() {
            return text;
        }
    }

    @Test
    void sourceCallbacksCannotDuplicateOrDiscardFields() {
        for (final String delimiter : List.of(",", "::", "a".repeat(24) + "b", "\r\n")) {
            for (final Splitter splitter : List.of(Splitter.with(delimiter), Splitter.with(Pattern.compile(delimiter, Pattern.LITERAL)))) {
                final Source source = new Source(String.join(delimiter, "alpha", "beta", "gamma"));
                final var fields = splitter.iterate(source);
                source.onRead = () -> assertThrows(IllegalStateException.class, fields::next);
                source.onSlice = () -> assertThrows(IllegalStateException.class, fields::hasNext);
                assertEquals(List.of("alpha", "beta", "gamma"), fields.toList());
                assertEquals(3, source.slices);
            }
        }
    }

    @Test
    void failedProbeLeavesTheIteratorAvailableForRetry() {
        final Source source = new Source("one,two");
        final var fields = Splitter.with(',').iterate(source);
        source.onRead = fields::hasNext;
        assertThrows(IllegalStateException.class, fields::hasNext);
        assertEquals(List.of("one", "two"), fields.toList());
    }

    @Test
    void aConsumerCanReadMoreFieldsOnceExtractionIsComplete() {
        final var fields = Splitter.with(',').iterate(new Source("a,b,c"));
        final List<String> seen = new ArrayList<>();
        fields.forEachRemaining(token -> {
            seen.add(token);
            if ("a".equals(token)) {
                seen.add(fields.next());
            }
        });
        assertEquals(List.of("a", "b", "c"), seen);
    }

    @Test
    void closingDuringALazyReadDiscardsThePendingResult() {
        for (final boolean pairs : new boolean[] { false, true }) {
            final Source source = new Source("a=1,b=2");
            try (Stream<?> stream = pairs ? MapSplitter.pattern(",", "=").splitToStream(source) : Splitter.pattern(",").splitToStream(source)) {
                final var fields = Stream.iteratorWithoutCloseWarning(stream);
                source.onRead = () -> assertThrows(IllegalStateException.class, fields::next);
                source.onSlice = stream::close;
                assertFalse(fields.hasNext());
                assertThrows(NoSuchElementException.class, fields::next);
                assertEquals(1, source.slices);
            }
        }
    }

    @Test
    void aCloseWhileWaitingForInputCannotPublishAFinalField() throws Exception {
        for (final boolean pairs : new boolean[] { false, true }) {
            final Source source = new Source("a=1,b=2");
            final CountDownLatch reading = new CountDownLatch(1);
            final CountDownLatch resume = new CountDownLatch(1);
            source.onRead = () -> {
                reading.countDown();
                try {
                    assertTrue(resume.await(10, TimeUnit.SECONDS));
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                }
            };

            try (var executor = Executors.newSingleThreadExecutor();
                 Stream<?> stream = pairs ? MapSplitter.pattern(",", "=").splitToStream(source) : Splitter.pattern(",").splitToStream(source)) {
                final var fields = Stream.iteratorWithoutCloseWarning(stream);
                final var probing = executor.submit(fields::hasNext);
                try {
                    assertTrue(reading.await(10, TimeUnit.SECONDS));
                    stream.close();
                } finally {
                    resume.countDown();
                }

                assertFalse(probing.get(10, TimeUnit.SECONDS));
                assertFalse(fields.hasNext());
                assertThrows(NoSuchElementException.class, fields::next);
            }
        }
    }

    @Test
    void closeDropsAPrefetchedFieldOrPair() {
        for (final Stream<?> stream : List.of(Splitter.forLines().splitToStream("a\r\nb"), Splitter.pattern(";").splitToStream("a;b"),
                MapSplitter.with(";", "=").splitToStream("x=y;z=w"))) {
            try (stream) {
                final var fields = Stream.iteratorWithoutCloseWarning(stream);
                assertTrue(fields.hasNext());
                stream.close();
                assertFalse(fields.hasNext());
                assertThrows(NoSuchElementException.class, fields::next);
            }
        }
    }

    @Test
    void validationAppliesToTheLiteralSnapshot() {
        // Model a mutable delimiter emptied between validation and taking its snapshot.
        final CharSequence delimiter = new CharSequence() {
            @Override
            public int length() {
                return 1;
            }

            @Override
            public char charAt(final int index) {
                return ',';
            }

            @Override
            public CharSequence subSequence(final int start, final int end) {
                return ",".substring(start, end);
            }

            @Override
            public String toString() {
                return "";
            }
        };

        assertThrows(IllegalArgumentException.class, () -> Splitter.with(delimiter));
        assertThrows(IllegalArgumentException.class, () -> MapSplitter.with(";", delimiter));
    }

    @Test
    void bothMapPathsUseTheFirstLiteralMatchAndRetainOnlyTheLastValuePerKey() {
        for (final String delimiter : List.of("::", "a".repeat(23) + "b")) {
            final MapSplitter parser = MapSplitter.with(";", delimiter).stripResults();
            final String input = "\tkey " + delimiter + " v" + delimiter + "1 ;" + delimiter + "; key" + delimiter + "2";
            assertEquals(Map.of("key", "2", "", ""), parser.split(input));
            assertEquals(List.of(Map.entry("key", "v" + delimiter + "1"), Map.entry("", ""), Map.entry("key", "2")), parser.splitToStream(input).toList());

            final Map<String, String> target = new LinkedHashMap<>();
            final String malformed = "a" + delimiter + "x;missing;b" + delimiter + "y";
            assertThrows(IllegalArgumentException.class, () -> parser.splitInto(malformed, target));
            assertEquals(Map.of("a", "x"), target);
            try (var stream = parser.splitToStream(malformed)) {
                final var entries = Stream.iteratorWithoutCloseWarning(stream);
                assertEquals(Map.entry("a", "x"), entries.next());
                assertThrows(IllegalArgumentException.class, entries::hasNext);
                assertEquals(Map.entry("b", "y"), entries.next());
                assertFalse(entries.hasNext());
            }
        }
    }

    @Test
    void repeatedZeroWidthMatchesUseIndependentPositionsPerEntry() {
        final var parser = MapSplitter.pattern(";", "(?=\\d)").trimResults();
        final String input = "a 12;b23;c34;45";
        assertEquals(Map.of("a", "12", "b", "23", "c", "34", "", "45"), parser.split(input));
        assertEquals(List.of(Map.entry("a", "12"), Map.entry("b", "23"), Map.entry("c", "34"), Map.entry("", "45")), parser.splitToStream(input).toList());
        assertThrows(IllegalArgumentException.class, () -> parser.split("no digits"));
        assertThrows(IllegalArgumentException.class, () -> parser.omitEmptyStrings(false).split(""));
    }

    @Test
    void countingAPrefetchedTokenConsumesExactlyTheRemainingFields() {
        for (final String input : List.of("", "a", "a,b,c", "  , ,a, b,\t,c , ", ",")) {
            for (final Splitter splitter : List.of(Splitter.with(','), Splitter.with(',').stripResults().omitEmptyStrings().limit(2),
                    Splitter.pattern("(?=,)|(?<=,)").omitEmptyStrings(), Splitter.pattern("\\b"))) {
                final var expected = splitter.split(input);
                try (var stream = splitter.splitToStream(input)) {
                    final var it = (ObjIteratorEx<?>) Stream.iteratorWithoutCloseWarning(stream);
                    assertEquals(!expected.isEmpty(), it.hasNext());
                    assertEquals(expected.size(), it.count());
                    assertEquals(0, it.count());
                    assertFalse(it.hasNext());
                }
                assertEquals(expected.size(), splitter.splitToStream(input).count());
                assertEquals(Math.max(0, expected.size() - 1), splitter.splitToStream(input).skip(1).count());
            }
        }
    }

    @Test
    void conversionAndCountingObserveCustomSourcesOnlyOnce() {
        final Source source = new Source("10,20,30");
        final Splitter splitter = Splitter.with(',');
        assertArrayEquals(new int[] { 10, 20, 30 }, splitter.splitToArray(source, int[].class));
        assertEquals(3, source.slices);
        assertEquals(3, splitter.splitToStream(source).count());
        assertEquals(6, source.slices);
    }

    @Test
    void typedArraySizingFollowsTheFieldLimitAndWhitespacePolicy() {
        final String input = " \t, 3,4,,6,  ";
        for (final Splitter splitter : List.of(Splitter.with(','), Splitter.pattern("[,]"))) {
            splitter.stripResults().omitEmptyStrings();
            assertArrayEquals(new int[] { 3, 4, 6 }, splitter.splitToArray(input, int[].class));
            assertArrayEquals(new Integer[] { 3, 4, 6 }, splitter.splitToArray(input, Integer[].class));
            assertArrayEquals(new String[] { "3", "4,,6," }, splitter.limit(2).splitToArray(input, String[].class));
            assertThrows(NumberFormatException.class, () -> splitter.splitToArray(input, int[].class));
        }
    }
}
