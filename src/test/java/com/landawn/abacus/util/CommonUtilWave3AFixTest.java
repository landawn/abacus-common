package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Reader;
import java.io.StringReader;
import java.lang.reflect.Proxy;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.SQLException;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.AbstractCollection;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.ConcurrentModificationException;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.SequencedSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import javax.sql.rowset.serial.SerialClob;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.annotation.AccessFieldByMethod;
import com.landawn.abacus.exception.UncheckedSQLException;
import com.landawn.abacus.type.AbstractType;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.type.TypeFactory;
import com.landawn.abacus.util.u.Nullable;
import com.landawn.abacus.util.u.Optional;

public class CommonUtilWave3AFixTest extends TestBase {

    @AccessFieldByMethod
    public static class StatefulSequenceBean {
        private final int[] sequence;
        private int cursor;
        int reads;

        public StatefulSequenceBean() {
            this(new int[] { 0 });
        }

        public StatefulSequenceBean(final int... sequence) {
            this.sequence = sequence;
        }

        public int getValue() {
            reads++;
            final int idx = Math.min(cursor++, sequence.length - 1);
            return sequence[idx];
        }

        public void setValue(final int ignored) {
            // Bean setter required for property discovery
        }
    }

    private record PriorityItem(int priority, String key) {
    }

    private record CustomToken(int id, String label) {
    }

