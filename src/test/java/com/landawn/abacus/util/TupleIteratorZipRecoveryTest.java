package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("unit")
class TupleIteratorZipRecoveryTest {
    private static Iterator<Integer> failOnce(Integer... values) {
        final Iterator<Integer> source = Arrays.asList(values).iterator();
        return new Iterator<>() {
            private boolean failed;

            @Override
            public boolean hasNext() {
                return source.hasNext();
            }

            @Override
            public Integer next() {
                if (!failed) {
                    failed = true;
                    throw new IllegalStateException("temporary read failure");
                }
                return source.next();
            }
        };
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void pairRetainsNullAcrossMappedAndDirectReads(boolean padded) {
        final Iterator<Integer> first = Arrays.asList(null, 2).iterator();
        final Iterator<Integer> second = failOnce(10, 20);
        final BiIterator<Integer, Integer> pairs = padded ? BiIterator.zip(first, second, -1, -2) : BiIterator.zip(first, second);
        final ObjIterator<Integer> mapped = pairs.map(Integer::sum);
        assertThrows(IllegalStateException.class, mapped::next);
        assertTrue(pairs.hasNext());
        assertTrue(mapped.hasNext());
        assertEquals(Pair.of(null, 10), pairs.next());
        assertEquals(22, mapped.next());
        assertFalse(pairs.hasNext());
        assertThrows(NoSuchElementException.class, mapped::next);
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void tripleResumesAtEachFailingSourceAcrossConsumptionMethods(boolean padded) {
        final Iterator<Integer> first = List.of(1, 2, 3).iterator();
        final Iterator<Integer> second = failOnce(10, 20, 30);
        final Iterator<Integer> third = failOnce(100, 200, 300);
        final TriIterator<Integer, Integer, Integer> triples = padded ? TriIterator.zip(first, second, third, -1, -2, -3)
                : TriIterator.zip(first, second, third);
        assertThrows(IllegalStateException.class, triples::next);
        assertThrows(IllegalStateException.class, () -> triples.forEachRemaining((a, b, c) -> {
            throw new AssertionError("a partial triple must not reach the action");
        }));
        assertEquals(111, triples.map((a, b, c) -> a + b + c).next());
        assertThrows(IllegalArgumentException.class, () -> triples.next((a, b, c) -> {
            assertEquals(222, a + b + c);
            throw new IllegalArgumentException();
        }));
        assertEquals(Triple.of(3, 30, 300), triples.next());
        assertFalse(triples.hasNext());
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void iteratorsZipRetriesPartialInputsAcrossBulkAndDirectReads(boolean padded) {
        final Iterator<Integer> first = Arrays.asList(null, 2).iterator();
        final Iterator<Integer> second = failOnce(10, 20);
        final ObjIterator<String> pairs = padded ? Iterators.zip(first, second, -1, -2, (x, y) -> x + "/" + y)
                : Iterators.zip(first, second, (x, y) -> x + "/" + y);

        assertThrows(IllegalStateException.class, () -> pairs.forEachRemaining(s -> {
            throw new AssertionError("a partial pair reached the action");
        }));
        assertEquals("null/10", pairs.next());
        assertEquals(List.of("2/20"), pairs.toList());

        final Iterator<Integer> a = List.of(1, 2, 3).iterator();
        final Iterator<Integer> b = failOnce(10, 20, 30);
        final Iterator<Integer> c = failOnce(100, 200, 300);
        final ObjIterator<Integer> triples = padded ? Iterators.zip(a, b, c, -1, -2, -3, (x, y, z) -> x + y + z)
                : Iterators.zip(a, b, c, (x, y, z) -> x + y + z);
        assertThrows(IllegalStateException.class, triples::next);
        assertThrows(IllegalStateException.class, () -> triples.foreachRemaining(n -> {
            throw new AssertionError("a partial triple reached the action");
        }));
        assertEquals(111, triples.next());
        assertThrows(IllegalArgumentException.class, () -> triples.forEachRemaining(n -> {
            assertEquals(222, n);
            throw new IllegalArgumentException();
        }));
        assertEquals(List.of(333), triples.toList());
    }

    @Test
    void paddedBulkReadCanFinishFromInsideTheAction() {
        final ObjIterator<Integer> zipped = Iterators.zip(List.of(1, 2, 3), List.<Integer> of(), -1, 10, Integer::sum);
        zipped.forEachRemaining(n -> {
            if (n == 12) {
                assertEquals(List.of(13), zipped.toList());
            } else {
                assertEquals(11, n);
            }
        });
        assertFalse(zipped.hasNext());
    }

    @Test
    void exhaustedInputsStayPaddedAcrossRetries() {
        final TriIterator<Integer, Integer, Integer> triples = TriIterator.zip(null, List.of(1).iterator(), failOnce(10, 20), -1, -2, -3);
        assertThrows(IllegalStateException.class, triples::next);
        assertEquals(List.of(Triple.of(-1, 1, 10), Triple.of(-1, -2, 20)), triples.toList());
    }

    @Test
    void inputThatExhaustsWhileThrowingCanOnlyCompleteAPaddedPair() {
        for (boolean padded : new boolean[] { false, true }) {
            final Iterator<Integer> second = new Iterator<>() {
                private boolean available = true;

                @Override
                public boolean hasNext() {
                    return available;
                }

                @Override
                public Integer next() {
                    available = false;
                    throw new IllegalStateException();
                }
            };
            final Iterator<Integer> first = List.of(1).iterator();
            final BiIterator<Integer, Integer> pairs = padded ? BiIterator.zip(first, second, -1, -2) : BiIterator.zip(first, second);
            assertThrows(IllegalStateException.class, pairs::next);
            if (padded) {
                assertEquals(Pair.of(1, -2), pairs.next());
            }
            assertFalse(pairs.hasNext());
            assertThrows(NoSuchElementException.class, pairs::next);
        }
    }
}
