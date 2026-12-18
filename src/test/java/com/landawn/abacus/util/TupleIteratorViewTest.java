package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.function.IntObjConsumer;
import com.landawn.abacus.util.function.TriFunction;

@Tag("unit")
class TupleIteratorViewTest {
    @Test
    void skipChainsStayLazyAndLeaveIntermediateViewsUsable() {
        final AtomicInteger calls = new AtomicInteger();
        final BiIterator<Integer, Integer> source = BiIterator.generate(0, 20_005, (index, pair) -> {
            calls.incrementAndGet();
            pair.set(index, index);
        });
        final BiIterator<Integer, Integer> first = source.skip(1);
        BiIterator<Integer, Integer> last = first;
        for (int i = 0; i < 20_000; i++) {
            last = last.skip(1);
        }

        final ObjIterator<Integer> mapped = last.map((a, b) -> a);
        assertEquals(0, calls.get());
        assertEquals(1, first.next().left());
        assertEquals(20_002, mapped.next());
        assertEquals(20_003, first.next().right());
        assertEquals(1, last.count());
        assertEquals(20_005, calls.get());
    }

    @Test
    void nestedLimitsCommitToAllParentsBeforeCallingTheAction() {
        final TriIterator<Integer, Integer, Integer> triples = TriIterator.generate(0, 6, (i, t) -> t.set(i, i, i));
        final TriIterator<Integer, Integer, Integer> outer = triples.limit(20_005);
        TriIterator<Integer, Integer, Integer> last = outer;
        for (int i = 20_004; i >= 4; i--) {
            last = last.limit(i);
        }
        final TriIterator<Integer, Integer, Integer> inner = last;
        assertEquals(0, triples.next().left());
        assertEquals(1, inner.skip(1).limit(1).count());
        inner.next((a, b, c) -> {
            assertEquals(3, a);
            assertEquals(4, inner.next().right());
            assertFalse(inner.hasNext());
        });
        assertEquals(1, outer.count());
        assertThrows(NoSuchElementException.class, inner::next);
    }

    @Test
    void alternatingViewsDoNotRecurseOrMixSourceProgressWithTheirOwnLimits() {
        final Integer[] values = new Integer[12_005];
        values[12_001] = 7;
        final BiIterator<Integer, Integer> pairs = BiIterator.zip(values, values);
        final BiIterator<Integer, Integer> outer = pairs.limit(12_003);
        BiIterator<Integer, Integer> view = outer;
        for (int i = 0; i < 12_000; i++) {
            view = view.skip(1).limit(12_002 - i);
        }
        assertEquals(Pair.of(null, null), outer.next());
        assertEquals(Pair.of(7, 7), view.next());
        assertEquals(1, outer.count());
        assertFalse(view.hasNext());
        assertEquals(2, pairs.count());
    }

    @Test
    void skippingThroughALimitCommitsOnlySuccessfullyProducedTriples() {
        final AtomicInteger attempts = new AtomicInteger();
        final TriIterator<Integer, Integer, Integer> source = TriIterator.generate(1, 8, (index, triple) -> {
            triple.set(index, index, index);
            if (attempts.incrementAndGet() == 3) {
                throw new IllegalStateException();
            }
        });
        final TriIterator<Integer, Integer, Integer> parent = source.limit(5);
        final TriIterator<Integer, Integer, Integer> child = parent.skip(1).limit(3).skip(2);
        assertThrows(IllegalStateException.class, child::hasNext);
        assertEquals(Triple.of(4, 4, 4), child.next());
        assertFalse(child.hasNext());
        assertEquals(5, parent.next().middle());
        assertFalse(parent.hasNext());
        assertEquals(6, attempts.get());
        assertEquals(2, source.count());
    }

    @Test
    void compactZipsAdvanceTheRightNumberOfRowsAndLeaveLongerInputsUsable() throws Exception {
        final var first = Iterators.repeat(1, Long.MAX_VALUE);
        final var second = Iterators.repeat(2, Long.MAX_VALUE - 3);
        final var pairs = BiIterator.zip(first, second);
        assertTrue(pairs.hasNext());
        assertEquals(2, pairs.advanceBatch(2));
        assertEquals(Pair.of(1, 2), pairs.next());
        assertEquals(Long.MAX_VALUE - 6, pairs.count());
        assertEquals(3, first.count());
        assertFalse(second.hasNext());
        assertReleased(pairs, first, second);

        final var left = Iterators.repeat("a", 2);
        final var middle = Iterators.repeat("b", Long.MAX_VALUE);
        final var right = ObjIterator.of("c", "d", "e");
        final var triples = TriIterator.zip(left, middle, right, "-", ".", "+");
        assertTrue(triples.hasNext());
        assertEquals(2, triples.advanceBatch(2));
        assertReleased(triples, left);
        assertEquals(Triple.of("-", "b", "e"), triples.next());
        assertEquals(Triple.of("-", "b", "+"), triples.skip(Long.MAX_VALUE - 4).next());
        assertEquals(0, triples.count());
        assertReleased(triples, left, middle, right);
    }

