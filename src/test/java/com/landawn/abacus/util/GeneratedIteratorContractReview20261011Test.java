package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

@Tag("unit")
class GeneratedIteratorContractReview20261011Test extends TestBase {
    private static final RuntimeException FAILURE = new IllegalStateException("producer failure");

    private static final class Probe {
        private Iterator<?> iterator;
        private int calls;
        private int produced;
        private Runnable nestedBulk;

        boolean available() {
            if (++calls > 1) {
                return false;
            }
            assertThrows(IllegalStateException.class, iterator::hasNext);
            assertThrows(IllegalStateException.class, iterator::next);
            return true;
        }

        int value() {
            assertEquals(1, ++produced);
            assertTrue(iterator.hasNext(), "The approved slot remains visible until the supplier succeeds");
            assertThrows(IllegalStateException.class, iterator::next);
            return 1;
        }
    }

    private static void checkGeneration(final Object expected, final Function<Probe, Iterator<?>> factory) {
        final Probe probe = new Probe();
        probe.iterator = factory.apply(probe);
        assertEquals(expected, probe.iterator.next());
        assertFalse(probe.iterator.hasNext());
        assertThrows(NoSuchElementException.class, probe.iterator::next);
        assertEquals(2, probe.calls);
        assertEquals(1, probe.produced);
    }

    @Test
    void aConditionalGeneratorCannotConsumeOneApprovalTwice() {
        checkGeneration(1, p -> ObjIterator.generate(p::available, p::value));
        checkGeneration(1, p -> ObjIterator.generate(p, Probe::available, Probe::value));
        checkGeneration(1, p -> ObjIterator.generate(p, (state, prev) -> state.available(), (state, prev) -> state.value()));
        checkGeneration(true, p -> BooleanIterator.generate(p::available, () -> p.value() == 1));
        checkGeneration((char) 1, p -> CharIterator.generate(p::available, () -> (char) p.value()));
        checkGeneration((byte) 1, p -> ByteIterator.generate(p::available, () -> (byte) p.value()));
        checkGeneration((short) 1, p -> ShortIterator.generate(p::available, () -> (short) p.value()));
        checkGeneration(1, p -> IntIterator.generate(p::available, p::value));
        checkGeneration(1L, p -> LongIterator.generate(p::available, p::value));
        checkGeneration(1f, p -> FloatIterator.generate(p::available, p::value));
        checkGeneration(1d, p -> DoubleIterator.generate(p::available, p::value));
    }

    @Test
    void aFailedProbeIsRetriedAndARejectedRecursiveReadPreservesTheApprovedSlot() {
        final Probe probe = new Probe();
        final IntIterator generator = IntIterator.generate(() -> {
            if (++probe.calls == 1) {
                throw FAILURE;
            }
            return probe.calls == 2;
        }, () -> ++probe.produced == 1 ? (Integer) probe.iterator.next() : 42);
        probe.iterator = generator;

        assertSame(FAILURE, assertThrows(IllegalStateException.class, generator::hasNext));
        assertThrows(IllegalStateException.class, generator::nextInt);
        assertEquals(42, generator.nextInt());
        assertEquals(2, probe.calls);
        assertEquals(2, probe.produced);
        assertFalse(generator.hasNext());
    }