    private static Clob failingFreeClob(final long length, final String content, final String freeError) {
        return (Clob) Proxy.newProxyInstance(CommonUtilWave3AFixTest.class.getClassLoader(), new Class<?>[] { Clob.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "length" -> length;
                    case "getSubString" -> content;
                    case "free" -> throw new SQLException(freeError);
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static Clob trackingClob(final String content, final AtomicBoolean freed) {
        return (Clob) Proxy.newProxyInstance(CommonUtilWave3AFixTest.class.getClassLoader(), new Class<?>[] { Clob.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "length" -> (long) content.length();
                    case "getSubString" -> content;
                    case "getCharacterStream" -> new StringReader(content);
                    case "free" -> {
                        freed.set(true);
                        yield null;
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    // --- #24: toCollection, collectionCapacity, defaultMapHint unwrap ImmutableCollection via occurrenceSource ---

    @Test
    public void test24_toCollectionAndHintsUnwrapImmutableCollectionOverNCopies() {
        final Collection<String> wrappedMax = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "a"));

        assertThrows(ArithmeticException.class, () -> N.toCollection(wrappedMax, IntFunctions.ofList()));
        assertEquals(Set.of("a"), N.toCollection(wrappedMax, IntFunctions.ofSet()));
        assertEquals(Set.of("a"), N.toCollection(wrappedMax, IntFunctions.ofLinkedHashSet()));

        final Multiset<String> copiedMultiset = N.toCollection(wrappedMax, IntFunctions.ofMultiset());
        assertEquals(1, copiedMultiset.countOfDistinctElements());
        assertEquals(Integer.MAX_VALUE, copiedMultiset.getCount("a"));

        assertEquals(1, CommonUtil.collectionCapacity(wrappedMax, IntFunctions.ofSet()));
        assertEquals(1, CommonUtil.collectionCapacity(wrappedMax, IntFunctions.ofLinkedHashSet()));
        assertEquals(1, CommonUtil.collectionCapacity(wrappedMax, IntFunctions.ofMultiset()));
        assertEquals(Integer.MAX_VALUE, CommonUtil.collectionCapacity(wrappedMax, ArrayList::new));
        assertEquals(1, CommonUtil.defaultMapHint(wrappedMax, Integer.MAX_VALUE));

        final Collection<String> wrappedSmall = ImmutableCollection.wrap(Collections.nCopies(4, "x"));
        assertEquals(List.of("x", "x", "x", "x"), N.toCollection(wrappedSmall, IntFunctions.ofList()));
        assertEquals(List.of("x", "x", "x", "x"), N.toReversedList(wrappedSmall));
    }

    @Test
    public void test24_toCollectionAndHintsUnwrapImmutableCollectionOverMultiset() {
        final Multiset<String> oversized = new Multiset<>(LinkedHashMap.class);
        oversized.add("a", Integer.MAX_VALUE - 5);
        oversized.add("b", 10);
        final Collection<String> wrappedOversized = ImmutableCollection.wrap(oversized);

        assertThrows(ArithmeticException.class, () -> N.toCollection(wrappedOversized, IntFunctions.ofList()));
        assertEquals(Set.of("a", "b"), N.toCollection(wrappedOversized, IntFunctions.ofSet()));
        assertEquals(new LinkedHashSet<>(List.of("a", "b")), N.toCollection(wrappedOversized, IntFunctions.ofLinkedHashSet()));

        final Multiset<String> copied = N.toCollection(wrappedOversized, IntFunctions.ofMultiset());
        assertEquals(Integer.MAX_VALUE - 5, copied.getCount("a"));
        assertEquals(10, copied.getCount("b"));

        assertEquals(2, CommonUtil.collectionCapacity(wrappedOversized, IntFunctions.ofSet()));
        assertEquals(2, CommonUtil.collectionCapacity(wrappedOversized, IntFunctions.ofMultiset()));
        assertEquals(2, CommonUtil.defaultMapHint(wrappedOversized, Integer.MAX_VALUE));

        final Multiset<String> small = new Multiset<>(LinkedHashMap.class);
        small.add("x", 2);
        small.add("y", 3);
        assertEquals(List.of("x", "x", "y", "y", "y"), N.toCollection(ImmutableCollection.wrap(small), IntFunctions.ofList()));
    }

    // --- #25: extremeRuns self-comparison validation when a later repeated Multiset entry replaces candidate ---

    @Test
    public void test25_extremeRunsValidatesRepeatedWinningMultisetEntryAgainstNullFirstBucket() {
        final Multiset<Object> nonComparable = new Multiset<>();
        nonComparable.add(null, 1);
        nonComparable.add(new Object(), 2);

        @SuppressWarnings("unchecked")
        final Comparator<Object> nullMax = CommonUtil.NULL_MAX_COMPARATOR;
        @SuppressWarnings("unchecked")
        final Comparator<Object> nullMin = CommonUtil.NULL_MIN_COMPARATOR;

        assertThrows(ClassCastException.class, () -> CommonUtil.indicesOfMin(nonComparable, nullMax));
        assertThrows(ClassCastException.class, () -> CommonUtil.indicesOfMax(nonComparable, nullMin));
        assertThrows(ClassCastException.class, () -> N.minAll(nonComparable, nullMax));
        assertThrows(ClassCastException.class, () -> N.maxAll(nonComparable, nullMin));

        final Multiset<String> badInts = new Multiset<>();
        badInts.add(null, 1);
        badInts.add("bad", 2);

        final Comparator<String> nullsLastParse = Comparator.nullsLast(Comparator.comparingInt(Integer::parseInt));
        assertThrows(NumberFormatException.class, () -> CommonUtil.indicesOfMin(badInts, nullsLastParse));
        assertThrows(NumberFormatException.class, () -> N.minAll(badInts, nullsLastParse));

        final Comparator<String> nullsFirstParse = Comparator.nullsFirst(Comparator.comparingInt(Integer::parseInt));
        assertThrows(NumberFormatException.class, () -> CommonUtil.indicesOfMax(badInts, nullsFirstParse));
        assertThrows(NumberFormatException.class, () -> N.maxAll(badInts, nullsFirstParse));
    }

    @Test
    public void test25_extremeRunsValidatesRepeatedWinningMultisetEntryWithCompoundComparator() {
        final Comparator<PriorityItem> byPriorityThenKey = Comparator.comparingInt(PriorityItem::priority).thenComparing(PriorityItem::key);

        final Multiset<PriorityItem> minCase = new Multiset<>(LinkedHashMap.class);
        minCase.add(new PriorityItem(2, "ok"), 1);
        minCase.add(new PriorityItem(1, null), 2);
        assertThrows(NullPointerException.class, () -> CommonUtil.indicesOfMin(minCase, byPriorityThenKey));
        assertThrows(NullPointerException.class, () -> N.minAll(minCase, byPriorityThenKey));

        final Multiset<PriorityItem> maxCase = new Multiset<>(LinkedHashMap.class);
        maxCase.add(new PriorityItem(1, "ok"), 1);
        maxCase.add(new PriorityItem(2, null), 2);
        assertThrows(NullPointerException.class, () -> CommonUtil.indicesOfMax(maxCase, byPriorityThenKey));
        assertThrows(NullPointerException.class, () -> N.maxAll(maxCase, byPriorityThenKey));

        final Multiset<PriorityItem> valid = new Multiset<>(LinkedHashMap.class);
        valid.add(new PriorityItem(2, "ok"), 2);
        valid.add(new PriorityItem(1, "win"), 2);
        assertArrayEquals(new int[] { 2, 3 }, CommonUtil.indicesOfMin(valid, byPriorityThenKey));
        assertEquals(List.of(new PriorityItem(1, "win"), new PriorityItem(1, "win")), N.minAll(valid, byPriorityThenKey));
    }

    // --- #75: copyElements O(1) repeatedBatchSize fast path for Skip/Limit/Deferred repeat iterators ---

    @Test
    public void test75_copyElementsHandlesSkipLimitDeferredRepeatIteratorsOfNonScalarsInConstantTime() {
        final List<Object> nonScalars = List.of(new Object(), LocalDate.of(2026, 12, 14), UUID.randomUUID(), new CustomToken(7, "tok"));

        for (final Object value : nonScalars) {
            final ObjIterator<Object> limited = Iterators.repeat(value, Long.MAX_VALUE).limit(1_000_000_000L);
            assertEquals(Set.of(value), N.toSet(limited));
            assertFalse(limited.hasNext());

            final ObjIterator<Object> skipped = Iterators.repeat(value, Long.MAX_VALUE).skip(5);
            assertEquals(Set.of(value), N.toSet(skipped));
            assertFalse(skipped.hasNext());

            final ObjIterator<Object> deferred = ObjIterator.defer(() -> Iterators.repeat(value, Long.MAX_VALUE));
            assertEquals(Set.of(value), deferred.toSet());
            assertFalse(deferred.hasNext());

            assertEquals(ImmutableSet.of(value), Iterators.repeat(value, Long.MAX_VALUE).limit(1_000_000_000L).toImmutableSet());

            final ObjIterator<Object> nested = ObjIterator.defer(() -> Iterators.repeat(value, Long.MAX_VALUE).skip(3).limit(500_000_000L))
                    .skip(2)
                    .limit(100_000_000L);
            assertEquals(Set.of(value), N.toSet(nested));
            assertFalse(nested.hasNext());

            final ObjIterator<Object> single = Iterators.repeat(value, Long.MAX_VALUE).limit(1);
            assertEquals(Set.of(value), N.toSet(single));
            assertFalse(single.hasNext());
        }
    }

    @Test
    public void test75_copyElementsPreservesResumabilityWhenHashCodeFails() {
        final AtomicBoolean failOnce = new AtomicBoolean(true);
        final Object flaky = new Object() {
            @Override
            public int hashCode() {
                if (failOnce.compareAndSet(true, false)) {
                    throw new IllegalStateException("hash failed");
                }
                return 42;
            }
        };

        final ObjIterator<Object> limited = Iterators.repeat(flaky, Long.MAX_VALUE).limit(3);
        assertThrows(IllegalStateException.class, () -> N.toSet(limited));
        assertTrue(limited.hasNext());
        assertEquals(Set.of(flaky), N.toSet(limited));
        assertFalse(limited.hasNext());
    }

    @Test
    void customClobHandlerOwnsTheLiveLocatorEvenOnFailure() throws SQLException {
        record WrappedClob(Clob value) {
        }
        final AtomicBoolean reject = new AtomicBoolean();
        final Type<WrappedClob> type = new AbstractType<WrappedClob>("WrappedClob") {
            @Override
            public Class<WrappedClob> javaType() {
                return WrappedClob.class;
            }

            @Override
            public String stringOf(final WrappedClob value) {
                throw new AssertionError("Unexpected text conversion");
            }

            @Override
            public WrappedClob valueOf(final String value) {
                throw new AssertionError("Unexpected text conversion");
            }

            @Override
            public WrappedClob valueOf(final Object value) {
                final Clob clob = (Clob) value;
                if (reject.get()) {
                    throw new IllegalArgumentException("rejected locator");
                }
                return new WrappedClob(clob);
            }
        };
        final Clob clob = new SerialClob("live".toCharArray());
        try {
            assertSame(clob, CommonUtil.convert(clob, type).value());
            // A built-in wrapper must leave the conversion decision to the custom element handler too.
            TypeFactory.registerType(WrappedClob.class, type);
            final Type<Holder<WrappedClob>> wrapped = Type.of("Holder<" + WrappedClob.class.getName() + ">");
            assertSame(type, wrapped.elementType());
            assertSame(clob, CommonUtil.convert(clob, wrapped).value().value());
            assertEquals("live", clob.getSubString(1, 4));
            reject.set(true);
            assertEquals("rejected locator", assertThrows(IllegalArgumentException.class, () -> CommonUtil.convert(clob, type)).getMessage());
            assertEquals(4, clob.length());
        } finally {
            reject.set(false);
            clob.free();
        }
    }

    // --- #80: Clob conversions to non-Number text targets go through convertLob ---

    @Test
    public void test80_clobParseFailuresPrecedeFreeFailuresForNonNumberTextTargets() {
        for (final Class<?> target : List.of(AtomicInteger.class, AtomicLong.class, char.class, Character.class)) {
            final Clob clob = failingFreeClob(7L, "invalid", "free failed");
            final NumberFormatException error = assertThrows(NumberFormatException.class, () -> CommonUtil.convert(clob, target));
            assertEquals(1, error.getSuppressed().length);
            assertTrue(error.getSuppressed()[0] instanceof UncheckedSQLException);
            assertEquals("free failed", error.getSuppressed()[0].getCause().getMessage());
        }

        final Clob badDateClob = failingFreeClob(7L, "notdate", "free failed");
        final DateTimeParseException dateErr = assertThrows(DateTimeParseException.class, () -> CommonUtil.convert(badDateClob, LocalDate.class));
        assertEquals(1, dateErr.getSuppressed().length);
        assertEquals("free failed", dateErr.getSuppressed()[0].getCause().getMessage());

        for (final Class<?> target : List.of(UUID.class, DayOfWeek.class)) {
            final Clob clob = failingFreeClob(7L, "invalid", "free failed");
            final IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> CommonUtil.convert(clob, target));
            assertEquals(1, error.getSuppressed().length);
            assertEquals("free failed", error.getSuppressed()[0].getCause().getMessage());
        }

        final Clob optionalIntClob = failingFreeClob(7L, "invalid", "free failed");
        final NumberFormatException optErr = assertThrows(NumberFormatException.class,
                () -> CommonUtil.convert(optionalIntClob, Type.<Optional<Integer>> of("Optional<Integer>")));
        assertEquals(1, optErr.getSuppressed().length);
        assertEquals("free failed", optErr.getSuppressed()[0].getCause().getMessage());
    }

    @Test
    public void test80_clobExceedingMaxArraySizeThrowsIllegalArgumentExceptionForNonNumberTextTargets() {
        final long tooLarge = (long) CommonUtil.MAX_ARRAY_SIZE + 1;

        for (final Class<?> target : List.of(AtomicInteger.class, AtomicLong.class, char.class, Character.class, LocalDate.class, UUID.class,
                DayOfWeek.class)) {
            final Clob clob = failingFreeClob(tooLarge, "unused", "free failed");
            final IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> CommonUtil.convert(clob, target));
            assertTrue(error.getMessage().contains("exceeds maximum array size"));
            assertEquals(1, error.getSuppressed().length);
            assertEquals("free failed", error.getSuppressed()[0].getCause().getMessage());
        }
    }

    @Test
    public void test80_clobValidConversionsAndNonConsumingTargets() throws Exception {
        final AtomicBoolean freedInt = new AtomicBoolean();
        assertEquals(42, CommonUtil.convert(trackingClob("42", freedInt), AtomicInteger.class).get());
        assertTrue(freedInt.get());

        final AtomicBoolean freedLong = new AtomicBoolean();
        assertEquals(99L, CommonUtil.convert(trackingClob("99", freedLong), AtomicLong.class).get());
        assertTrue(freedLong.get());

        final AtomicBoolean freedChar = new AtomicBoolean();
        assertEquals('Z', CommonUtil.convert(trackingClob("Z", freedChar), Character.class));
        assertTrue(freedChar.get());

        final AtomicBoolean freedPrimitiveChar = new AtomicBoolean();
        assertEquals('Q', CommonUtil.convert(trackingClob("Q", freedPrimitiveChar), char.class));
        assertTrue(freedPrimitiveChar.get());

        final AtomicBoolean freedDate = new AtomicBoolean();
        assertEquals(LocalDate.of(2026, 12, 14), CommonUtil.convert(trackingClob("2026-12-14", freedDate), LocalDate.class));
        assertTrue(freedDate.get());

        final AtomicBoolean freedBytes = new AtomicBoolean();
        assertArrayEquals(new byte[] { 1, 2 }, CommonUtil.convert(trackingClob("[1, 2]", freedBytes), byte[].class));
        assertTrue(freedBytes.get());

        // Non-consuming targets must not read or free the Clob.
        final AtomicBoolean freedWrapper = new AtomicBoolean();
        final Clob live = trackingClob("abc", freedWrapper);
        assertSame(live, CommonUtil.convert(live, Clob.class));
        assertSame(live, CommonUtil.convert(live, Object.class));
        assertSame(live, CommonUtil.convert(live, Optional.class).get());
        assertSame(live, CommonUtil.convert(live, Type.<Optional<Clob>> of("Optional<Clob>")).get());
        assertSame(live, CommonUtil.convert(live, Holder.class).value());
        assertThrows(UnsupportedOperationException.class, () -> CommonUtil.convert(live, Blob.class));
        assertFalse(freedWrapper.get());

        // Reader target still streams via getCharacterStream() instead of convertLob.
        final AtomicBoolean freedReader = new AtomicBoolean();
        final Clob streamClob = trackingClob("stream", freedReader);
        try (Reader reader = CommonUtil.convert(streamClob, Reader.class)) {
            assertNotNull(reader);
            assertEquals("stream", IOUtil.readAllToString(reader));
        }
        assertTrue(freedReader.get());
    }

    // --- #106: equalsByKeys uses setElements to collapse nCopies and ImmutableCollection-wrapped nCopies ---

    @Test
    public void test106_equalsByKeysCollapsesNCopiesAndWrappedNCopiesWithoutOom() {
        final AtomicInteger lookups = new AtomicInteger();
        final Map<String, Integer> map1 = new HashMap<>() {
            private static final long serialVersionUID = 1L;

            @Override
            public Integer get(final Object key) {
                lookups.incrementAndGet();
                return super.get(key);
            }
        };
        map1.put("k", 1);
        final Map<String, Integer> map2 = Map.of("k", 1);
        final Map<String, Integer> map3 = Map.of("k", 2);

        final Collection<String> direct = Collections.nCopies(Integer.MAX_VALUE, "k");
        final Collection<String> wrapped = ImmutableCollection.wrap(direct);
        final Collection<String> reversed = ImmutableList.wrap(Collections.nCopies(Integer.MAX_VALUE, "k")).reversed();

        assertTrue(CommonUtil.equalsByKeys(map1, map2, direct));
        assertEquals(1, lookups.get());

        assertTrue(CommonUtil.equalsByKeys(map1, map2, wrapped));
        assertEquals(2, lookups.get());

        assertFalse(CommonUtil.equalsByKeys(map1, map3, wrapped));
        assertEquals(3, lookups.get());

        assertTrue(CommonUtil.equalsByKeys(map1, map2, reversed));
        assertEquals(4, lookups.get());
    }

    // --- #107: compareProperties preserves Multiset multiplicity and unwraps ImmutableCollection ---

    @Test
    public void test107_comparePropertiesPreservesMultisetMultiplicityAndUnwrapsWrappedNCopies() {
        final StatefulSequenceBean leftEq = new StatefulSequenceBean(1, 1, 2);
        final StatefulSequenceBean rightEq = new StatefulSequenceBean(1, 1, 3);
        final Multiset<String> threeValues = Multiset.of("value", "value", "value");

        assertFalse(CommonUtil.equalsByProps(leftEq, rightEq, threeValues));
        assertEquals(3, leftEq.reads);
        assertEquals(3, rightEq.reads);

        final StatefulSequenceBean leftCmp = new StatefulSequenceBean(1, 1, 2);
        final StatefulSequenceBean rightCmp = new StatefulSequenceBean(1, 1, 3);
        assertTrue(CommonUtil.compareByProps(leftCmp, rightCmp, ImmutableCollection.wrap(threeValues)) < 0);
        assertEquals(3, leftCmp.reads);
        assertEquals(3, rightCmp.reads);

        // Multiplicity preserves repeated reads, but a difference still short-circuits the remaining occurrences.
        final StatefulSequenceBean earlyLeft = new StatefulSequenceBean(1, 2, 3);
        final StatefulSequenceBean earlyRight = new StatefulSequenceBean(1, 4, 3);
        assertFalse(CommonUtil.equalsByProps(earlyLeft, earlyRight, ImmutableCollection.wrap(threeValues)));
        assertEquals(2, earlyLeft.reads);
        assertEquals(2, earlyRight.reads);
        final StatefulSequenceBean equalLeft = new StatefulSequenceBean(1, 2, 3);
        final StatefulSequenceBean equalRight = new StatefulSequenceBean(1, 2, 3);
        assertEquals(0, CommonUtil.compareByProps(equalLeft, equalRight, threeValues));
        assertEquals(3, equalLeft.reads);
        assertEquals(3, equalRight.reads);

        // Missing property is still rejected before any getter runs, without expanding Integer.MAX_VALUE counts.
        final Multiset<String> oversizedWithMissing = new Multiset<>(LinkedHashMap.class);
        oversizedWithMissing.add("value", Integer.MAX_VALUE);
        oversizedWithMissing.add("missing", 1);
        final StatefulSequenceBean untouched = new StatefulSequenceBean(1);
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.equalsByProps(untouched, untouched, oversizedWithMissing));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.compareByProps(untouched, untouched, ImmutableCollection.wrap(oversizedWithMissing)));
        assertEquals(0, untouched.reads);

        // ImmutableCollection-wrapped nCopies(Integer.MAX_VALUE) does not OOM.
        final Collection<String> wrappedMany = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "value"));
        final StatefulSequenceBean a = new StatefulSequenceBean(1);
        final StatefulSequenceBean b = new StatefulSequenceBean(2);
        assertFalse(CommonUtil.equalsByProps(a, b, wrappedMany));
        assertTrue(CommonUtil.compareByProps(a, b, wrappedMany) < 0);
        assertEquals(2, a.reads);
        assertEquals(2, b.reads);
    }

    // --- #108: replaceViewRange does not bypass UnsupportedOperationException on wrapped unmodifiable views ---

    @Test
    public void test108_replaceViewRangeRejectsWrappedUnmodifiableViewsEvenWhenReferencesAreUnchanged() {
        final List<List<Integer>> unmodifiableViews = List.of(
                Collections.synchronizedList(Collections.unmodifiableList(new CopyOnWriteArrayList<>(List.of(1, 2, 3, 4, 5)))),
                Collections.checkedList(Collections.unmodifiableList(new CopyOnWriteArrayList<>(List.of(1, 2, 3, 4, 5))), Integer.class),
                Collections.synchronizedList(Collections.unmodifiableList(new ArrayList<>(List.of(5, 4, 3, 2, 1)).reversed())),
                Collections.checkedList(Collections.unmodifiableList(new ArrayList<>(List.of(5, 4, 3, 2, 1)).reversed()), Integer.class),
                Collections.synchronizedList(Collections.unmodifiableList(new CopyOnWriteArrayList<>(List.of(5, 4, 3, 2, 1)))).reversed(),
                Collections.checkedList(Collections.unmodifiableList(new CopyOnWriteArrayList<>(List.of(5, 4, 3, 2, 1)).reversed()), Integer.class));

        for (final List<Integer> view : unmodifiableViews) {
            assertThrows(UnsupportedOperationException.class, () -> N.sort(view, 1, 4));
            assertThrows(UnsupportedOperationException.class, () -> N.replaceRange(view, 1, 4, List.of(view.get(1), view.get(2), view.get(3))));
        }

        // Direct mutable CopyOnWriteArrayList views still keep child sublists valid on reference-identical no-op updates.
        final String original = new String("keep");
        final CopyOnWriteArrayList<String> root = new CopyOnWriteArrayList<>(List.of("a", original, "z"));
        final List<String> parent = root.subList(0, 3);
        final List<String> child = parent.subList(1, 3);
        assertTrue(CommonUtil.CopyOnWriteViews.isDirectCopyOnWriteView(root));
        assertTrue(CommonUtil.CopyOnWriteViews.isDirectCopyOnWriteView(parent));
        assertTrue(CommonUtil.CopyOnWriteViews.isDirectCopyOnWriteView(root.reversed()));
        assertFalse(CommonUtil.CopyOnWriteViews.isDirectCopyOnWriteView(Collections.synchronizedList(root)));
        assertTrue(N.replaceRange(parent, 1, 3, child));
        assertSame(original, child.getFirst());
    }

    // --- #152: distinctCapacity recognizes standard immutable sets (Set.copyOf / Set.of) ---

    @Test
    public void test152_distinctCapacitySizesStandardImmutableSetsToFullSize() {
        final int count = CommonUtil.SET_COPY_THRESHOLD + 1_000;
        final Set<Integer> immutableSet = Set.copyOf(IntStream.range(0, count).boxed().toList());

        assertEquals(count, CommonUtil.distinctCapacity(immutableSet, count));
        assertEquals(immutableSet, CommonUtil.newHashSet(immutableSet));
        assertEquals(immutableSet, CommonUtil.newLinkedHashSet(immutableSet));
    }

    // --- #173: copyListContents unwraps occurrenceSource ---

    @Test
    public void test173_copyListContentsUnwrapsImmutableCollectionOverNCopiesAndMultiset() {
        final Collection<String> wrappedMaxCopies = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "x"));
        assertThrows(ArithmeticException.class, () -> CommonUtil.newArrayList(wrappedMaxCopies));
        assertThrows(ArithmeticException.class, () -> CommonUtil.copyListContents(wrappedMaxCopies));

        final Collection<String> wrappedSmallCopies = ImmutableCollection.wrap(Collections.nCopies(3, "x"));
        assertEquals(List.of("x", "x", "x"), CommonUtil.newArrayList(wrappedSmallCopies));

        final Multiset<String> oversized = new Multiset<>();
        oversized.add("a", Integer.MAX_VALUE);
        assertThrows(IllegalStateException.class, () -> CommonUtil.newArrayList(ImmutableCollection.wrap(oversized)));

        final Multiset<String> small = new Multiset<>(LinkedHashMap.class);
        small.add("a", 2);
        small.add("b", 1);
        assertEquals(List.of("a", "a", "b"), CommonUtil.newArrayList(ImmutableCollection.wrap(small)));
    }

    // --- #174: checkCopyDestination rejects reversed views of empty List, SequencedSet, and Deque ---

    @Test
    public void test174_checkCopyDestinationRejectsEmptyReversedViewsForAllSequencedCollections() {
        final List<String> emptyList = new ArrayList<>();
        assertThrows(IllegalArgumentException.class, () -> N.toCollection(emptyList, s -> emptyList.reversed()));
        assertThrows(IllegalArgumentException.class, () -> N.toCollection(emptyList.reversed(), s -> emptyList));
        assertThrows(IllegalArgumentException.class, () -> N.toCollection(emptyList.reversed(), s -> emptyList.reversed()));
        assertTrue(N.toCollection(emptyList, s -> new ArrayList<String>()).isEmpty());

        final LinkedHashSet<String> emptyLinkedSet = new LinkedHashSet<>();
        assertThrows(IllegalArgumentException.class, () -> N.toCollection(emptyLinkedSet, s -> emptyLinkedSet.reversed()));
        assertThrows(IllegalArgumentException.class, () -> N.toCollection(emptyLinkedSet.reversed(), s -> emptyLinkedSet));
        assertThrows(IllegalArgumentException.class, () -> N.toCollection(emptyLinkedSet.reversed(), s -> emptyLinkedSet.reversed()));
        assertTrue(N.toCollection(emptyLinkedSet, s -> new LinkedHashSet<String>()).isEmpty());

        final LinkedHashMap<String, Integer> emptyLinkedMap = new LinkedHashMap<>();
        final SequencedSet<String> emptyKeySet = emptyLinkedMap.sequencedKeySet();
        assertThrows(IllegalArgumentException.class, () -> N.toCollection(emptyKeySet, s -> emptyKeySet.reversed()));
        assertThrows(IllegalArgumentException.class, () -> N.toCollection(emptyKeySet.reversed(), s -> emptyKeySet));
        assertTrue(N.toCollection(emptyKeySet, s -> new LinkedHashSet<String>()).isEmpty());

        final CopyOnWriteArrayList<String> emptyCow = new CopyOnWriteArrayList<>();
        assertThrows(IllegalArgumentException.class, () -> N.toCollection(emptyCow, s -> emptyCow.reversed()));
        assertTrue(N.toCollection(emptyCow, s -> new ArrayList<String>()).isEmpty());

        final Deque<String> emptyDeque = new ArrayDeque<>();
        assertThrows(IllegalArgumentException.class, () -> N.toCollection(emptyDeque, s -> emptyDeque.reversed()));
        assertTrue(N.toCollection(emptyDeque, s -> new ArrayDeque<String>()).isEmpty());
    }

    // --- #175: full-range parallelSort on CopyOnWriteArrayList guards against intervening writes ---

    @Test
    public void test175_fullRangeParallelSortOnCopyOnWriteArrayListDetectsInterveningWrites() {
        final int n = 10_000;
        final List<Integer> seed = IntStream.range(0, n).map(i -> n - i).boxed().toList();

        // Run in a 2-worker ForkJoinPool so parallelSort enters the parallel bulk-replace path even on 2-core VMs.
        try (ForkJoinPool pool = new ForkJoinPool(2)) {
            pool.submit(() -> {
                // Intervening add (growth would previously trigger AIOOBE in replaceAllFromArray)
                final CopyOnWriteArrayList<Integer> growing = new CopyOnWriteArrayList<>(seed);
                final AtomicBoolean added = new AtomicBoolean();
                assertThrows(ConcurrentModificationException.class, () -> CommonUtil.parallelSort(growing, (a, b) -> {
                    if (added.compareAndSet(false, true)) {
                        growing.add(999_999);
                    }
                    return Integer.compare(a, b);
                }));
                assertEquals(n + 1, growing.size());
                assertEquals(999_999, growing.getLast());

                // Intervening in-place set (would previously be silently overwritten)
                final CopyOnWriteArrayList<Integer> mutated = new CopyOnWriteArrayList<>(seed);
                final AtomicBoolean updated = new AtomicBoolean();
                assertThrows(ConcurrentModificationException.class, () -> CommonUtil.parallelSort(mutated, 0, mutated.size(), (a, b) -> {
                    if (updated.compareAndSet(false, true)) {
                        mutated.set(0, -1);
                    }
                    return Integer.compare(a, b);
                }));
                assertEquals(-1, mutated.getFirst());

                // Intervening remove (shrink would previously silently clobber/truncate)
                final CopyOnWriteArrayList<Integer> shrinking = new CopyOnWriteArrayList<>(seed);
                final AtomicBoolean removed = new AtomicBoolean();
                assertThrows(ConcurrentModificationException.class, () -> CommonUtil.parallelSort(shrinking, (a, b) -> {
                    if (removed.compareAndSet(false, true)) {
                        shrinking.removeFirst();
                    }
                    return Integer.compare(a, b);
                }));
                assertEquals(n - 1, shrinking.size());
            }).join();
        }
    }

    // --- #176: indicesOfAll(Collection, Predicate, int) fast-skips prefix for max-size and reversed CopiesList ---

    @Test
    public void test176_indicesOfAllPredicateFastSkipsPrefixForMaxSizeAndReversedCopiesList() {
        final List<String> maxCopies = Collections.nCopies(Integer.MAX_VALUE, "x");
        final AtomicInteger tests = new AtomicInteger();

        assertArrayEquals(new int[0], CommonUtil.indicesOfAll(maxCopies, s -> {
            tests.incrementAndGet();
            return true;
        }, Integer.MAX_VALUE));
        assertEquals(0, tests.get());

        // Stateful predicate still evaluates every element from fromIndex onward.
        assertArrayEquals(new int[] { Integer.MAX_VALUE - 3, Integer.MAX_VALUE - 1 }, CommonUtil.indicesOfAll(maxCopies, s -> {
            final int call = tests.incrementAndGet();
            return call == 1 || call == 3;
        }, Integer.MAX_VALUE - 3));
        assertEquals(3, tests.get());

        final List<String> reversedMax = ImmutableList.wrap(maxCopies).reversed();
        tests.set(0);
        assertArrayEquals(new int[0], CommonUtil.indicesOfAll(reversedMax, s -> {
            tests.incrementAndGet();
            return true;
        }, Integer.MAX_VALUE));
        assertEquals(0, tests.get());

        assertArrayEquals(new int[] { Integer.MAX_VALUE - 2, Integer.MAX_VALUE - 1 }, CommonUtil.indicesOfAll(reversedMax, s -> {
            tests.incrementAndGet();
            return "x".equals(s);
        }, Integer.MAX_VALUE - 2));
        assertEquals(2, tests.get());

        final Collection<String> wrappedMax = ImmutableCollection.wrap(maxCopies);
        tests.set(0);
        assertArrayEquals(new int[] { Integer.MAX_VALUE - 2, Integer.MAX_VALUE - 1 }, CommonUtil.indicesOfAll(wrappedMax, s -> {
            tests.incrementAndGet();
            return true;
        }, Integer.MAX_VALUE - 2));
        assertEquals(2, tests.get());
    }

    // --- #243: anyNull(Iterable) and checkElementNotNull unwrap occurrenceSource ---

    @Test
    public void test243_anyNullAndCheckElementNotNullUnwrapImmutableCollectionOverCompactSources() {
        final Collection<String> nonNullCopies = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "x"));
        assertFalse(CommonUtil.anyNull(nonNullCopies));
        CommonUtil.checkElementNotNull(nonNullCopies, "nonNullCopies");

        final Collection<String> nullCopies = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, (String) null));
        assertTrue(CommonUtil.anyNull(nullCopies));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkElementNotNull(nullCopies, "nullCopies"));

        final Multiset<String> multiset = new Multiset<>();
        multiset.add("x", Integer.MAX_VALUE);
        final Collection<String> wrappedMultiset = ImmutableCollection.wrap(multiset);
        assertFalse(CommonUtil.anyNull(wrappedMultiset));
        CommonUtil.checkElementNotNull(wrappedMultiset, "wrappedMultiset");

        multiset.add(null, 1);
        assertTrue(CommonUtil.anyNull(wrappedMultiset));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkElementNotNull(wrappedMultiset, "wrappedMultiset"));
    }

    // --- #367 (+ #292): MAX_ARRAY_SIZE guard and CME on collection-to-array conversion ---

    @Test
    public void test367_convertOversizedCollectionToArrayThrowsIllegalArgumentException() {
        final IllegalArgumentException objArrErr = assertThrows(IllegalArgumentException.class,
                () -> CommonUtil.convert(Collections.nCopies(Integer.MAX_VALUE, "x"), String[].class));
        assertTrue(objArrErr.getMessage().contains("Source size"));
        assertTrue(objArrErr.getMessage().contains("exceeds maximum array size"));

        final IllegalArgumentException primArrErr = assertThrows(IllegalArgumentException.class,
                () -> CommonUtil.convert(Collections.nCopies(Integer.MAX_VALUE, 1), int[].class));
        assertTrue(primArrErr.getMessage().contains("Source size"));
        assertTrue(primArrErr.getMessage().contains("exceeds maximum array size"));

        final IllegalArgumentException typeErr = assertThrows(IllegalArgumentException.class,
                () -> CommonUtil.convert(Collections.nCopies(Integer.MAX_VALUE, "x"), Type.of(String[].class)));
        assertTrue(typeErr.getMessage().contains("exceeds maximum array size"));

        final Collection<String> shortCollection = new AbstractCollection<>() {
            @Override
            public int size() {
                return 2;
            }

            @Override
            public Iterator<String> iterator() {
                return List.of("only").iterator();
            }
        };
        assertThrows(ConcurrentModificationException.class, () -> CommonUtil.convert(shortCollection, String[].class));

        final Collection<String> longCollection = new AbstractCollection<>() {
            @Override
            public int size() {
                return 2;
            }

            @Override
            public Iterator<String> iterator() {
                return List.of("a", "b", "c").iterator();
            }
        };
        assertThrows(ConcurrentModificationException.class, () -> CommonUtil.convert(longCollection, String[].class));
    }

    // --- #368: datasetFromRows rejects row collection yielding more elements than its reported size ---

    @Test
    public void test368_newDatasetRejectsRowCollectionYieldingMoreElementsThanReportedSize() {
        final Collection<String> extraElementRow = new AbstractCollection<>() {
            @Override
            public int size() {
                return 2;
            }

            @Override
            public Iterator<String> iterator() {
                return List.of("a", "b", "c").iterator();
            }
        };

        final IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> CommonUtil.newDataset(List.of("col1", "col2"), List.of(extraElementRow)));
        assertTrue(error.getMessage().contains("yielded more than 2 values"));
    }

    // --- #369: copyArrayRange when a short supplied array fits fewer elements from a shrinking iterator ---

    @Test
    public void test369_toArrayRangeCopiesIntoShortSuppliedArrayWhenShrinkingIteratorFits() {
        final Collection<String> shrinkingTwo = new AbstractCollection<>() {
            @Override
            public int size() {
                return 6;
            }

            @Override
            public Iterator<String> iterator() {
                return List.of("a", "b").iterator();
            }
        };

        // 0 < copied (1) < a.length (3) < count (5): copy into a, null-terminate at a[1], return a.
        final String[] destWithRoom = { "x", "y", "z" };
        assertSame(destWithRoom, CommonUtil.toArray(shrinkingTwo, 1, 6, destWithRoom));
        assertArrayEquals(new String[] { "b", null, "z" }, destWithRoom);

        // 0 < copied (2) == a.length (2) < count (5): exact fit in a, no null-termination, return a.
        final Collection<String> shrinkingThree = new AbstractCollection<>() {
            @Override
            public int size() {
                return 6;
            }

            @Override
            public Iterator<String> iterator() {
                return List.of("a", "b", "c").iterator();
            }
        };
        final String[] exactFit = { "x", "y" };
        assertSame(exactFit, CommonUtil.toArray(shrinkingThree, 1, 6, exactFit));
        assertArrayEquals(new String[] { "b", "c" }, exactFit);

        // copied (0) < a.length (2) < count (4): null-terminate at a[0], return a.
        final Collection<String> shrinkingOne = new AbstractCollection<>() {
            @Override
            public int size() {
                return 6;
            }

            @Override
            public Iterator<String> iterator() {
                return List.of("a").iterator();
            }
        };
        final String[] zeroCopiedWithRoom = { "x", "y" };
        assertSame(zeroCopiedWithRoom, CommonUtil.toArray(shrinkingOne, 2, 6, zeroCopiedWithRoom));
        assertArrayEquals(new String[] { null, "y" }, zeroCopiedWithRoom);

        // copied (0) == a.length (0) < count (4): return a unchanged.
        final String[] zeroLength = new String[0];
        assertSame(zeroLength, CommonUtil.toArray(shrinkingOne, 2, 6, zeroLength));
        assertEquals(0, zeroLength.length);
    }

    // --- Pass-2 S3: indicesOfAll(Collection, Object, int) and extremeIndices unwrap occurrenceSource ---

    @Test
    public void testPass2_indicesOfAllAndExtremeIndicesUnwrapOccurrenceSource() {
        final Collection<String> wrappedMaxCopies = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "a"));
        final Collection<String> wrappedSmallCopies = ImmutableCollection.wrap(Collections.nCopies(3, "a"));

        final Multiset<String> minTailMultiset = new Multiset<>(LinkedHashMap.class);
        minTailMultiset.add("b", Integer.MAX_VALUE - 5);
        minTailMultiset.add("a", 2);
        final Collection<String> wrappedMinTail = ImmutableCollection.wrap(minTailMultiset);

        final Multiset<String> maxTailMultiset = new Multiset<>(LinkedHashMap.class);
        maxTailMultiset.add("a", Integer.MAX_VALUE - 5);
        maxTailMultiset.add("z", 2);
        final Collection<String> wrappedMaxTail = ImmutableCollection.wrap(maxTailMultiset);

        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            assertArrayEquals(new int[0], CommonUtil.indicesOfAll(wrappedMaxCopies, "b", 0));
            assertArrayEquals(new int[] { Integer.MAX_VALUE - 2, Integer.MAX_VALUE - 1 },
                    CommonUtil.indicesOfAll(wrappedMaxCopies, "a", Integer.MAX_VALUE - 2));
            assertThrows(ArithmeticException.class, () -> CommonUtil.indicesOfAll(wrappedMaxCopies, "a", 0));
            assertThrows(ArithmeticException.class, () -> CommonUtil.indicesOfMin(wrappedMaxCopies));
            assertThrows(ArithmeticException.class, () -> CommonUtil.indicesOfMax(wrappedMaxCopies));

            assertArrayEquals(new int[] { 1, 2 }, CommonUtil.indicesOfAll(wrappedSmallCopies, "a", 1));
            assertArrayEquals(new int[] { 0, 1, 2 }, CommonUtil.indicesOfMin(wrappedSmallCopies));
            assertArrayEquals(new int[] { 0, 1, 2 }, CommonUtil.indicesOfMax(wrappedSmallCopies));

            assertArrayEquals(new int[] { Integer.MAX_VALUE - 5, Integer.MAX_VALUE - 4 }, CommonUtil.indicesOfAll(wrappedMinTail, "a", 0));
            assertArrayEquals(new int[0], CommonUtil.indicesOfAll(wrappedMinTail, "missing", 0));
            assertThrows(ArithmeticException.class, () -> CommonUtil.indicesOfAll(wrappedMinTail, "b", 0));
            assertArrayEquals(new int[] { Integer.MAX_VALUE - 5, Integer.MAX_VALUE - 4 }, CommonUtil.indicesOfMin(wrappedMinTail));
            assertThrows(ArithmeticException.class, () -> CommonUtil.indicesOfMax(wrappedMinTail));

            assertArrayEquals(new int[] { Integer.MAX_VALUE - 5, Integer.MAX_VALUE - 4 }, CommonUtil.indicesOfMax(wrappedMaxTail));
        });
    }

    // --- Pass-2 S3: allNull, firstNonNull*, lastNonNull*, lastElement, lastOrDefaultIfEmpty unwrap occurrenceSource ---

    @Test
    public void testPass2_nullAndLastSelectionMethodsUnwrapOccurrenceSource() {
        final Collection<String> wrappedNullCopies = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, (String) null));
        final Collection<String> wrappedNonNullCopies = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "x"));

        final Multiset<String> allNullMultiset = new Multiset<>(LinkedHashMap.class);
        allNullMultiset.add(null, Integer.MAX_VALUE);
        final Collection<String> wrappedAllNullMs = ImmutableCollection.wrap(allNullMultiset);

        final Multiset<String> mixedMultiset = new Multiset<>(LinkedHashMap.class);
        mixedMultiset.add(null, Integer.MAX_VALUE);
        mixedMultiset.add("first", Integer.MAX_VALUE);
        mixedMultiset.add("last", Integer.MAX_VALUE);
        final Collection<String> wrappedMixedMs = ImmutableCollection.wrap(mixedMultiset);

        final Multiset<String> tailNullMultiset = new Multiset<>(LinkedHashMap.class);
        tailNullMultiset.add("only", 1);
        tailNullMultiset.add(null, Integer.MAX_VALUE);
        final Collection<String> wrappedTailNullMs = ImmutableCollection.wrap(tailNullMultiset);

        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            assertTrue(CommonUtil.allNull(wrappedNullCopies));
            assertEquals(Optional.empty(), CommonUtil.firstNonNull(wrappedNullCopies));
            assertEquals("fallback", CommonUtil.firstNonNullOrDefault(wrappedNullCopies, "fallback"));
            assertEquals(Optional.empty(), CommonUtil.lastNonNull(wrappedNullCopies));
            assertEquals("fallback", CommonUtil.lastNonNullOrDefault(wrappedNullCopies, "fallback"));
            assertEquals(Nullable.of((String) null), CommonUtil.lastElement(wrappedNullCopies));
            assertNull(CommonUtil.lastOrDefaultIfEmpty(wrappedNullCopies, "fallback"));

            assertFalse(CommonUtil.allNull(wrappedNonNullCopies));
            assertEquals(Optional.of("x"), CommonUtil.firstNonNull(wrappedNonNullCopies));
            assertEquals("x", CommonUtil.firstNonNullOrDefault(wrappedNonNullCopies, "fallback"));
            assertEquals(Optional.of("x"), CommonUtil.lastNonNull(wrappedNonNullCopies));
            assertEquals("x", CommonUtil.lastNonNullOrDefault(wrappedNonNullCopies, "fallback"));
            assertEquals(Nullable.of("x"), CommonUtil.lastElement(wrappedNonNullCopies));
            assertEquals("x", CommonUtil.lastOrDefaultIfEmpty(wrappedNonNullCopies, "fallback"));

            assertTrue(CommonUtil.allNull(wrappedAllNullMs));
            assertEquals(Optional.empty(), CommonUtil.firstNonNull(wrappedAllNullMs));
            assertEquals("fallback", CommonUtil.firstNonNullOrDefault(wrappedAllNullMs, "fallback"));
            assertEquals(Optional.empty(), CommonUtil.lastNonNull(wrappedAllNullMs));
            assertEquals("fallback", CommonUtil.lastNonNullOrDefault(wrappedAllNullMs, "fallback"));
            assertEquals(Nullable.of((String) null), CommonUtil.lastElement(wrappedAllNullMs));
            assertNull(CommonUtil.lastOrDefaultIfEmpty(wrappedAllNullMs, "fallback"));

            assertFalse(CommonUtil.allNull(wrappedMixedMs));
            assertEquals(Optional.of("first"), CommonUtil.firstNonNull(wrappedMixedMs));
            assertEquals("first", CommonUtil.firstNonNullOrDefault(wrappedMixedMs, "fallback"));
            assertEquals(Optional.of("last"), CommonUtil.lastNonNull(wrappedMixedMs));
            assertEquals("last", CommonUtil.lastNonNullOrDefault(wrappedMixedMs, "fallback"));
            assertEquals(Nullable.of("last"), CommonUtil.lastElement(wrappedMixedMs));
            assertEquals("last", CommonUtil.lastOrDefaultIfEmpty(wrappedMixedMs, "fallback"));

            assertFalse(CommonUtil.allNull(wrappedTailNullMs));
            assertEquals(Optional.of("only"), CommonUtil.lastNonNull(wrappedTailNullMs));
            assertEquals("only", CommonUtil.lastNonNullOrDefault(wrappedTailNullMs, "fallback"));
            assertEquals(Nullable.of((String) null), CommonUtil.lastElement(wrappedTailNullMs));
            assertNull(CommonUtil.lastOrDefaultIfEmpty(wrappedTailNullMs, "fallback"));
        });
    }
}