    @Test
    void repeatedIterableZipsValidateTheOutputSizeBeforeReading() {
        final List<String> values = Collections.nCopies(Integer.MAX_VALUE, "x");
        final var pairs = BiIterator.zip(values, ImmutableCollection.wrap(values));
        assertEquals(Integer.MAX_VALUE, pairs.fixedBatchSize());
        assertThrows(ArithmeticException.class, pairs::toList);
        assertEquals(Integer.MAX_VALUE, pairs.count());

        final var triples = TriIterator.zip(values, values, ImmutableList.wrap(values).reversed());
        assertEquals(Integer.MAX_VALUE, triples.fixedBatchSize());
        assertThrows(ArithmeticException.class, triples::toArray);
        assertEquals(Integer.MAX_VALUE - 1, triples.skip(1).count());
    }

    @Test
    void paddedZipsSwitchToBatchesAfterACustomSourceEnds() {
        final AtomicInteger calls = new AtomicInteger();
        final var source = ObjIterator.generate(() -> calls.get() < 3, calls::incrementAndGet);
        final var pairs = BiIterator.zip(source, Iterators.repeat(7, 100), 0, 0);
        assertEquals(100, pairs.count());
        assertEquals(3, calls.get());

        final var remaining = Iterators.repeat(1, Long.MAX_VALUE);
        final var mixed = TriIterator.zip(List.of(2, 3).iterator(), remaining, ObjIterator.just(4), 0, 0, 0);
        assertEquals(Triple.of(2, 1, 4), mixed.next());
        assertEquals(Long.MAX_VALUE - 1, mixed.count());
        assertFalse(remaining.hasNext());
    }

    @Test
    void arrayBatchesRespectPaddingAndLeaveTheUnconsumedInputAvailable() throws Exception {
        final String[] first = { "a" };
        final String[] second = { "b", "c", "d", "e", "f" };
        final String[] third = { "g", "h", "i" };
        final TriIterator<String, String, String> zip = TriIterator.zip(first, second, third, "-", ".", "+");
        assertEquals(2, zip.advanceBatch(2));
        assertReleased(zip, (Object) first);
        assertEquals(Triple.of("-", "d", "i"), zip.next());
        assertEquals(0, zip.limit(1).skip(Long.MAX_VALUE).count());
        assertEquals(Triple.of("-", "f", "+"), zip.next());
        assertReleased(zip, second, third);

        final BiIterator<String, String> pairs = BiIterator.zip(first, second, "-", ".");
        assertEquals(3, pairs.advanceBatch(3));
        assertReleased(pairs, (Object) first);
        assertEquals(Pair.of("-", "e"), pairs.next());
        assertEquals(1, pairs.advanceBatch(Long.MAX_VALUE));
        assertReleased(pairs, (Object) second);
    }

    @Test
    void paddedZipReleasesAnExhaustedInputBeforeTheLongerInputEnds() throws Exception {
        final Iterator<Integer> shortInput = List.of(1).iterator();
        final Iterator<Object> longInput = List.<Object> of(2, 3, 4).iterator();
        final Object padding = new Object();
        final BiIterator<Integer, Object> pairs = BiIterator.zip(shortInput, longInput, -1, padding);
        assertEquals(Pair.of(1, 2), pairs.next());
        assertEquals(Pair.of(-1, 3), pairs.next());
        assertReleased(pairs, shortInput);
        assertEquals(1, pairs.count());
        assertReleased(pairs, longInput, padding);
    }

    @Test
    void shortestZipReleasesAllInputsWithoutAdvancingLongerOnes() throws Exception {
        final Iterator<Integer> first = List.of(1, 2, 3).iterator();
        final Iterator<Integer> second = List.of(4).iterator();
        final Iterator<Integer> third = List.of(5, 6).iterator();
        final TriIterator<Integer, Integer, Integer> triples = TriIterator.zip(first, second, third);
        assertEquals(List.of(10), triples.map((a, b, c) -> a + b + c).toList());
        assertReleased(triples, first, second, third);
        assertEquals(2, first.next());
        assertEquals(6, third.next());
    }

