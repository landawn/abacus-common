package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Queue;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import java.util.stream.Collector;
import java.util.stream.Collector.Characteristics;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ImmutableList;
import com.landawn.abacus.util.ImmutableSet;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.u.Optional;

/**
 * Tests of the deep review 2026-11-30, group G07: Collectors.java, base lines 1-4537 (create, toCollection .. toArray, the
 * primitive list/array collectors, onlyOne/first/last, joining, filtering/mapping/flatMapping, collectingAndThen,
 * collectingOr*, distinctBy*, counting, min/minBy and the first max overloads).
 */
public class DeepReview20261130G07Test extends TestBase {

    private static final Supplier<List<String>> LIST_SUPPLIER = ArrayList::new;
    private static final BiConsumer<List<String>, String> LIST_ACCUMULATOR = List::add;
    private static final BinaryOperator<List<String>> LIST_COMBINER = (a, b) -> {
        a.addAll(b);
        return a;
    };
    private static final Function<List<String>, String> LIST_FINISHER = String::valueOf;

    /** A collector whose components can be null, to check how the composing collectors validate a downstream. */
    private static final class RawCollector<T, A, R> implements Collector<T, A, R> {
        private final Supplier<A> supplier;
        private final BiConsumer<A, T> accumulator;
        private final BinaryOperator<A> combiner;
        private final Function<A, R> finisher;
        private final Set<Characteristics> characteristics;

        RawCollector(final Supplier<A> supplier, final BiConsumer<A, T> accumulator, final BinaryOperator<A> combiner, final Function<A, R> finisher,
                final Set<Characteristics> characteristics) {
            this.supplier = supplier;
            this.accumulator = accumulator;
            this.combiner = combiner;
            this.finisher = finisher;
            this.characteristics = characteristics;
        }

        @Override
        public Supplier<A> supplier() {
            return supplier;
        }

        @Override
        public BiConsumer<A, T> accumulator() {
            return accumulator;
        }

        @Override
        public BinaryOperator<A> combiner() {
            return combiner;
        }

        @Override
        public Function<A, R> finisher() {
            return finisher;
        }

        @Override
        public Set<Characteristics> characteristics() {
            return characteristics;
        }
    }

    private static List<Set<Characteristics>> allCharacteristicSubsets() {
        final Characteristics[] values = Characteristics.values();
        final List<Set<Characteristics>> result = new ArrayList<>();

        for (int mask = 0; mask < (1 << values.length); mask++) {
            final Set<Characteristics> set = EnumSet.noneOf(Characteristics.class);

            for (int i = 0; i < values.length; i++) {
                if ((mask & (1 << i)) != 0) {
                    set.add(values[i]);
                }
            }

            result.add(set);
        }

        return result;
    }

    private static Collector<?, ?, ?> untyped(final Collector<?, ?, ?> collector) {
        return collector;
    }

    private static void assertUnmodifiable(final Set<Characteristics> set) {
        final Set<Characteristics> before = set.isEmpty() ? EnumSet.noneOf(Characteristics.class) : EnumSet.copyOf(set);

        assertThrows(UnsupportedOperationException.class, () -> set.add(Characteristics.CONCURRENT));
        assertThrows(UnsupportedOperationException.class, () -> set.addAll(EnumSet.allOf(Characteristics.class)));

        if (!set.isEmpty()) {
            assertThrows(UnsupportedOperationException.class, set::clear);
            assertThrows(UnsupportedOperationException.class, () -> set.remove(set.iterator().next()));
            assertThrows(UnsupportedOperationException.class, () -> {
                final Iterator<Characteristics> iter = set.iterator();
                iter.next();
                iter.remove();
            });
        }

        assertEquals(before, set);
    }

    // G07-1: toArray(Supplier) / toArray(IntFunction): a supplier that returns null fails with the library's
    // "<callback> returned null" NullPointerException, also for an empty stream, like the other factories of this class.
    @Test
    public void testToArray_nullArrayFromSupplier() {
        final Supplier<String[]> nullSupplier = () -> null;
        final IntFunction<String[]> nullGenerator = n -> null;

        final List<Supplier<Object>> calls = new ArrayList<>();
        calls.add(() -> Stream.of("a", "b").collect(Collectors.toArray(nullSupplier)));
        calls.add(() -> Stream.of("a", "b").collect(Collectors.toArray(nullGenerator)));
        calls.add(() -> Stream.<String> empty().collect(Collectors.toArray(nullSupplier)));
        calls.add(() -> Stream.<String> empty().collect(Collectors.toArray(nullGenerator)));
        calls.add(() -> java.util.stream.Stream.of("a", "b").collect(Collectors.toArray(nullSupplier)));
        calls.add(() -> java.util.stream.Stream.of("a", "b").collect(Collectors.toArray(nullGenerator)));
        calls.add(() -> Stream.of("a", "b", "c").parallel(2).collect(Collectors.toArray(nullSupplier)));
        calls.add(() -> Stream.of("a", "b", "c").parallel(2).collect(Collectors.toArray(nullGenerator)));

        for (int i = 0; i < calls.size(); i++) {
            final Supplier<Object> call = calls.get(i);
            final NullPointerException e = assertThrows(NullPointerException.class, call::get, "call " + i);
            assertEquals("arraySupplier returned null", e.getMessage(), "call " + i);
        }

        // a null supplier itself is still an invalid argument
        assertThrows(IllegalArgumentException.class, () -> Collectors.toArray((Supplier<String[]>) null));
        assertThrows(IllegalArgumentException.class, () -> Collectors.toArray((IntFunction<String[]>) null));
    }

