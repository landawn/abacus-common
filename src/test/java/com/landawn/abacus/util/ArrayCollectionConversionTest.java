package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.util.AbstractList;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.function.IntFunction;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.NoCachingNoUpdating.DisposableArray;
import com.landawn.abacus.util.NoCachingNoUpdating.DisposableDeque;
import com.landawn.abacus.util.NoCachingNoUpdating.DisposableIntArray;

@Tag("unit")
class ArrayCollectionConversionTest {

    @Test
    void largeLazySetInputsFailAtTheFirstRejectedElement() {
        assertThrows(NullPointerException.class, () -> N.newConcurrentHashSet(firstThenFail(null)));

        final RuntimeException failure = new IllegalStateException("bad key");
        final Object key = new Object() {
            @Override
            public int hashCode() {
                throw failure;
            }
        };

        assertSame(failure, assertThrows(IllegalStateException.class, () -> N.newConcurrentHashSet(firstThenFail(key))));
        assertSame(failure, assertThrows(IllegalStateException.class, () -> N.newHashSet(firstThenFail(key))));
        assertSame(failure, assertThrows(IllegalStateException.class, () -> N.newLinkedHashSet(firstThenFail(key))));
        assertSame(failure, assertThrows(IllegalStateException.class, () -> ImmutableSet.copyOf(firstThenFail(key))));
        assertSame(failure, assertThrows(IllegalStateException.class, () -> N.toCollection(firstThenFail(key), IntFunctions.ofMultiset())));
    }

    private static List<Object> firstThenFail(final Object first) {
        return new AbstractList<>() {
            @Override
            public int size() {
                return 10_000;
            }

            @Override
            public Object get(final int index) {
                if (index != 0) {
                    throw new AssertionError("Read past the first rejected element");
                }
                return first;
            }
        };
    }

    @Test
    void largeSetAndMultisetCopiesInsertCollidingDatesInSourceOrder() {
        // A Date accepts a Timestamp in equals, while the Timestamp rejects the Date.
        // Insertion order therefore matters even when the result is an unordered hash set.
        final List<Date> dates = new ArrayList<>();
        final Date first = new Date(0);
        dates.add(first);
        for (int i = 1; i < 128; i++) {
            final Timestamp timestamp = new Timestamp(0);
            timestamp.setNanos(i);
            dates.add(timestamp);
        }
        dates.addAll(Collections.nCopies(9_000, dates.get(1)));

        final Date[] array = dates.toArray(Date[]::new);
        for (final Collection<Date> copy : List.of(N.newHashSet(dates), N.newConcurrentHashSet(dates), N.toSet(array),
                N.toCollection(array, IntFunctions.ofMultiset()).elementSet(), N.toCollection(dates, IntFunctions.ofMultiset()).elementSet())) {
            assertEquals(128, copy.size());
            assertTrue(copy.stream().anyMatch(value -> value == first));
        }
    }

    @Test
    void reversedDequeCannotBecomeItsOwnSnapshot() {
        for (final Deque<Integer> source : List.of(new ArrayDeque<>(List.of(1, 2, 3)), new LinkedList<>(List.of(1, 2, 3)))) {
            final DisposableDeque<Integer> view = DisposableDeque.wrap(source);
            final Deque<Integer> reversed = source.reversed();

            assertThrows(IllegalArgumentException.class, () -> view.toCollection(size -> reversed));
            assertEquals(List.of(1, 2, 3), view.toList());
            source.clear();
            assertThrows(IllegalArgumentException.class, () -> view.toCollection(size -> reversed));
            assertThrows(IllegalArgumentException.class, () -> DisposableDeque.wrap(reversed).toCollection(size -> source));
        }
    }

    @Test
    void rejectPopulatedTargetsBeforeInsertingOrAdvancing() {
        final List<Integer> target = new ArrayList<>(List.of(-1));
        final IntFunction<List<Integer>> occupied = size -> target;
        final Iterator<Integer> values = List.of(1, 2).iterator();

        assertThrows(IllegalArgumentException.class, () -> N.toCollection(new int[] { 1 }, occupied));
        assertThrows(IllegalArgumentException.class, () -> N.toCollection(new Integer[0], occupied));
        assertThrows(IllegalArgumentException.class, () -> N.toCollection(List.of(1, 2), occupied));
        assertThrows(IllegalArgumentException.class, () -> N.toCollection(target, occupied));
        assertThrows(IllegalArgumentException.class, () -> N.toCollection(values, () -> target));
        assertThrows(IllegalArgumentException.class, () -> IntList.of(1, 2).toCollection(occupied));
        assertThrows(IllegalArgumentException.class, () -> DisposableArray.wrap(new Integer[] { 1, 2 }).toCollection(occupied));
        assertThrows(IllegalArgumentException.class, () -> DisposableIntArray.create(0).toCollection(occupied));
        assertEquals(1, values.next());
        assertEquals(List.of(-1), target);
        target.clear();
        assertThrows(IllegalArgumentException.class, () -> N.toCollection(target, occupied));
    }