    @Test
    void exhaustedZipViewsReleaseTheirMappers() throws Exception {
        final Object captured = new Object();
        final BiFunction<Integer, Integer, Object> pairMapper = (a, b) -> captured;
        final TriFunction<Integer, Integer, Integer, Object> tripleMapper = (a, b, c) -> captured;
        final ObjIterator<Object> pairs = BiIterator.zip(List.of(1), List.of(2)).map(pairMapper);
        final ObjIterator<Object> triples = TriIterator.zip(List.of(1), List.of(2), List.of(3)).map(tripleMapper);
        assertEquals(List.of(captured), pairs.toList());
        assertEquals(1, triples.count());
        assertReleased(pairs, pairMapper);
        assertReleased(triples, tripleMapper);
    }

    @Test
    void arrayZipMappersAreReleasedAtTheLastReadEvenIfItThrows() throws Exception {
        final Object captured = new Object();
        final BiFunction<Integer, Integer, Object> pairMapper = (a, b) -> captured;
        final TriFunction<Integer, Integer, Integer, Object> tripleMapper = (a, b, c) -> {
            throw new IllegalStateException(captured.toString());
        };
        final Integer[] values = { 1, 2 };
        for (final boolean padded : new boolean[] { false, true }) {
            final BiIterator<Integer, Integer> pairs = padded ? BiIterator.zip(values, new Integer[] { 3 }, 0, 0) : BiIterator.zip(values, values);
            final ObjIterator<Object> pairView = pairs.map(pairMapper);
            assertEquals(captured, pairView.next());
            assertEquals(captured, pairView.next());
            assertReleased(pairView, pairMapper);
            assertReleased(pairs, (Object) values);

            final TriIterator<Integer, Integer, Integer> triples = padded ? TriIterator.zip(values, values, new Integer[] { 3 }, 0, 0, 0)
                    : TriIterator.zip(values, values, values);
            final ObjIterator<Object> tripleView = triples.map(tripleMapper);
            assertThrows(IllegalStateException.class, tripleView::next);
            assertThrows(IllegalStateException.class, tripleView::next);
            assertReleased(tripleView, tripleMapper);
            assertReleased(triples, (Object) values);

            final BiIterator<Integer, Integer> source = padded ? BiIterator.zip(values, new Integer[] { 3 }, 0, 0) : BiIterator.zip(values, values);
            final ObjIterator<Object> alias = source.map(pairMapper);
            assertEquals(2, source.count());
            assertFalse(alias.hasNext());
            assertReleased(alias, pairMapper);
        }
    }

    @Test
    void joinedArrayZipsReleaseTheMapperOnTheLastReadEvenWhenItThrows() throws Exception {
        final Object captured = new Object();
        final BiFunction<Integer, Integer, Object> pairMapper = (a, b) -> captured;
        final TriFunction<Integer, Integer, Integer, Object> tripleMapper = (a, b, c) -> {
            throw new IllegalStateException(captured.toString());
        };
        final Integer[] one = { 1 };
        final Integer[] values = { 2, 3, 4 };
        for (final boolean nested : new boolean[] { false, true }) {
            final BiIterator<Integer, Integer> pairs = BiIterator.zip(one, values, -1, null);
            // The tighter parent detaches while its child still has one position.
            final BiIterator<Integer, Integer> limited = (nested ? Iterators.concat(pairs) : pairs).limit(2).limit(3);
            final ObjIterator<Object> view = Iterators.concat(BiIterator.zip(one, one), limited).map(pairMapper);
            assertEquals(captured, view.next());
            assertEquals(captured, view.next());
            assertEquals(captured, view.next());
            assertReleased(view, pairMapper, pairs);
            assertEquals(Pair.of(-1, 4), pairs.next());
            assertThrows(NoSuchElementException.class, view::next);

            final TriIterator<Integer, Integer, Integer> triples = TriIterator.zip(one, values, values);
            final ObjIterator<Object> mapped = Iterators.concat(nested ? Iterators.concat(triples) : triples).map(tripleMapper);
            assertThrows(IllegalStateException.class, mapped::next);
            assertReleased(mapped, tripleMapper);
            assertFalse(mapped.hasNext());
        }

        final BiIterator<Integer, Integer> zip = BiIterator.zip(values, values);
        final BiIterator<Integer, Integer> joined = Iterators.concat(Iterators.concat(zip).limit(2).limit(3));
        final ObjIterator<Object> alias = joined.map(pairMapper);
        assertTrue(alias.hasNext());
        assertEquals(2, joined.count());
        assertFalse(alias.hasNext());
        assertReleased(alias, pairMapper, zip);
        assertEquals(Pair.of(4, 4), zip.next());
    }