    // G07-1: the non-null paths of toArray are unchanged.
    @Test
    public void testToArray_results() {
        assertArrayEquals(new String[] { "a", "b", "c" }, Stream.of("a", "b", "c").collect(Collectors.toArray(() -> new String[0])));
        assertArrayEquals(new Integer[] { 1, 2, 3 }, Stream.of(1, 2, 3).collect(Collectors.toArray(Integer[]::new)));
        assertArrayEquals(new Object[] { "a", null }, Stream.of("a", null).collect(Collectors.toArray()));
        assertArrayEquals(new String[0], Stream.<String> empty().collect(Collectors.toArray(() -> new String[0])));
        assertArrayEquals(new Integer[0], Stream.<Integer> empty().collect(Collectors.toArray(Integer[]::new)));

        // a supplied array that is long enough is used, with a null after the last element (Collection.toArray(T[]))
        final String[] supplied = { "w", "x", "y", "z" };
        final String[] result = Stream.of("a", "b").collect(Collectors.toArray(() -> supplied));
        assertSame(supplied, result);
        assertArrayEquals(new String[] { "a", "b", null, "z" }, result);

        // the generator sees the element count; an array of another length is replaced / null-terminated the same way
        final int[] seen = { -1 };
        assertArrayEquals(new String[] { "a", "b", "c" }, Stream.of("a", "b", "c").collect(Collectors.toArray(n -> {
            seen[0] = n;
            return new String[1];
        })));
        assertEquals(3, seen[0]);

        assertThrows(ArrayStoreException.class, () -> Stream.of("a", 1).collect(Collectors.toArray(() -> new String[0])));
        assertThrows(ArrayStoreException.class, () -> Stream.of("a", 1).collect(Collectors.toArray(String[]::new)));

        assertArrayEquals(IntStream.range(0, 1000).boxed().toArray(Integer[]::new),
                IntStream.range(0, 1000).boxed().parallel().collect(Collectors.toArray(Integer[]::new)));
    }

    // G07-2: create(..) builds its collectors with one shared immutable characteristics set per subset; the sets are the
    // ones Collector.of builds, for every subset, every overload, arrays and collections.
    @Test
    public void testCreate_characteristicsOfEverySubset() {
        for (final Set<Characteristics> subset : allCharacteristicSubsets()) {
            final Characteristics[] array = subset.toArray(new Characteristics[0]);
            final List<Characteristics> reversedWithDuplicates = new ArrayList<>(subset);
            Collections.reverse(reversedWithDuplicates);
            reversedWithDuplicates.addAll(subset);

            final Set<Characteristics> expectedWithoutFinisher = Collector.of(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER, array).characteristics();
            final Set<Characteristics> expectedWithFinisher = Collector.of(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER, LIST_FINISHER, array)
                    .characteristics();

            final List<Collector<String, List<String>, ?>> withoutFinisher = new ArrayList<>();
            withoutFinisher.add(Collectors.create(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER, array));
            withoutFinisher.add(Collectors.create(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER, subset));
            withoutFinisher.add(Collectors.create(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER, reversedWithDuplicates));
            withoutFinisher.add(Collectors.create(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER, new HashSet<>(subset)));

            final List<Collector<String, List<String>, ?>> withFinisher = new ArrayList<>();
            withFinisher.add(Collectors.create(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER, LIST_FINISHER, array));
            withFinisher.add(Collectors.create(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER, LIST_FINISHER, subset));
            withFinisher.add(Collectors.create(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER, LIST_FINISHER, reversedWithDuplicates));
            withFinisher.add(Collectors.create(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER, LIST_FINISHER, new HashSet<>(subset)));

            for (final Collector<String, List<String>, ?> collector : withoutFinisher) {
                assertEquals(expectedWithoutFinisher, collector.characteristics(), subset.toString());
                assertTrue(collector.characteristics().contains(Characteristics.IDENTITY_FINISH), subset.toString());
                assertEquals(new ArrayList<>(expectedWithoutFinisher), new ArrayList<>(collector.characteristics()), "iteration order " + subset);
                assertUnmodifiable(collector.characteristics());
                assertSame(withoutFinisher.get(0).characteristics(), collector.characteristics(), "one shared set per subset " + subset);
            }

            for (final Collector<String, List<String>, ?> collector : withFinisher) {
                assertEquals(expectedWithFinisher, collector.characteristics(), subset.toString());
                assertEquals(subset, collector.characteristics(), subset.toString());
                assertEquals(new ArrayList<>(expectedWithFinisher), new ArrayList<>(collector.characteristics()), "iteration order " + subset);
                assertUnmodifiable(collector.characteristics());
                assertSame(withFinisher.get(0).characteristics(), collector.characteristics(), "one shared set per subset " + subset);
            }
        }

        // a null or empty collection means "no characteristics"
        assertEquals(EnumSet.of(Characteristics.IDENTITY_FINISH),
                Collectors.create(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER, (Collection<Characteristics>) null).characteristics());
        assertEquals(EnumSet.of(Characteristics.IDENTITY_FINISH),
                Collectors.create(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER, new ArrayList<Characteristics>()).characteristics());
        assertEquals(EnumSet.of(Characteristics.IDENTITY_FINISH), Collectors.create(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER).characteristics());
        assertTrue(Collectors.create(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER, LIST_FINISHER, (Collection<Characteristics>) null)
                .characteristics()
                .isEmpty());
        assertTrue(Collectors.create(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER, LIST_FINISHER).characteristics().isEmpty());
    }

