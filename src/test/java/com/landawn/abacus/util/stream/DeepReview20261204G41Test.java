package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.CharIterator;

/**
 * Deep review 2026-12-04, group G41 (CharStream.java). This round changed only Javadoc in CharStream; these tests pin the
 * behaviour that the completed Javadoc now states: null arrays of the static array zips, the closing rule and the
 * defaults copy of the N-ary zips, appendIfEmpty() without elements, and the overflow bound documented for sum().
 */
public class DeepReview20261204G41Test extends TestBase {

    private static final char[] NULL_ARRAY = null;
    private static final CharIterator NULL_ITERATOR = null;

    // G41-1: a null array is treated as an empty one by the static array zips (and, as documented already, by the padded ones).
    @Test
    public void testNullArraysAreTreatedAsEmptyByArrayZips() {
        assertEquals(0, CharStream.zip(NULL_ARRAY, new char[] { 'a', 'b' }, (x, y) -> x).count());
        assertEquals(0, CharStream.zip(new char[] { 'a' }, NULL_ARRAY, (x, y) -> x).count());
        assertEquals(0, CharStream.zip(new char[] { 'a' }, NULL_ARRAY, new char[] { 'b' }, (x, y, z) -> x).count());
        assertEquals(0, CharStream.zip(NULL_ARRAY, NULL_ARRAY, NULL_ARRAY, (x, y, z) -> x).count());
        assertArrayEquals(new char[] { 'a', 'b' }, CharStream.zip(NULL_ARRAY, new char[] { 'a', 'b' }, 'x', 'y', (x, y) -> y).toArray());
        assertArrayEquals(new char[] { 'b', 'c' },
                CharStream.zip(new char[] { 'a' }, NULL_ARRAY, new char[] { 'b', 'c' }, 'p', 'q', 'r', (x, y, z) -> z).toArray());
    }

    // G41-1: the iterator zips already documented null as empty.
    @Test
    public void testNullIteratorsAreTreatedAsEmptyByIteratorZips() {
        assertEquals(0, CharStream.zip(NULL_ITERATOR, CharIterator.of('a', 'b'), (x, y) -> x).count());
        assertEquals(0, CharStream.zip(CharIterator.of('a'), NULL_ITERATOR, CharIterator.of('b'), (x, y, z) -> x).count());
        assertArrayEquals(new char[] { 'a', 'b' }, CharStream.zip(NULL_ITERATOR, CharIterator.of('a', 'b'), 'x', 'y', (x, y) -> y).toArray());
    }

    // G41-2: an already closed stream in the collection passed to an N-ary zip closes the streams before it and leaves
    // the ones after it untouched, as Stream.zip(Collection, ...) documents.
    @Test
    public void testNaryZipWithClosedInputClosesOnlyThePrecedingStreams() {
        for (final boolean padded : new boolean[] { false, true }) {
            final List<String> closed = new ArrayList<>();
            final CharStream a = CharStream.of('a').onClose(() -> closed.add("a"));
            final CharStream b = CharStream.of('b').onClose(() -> closed.add("b"));
            final CharStream c = CharStream.of('c').onClose(() -> closed.add("c"));
            b.close();
            closed.clear();

            if (padded) {
                assertThrows(IllegalStateException.class, () -> CharStream.zip(Arrays.asList(a, b, c), new char[] { '0', '0', '0' }, x -> x[0]));
            } else {
                assertThrows(IllegalStateException.class, () -> CharStream.zip(Arrays.asList(a, b, c), x -> x[0]));
            }

            assertEquals(Arrays.asList("a"), closed);
            assertArrayEquals(new char[] { 'c' }, c.toArray()); // c is still open
        }
    }

    // G41-3: the padded N-ary zip copies valuesForNone when it is called.
    @Test
    public void testNaryPaddedZipCopiesDefaults() {
        final char[] defaults = { '-', '+' };
        final CharStream zipped = CharStream.zip(Arrays.asList(CharStream.of('a', 'b'), CharStream.of('x')), defaults, x -> x[1]);
        defaults[1] = '!';

        assertArrayEquals(new char[] { 'x', '+' }, zipped.toArray());
    }

    // G41-4: appendIfEmpty() with no elements returns this stream itself, as prepend()/append() do.
    @Test
    public void testAppendIfEmptyWithoutElementsReturnsThisStream() {
        final CharStream nonEmpty = CharStream.of('a', 'b');
        assertSame(nonEmpty, nonEmpty.appendIfEmpty());
        assertSame(nonEmpty, nonEmpty.appendIfEmpty((char[]) null));
        assertArrayEquals(new char[] { 'a', 'b' }, nonEmpty.toArray());

        final CharStream empty = CharStream.empty();
        assertSame(empty, empty.appendIfEmpty());
        assertEquals(0, empty.count());

        final CharStream parallel = CharStream.of('c').parallel(2);
        assertSame(parallel, parallel.appendIfEmpty(new char[0]));
        assertArrayEquals(new char[] { 'c' }, parallel.toArray());

        assertArrayEquals(new char[] { 'x', 'y' }, CharStream.empty().appendIfEmpty('x', 'y').toArray());
    }

    // Javadoc of sum(): 32,768 elements of U+FFFF still fit in an int, 32,769 overflow; summaryStatistics() does not.
    @Test
    public void testSumOverflowBoundStatedInJavadoc() {
        assertEquals(32768 * 65535, CharStream.repeat('￿', 32768).sum());
        assertThrows(ArithmeticException.class, () -> CharStream.repeat('￿', 32769).sum());
        assertThrows(ArithmeticException.class, () -> CharStream.of(CharStream.repeat('￿', 32769).toArray()).sum());
        assertEquals(32769L * 65535, CharStream.repeat('￿', 32769).summaryStatistics().getSum());
    }
}