    @Test
    void mappedZipCanResumeOnAnotherInputAfterTheLastPaddedRowThrows() {
        final Integer[] a = { 1, 2 };
        final TriIterator<Integer, Integer, Integer> padded = TriIterator.zip(a, new Integer[] { 3 }, (Integer[]) null, 4, 5, null);
        final TriIterator<Integer, Integer, Integer> joined = Iterators.concat(padded, TriIterator.zip(a, a, a));
        final ObjIterator<Triple<Integer, Integer, Integer>> mapped = joined.map((x, y, z) -> {
            if (y == 5) {
                assertEquals(Triple.of(1, 1, 1), joined.next());
                throw new IllegalStateException();
            }
            return Triple.of(x, y, z);
        });
        assertEquals(Triple.of(1, 3, null), mapped.next());
        assertThrows(IllegalStateException.class, mapped::next);
        assertEquals(List.of(Triple.of(2, 2, 2)), mapped.toList());
    }

    @Test
    void arrayZipBulkReadsReleaseEachInputBeforeCallingUserCode() throws Exception {
        final Integer[] shortInput = { 1 };
        final Integer[] longInput = { 2, 3, 4 };
        final BiIterator<Integer, Integer> pairs = BiIterator.zip(shortInput, longInput, -1, -2);
        pairs.foreachRemaining((a, b) -> {
            assertReleased(pairs, (Object) shortInput);
            if (b == 4) {
                assertReleased(pairs, (Object) longInput);
            }
        });

        final BiIterator<Integer, Integer> switched = BiIterator.zip(longInput, shortInput, -1, -2);
        assertThrows(IllegalStateException.class, () -> switched.forEachRemaining((a, b) -> {
            assertEquals(2, a);
            assertEquals(1, b);
            throw new IllegalStateException();
        }));
        assertReleased(switched, (Object) shortInput);
        assertEquals(List.of(Pair.of(3, -2), Pair.of(4, -2)), List.of(switched.toArray()));
        assertReleased(switched, (Object) longInput);
    }

    @Test
    void mappedLimitReleasesTemporaryValuesWhenTheMapperThrows() throws Exception {
        final Object payload = new Object();
        final ObjIterator<Object> view = BiIterator.generate(p -> p.set(payload, payload)).limit(1).map((left, right) -> {
            throw new IllegalStateException();
        });
        assertThrows(IllegalStateException.class, view::next);
        assertReleased(view, payload);
    }

    @Test
    void mappingDoesNotKeepATripleFromAFailedSourceRead() throws Exception {
        final Object payload = new Object();
        final TriIterator<Object, Object, Object> source = new TriIterator<>() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Triple<Object, Object, Object> next() {
                throw new IllegalStateException();
            }

            @Override
            protected <E extends Exception> void next(final Throwables.TriConsumer<? super Object, ? super Object, ? super Object, E> action) throws E {
                action.accept(payload, payload, payload);
                throw new IllegalStateException();
            }
        };

