package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class StringSequenceAccessTest {
    private static final class CountingSequence implements CharSequence {
        private final String text;
        private final int[] reads;
        private int lengths;

        CountingSequence(final String text) {
            this.text = text;
            reads = new int[text.length()];
        }

        @Override
        public int length() {
            lengths++;
            return text.length();
        }

        @Override
        public char charAt(final int index) {
            reads[index]++;
            return text.charAt(index);
        }

        @Override
        public CharSequence subSequence(final int start, final int end) {
            throw new AssertionError("The operation must not copy the input");
        }
    }

    @Test
    void charArrayConversionReadsEachCustomSequenceUnitOnce() {
        final String text = "A\u0000\uD83D\uDE00\uD801z\uDC00";
        final CountingSequence sequence = new CountingSequence(text);
        assertArrayEquals(text.toCharArray(), Strings.toCharArray(sequence));
        assertEquals(1, sequence.lengths);
        assertArrayEquals(new int[] { 1, 1, 1, 1, 1, 1, 1 }, sequence.reads);
    }

    @Test
    void utf8LengthReadsEachCodeUnitOnceAcrossEncodingBoundaries() {
        final String mixed = "a\u0080b\u0800c\uD83D\uDE00";
        final CountingSequence sequence = new CountingSequence(mixed);

        assertEquals(mixed.getBytes(StandardCharsets.UTF_8).length, Utf8.encodedLength(sequence));
        assertEquals(1, sequence.lengths);
        assertArrayEquals(new int[] { 1, 1, 1, 1, 1, 1, 1 }, sequence.reads);

        final CountingSequence bad = new CountingSequence("\u0080\uD800x");
        assertEquals("Unpaired surrogate at index 1", assertThrows(IllegalArgumentException.class, () -> Utf8.encodedLength(bad)).getMessage());
        assertEquals(1, bad.lengths);
        assertArrayEquals(new int[] { 1, 1, 1 }, bad.reads);
    }

    @Test
    void writingASliceDoesNotQueryTheSequenceAgainBeforeAppending() {
        final CountingSequence source = new CountingSequence("abcde");
        final CountingSequence reference = new CountingSequence(source.text);
        final String expected = new StringBuilder().append(reference, 1, 4).toString();
        final StringWriter writer = new StringWriter();

        assertSame(writer, writer.append(source, 1, 4));
        assertEquals(expected, writer.toString());
        assertEquals(reference.lengths, source.lengths);
        assertArrayEquals(reference.reads, source.reads);
        assertThrows(IndexOutOfBoundsException.class, () -> writer.append(source, 1, Integer.MAX_VALUE));
        assertEquals(expected, writer.toString());
    }

    @Test
    void compactStringRunsKeepTheOriginalFirstReferenceAndReachPastSaturatedSize() {
        final String first = new String("text");
        final Multiset<String> values = new Multiset<>(LinkedHashMap.class);
        values.add(null, Integer.MAX_VALUE);
        values.add("", Integer.MAX_VALUE);
        assertTrue(Strings.isAllEmpty(values));
        assertTrue(Strings.isAllBlank(values));
        assertNull(Strings.firstNonBlank(values));

        values.add(" ");
        values.add(first, Integer.MAX_VALUE);
        values.add("text2");
        assertFalse(Strings.isAllEmpty(values));
        assertFalse(Strings.isAllBlank(values));
        assertSame(" ", Strings.firstNonEmpty(values));
        assertSame(first, Strings.firstNonBlank(values));
        assertSame(first, N.firstNonBlankOrDefault(values, "default"));

        final List<String> copies = Collections.nCopies(Integer.MAX_VALUE, first);
        assertFalse(Strings.isAnyEmpty(copies));
        assertFalse(Strings.isAnyBlank(ImmutableList.wrap(copies).reversed()));
        assertSame(first, Strings.firstNonEmpty(copies));
        assertSame(first, N.firstNonBlank(copies).get());
        assertTrue(Strings.isAllEmpty(Collections.nCopies(Integer.MAX_VALUE, null)));
    }

    @Test
    void customCharSequencesAreCheckedOncePerOccurrenceUntilAMatch() {
        final class ChangingSequence implements CharSequence {
            private boolean empty;

            @Override
            public boolean isEmpty() {
                empty = !empty;
                return empty;
            }

            @Override
            public int length() {
                return empty ? 0 : 1;
            }

            @Override
            public char charAt(final int index) {
                return 'x';
            }

            @Override
            public CharSequence subSequence(final int start, final int end) {
                throw new AssertionError();
            }
        }

        final ChangingSequence changing = new ChangingSequence();
        final Multiset<CharSequence> values = new Multiset<>();
        values.add(changing, 2);

        // Every search sees the same reference twice. Only the second observation matches.
        assertSame(changing, Strings.firstNonEmpty(values));
        assertSame(changing, Strings.firstNonBlank(Collections.nCopies(2, changing)));
        assertSame(changing, N.firstNonEmpty(values).get());
        assertSame(changing, N.firstNonBlank(values).get());
        assertSame(changing, N.firstNonEmptyOrDefault(values, "default"));
        assertSame(changing, N.firstNonBlankOrDefault(values, "default"));
        assertFalse(N.allEmpty(values));
        assertFalse(N.allBlank(values));

        changing.empty = true;
        assertTrue(N.anyEmpty(values));
        assertTrue(N.anyBlank(values));
        assertTrue(Strings.isAnyEmpty(Collections.nCopies(2, changing)));
        assertTrue(Strings.isAnyBlank(values));
    }

    @Test
    void firstMatchDoesNotAdvanceOtherAliasesOfAnIterator() {
        final ObjIterator<String> shared = Iterators.repeat("value", 4);
        final Iterable<String> values = () -> shared;

        assertEquals("value", Strings.firstNonEmpty(values));
        assertFalse(N.allBlank(values));
        assertEquals(2, shared.count());
    }
}