    // G07-2: the collector keeps the components it was given and does not depend on the caller's array / collection.
    @Test
    public void testCreate_componentsAndIndependenceFromArguments() {
        final Characteristics[] array = { Characteristics.UNORDERED };
        final List<Characteristics> list = new ArrayList<>(Arrays.asList(Characteristics.UNORDERED));

        final Collector<String, List<String>, List<String>> identity = Collectors.create(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER, array);
        final Collector<String, List<String>, String> finishing = Collectors.create(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER, LIST_FINISHER, list);

        array[0] = Characteristics.CONCURRENT;
        list.set(0, Characteristics.CONCURRENT);
        list.add(Characteristics.IDENTITY_FINISH);

        assertEquals(EnumSet.of(Characteristics.UNORDERED, Characteristics.IDENTITY_FINISH), identity.characteristics());
        assertEquals(EnumSet.of(Characteristics.UNORDERED), finishing.characteristics());

        assertSame(LIST_SUPPLIER, identity.supplier());
        assertSame(LIST_ACCUMULATOR, identity.accumulator());
        assertSame(LIST_COMBINER, identity.combiner());
        assertSame(LIST_SUPPLIER, finishing.supplier());
        assertSame(LIST_ACCUMULATOR, finishing.accumulator());
        assertSame(LIST_COMBINER, finishing.combiner());
        assertSame(LIST_FINISHER, finishing.finisher());

        // the finisher of a collector created without one returns its argument, as Collector.of's does
        final List<String> container = new ArrayList<>(Arrays.asList("x"));
        assertSame(container, identity.finisher().apply(container));
        assertNull(identity.finisher().apply(null));

        // each call creates a collector of its own; equal components make equal collectors (as with Collector.of)
        final Collector<String, List<String>, List<String>> again = Collectors.create(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER,
                Characteristics.UNORDERED);
        assertNotSame(identity, again);
        assertEquals(identity, again);
        assertEquals(identity.hashCode(), again.hashCode());
        assertFalse(identity.equals(finishing));
        assertNotSame(Collectors.toList(), Collectors.toList());
        assertNotSame(Collectors.toImmutableList(), Collectors.toImmutableList());

        // usable by abacus streams (sequential, parallel) and JDK streams (sequential, parallel)
        final List<String> input = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            input.add("e" + i);
        }

        final Collector<String, List<String>, List<String>> ordered = Collectors.create(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER);
        final Collector<String, List<String>, String> orderedFinishing = Collectors.create(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER, LIST_FINISHER);

        assertEquals(input, Stream.of(input).collect(ordered));
        assertEquals(input, input.stream().collect(ordered));
        assertEquals(input, input.parallelStream().collect(ordered));
        assertEquals(new HashSet<>(input), new HashSet<>(Stream.of(input).parallel(4).collect(ordered)));
        assertEquals(input.toString(), Stream.of(input).collect(orderedFinishing));
        assertEquals(input.toString(), input.parallelStream().collect(orderedFinishing));

        // CONCURRENT + UNORDERED: one shared container
        final Collector<String, Queue<String>, Queue<String>> concurrent = Collectors.create(ConcurrentLinkedQueue::new, Queue::add, (a, b) -> {
            a.addAll(b);
            return a;
        }, Characteristics.CONCURRENT, Characteristics.UNORDERED);