    @Test
    void customDestinationCannotModifyOrRetainTheInputViaAddAll() {
        final String[] input = Collections.nCopies(32, "x").toArray(String[]::new);
        final String[] expected = input.clone();
        final List<Collection<? extends String>> arguments = new ArrayList<>();
        final IntFunction<ArrayList<String>> supplier = size -> new ArrayList<>(size) {
            @Override
            public boolean addAll(final Collection<? extends String> elements) {
                arguments.add(elements);
                return super.addAll(elements);
            }
        };

        assertEquals(Arrays.asList(expected), N.toCollection(input, supplier));
        assertEquals(Arrays.asList(expected), DisposableArray.wrap(input).toCollection(supplier));
        final Deque<String> deque = new ArrayDeque<>(Arrays.asList(input));
        assertEquals(Arrays.asList(expected), DisposableDeque.wrap(deque).toCollection(supplier));
        input[0] = "changed";
        deque.clear();

        for (final Collection<? extends String> argument : arguments) {
            assertArrayEquals(expected, argument.toArray());
        }
    }

    @Test
    void copyOnWriteDestinationsPreserveRangeOrderNullsAndSetEquality() {
        final Integer[] input = { -1, 2, null, 1, 2, -2 };
        final List<Integer> slice = Arrays.asList(2, null, 1, 2);
        final IntFunction<CopyOnWriteArrayList<Integer>> factory = length -> new CopyOnWriteArrayList<>();
        final CopyOnWriteArrayList<Integer> copy = N.toCollection(input, 1, 5, factory);
        final CopyOnWriteArraySet<Integer> set = N.toCollection(input, 1, 5, length -> new CopyOnWriteArraySet<>());
        assertEquals(slice, copy);
        assertEquals(Arrays.asList(2, null, 1), new ArrayList<>(set));
        assertEquals(slice, N.toCollection(slice.iterator(), CopyOnWriteArrayList<Integer>::new));
        assertEquals(slice, N.toCollection((Iterable<Integer>) slice::iterator, factory));
        assertEquals(slice, DisposableDeque.wrap(new LinkedList<>(slice)).toCollection(factory));
        assertTrue(N.toCollection(input, 1, 1, factory).isEmpty());
        input[1] = 8;
        assertEquals(2, copy.getFirst());
        copy.set(0, 9);
        assertEquals(8, input[1]);
    }

    @Test
    void primitiveListsExcludeUnusedCapacityAndPassTheSelectedLength() {
        final int[] values = { -1, 42, 42, 7, -2, -3 };
        final IntList list = IntList.of(values, 4);
        final CopyOnWriteArrayList<Integer> target = new CopyOnWriteArrayList<>();
        final List<Integer> result = list.toCollection(1, 4, capacity -> {
            assertEquals(3, capacity);
            return target;
        });

        assertSame(target, result);
        assertEquals(List.of(42, 42, 7), result);
        assertThrows(IndexOutOfBoundsException.class, () -> list.toCollection(1, 5, null));
        assertEquals(List.of(42, 7), new ArrayList<>(list.toCollection(1, 4, size -> new CopyOnWriteArraySet<>())));
        values[1] = -4;
        assertEquals(42, target.getFirst());
    }