    @Test
    void tupleProducersCannotOverwriteTheirOwnHolder() {
        for (final boolean indexed : new boolean[] { false, true }) {
            for (int mode = 0; mode < 5; mode++) {
                final Probe bi = new Probe();
                final Consumer<Pair<Integer, String>> pairOutput = pair -> {
                    assertEquals(1, ++bi.produced);
                    pair.set(7, "pair");
                    assertThrows(IllegalStateException.class, bi.iterator::next);
                    assertThrows(IllegalStateException.class, bi.nestedBulk::run);
                };
                final BiIterator<Integer, String> pairs = indexed ? BiIterator.generate(7, 8, (i, pair) -> pairOutput.accept(pair))
                        : BiIterator.generate(bi::available, pairOutput);
                bi.iterator = pairs;
                bi.nestedBulk = () -> pairs.forEachRemaining((left, right) -> {
                    throw new AssertionError("Nested call consumed a pair");
                });
                final List<Pair<Integer, String>> pairValues = new ArrayList<>();
                consumeBi(pairs, mode, pairValues);
                assertEquals(List.of(Pair.of(7, "pair")), pairValues);
                assertEquals(indexed ? 0 : 2, bi.calls);

                final Probe tri = new Probe();
                final Consumer<Triple<Integer, String, String>> tripleOutput = triple -> {
                    assertEquals(1, ++tri.produced);
                    triple.set(7, "middle", "right");
                    assertThrows(IllegalStateException.class, tri.iterator::next);
                    assertThrows(IllegalStateException.class, tri.nestedBulk::run);
                };
                final TriIterator<Integer, String, String> triples = indexed ? TriIterator.generate(7, 8, (i, triple) -> tripleOutput.accept(triple))
                        : TriIterator.generate(tri::available, tripleOutput);
                tri.iterator = triples;
                tri.nestedBulk = () -> triples.foreachRemaining((left, middle, right) -> {
                    throw new AssertionError("Nested call consumed a triple");
                });
                final List<Triple<Integer, String, String>> tripleValues = new ArrayList<>();
                consumeTri(triples, mode, tripleValues);
                assertEquals(List.of(Triple.of(7, "middle", "right")), tripleValues);
                assertEquals(indexed ? 0 : 2, tri.calls);
            }
        }
    }

    @Test
    void tupleProducerMayProbeAheadAndDownstreamActionsMayConsume() {
        final Probe probe = new Probe();
        final BiIterator<Integer, Boolean> pairs = BiIterator.generate(() -> ++probe.calls <= 3, pair -> {
            pair.set(++probe.produced, probe.iterator.hasNext());
            assertThrows(IllegalStateException.class, probe.iterator::next);
        });
        probe.iterator = pairs;
        final List<Pair<Integer, Boolean>> values = new ArrayList<>();
        pairs.forEachRemaining((left, right) -> {
            values.add(Pair.of(left, right));
            if (left == 1) {
                values.add(pairs.next());
            }
        });
        assertEquals(List.of(Pair.of(1, true), Pair.of(2, true), Pair.of(3, false)), values);
        assertEquals(4, probe.calls);
        assertEquals(3, probe.produced);
    }

    @Test
    void tupleAvailabilityFailureDoesNotDisableFurtherProbes() {
        final AtomicInteger calls = new AtomicInteger();
        final BooleanSupplier available = () -> {
            if (calls.incrementAndGet() == 1) {
                throw FAILURE;
            }
            return calls.get() == 2;
        };

        final BiIterator<Integer, Integer> pairs = BiIterator.generate(available, pair -> pair.set(1, 2));
        assertSame(FAILURE, assertThrows(IllegalStateException.class, pairs::next));
        assertEquals(Pair.of(1, 2), pairs.next());
        assertFalse(pairs.hasNext());

        calls.set(0);
        final TriIterator<Integer, Integer, Integer> triples = TriIterator.generate(available, triple -> triple.set(1, 2, 3));
        assertSame(FAILURE, assertThrows(IllegalStateException.class, triples::hasNext));
        assertEquals(Triple.of(1, 2, 3), triples.next());
        assertFalse(triples.hasNext());
    }

    private static void consumeBi(final BiIterator<Integer, String> iterator, final int mode, final List<Pair<Integer, String>> values) {
        switch (mode) {
            case 0 -> {
                while (iterator.hasNext()) {
                    values.add(iterator.next());
                }
            }
            case 1 -> {
                while (iterator.hasNext()) {
                    iterator.next((left, right) -> values.add(Pair.of(left, right)));
                }
            }
            case 2 -> iterator.forEachRemaining((left, right) -> values.add(Pair.of(left, right)));
            case 3 -> iterator.foreachRemaining((left, right) -> values.add(Pair.of(left, right)));
            case 4 -> iterator.map((left, right) -> Pair.of(left, right)).forEachRemaining(values::add);
            default -> throw new AssertionError(mode);
        }
    }