        assertEquals(EnumSet.allOf(Characteristics.class), concurrent.characteristics());
        assertEquals(new HashSet<>(input), new HashSet<>(Stream.of(input).parallel(4).collect(concurrent)));
        assertEquals(input.size(), Stream.of(input).parallel(4).collect(concurrent).size());
        assertEquals(new HashSet<>(input), new HashSet<>(input.parallelStream().collect(concurrent)));
    }

    // G07-2: argument validation of create(..) is unchanged (order of checks, messages, first null index).
    @Test
    public void testCreate_validation() {
        final Characteristics[] twoNulls = { Characteristics.UNORDERED, null, Characteristics.CONCURRENT, null };
        final List<Characteristics> twoNullsList = Arrays.asList(twoNulls);

        assertEquals("'characteristics[1]' cannot be null",
                assertThrows(IllegalArgumentException.class, () -> Collectors.create(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER, twoNulls)).getMessage());
        assertEquals("'characteristics[1]' cannot be null",
                assertThrows(IllegalArgumentException.class, () -> Collectors.create(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER, LIST_FINISHER, twoNulls))
                        .getMessage());
        assertEquals("'characteristics[1]' cannot be null",
                assertThrows(IllegalArgumentException.class, () -> Collectors.create(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER, twoNullsList))
                        .getMessage());
        assertEquals("'characteristics[1]' cannot be null", assertThrows(IllegalArgumentException.class,
                () -> Collectors.create(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER, LIST_FINISHER, twoNullsList)).getMessage());
        assertEquals("'characteristics' cannot be null",
                assertThrows(IllegalArgumentException.class, () -> Collectors.create(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER, (Characteristics[]) null))
                        .getMessage());
        assertEquals("'characteristics' cannot be null", assertThrows(IllegalArgumentException.class,
                () -> Collectors.create(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER, LIST_FINISHER, (Characteristics[]) null)).getMessage());

        assertEquals("'supplier' cannot be null",
                assertThrows(IllegalArgumentException.class, () -> Collectors.create(null, LIST_ACCUMULATOR, LIST_COMBINER, twoNulls)).getMessage());
        assertEquals("'accumulator' cannot be null",
                assertThrows(IllegalArgumentException.class, () -> Collectors.create(LIST_SUPPLIER, null, LIST_COMBINER, twoNullsList)).getMessage());
        assertEquals("'combiner' cannot be null",
                assertThrows(IllegalArgumentException.class, () -> Collectors.create(LIST_SUPPLIER, LIST_ACCUMULATOR, null, LIST_FINISHER, twoNulls))
                        .getMessage());
        assertEquals("'finisher' cannot be null",
                assertThrows(IllegalArgumentException.class,
                        () -> Collectors.create(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER, (Function<List<String>, String>) null, twoNullsList))
                                .getMessage());
    }

    // G07-3: toList() is built directly (no null-checking supplier wrapper); container, order and characteristics unchanged.
    @Test
    public void testToList_builtDirectly() {
        final Collector<Integer, ?, List<Integer>> collector = Collectors.toList();

        assertEquals(EnumSet.of(Characteristics.IDENTITY_FINISH), collector.characteristics());

        @SuppressWarnings("unchecked")
        final Collector<Integer, List<Integer>, List<Integer>> raw = (Collector<Integer, List<Integer>, List<Integer>>) collector;
        final List<Integer> first = raw.supplier().get();
        final List<Integer> second = raw.supplier().get();

        assertTrue(first instanceof ArrayList);
        assertNotSame(first, second);

        raw.accumulator().accept(first, 1);
        raw.accumulator().accept(first, null);
        raw.accumulator().accept(second, 3);

        // left-preserving combiner
        assertSame(first, raw.combiner().apply(first, second));
        assertEquals(Arrays.asList(1, null, 3), first);
        assertSame(first, raw.finisher().apply(first));

        final List<Integer> input = IntStream.range(0, 2000).boxed().collect(java.util.stream.Collectors.toList());

        assertEquals(input, Stream.of(input).collect(Collectors.toList()));
        assertEquals(input, input.stream().collect(Collectors.toList()));
        assertEquals(input, input.parallelStream().collect(Collectors.toList()));
        assertEquals(new HashSet<>(input), new HashSet<>(Stream.of(input).parallel(4).collect(Collectors.toList())));
        assertEquals(input.size(), Stream.of(input).parallel(4).collect(Collectors.toList()).size());
        assertEquals(new ArrayList<>(), Stream.<Integer> empty().collect(Collectors.toList()));

        final Map<Integer, List<Integer>> grouped = Stream.of(input).collect(Collectors.groupingBy(i -> i % 3, Collectors.toList()));
        assertEquals(3, grouped.size());
        assertEquals(Arrays.asList(0, 3, 6), grouped.get(0).subList(0, 3));
        grouped.get(0).add(-1); // still a mutable list
    }

    // G07-4: toImmutableList()/toImmutableSet() are built directly from the toList()/toSet() components.
    @Test
    public void testToImmutableListAndSet_builtDirectly() {
        assertTrue(Collectors.toImmutableList().characteristics().isEmpty());
        assertEquals(EnumSet.of(Characteristics.UNORDERED), Collectors.toImmutableSet().characteristics());

        final List<Integer> input = IntStream.range(0, 2000).boxed().collect(java.util.stream.Collectors.toList());
        final Set<Integer> inputSet = new HashSet<>(input);

        final ImmutableList<Integer> list = Stream.of(input).collect(Collectors.toImmutableList());
        assertEquals(input, list);
        assertThrows(UnsupportedOperationException.class, () -> list.add(1));
        assertEquals(input, input.stream().collect(Collectors.toImmutableList()));
        assertEquals(input, input.parallelStream().collect(Collectors.toImmutableList()));
        assertEquals(inputSet, new HashSet<>(Stream.of(input).parallel(4).collect(Collectors.toImmutableList())));
        assertEquals(input.size(), Stream.of(input).parallel(4).collect(Collectors.toImmutableList()).size());
        assertEquals(Arrays.asList("a", null, "a"), Stream.of("a", null, "a").collect(Collectors.toImmutableList()));

        final ImmutableSet<Integer> set = Stream.of(input).append(input).collect(Collectors.toImmutableSet());
        assertEquals(inputSet, set);
        assertThrows(UnsupportedOperationException.class, () -> set.add(-1));
        assertEquals(inputSet, input.stream().collect(Collectors.toImmutableSet()));
        assertEquals(inputSet, input.parallelStream().collect(Collectors.toImmutableSet()));
        assertEquals(inputSet, Stream.of(input).parallel(4).collect(Collectors.toImmutableSet()));
        assertEquals(new HashSet<>(Arrays.asList("a", null)), Stream.of("a", null, "a").collect(Collectors.toImmutableSet()));

        // the empty results are the shared empty instances (CHANGES 67*)
        assertSame(ImmutableList.empty(), Stream.<Integer> empty().collect(Collectors.toImmutableList()));
        assertSame(ImmutableSet.empty(), Stream.<Integer> empty().collect(Collectors.toImmutableSet()));
        assertSame(ImmutableList.empty(), java.util.stream.Stream.<Integer> empty().parallel().collect(Collectors.toImmutableList()));
        assertSame(ImmutableSet.empty(), java.util.stream.Stream.<Integer> empty().parallel().collect(Collectors.toImmutableSet()));

        // the accumulation containers are those of toList()/toSet(); the combiners keep their direction
        @SuppressWarnings("unchecked")
        final Collector<Integer, List<Integer>, ImmutableList<Integer>> rawList = (Collector<Integer, List<Integer>, ImmutableList<Integer>>) untyped(
                Collectors.<Integer> toImmutableList());
        final List<Integer> left = rawList.supplier().get();
        final List<Integer> right = rawList.supplier().get();
        assertTrue(left instanceof ArrayList);
        assertNotSame(left, right);
        rawList.accumulator().accept(left, 1);
        rawList.accumulator().accept(right, 2);
        rawList.accumulator().accept(right, 3);
        assertSame(left, rawList.combiner().apply(left, right));
        assertEquals(Arrays.asList(1, 2, 3), rawList.finisher().apply(left));

        @SuppressWarnings("unchecked")
        final Collector<Integer, Set<Integer>, ImmutableSet<Integer>> rawSet = (Collector<Integer, Set<Integer>, ImmutableSet<Integer>>) untyped(
                Collectors.<Integer> toImmutableSet());
        final Set<Integer> small = rawSet.supplier().get();
        final Set<Integer> big = rawSet.supplier().get();
        assertTrue(small instanceof HashSet);
        rawSet.accumulator().accept(small, 1);
        rawSet.accumulator().accept(big, 2);
        rawSet.accumulator().accept(big, 3);
        assertSame(big, rawSet.combiner().apply(small, big)); // adds the smaller set to the bigger one, as toSet() does
        assertEquals(new HashSet<>(Arrays.asList(1, 2, 3)), rawSet.finisher().apply(big));

        // as downstream collectors
        final Map<Integer, ImmutableList<Integer>> byMod = Stream.of(input).collect(Collectors.groupingBy(i -> i % 4, Collectors.toImmutableList()));
        assertEquals(4, byMod.size());
        assertEquals(Arrays.asList(1, 5, 9), byMod.get(1).subList(0, 3));
        final Map<Boolean, ImmutableSet<Integer>> byParity = Stream.of(1, 2, 3, 1, 2)
                .collect(Collectors.partitioningBy(i -> i % 2 == 0, Collectors.toImmutableSet()));
        assertEquals(new HashSet<>(Arrays.asList(2)), byParity.get(true));
        assertEquals(new HashSet<>(Arrays.asList(1, 3)), byParity.get(false));
    }

    // G07-5: collectingAndThen / collectingOr* derive the same characteristics as before from every downstream subset and
    // leave the downstream's own set alone.
    @Test
    public void testCollectingAndThenAndCollectingOr_characteristics() {
        for (final Set<Characteristics> subset : allCharacteristicSubsets()) {
            final Set<Characteristics> downstreamSet = subset.isEmpty() ? EnumSet.noneOf(Characteristics.class) : EnumSet.copyOf(subset);
            final Collector<String, List<String>, List<String>> downstream = new RawCollector<>(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER,
                    Function.identity(), downstreamSet);

            final Set<Characteristics> withoutIdentity = EnumSet.noneOf(Characteristics.class);
            withoutIdentity.addAll(subset);
            withoutIdentity.remove(Characteristics.IDENTITY_FINISH);

            final Set<Characteristics> withoutIdentityAndConcurrent = EnumSet.noneOf(Characteristics.class);
            withoutIdentityAndConcurrent.addAll(withoutIdentity);
            withoutIdentityAndConcurrent.remove(Characteristics.CONCURRENT);

            final Collector<String, ?, Integer> then = Collectors.collectingAndThen(downstream, List::size);
            assertEquals(withoutIdentity, then.characteristics(), subset.toString());
            assertUnmodifiable(then.characteristics());

            assertEquals(withoutIdentityAndConcurrent, Collectors.collectingOrEmpty(downstream).characteristics(), subset.toString());
            assertEquals(withoutIdentityAndConcurrent, Collectors.collectingOrDefaultIfEmpty(downstream, null).characteristics(), subset.toString());
            assertEquals(withoutIdentityAndConcurrent, Collectors.collectingOrElseGetIfEmpty(downstream, ArrayList::new).characteristics(), subset.toString());
            assertEquals(withoutIdentityAndConcurrent, Collectors.collectingOrElseThrowIfEmpty(downstream).characteristics(), subset.toString());
            assertUnmodifiable(Collectors.collectingOrEmpty(downstream).characteristics());

            // filtering / mapping inherit the downstream characteristics unchanged
            assertEquals(subset, Collectors.filtering((String s) -> true, downstream).characteristics(), subset.toString());
            assertEquals(subset, Collectors.mapping((Integer i) -> String.valueOf(i), downstream).characteristics(), subset.toString());

            assertEquals(subset, downstreamSet, "the downstream's set is not modified");
        }

        // a downstream that reports null characteristics is treated as having none
        final Collector<String, List<String>, List<String>> nullCharacteristics = new RawCollector<>(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER,
                Function.identity(), null);
        assertTrue(Collectors.collectingAndThen(nullCharacteristics, List::size).characteristics().isEmpty());
        assertTrue(Collectors.collectingOrEmpty(nullCharacteristics).characteristics().isEmpty());
        assertEquals(Integer.valueOf(2), Stream.of("a", "b").collect(Collectors.collectingAndThen(nullCharacteristics, List::size)));
        assertEquals(Optional.of(Arrays.asList("a", "b")), Stream.of("a", "b").collect(Collectors.collectingOrEmpty(nullCharacteristics)));

        // results
        assertEquals(Integer.valueOf(3), Stream.of("a", "b", "c").collect(Collectors.collectingAndThen(Collectors.toList(), List::size)));
        assertEquals(Integer.valueOf(2), Stream.of("a", "b", "a").parallel(2).collect(Collectors.collectingAndThen(Collectors.toSet(), Set::size)));
        assertEquals(Optional.<List<String>> empty(), Stream.<String> empty().collect(Collectors.collectingOrEmpty(Collectors.toList())));
        assertEquals(Arrays.asList("d"), Stream.<String> empty().collect(Collectors.collectingOrDefaultIfEmpty(Collectors.toList(), Arrays.asList("d"))));
        assertEquals(Arrays.asList("a"), Stream.of("a").collect(Collectors.collectingOrElseThrowIfEmpty(Collectors.toList())));
        assertThrows(NoSuchElementException.class, () -> Stream.<String> empty().collect(Collectors.collectingOrElseThrowIfEmpty(Collectors.toList())));
    }

    // G07-6 (Javadoc): every collectingOr* form rejects a downstream with a null supplier, accumulator or combiner when
    // the collector is created.
    @Test
    public void testCollectingOr_brokenDownstreamRejectedAtCreation() {
        final Set<Characteristics> none = Collections.emptySet();
        final List<Collector<String, List<String>, List<String>>> broken = new ArrayList<>();
        broken.add(new RawCollector<>(null, LIST_ACCUMULATOR, LIST_COMBINER, Function.identity(), none));
        broken.add(new RawCollector<>(LIST_SUPPLIER, null, LIST_COMBINER, Function.identity(), none));
        broken.add(new RawCollector<>(LIST_SUPPLIER, LIST_ACCUMULATOR, null, Function.identity(), none));

        for (final Collector<String, List<String>, List<String>> collector : broken) {
            assertThrows(IllegalArgumentException.class, () -> Collectors.collectingOrEmpty(collector));
            assertThrows(IllegalArgumentException.class, () -> Collectors.collectingOrDefaultIfEmpty(collector, null));
            assertThrows(IllegalArgumentException.class, () -> Collectors.collectingOrElseGetIfEmpty(collector, ArrayList::new));
            assertThrows(IllegalArgumentException.class, () -> Collectors.collectingOrElseThrowIfEmpty(collector));
            assertThrows(IllegalArgumentException.class, () -> Collectors.collectingOrElseThrowIfEmpty(collector, IllegalStateException::new));
        }

        assertThrows(IllegalArgumentException.class, () -> Collectors.collectingOrDefaultIfEmpty(null, "x"));
        assertThrows(IllegalArgumentException.class, () -> Collectors.collectingOrElseThrowIfEmpty(null));
    }

    @Test
    public void derivedCollectorsValidateCharacteristicsBeforeDroppingFlags() {
        final Set<Characteristics> flags = new LinkedHashSet<>(Arrays.asList(Characteristics.IDENTITY_FINISH, null));
        final Collector<String, List<String>, List<String>> invalid = new RawCollector<>(LIST_SUPPLIER, LIST_ACCUMULATOR, LIST_COMBINER, Function.identity(),
                flags);
        final String message = "'characteristics[1]' cannot be null";
        assertEquals(message, assertThrows(IllegalArgumentException.class, () -> Collectors.collectingAndThen(invalid, List::size)).getMessage());
        assertEquals(message, assertThrows(IllegalArgumentException.class, () -> Collectors.collectingOrEmpty(invalid)).getMessage());
        assertEquals(message, assertThrows(IllegalArgumentException.class, () -> Collectors.groupingBy(String::length, invalid)).getMessage());
        assertEquals(message, assertThrows(IllegalArgumentException.class, () -> Collectors.groupingByConcurrent(String::length, invalid)).getMessage());
        assertEquals(message, assertThrows(IllegalArgumentException.class, () -> Collectors.partitioningBy(String::isEmpty, invalid)).getMessage());
        assertEquals(message, assertThrows(IllegalArgumentException.class, () -> Collectors.maxAll(invalid)).getMessage());
        assertEquals(message, assertThrows(IllegalArgumentException.class, () -> Collectors.MoreCollectors.combine(invalid, invalid)).getMessage());
        assertEquals(message, assertThrows(IllegalArgumentException.class, () -> Collectors.MoreCollectors.combine(invalid, invalid, invalid)).getMessage());
        assertEquals(message, assertThrows(IllegalArgumentException.class,
                () -> Collectors.MoreCollectors.<String, Integer> combine(List.of(Collectors.counting(), invalid), a -> a.length)).getMessage());
        assertEquals(Arrays.asList(Characteristics.IDENTITY_FINISH, null), new ArrayList<>(flags));
    }

    // G07-7 (Javadoc): a container factory that returns null fails with NullPointerException, also for an empty stream.
    @Test
    public void testNullContainerFromFactory_documentedFailure() {
        final Supplier<List<String>> nullList = () -> null;
        final Supplier<Multiset<String>> nullMultiset = () -> null;

        final List<Collector<String, ?, ?>> collectors = new ArrayList<>();
        final List<String> messages = new ArrayList<>();

        collectors.add(Collectors.toCollection(nullList));
        messages.add("collectionFactory returned null");
        collectors.add(Collectors.toCollection(3, nullList));
        messages.add("collectionFactory returned null");
        collectors.add(Collectors.toCollection(nullList, List::add));
        messages.add("supplier returned null");
        collectors.add(Collectors.toCollection(nullList, List::add, (a, b) -> a));
        messages.add("supplier returned null");
        collectors.add(Collectors.toMultiset(nullMultiset));
        messages.add("supplier returned null");
        collectors.add(Collectors.distinctByToCollection(String::length, nullList));
        messages.add("supplier returned null");

        for (int i = 0; i < collectors.size(); i++) {
            final Collector<String, ?, ?> collector = collectors.get(i);

            assertEquals(messages.get(i), assertThrows(NullPointerException.class, () -> Stream.<String> empty().collect(collector)).getMessage(), "#" + i);
            assertEquals(messages.get(i), assertThrows(NullPointerException.class, () -> Stream.of("a", "bb").collect(collector)).getMessage(), "#" + i);
            assertEquals(messages.get(i),
                    assertThrows(NullPointerException.class, () -> java.util.stream.Stream.<String> empty().collect(collector)).getMessage(), "#" + i);
        }
    }

    // G07-8 (Javadoc): last(n) keeps the last n elements, nulls included, in encounter order, in a new list, and does not
    // pre-allocate for a large n.
    @Test
    public void testLastN_window() {
        assertEquals(Arrays.asList(4, 5), Stream.of(1, 2, 3, 4, 5).collect(Collectors.last(2)));
        assertEquals(Arrays.asList(3, null, 5), Stream.of(1, null, 3, null, 5).collect(Collectors.last(3)));
        assertEquals(Arrays.asList(1, 2), Stream.of(1, 2).collect(Collectors.last(5)));
        assertEquals(Arrays.asList(1, 2, 3), Stream.of(1, 2, 3).collect(Collectors.last(3)));
        assertEquals(new ArrayList<>(), Stream.of(1, 2, 3).collect(Collectors.last(0)));
        assertEquals(new ArrayList<>(), Stream.<Integer> empty().collect(Collectors.last(4)));

        final List<Integer> input = IntStream.range(0, 1000).boxed().collect(java.util.stream.Collectors.toList());

        for (final int n : new int[] { 1, 7, 8, 9, 16, 17, 999, 1000, 1001, Integer.MAX_VALUE }) {
            final List<Integer> expected = input.subList(Math.max(0, input.size() - n), input.size());
            final List<Integer> actual = Stream.of(input).collect(Collectors.last(n));

            assertEquals(expected, actual, "n=" + n);
            actual.add(-1); // a new, modifiable list
            assertEquals(expected, input.stream().collect(Collectors.last(n)), "n=" + n);
        }

        assertEquals(Arrays.asList(0, 1, 2), Stream.of(input).collect(Collectors.first(3)));
        assertEquals(input, Stream.of(input).collect(Collectors.first(Integer.MAX_VALUE)));
        assertThrows(IllegalArgumentException.class, () -> Collectors.last(-1));
    }

    // Pins of the reviewed range that the fixes above must not disturb: size-limited collection under JDK parallel
    // streams (left-preserving combiner), LinkedHashSet order, toCollection overloads.
    @Test
    public void testToCollection_family() {
        final List<Integer> input = IntStream.range(0, 5000).boxed().collect(java.util.stream.Collectors.toList());

        assertEquals(Arrays.asList(0, 1, 2, 3, 4), input.parallelStream().collect(Collectors.toList(5)));
        assertEquals(Arrays.asList(0, 1, 2, 3, 4), new ArrayList<>(input.parallelStream().collect(Collectors.toCollection(5, LinkedHashSet::new))));
        assertEquals(Arrays.asList(0, 1, 2, 3, 4),
                new ArrayList<>(input.parallelStream().map(i -> i / 3).collect(Collectors.toCollection(5, LinkedHashSet::new))));
        assertEquals(5, input.parallelStream().collect(Collectors.toSet(5)).size());
        assertEquals(5, Stream.of(input).parallel(4).collect(Collectors.toList(5)).size());
        assertEquals(new ArrayList<>(), input.parallelStream().collect(Collectors.toList(0)));
        assertEquals(input, input.parallelStream().collect(Collectors.toList(Integer.MAX_VALUE)));
        assertEquals(new HashSet<>(Arrays.asList(1, 2, 3)), Stream.of(1, 1, 1, 2, 2, 3, 4, 5).collect(Collectors.toSet(3)));

        assertEquals(input, new ArrayList<>(input.parallelStream().collect(Collectors.toLinkedHashSet())));
        assertEquals(input, input.parallelStream().collect(Collectors.toLinkedList()));
        assertEquals(input, new ArrayList<>(input.parallelStream().collect(Collectors.toQueue())));
        assertEquals(input, new ArrayList<>(input.parallelStream().collect(Collectors.toDeque())));
        assertTrue(Stream.of(1, null).collect(Collectors.toQueue()) instanceof LinkedList);
        assertEquals(new TreeSet<>(input), input.parallelStream().collect(Collectors.toCollection(TreeSet::new)));
        assertEquals(EnumSet.of(Characteristics.IDENTITY_FINISH), Collectors.toCollection(TreeSet::new).characteristics());
        assertEquals(EnumSet.of(Characteristics.IDENTITY_FINISH), Collectors.toLinkedHashSet().characteristics());
        assertEquals(EnumSet.of(Characteristics.UNORDERED, Characteristics.IDENTITY_FINISH), Collectors.toSet().characteristics());
        assertEquals(EnumSet.of(Characteristics.UNORDERED, Characteristics.IDENTITY_FINISH), Collectors.toMultiset().characteristics());
        assertEquals(EnumSet.of(Characteristics.IDENTITY_FINISH), Collectors.toMultiset(Multiset::new).characteristics());
        assertEquals(EnumSet.of(Characteristics.UNORDERED), Collectors.onlyOne().characteristics());
        assertTrue(Collectors.first().characteristics().isEmpty());
        assertTrue(Collectors.joining().characteristics().isEmpty());
        assertEquals(EnumSet.of(Characteristics.UNORDERED), Collectors.counting().characteristics());
        assertEquals(EnumSet.of(Characteristics.IDENTITY_FINISH), Collectors.toIntList().characteristics());
        assertTrue(Collectors.toIntArray().characteristics().isEmpty());
    }
}