    @Test
    void primitiveCopyOnWriteConversionsRespectBoxedValues() {
        assertEquals(List.of(true, false), BooleanList.of(true, false).toCollection(size -> new CopyOnWriteArrayList<>()));
        assertEquals(List.of('a', '\uFFFF'), CharList.of('a', '\uFFFF').toCollection(size -> new CopyOnWriteArrayList<>()));
        assertEquals(List.of((byte) -1, (byte) 1), ByteList.of((byte) -1, (byte) 1).toCollection(size -> new CopyOnWriteArrayList<>()));
        assertEquals(List.of((short) -1, (short) 1), ShortList.of((short) -1, (short) 1).toCollection(size -> new CopyOnWriteArrayList<>()));
        assertEquals(List.of(-1, 1), DisposableIntArray.wrap(new int[] { -1, 1 }).toCollection(size -> new CopyOnWriteArrayList<>()));
        assertEquals(List.of(1L, Long.MIN_VALUE), LongList.of(1, Long.MIN_VALUE).toCollection(size -> new CopyOnWriteArrayList<>()));
        assertEquals(List.of(-0f, Float.NaN), FloatList.of(-0f, Float.NaN).toCollection(size -> new CopyOnWriteArrayList<>()));
        assertEquals(List.of(-0d, Double.POSITIVE_INFINITY), DoubleList.of(-0d, Double.POSITIVE_INFINITY).toCollection(size -> new CopyOnWriteArrayList<>()));
    }

    @Test
    void useDistinctCapacityOnlyWhenTheDestinationAcceptsIt() {
        assertEquals(0, N.collectionCapacity(Collections.nCopies(0, null), IntFunctions.ofSet()));
        final List<Integer> copies = Collections.nCopies(Integer.MAX_VALUE, 42);
        assertEquals(1, N.collectionCapacity(copies, IntFunctions.ofMultiset()));
        assertEquals(Integer.MAX_VALUE, N.collectionCapacity(copies, IntFunctions.ofList()));
        assertEquals(Integer.MAX_VALUE, N.collectionCapacity(copies, LinkedHashSet::new));
        final Multiset<Integer> multiset = N.toCollection(copies, IntFunctions.ofMultiset());
        assertEquals(Integer.MAX_VALUE, multiset.getCount(42));
        multiset.add(99);
        assertEquals(2, N.collectionCapacity(multiset, IntFunctions.ofLinkedHashSet()));
        assertEquals(Set.of(42, 99), N.toCollection(multiset, IntFunctions.ofSet()));
        assertEquals(Set.of(42), N.toCollection(copies, IntFunctions.ofLinkedHashSet()));
        assertEquals(Set.of(42), N.toCollection(copies, size -> new CopyOnWriteArraySet<>()));
        assertEquals(Set.of(42, 99), N.toCollection(multiset, IntFunctions.ofTreeSet()));

        final List<Integer> small = Collections.nCopies(8, 7);
        final ArrayBlockingQueue<Integer> bounded = N.toCollection(small, ArrayBlockingQueue::new);
        assertEquals(small, new ArrayList<>(bounded));
    }

    @Test
    void finiteDomainsPreserveOrderAndCustomCapacityHints() {
        final boolean[] flags = { true, true, false, true, false };
        assertEquals(List.of(true, false), new ArrayList<>(N.toCollection(flags, IntFunctions.ofLinkedHashSet())));
        assertEquals(List.of(true, true, false, true, false), N.toCollection(flags, size -> {
            assertEquals(flags.length, size);
            return new ArrayList<>(size);
        }));
        assertTrue(N.toCollection((boolean[]) null, IntFunctions.ofSet()).isEmpty());

        final int size = 65_537;
        final byte[] bytes = new byte[size];
        final char[] chars = new char[size];
        final short[] shorts = new short[size];
        bytes[size - 1] = Byte.MIN_VALUE;
        chars[size - 1] = Character.MAX_VALUE;
        shorts[size - 1] = Short.MAX_VALUE;

        assertEquals(Set.of((byte) 0, Byte.MIN_VALUE), N.toCollection(bytes, IntFunctions.ofSet()));
        assertEquals(Set.of((char) 0, Character.MAX_VALUE), N.toCollection(chars, IntFunctions.ofSet()));
        assertEquals(Set.of((short) 0, Short.MAX_VALUE), N.toCollection(shorts, IntFunctions.ofSet()));
        assertEquals(size - 1, ByteList.of(bytes).toMultiset(IntFunctions.ofMultiset()).getCount((byte) 0));
        assertEquals(size - 1, CharList.of(chars).toMultiset(IntFunctions.ofMultiset()).getCount((char) 0));
        assertEquals(size - 1, ShortList.of(shorts).toMultiset(length -> {
            assertEquals(size, length);
            return new Multiset<>();
        }).getCount((short) 0));
    }

