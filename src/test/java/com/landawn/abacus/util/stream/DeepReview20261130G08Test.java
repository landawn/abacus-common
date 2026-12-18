package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collector;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.u.Optional;

/**
 * Tests for the deep review 2026-11-30 of {@code Collectors} (group G08: base lines 4538-9074: the max/maxBy,
 * minAll/maxAll, minMax, summing/averaging/summarizing, reducing, commonPrefix/commonSuffix and groupingBy families).
 *
 * <p>The review of this range changed Javadoc only; the tests pin the contracts that the Javadoc now states, and the
 * combiner of every collector of the range (a parallel stream depends on it).
 */
public class DeepReview20261130G08Test extends TestBase {

    // ---------------------------------------------------------------------------------------------------------
    // helpers
    // ---------------------------------------------------------------------------------------------------------

    /** A collector whose supplier, accumulator or combiner is {@code null}. */
    private static final class BrokenCollector implements Collector<Integer, List<Integer>, List<Integer>> {
        private final int nullComponent;

        BrokenCollector(final int nullComponent) {
            this.nullComponent = nullComponent;
        }

        @Override
        public Supplier<List<Integer>> supplier() {
            return nullComponent == 0 ? null : ArrayList::new;
        }

        @Override
        public BiConsumer<List<Integer>, Integer> accumulator() {
            return nullComponent == 1 ? null : List::add;
        }

        @Override
        public BinaryOperator<List<Integer>> combiner() {
            return nullComponent == 2 ? null : (a, b) -> {
                a.addAll(b);
                return a;
            };
        }

        @Override
        public Function<List<Integer>, List<Integer>> finisher() {
            return Function.identity();
        }

        @Override
        public Set<Characteristics> characteristics() {
            return EnumSet.of(Characteristics.IDENTITY_FINISH);
        }
    }

    /**
     * Collects {@code list} with one accumulation container per segment (the segments end at {@code cuts}) and combines
     * the containers from left to right, as an ordered parallel reduction does.
     */
    @SuppressWarnings({ "unchecked", "rawtypes" })
    private static <T> Object collectInSegments(final Collector<T, ?, ?> collector, final List<T> list, final int... cuts) {
        final Collector<T, Object, Object> c = (Collector) collector;
        Object result = null;
        int from = 0;

        for (int i = 0; i <= cuts.length; i++) {
            final int to = i == cuts.length ? list.size() : cuts[i];
            final Object container = c.supplier().get();

            for (int j = from; j < to; j++) {
                c.accumulator().accept(container, list.get(j));
            }

            result = i == 0 ? container : c.combiner().apply(result, container);
            from = to;
        }

        return c.characteristics().contains(Collector.Characteristics.IDENTITY_FINISH) ? result : c.finisher().apply(result);
    }