        final ObjIterator<Object> view = source.map((a, b, c) -> a);
        assertThrows(IllegalStateException.class, view::next);
        assertReleased(view, payload);
    }

    @Test
    void generatorsReleasePartialOutputAndExhaustedCallbacks() throws Exception {
        final Object payload = new Object();
        final AtomicInteger calls = new AtomicInteger();
        final BooleanSupplier more = () -> calls.get() < 2;
        final Consumer<Pair<Object, Object>> output = pair -> {
            pair.setLeft(payload);
            if (calls.getAndIncrement() == 0) {
                throw new IllegalStateException();
            }
        };
        final BiIterator<Object, Object> pairs = BiIterator.generate(more, output);
        assertThrows(IllegalStateException.class, pairs::next);
        assertReleased(pairs, payload);
        assertEquals(Pair.of(payload, null), pairs.next());
        assertFalse(pairs.hasNext());
        assertReleased(pairs, payload, more, output);

        final IntObjConsumer<Triple<Object, Object, Object>> indexed = (i, t) -> t.set(i, payload, i);
        final TriIterator<Object, Object, Object> triples = TriIterator.generate(0, 1, indexed);
        assertEquals(payload, triples.map((a, b, c) -> b).next());
        assertReleased(triples, indexed, payload);
    }

    @Test
    void producerCanCheckForExhaustionBeforeDeliveringTheLastPair() {
        final AtomicInteger counter = new AtomicInteger();
        final AtomicReference<BiIterator<Integer, Integer>> ref = new AtomicReference<>();
        final BiIterator<Integer, Integer> pairs = BiIterator.generate(() -> counter.get() < 2, pair -> {
            final int i = counter.incrementAndGet();
            pair.set(i, -i);
            assertEquals(i < 2, ref.get().hasNext());
        });
        ref.set(pairs);
        assertEquals(Pair.of(1, -1), pairs.next());
        pairs.forEachRemaining((a, b) -> {
            assertEquals(2, a);
            assertEquals(-2, b);
        });
        assertFalse(pairs.hasNext());
    }

    @Test
    void generatorCallbacksCanProbeTheNextSlotOnlyOutsideTheAvailabilityTest() {
        final AtomicInteger sent = new AtomicInteger();
        final AtomicReference<TriIterator<Integer, Integer, Integer>> conditional = new AtomicReference<>();
        conditional.set(TriIterator.generate(() -> {
            assertThrows(IllegalStateException.class, conditional.get()::hasNext);
            assertThrows(IllegalStateException.class, conditional.get()::next);
            return sent.get() < 2;
        }, out -> {
            final int i = sent.incrementAndGet();
            out.setLeft(i);
            assertEquals(i == 1, conditional.get().hasNext());
            assertThrows(IllegalStateException.class, conditional.get()::next);
        }));
        assertEquals(List.of(Triple.of(1, null, null), Triple.of(2, null, null)), conditional.get().toList());

        final AtomicReference<BiIterator<Integer, Integer>> indexed = new AtomicReference<>();
        indexed.set(BiIterator.generate(0, 1, (i, out) -> {
            assertTrue(indexed.get().hasNext());
            assertThrows(IllegalStateException.class, indexed.get()::next);
            out.setRight(i);
        }));
        assertEquals(Pair.of(null, 0), indexed.get().next());
        assertFalse(indexed.get().hasNext());
    }

    @Test
    void unzipClearsOmittedComponentsBetweenInputs() {
        final List<Integer> values = List.of(1, 2);
        final BiIterator<Integer, Integer> pairs = BiIterator.unzip(values, (value, out) -> {
            if (value == 1) {
                out.setLeft(value);
            } else {
                out.setRight(value);
            }
        });
        assertEquals(List.of(Pair.of(1, null), Pair.of(null, 2)), pairs.toList());

        final Triple<List<Integer>, List<Integer>, List<Integer>> triples = N.unzip3(values.iterator(), (value, out) -> {
            if (value == 1) {
                out.setLeft(value);
                out.setMiddle(value);
            } else {
                out.setRight(value);
            }
        });
        assertEquals(java.util.Arrays.asList(1, null), triples.left());
        assertEquals(java.util.Arrays.asList(1, null), triples.middle());
        assertEquals(java.util.Arrays.asList(null, 2), triples.right());
    }

    @Test
    void exhaustedFiltersAndLimitsDetachTheirInputs() throws Exception {
        final Object payload = new Object();
        final TriIterator<Object, Object, Object> source = TriIterator.generate(0, 3, (i, t) -> t.set(payload, i, i));
        final TriIterator<Object, Object, Object> filter = source.filter((a, b, c) -> false);
        assertFalse(filter.hasNext());
        assertReleased(filter, payload, source);

        final BiIterator<Object, Object> infinite = BiIterator.generate(p -> p.set(payload, payload));
        final BiIterator<Object, Object> limited = infinite.limit(1);
        assertThrows(IllegalArgumentException.class, () -> limited.next((a, b) -> {
            throw new IllegalArgumentException();
        }));
        assertFalse(limited.hasNext());
        assertTrue(infinite.hasNext());
        assertReleased(limited, infinite);
    }

    // Check explicit and compiler-generated references deterministically, without waiting for a collection.
    private static void assertReleased(final Iterator<?> owner, final Object... inputs) throws IllegalAccessException {
        for (Class<?> cls = owner.getClass(); cls != Object.class; cls = cls.getSuperclass()) {
            for (final Field field : cls.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) {
                    continue;
                }
                field.setAccessible(true);
                final Object value = field.get(owner);
                for (final Object input : inputs) {
                    assertNotSame(input, value, field::getName);
                    if (value instanceof Pair<?, ?> pair) {
                        assertNotSame(input, pair.left());
                        assertNotSame(input, pair.right());
                    } else if (value instanceof Triple<?, ?, ?> triple) {
                        assertNotSame(input, triple.left());
                        assertNotSame(input, triple.middle());
                        assertNotSame(input, triple.right());
                    }
                }
            }
        }
    }
}