    @Test
    void largeRepeatedRangesKeepFirstRepresentativesCountsAndOrder() {
        final int size = 10_000;
        final float[] values = new float[size + 2];
        final float firstNaN = Float.intBitsToFloat(0x7fc01234);
        Arrays.fill(values, 1, size + 1, Float.NaN);
        values[1] = firstNaN;
        values[2] = -0.0f;
        values[size] = 0.0f;
        values[0] = values[size + 1] = 42;

        final Set<Float> ordered = N.toCollection(values, 1, size + 1, IntFunctions.ofLinkedHashSet());
        assertEquals(List.of(Float.NaN, -0.0f, 0.0f), new ArrayList<>(ordered));
        assertEquals(Float.floatToRawIntBits(firstNaN), Float.floatToRawIntBits(ordered.iterator().next()));
        assertEquals(ordered, N.toSet(values, 1, size + 1));

        final Multiset<Float> counts = FloatList.of(values).toMultiset(1, size + 1);
        assertEquals(size - 2, counts.getCount(Float.NaN));
        assertEquals(1, counts.getCount(-0.0f));
        assertEquals(1, counts.getCount(0.0f));
        assertEquals(0, counts.getCount(42f));
        assertEquals(size, counts.size());
    }

    @Test
    void densePrimitivePrefixesPreserveTheFirstTrailingValueAndItsCount() {
        final int from = 2;
        final int to = 10_002;
        final int tail = from + 300;
        final char[] chars = new char[to + 1];
        final short[] shorts = new short[to + 1];
        final int[] ints = new int[to + 1];
        final long[] longs = new long[to + 1];
        final float[] floats = new float[to + 1];
        final double[] doubles = new double[to + 1];
        for (int i = from; i < tail; i++) {
            chars[i] = (char) i;
            shorts[i] = (short) -i;
            ints[i] = i;
            longs[i] = Long.MIN_VALUE + i;
            floats[i] = i;
            doubles[i] = -i;
        }
        Arrays.fill(longs, tail, to, longs[from]);
        Arrays.fill(floats, tail, to, Float.NaN);
        Arrays.fill(doubles, tail, to, Double.NaN);
        floats[tail] = Float.intBitsToFloat(0xffc0_0042);
        doubles[tail] = Double.longBitsToDouble(0x7ff8_0000_0000_4321L);
        doubles[from] = -0d;
        doubles[from + 1] = 0d;

        checkRange(from, to, i -> chars[i], N.toCollection(chars, from, to, IntFunctions.ofLinkedHashSet()),
                N.toCollection(chars, from, to, IntFunctions.ofMultiset()));
        checkRange(from, to, i -> shorts[i], N.toCollection(shorts, from, to, IntFunctions.ofLinkedHashSet()),
                N.toCollection(shorts, from, to, IntFunctions.ofMultiset()));
        checkRange(from, to, i -> ints[i], N.toCollection(ints, from, to, IntFunctions.ofLinkedHashSet()),
                N.toCollection(ints, from, to, IntFunctions.ofMultiset()));
        checkRange(from, to, i -> longs[i], N.toCollection(longs, from, to, IntFunctions.ofLinkedHashSet()),
                N.toCollection(longs, from, to, IntFunctions.ofMultiset()));

        final Set<Float> floatSet = N.toCollection(floats, from, to, IntFunctions.ofLinkedHashSet());
        final Multiset<Float> floatCounts = N.toCollection(floats, from, to, IntFunctions.ofMultiset());
        checkRange(from, to, i -> floats[i], floatSet, floatCounts);
        for (final Set<Float> keys : List.of(floatSet, floatCounts.elementSet())) {
            assertEquals(0xffc0_0042, Float.floatToRawIntBits(keys.stream().filter(v -> v.isNaN()).findFirst().orElseThrow()));
        }

        final Set<Double> doubleSet = N.toCollection(doubles, from, to, IntFunctions.ofLinkedHashSet());
        final Multiset<Double> doubleCounts = N.toCollection(doubles, from, to, IntFunctions.ofMultiset());
        checkRange(from, to, i -> doubles[i], doubleSet, doubleCounts);
        for (final Set<Double> keys : List.of(doubleSet, doubleCounts.elementSet())) {
            assertEquals(0x7ff8_0000_0000_4321L, Double.doubleToRawLongBits(keys.stream().filter(v -> v.isNaN()).findFirst().orElseThrow()));
        }
    }

    private static <T> void checkRange(final int from, final int to, final IntFunction<T> valueAt, final Set<T> ordered, final Multiset<T> counts) {
        final LinkedHashMap<T, Integer> expected = new LinkedHashMap<>();
        for (int i = from; i < to; i++) {
            expected.merge(valueAt.apply(i), 1, Integer::sum);
        }
        assertEquals(new ArrayList<>(expected.keySet()), new ArrayList<>(ordered));
        assertEquals(expected.keySet(), counts.elementSet());
        expected.forEach((key, count) -> assertEquals(count.intValue(), counts.getCount(key)));
    }