    private static <T> String outcome(final Supplier<Collector<T, ?, ?>> collector, final List<T> list, final int... cuts) {
        try {
            return String.valueOf(collectInSegments(collector.get(), list, cuts));
        } catch (final RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    /** Every split of {@code list} into one, two or three segments gives the result of the unsplit collection. */
    private static <T> void assertCombinerConsistent(final String name, final Supplier<Collector<T, ?, ?>> collector, final List<T> list) {
        final String expected = outcome(collector, list);
        final int n = list.size();

        for (int i = 0; i <= n; i++) {
            assertEquals(expected, outcome(collector, list, i), name + " " + list + " cut at " + i);

            for (int j = i; j <= n; j++) {
                assertEquals(expected, outcome(collector, list, i, j), name + " " + list + " cuts at " + i + ", " + j);
            }
        }
    }

    private static Integer addNullable(final Integer a, final Integer b) {
        if (a == null) {
            return b;
        }

        return b == null ? a : Integer.valueOf(a + b);
    }

    private static Integer mod3(final Integer i) {
        return i == null ? null : Integer.valueOf(i % 3);
    }

    private static int intOf(final Integer i) {
        return i == null ? 7 : i;
    }

    // ---------------------------------------------------------------------------------------------------------
    // G08-1: results shown in the Javadoc examples print as documented
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void testJavadocExamples_pairResultsPrintAsDocumented() {
        assertEquals("Optional[(1, 3)]", Stream.of(1, 3, 1, 5, 1).collect(Collectors.minAllWith(Collectors.counting())).toString());
        assertEquals("Optional[(a, a,a)]",
                Stream.of("a", "bb", "a", "ccc").collect(Collectors.minAllWith(Comparator.comparingInt(String::length), Collectors.joining(","))).toString());
        assertEquals("Optional[(5, 15)]", Stream.of(5, 3, 5, 1, 5).collect(Collectors.maxAllWith(Collectors.summingInt(i -> i))).toString());
        assertEquals("Optional[(abc, abc-def)]",
                Stream.of("abc", "xy", "def").collect(Collectors.maxAllWith(Comparator.comparingInt(String::length), Collectors.joining("-"))).toString());
        assertEquals("Optional[(1, 9)]", Stream.of(5, 2, 8, 1, 9).collect(Collectors.minMax()).toString());
        assertEquals("Optional[(a, abcd)]", Stream.of("a", "abc", "ab", "abcd").collect(Collectors.minMax(Comparator.comparing(String::length))).toString());
    }

    @Test
    public void testJavadocExamples_averagesAndStatistics() {
        assertEquals(369.99d, Stream.of(999.99, 29.99, 79.99).collect(Collectors.averagingDouble(d -> d)));
        assertEquals(514.99d, Stream.of(999.99, 29.99).collect(Collectors.averagingDoubleOrEmpty(d -> d)).get());
        assertEquals(85.26666666666667d, Stream.of(85.5, 92.0, 78.3).collect(Collectors.averagingDoubleOrElseThrow(d -> d)));
        assertEquals("175.50", Stream.of("100.50", "250.75", "175.25").map(BigDecimal::new).collect(Collectors.averagingBigDecimal(d -> d)).toString());
        assertEquals("175.625", Stream.of("100.50", "250.75").map(BigDecimal::new).collect(Collectors.averagingBigDecimalOrEmpty(d -> d)).get().toString());
        assertEquals("1500000000000000000",
                Stream.of("1000000000000000000", "2000000000000000000")
                        .map(BigInteger::new)
                        .collect(Collectors.averagingBigIntegerOrEmpty(n -> n))
                        .get()
                        .toString());
        assertEquals("154.1225",
                Stream.of("100.50", "250.75", "175.25", "89.99")
                        .map(BigDecimal::new)
                        .collect(Collectors.summarizingBigDecimal(d -> d))
                        .getAverage()
                        .toString());
        assertEquals(4.611686018427388E18d, Stream.of(Long.MAX_VALUE, 1L).collect(Collectors.averagingLong(l -> l)));
        assertEquals(0.0d, Stream.of(Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE).collect(Collectors.averagingDouble(d -> d)));
    }

    // ---------------------------------------------------------------------------------------------------------
    // G08-2: the delegating minAll/maxAll/minAllWith/maxAllWith/groupingBy overloads reject a downstream collector with a
    // null supplier, accumulator or combiner when the collector is created
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void testDelegatingOverloads_rejectDownstreamWithNullComponent() {
        final Comparator<Integer> cmp = Comparator.naturalOrder();
        final String[] names = { "supplier", "accumulator", "combiner" };

        for (int i = 0; i < 3; i++) {
            final Collector<Integer, ?, List<Integer>> broken = new BrokenCollector(i);
            final List<Supplier<Object>> factories = new ArrayList<>();
            factories.add(() -> Collectors.minAll(broken));
            factories.add(() -> Collectors.minAll(cmp, broken));
            factories.add(() -> Collectors.minAllWith(broken));
            factories.add(() -> Collectors.minAllWith(cmp, broken));
            factories.add(() -> Collectors.minAllWith(cmp, broken, Optional::isPresent));
            factories.add(() -> Collectors.maxAll(broken));
            factories.add(() -> Collectors.maxAll(cmp, broken));
            factories.add(() -> Collectors.maxAllWith(broken));
            factories.add(() -> Collectors.maxAllWith(cmp, broken));
            factories.add(() -> Collectors.maxAllWith(cmp, broken, Optional::isPresent));
            factories.add(() -> Collectors.groupingBy(DeepReview20261130G08Test::mod3, broken));
            factories.add(() -> Collectors.groupingBy(DeepReview20261130G08Test::mod3, broken, TreeMap::new));
            factories.add(() -> Collectors.groupingByConcurrent(DeepReview20261130G08Test::mod3, broken));

            for (int j = 0; j < factories.size(); j++) {
                final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, factories.get(j)::get, "factory " + j + ", null " + names[i]);
                assertTrue(e.getMessage().contains(names[i]), e.getMessage());
            }
        }
    }

    @Test
    public void testDelegatingOverloads_rejectNullDownstream() {
        final Comparator<Integer> cmp = Comparator.naturalOrder();
        final Collector<Integer, ?, List<Integer>> none = null;

        assertThrows(IllegalArgumentException.class, () -> Collectors.minAll(none));
        assertThrows(IllegalArgumentException.class, () -> Collectors.minAll(cmp, none));
        assertThrows(IllegalArgumentException.class, () -> Collectors.minAllWith(none));
        assertThrows(IllegalArgumentException.class, () -> Collectors.minAllWith(cmp, none));
        assertThrows(IllegalArgumentException.class, () -> Collectors.maxAll(none));
        assertThrows(IllegalArgumentException.class, () -> Collectors.maxAllWith(none));
        assertThrows(IllegalArgumentException.class, () -> Collectors.maxAllWith(cmp, none));
        assertThrows(IllegalArgumentException.class, () -> Collectors.groupingBy(DeepReview20261130G08Test::mod3, none));
        assertThrows(IllegalArgumentException.class, () -> Collectors.groupingByConcurrent(DeepReview20261130G08Test::mod3, none));
    }

    // ---------------------------------------------------------------------------------------------------------
    // G08-3: null ordering of the natural-order minAllWith/maxAllWith
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void testMinAllWithMaxAllWith_naturalOrder_nullOrdering() {
        // null is last for the minimum and first for the maximum: it is selected only when every element is null
        assertEquals(Pair.of(1, Arrays.asList(1, 1)), Stream.of(3, null, 1, null, 1).collect(Collectors.minAllWith(Collectors.toList())).get());
        assertEquals(Pair.of(3, Arrays.asList(3, 3)), Stream.of(3, null, 1, null, 3).collect(Collectors.maxAllWith(Collectors.toList())).get());

        final Pair<Integer, List<Integer>> allNullMin = Stream.of((Integer) null, null)
                .collect(Collectors.<Integer, List<Integer>> minAllWith(Collectors.toList()))
                .get();
        assertNull(allNullMin.left());
        assertEquals(Arrays.asList(null, null), allNullMin.right());

        final Pair<Integer, Long> allNullMax = Stream.of((Integer) null, null, null)
                .collect(Collectors.<Integer, Long> maxAllWith(Collectors.counting()))
                .get();
        assertNull(allNullMax.left());
        assertEquals(3L, allNullMax.right());

        assertFalse(Stream.<Integer> empty().collect(Collectors.minAllWith(Collectors.toList())).isPresent());
        assertFalse(Stream.<Integer> empty().collect(Collectors.maxAllWith(Collectors.toList())).isPresent());

        assertEquals(Arrays.asList(1, 1), Stream.of(3, null, 1, null, 1).collect(Collectors.minAll()));
        assertEquals(Arrays.asList(3, 3), Stream.of(3, null, 1, null, 3).collect(Collectors.maxAll()));
        assertEquals(Arrays.asList(null, null), Stream.of((Integer) null, null).collect(Collectors.minAll()));
    }

    // ---------------------------------------------------------------------------------------------------------
    // G08-4: minMaxBy(keyMapper, finisher) / minMax(comparator, finisher): a null finisher result
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void testMinMaxBy_nullFinisherResult_throwsNullPointerException() {
        assertThrows(NullPointerException.class, () -> Stream.of(1, 2, 3).collect(Collectors.minMaxBy(DeepReview20261130G08Test::mod3, (min, max) -> null)));
        assertThrows(NullPointerException.class, () -> Stream.of(1, 2, 3).collect(Collectors.minMax(Comparator.<Integer> naturalOrder(), (min, max) -> null)));

        // the finisher is not called for an empty stream
        assertFalse(Stream.<Integer> empty().collect(Collectors.minMaxBy(DeepReview20261130G08Test::mod3, (min, max) -> {
            throw new AssertionError("finisher called");
        })).isPresent());

        assertEquals("3:5", Stream.of(4, 3, 5, 1).collect(Collectors.minMaxBy(DeepReview20261130G08Test::mod3, (min, max) -> min + ":" + max)).get());
    }

    @Test
    public void testMinMaxBy_selectsTheElementsOfMinByAndMaxBy() {
        final Random rnd = new Random(20261130);

        for (int iter = 0; iter < 500; iter++) {
            final List<Integer> list = new ArrayList<>();

            for (int i = 0, n = rnd.nextInt(7); i < n; i++) {
                // multiples of 5 get a null key
                list.add(rnd.nextInt(12));
            }

            final Function<Integer, Integer> keyMapper = i -> i % 5 == 0 ? null : Integer.valueOf(i % 4);
            final Optional<Pair<Integer, Integer>> minMax = Stream.of(list).collect(Collectors.minMaxBy(keyMapper));
            final Optional<Integer> min = Stream.of(list).collect(Collectors.minBy(keyMapper));
            final Optional<Integer> max = Stream.of(list).collect(Collectors.maxBy(keyMapper));

            assertEquals(min.isPresent(), minMax.isPresent(), list.toString());

            if (min.isPresent()) {
                assertEquals(Pair.of(min.get(), max.get()), minMax.get(), list.toString());
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // G08-5: minMaxOrElseGet returns a copy of the supplied pair, and null for a null pair
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void testMinMaxOrElseGet_emptyStream_returnsCopyOfSuppliedPair() {
        final Pair<Integer, Integer> fallback = Pair.of(0, 100);

        final Pair<Integer, Integer> natural = Stream.<Integer> empty().collect(Collectors.minMaxOrElseGet(() -> fallback));
        assertEquals(fallback, natural);
        assertNotSame(fallback, natural);

        final Pair<Integer, Integer> compared = Stream.<Integer> empty()
                .collect(Collectors.minMaxOrElseGet(Comparator.<Integer> naturalOrder(), () -> fallback));
        assertEquals(fallback, compared);
        assertNotSame(fallback, compared);

        assertNull(Stream.<Integer> empty().collect(Collectors.<Integer> minMaxOrElseGet(() -> null)));
        assertNull(Stream.<Integer> empty().collect(Collectors.minMaxOrElseGet(Comparator.<Integer> naturalOrder(), () -> null)));

        // the supplier is not used when there are elements
        assertEquals(Pair.of(1, 9), Stream.of(5, 2, 8, 1, 9).collect(Collectors.minMaxOrElseGet(() -> {
            throw new AssertionError("supplier called");
        })));
        assertEquals(Pair.of(null, null), Stream.of((Integer) null).collect(Collectors.<Integer> minMaxOrElseGet(() -> fallback)));
    }

    // ---------------------------------------------------------------------------------------------------------
    // G08-6: maxOrElseThrow / maxByOrElseThrow with an exception supplier
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void testMaxOrElseThrow_exceptionSupplier() {
        final Comparator<Integer> cmp = Comparator.naturalOrder();

        assertEquals(8, Stream.of(5, 3, 8, 2).collect(Collectors.maxOrElseThrow(cmp, IllegalStateException::new)));
        assertEquals(5, Stream.of(4, 5, 2).collect(Collectors.maxByOrElseThrow(DeepReview20261130G08Test::mod3, IllegalStateException::new)));

        assertThrows(IllegalStateException.class, () -> Stream.<Integer> empty().collect(Collectors.maxOrElseThrow(cmp, IllegalStateException::new)));
        assertThrows(IllegalStateException.class,
                () -> Stream.<Integer> empty().collect(Collectors.maxByOrElseThrow(DeepReview20261130G08Test::mod3, IllegalStateException::new)));
        assertThrows(NoSuchElementException.class, () -> Stream.<Integer> empty().collect(Collectors.maxOrElseThrow()));
        assertThrows(NoSuchElementException.class, () -> Stream.<Integer> empty().collect(Collectors.maxOrElseThrow(cmp)));
        assertThrows(NoSuchElementException.class, () -> Stream.<Integer> empty().collect(Collectors.maxByOrElseThrow(DeepReview20261130G08Test::mod3)));

        // an exception supplier that returns null
        assertThrows(NullPointerException.class, () -> Stream.<Integer> empty().collect(Collectors.maxOrElseThrow(cmp, () -> null)));
        assertThrows(NullPointerException.class,
                () -> Stream.<Integer> empty().collect(Collectors.maxByOrElseThrow(DeepReview20261130G08Test::mod3, () -> null)));
    }

    // ---------------------------------------------------------------------------------------------------------
    // G08-7: commonPrefix / commonSuffix
    // ---------------------------------------------------------------------------------------------------------

    private static String referenceCommonPrefix(final List<CharSequence> list) {
        if (list.isEmpty()) {
            return "";
        }

        for (final CharSequence s : list) {
            if (s == null || s.length() == 0) {
                return "";
            }
        }

        final String first = list.get(0).toString();
        int len = first.length();

        for (final CharSequence s : list) {
            int i = 0;

            while (i < len && i < s.length() && s.charAt(i) == first.charAt(i)) {
                i++;
            }

            len = i;
        }

        for (final CharSequence s : list) {
            if (len > 0 && len < s.length() && Character.isHighSurrogate(s.charAt(len - 1)) && Character.isLowSurrogate(s.charAt(len))) {
                return first.substring(0, len - 1);
            }
        }

        return first.substring(0, len);
    }

    private static String referenceCommonSuffix(final List<CharSequence> list) {
        if (list.isEmpty()) {
            return "";
        }

        for (final CharSequence s : list) {
            if (s == null || s.length() == 0) {
                return "";
            }
        }

        final String first = list.get(0).toString();
        int len = first.length();

        for (final CharSequence s : list) {
            int i = 0;

            while (i < len && i < s.length() && s.charAt(s.length() - 1 - i) == first.charAt(first.length() - 1 - i)) {
                i++;
            }

            len = i;
        }

        for (final CharSequence s : list) {
            final int start = s.length() - len;

            if (len > 0 && start > 0 && Character.isHighSurrogate(s.charAt(start - 1)) && Character.isLowSurrogate(s.charAt(start))) {
                return first.substring(first.length() - len + 1);
            }
        }

        return first.substring(first.length() - len);
    }

    @Test
    public void testCommonPrefixSuffix_surrogatePairs_anyOrderAndAnySplit() {
        final String[] alphabet = { "a", "b", "\uD83D", "\uDE00", "\uDE01" };
        final Random rnd = new Random(8);

        for (int iter = 0; iter < 3000; iter++) {
            final List<CharSequence> list = new ArrayList<>();

            for (int i = 0, n = rnd.nextInt(5); i < n; i++) {
                if (rnd.nextInt(40) == 0) {
                    list.add(null);
                    continue;
                }

                final StringBuilder sb = new StringBuilder();

                for (int j = 0, len = rnd.nextInt(6); j < len; j++) {
                    sb.append(alphabet[rnd.nextInt(rnd.nextInt(3) == 0 ? 5 : 3)]);
                }

                // Strings and StringBuilders (which are not modified afterwards)
                list.add(rnd.nextBoolean() ? sb.toString() : sb);
            }

            final String prefix = referenceCommonPrefix(list);
            final String suffix = referenceCommonSuffix(list);

            assertEquals(prefix, Stream.of(list).collect(Collectors.commonPrefix()));
            assertEquals(suffix, Stream.of(list).collect(Collectors.commonSuffix()));
            assertCombinerConsistent("commonPrefix", Collectors::commonPrefix, list);
            assertCombinerConsistent("commonSuffix", Collectors::commonSuffix, list);

            final List<CharSequence> reversed = new ArrayList<>(list);
            Collections.reverse(reversed);
            assertEquals(prefix, Stream.of(reversed).collect(Collectors.commonPrefix()));
            assertEquals(suffix, Stream.of(reversed).collect(Collectors.commonSuffix()));
        }
    }

    @Test
    public void testCommonPrefixSuffix_doesNotSplitSurrogatePair() {
        final String grin = "😀";
        final String beam = "😁";

        assertEquals("a", Stream.of("a" + grin, "a" + beam).collect(Collectors.commonPrefix()));
        assertEquals("a", Stream.of("a\uD83D", "a" + grin).collect(Collectors.commonPrefix()));
        // an unpaired high surrogate is an ordinary char
        assertEquals("a\uD83D", Stream.of("a\uD83Dy", "a\uD83Dz").collect(Collectors.commonPrefix()));
        assertEquals("a", Stream.of("a\uD83Dy", "a\uD83Dz", "a" + grin).collect(Collectors.commonPrefix()));
        assertEquals("a" + grin, Stream.of("a" + grin + "x", "a" + grin + "y").collect(Collectors.commonPrefix()));

        assertEquals("a", Stream.of(grin + "a", "x\uDE00a").collect(Collectors.commonSuffix()));
        assertEquals("a", Stream.of("\uDE00a", grin + "a").collect(Collectors.commonSuffix()));
        assertEquals("\uDE00a", Stream.of("y\uDE00a", "z\uDE00a").collect(Collectors.commonSuffix()));
        assertEquals(grin + "a", Stream.of("x" + grin + "a", "y" + grin + "a").collect(Collectors.commonSuffix()));

        assertEquals("", Stream.<String> empty().collect(Collectors.commonPrefix()));
        assertEquals("", Stream.of("abc", null, "abd").collect(Collectors.commonPrefix()));
        assertEquals("", Stream.of("abc", "", "abd").collect(Collectors.commonSuffix()));
        assertEquals("abc", Stream.of(new StringBuilder("abc")).collect(Collectors.commonPrefix()));
    }

    // ---------------------------------------------------------------------------------------------------------
    // G08-8: size-limited minAll/maxAll keep the first atMostSize extreme elements
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void testMinAllMaxAll_atMostSize_keepsFirstInEncounterOrder() {
        final Comparator<String> byLength = Comparator.comparingInt(String::length);

        assertEquals(Arrays.asList("bb", "cc"), Stream.of("a", "bb", "cc", "d", "ee", "ff").collect(Collectors.maxAll(byLength, 2)));
        assertEquals(Arrays.asList("a", "d"), Stream.of("a", "bb", "cc", "d", "ee", "g").collect(Collectors.minAll(byLength, 2)));
        assertEquals(Arrays.asList("bb", "cc", "ee", "ff"), Stream.of("a", "bb", "cc", "d", "ee", "ff").collect(Collectors.maxAll(byLength, 10)));
        assertEquals(Collections.emptyList(), Stream.of("a", "bb", "cc").collect(Collectors.maxAll(byLength, 0)));
        assertEquals(Collections.emptyList(), Stream.of("a", "bb", "cc").collect(Collectors.minAll(byLength, 0)));
        assertEquals(Collections.emptyList(), Stream.<String> empty().collect(Collectors.maxAll(byLength, 3)));

        // a long run of ties, then a new maximum: the list restarts
        final List<String> many = new ArrayList<>(Collections.nCopies(40, "xx"));
        many.add("yyy");
        many.add("xx");
        many.add("zzz");
        assertEquals(Arrays.asList("yyy", "zzz"), Stream.of(many).collect(Collectors.maxAll(byLength)));
        assertEquals(Arrays.asList("yyy"), Stream.of(many).collect(Collectors.maxAll(byLength, 1)));

        assertThrows(IllegalArgumentException.class, () -> Collectors.maxAll(byLength, -1));
        assertThrows(IllegalArgumentException.class, () -> Collectors.minAll(byLength, -1));
        assertThrows(IllegalArgumentException.class, () -> Collectors.maxAll((Comparator<String>) null, 1));
        assertThrows(IllegalArgumentException.class, () -> Collectors.minAll((Comparator<String>) null, 1));

        final List<String> list = Arrays.asList("a", "bb", "cc", "d", "ee", "ff", "g");
        assertCombinerConsistent("maxAll(byLength, 3)", () -> Collectors.maxAll(byLength, 3), list);
        assertCombinerConsistent("minAll(byLength, 2)", () -> Collectors.minAll(byLength, 2), list);
    }

    // ---------------------------------------------------------------------------------------------------------
    // G08-9: groupingBy with a map factory
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void testGroupingBy_mapFactoryReturnsNull_throwsNullPointerException() {
        final Function<Integer, Integer> keyMapper = DeepReview20261130G08Test::mod3;

        // also for an empty stream: the factory is called when the collection starts
        for (final List<Integer> source : Arrays.asList(Arrays.asList(1, 2, 3), Collections.<Integer> emptyList())) {
            NullPointerException e = assertThrows(NullPointerException.class,
                    () -> Stream.of(source).collect(Collectors.groupingBy(keyMapper, () -> (Map<Integer, List<Integer>>) null)));
            assertEquals("mapFactory returned null", e.getMessage());

            e = assertThrows(NullPointerException.class,
                    () -> Stream.of(source).collect(Collectors.groupingBy(keyMapper, Collectors.counting(), () -> (Map<Integer, Long>) null)));
            assertEquals("mapFactory returned null", e.getMessage());

            e = assertThrows(NullPointerException.class,
                    () -> Stream.of(source).collect(Collectors.groupingByConcurrent(keyMapper, () -> (ConcurrentMap<Integer, List<Integer>>) null)));
            assertEquals("mapFactory returned null", e.getMessage());
        }

        assertThrows(IllegalArgumentException.class, () -> Collectors.groupingBy(keyMapper, (Supplier<Map<Integer, List<Integer>>>) null));
        assertThrows(IllegalArgumentException.class, () -> Collectors.groupingByConcurrent(keyMapper, (Supplier<ConcurrentMap<Integer, List<Integer>>>) null));
    }

    @Test
    public void testGroupingBy_nullKey_throwsNullPointerException() {
        final String message = "element cannot be mapped to a null key";

        assertEquals(message,
                assertThrows(NullPointerException.class, () -> Stream.of(1, null, 3).collect(Collectors.groupingBy(DeepReview20261130G08Test::mod3)))
                        .getMessage());
        assertEquals(message, assertThrows(NullPointerException.class,
                () -> Stream.of(1, null, 3).collect(Collectors.groupingBy(DeepReview20261130G08Test::mod3, TreeMap::new))).getMessage());
        assertEquals(message, assertThrows(NullPointerException.class,
                () -> Stream.of(1, null, 3).collect(Collectors.groupingBy(DeepReview20261130G08Test::mod3, Collectors.counting()))).getMessage());
        assertEquals(message,
                assertThrows(NullPointerException.class, () -> Stream.of(1, null, 3).collect(Collectors.groupingByConcurrent(DeepReview20261130G08Test::mod3)))
                        .getMessage());
        assertEquals(message,
                assertThrows(NullPointerException.class,
                        () -> Stream.of(1, null, 3).collect(Collectors.groupingByConcurrent(DeepReview20261130G08Test::mod3, ConcurrentHashMap::new)))
                                .getMessage());
        assertEquals(message,
                assertThrows(NullPointerException.class,
                        () -> Stream.of(1, null, 3).collect(Collectors.groupingByConcurrent(DeepReview20261130G08Test::mod3, Collectors.counting())))
                                .getMessage());
    }

    @Test
    public void testGroupingBy_reusedCollector_nullAndNonNullDownstreamContainers() {
        // one collector instance, collected twice: a downstream whose containers are null keeps one group per key
        final int[] supplierCalls = { 0 };
        final Collector<Integer, Object, String> stateless = Collector.of(() -> {
            supplierCalls[0]++;
            return null;
        }, (a, t) -> {
        }, (a, b) -> null, a -> "x");
        final Collector<Integer, ?, Map<Integer, String>> grouping = Collectors.groupingBy(i -> i % 3, stateless);
        final Map<Integer, String> expected = new LinkedHashMap<>();
        expected.put(0, "x");
        expected.put(1, "x");
        expected.put(2, "x");

        assertEquals(expected, Stream.range(0, 30).collect(grouping));
        assertEquals(expected, Stream.range(0, 30).collect(grouping));
        assertEquals(expected, collectInSegments(grouping, Stream.range(0, 30).toList(), 0, 7));
        // 3 calls in the first run; afterwards the supplier is called once per distinct key and container
        assertTrue(supplierCalls[0] >= 9 && supplierCalls[0] <= 3 + 3 + 9, "supplier calls: " + supplierCalls[0]);
    }

    // ---------------------------------------------------------------------------------------------------------
    // G08-10: every combiner of the range agrees with the sequential accumulation
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void testCombiners_agreeWithSequentialAccumulation() {
        final Comparator<Integer> mod = Comparator.comparingInt(i -> i == null ? -1 : i % 3);
        final Map<String, Supplier<Collector<Integer, ?, ?>>> collectors = new LinkedHashMap<>();

        collectors.put("maxOrElseGet", () -> Collectors.maxOrElseGet(() -> -99));
        collectors.put("maxOrElseGet(cmp)", () -> Collectors.maxOrElseGet(mod, () -> -99));
        collectors.put("maxOrElseThrow", () -> Collectors.maxOrElseThrow());
        collectors.put("maxOrElseThrow(cmp)", () -> Collectors.maxOrElseThrow(mod));
        collectors.put("maxBy", () -> Collectors.maxBy(DeepReview20261130G08Test::mod3));
        collectors.put("maxByOrElseGet", () -> Collectors.maxByOrElseGet(DeepReview20261130G08Test::mod3, () -> -99));
        collectors.put("maxByOrElseThrow", () -> Collectors.maxByOrElseThrow(DeepReview20261130G08Test::mod3));
        collectors.put("minAll", () -> Collectors.minAll());
        collectors.put("maxAll", () -> Collectors.maxAll());
        collectors.put("minAll(cmp)", () -> Collectors.minAll(mod));
        collectors.put("maxAll(cmp)", () -> Collectors.maxAll(mod));
        collectors.put("minAll(cmp, 2)", () -> Collectors.minAll(mod, 2));
        collectors.put("maxAll(cmp, 2)", () -> Collectors.maxAll(mod, 2));
        collectors.put("minAll(toList)", () -> Collectors.<Integer, List<Integer>> minAll(Collectors.toList()));
        collectors.put("maxAll(toList)", () -> Collectors.<Integer, List<Integer>> maxAll(Collectors.toList()));
        collectors.put("minAll(cmp, toList)", () -> Collectors.minAll(mod, Collectors.toList()));
        collectors.put("maxAll(cmp, counting)", () -> Collectors.maxAll(mod, Collectors.counting()));
        collectors.put("minAllWith", () -> Collectors.<Integer, List<Integer>> minAllWith(Collectors.toList()));
        collectors.put("minAllWith(cmp)", () -> Collectors.minAllWith(mod, Collectors.toList()));
        collectors.put("maxAllWith", () -> Collectors.<Integer, List<Integer>> maxAllWith(Collectors.toList()));
        collectors.put("maxAllWith(cmp)", () -> Collectors.maxAllWith(mod, Collectors.toList()));
        collectors.put("maxAllWith(cmp, finisher)", () -> Collectors.maxAllWith(mod, Collectors.toList(), o -> o.isPresent() ? o.get().toString() : "none"));
        collectors.put("minMax", () -> Collectors.minMax());
        collectors.put("minMax(cmp)", () -> Collectors.minMax(mod));
        collectors.put("minMax(cmp, finisher)", () -> Collectors.minMax(mod, (a, b) -> a + ":" + b));
        collectors.put("minMaxBy", () -> Collectors.minMaxBy(DeepReview20261130G08Test::mod3));
        collectors.put("minMaxBy(finisher)", () -> Collectors.minMaxBy(DeepReview20261130G08Test::mod3, (a, b) -> a + ":" + b));
        collectors.put("minMaxOrElseGet", () -> Collectors.minMaxOrElseGet(() -> Pair.of(-1, -2)));
        collectors.put("minMaxOrElseGet(cmp)", () -> Collectors.minMaxOrElseGet(mod, () -> Pair.of(-1, -2)));
        collectors.put("minMaxOrElseThrow", () -> Collectors.minMaxOrElseThrow());
        collectors.put("minMaxOrElseThrow(cmp)", () -> Collectors.minMaxOrElseThrow(mod));
        collectors.put("summingInt", () -> Collectors.summingInt(DeepReview20261130G08Test::intOf));
        collectors.put("summingIntToLong", () -> Collectors.summingIntToLong(DeepReview20261130G08Test::intOf));
        collectors.put("summingLong", () -> Collectors.summingLong(DeepReview20261130G08Test::intOf));
        collectors.put("summingDouble", () -> Collectors.summingDouble(DeepReview20261130G08Test::intOf));
        collectors.put("summingBigInteger", () -> Collectors.summingBigInteger(i -> BigInteger.valueOf(intOf(i))));
        collectors.put("summingBigDecimal", () -> Collectors.summingBigDecimal(i -> BigDecimal.valueOf(intOf(i), i == null ? 0 : i % 3)));
        collectors.put("averagingInt", () -> Collectors.averagingInt(DeepReview20261130G08Test::intOf));
        collectors.put("averagingIntOrEmpty", () -> Collectors.averagingIntOrEmpty(DeepReview20261130G08Test::intOf));
        collectors.put("averagingIntOrElseThrow", () -> Collectors.averagingIntOrElseThrow(DeepReview20261130G08Test::intOf));
        collectors.put("averagingLong", () -> Collectors.averagingLong(DeepReview20261130G08Test::intOf));
        collectors.put("averagingLongOrEmpty", () -> Collectors.averagingLongOrEmpty(DeepReview20261130G08Test::intOf));
        collectors.put("averagingLongOrElseThrow", () -> Collectors.averagingLongOrElseThrow(DeepReview20261130G08Test::intOf));
        collectors.put("averagingDouble", () -> Collectors.averagingDouble(DeepReview20261130G08Test::intOf));
        collectors.put("averagingDoubleOrEmpty", () -> Collectors.averagingDoubleOrEmpty(DeepReview20261130G08Test::intOf));
        collectors.put("averagingDoubleOrElseThrow", () -> Collectors.averagingDoubleOrElseThrow(DeepReview20261130G08Test::intOf));
        collectors.put("averagingBigInteger", () -> Collectors.averagingBigInteger(i -> BigInteger.valueOf(intOf(i))));
        collectors.put("averagingBigIntegerOrEmpty", () -> Collectors.averagingBigIntegerOrEmpty(i -> BigInteger.valueOf(intOf(i))));
        collectors.put("averagingBigIntegerOrElseThrow", () -> Collectors.averagingBigIntegerOrElseThrow(i -> BigInteger.valueOf(intOf(i))));
        collectors.put("averagingBigDecimal", () -> Collectors.averagingBigDecimal(i -> BigDecimal.valueOf(intOf(i))));
        collectors.put("averagingBigDecimalOrEmpty", () -> Collectors.averagingBigDecimalOrEmpty(i -> BigDecimal.valueOf(intOf(i))));
        collectors.put("averagingBigDecimalOrElseThrow", () -> Collectors.averagingBigDecimalOrElseThrow(i -> BigDecimal.valueOf(intOf(i))));
        collectors.put("summarizingChar", () -> Collectors.summarizingChar(i -> (char) ('a' + intOf(i))));
        collectors.put("summarizingByte", () -> Collectors.summarizingByte(i -> (byte) intOf(i)));
        collectors.put("summarizingShort", () -> Collectors.summarizingShort(i -> (short) intOf(i)));
        collectors.put("summarizingInt", () -> Collectors.summarizingInt(DeepReview20261130G08Test::intOf));
        collectors.put("summarizingLong", () -> Collectors.summarizingLong(DeepReview20261130G08Test::intOf));
        collectors.put("summarizingFloat", () -> Collectors.summarizingFloat(DeepReview20261130G08Test::intOf));
        collectors.put("summarizingDouble", () -> Collectors.summarizingDouble(DeepReview20261130G08Test::intOf));
        collectors.put("summarizingBigInteger", () -> Collectors.summarizingBigInteger(i -> BigInteger.valueOf(intOf(i))));
        collectors.put("summarizingBigDecimal", () -> Collectors.summarizingBigDecimal(i -> BigDecimal.valueOf(intOf(i))));
        collectors.put("reducing(identity)", () -> Collectors.<Integer> reducing(null, DeepReview20261130G08Test::addNullable));
        collectors.put("reducing", () -> Collectors.<Integer> reducing(DeepReview20261130G08Test::addNullable));
        collectors.put("reducingOrElseGet", () -> Collectors.<Integer> reducingOrElseGet(DeepReview20261130G08Test::addNullable, () -> -5));
        collectors.put("reducingOrElseThrow", () -> Collectors.<Integer> reducingOrElseThrow(DeepReview20261130G08Test::addNullable));
        collectors.put("reducing(identity, mapper)", () -> Collectors.<Integer, String> reducing("", String::valueOf, String::concat));
        collectors.put("reducing(mapper)", () -> Collectors.<Integer, String> reducing(String::valueOf, String::concat));
        collectors.put("reducingOrElseGet(mapper)", () -> Collectors.<Integer, String> reducingOrElseGet(String::valueOf, String::concat, () -> "E"));
        collectors.put("reducingOrElseThrow(mapper)", () -> Collectors.<Integer, String> reducingOrElseThrow(String::valueOf, String::concat));
        collectors.put("groupingBy", () -> Collectors.groupingBy((Integer i) -> Objects.hashCode(i) % 3));
        collectors.put("groupingBy(TreeMap)", () -> Collectors.groupingBy((Integer i) -> Objects.hashCode(i) % 3, TreeMap::new));
        collectors.put("groupingBy(counting)", () -> Collectors.groupingBy((Integer i) -> Objects.hashCode(i) % 3, Collectors.counting()));
        collectors.put("groupingBy(joining, TreeMap)", () -> Collectors.groupingBy((Integer i) -> Objects.hashCode(i) % 3,
                Collectors.mapping(String::valueOf, Collectors.joining(",")), TreeMap::new));
        collectors.put("groupingByConcurrent", () -> Collectors.groupingByConcurrent((Integer i) -> Objects.hashCode(i) % 3));
        collectors.put("groupingByConcurrent(counting)", () -> Collectors.groupingByConcurrent((Integer i) -> Objects.hashCode(i) % 3, Collectors.counting()));

        final Random rnd = new Random(42);

        for (int iter = 0; iter < 40; iter++) {
            final List<Integer> list = new ArrayList<>();

            for (int i = 0, n = iter < 2 ? iter : rnd.nextInt(7); i < n; i++) {
                list.add(rnd.nextInt(10) == 0 ? null : Integer.valueOf(rnd.nextInt(6)));
            }

            for (final Map.Entry<String, Supplier<Collector<Integer, ?, ?>>> e : collectors.entrySet()) {
                assertCombinerConsistent(e.getKey(), e.getValue(), list);
            }
        }
    }

    @Test
    public void testReducing_parallelArraySplit_combinesInEncounterOrder() {
        // The reducing(..) Javadoc: with SplitStrategy.ARRAY the partial results of an array-backed parallel stream are
        // combined in encounter order, so an associative operator need not be commutative.
        final String[] a = new String[120];

        for (int i = 0; i < a.length; i++) {
            a[i] = "<" + i + ">";
        }

        final String expected = String.join("", a);

        for (int round = 0; round < 20; round++) {
            assertEquals(expected,
                    Stream.of(a)
                            .parallel(new BaseStream.ParallelSettings(4, BaseStream.SplitStrategy.ARRAY, null))
                            .collect(Collectors.reducing("", String::concat)));
            assertEquals(expected,
                    Stream.of(a)
                            .parallel(new BaseStream.ParallelSettings(4, BaseStream.SplitStrategy.ARRAY, null))
                            .collect(Collectors.reducing(String::concat))
                            .get());
            assertEquals(expected,
                    Stream.of(a)
                            .parallel(new BaseStream.ParallelSettings(4, BaseStream.SplitStrategy.ARRAY, null))
                            .collect(Collectors.<String, String> reducingOrElseThrow(s -> s, String::concat)));
        }
    }
}