    private static void consumeTri(final TriIterator<Integer, String, String> iterator, final int mode, final List<Triple<Integer, String, String>> values) {
        switch (mode) {
            case 0 -> {
                while (iterator.hasNext()) {
                    values.add(iterator.next());
                }
            }
            case 1 -> {
                while (iterator.hasNext()) {
                    iterator.next((left, middle, right) -> values.add(Triple.of(left, middle, right)));
                }
            }
            case 2 -> iterator.forEachRemaining((left, middle, right) -> values.add(Triple.of(left, middle, right)));
            case 3 -> iterator.foreachRemaining((left, middle, right) -> values.add(Triple.of(left, middle, right)));
            case 4 -> iterator.map((left, middle, right) -> Triple.of(left, middle, right)).forEachRemaining(values::add);
            default -> throw new AssertionError(mode);
        }
    }

    @Test
    void biGeneratorsClearBeforeEachInvocationAcrossConsumptionPaths() {
        for (final boolean indexed : new boolean[] { false, true }) {
            for (int mode = 0; mode < 5; mode++) {
                final AtomicInteger produced = new AtomicInteger();
                final Consumer<Pair<Integer, String>> output = value -> {
                    assertNull(value.left());
                    assertNull(value.right());
                    final int ordinal = produced.getAndIncrement();
                    if (ordinal == 0) {
                        value.set(7, "first");
                    } else {
                        value.setLeft(8);
                    }
                };
                final BiIterator<Integer, String> iterator = indexed ? BiIterator.generate(7, 9, (index, value) -> {
                    assertEquals(7 + produced.get(), index);
                    output.accept(value);
                }) : BiIterator.generate(() -> produced.get() < 2, output);
                final List<Pair<Integer, String>> values = new ArrayList<>();

                assertTrue(iterator.hasNext());
                assertEquals(0, produced.get());
                consumeBi(iterator, mode, values);

                // The first snapshot must survive reuse of the generator's output holder.
                assertEquals(List.of(Pair.of(7, "first"), Pair.of(8, null)), values);
                assertNotSame(values.get(0), values.get(1));
                assertEquals(2, produced.get());
                assertFalse(iterator.hasNext());
            }
        }
    }

    @Test
    void biGeneratorsClearPartialOutputBeforeRecoveryAcrossConsumptionPaths() {
        for (final boolean indexed : new boolean[] { false, true }) {
            for (int mode = 0; mode < 5; mode++) {
                final int consumptionMode = mode;
                final AtomicInteger attempts = new AtomicInteger();
                final AtomicInteger availabilityProbes = new AtomicInteger();
                final List<Integer> indexes = new ArrayList<>();
                final Consumer<Pair<Integer, String>> output = value -> {
                    assertNull(value.left());
                    assertNull(value.right());
                    if (attempts.getAndIncrement() == 0) {
                        value.set(99, "partial");
                        throw FAILURE;
                    }
                    value.setLeft(7);
                };
                final BiIterator<Integer, String> iterator = indexed ? BiIterator.generate(7, 8, (index, value) -> {
                    indexes.add(index);
                    output.accept(value);
                }) : BiIterator.generate(() -> availabilityProbes.getAndIncrement() < 2, output);
                final List<Pair<Integer, String>> values = new ArrayList<>();

                assertSame(FAILURE, assertThrows(RuntimeException.class, () -> consumeBi(iterator, consumptionMode, values)));
                assertTrue(values.isEmpty());
                assertEquals(1, attempts.get());
                if (!indexed) {
                    assertEquals(1, availabilityProbes.get());
                }
                assertTrue(iterator.hasNext());
                consumeBi(iterator, mode, values);

                assertEquals(List.of(Pair.of(7, null)), values);
                assertEquals(2, attempts.get());
                assertFalse(iterator.hasNext());
                if (indexed) {
                    assertEquals(List.of(7, 7), indexes, "A producer failure must leave the index available for retry");
                } else {
                    assertEquals(3, availabilityProbes.get(), "A failed boolean producer consumes its cached availability");
                }
            }
        }
    }