    @Test
    void uniformAndTwoRunRangesKeepRepresentativesAndRespectCustomAdds() {
        final double[] values = new double[10_003];
        Arrays.fill(values, Double.NaN);
        values[1] = Double.longBitsToDouble(0x7ff8_0000_0000_0042L);
        final Set<Double> nan = N.toSet(values, 1, 10_001);
        assertEquals(1, nan.size());
        assertEquals(Double.doubleToRawLongBits(values[1]), Double.doubleToRawLongBits(nan.iterator().next()));
        assertEquals(10_000, N.toCollection(values, 1, 10_001, IntFunctions.ofMultiset()).getCount(Double.NaN));

        Arrays.fill(values, 1, 1_234, -0d);
        Arrays.fill(values, 1_234, 10_001, 0d);
        checkRange(1, 10_001, i -> values[i], N.toCollection(values, 1, 10_001, IntFunctions.ofLinkedHashSet()),
                N.toCollection(values, 1, 10_001, IntFunctions.ofMultiset()));

        final int[] additions = { 0 };
        final Set<Double> custom = N.toCollection(values, 1, 10_001, size -> {
            assertEquals(10_000, size);
            return new LinkedHashSet<Double>() {
                @Override
                public boolean add(final Double value) {
                    if (++additions[0] == 1) {
                        values[2] = 77d;
                    }
                    return super.add(value);
                }
            };
        });
        assertEquals(10_000, additions[0]);
        assertEquals(List.of(-0d, 77d, 0d), new ArrayList<>(custom));
    }

    @Test
    void longDuplicatePrefixFollowedByDistinctValuesStillCopiesTheTail() {
        final long[] array = new long[12_000];
        final Long[] boxed = new Long[array.length];
        for (int i = 0; i < array.length; i++) {
            array[i] = i < 9_000 ? Long.MIN_VALUE : i % 1000;
            boxed[i] = array[i];
        }

        final List<Long> source = Arrays.asList(boxed);
        final List<Long> order = source.stream().distinct().toList();
        assertEquals(order, new ArrayList<>(N.toCollection(array, IntFunctions.ofLinkedHashSet())));
        assertEquals(order, new ArrayList<>(N.toLinkedHashSet(boxed)));
        assertEquals(N.toSet(array), N.toSet(boxed));
        assertEquals(order, new ArrayList<>(DisposableDeque.wrap(new ArrayDeque<>(source)).toCollection(IntFunctions.ofLinkedHashSet())));

        final Multiset<Long> expected = new Multiset<>(source);
        assertEquals(expected, LongList.of(array).toMultiset());
        assertEquals(expected, N.toCollection(boxed, IntFunctions.ofMultiset()));
        assertEquals(expected, N.toCollection(source, IntFunctions.ofMultiset()));
        assertEquals(source, N.toCollection(array, size -> {
            assertEquals(array.length, size);
            return new ArrayList<>(size);
        }));
    }

    @Test
    void distinctPrefixFollowedByNullsAndDuplicatesPreservesAllCounts() {
        final Integer[] data = new Integer[10_000];
        for (int i = 0; i < 128; i++) {
            data[i] = i;
        }

        data[data.length - 1] = 33;
        final Multiset<Integer> counts = N.toCollection(data, 1, data.length, IntFunctions.ofMultiset());
        assertEquals(0, counts.getCount(0));
        assertEquals(2, counts.getCount(33));
        assertEquals(Collections.frequency(Arrays.asList(data), null), counts.getCount(null));
        assertEquals(data.length - 1, counts.size());
        assertEquals(Arrays.asList(data).subList(1, data.length).stream().distinct().toList(),
                new ArrayList<>(N.toCollection(data, 1, data.length, IntFunctions.ofLinkedHashSet())));
    }

    @Test
    void useOrdinaryAddForCopyOnWriteSubclasses() {
        final CopyOnWriteArrayList<Integer> destination = new CopyOnWriteArrayList<>() {
            @Override
            public boolean add(final Integer value) {
                return super.add(-value);
            }
        };

        assertSame(destination, N.toCollection(new int[] { 1, 2, 3 }, size -> destination));
        assertEquals(List.of(-1, -2, -3), destination);
    }
}