    @Test
    void triGeneratorsClearBeforeEachInvocationAcrossConsumptionPaths() {
        for (final boolean indexed : new boolean[] { false, true }) {
            for (int mode = 0; mode < 5; mode++) {
                final AtomicInteger produced = new AtomicInteger();
                final Consumer<Triple<Integer, String, String>> output = value -> {
                    assertNull(value.left());
                    assertNull(value.middle());
                    assertNull(value.right());
                    final int ordinal = produced.getAndIncrement();
                    if (ordinal == 0) {
                        value.set(7, "middle", "right");
                    } else {
                        value.setLeft(8);
                    }
                };
                final TriIterator<Integer, String, String> iterator = indexed ? TriIterator.generate(7, 9, (index, value) -> {
                    assertEquals(7 + produced.get(), index);
                    output.accept(value);
                }) : TriIterator.generate(() -> produced.get() < 2, output);
                final List<Triple<Integer, String, String>> values = new ArrayList<>();

                assertTrue(iterator.hasNext());
                assertEquals(0, produced.get());
                consumeTri(iterator, mode, values);

                // The first snapshot must survive reuse of the generator's output holder.
                assertEquals(List.of(Triple.of(7, "middle", "right"), Triple.of(8, null, null)), values);
                assertNotSame(values.get(0), values.get(1));
                assertEquals(2, produced.get());
                assertFalse(iterator.hasNext());
            }
        }
    }

    @Test
    void triGeneratorsClearPartialOutputBeforeRecoveryAcrossConsumptionPaths() {
        for (final boolean indexed : new boolean[] { false, true }) {
            for (int mode = 0; mode < 5; mode++) {
                final int consumptionMode = mode;
                final AtomicInteger attempts = new AtomicInteger();
                final AtomicInteger availabilityProbes = new AtomicInteger();
                final List<Integer> indexes = new ArrayList<>();
                final Consumer<Triple<Integer, String, String>> output = value -> {
                    assertNull(value.left());
                    assertNull(value.middle());
                    assertNull(value.right());
                    if (attempts.getAndIncrement() == 0) {
                        value.set(99, "partial middle", "partial right");
                        throw FAILURE;
                    }
                    value.setLeft(7);
                };
                final TriIterator<Integer, String, String> iterator = indexed ? TriIterator.generate(7, 8, (index, value) -> {
                    indexes.add(index);
                    output.accept(value);
                }) : TriIterator.generate(() -> availabilityProbes.getAndIncrement() < 2, output);
                final List<Triple<Integer, String, String>> values = new ArrayList<>();

                assertSame(FAILURE, assertThrows(RuntimeException.class, () -> consumeTri(iterator, consumptionMode, values)));
                assertTrue(values.isEmpty());
                assertEquals(1, attempts.get());
                if (!indexed) {
                    assertEquals(1, availabilityProbes.get());
                }
                assertTrue(iterator.hasNext());
                consumeTri(iterator, mode, values);

                assertEquals(List.of(Triple.of(7, null, null)), values);
                assertEquals(2, attempts.get());
                assertFalse(iterator.hasNext());
                if (indexed) {
                    assertEquals(List.of(7, 7), indexes, "A producer failure must leave the index available for retry");
                } else {
                    assertEquals(3, availabilityProbes.get(), "A failed boolean producer consumes its cached availability");
                }
            }
        }
    }
}
